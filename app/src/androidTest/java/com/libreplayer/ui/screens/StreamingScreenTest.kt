package com.libreplayer.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.libreplayer.R
import com.libreplayer.data.repository.UserPlaylist
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StreamingScreenTest {
    @get:Rule val compose = createComposeRule()
    private val resources get() = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val track = StreamingTrack(StreamingProvider.YOUTUBE, "one", "First track", "Artist", "https://example.com/one", 60000)
    private val other = StreamingTrack(StreamingProvider.SOUNDCLOUD, "two", "Second track", "Artist", "https://example.com/two", null)

    @Test
    fun selectingPlaylistAddsTheSelectedTrackWithoutPlaying() {
        var added: Pair<StreamingTrack, Long>? = null
        var played: StreamingTrack? = null
        compose.setContent {
            MaterialTheme {
                StreamingScreen(
                    state = StreamingUiState(tracks = listOf(track, other)),
                    onQueryChange = {}, onProviderChange = {}, onSearch = {}, onPlay = { played = it },
                    playlists = listOf(UserPlaylist(987L, "My playlist", 0, 0)),
                    onAddToPlaylist = { selected, id -> added = selected to id },
                )
            }
        }
        clickAction(R.string.streaming_add_to_playlist, other.title)
        compose.onNodeWithText("My playlist").performClick()
        compose.runOnIdle {
            assertEquals(other to 987L, added)
            assertNull(played)
        }
        compose.onAllNodesWithText(resources.getString(R.string.streaming_choose_playlist)).assertCountEquals(0)
        clickAction(R.string.streaming_play, track.title)
        compose.runOnIdle { assertEquals(track, played) }
    }

    @Test
    fun emptyPlaylistsShowsMessageAndCanBeDismissed() {
        var added = false
        compose.setContent {
            MaterialTheme {
                StreamingScreen(
                    state = StreamingUiState(tracks = listOf(track)),
                    onQueryChange = {}, onProviderChange = {}, onSearch = {}, onPlay = {},
                    onAddToPlaylist = { _, _ -> added = true },
                )
            }
        }
        clickAction(R.string.streaming_add_to_playlist, track.title)
        compose.onNodeWithText(resources.getString(R.string.streaming_no_playlists)).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.streaming_cancel)).performClick()
        compose.onAllNodesWithText(resources.getString(R.string.streaming_no_playlists)).assertCountEquals(0)
        compose.runOnIdle { assertEquals(false, added) }
    }

    @Test
    fun cancellingPlaylistChoiceDoesNotAddTrack() {
        var added = false
        compose.setContent {
            MaterialTheme {
                StreamingScreen(
                    state = StreamingUiState(tracks = listOf(track)),
                    onQueryChange = {}, onProviderChange = {}, onSearch = {}, onPlay = {},
                    playlists = listOf(UserPlaylist(1L, "Playlist", 0, 0)),
                    onAddToPlaylist = { _, _ -> added = true },
                )
            }
        }
        clickAction(R.string.streaming_add_to_playlist, track.title)
        compose.onNodeWithText(resources.getString(R.string.streaming_cancel)).performClick()
        compose.runOnIdle { assertEquals(false, added) }
    }

    private fun clickAction(resource: Int, title: String) {
        val description = resources.getString(resource, title)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(description))
        compose.onNodeWithContentDescription(description).performClick()
    }
}
