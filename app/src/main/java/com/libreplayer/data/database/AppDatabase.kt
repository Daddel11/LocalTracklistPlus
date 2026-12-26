package com.libreplayer.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.libreplayer.data.database.dao.CatalogDao
import com.libreplayer.data.database.entity.CatalogTrackEntity
import com.libreplayer.data.database.entity.CatalogPlaylistEntryEntity
import com.libreplayer.data.database.entity.DownloadEntity
import com.libreplayer.data.database.dao.SourceDao
import com.libreplayer.data.database.entity.LibrarySourceEntity
import com.libreplayer.data.database.entity.SongSourceEntity
import com.libreplayer.data.database.entity.LegacySongProtectionEntity
import com.libreplayer.data.database.dao.AlbumDao
import com.libreplayer.data.database.dao.ArtistDao
import com.libreplayer.data.database.dao.ImportedRootDao
import com.libreplayer.data.database.dao.PlaylistDao
import com.libreplayer.data.database.dao.RecentlyPlayedDao
import com.libreplayer.data.database.dao.SongDao
import com.libreplayer.data.database.entity.AlbumEntity
import com.libreplayer.data.database.entity.ArtistEntity
import com.libreplayer.data.database.entity.ImportedRootEntity
import com.libreplayer.data.database.entity.PlaylistEntity
import com.libreplayer.data.database.entity.PlaylistSongEntity
import com.libreplayer.data.database.entity.RecentlyPlayedEntity
import com.libreplayer.data.database.entity.SongEntity
import com.libreplayer.data.database.entity.StreamingTrackEntity
import com.libreplayer.data.database.dao.StreamingPlaylistDao

@Database(
    entities = [
        SongEntity::class,
        AlbumEntity::class,
        ArtistEntity::class,
        ImportedRootEntity::class,
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        RecentlyPlayedEntity::class,
        LibrarySourceEntity::class,
        SongSourceEntity::class,
        LegacySongProtectionEntity::class,
        CatalogTrackEntity::class,
        CatalogPlaylistEntryEntity::class,
        DownloadEntity::class,
        StreamingTrackEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao
    abstract fun sourceDao(): SourceDao
    abstract fun songDao(): SongDao
    abstract fun albumDao(): AlbumDao
    abstract fun artistDao(): ArtistDao
    abstract fun importedRootDao(): ImportedRootDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun recentlyPlayedDao(): RecentlyPlayedDao
    abstract fun streamingPlaylistDao(): StreamingPlaylistDao
}
