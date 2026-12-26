package com.libreplayer.ui.screens

import com.google.common.truth.Truth.assertThat
import com.libreplayer.data.genre.Genre
import com.libreplayer.data.genre.GenreArtist
import com.libreplayer.data.genre.GenreRepository
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GenreViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun teardown() { Dispatchers.resetMain() }

    @Test
    fun `stale response cannot replace selected genre`() = runTest {
        val repository = object : GenreRepository {
            override suspend fun trendingArtists(genre: Genre): List<GenreArtist> {
                if (genre == Genre.ELECTRONIC) withContext(NonCancellable) { delay(1000) }
                return listOf(GenreArtist(genre.name, genre.apiValue, "Track", 1))
            }
        }
        val vm = GenreViewModel(repository)
        runCurrent()
        vm.selectGenre(Genre.ROCK)
        advanceUntilIdle()
        assertThat(vm.state.value.genre).isEqualTo(Genre.ROCK)
        assertThat(vm.state.value.artists.single().name).isEqualTo("Rock")
        assertThat(vm.state.value.failed).isFalse()
    }

    @Test
    fun `failure can be retried`() = runTest {
        var fail = true
        val vm = GenreViewModel(object : GenreRepository {
            override suspend fun trendingArtists(genre: Genre): List<GenreArtist> {
                if (fail) throw IOException()
                return emptyList()
            }
        })
        advanceUntilIdle()
        assertThat(vm.state.value.failed).isTrue()
        fail = false
        vm.refresh()
        advanceUntilIdle()
        assertThat(vm.state.value.failed).isFalse()
        assertThat(vm.state.value.loading).isFalse()
    }
}
