package com.libreplayer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.libreplayer.R
import com.libreplayer.data.podcast.Podcast
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.data.podcast.PodcastEpisodeId
import com.libreplayer.data.podcast.PodcastArtwork

@Composable
fun PodcastScreen(
    state: PodcastUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectPodcast: (Podcast) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayEpisode: (PodcastEpisode) -> Unit,
    onFavoriteChange: ((Podcast, Boolean) -> Unit)? = null,
    favoritesOnly: Boolean = false,
    onRefreshLatest: () -> Unit = onRetry,
) {
    BackHandler(enabled = state.selected != null, onBack = onBack)
    Surface(color = MaterialTheme.colorScheme.background) {
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(stringResource(if (favoritesOnly) R.string.podcast_favorites_title else R.string.podcast_title), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
                if (!favoritesOnly) Text(stringResource(R.string.podcast_privacy), style = MaterialTheme.typography.bodySmall)
            }
            if (state.libraryFailed) item {
                Text(stringResource(R.string.podcast_library_error), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (state.selected == null && !favoritesOnly) {
                item {
                    OutlinedTextField(value = state.query, onValueChange = onQueryChange, label = { Text(stringResource(R.string.podcast_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = onSearch, enabled = state.query.isNotBlank() && !state.loading) { Text(stringResource(R.string.podcast_search_button)) }
                }
            } else if (state.selected != null) {
                item {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.podcast_back)) }
                    PodcastImage(state.selected.artworkUrl)
                    Text(state.selected.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                    FavoriteButton(state.selected, state, onFavoriteChange)
                }
            }
            if (state.loading && (!favoritesOnly || state.selected != null)) item {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.podcast_loading), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (state.failed && (!favoritesOnly || state.selected != null)) item {
                Text(stringResource(R.string.podcast_error), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                TextButton(onClick = onRetry) { Text(stringResource(R.string.podcast_retry)) }
            }
            if (!state.loading && !state.failed && state.selected != null && state.episodes.isEmpty() ||
                !favoritesOnly && !state.loading && !state.failed && state.selected == null && state.searched && state.podcasts.isEmpty()) {
                item { Text(stringResource(R.string.podcast_empty)) }
            }
            if (favoritesOnly && state.selected == null && state.libraryReady && state.favorites.isEmpty()) {
                item { Text(stringResource(R.string.podcast_favorites_empty)) }
            }
            if (state.selected == null && (favoritesOnly || state.query.isBlank()) && state.favorites.isNotEmpty()) {
                item { Text(stringResource(R.string.podcast_latest_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }) }
                if (state.latestLimited) item { Text(stringResource(R.string.podcast_latest_limited), style = MaterialTheme.typography.bodySmall) }
                if (state.latestLoading) item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.podcast_loading), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (state.latestFailed) item {
                    Text(stringResource(R.string.podcast_latest_error), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton(onClick = onRefreshLatest) { Text(stringResource(R.string.podcast_retry)) }
                }
                if (!state.latestLoading && !state.latestFailed && state.latestEpisodes.isEmpty()) item { Text(stringResource(R.string.podcast_latest_empty)) }
                items(state.latestEpisodes, key = { "latest:${it.podcastId}:${it.id}" }) { episode ->
                    EpisodeRow(episode, state, onPlayEpisode, showPodcast = true)
                }
            }
            if (state.selected == null) {
                items(if (favoritesOnly) state.favorites else state.podcasts, key = { "podcast:${it.id}" }) { podcast ->
                    Column {
                        PodcastImage(podcast.artworkUrl)
                        TextButton(onClick = { onSelectPodcast(podcast) }) { Text(podcast.title) }
                        Text(podcast.author, style = MaterialTheme.typography.bodySmall)
                        FavoriteButton(podcast, state, onFavoriteChange)
                    }
                }
            } else {
                items(state.episodes, key = { "episode:${it.id}" }) { episode ->
                    EpisodeRow(episode, state, onPlayEpisode, showPodcast = false)
                }
            }
        }
    }
}

@Composable
private fun PodcastImage(url: String?) {
    val bitmap = produceState<android.graphics.Bitmap?>(initialValue = null, key1 = url) {
        value = null
        value = url?.let { PodcastArtwork.load(it) }
    }.value
    if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(72.dp))
}

@Composable
private fun EpisodeRow(episode: PodcastEpisode, state: PodcastUiState, onPlayEpisode: (PodcastEpisode) -> Unit, showPodcast: Boolean) {
    Column {
        if (showPodcast) {
            PodcastImage(state.favorites.firstOrNull { it.id == episode.podcastId }?.artworkUrl)
            Text(episode.podcastTitle, style = MaterialTheme.typography.bodySmall)
        }
        Row {
            Text(episode.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (PodcastEpisodeId(episode.podcastId, episode.id) in state.listened) {
                Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.podcast_listened))
            }
        }
        if (episode.releaseDate.isNotBlank()) Text(episode.releaseDate.take(10), style = MaterialTheme.typography.bodySmall)
        if (episode.isPlayable) {
            Button(onClick = { onPlayEpisode(episode) }) { Text(stringResource(R.string.podcast_play)) }
        } else {
            Text(stringResource(R.string.podcast_unavailable), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FavoriteButton(podcast: Podcast, state: PodcastUiState, onFavoriteChange: ((Podcast, Boolean) -> Unit)?) {
    val favorite = state.favorites.any { it.id == podcast.id }
    IconButton(onClick = { onFavoriteChange?.invoke(podcast, !favorite) }, enabled = onFavoriteChange != null && state.libraryReady) {
        Icon(if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = stringResource(if (favorite) R.string.podcast_unfavorite else R.string.podcast_favorite))
    }
}

@Composable
fun PodcastFavoritesScreen(
    state: PodcastUiState,
    onSelectPodcast: (Podcast) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayEpisode: (PodcastEpisode) -> Unit,
    onFavoriteChange: (Podcast, Boolean) -> Unit,
    onRefreshLatest: () -> Unit = onRetry,
) {
    PodcastScreen(state, {}, {}, onSelectPodcast, onBack, onRetry, onPlayEpisode, onFavoriteChange, favoritesOnly = true, onRefreshLatest = onRefreshLatest)
}
