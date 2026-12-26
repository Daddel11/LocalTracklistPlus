package com.libreplayer.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.libreplayer.data.genre.AudiusGenreRepository
import com.libreplayer.data.genre.Genre
import com.libreplayer.data.genre.GenreArtist
import com.libreplayer.data.genre.GenreRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GenreUiState(
    val genre: Genre = Genre.ELECTRONIC,
    val artists: List<GenreArtist> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
)

class GenreViewModel(private val repository: GenreRepository = AudiusGenreRepository()) : ViewModel() {
    private val mutableState = MutableStateFlow(GenreUiState())
    val state: StateFlow<GenreUiState> = mutableState.asStateFlow()
    private var loadJob: Job? = null

    init { refresh() }

    fun selectGenre(genre: Genre) {
        if (genre == state.value.genre) return
        mutableState.update { it.copy(genre = genre) }
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        val genre = state.value.genre
        mutableState.update { it.copy(artists = emptyList(), loading = true, failed = false) }
        loadJob = viewModelScope.launch {
            try {
                val artists = repository.trendingArtists(genre)
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(artists = artists, loading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(loading = false, failed = true) }
            }
        }
    }
}
