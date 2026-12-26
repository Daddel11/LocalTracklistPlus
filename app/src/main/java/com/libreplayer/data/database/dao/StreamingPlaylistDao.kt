package com.libreplayer.data.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.libreplayer.data.database.entity.PlaylistSongEntity
import com.libreplayer.data.database.entity.StreamingTrackEntity
import kotlinx.coroutines.flow.Flow

data class StreamingPlaylistEntry(
    @Embedded val entry: PlaylistSongEntity,
    @Embedded(prefix = "stream_") val streaming: StreamingTrackEntity?,
)

@Dao
interface StreamingPlaylistDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(track: StreamingTrackEntity)

    @Query("""
        SELECT p.*, s.id AS stream_id, s.provider AS stream_provider,
               s.trackId AS stream_trackId, s.pageUrl AS stream_pageUrl,
               s.title AS stream_title, s.artist AS stream_artist, s.durationMs AS stream_durationMs
        FROM playlist_songs p LEFT JOIN streaming_tracks s ON s.id = p.songId
        WHERE p.playlistId = :playlistId ORDER BY p.position ASC, p.songId ASC
    """)
    fun observeEntries(playlistId: Long): Flow<List<StreamingPlaylistEntry>>

    @Query("""
        SELECT p.*, s.id AS stream_id, s.provider AS stream_provider,
               s.trackId AS stream_trackId, s.pageUrl AS stream_pageUrl,
               s.title AS stream_title, s.artist AS stream_artist, s.durationMs AS stream_durationMs
        FROM playlist_songs p LEFT JOIN streaming_tracks s ON s.id = p.songId
        WHERE p.playlistId = :playlistId ORDER BY p.position ASC, p.songId ASC
    """)
    suspend fun entries(playlistId: Long): List<StreamingPlaylistEntry>
}
