package com.libreplayer.streaming

import androidx.room.withTransaction
import com.libreplayer.data.database.AppDatabase
import com.libreplayer.data.database.dao.StreamingPlaylistEntry
import com.libreplayer.data.database.entity.PlaylistSongEntity
import com.libreplayer.data.database.entity.StreamingTrackEntity
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest

class StreamingPlaylistRepository(private val database: AppDatabase) {
    fun observeEntries(playlistId: Long): Flow<List<StreamingPlaylistEntry>> =
        database.streamingPlaylistDao().observeEntries(playlistId)

    suspend fun getEntries(playlistId: Long): List<StreamingPlaylistEntry> =
        database.streamingPlaylistDao().entries(playlistId)

    suspend fun add(playlistId: Long, track: StreamingTrack): String {
        val (canonicalId, pageUrl) = requireNotNull(canonicalStreamingPage(track.provider, track.pageUrl)) { "Invalid streaming track page" }
        require(track.id == canonicalId) { "Streaming track identity mismatch" }
        val hash = MessageDigest.getInstance("SHA-256").digest("${track.provider.name}:$pageUrl".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val id = "streaming:$hash"
        database.withTransaction {
            val playlists = database.playlistDao()
            val playlist = requireNotNull(playlists.getPlaylistById(playlistId)) { "Playlist not found" }
            val existing = playlists.getPlaylistEntriesNow(playlistId)
            database.streamingPlaylistDao().upsert(StreamingTrackEntity(id, track.provider.name, canonicalId, pageUrl, track.title, track.artist, track.durationMs))
            if (existing.none { it.songId == id }) {
                val now = System.currentTimeMillis()
                playlists.replaceSongs(playlistId, existing.mapIndexed { index, entry -> entry.copy(position = index) } +
                    PlaylistSongEntity(playlistId, id, existing.size, now))
                playlists.updatePlaylist(playlist.copy(updatedAtEpochMillis = now))
            }
        }
        return id
    }

    suspend fun moveEntry(playlistId: Long, fromIndex: Int, toIndex: Int) = database.withTransaction {
        val dao = database.playlistDao()
        val playlist = dao.getPlaylistById(playlistId) ?: return@withTransaction
        val entries = dao.getPlaylistEntriesNow(playlistId).toMutableList()
        if (fromIndex !in entries.indices || toIndex !in entries.indices || fromIndex == toIndex) return@withTransaction
        entries.add(toIndex, entries.removeAt(fromIndex))
        dao.replaceSongs(playlistId, entries.mapIndexed { index, entry -> entry.copy(position = index) })
        dao.updatePlaylist(playlist.copy(updatedAtEpochMillis = System.currentTimeMillis()))
    }
}

fun StreamingTrackEntity.asStreamingTrack(): StreamingTrack = StreamingTrack(
    provider = StreamingProvider.valueOf(provider),
    id = trackId,
    title = title,
    artist = artist,
    pageUrl = pageUrl,
    durationMs = durationMs,
)
