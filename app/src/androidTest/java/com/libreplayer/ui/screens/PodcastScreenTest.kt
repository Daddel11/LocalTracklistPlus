package com.libreplayer.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.libreplayer.data.podcast.Podcast
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.data.podcast.PodcastEpisodeId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PodcastScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun latestEpisodeShowsPlaybackAndListenedStateDuringPartialFailure() {
        val show = Podcast(1, "Favorite show", "Host")
        val episode = PodcastEpisode(2, 1, show.title, "Latest episode", "https://media.simplecast.com/a.mp3", "2025-01-01T00:00:00Z", null)
        var played: PodcastEpisode? = null
        compose.setContent {
            PodcastScreen(
                state = PodcastUiState(favorites = listOf(show), libraryReady = true, latestEpisodes = listOf(episode),
                    latestFailed = true, listened = setOf(PodcastEpisodeId(1, 2))),
                onQueryChange = {}, onSearch = {}, onSelectPodcast = {}, onBack = {}, onRetry = {},
                onPlayEpisode = { played = it },
            )
        }
        compose.onNodeWithText("Some favorite podcasts could not be refreshed.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Latest episode").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Already listened").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Play episode").performScrollTo().performClick()
        assertEquals(episode, played)
    }

    @Test fun favoritesFeedIgnoresSearchQueryAndRetriesFeedNotSearch() {
        val show = Podcast(1, "Favorite show", "Host")
        val episode = PodcastEpisode(2, 1, show.title, "Favorite episode", "", "2025-01-01T00:00:00Z", null)
        var feedRetries = 0
        var searchRetries = 0
        compose.setContent {
            PodcastFavoritesScreen(
                state = PodcastUiState(query = "previous search", favorites = listOf(show), libraryReady = true,
                    latestEpisodes = listOf(episode), latestFailed = true),
                onSelectPodcast = {}, onBack = {}, onRetry = { searchRetries++ }, onPlayEpisode = {},
                onFavoriteChange = { _, _ -> }, onRefreshLatest = { feedRetries++ },
            )
        }
        compose.onNodeWithText("Favorite episode").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Retry").performScrollTo().performClick()
        assertEquals(1, feedRetries)
        assertEquals(0, searchRetries)
    }
}
