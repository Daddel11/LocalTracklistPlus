package com.libreplayer.streaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SpotifyPlaylistImporterTest {
    @Test fun parsesTracksAndSkipsEpisodesAndBlankNames() {
        val playlists = parseSpotifyPlaylists(
            """
            {"playlists":[
              {"name":" Road ","items":[
                {"track":{"trackName":"New Day","artistName":"Monkey Safari"}},
                {"episode":{"name":"Podcast"}},
                {"track":{"trackName":"   ","artistName":"Nobody"}}
              ]},
              {"name":"Empty","items":[]}
            ]}
            """.trimIndent(),
        )
        assertEquals(listOf(SpotifyPlaylist("Road", listOf(SpotifyTrack("New Day", "Monkey Safari")))), playlists)
    }

    @Test fun rejectsFilesWithoutPlaylistsOrTracks() {
        assertThrows(IllegalStateException::class.java) { parseSpotifyPlaylists("""{"playlists":[]}""") }
        assertThrows(org.json.JSONException::class.java) { parseSpotifyPlaylists("not json") }
    }

    @Test fun buildsBoundedQuery() {
        assertEquals(
            "New Day Monkey Safari",
            spotifyQuery(SpotifyTrack("New Day", "Monkey Safari")),
        )
        assertEquals("Track", spotifyQuery(SpotifyTrack("Track", "")))
    }

    @Test fun prefersMatchingTitleAndArtistOverRemixOrCover() {
        val track = SpotifyTrack("Flaschenpost", "Kollektiv Turmstrasse")
        val remix = StreamingTrack(StreamingProvider.YOUTUBE, "bbbbbbbbbbb", "Flaschenpost (Remix)", "DJ Other", "https://www.youtube.com/watch?v=bbbbbbbbbbb", 1000)
        val cover = StreamingTrack(StreamingProvider.YOUTUBE, "ccccccccccc", "Flaschenpost Cover", "Some Cover Band", "https://www.youtube.com/watch?v=ccccccccccc", 1000)
        val original = StreamingTrack(StreamingProvider.YOUTUBE, "aaaaaaaaaaa", "Kollektiv Turmstrasse - Flaschenpost", "MusicOnAllOfTheWorld", "https://www.youtube.com/watch?v=aaaaaaaaaaa", 1000)
        assertEquals(original, chooseYouTubeMatch(track, listOf(cover, remix, original)))
    }

    @Test fun keepsRelevanceOrderOnEqualScores() {
        val track = SpotifyTrack("Unknown Song", "")
        val first = StreamingTrack(StreamingProvider.YOUTUBE, "aaaaaaaaaaa", "First", "", "https://www.youtube.com/watch?v=aaaaaaaaaaa", 1000)
        val second = StreamingTrack(StreamingProvider.YOUTUBE, "bbbbbbbbbbb", "Second", "", "https://www.youtube.com/watch?v=bbbbbbbbbbb", 1000)
        assertEquals(first, chooseYouTubeMatch(track, listOf(first, second)))
    }

    @Test fun detectsTitleMatchesAcrossPunctuation() {
        val track = SpotifyTrack("Bis zur Spree (feat. Juju)", "Aylo")
        val video = StreamingTrack(StreamingProvider.YOUTUBE, "aaaaaaaaaaa", "Aylo ft. Juju - Bis zur Spree (Official Music Video)", "Aylo", "https://www.youtube.com/watch?v=aaaaaaaaaaa", 1000)
        assertEquals(true, titleMatches(track, video))
        val wrong = StreamingTrack(StreamingProvider.YOUTUBE, "bbbbbbbbbbb", "Raving in Peru", "DJ", "https://www.youtube.com/watch?v=bbbbbbbbbbb", 1000)
        assertEquals(false, titleMatches(SpotifyTrack("Esperate", "David Löhlein"), wrong))
        assertEquals("David Löhlein Esperate", spotifyArtistQuery(SpotifyTrack("Esperate", "David Löhlein")))
    }

    @Test fun returnsNullWithoutResults() {
        assertNull(chooseYouTubeMatch(SpotifyTrack("Song", "Artist"), emptyList()))
    }
}
