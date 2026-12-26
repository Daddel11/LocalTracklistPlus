package com.libreplayer.app

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.libreplayer.data.database.AppDatabase
import com.libreplayer.data.database.MIGRATION_1_2
import com.libreplayer.data.database.MIGRATION_2_3
import com.libreplayer.data.database.MIGRATION_3_4
import com.libreplayer.streaming.NewPipeStreamingRepository
import com.libreplayer.streaming.SpotifyPlaylistImporter
import com.libreplayer.streaming.StreamingPlaylistRepository
import com.libreplayer.data.catalog.CatalogSearchRepository
import com.libreplayer.data.download.OfflineRepository
import com.libreplayer.data.repository.DefaultLibraryRepository
import com.libreplayer.data.repository.LibraryRefreshStore
import com.libreplayer.data.repository.DefaultPlaylistRepository
import com.libreplayer.data.repository.LibraryRepository
import com.libreplayer.data.repository.PlaylistRepository
import com.libreplayer.library.details.AudioDetailsReader
import com.libreplayer.library.details.AudioDetailsRepository
import com.libreplayer.library.details.DefaultAudioDetailsRepository
import com.libreplayer.library.metadata.AudioMetadataReader
import com.libreplayer.library.scanner.DeviceLibraryScanner
import com.libreplayer.library.playlist.PlaylistInterchange
import com.libreplayer.media.playback.PlaybackConnection
import com.libreplayer.media.playback.PlaybackSnapshotStore
import com.libreplayer.settings.SettingsRepository
import com.libreplayer.data.radio.RadioRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase by lazy {
        Room.databaseBuilder(appContext, AppDatabase::class.java, "libreplayer.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()
    }

    private val metadataReader by lazy { AudioMetadataReader(appContext) }
    private val scanner by lazy { DeviceLibraryScanner(appContext, metadataReader) }
    private val audioDetailsReader by lazy { AudioDetailsReader(appContext) }
    private val libraryRefreshStore by lazy { LibraryRefreshStore(appContext) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val radioRepository: RadioRepository by lazy { RadioRepository(appContext) }
    val catalogRepository: CatalogSearchRepository by lazy { CatalogSearchRepository() }
    val offlineRepository: OfflineRepository by lazy { OfflineRepository(appContext, database, catalogRepository) }
    val streamingPlaylistRepository: StreamingPlaylistRepository by lazy { StreamingPlaylistRepository(database) }
    val spotifyImporter: SpotifyPlaylistImporter by lazy {
        SpotifyPlaylistImporter(appContext.contentResolver, playlistRepository, streamingPlaylistRepository, NewPipeStreamingRepository())
    }
    val playbackSnapshotStore: PlaybackSnapshotStore by lazy { PlaybackSnapshotStore(appContext) }

    val libraryRepository: LibraryRepository by lazy {
        DefaultLibraryRepository(
            database = database,
            scanner = scanner,
            refreshStore = libraryRefreshStore,
        )
    }

    val playlistRepository: PlaylistRepository by lazy {
        DefaultPlaylistRepository(
            playlistQueries = database.playlistDao(),
            songLookupQueries = database.songDao(),
            catalogDao = database.catalogDao(),
            transaction = { block -> database.withTransaction { block() } },
        )
    }

    val audioDetailsRepository: AudioDetailsRepository by lazy {
        DefaultAudioDetailsRepository(
            libraryRepository = libraryRepository,
            playbackConnection = playbackConnection,
            audioDetailsReader = audioDetailsReader,
        )
    }

    internal val playlistInterchange by lazy {
        PlaylistInterchange(appContext.contentResolver, libraryRepository, playlistRepository)
    }

    val playbackConnection: PlaybackConnection by lazy {
        PlaybackConnection(
            context = appContext,
            libraryRepository = libraryRepository,
        )
    }
}
