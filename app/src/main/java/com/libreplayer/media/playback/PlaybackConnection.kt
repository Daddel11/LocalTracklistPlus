package com.libreplayer.media.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.libreplayer.data.repository.LibraryRepository
import com.libreplayer.data.repository.PlaybackUiState
import com.libreplayer.data.repository.Song
import com.libreplayer.data.repository.SongSourceType
import com.libreplayer.data.radio.RadioStation
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.streaming.StreamingTrack
import com.libreplayer.streaming.ResolvedStream
import com.libreplayer.streaming.NewPipeStreamingRepository
import com.libreplayer.media.service.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class PlaybackConnection(
    private val context: Context,
    private val libraryRepository: LibraryRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _uiState = MutableStateFlow(PlaybackUiState(isLoading = true))
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var cachedQueue: List<Song> = emptyList()
    private var cachedMixedSongs: Map<Int, Song> = emptyMap()
    private val mixedStreamingRepository by lazy { NewPipeStreamingRepository() }
    private var pendingMixedPlan: Deferred<MixedQueuePlan>? = null
    private var positionTickerJob: Job? = null
    private var currentPlaybackErrorMessage: String? = null
    private var queueRequestErrorMessage: String? = null
    private var queueRevision = 0L
        set(value) {
            field = value
            pendingMixedPlan?.cancel()
            pendingMixedPlan = null
            queueRequestErrorMessage = null
        }

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (pendingMixedPlan != null && isMixedPlanUserAction(playWhenReadyReason = reason)) queueRevision++
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (pendingMixedPlan != null && isMixedPlanUserAction(discontinuityReason = reason)) queueRevision++
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) &&
                player.playerError == null
            ) {
                currentPlaybackErrorMessage = null
            }
            if (
                events.contains(Player.EVENT_TIMELINE_CHANGED) ||
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
            ) {
                scope.launch {
                    refreshQueue()
                }
            } else {
                refreshUiState()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            queueRequestErrorMessage = null
            currentPlaybackErrorMessage = when {
                isStreamingMediaId(controller?.currentMediaItem?.mediaId) -> "Unable to play this stream. It may have expired or be unavailable."
                isPodcastMediaId(controller?.currentMediaItem?.mediaId) -> podcastErrorMessage(error.errorCode)
                else -> playbackErrorMessage(error.errorCode, isRadioMediaId(controller?.currentMediaItem?.mediaId))
            }
            if (pendingMixedPlan == null) controller?.pause()
            refreshUiState()
        }

        override fun onPlayerErrorChanged(error: PlaybackException?) {
            if (error == null && currentPlaybackErrorMessage != null) {
                currentPlaybackErrorMessage = null
                refreshUiState()
            }
        }
    }

    init {
        connect()
    }

    fun connect() {
        if (controller != null || controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(context, token).buildAsync().also { future ->
            future.addListener(
                {
                    val builtController = runCatching { future.get() }.getOrNull()
                    if (builtController == null) {
                        controllerFuture = null
                        _uiState.value = PlaybackUiState()
                        return@addListener
                    }
                    controller = builtController
                    controllerFuture = null
                    builtController.addListener(playerListener)
                    startPositionTicker()
                    scope.launch {
                        refreshQueue()
                    }
                },
                ContextCompat.getMainExecutor(context),
            )
        }
    }

    suspend fun playSong(queue: List<Song>, startIndex: Int) {
        replaceQueue(queue, startIndex, positionMs = 0L)
    }

    suspend fun playQueue(queue: List<Song>, startIndex: Int = 0, positionMs: Long = 0L) {
        replaceQueue(queue, startIndex, positionMs)
    }

    suspend fun playMixedQueue(entries: List<MixedQueueEntry>, startIndex: Int) = withContext(Dispatchers.Main.immediate) {
        val revision = ++queueRevision
        if (!isValidQueueSelection(entries.size, startIndex)) {
            queueRequestErrorMessage = "The selected playlist item is unavailable."
            refreshUiState()
            return@withContext
        }
        if (entries.all { it is MixedQueueEntry.Local }) {
            replaceQueue(entries.map { (it as MixedQueueEntry.Local).song }, startIndex, 0L)
            return@withContext
        }
        val invalidLocal = entries.indexOfFirst {
            it is MixedQueueEntry.Local && (it.song.id.isBlank() || isRemoteMediaId(it.song.id) ||
                android.net.Uri.parse(it.song.contentUri).scheme !in setOf("content", "file"))
        }
        if (invalidLocal >= 0) {
            queueRequestErrorMessage = "Playlist item ${invalidLocal + 1} is not a valid local track."
            refreshUiState()
            return@withContext
        }
        val activeController = controller ?: awaitController() ?: run {
            if (revision == queueRevision) {
                queueRequestErrorMessage = "Playback service is unavailable."
                refreshUiState()
            }
            return@withContext
        }
        if (revision != queueRevision) return@withContext
        val oldItems = List(activeController.mediaItemCount) { activeController.getMediaItemAt(it) }
        val requestEntries = entries.toList()
        val job = scope.async { planMixedQueue(requestEntries, mixedStreamingRepository) }
        pendingMixedPlan = job
        val plan = try { job.await() } finally {
            job.cancel()
            if (pendingMixedPlan === job) pendingMixedPlan = null
        }
        if (!canApplyMixedPlan(revision, queueRevision, controller === activeController,
                oldItems == List(activeController.mediaItemCount) { activeController.getMediaItemAt(it) })) return@withContext
        if (plan is MixedQueuePlan.Failed) {
            queueRequestErrorMessage = "Unable to resolve playlist item ${plan.index + 1}. The current queue was not changed."
            refreshUiState()
            return@withContext
        }
        val planned = (plan as MixedQueuePlan.Ready).entries
        val mediaItems = planned.map { item ->
            when (val entry = item.entry) {
                is MixedQueueEntry.Local -> entry.song.toMediaItem()
                is MixedQueueEntry.Stream -> entry.track.toStreamingMediaItem(requireNotNull(item.stream))
            }.asMixedQueueItem()
        }
        currentPlaybackErrorMessage = null
        cachedQueue = emptyList()
        cachedMixedSongs = planned.mapIndexedNotNull { index, item ->
            (item.entry as? MixedQueueEntry.Local)?.song?.let { index to it }
        }.toMap()
        activeController.setMediaItems(mediaItems, startIndex, 0L)
        activeController.prepare()
        activeController.play()
        refreshUiState()
    }

    val playbackRequestRevision: Long get() = queueRevision

    @androidx.annotation.MainThread
    fun reservePlaybackRequest(): Long = ++queueRevision

    suspend fun playRadio(station: RadioStation) = withContext(Dispatchers.Main.immediate) {
        if (station.stationUuid.isBlank() || !isHttpsRadioUrl(station.streamUrl)) {
            currentPlaybackErrorMessage = "Radio requires a valid HTTPS stream URL."
            refreshUiState()
            return@withContext
        }
        val revision = ++queueRevision
        val activeController = controller ?: awaitController() ?: return@withContext
        if (revision != queueRevision) return@withContext
        currentPlaybackErrorMessage = null
        cachedQueue = emptyList()
        activeController.setMediaItems(listOf(station.toRadioMediaItem()), 0, 0L)
        activeController.prepare()
        activeController.play()
        refreshUiState()
    }

    suspend fun playPodcast(episode: PodcastEpisode) = withContext(Dispatchers.Main.immediate) {
        if (episode.id <= 0 || episode.podcastId <= 0 || episode.title.isBlank() || !episode.isPlayable) {
            currentPlaybackErrorMessage = "This podcast episode is unavailable or its stream is not permitted."
            refreshUiState()
            return@withContext
        }
        val revision = ++queueRevision
        val activeController = controller ?: awaitController() ?: run {
            currentPlaybackErrorMessage = "Playback service is unavailable."
            refreshUiState()
            return@withContext
        }
        if (revision != queueRevision) return@withContext
        currentPlaybackErrorMessage = null
        cachedQueue = emptyList()
        activeController.setMediaItems(listOf(episode.toPodcastMediaItem()), 0, 0L)
        activeController.prepare()
        activeController.play()
        refreshUiState()
    }

    suspend fun playStream(track: StreamingTrack, resolved: ResolvedStream) = withContext(Dispatchers.Main.immediate) {
        playStream(track, resolved, reservePlaybackRequest())
    }

    suspend fun playStream(track: StreamingTrack, resolved: ResolvedStream, revision: Long) = withContext(Dispatchers.Main.immediate) {
        if (revision != queueRevision) return@withContext
        if (track.id.isBlank() || track.title.isBlank() || !isSafeStreamingUrl(track.pageUrl) || !isSafeStreamingUrl(resolved.url)) {
            currentPlaybackErrorMessage = "This stream is unavailable or its URL is not permitted."
            refreshUiState()
            return@withContext
        }
        val activeController = controller ?: awaitController() ?: run {
            if (revision == queueRevision) {
                currentPlaybackErrorMessage = "Playback service is unavailable."
                refreshUiState()
            }
            return@withContext
        }
        if (revision != queueRevision) return@withContext
        currentPlaybackErrorMessage = null
        cachedQueue = emptyList()
        activeController.setMediaItems(listOf(track.toStreamingMediaItem(resolved)), 0, 0L)
        activeController.prepare()
        activeController.play()
        refreshUiState()
    }

    private suspend fun replaceQueue(queue: List<Song>, startIndex: Int, positionMs: Long) = withContext(Dispatchers.Main.immediate) {
        if (!isValidQueueSelection(queue.size, startIndex)) return@withContext
        val revision = ++queueRevision
        val activeController = controller ?: awaitController() ?: return@withContext
        if (revision != queueRevision) return@withContext
        currentPlaybackErrorMessage = null
        cachedQueue = queue
        activeController.setMediaItems(
            queue.map(Song::toMediaItem),
            startIndex,
            positionMs.coerceAtLeast(0L),
        )
        activeController.prepare()
        activeController.playWhenReady = true
        activeController.play()
        refreshUiState()
    }

    fun selectQueueItem(index: Int) {
        val activeController = controller ?: return
        if (isRemoteMediaId(activeController.currentMediaItem?.mediaId) && activeController.currentMediaItem?.isMixedQueueItem() != true) return
        if (!isValidQueueSelection(activeController.mediaItemCount, index)) return
        queueRevision++
        currentPlaybackErrorMessage = null
        activeController.seekToDefaultPosition(index)
        activeController.play()
        refreshUiState()
    }

    suspend fun addToQueue(song: Song) {
        queueRevision++
        val activeController = controller ?: awaitController() ?: return
        if (isRemoteMediaId(activeController.currentMediaItem?.mediaId) && activeController.currentMediaItem?.isMixedQueueItem() != true) {
            replaceQueue(listOf(song), 0, 0L)
            return
        }
        activeController.addMediaItem(song.toMediaItem().let {
            if (activeController.currentMediaItem?.isMixedQueueItem() == true) it.asMixedQueueItem() else it
        })
        refreshQueue()
    }

    fun togglePlayPause() {
        queueRevision++
        controller?.let { activeController ->
            if (isStreamingMediaId(activeController.currentMediaItem?.mediaId) &&
                (activeController.currentMediaItem?.isUnresolvedStream() == true || activeController.playerError != null || currentPlaybackErrorMessage != null)
            ) {
                activeController.play()
                refreshUiState()
                return
            }
            when (
                playbackToggleAction(
                    playWhenReady = activeController.playWhenReady,
                    hasPlaybackError = currentPlaybackErrorMessage != null,
                    playbackState = activeController.playbackState,
                )
            ) {
                PlaybackToggleAction.PAUSE -> {
                    activeController.pause()
                    refreshUiState()
                }
                PlaybackToggleAction.PLAY -> {
                    if (activeController.playbackState == Player.STATE_IDLE) {
                        currentPlaybackErrorMessage = null
                        activeController.prepare()
                    }
                    activeController.play()
                    refreshUiState()
                }
                PlaybackToggleAction.RETRY_CURRENT -> scope.launch {
                    retryCurrentItemFromLibrary(activeController)
                }
                PlaybackToggleAction.RESTART_ENDED -> {
                    if (!isRadioMediaId(activeController.currentMediaItem?.mediaId)) activeController.seekToDefaultPosition()
                    activeController.play()
                    refreshUiState()
                }
            }
        }
    }

    private suspend fun retryCurrentItemFromLibrary(activeController: MediaController) {
        if (isRemoteMediaId(activeController.currentMediaItem?.mediaId)) {
            currentPlaybackErrorMessage = null
            activeController.prepare()
            activeController.play()
            refreshUiState()
            return
        }
        val currentIndex = activeController.currentMediaItemIndex
        val currentMediaId = activeController.currentMediaItem?.mediaId.orEmpty()

        if (currentIndex < 0 || currentMediaId.isBlank()) {
            refreshUiState()
            return
        }

        val staleSong = cachedMixedSongs[currentIndex]?.takeIf { activeController.currentMediaItem?.isMixedQueueItem() == true }
            ?: cachedQueue.getOrNull(currentIndex)
        val revision = queueRevision
        val refreshedSong = libraryRepository.getSongById(currentMediaId)
            ?: staleSong?.let { stale ->
                findUniqueRediscoveredSong(
                    staleSong = stale,
                    currentSongs = libraryRepository.getAllSongs(),
                )
            }

        if (revision != queueRevision || activeController.currentMediaItem?.mediaId != currentMediaId) return
        if (refreshedSong == null) {
            currentPlaybackErrorMessage = "This track file is no longer available."
            refreshUiState()
            return
        }

        val mixed = activeController.currentMediaItem?.isMixedQueueItem() == true
        activeController.replaceMediaItem(currentIndex, refreshedSong.toMediaItem().let { if (mixed) it.asMixedQueueItem() else it })
        if (mixed) cachedMixedSongs = cachedMixedSongs + (currentIndex to refreshedSong)
        cachedQueue = cachedQueue.toMutableList().also { queue ->
            if (currentIndex in queue.indices) {
                queue[currentIndex] = refreshedSong
            }
        }

        currentPlaybackErrorMessage = null
        activeController.prepare()
        activeController.seekTo(currentIndex, 0L)
        activeController.playWhenReady = true
        activeController.play()
        refreshUiState()
    }

    fun seekTo(positionMs: Long) {
        controller?.let { activeController ->
            if (isRadioMediaId(activeController.currentMediaItem?.mediaId)) return
            queueRevision++
            val knownDurationMs = activeController.duration.takeIf { it > 0L }
                ?: activeController.currentMediaItem?.podcastEpisode()?.durationMillis
                ?: activeController.currentMediaItem?.streamingTrack()?.durationMs
                ?: cachedMixedSongs[activeController.currentMediaItemIndex]?.takeIf { activeController.currentMediaItem?.isMixedQueueItem() == true }?.durationMs?.takeIf { it > 0L }
                ?: cachedQueue.getOrNull(activeController.currentMediaItemIndex)
                    ?.durationMs
                    ?.takeIf { it > 0L }
            activeController.seekTo(
                normalizedSeekPosition(
                    requestedPositionMs = positionMs,
                    knownDurationMs = knownDurationMs,
                ),
            )
        }
        refreshUiState()
    }

    fun skipNext() {
        if (isRemoteMediaId(controller?.currentMediaItem?.mediaId) && controller?.currentMediaItem?.isMixedQueueItem() != true) return
        queueRevision++
        controller?.seekToNextMediaItem()
    }

    fun skipPrevious() {
        if (isRemoteMediaId(controller?.currentMediaItem?.mediaId) && controller?.currentMediaItem?.isMixedQueueItem() != true) return
        queueRevision++
        controller?.let { activeController ->
            when (
                previousAction(
                    currentPositionMs = activeController.currentPosition,
                    hasPreviousMediaItem = activeController.hasPreviousMediaItem(),
                )
            ) {
                PreviousAction.RESTART_CURRENT -> activeController.seekTo(0L)
                PreviousAction.SEEK_PREVIOUS -> activeController.seekToPreviousMediaItem()
                PreviousAction.NO_OP -> Unit
            }
        }
    }

    fun setShuffleEnabled(enabled: Boolean) {
        if (isRemoteMediaId(controller?.currentMediaItem?.mediaId) || controller?.currentMediaItem?.isMixedQueueItem() == true) return
        controller?.shuffleModeEnabled = enabled
        refreshUiState()
    }

    fun cycleRepeatMode() {
        val activeController = controller ?: return
        if (isRemoteMediaId(activeController.currentMediaItem?.mediaId) || activeController.currentMediaItem?.isMixedQueueItem() == true) return
        activeController.repeatMode = nextRepeatMode(activeController.repeatMode)
        refreshUiState()
    }

    fun findLoadedSong(songId: String): Song? {
        val currentState = uiState.value
        return currentState.currentSong?.takeIf { it.id == songId }
            ?: currentState.queue.firstOrNull { it.id == songId }
    }

    private fun refreshUiState() {
        val activeController = controller
        if (activeController == null) {
            _uiState.value = PlaybackUiState(errorMessage = queueRequestErrorMessage ?: currentPlaybackErrorMessage)
            return
        }
        val isRadio = isRadioMediaId(activeController.currentMediaItem?.mediaId)
        val isPodcast = isPodcastMediaId(activeController.currentMediaItem?.mediaId)
        val isStreaming = isStreamingMediaId(activeController.currentMediaItem?.mediaId)
        val podcast = activeController.currentMediaItem?.podcastEpisode()
        val stream = activeController.currentMediaItem?.streamingTrack()
        val mixed = activeController.currentMediaItem?.isMixedQueueItem() == true
        val currentSong = if (isRadio || isPodcast || isStreaming) null else if (mixed) cachedMixedSongs[activeController.currentMediaItemIndex] else cachedQueue.getOrNull(activeController.currentMediaItemIndex)
        _uiState.value = PlaybackUiState(
            isConnected = true,
            isLoading = activeController.playbackState == Player.STATE_BUFFERING,
            isPlaying = activeController.isPlaying,
            playbackState = activeController.playbackState,
            playbackSuppressionReason = activeController.playbackSuppressionReason,
            primaryControlShowsPause = primaryControlShowsPause(
                playWhenReady = activeController.playWhenReady,
                playbackState = activeController.playbackState,
            ),
            currentSong = currentSong,
            currentRadio = activeController.currentMediaItem?.radioStation(),
            currentPodcast = podcast,
            currentStream = stream,
            queue = if (mixed || isRadio || isPodcast || isStreaming) emptyList() else cachedQueue,
            isMixedQueue = mixed,
            currentIndex = activeController.currentMediaItemIndex,
            positionMs = if (isRadio) 0L else activeController.currentPosition.coerceAtLeast(0L),
            durationMs = if (isRadio) 0L else activeController.duration.takeIf { it > 0L } ?: podcast?.durationMillis ?: stream?.durationMs ?: currentSong?.durationMs ?: 0L,
            bufferedPositionMs = activeController.bufferedPosition,
            repeatMode = if (mixed || isRadio || isPodcast || isStreaming) Player.REPEAT_MODE_OFF else activeController.repeatMode,
            shuffleEnabled = !mixed && !isRadio && !isPodcast && !isStreaming && activeController.shuffleModeEnabled,
            playWhenReady = activeController.playWhenReady,
            errorMessage = preferredPlaybackError(
                currentPlaybackErrorMessage,
                activeController.playerError?.let {
                    when {
                        isStreaming -> "Unable to play this stream. It may have expired or be unavailable."
                        isPodcast -> podcastErrorMessage(it.errorCode)
                        else -> playbackErrorMessage(it.errorCode, isRadio)
                    }
                },
                if (activeController.currentMediaItem?.isUnresolvedStream() == true) "Stream unavailable. Press play to retry." else null,
                queueRequestErrorMessage,
            ),
        )
    }

    private suspend fun refreshQueue() {
        val activeController = controller ?: return
        if (activeController.currentMediaItem?.isMixedQueueItem() == true) {
            val revision = queueRevision
            val items = List(activeController.mediaItemCount) { activeController.getMediaItemAt(it) }
            val localItems = items.filterNot { isRemoteMediaId(it.mediaId) }
            val songs = libraryRepository.getSongsByIds(localItems.map(MediaItem::mediaId)).associateBy { it.id }
            if (revision != queueRevision || items != List(activeController.mediaItemCount) { activeController.getMediaItemAt(it) }) return
            cachedMixedSongs = items.mapIndexedNotNull { index, item ->
                if (isRemoteMediaId(item.mediaId)) null else index to (songs[item.mediaId] ?: item.asFallbackSong())
            }.toMap()
            cachedQueue = emptyList()
            refreshUiState()
            return
        }
        if (isRemoteMediaId(activeController.currentMediaItem?.mediaId)) {
            cachedQueue = emptyList()
            refreshUiState()
            return
        }
        val revision = queueRevision
        val mediaItems = List(activeController.mediaItemCount) { index ->
            activeController.getMediaItemAt(index)
        }
        val localItems = mediaItems.filterNot { isRemoteMediaId(it.mediaId) }
        val songsById = libraryRepository.getSongsByIds(localItems.map(MediaItem::mediaId)).associateBy { it.id }
        if (revision != queueRevision || isRemoteMediaId(activeController.currentMediaItem?.mediaId) ||
            mediaItems != List(activeController.mediaItemCount) { activeController.getMediaItemAt(it) }
        ) return
        cachedQueue = localItems.map { mediaItem ->
            songsById[mediaItem.mediaId] ?: mediaItem.asFallbackSong()
        }
        refreshUiState()
    }

    private suspend fun awaitController(): MediaController? {
        connect()
        return controller ?: controllerFuture?.await()
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = scope.launch {
            while (true) {
                delay(500L)
                if (controller != null) {
                    refreshUiState()
                }
            }
        }
    }
}

