package com.libreplayer.streaming

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.libreplayer.data.database.AppDatabase
import com.libreplayer.data.database.entity.PlaylistEntity
import com.libreplayer.data.database.entity.PlaylistSongEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StreamingPlaylistPersistenceTest {
    @Test fun mixedOrderDeduplicationAndRemovalPersist() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "streaming-playlist-${UUID.randomUUID()}.db"
        var db = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        try {
            val playlist = db.playlistDao().insertPlaylist(PlaylistEntity(name = "Mixed", createdAtEpochMillis = 1, updatedAtEpochMillis = 1))
            db.playlistDao().replaceSongs(playlist, listOf(PlaylistSongEntity(playlist, "missing-local", 0, 1)))
            var repository = StreamingPlaylistRepository(db)
            val track = StreamingTrack(StreamingProvider.YOUTUBE, "abcdefghijk", "Title", "Artist", "https://youtu.be/abcdefghijk?t=5", 1234)
            val id = repository.add(playlist, track)
            assertEquals(id, repository.add(playlist, track.copy(pageUrl = "https://www.youtube.com/watch?v=abcdefghijk")))
            repository.moveEntry(playlist, 1, 0)
            db.close()
            db = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            repository = StreamingPlaylistRepository(db)
            val entries = repository.getEntries(playlist)
            assertEquals(listOf(id, "missing-local"), entries.map { it.entry.songId })
            assertEquals("https://www.youtube.com/watch?v=abcdefghijk", entries[0].streaming!!.pageUrl)
            assertEquals(track.copy(pageUrl = "https://www.youtube.com/watch?v=abcdefghijk"), entries[0].streaming!!.asStreamingTrack())
            db.playlistDao().replaceSongs(playlist, entries.drop(1).map { it.entry })
            assertEquals(listOf("missing-local"), repository.getEntries(playlist).map { it.entry.songId })
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun rejectsInvalidProviderAndIdentity() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repository = StreamingPlaylistRepository(db)
            val track = StreamingTrack(StreamingProvider.SOUNDCLOUD, "artist/track", "Title", "Artist", "https://evil.example/artist/track", null)
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.add(1, track) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.add(1, track.copy(pageUrl = "https://soundcloud.com/other/track")) } }
        } finally {
            db.close()
        }
        Unit
    }
}
