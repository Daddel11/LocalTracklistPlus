package com.libreplayer.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.libreplayer.streaming.ResolvedStream
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingRepository
import com.libreplayer.streaming.StreamingTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StreamingUiState(
    val query: String = "",
    val provider: StreamingProvider = StreamingProvider.YOUTUBE,
    val tracks: List<StreamingTrack> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val searchFailed: Boolean = false,
    val resolvingTrack: StreamingTrack? = null,
    val resolveFailed: Boolean = false,
)

class StreamingViewModel(private val repository: StreamingRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(StreamingUiState())
    val state = mutableState.asStateFlow()
    private var searchJob: Job? = null
    private var resolveJob: Job? = null

    fun setQuery(query: String) {
        if (query == state.value.query) return
        invalidateRequests()
        mutableState.update { it.copy(query = query, tracks = emptyList(), isSearching = false, hasSearched = false, searchFailed = false, resolvingTrack = null, resolveFailed = false) }
    }

    fun setProvider(provider: StreamingProvider) {
        if (provider == state.value.provider) return
        invalidateRequests()
        mutableState.update { it.copy(provider = provider, tracks = emptyList(), isSearching = false, hasSearched = false, searchFailed = false, resolvingTrack = null, resolveFailed = false) }
    }

    fun search() {
        invalidateRequests()
        val query = state.value.query.trim()
        val provider = state.value.provider
        mutableState.update { it.copy(tracks = emptyList(), isSearching = query.isNotEmpty(), hasSearched = false, searchFailed = false, resolvingTrack = null, resolveFailed = false) }
        if (query.isEmpty()) return
        searchJob = viewModelScope.launch {
            try {
                val tracks = repository.search(provider, query)
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(tracks = tracks, isSearching = false, hasSearched = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(isSearching = false, searchFailed = true) }
            }
        }
    }

    fun play(track: StreamingTrack, onPlay: (StreamingTrack, ResolvedStream) -> Unit) {
        resolveJob?.cancel()
        mutableState.update { it.copy(resolvingTrack = track, resolveFailed = false) }
        resolveJob = viewModelScope.launch {
            val stream = try {
                repository.resolve(track).also { currentCoroutineContext().ensureActive() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(resolvingTrack = null, resolveFailed = true) }
                return@launch
            }
            mutableState.update { it.copy(resolvingTrack = null) }
            onPlay(track, stream)
        }
    }

    private fun invalidateRequests() {
        searchJob?.cancel()
        resolveJob?.cancel()
    }
}