internal fun canApplyMixedPlan(requestRevision: Long, currentRevision: Long, sameController: Boolean, samePlaylist: Boolean): Boolean =
    requestRevision == currentRevision && sameController && samePlaylist

internal fun isMixedPlanUserAction(playWhenReadyReason: Int? = null, discontinuityReason: Int? = null): Boolean =
    playWhenReadyReason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST || discontinuityReason == Player.DISCONTINUITY_REASON_SEEK

internal fun preferredPlaybackError(playbackError: String?, playerError: String?, unresolvedError: String?, requestError: String?): String? =
    playbackError ?: playerError ?: unresolvedError ?: requestError

private fun Song.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(id)
        .setUri(contentUri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(resolvedTitle)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artwork)
                .build(),
        )
        .build()

private fun MediaItem.asFallbackSong(): Song {
    val metadata = mediaMetadata
    val title = metadata.title?.toString()
    val artist = metadata.artist?.toString()
    val album = metadata.albumTitle?.toString()
    return Song(
        id = mediaId,
        sourceType = when {
            mediaId.startsWith("downloaded:") -> SongSourceType.DOWNLOADED
            mediaId.startsWith("media:") -> SongSourceType.MEDIA_STORE
            else -> SongSourceType.DOCUMENT
        },
        contentUri = localConfiguration?.uri?.toString().orEmpty(),
        title = title,
        artist = artist,
        album = album,
        durationMs = 0L,
        trackNumber = null,
        discNumber = null,
        year = null,
        dateAddedEpochSeconds = 0L,
        dateModifiedEpochSeconds = 0L,
        displayName = title ?: mediaId,
        relativePath = null,
        mimeType = null,
        artworkUri = metadata.artworkUri?.toString(),
        isFavorite = false,
    )
}

