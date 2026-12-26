package com.libreplayer.ui.screens

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun teardown() { Dispatchers.resetMain() }

    @Test fun `move passes raw positions to repository`() = runTest(dispatcher) {
        val viewModel = PlaylistDetailViewModel()
        var moved: Triple<Long, Int, Int>? = null
        viewModel.move(7, 3, 1) { id, from, to -> moved = Triple(id, from, to) }
        runCurrent()
        assertThat(moved).isEqualTo(Triple(7L, 3, 1))
        assertThat(viewModel.message.value).isNull()
    }

    @Test fun `move failure is shown and next successful move clears it`() = runTest(dispatcher) {
        val viewModel = PlaylistDetailViewModel()
        viewModel.move(7, 1, 3) { _, _, _ -> throw IOException() }
        runCurrent()
        assertThat(viewModel.message.value).contains("Could not reorder")
        viewModel.move(7, 1, 3) { _, _, _ -> }
        runCurrent()
        assertThat(viewModel.message.value).isNull()
    }
}
