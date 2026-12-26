package com.libreplayer.media.service

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.FlagSet
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.C
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.libreplayer.BuildConfig
import com.libreplayer.app.LibrePlayerApplication
import com.libreplayer.app.MainActivity
import com.libreplayer.data.radio.RadioNetwork
import com.libreplayer.data.radio.RadioDns
import com.libreplayer.data.radio.RadioUrlPolicy
import com.libreplayer.data.podcast.PodcastStreamPolicy
import com.libreplayer.media.playback.PREVIOUS_RESTART_THRESHOLD_MS
import com.libreplayer.media.playback.PlaybackSnapshot
import com.libreplayer.media.playback.PlaybackSource
import com.libreplayer.media.playback.isRadioMediaId
import com.libreplayer.media.playback.isPodcastMediaId
import com.libreplayer.media.playback.isStreamingMediaId
import com.libreplayer.media.playback.streamingTrack
import com.libreplayer.media.playback.toStreamingMediaItem
import com.libreplayer.media.playback.toUnresolvedStreamingMediaItem
import com.libreplayer.media.playback.asRestoredStream
import com.libreplayer.media.playback.requiresStreamResolution
import com.libreplayer.media.playback.isSafeStreamingUrl
import com.libreplayer.media.playback.isRemoteMediaId
import com.libreplayer.media.playback.isMixedQueueItem
import com.libreplayer.media.playback.asMixedQueueItem
import com.libreplayer.media.playback.podcastEpisode
import com.libreplayer.media.playback.toPodcastMediaItem
import com.libreplayer.media.playback.radioStation
import com.libreplayer.media.playback.toRadioMediaItem
import com.libreplayer.media.playback.radioCommands
import com.libreplayer.media.playback.PreviousAction
import com.libreplayer.media.playback.normalizedSeekPosition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import com.libreplayer.streaming.NewPipeStreamingRepository
import com.libreplayer.streaming.StreamingRepository
import com.libreplayer.streaming.StreamingTrack
import com.libreplayer.streaming.ResolvedStream
import java.net.Proxy
import java.io.IOException
import okhttp3.OkHttpClient

