package com.libreplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.libreplayer.R
import com.libreplayer.data.genre.Genre

@Composable
fun GenreScreen(
    state: GenreUiState,
    onGenreSelected: (Genre) -> Unit,
    onRetry: () -> Unit,
    onSearchArtist: (String) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(stringResource(R.string.genre_title), style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.genre_description), style = MaterialTheme.typography.bodySmall)
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Genre.entries.toList()) { genre ->
                        FilterChip(selected = state.genre == genre, onClick = { onGenreSelected(genre) },
                            label = { Text(genre.apiValue) })
                    }
                }
            }
            when {
                state.loading -> item { CircularProgressIndicator() }
                state.failed -> item {
                    Column {
                        Text(stringResource(R.string.genre_error))
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.genre_retry)) }
                    }
                }
                state.artists.isEmpty() -> item { Text(stringResource(R.string.genre_empty)) }
                else -> items(state.artists, key = { it.id }) { artist ->
                    Column(modifier = Modifier.fillMaxWidth().clickable { onSearchArtist(artist.name) }.padding(vertical = 8.dp)) {
                        Text(artist.name, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.genre_ranked_track, artist.trackRank, artist.trackTitle),
                            style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.genre_search_artist), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