internal fun findUniqueRediscoveredSong(
    staleSong: Song,
    currentSongs: List<Song>,
): Song? {
    val matches = currentSongs.filter { candidate ->
        candidate.id != staleSong.id &&
            candidate.sourceType == staleSong.sourceType &&
            candidate.displayName.equals(staleSong.displayName, ignoreCase = true) &&
            kotlin.math.abs(candidate.durationMs - staleSong.durationMs) <= 1_000L &&
            candidate.resolvedTitle.equals(staleSong.resolvedTitle, ignoreCase = true) &&
            candidate.resolvedArtist.equals(staleSong.resolvedArtist, ignoreCase = true) &&
            candidate.resolvedAlbum.equals(staleSong.resolvedAlbum, ignoreCase = true)
    }

    return matches.singleOrNull()
}

private suspend fun ListenableFuture<MediaController>.await(): MediaController? =
    suspendCancellableCoroutine { continuation ->
        addListener(
            {
                continuation.resume(runCatching { get() }.getOrNull())
            },
            java.util.concurrent.Executor { command -> command.run() },
        )
        continuation.invokeOnCancellation { cancel(true) }
    }

internal fun playbackErrorMessage(errorCode: Int, isRadio: Boolean = false): String =
    if (isRadio) when (errorCode) {
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ->
            "Radio requires a secure HTTPS stream."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Unable to connect to this radio station. Check your network and try again."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "This radio station uses an unsupported audio format."
        else -> "Unable to play this radio stream. Check its HTTPS address and network, then retry."
    } else when (errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "This track file is no longer available."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
            "LocalTracklist no longer has permission to read this track."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "This track uses an unsupported audio format."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
            "This track appears to be malformed."
        else ->
            "Unable to play this track."
    }

internal fun podcastErrorMessage(errorCode: Int): String = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Unable to connect to this podcast. Check your network and retry."
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This podcast uses an unsupported audio format."
    else -> "Unable to play this podcast. The stream may be unavailable or not permitted."
}
