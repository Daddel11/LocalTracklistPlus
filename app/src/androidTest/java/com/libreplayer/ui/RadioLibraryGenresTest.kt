package com.libreplayer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.libreplayer.R
import com.libreplayer.data.radio.RadioFilters
import com.libreplayer.data.repository.PlaybackUiState
import com.libreplayer.ui.screens.RadioScreen
import com.libreplayer.ui.screens.RadioUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadioLibraryGenresTest {
    @get:Rule val compose = createComposeRule()
    private val resources get() = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val verticalScroll = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    @Test
    fun genreMenuSelectsAndClearsGeneralAndElectronicGenres() {
        var state by mutableStateOf(RadioUiState(isLoading = false))
        val selected = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                RadioScreen(
                    state = state,
                    playbackState = PlaybackUiState(),
                    onQueryChange = { state = state.copy(filters = state.filters.copy(query = it)) },
                    onGenreChange = {
                        selected.add(it)
                        state = state.copy(filters = state.filters.copy(genre = it))
                    },
                    onCountryChange = {}, onLanguageChange = {}, onRetry = {}, onPlay = {},
                    onToggleFavorite = {}, onShowFavorites = { state = state.copy(showFavorites = it) },
                    onTogglePlayPause = {},
                )
            }
        }

        fun filterLabel(value: Int) = resources.getString(R.string.radio_genre_filter, resources.getString(value))
        compose.onNodeWithText(filterLabel(R.string.radio_all)).performClick()
        compose.onNodeWithText(resources.getString(R.string.radio_jazz)).performClick()
        compose.onNodeWithText(filterLabel(R.string.radio_jazz)).assertIsDisplayed().performClick()
        compose.onNodeWithText(resources.getString(R.string.radio_genre_minimal)).performScrollTo().performClick()
        compose.onNodeWithText(filterLabel(R.string.radio_genre_minimal)).assertIsDisplayed()
        compose.onNodeWithContentDescription(resources.getString(R.string.radio_clear_genre)).performClick()
        compose.onNodeWithText(filterLabel(R.string.radio_all)).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.radio_search)).performTextInput("test")
        compose.onNodeWithText(resources.getString(R.string.radio_favorites)).performClick()
        compose.runOnIdle {
            assertEquals(listOf("jazz", "minimal", ""), selected)
            assertEquals("test", state.filters.query)
            assertEquals(true, state.showFavorites)
        }
    }

    @Test
    fun obsoleteFiltersAreClearedAndHaveNoControls() {
        var state by mutableStateOf(RadioUiState(
            filters = RadioFilters(query = "test", genre = "jazz", countryCode = "DE", language = "german"),
            isLoading = false,
        ))
        compose.setContent {
            MaterialTheme {
                RadioScreen(
                    state = state, playbackState = PlaybackUiState(), onQueryChange = {}, onGenreChange = {},
                    onCountryChange = { state = state.copy(filters = state.filters.copy(countryCode = it)) },
                    onLanguageChange = { state = state.copy(filters = state.filters.copy(language = it)) },
                    onRetry = {}, onPlay = {}, onToggleFavorite = {}, onShowFavorites = {}, onTogglePlayPause = {},
                )
            }
        }
        compose.runOnIdle {
            assertEquals(RadioFilters(query = "test", genre = "jazz"), state.filters)
        }
        compose.onAllNodesWithText(resources.getString(R.string.radio_country)).assertCountEquals(0)
        compose.onAllNodesWithText(resources.getString(R.string.radio_language)).assertCountEquals(0)
        compose.onNodeWithText(resources.getString(R.string.radio_genre_filter, resources.getString(R.string.radio_jazz)))
            .performClick()
        compose.onAllNodesWithText(resources.getString(R.string.radio_germany)).assertCountEquals(0)
        compose.onAllNodesWithText(resources.getString(R.string.radio_german)).assertCountEquals(0)
    }

    @Test
    fun somaFmDirectoryIsShownInTheDiscoverView() {
        showRadio(onGenreChange = {})

        val title = resources.getString(R.string.radio_somafm_title)
        compose.onNode(verticalScroll).performScrollToNode(hasText(title))
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.radio_somafm_hint)).assertIsDisplayed()
    }

    @Test
    fun somaFmDirectoryIsHiddenInTheFavoritesView() {
        showRadio(onGenreChange = {}, state = RadioUiState(showFavorites = true, isLoading = false))

        compose.onAllNodesWithText(resources.getString(R.string.radio_somafm_title)).assertCountEquals(0)
    }

    private fun showRadio(
        onGenreChange: (String) -> Unit,
        state: RadioUiState = RadioUiState(isLoading = false),
    ) {
        compose.setContent {
            MaterialTheme {
                RadioScreen(
                    state = state,
                    playbackState = PlaybackUiState(),
                    onQueryChange = {},
                    onGenreChange = onGenreChange,
                    onCountryChange = { error("Genre selection must not change country") },
                    onLanguageChange = { error("Genre selection must not change language") },
                    onRetry = { error("Synthetic radio state must not request network data") },
                    onPlay = {},
                    onToggleFavorite = {},
                    onShowFavorites = {},
                    onTogglePlayPause = {},
                )
            }
        }
    }
}