@UnstableApi
class PlaybackService : MediaSessionService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val container by lazy {
        (application as LibrePlayerApplication).appContainer
    }

    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null
    private var saveJob: Job? = null
    private var periodicSaveJob: Job? = null
    private var streamResolveJob: Job? = null
    private val streamingRepository: StreamingRepository by lazy { NewPipeStreamingRepository() }
    private var lastLocalSnapshot: PlaybackSnapshot? = null
    private var radioMode = false
    private var queueRevision = 0L
    private var queueWasInitialized = false
    private var mixedReplacementInProgress = false

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            updatePlaybackMode()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (player.mediaItemCount > 0) queueWasInitialized = true
            updatePlaybackMode()
            if (
                events.contains(Player.EVENT_TIMELINE_CHANGED) ||
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) ||
                events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                events.contains(Player.EVENT_REPEAT_MODE_CHANGED) ||
                events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)
            ) {
                persistPlaybackState()
            }
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() && !isRemoteMediaId(it) }?.let { songId ->
                    serviceScope.launch {
                        container.libraryRepository.markSongPlayed(songId)
                    }
                }
            }
        }
    }

    private fun updatePlaybackMode() {
        val isRadio = isRemoteMediaId(player.currentMediaItem?.mediaId) || player.currentMediaItem?.isMixedQueueItem() == true
        if (isRadio == radioMode) return
        radioMode = isRadio
        player.repeatMode = if (isRadio) Player.REPEAT_MODE_OFF else lastLocalSnapshot?.repeatMode ?: Player.REPEAT_MODE_OFF
        player.shuffleModeEnabled = !isRadio && (lastLocalSnapshot?.shuffleEnabled ?: false)
    }

    override fun onCreate() {
        super.onCreate()
        val playerBuilder = ExoPlayer.Builder(this)
        if (BuildConfig.DEBUG) {
            playerBuilder.setRenderersFactory(PlaybackAudioDiagnosticRenderersFactory(this))
        }
        player = playerBuilder
            .setMediaSourceFactory(
                StreamingMediaSourceFactory(DefaultMediaSourceFactory(
                    podcastRoutingFactory(
                        DefaultDataSource.Factory(this, OkHttpDataSource.Factory(RadioNetwork.createClient())),
                        OkHttpDataSource.Factory(PodcastStreamPolicy.createPlaybackClient()),
                    ),
                ).setLoadErrorHandlingPolicy(BoundedRadioLoadErrorPolicy()),
                    DefaultMediaSourceFactory(OkHttpDataSource.Factory(streamingPlaybackClient()))
                        .setLoadErrorHandlingPolicy(BoundedRadioLoadErrorPolicy())),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also {
                it.addListener(playerListener)
                if (BuildConfig.DEBUG) {
                    it.addAnalyticsListener(PlaybackAudioDiagnostics)
                }
            }

        mediaSession = MediaSession.Builder(this, SystemControlPlayer(player, beforeQueueReplacement = {
            if (queueWasInitialized && !isRemoteMediaId(player.currentMediaItem?.mediaId) && player.currentMediaItem?.isMixedQueueItem() != true) {
                lastLocalSnapshot = buildSnapshot()
            }
            invalidateStreamResolution()
            queueWasInitialized = true
        }, onTransportAction = ::invalidateStreamResolution, onStreamingPlay = ::startStreamPlayback,
            beforeMixedQueueReplacement = {
                mixedReplacementInProgress = true
                saveJob?.cancel()
                runCatching {
                    runBlocking { container.playbackSnapshotStore.preventLocalAutoplay() }
                    lastLocalSnapshot = lastLocalSnapshot?.copy(playWhenReady = false)
                }.isSuccess.also { if (!it) mixedReplacementInProgress = false }
            }, afterMixedQueueReplacement = { mixedReplacementInProgress = false }))
            .setSessionActivity(sessionActivity())
            .build()
        startPeriodicPersistence()

        serviceScope.launch {
            restorePlaybackState()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        streamResolveJob?.cancel()
        periodicSaveJob?.cancel()
        saveJob?.cancel()
        saveBlocking()
        mediaSession?.release()
        mediaSession = null
        player.removeListener(playerListener)
        if (BuildConfig.DEBUG) {
            player.removeAnalyticsListener(PlaybackAudioDiagnostics)
        }
        player.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun sessionActivity(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun persistPlaybackState() {
        if (!queueWasInitialized || mixedReplacementInProgress) return
        saveJob?.cancel()
        if (player.currentMediaItem?.isMixedQueueItem() == true) return
        saveJob = serviceScope.launch {
            saveSnapshot(buildSnapshot())
        }
    }

    private suspend fun restorePlaybackState() {
        val revision = queueRevision
        val snapshot = container.playbackSnapshotStore.snapshot.first()
        if (lastLocalSnapshot == null) {
            lastLocalSnapshot = snapshot.copy(activeSource = PlaybackSource.LOCAL, currentRadio = null, currentPodcast = null, currentStream = null)
        }
        if (player.mediaItemCount != 0 || revision != queueRevision) return
        if (snapshot.activeSource == PlaybackSource.STREAMING) {
            snapshot.currentStream?.let { track ->
                queueWasInitialized = true
                val position = normalizedSeekPosition(snapshot.streamPositionMs, track.durationMs)
                installStreamItem(player, track.toUnresolvedStreamingMediaItem(), position, autoPlay = false)
                resolveStream(track, position, autoPlay = false)
                return
            }
        }
        if (snapshot.activeSource == PlaybackSource.RADIO) {
            val station = snapshot.currentRadio ?: return
            if (player.mediaItemCount != 0 || revision != queueRevision) return
            queueWasInitialized = true
            player.setMediaItem(station.toRadioMediaItem())
            player.playWhenReady = false
            return
        }
        if (snapshot.activeSource == PlaybackSource.PODCAST) {
            val episode = snapshot.currentPodcast ?: return
            if (player.mediaItemCount != 0 || revision != queueRevision) return
            queueWasInitialized = true
            installPausedPodcast(player, episode.toPodcastMediaItem(), normalizedSeekPosition(snapshot.podcastPositionMs, episode.durationMillis))
            return
        }
        if (snapshot.queueIds.isEmpty()) return
        val songsById = container.libraryRepository.getSongsByIds(snapshot.queueIds).associateBy { it.id }
        if (player.mediaItemCount != 0 || revision != queueRevision) return
        val songs = snapshot.queueIds.mapNotNull { songsById[it] }
        if (songs.isEmpty()) return
        val mediaItems = songs.map { song ->
            MediaItem.Builder()
                .setMediaId(song.id)
                .setUri(song.contentUri)
                .setMediaMetadata(
                    androidx.media3.common.MediaMetadata.Builder()
                        .setTitle(song.resolvedTitle)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.album)
                        .setArtworkUri(song.artwork)
                        .build(),
                )
                .build()
        }
        val restoredSelection = restoredQueueSelection(
            queueIds = snapshot.queueIds,
            savedCurrentIndex = snapshot.currentIndex,
            restoredIds = songs.map { it.id },
            restoredDurationsMs = songs.map { it.durationMs },
            savedPositionMs = snapshot.positionMs,
        )
        if (player.mediaItemCount != 0 || revision != queueRevision) return
        queueWasInitialized = true
        player.setMediaItems(
            mediaItems,
            restoredSelection.index,
            restoredSelection.positionMs,
        )
        player.repeatMode = snapshot.repeatMode
        player.shuffleModeEnabled = snapshot.shuffleEnabled
        player.prepare()
        player.playWhenReady = snapshot.activeSource == PlaybackSource.LOCAL && snapshot.playWhenReady
    }

    private fun invalidateStreamResolution() {
        queueRevision++
        streamResolveJob?.cancel()
        streamResolveJob = null
    }

    private fun startStreamPlayback(): Boolean {
        val item = player.currentMediaItem ?: return false
        if (!isStreamingMediaId(item.mediaId)) return false
        val track = item.streamingTrack() ?: return true
        if (!item.requiresStreamResolution() && player.playerError == null &&
            (player.playbackState != Player.STATE_IDLE || item.isMixedQueueItem())) return false
        resolveStream(track, player.currentPosition.coerceAtLeast(0L), autoPlay = true)
        return true
    }

    private fun resolveStream(track: StreamingTrack, positionMs: Long, autoPlay: Boolean) {
        streamResolveJob?.cancel()
        val revision = queueRevision
        val expectedItem = player.currentMediaItem
        val expectedIndex = player.currentMediaItemIndex
        streamResolveJob = serviceScope.launch {
            val resolved = resolveFreshStream(streamingRepository, track)
            if (!shouldApplyStreamResolution(revision, queueRevision, expectedItem, player.currentMediaItem) || expectedIndex != player.currentMediaItemIndex) return@launch
            val position = normalizedSeekPosition(positionMs, track.durationMs)
            if (expectedItem?.isMixedQueueItem() == true) {
                val item = (resolved?.let(track::toStreamingMediaItem) ?: track.toUnresolvedStreamingMediaItem()).asMixedQueueItem()
                installMixedStreamItem(player, expectedIndex, item, position, resolved != null && autoPlay)
                return@launch
            }
            if (resolved == null) {
                installStreamItem(player, track.toUnresolvedStreamingMediaItem(), position, autoPlay = false)
                return@launch
            }
            val item = track.toStreamingMediaItem(resolved)
            installStreamItem(player, if (autoPlay) item else item.asRestoredStream(), position, autoPlay)
        }
    }

    private fun startPeriodicPersistence() {
        periodicSaveJob?.cancel()
        periodicSaveJob = serviceScope.launch {
            while (true) {
                delay(5_000L)
                if (player.currentMediaItem?.isMixedQueueItem() != true && player.mediaItemCount > 0 && (player.isPlaying || player.playWhenReady || player.currentPosition > 0L)) {
                    saveSnapshot(buildSnapshot())
                }
            }
        }
    }

    private fun buildSnapshot(): PlaybackSnapshot =
        if (isStreamingMediaId(player.currentMediaItem?.mediaId)) PlaybackSnapshot(
            activeSource = PlaybackSource.STREAMING,
            currentStream = player.currentMediaItem?.streamingTrack(),
            streamPositionMs = player.currentPosition.coerceAtLeast(0L),
        ) else if (isPodcastMediaId(player.currentMediaItem?.mediaId)) PlaybackSnapshot(
            activeSource = PlaybackSource.PODCAST,
            currentPodcast = player.currentMediaItem?.podcastEpisode(),
            podcastPositionMs = player.currentPosition.coerceAtLeast(0L),
        ) else if (isRadioMediaId(player.currentMediaItem?.mediaId)) PlaybackSnapshot(
            activeSource = PlaybackSource.RADIO,
            currentRadio = player.currentMediaItem?.radioStation(),
        ) else PlaybackSnapshot(
            queueIds = List(player.mediaItemCount) { index ->
                player.getMediaItemAt(index).mediaId
            },
            currentIndex = player.currentMediaItemIndex,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            repeatMode = player.repeatMode,
            shuffleEnabled = player.shuffleModeEnabled,
            playWhenReady = player.playWhenReady,
        )

    private suspend fun saveSnapshot(snapshot: PlaybackSnapshot) {
        if (!queueWasInitialized || mixedReplacementInProgress || player.currentMediaItem?.isMixedQueueItem() == true) return
        if (snapshot.activeSource == PlaybackSource.LOCAL) lastLocalSnapshot = snapshot
        container.playbackSnapshotStore.save(snapshot, lastLocalSnapshot.takeIf { snapshot.activeSource != PlaybackSource.LOCAL })
    }

    private fun saveBlocking() {
        if (!::player.isInitialized) return
        runCatching {
            runBlocking {
                saveSnapshot(buildSnapshot())
            }
        }
    }
}

internal fun installPausedPodcast(player: Player, item: MediaItem, positionMs: Long) {
    player.playWhenReady = false
    player.setMediaItem(item, positionMs)
}

internal fun installMixedStreamItem(player: Player, index: Int, item: MediaItem, positionMs: Long, autoPlay: Boolean) {
    player.playWhenReady = false
    player.replaceMediaItem(index, item)
    player.seekTo(index, positionMs)
    if (autoPlay) {
        player.prepare()
        player.play()
    }
}

internal fun installStreamItem(player: Player, item: MediaItem, positionMs: Long, autoPlay: Boolean) {
    player.playWhenReady = false
    player.setMediaItem(item, positionMs)
    if (autoPlay) {
        player.prepare()
        player.play()
    }
}

internal suspend fun resolveFreshStream(repository: StreamingRepository, track: StreamingTrack): ResolvedStream? =
    try {
        withTimeoutOrNull(20_000L) { repository.resolve(track) }?.takeIf { isSafeStreamingUrl(it.url) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

internal fun shouldApplyStreamResolution(
    requestedRevision: Long,
    currentRevision: Long,
    requestedItem: MediaItem?,
    currentItem: MediaItem?,
): Boolean = requestedRevision == currentRevision && requestedItem != null && requestedItem == currentItem

@UnstableApi
internal class StreamingMediaSourceFactory(
    private val defaultFactory: MediaSource.Factory,
    private val streamingFactory: MediaSource.Factory,
) : MediaSource.Factory {
    override fun getSupportedTypes(): IntArray = (defaultFactory.supportedTypes + streamingFactory.supportedTypes).distinct().toIntArray()

    override fun createMediaSource(mediaItem: MediaItem): MediaSource =
        (if (isStreamingMediaId(mediaItem.mediaId)) streamingFactory else defaultFactory).createMediaSource(mediaItem)

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        defaultFactory.setDrmSessionManagerProvider(provider)
        streamingFactory.setDrmSessionManagerProvider(provider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        defaultFactory.setLoadErrorHandlingPolicy(policy)
        streamingFactory.setLoadErrorHandlingPolicy(policy)
        return this
    }
}

internal fun streamingPlaybackClient(): OkHttpClient = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .dns(RadioDns())
    .followRedirects(false)
    .followSslRedirects(false)
    .addInterceptor { chain ->
        var request = chain.request().newBuilder().removeHeader("Authorization").removeHeader("Cookie").build()
        var redirects = 0
        while (true) {
            RadioUrlPolicy.requireHttpsUrl(request.url.toString())
            val response = chain.proceed(request)
            if (response.code !in listOf(301, 302, 303, 307, 308)) return@addInterceptor response
            val target = response.header("Location")?.let { request.url.resolve(it) }
            response.close()
            if (target == null || redirects++ >= 5) throw IOException("Streaming redirect is not permitted")
            RadioUrlPolicy.requireHttpsUrl(target.toString())
            request = request.newBuilder().url(target).removeHeader("Authorization").removeHeader("Cookie").build()
        }
        @Suppress("UNREACHABLE_CODE")
        throw IOException("Unreachable")
    }.build()

@UnstableApi
internal class SystemControlPlayer(
    private val player: Player,
    private val beforeQueueReplacement: () -> Unit = {},
    private val onTransportAction: () -> Unit = {},
    private val onStreamingPlay: () -> Boolean = { false },
    private val beforeMixedQueueReplacement: () -> Boolean = { true },
    private val afterMixedQueueReplacement: () -> Unit = {},
) : ForwardingPlayer(player) {
    private val isRadio: Boolean get() = isRadioMediaId(player.currentMediaItem?.mediaId)
    private val isPodcast: Boolean get() = isPodcastMediaId(player.currentMediaItem?.mediaId)
    private val isStreaming: Boolean get() = isStreamingMediaId(player.currentMediaItem?.mediaId)
    private val isMixed: Boolean get() = player.currentMediaItem?.isMixedQueueItem() == true
    private val listeners = java.util.IdentityHashMap<Player.Listener, Player.Listener>()

    private fun filteredCommands(commands: Player.Commands): Player.Commands = when {
        isRadio -> radioCommands(commands, true)
        isPodcast || isStreaming || isMixed -> commands.buildUpon().removeAll(Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_REPEAT_MODE).build()
        else -> commands
    }

    private val sourceMode: Int get() = when {
        isRadio -> 1
        isPodcast -> 2
        isStreaming -> 3
        else -> 0
    }

    override fun getAvailableCommands(): Player.Commands = filteredCommands(super.getAvailableCommands())

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    override fun isCurrentMediaItemSeekable(): Boolean = !isRadio && super.isCurrentMediaItemSeekable()

    override fun hasNextMediaItem(): Boolean = !isRadio && super.hasNextMediaItem()

    override fun hasPreviousMediaItem(): Boolean = !isRadio && super.hasPreviousMediaItem()

    override fun addListener(listener: Player.Listener) {
        if (listeners.containsKey(listener)) return
        var lastSourceMode = sourceMode
        val forwarding = object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) =
                listener.onTimelineChanged(timeline, reason)

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) =
                listener.onMediaItemTransition(mediaItem, reason)

            override fun onTracksChanged(tracks: Tracks) = listener.onTracksChanged(tracks)

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) =
                listener.onMediaMetadataChanged(mediaMetadata)

            override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) =
                listener.onPlaylistMetadataChanged(mediaMetadata)

            override fun onIsLoadingChanged(isLoading: Boolean) = listener.onIsLoadingChanged(isLoading)

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onLoadingChanged(isLoading: Boolean) = listener.onLoadingChanged(isLoading)

            override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) =
                listener.onTrackSelectionParametersChanged(parameters)

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) =
                listener.onPlayerStateChanged(playWhenReady, playbackState)

            override fun onPlaybackStateChanged(playbackState: Int) =
                listener.onPlaybackStateChanged(playbackState)

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
                listener.onPlayWhenReadyChanged(playWhenReady, reason)

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) =
                listener.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)

            override fun onIsPlayingChanged(isPlaying: Boolean) = listener.onIsPlayingChanged(isPlaying)

            override fun onRepeatModeChanged(repeatMode: Int) = listener.onRepeatModeChanged(repeatMode)

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
                listener.onShuffleModeEnabledChanged(shuffleModeEnabled)

            override fun onPlayerError(error: PlaybackException) = listener.onPlayerError(error)

            override fun onPlayerErrorChanged(error: PlaybackException?) = listener.onPlayerErrorChanged(error)

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onPositionDiscontinuity(reason: Int) = listener.onPositionDiscontinuity(reason)

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) = listener.onPositionDiscontinuity(oldPosition, newPosition, reason)

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) =
                listener.onPlaybackParametersChanged(playbackParameters)

            override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) =
                listener.onSeekBackIncrementChanged(seekBackIncrementMs)

            override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) =
                listener.onSeekForwardIncrementChanged(seekForwardIncrementMs)

            override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) =
                listener.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)

            override fun onAudioSessionIdChanged(audioSessionId: Int) = listener.onAudioSessionIdChanged(audioSessionId)

            override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) =
                listener.onAudioAttributesChanged(audioAttributes)

            override fun onVolumeChanged(volume: Float) = listener.onVolumeChanged(volume)

            override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) =
                listener.onSkipSilenceEnabledChanged(skipSilenceEnabled)

            override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = listener.onDeviceInfoChanged(deviceInfo)

            override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = listener.onDeviceVolumeChanged(volume, muted)

            override fun onVideoSizeChanged(videoSize: VideoSize) = listener.onVideoSizeChanged(videoSize)

            override fun onSurfaceSizeChanged(width: Int, height: Int) = listener.onSurfaceSizeChanged(width, height)

            override fun onRenderedFirstFrame() = listener.onRenderedFirstFrame()

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onCues(cues: List<Cue>) = listener.onCues(cues)

            override fun onCues(cueGroup: CueGroup) = listener.onCues(cueGroup)

            override fun onMetadata(metadata: Metadata) = listener.onMetadata(metadata)

            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                listener.onAvailableCommandsChanged(filteredCommands(availableCommands))
            }

            override fun onEvents(player: Player, events: Player.Events) {
                val changed = lastSourceMode != sourceMode
                lastSourceMode = sourceMode
                if (changed) listener.onAvailableCommandsChanged(this@SystemControlPlayer.availableCommands)
                val forwardedEvents = if (changed) Player.Events(
                    FlagSet.Builder().apply {
                        for (index in 0 until events.size()) add(events.get(index))
                        add(Player.EVENT_AVAILABLE_COMMANDS_CHANGED)
                    }.build(),
                ) else events
                listener.onEvents(this@SystemControlPlayer, forwardedEvents)
            }
        }
        listeners[listener] = forwarding
        super.addListener(forwarding)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)?.let { super.removeListener(it) }
    }

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        beforeQueueReplacement()
        if (mediaItems.any { it.isMixedQueueItem() }) {
            if (!beforeMixedQueueReplacement()) return
            try {
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.shuffleModeEnabled = false
                super.setMediaItems(mediaItems, startIndex, startPositionMs)
            } finally {
                afterMixedQueueReplacement()
            }
            return
        }
        super.setMediaItems(mediaItems, startIndex, startPositionMs)
    }

    override fun setMediaItems(mediaItems: List<MediaItem>) {
        beforeQueueReplacement()
        super.setMediaItems(mediaItems)
    }

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) {
        beforeQueueReplacement()
        super.setMediaItems(mediaItems, resetPosition)
    }

    override fun setMediaItem(mediaItem: MediaItem) {
        beforeQueueReplacement()
        super.setMediaItem(mediaItem)
    }

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
        beforeQueueReplacement()
        super.setMediaItem(mediaItem, startPositionMs)
    }

    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) {
        beforeQueueReplacement()
        super.setMediaItem(mediaItem, resetPosition)
    }

    override fun play() {
        onTransportAction()
        if (onStreamingPlay()) return
        prepareRadioForPlay()
        super.play()
    }

    override fun prepare() {
        val item = player.currentMediaItem
        if (isStreaming && (item?.requiresStreamResolution() == true || player.playerError != null)) return
        super.prepare()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        onTransportAction()
        if (playWhenReady && onStreamingPlay()) return
        if (playWhenReady) prepareRadioForPlay()
        super.setPlayWhenReady(playWhenReady)
    }

    override fun pause() {
        onTransportAction()
        super.pause()
    }

    override fun stop() {
        onTransportAction()
        super.stop()
    }

    private fun prepareRadioForPlay() {
        if (isPodcast && playbackState == Player.STATE_IDLE) {
            player.prepare()
            return
        }
        if (!isRadio) return
        val ended = playbackState == Player.STATE_ENDED
        val needsPrepare = ended || playerError != null || playbackState == Player.STATE_IDLE
        if (ended) {
            player.stop()
            player.seekToDefaultPosition()
        }
        if (needsPrepare) player.prepare()
    }

    override fun setRepeatMode(repeatMode: Int) {
        if (!isRadio && !isPodcast && !isStreaming && !isMixed) super.setRepeatMode(repeatMode)
    }

    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        if (!isRadio && !isPodcast && !isStreaming && !isMixed) super.setShuffleModeEnabled(shuffleModeEnabled)
    }

    override fun seekTo(positionMs: Long) {
        onTransportAction()
        if (!isRadio) super.seekTo(positionMs)
    }

    override fun seekToDefaultPosition() {
        onTransportAction()
        if (!isRadio) super.seekToDefaultPosition()
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        onTransportAction()
        if (isRadio) return
        recoverAfterFailedItemChange { super.seekToDefaultPosition(mediaItemIndex) }
    }

    override fun seekBack() {
        onTransportAction()
        if (!isRadio) super.seekBack()
    }

    override fun seekForward() {
        onTransportAction()
        if (!isRadio) super.seekForward()
    }

    override fun seekToNext() {
        onTransportAction()
        if (isRadio) return
        recoverAfterFailedItemChange { super.seekToNext() }
    }

    override fun seekToNextMediaItem() {
        onTransportAction()
        if (isRadio) return
        recoverAfterFailedItemChange { super.seekToNextMediaItem() }
    }

    override fun seekToPreviousMediaItem() {
        onTransportAction()
        if (isRadio) return
        recoverAfterFailedItemChange { super.seekToPreviousMediaItem() }
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        onTransportAction()
        if (isRadio) return
        recoverAfterFailedItemChange { super.seekTo(mediaItemIndex, positionMs) }
    }

    override fun seekToPrevious() {
        onTransportAction()
        if (isRadio) return
        when (
            systemPreviousAction(
                currentPositionMs = currentPosition,
                hasPreviousMediaItem = hasPreviousMediaItem(),
            )
        ) {
            PreviousAction.RESTART_CURRENT -> seekTo(0L)
            PreviousAction.SEEK_PREVIOUS -> seekToPreviousMediaItem()
            PreviousAction.NO_OP -> Unit
        }
    }

    private inline fun recoverAfterFailedItemChange(action: () -> Unit) {
        val failedIndex = currentMediaItemIndex
        val hadPlaybackError = playerError != null
        action()
        if (
            shouldPrepareAfterFailedItemChange(
                hadPlaybackError = hadPlaybackError,
                failedIndex = failedIndex,
                currentIndex = currentMediaItemIndex,
            )
        ) {
            prepare()
            play()
        }
    }
}

