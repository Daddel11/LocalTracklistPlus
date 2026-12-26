package com.libreplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.libreplayer.R
import com.libreplayer.data.repository.AppSettings
import com.libreplayer.data.repository.PlaybackUiState
import com.libreplayer.media.playback.queueOccurrenceKey
import com.libreplayer.ui.components.ArtworkVariant
import com.libreplayer.ui.components.ArtworkThumbnail
import com.libreplayer.ui.components.DividerItem
import com.libreplayer.ui.components.EmptyState
import com.libreplayer.ui.components.SongRow
import com.libreplayer.util.formatDuration
import com.libreplayer.util.formatRemainingDuration

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    playbackState: PlaybackUiState,
    settings: AppSettings,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenAudioDetails: (String) -> Unit,
) {
    if (playbackState.currentRadio != null) {
        RadioNowPlayingScreen(playbackState, onBack, onTogglePlayPause)
        return
    }
    if (playbackState.currentPodcast != null) {
        PodcastNowPlayingScreen(playbackState, onBack, onTogglePlayPause, onSeekTo)
        return
    }
    if (playbackState.currentStream != null) {
        StreamNowPlayingScreen(playbackState, onBack, onTogglePlayPause, onSeekTo, onSkipPrevious, onSkipNext)
        return
    }
    val song = playbackState.currentSong
    if (song == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Now Playing") },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                )
            },
        ) { padding ->
            EmptyState(
                title = "Nothing loaded",
                message = playbackState.errorMessage ?: "Pick a song from your local library to start playback.",
                modifier = Modifier.padding(padding),
            )
        }
        return
    }

    var sliderValue by remember(song.id) { mutableFloatStateOf(playbackState.positionMs.toFloat()) }
    var dragging by remember { mutableStateOf(false) }

    LaunchedEffect(playbackState.positionMs, song.id, dragging) {
        if (!dragging) {
            sliderValue = playbackState.positionMs.toFloat()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now Playing") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    NowPlayingMoreMenu(
                        onOpenAudioDetails = { onOpenAudioDetails(song.id) },
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            ArtworkThumbnail(
                artworkUri = song.artworkUri,
                fallbackArtworkUri = song.contentUri,
                sourceRevisionEpochSeconds = song.dateModifiedEpochSeconds,
                fallbackText = displayTitle(song, settings),
                variant = ArtworkVariant.FULL,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(max = 320.dp),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = displayTitle(song, settings),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${song.resolvedArtist} - ${song.resolvedAlbum}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                playbackState.errorMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Slider(
                value = sliderValue.coerceAtLeast(0f),
                onValueChange = {
                    dragging = true
                    sliderValue = it
                },
                onValueChangeFinished = {
                    onSeekTo(sliderValue.toLong())
                    dragging = false
                },
                valueRange = 0f..playbackState.durationMs.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatDuration(sliderValue.toLong()))
                Text(formatRemainingDuration(sliderValue.toLong(), playbackState.durationMs))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleShuffle, enabled = !playbackState.isMixedQueue) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "Toggle shuffle",
                        tint = if (playbackState.shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = onSkipPrevious) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous")
                }
                Button(onClick = onTogglePlayPause) {
                    Icon(
                        imageVector = if (playbackState.primaryControlShowsPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playbackState.primaryControlShowsPause) "Pause" else "Play",
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(if (playbackState.primaryControlShowsPause) "Pause" else "Play")
                }
                IconButton(onClick = onSkipNext) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next")
                }
                IconButton(onClick = onCycleRepeatMode, enabled = !playbackState.isMixedQueue) {
                    Icon(
                        imageVector = when (playbackState.repeatMode) {
                            Player.REPEAT_MODE_ONE -> Icons.Filled.RepeatOne
                            else -> Icons.Filled.Repeat
                        },
                        contentDescription = "Repeat mode",
                        tint = if (playbackState.repeatMode == Player.REPEAT_MODE_OFF) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (song.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (song.isFavorite) "Remove favorite" else "Add favorite",
                    )
                }
                IconButton(onClick = onOpenQueue, enabled = !playbackState.isMixedQueue) {
                    Icon(Icons.Filled.QueueMusic, contentDescription = "Open queue")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreamNowPlayingScreen(state: PlaybackUiState, onBack: () -> Unit, onToggle: () -> Unit, onSeek: (Long) -> Unit, onPrevious: () -> Unit, onNext: () -> Unit) {
    val track = state.currentStream ?: return
    var slider by remember(track.provider, track.id) { mutableFloatStateOf(state.positionMs.toFloat()) }
    var dragging by remember(track.provider, track.id) { mutableStateOf(false) }
    LaunchedEffect(state.positionMs, track.provider, track.id, dragging) {
        if (!dragging) slider = state.positionMs.toFloat()
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Now Playing") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }) }) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ArtworkThumbnail(artworkUri = null, fallbackText = track.title, variant = ArtworkVariant.FULL,
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).height(240.dp))
            Text(track.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(track.artist, style = MaterialTheme.typography.bodyLarge)
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (state.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Slider(value = slider.coerceIn(0f, state.durationMs.coerceAtLeast(1L).toFloat()),
                onValueChange = { dragging = true; slider = it },
                onValueChangeFinished = { onSeek(slider.toLong()); dragging = false },
                enabled = state.durationMs > 0L,
                valueRange = 0f..state.durationMs.coerceAtLeast(1L).toFloat(), modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(slider.toLong()))
                Text(formatRemainingDuration(slider.toLong(), state.durationMs))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.isMixedQueue) IconButton(onClick = onPrevious) { Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous") }
                Button(onClick = onToggle) { Text(if (state.primaryControlShowsPause) "Pause" else if (state.errorMessage != null) "Retry" else "Play") }
                if (state.isMixedQueue) IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, contentDescription = "Next") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PodcastNowPlayingScreen(state: PlaybackUiState, onBack: () -> Unit, onToggle: () -> Unit, onSeek: (Long) -> Unit) {
    val episode = state.currentPodcast ?: return
    var slider by remember(episode.id) { mutableFloatStateOf(state.positionMs.toFloat()) }
    var dragging by remember(episode.id) { mutableStateOf(false) }
    LaunchedEffect(state.positionMs, episode.id, dragging) {
        if (!dragging) slider = state.positionMs.toFloat()
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Podcast") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }) }) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ArtworkThumbnail(artworkUri = null, fallbackText = episode.title, variant = ArtworkVariant.FULL,
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).height(240.dp))
            Text(episode.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(episode.podcastTitle, style = MaterialTheme.typography.bodyLarge)
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (state.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Slider(value = slider.coerceIn(0f, state.durationMs.coerceAtLeast(1L).toFloat()),
                onValueChange = { dragging = true; slider = it },
                onValueChangeFinished = { onSeek(slider.toLong()); dragging = false },
                enabled = state.durationMs > 0L,
                valueRange = 0f..state.durationMs.coerceAtLeast(1L).toFloat(), modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(slider.toLong()))
                Text(formatRemainingDuration(slider.toLong(), state.durationMs))
            }
            Button(onClick = onToggle) { Text(if (state.primaryControlShowsPause) "Pause" else if (state.errorMessage != null) "Retry" else "Play") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadioNowPlayingScreen(
    state: PlaybackUiState,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
) {
    val station = state.currentRadio ?: return
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.radio_player_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.radio_player_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Radio,
                contentDescription = stringResource(R.string.radio_player_icon),
                modifier = Modifier.size(144.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = station.name,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(stringResource(R.string.radio_player_live), style = MaterialTheme.typography.titleMedium)
            val controlLabel = stringResource(
                if (state.primaryControlShowsPause) R.string.radio_player_pause else R.string.radio_player_play,
            )
            Button(onClick = onTogglePlayPause) {
                Icon(
                    if (state.primaryControlShowsPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                )
                Spacer(Modifier.size(8.dp))
                Text(controlLabel)
            }
            if (state.errorMessage != null) {
                Text(
                    text = stringResource(R.string.radio_player_error, state.errorMessage),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                TextButton(onClick = onTogglePlayPause) {
                    Text(stringResource(R.string.radio_player_retry))
                }
            } else if (state.isLoading || state.playbackState == Player.STATE_BUFFERING) {
                Text(
                    stringResource(R.string.radio_player_buffering),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                Text(stringResource(
                    if (state.primaryControlShowsPause) R.string.radio_player_playing else R.string.radio_player_paused,
                ))
            }
            if (station.countryCode.isNotBlank()) {
                Text(stringResource(R.string.radio_player_country, station.countryCode))
            }
            if (station.language.isNotBlank()) {
                Text(stringResource(R.string.radio_player_language, station.language))
            }
            if (station.tags.isNotBlank()) {
                Text(stringResource(R.string.radio_player_tags, station.tags))
            }
            if (station.codec.isNotBlank()) {
                Text(stringResource(R.string.radio_player_codec, station.codec))
            }
            if (station.bitrate > 0) {
                Text(stringResource(R.string.radio_player_bitrate, station.bitrate))
            }
            Text(stringResource(R.string.radio_player_source))
            Text(stringResource(
                if (station.streamUrl.startsWith("https://", ignoreCase = true)) {
                    R.string.radio_player_https
                } else {
                    R.string.radio_player_no_https
                },
            ))
        }
    }
}

@Composable
private fun NowPlayingMoreMenu(
    onOpenAudioDetails: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Audio details") },
                onClick = {
                    onOpenAudioDetails()
                    expanded = false
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackQueueScreen(
    playbackState: PlaybackUiState,
    settings: AppSettings,
    onBack: () -> Unit,
    onPlaySongAt: (Int) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Queue") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        val contentPadding = secondaryScreenContentPadding(scaffoldPadding = padding)
        if (playbackState.currentRadio != null) {
            EmptyState(
                title = stringResource(R.string.radio_player_live),
                message = stringResource(R.string.radio_player_queue_message),
                modifier = Modifier.padding(contentPadding),
            )
        } else if (playbackState.queue.isEmpty()) {
            EmptyState(
                title = "Queue is empty",
                message = "Start playback from the library to see the current queue.",
                modifier = Modifier.padding(contentPadding),
            )
        } else {
            LazyColumn(contentPadding = contentPadding) {
                itemsIndexed(
                    playbackState.queue,
                    key = { index, song -> queueOccurrenceKey(index, song.id) },
                ) { index, song ->
                    SongRow(
                        title = displayTitle(song, settings),
                        subtitle = displaySubtitle(song),
                        supportingText = if (index == playbackState.currentIndex) "Playing now" else null,
                        durationMs = song.durationMs,
                        artworkUri = song.artworkUri,
                        fallbackArtworkUri = song.contentUri,
                        sourceRevisionEpochSeconds = song.dateModifiedEpochSeconds,
                        onClick = { onPlaySongAt(index) },
                    )
                    DividerItem()
                }
            }
        }
    }
}

