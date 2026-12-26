package com.libreplayer.ui.screens

import com.google.common.truth.Truth.assertThat
import com.libreplayer.data.podcast.Podcast
import com.libreplayer.data.podcast.PodcastRepository
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.data.podcast.PodcastEpisodeId
import com.libreplayer.data.podcast.PodcastLibrary
import com.libreplayer.data.podcast.PodcastLibraryState
import com.libreplayer.data.podcast.PodcastLookupRepository
import com.libreplayer.data.podcast.PodcastLookup
import com.libreplayer.data.podcast.PodcastArtworkLibrary
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.coVerify
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PodcastViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<PodcastRepository>()

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun `search selection failure retry and back preserve results`() = runTest(dispatcher) {
        val podcast = Podcast(42, "Example", "Host")
        coEvery { repository.search("example") } returns listOf(podcast)
        coEvery { repository.episodes(podcast) } throws IOException("offline")
        val vm = PodcastViewModel(repository)
        vm.setQuery("example")
        vm.search()
        assertThat(vm.state.value.loading).isTrue()
        advanceUntilIdle()
        assertThat(vm.state.value.podcasts).containsExactly(podcast)
        vm.select(podcast)
        advanceUntilIdle()
        assertThat(vm.state.value.failed).isTrue()
        coEvery { repository.episodes(podcast) } returns emptyList()
        vm.retry()
        advanceUntilIdle()
        assertThat(vm.state.value.failed).isFalse()
        assertThat(vm.state.value.selected).isEqualTo(podcast)
        vm.back()
        assertThat(vm.state.value.podcasts).containsExactly(podcast)
    }

    @Test fun `only explicit playback marker marks episode and favorites survive browsing`() = runTest(dispatcher) {
        val podcast = Podcast(42, "Example", "Host")
        val episode = PodcastEpisode(99, 42, "Example", "Episode", "https://media.simplecast.com/a.mp3", "", null)
        val library = object : PodcastLibrary {
            override val state = MutableStateFlow(PodcastLibraryState())
            override suspend fun setFavorite(podcast: Podcast, favorite: Boolean) {
                state.value = state.value.copy(favorites = if (favorite) listOf(podcast) else emptyList())
            }
            override suspend fun markListened(episode: PodcastEpisode) {
                state.value = state.value.copy(listened = state.value.listened + PodcastEpisodeId(episode.podcastId, episode.id))
            }
        }
        coEvery { repository.search("example") } returns listOf(podcast)
        coEvery { repository.episodes(podcast) } returns listOf(episode)
        val vm = PodcastViewModel(repository, library)
        advanceUntilIdle()
        vm.setFavorite(podcast, true)
        vm.setQuery("example")
        vm.search()
        advanceUntilIdle()
        vm.select(podcast)
        advanceUntilIdle()
        assertThat(vm.state.value.favorites).containsExactly(podcast)
        assertThat(vm.state.value.listened).isEmpty()
        vm.markListened(episode)
        advanceUntilIdle()
        assertThat(vm.state.value.listened).containsExactly(PodcastEpisodeId(42, 99))
        vm.back()
        vm.setFavorite(podcast, false)
        advanceUntilIdle()
        assertThat(vm.state.value.favorites).isEmpty()
        assertThat(vm.state.value.listened).containsExactly(PodcastEpisodeId(42, 99))
    }

    @Test fun `latest feed sorts valid dates isolates failures and ignores listened updates`() = runTest(dispatcher) {
        val first = Podcast(1, "First", "Host")
        val second = Podcast(2, "Second", "Host")
        val library = object : PodcastLibrary {
            override val state = MutableStateFlow(PodcastLibraryState(favorites = listOf(first, second)))
            override suspend fun setFavorite(podcast: Podcast, favorite: Boolean) { }
            override suspend fun markListened(episode: PodcastEpisode) {
                state.value = state.value.copy(listened = setOf(PodcastEpisodeId(episode.podcastId, episode.id)))
            }
        }
        fun episode(id: Long, date: String) = PodcastEpisode(id, 1, "First", "Episode $id", "https://media.simplecast.com/a.mp3", date, null)
        coEvery { repository.episodes(first) } returns listOf(episode(1, "2024-01-01T00:00:00Z"), episode(2, "invalid"), episode(3, "2025-01-01T00:00:00Z"))
        coEvery { repository.episodes(second) } throws IOException("offline")
        val vm = PodcastViewModel(repository, library)
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.episodes(any()) }
        vm.setLatestVisible(true)
        advanceUntilIdle()
        assertThat(vm.state.value.latestEpisodes.map { it.id }).containsExactly(3L, 1L).inOrder()
        assertThat(vm.state.value.latestFailed).isTrue()
        assertThat(vm.state.value.favorites).containsExactly(first, second).inOrder()
        vm.markListened(episode(3, "2025-01-01T00:00:00Z"))
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.episodes(first) }
        vm.retry()
        advanceUntilIdle()
        coVerify(exactly = 2) { repository.episodes(first) }
        library.state.value = library.state.value.copy(favorites = listOf(second))
        advanceUntilIdle()
        assertThat(vm.state.value.latestEpisodes).isEmpty()
        vm.setLatestVisible(false)
        library.state.value = library.state.value.copy(favorites = listOf(first))
        advanceUntilIdle()
        coVerify(exactly = 2) { repository.episodes(first) }
        vm.setLatestVisible(true)
        advanceUntilIdle()
        coVerify(exactly = 3) { repository.episodes(first) }
    }

    @Test fun `latest fetches at most four shows concurrently and limits results`() = runTest(dispatcher) {
        val shows = (1L..8L).map { Podcast(it, "Show $it", "Host") }
        val library = object : PodcastLibrary {
            override val state = MutableStateFlow(PodcastLibraryState(favorites = shows))
            override suspend fun setFavorite(podcast: Podcast, favorite: Boolean) { }
            override suspend fun markListened(episode: PodcastEpisode) { }
        }
        var active = 0
        var peak = 0
        coEvery { repository.episodes(any()) } coAnswers {
            val show = firstArg<Podcast>()
            active++
            peak = maxOf(peak, active)
            delay(10)
            active--
            (1L..10L).map { PodcastEpisode(it, show.id, show.title, "Episode", "", "2025-01-01T00:00:00Z", null) }
        }
        val vm = PodcastViewModel(repository, library)
        advanceUntilIdle()
        vm.setLatestVisible(true)
        advanceUntilIdle()
        assertThat(peak).isEqualTo(4)
        assertThat(vm.state.value.latestEpisodes).hasSize(50)
    }

    @Test fun `feed caps favorites publishes early and times out slow shows`() = runTest(dispatcher) {
        val shows = (1L..30L).map { Podcast(it, "Show $it", "Host") }
        val library = object : PodcastLibrary {
            override val state = MutableStateFlow(PodcastLibraryState(favorites = shows))
            override suspend fun setFavorite(podcast: Podcast, favorite: Boolean) { }
            override suspend fun markListened(episode: PodcastEpisode) { }
        }
        coEvery { repository.episodes(any()) } coAnswers {
            val show = firstArg<Podcast>()
            if (show.id != 11L) delay(60_000)
            listOf(PodcastEpisode(show.id, show.id, show.title, "Episode", "", "2025-01-01T00:00:00Z", null))
        }
        val vm = PodcastViewModel(repository, library)
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.episodes(any()) }
        vm.setLatestVisible(true)
        runCurrent()
        assertThat(vm.state.value.latestEpisodes.map { it.podcastId }).containsExactly(11L)
        assertThat(vm.state.value.latestLoading).isTrue()
        assertThat(vm.state.value.latestLimited).isTrue()
        advanceTimeBy(30_000)
        runCurrent()
        assertThat(vm.state.value.latestLoading).isFalse()
        assertThat(vm.state.value.latestFailed).isTrue()
        assertThat(vm.state.value.latestEpisodes.map { it.podcastId }).containsExactly(11L)
        coVerify(exactly = 0) { repository.episodes(shows.first()) }
        vm.setLatestVisible(false)
        vm.refreshLatest()
        runCurrent()
        coVerify(exactly = 1) { repository.episodes(shows[10]) }
    }

    @Test fun `lookup artwork update does not trigger a feed refresh`() = runTest(dispatcher) {
        val show = Podcast(1, "Show", "Host")
        val library = object : PodcastLibrary, PodcastArtworkLibrary {
            override val state = MutableStateFlow(PodcastLibraryState(favorites = listOf(show)))
            override suspend fun setFavorite(podcast: Podcast, favorite: Boolean) { }
            override suspend fun markListened(episode: PodcastEpisode) { }
            override suspend fun updateMissingArtwork(podcastId: Long, artworkUrl: String) {
                state.value = state.value.copy(favorites = listOf(show.copy(artworkUrl = artworkUrl)))
            }
        }
        var calls = 0
        val source = object : PodcastRepository, PodcastLookupRepository {
            override suspend fun search(query: String) = emptyList<Podcast>()
            override suspend fun episodes(podcast: Podcast) = emptyList<PodcastEpisode>()
            override suspend fun lookup(podcast: Podcast): PodcastLookup {
                calls++
                return PodcastLookup(emptyList(), "https://example.com/art.jpg")
            }
        }
        val vm = PodcastViewModel(source, library)
        advanceUntilIdle()
        vm.setLatestVisible(true)
        advanceUntilIdle()
        assertThat(vm.state.value.favorites.single().artworkUrl).isEqualTo("https://example.com/art.jpg")
        assertThat(calls).isEqualTo(1)
    }
}
