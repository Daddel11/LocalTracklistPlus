package com.libreplayer.ui.screens

import com.google.common.truth.Truth.assertThat
import com.libreplayer.data.repository.PlaylistSong
import com.libreplayer.data.repository.Song
import com.libreplayer.media.playback.MixedQueueEntry
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingTrack
import io.mockk.mockk
import org.junit.Test

class PlaylistDetailEntriesTest {
    @Test
    fun `queue preserves local and stream order for every selected index`() {
        val first = mockk<Song>()
        val second = mockk<Song>()
        val third = mockk<Song>()
        val local = listOf(
            PlaylistSong(1, "a", 0, first),
            PlaylistSong(1, "b", 2, second),
            PlaylistSong(1, "c", 3, third),
        )
        val track = StreamingTrack(StreamingProvider.YOUTUBE, "abcdefghijk", "Title", "Artist", "https://www.youtube.com/watch?v=abcdefghijk", null)
        val stream = StreamingPlaylistEntry("entry", 1, track)
        val entries = mixedPlaylistEntries(local, listOf(stream))

        assertThat(entries.map { it.position }).containsExactly(0, 1, 2, 3).inOrder()
        assertThat(entries[1]).isEqualTo(PlaylistDetailEntry.Stream(stream))
        assertThat(playlistQueue(entries)).containsExactly(
            MixedQueueEntry.Local(first), MixedQueueEntry.Stream(track),
            MixedQueueEntry.Local(second), MixedQueueEntry.Local(third),
        ).inOrder()
    }

    @Test
    fun `moves use raw indices including hidden entries across sources`() {
        val song = mockk<Song>()
        val track = StreamingTrack(StreamingProvider.YOUTUBE, "abcdefghijk", "Title", "Artist", "https://www.youtube.com/watch?v=abcdefghijk", null)
        val entries = mixedPlaylistEntries(
            listOf(PlaylistSong(1, "local", 3, song)),
            listOf(StreamingPlaylistEntry("stream", 1, track)),
        )
        val rawIds = listOf("hidden-before", "stream", "hidden-between", "local")
        assertThat(playlistMoveIndices(entries, rawIds, 0, 1)).isEqualTo(1 to 3)
        assertThat(playlistMoveIndices(entries, rawIds, 1, -1)).isEqualTo(3 to 1)
        assertThat(playlistMoveIndices(entries, rawIds, 0, -1)).isNull()
        assertThat(playlistMoveIndices(entries, listOf("stream"), 0, 1)).isNull()
    }
}