@UnstableApi
internal class BoundedRadioLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val scheme = loadErrorInfo.loadEventInfo.dataSpec.uri.scheme
        if ((scheme == "https" || scheme == "http") && loadErrorInfo.errorCount > 2) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

internal fun shouldPrepareAfterFailedItemChange(
    hadPlaybackError: Boolean,
    failedIndex: Int,
    currentIndex: Int,
): Boolean = hadPlaybackError && currentIndex >= 0 && currentIndex != failedIndex

internal fun systemPreviousAction(
    currentPositionMs: Long,
    hasPreviousMediaItem: Boolean,
): PreviousAction = when {
    currentPositionMs > PREVIOUS_RESTART_THRESHOLD_MS -> PreviousAction.RESTART_CURRENT
    hasPreviousMediaItem -> PreviousAction.SEEK_PREVIOUS
    else -> PreviousAction.NO_OP
}

internal data class RestoredQueueSelection(
    val index: Int,
    val positionMs: Long,
)

internal fun restoredQueueSelection(
    queueIds: List<String>,
    savedCurrentIndex: Int,
    restoredIds: List<String>,
    restoredDurationsMs: List<Long> = emptyList(),
    savedPositionMs: Long,
): RestoredQueueSelection {
    if (restoredIds.isEmpty()) {
        return RestoredQueueSelection(index = -1, positionMs = 0L)
    }
    val savedCurrentId = queueIds.getOrNull(savedCurrentIndex)
    val savedOccurrence = savedCurrentId?.let { mediaId ->
        queueIds.take(savedCurrentIndex + 1).count { it == mediaId }
    } ?: 0
    var restoredOccurrence = 0
    val restoredSavedIndex = restoredIds.indexOfFirst { mediaId ->
        if (mediaId != savedCurrentId) {
            false
        } else {
            restoredOccurrence++
            restoredOccurrence == savedOccurrence
        }
    }
    return if (restoredSavedIndex >= 0) {
        RestoredQueueSelection(
            index = restoredSavedIndex,
            positionMs = normalizedSeekPosition(
                requestedPositionMs = savedPositionMs,
                knownDurationMs = restoredDurationsMs.getOrNull(restoredSavedIndex),
            ),
        )
    } else {
        RestoredQueueSelection(
            index = savedCurrentIndex.coerceIn(0, restoredIds.lastIndex),
            positionMs = 0L,
        )
    }
}
