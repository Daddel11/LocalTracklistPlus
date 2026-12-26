package com.libreplayer.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.libreplayer.data.podcast.Podcast
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.data.podcast.PodcastRepository
import com.libreplayer.data.podcast.PodcastLibrary
import com.libreplayer.data.podcast.PodcastEpisodeId
import com.libreplayer.data.podcast.PodcastLookupRepository
import com.libreplayer.data.podcast.PodcastArtworkLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

data class PodcastUiState(
    val query: String = "",
    val podcasts: List<Podcast> = emptyList(),
    val selected: Podcast? = null,
    val episodes: List<PodcastEpisode> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val searched: Boolean = false,
    val favorites: List<Podcast> = emptyList(),
    val listened: Set<PodcastEpisodeId> = emptySet(),
    val libraryFailed: Boolean = false,
    val libraryReady: Boolean = false,
    val latestEpisodes: List<PodcastEpisode> = emptyList(),
    val latestLoading: Boolean = false,
    val latestFailed: Boolean = false,
    val latestLimited: Boolean = false,
)

class PodcastViewModel(private val repository: PodcastRepository, private val library: PodcastLibrary? = null) : ViewModel() {
    private val mutableState = MutableStateFlow(PodcastUiState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var latestJob: Job? = null
    private var latestVisible = false

    init {
        if (library != null) viewModelScope.launch {
            try {
                library.state.collect { saved ->
                    val changed = !state.value.libraryReady || state.value.favorites.map { it.id } != saved.favorites.map { it.id }
                    val ids = saved.favorites.map { it.id }.toSet()
                    mutableState.update { it.copy(favorites = saved.favorites, listened = saved.listened, libraryReady = true,
                        latestEpisodes = it.latestEpisodes.filter { episode -> episode.podcastId in ids }) }
                    if (changed && latestVisible) startLatest()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                mutableState.update { it.copy(libraryFailed = true) }
            }
        }
    }

    fun setFavorite(podcast: Podcast, favorite: Boolean) {
        val target = library ?: return
        viewModelScope.launch {
            try { target.setFavorite(podcast, favorite) }
            catch (e: CancellationException) { throw e } catch (_: Exception) {
                mutableState.update { it.copy(libraryFailed = true) }
            }
        }
    }

    fun markListened(episode: PodcastEpisode) {
        val target = library ?: return
        viewModelScope.launch {
            try { target.markListened(episode) }
            catch (e: CancellationException) { throw e } catch (_: Exception) {
                mutableState.update { it.copy(libraryFailed = true) }
            }
        }
    }

    fun setQuery(query: String) {
        job?.cancel()
        mutableState.update { it.copy(query = query.take(200), selected = null, podcasts = emptyList(), episodes = emptyList(), loading = false, failed = false, searched = false) }
    }

    fun search() {
        job?.cancel()
        val query = state.value.query.trim()
        if (query.isEmpty()) {
            mutableState.update { it.copy(selected = null, podcasts = emptyList(), episodes = emptyList(), loading = false, failed = false, searched = false) }
            return
        }
        mutableState.update { it.copy(selected = null, podcasts = emptyList(), episodes = emptyList(), loading = true, failed = false, searched = true) }
        job = viewModelScope.launch {
            try {
                val result = repository.search(query)
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(podcasts = result, loading = false) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    fun select(podcast: Podcast) {
        job?.cancel()
        mutableState.update { it.copy(selected = podcast, episodes = emptyList(), loading = true, failed = false) }
        job = viewModelScope.launch {
            try {
                val result = repository.episodes(podcast)
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(episodes = result, loading = false) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    fun back() {
        job?.cancel()
        mutableState.update { it.copy(selected = null, episodes = emptyList(), loading = false, failed = false) }
    }

    fun setLatestVisible(visible: Boolean) {
        if (latestVisible == visible) return
        latestVisible = visible
        if (visible) startLatest() else {
            latestJob?.cancel()
            mutableState.update { it.copy(latestLoading = false) }
        }
    }

    fun refreshLatest() {
        if (latestVisible && !state.value.latestLoading) startLatest()
    }

    private fun startLatest() {
        latestJob?.cancel()
        val allFavorites = state.value.favorites
        val favorites = allFavorites.takeLast(20)
        if (favorites.isEmpty()) {
            mutableState.update { it.copy(latestEpisodes = emptyList(), latestLoading = false, latestFailed = false, latestLimited = false) }
            return
        }
        mutableState.update { it.copy(latestLoading = true, latestFailed = false, latestLimited = allFavorites.size > favorites.size,
            latestEpisodes = it.latestEpisodes.filter { episode -> favorites.any { show -> show.id == episode.podcastId } }) }
        latestJob = viewModelScope.launch {
            val semaphore = Semaphore(4)
            val completed = withTimeoutOrNull(30_000) {
                coroutineScope {
                    favorites.forEach { podcast -> launch {
                        semaphore.withPermit {
                            try {
                                val lookup = (repository as? PodcastLookupRepository)?.lookup(podcast)
                                val episodes = lookup?.episodes ?: repository.episodes(podcast)
                                currentCoroutineContext().ensureActive()
                                mutableState.update { state -> state.copy(latestEpisodes = latestSorted(
                                    state.latestEpisodes.filterNot { it.podcastId == podcast.id } + episodes)) }
                                val artwork = lookup?.artworkUrl
                                if (podcast.artworkUrl.isNullOrBlank() && artwork != null) {
                                    try { (library as? PodcastArtworkLibrary)?.updateMissingArtwork(podcast.id, artwork) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { mutableState.update { it.copy(libraryFailed = true) } }
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { mutableState.update { it.copy(latestFailed = true) } }
                        }
                    } }
                }
                true
            }
            currentCoroutineContext().ensureActive()
            mutableState.update { it.copy(latestLoading = false, latestFailed = it.latestFailed || completed == null) }
        }
    }

    private fun latestSorted(episodes: List<PodcastEpisode>): List<PodcastEpisode> = episodes.mapNotNull { episode ->
        val date = try { Instant.parse(episode.releaseDate) } catch (_: Exception) { null }
        date?.let { episode to it }
    }.sortedByDescending { it.second }.take(50).map { it.first }

    fun retry() {
        val selected = state.value.selected
        if (selected != null) select(selected)
        else if (state.value.query.isNotBlank()) search()
        else if (!state.value.latestLoading) refreshLatest()
    }
}
