package com.libreplayer.ui.screens

import com.google.common.truth.Truth.assertThat
import com.libreplayer.streaming.ResolvedStream
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingRepository
import com.libreplayer.streaming.StreamingTrack
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<StreamingRepository>()
    private val track = StreamingTrack(StreamingProvider.SOUNDCLOUD, "artist/song", "Song", "Artist", "https://soundcloud.com/artist/song", null)

    @Before
    fun setUp() { Dispatchers.setMain(dispatcher) }

    @After
    fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun `search uses selected provider and trimmed query`() = runTest(dispatcher) {
        coEvery { repository.search(StreamingProvider.SOUNDCLOUD, "song") } returns listOf(track)
        val vm = StreamingViewModel(repository)
        vm.setProvider(StreamingProvider.SOUNDCLOUD)
        vm.setQuery(" song ")
        vm.search()
        assertThat(vm.state.value.isSearching).isTrue()
        runCurrent()
        assertThat(vm.state.value.tracks).containsExactly(track)
        assertThat(vm.state.value.hasSearched).isTrue()
        coVerify(exactly = 1) { repository.search(StreamingProvider.SOUNDCLOUD, "song") }
    }

    @Test
    fun `blank search does not access repository`() = runTest(dispatcher) {
        val vm = StreamingViewModel(repository)
        vm.setQuery("  ")
        vm.search()
        runCurrent()
        coVerify(exactly = 0) { repository.search(any(), any()) }
        assertThat(vm.state.value.isSearching).isFalse()
    }

    @Test
    fun `search and resolve failures are exposed without playback`() = runTest(dispatcher) {
        coEvery { repository.search(any(), any()) } throws IOException()
        coEvery { repository.resolve(track) } throws IOException()
        val vm = StreamingViewModel(repository)
        vm.setQuery("song")
        vm.search()
        runCurrent()
        assertThat(vm.state.value.searchFailed).isTrue()
        var played = false
        vm.play(track) { _, _ -> played = true }
        runCurrent()
        assertThat(vm.state.value.resolveFailed).isTrue()
        assertThat(vm.state.value.resolvingTrack).isNull()
        assertThat(played).isFalse()
    }

    @Test
    fun `play returns resolved stream with selected track`() = runTest(dispatcher) {
        val stream = ResolvedStream("https://example.com/audio", "audio/mpeg")
        coEvery { repository.resolve(track) } returns stream
        val vm = StreamingViewModel(repository)
        var played: Pair<StreamingTrack, ResolvedStream>? = null
        vm.play(track) { selected, resolved -> played = selected to resolved }
        assertThat(vm.state.value.resolvingTrack).isEqualTo(track)
        runCurrent()
        assertThat(played).isEqualTo(track to stream)
        assertThat(vm.state.value.resolvingTrack).isNull()
    }

    @Test
    fun `provider change discards a non cooperative search and resolve`() = runTest(dispatcher) {
        val searchGate = CompletableDeferred<Unit>()
        val resolveGate = CompletableDeferred<Unit>()
        coEvery { repository.search(any(), any()) } coAnswers {
            withContext(NonCancellable) { searchGate.await() }
            listOf(track)
        }
        coEvery { repository.resolve(track) } coAnswers {
            withContext(NonCancellable) { resolveGate.await() }
            ResolvedStream("https://example.com/audio", "audio/mpeg")
        }
        val vm = StreamingViewModel(repository)
        vm.setQuery("song")
        vm.search()
        var played = false
        vm.play(track) { _, _ -> played = true }
        runCurrent()
        vm.setProvider(StreamingProvider.SOUNDCLOUD)
        searchGate.complete(Unit)
        resolveGate.complete(Unit)
        runCurrent()
        assertThat(vm.state.value.tracks).isEmpty()
        assertThat(vm.state.value.isSearching).isFalse()
        assertThat(vm.state.value.resolvingTrack).isNull()
        assertThat(played).isFalse()
    }
}
