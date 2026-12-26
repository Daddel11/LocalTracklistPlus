package com.libreplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.libreplayer.R
import com.libreplayer.data.repository.UserPlaylist
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingTrack

@Composable
fun StreamingScreen(
    state: StreamingUiState,
    onQueryChange: (String) -> Unit,
    onProviderChange: (StreamingProvider) -> Unit,
    onSearch: () -> Unit,
    onPlay: (StreamingTrack) -> Unit,
    modifier: Modifier = Modifier,
    playlists: List<UserPlaylist> = emptyList(),
    onAddToPlaylist: (StreamingTrack, Long) -> Unit = { _, _ -> },
) {
    var selectedTrack by remember { mutableStateOf<StreamingTrack?>(null) }
    selectedTrack?.let { track ->
        AlertDialog(
            onDismissRequest = { selectedTrack = null },
            title = { Text(stringResource(R.string.streaming_choose_playlist)) },
            text = {
                if (playlists.isEmpty()) {
                    Text(stringResource(R.string.streaming_no_playlists))
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(playlists, key = { it.id }) { playlist ->
                            TextButton(
                                onClick = {
                                    selectedTrack = null
                                    onAddToPlaylist(track, playlist.id)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(playlist.name) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { selectedTrack = null }) {
                    Text(stringResource(R.string.streaming_cancel))
                }
            },
        )
    }
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(stringResource(R.string.streaming_title), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(R.string.streaming_restrictions), style = MaterialTheme.typography.bodySmall)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StreamingProvider.entries.forEach { provider ->
                        FilterChip(
                            selected = state.provider == provider,
                            onClick = { onProviderChange(provider) },
                            label = { Text(stringResource(if (provider == StreamingProvider.YOUTUBE) R.string.streaming_youtube else R.string.streaming_soundcloud)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.streaming_search_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                )
                Button(onClick = onSearch, enabled = state.query.isNotBlank() && !state.isSearching) {
                    Text(stringResource(R.string.streaming_search))
                }
            }
            if (state.isSearching || state.resolvingTrack != null) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }
            if (state.searchFailed || state.resolveFailed) {
                item {
                    Text(
                        stringResource(if (state.searchFailed) R.string.streaming_search_error else R.string.streaming_resolve_error),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (state.hasSearched && state.tracks.isEmpty()) {
                item { Text(stringResource(R.string.streaming_no_results)) }
            }
            items(state.tracks) { track ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(track.title, style = MaterialTheme.typography.titleMedium)
                        Text(track.artist, style = MaterialTheme.typography.bodyMedium)
                        track.durationMs?.let { duration ->
                            val seconds = duration / 1000
                            Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    IconButton(onClick = { onPlay(track) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.streaming_play, track.title))
                    }
                    IconButton(onClick = { selectedTrack = track }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.streaming_add_to_playlist, track.title))
                    }
                }
            }
        }
    }
}
