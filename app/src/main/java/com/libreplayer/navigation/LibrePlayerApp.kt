package com.libreplayer.navigation

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import com.libreplayer.R
import androidx.compose.ui.unit.dp
import androidx.activity.compose.ReportDrawnWhen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.libreplayer.app.AppContainer
import com.libreplayer.data.repository.SmartPlaylistType
import com.libreplayer.data.repository.LibraryScreenState
import com.libreplayer.ui.components.MiniPlayer
import com.libreplayer.ui.screens.AlbumDetailScreen
import com.libreplayer.ui.screens.AudioDetailsRoute
import com.libreplayer.ui.screens.ArtistDetailScreen
import com.libreplayer.ui.screens.LibraryViewModel
import com.libreplayer.ui.screens.NowPlayingScreen
import com.libreplayer.ui.screens.PlaybackQueueScreen
import com.libreplayer.ui.screens.PlaybackViewModel
import com.libreplayer.ui.screens.PlaylistDetailScreen
import com.libreplayer.ui.screens.PlaylistsScreen
import com.libreplayer.ui.screens.SearchScreen
import com.libreplayer.ui.screens.SettingsScreen
import com.libreplayer.ui.screens.SettingsViewModel
import com.libreplayer.ui.screens.SongsAlbumsArtistsScreen
import com.libreplayer.ui.screens.SongsSection
import com.libreplayer.ui.screens.HomeScreen
import com.libreplayer.ui.screens.RadioScreen
import com.libreplayer.ui.screens.RadioViewModel
import com.libreplayer.ui.screens.PodcastScreen
import com.libreplayer.ui.screens.PodcastViewModel
import com.libreplayer.ui.screens.PodcastFavoritesScreen
import com.libreplayer.ui.screens.StreamingScreen
import com.libreplayer.ui.screens.StreamingViewModel
import com.libreplayer.streaming.NewPipeStreamingRepository
import com.libreplayer.data.podcast.ApplePodcastRepository
import com.libreplayer.data.podcast.PodcastLibraryStore
import androidx.compose.ui.platform.LocalContext
import com.libreplayer.ui.screens.CatalogViewModel
import com.libreplayer.ui.screens.CatalogSearchScreen
import com.libreplayer.ui.screens.OfflinePlaylistsScreen
import com.libreplayer.ui.screens.OfflinePlaylistScreen
import com.libreplayer.ui.theme.LibrePlayerTheme

@Composable
fun LibrePlayerApp(appContainer: AppContainer) {
    val navController = rememberNavController()
    val libraryViewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.factory())
    val playbackViewModel: PlaybackViewModel = viewModel(factory = PlaybackViewModel.factory())
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory())
    val context = LocalContext.current.applicationContext
    val podcastLibrary = remember(context) { PodcastLibraryStore(context) }
    val podcastViewModel: PodcastViewModel = viewModel(factory = viewModelFactory {
        initializer { PodcastViewModel(ApplePodcastRepository(), podcastLibrary) }
    })
    val podcastState by podcastViewModel.state.collectAsStateWithLifecycle()
    val sharedPlaybackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(sharedPlaybackState.currentPodcast, sharedPlaybackState.isPlaying) {
        if (sharedPlaybackState.isPlaying) sharedPlaybackState.currentPodcast?.let(podcastViewModel::markListened)
    }

    val libraryState by libraryViewModel.state.collectAsStateWithLifecycle()
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route

    ReportDrawnWhen {
        isLibraryStartupReadyForFullyDrawn(libraryState)
    }

    LibrePlayerTheme(themeMode = settings.themeMode) {
        Scaffold(
            bottomBar = {
                BottomBarContent(
                    currentRoute = currentRoute,
                    navController = navController,
                    playbackViewModel = playbackViewModel,
                )
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = AppRoute.Library.route,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(AppRoute.Podcasts.route) {
                    val scope = rememberCoroutineScope()
                    val latestVisible = currentRoute == AppRoute.Podcasts.route &&
                        podcastState.selected == null && podcastState.query.isBlank()
                    DisposableEffect(latestVisible) {
                        podcastViewModel.setLatestVisible(latestVisible)
                        onDispose { podcastViewModel.setLatestVisible(false) }
                    }
                    PodcastScreen(
                        state = podcastState,
                        onQueryChange = podcastViewModel::setQuery,
                        onSearch = podcastViewModel::search,
                        onSelectPodcast = podcastViewModel::select,
                        onBack = podcastViewModel::back,
                        onRetry = podcastViewModel::retry,
                        onPlayEpisode = { episode -> scope.launch { appContainer.playbackConnection.playPodcast(episode) } },
                        onFavoriteChange = podcastViewModel::setFavorite,
                        onRefreshLatest = podcastViewModel::refreshLatest,
                    )
                }
                composable(AppRoute.Radio.route) {
                    val radioViewModel: RadioViewModel = viewModel(factory = viewModelFactory {
                        initializer { RadioViewModel(appContainer.radioRepository, appContainer.playbackConnection) }
                    })
                    val radioState by radioViewModel.state.collectAsStateWithLifecycle()
                    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
                    RadioScreen(
                        state = radioState,
                        playbackState = playbackState,
                        onQueryChange = radioViewModel::setQuery,
                        onGenreChange = radioViewModel::setGenre,
                        onCountryChange = radioViewModel::setCountry,
                        onLanguageChange = radioViewModel::setLanguage,
                        onRetry = radioViewModel::refresh,
                        onPlay = radioViewModel::play,
                        onToggleFavorite = radioViewModel::toggleFavorite,
                        onShowFavorites = radioViewModel::selectFavorites,
                        onTogglePlayPause = playbackViewModel::togglePlayPause,
                        onSomaFmRetry = radioViewModel::retrySomaFm,
                    )
                }
                composable(AppRoute.Library.route) {
                    var selectedSection by rememberSaveable { mutableStateOf("songs") }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            librarySections.forEach { (section, label) ->
                                FilterChip(
                                    selected = selectedSection == section,
                                    onClick = { selectedSection = section },
                                    label = { androidx.compose.material3.Text(stringResource(label)) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            IconButton(onClick = { navController.navigate(AppRoute.Settings.route) }) {
                                Icon(Icons.Filled.Settings, stringResource(R.string.plus_settings))
                            }
                        }
                        when (selectedSection) {
                        "podcast_favorites" -> {
                            val scope = rememberCoroutineScope()
                            val favoritesViewModel: PodcastViewModel = viewModel(key = "libraryPodcastFavorites", factory = viewModelFactory {
                                initializer { PodcastViewModel(ApplePodcastRepository(), podcastLibrary) }
                            })
                            val favoritesState by favoritesViewModel.state.collectAsStateWithLifecycle()
                            val latestVisible = currentRoute == AppRoute.Library.route && favoritesState.selected == null
                            DisposableEffect(latestVisible) {
                                favoritesViewModel.setLatestVisible(latestVisible)
                                onDispose { favoritesViewModel.setLatestVisible(false) }
                            }
                            PodcastFavoritesScreen(
                                state = favoritesState,
                                onSelectPodcast = favoritesViewModel::select,
                                onBack = favoritesViewModel::back,
                                onRetry = favoritesViewModel::retry,
                                onPlayEpisode = { episode -> scope.launch { appContainer.playbackConnection.playPodcast(episode) } },
                                onFavoriteChange = favoritesViewModel::setFavorite,
                                onRefreshLatest = favoritesViewModel::refreshLatest,
                            )
                        }
                        "radio_favorites" -> {
                            val radioViewModel: RadioViewModel = viewModel(key = "libraryRadioFavorites", factory = viewModelFactory {
                                initializer { RadioViewModel(appContainer.radioRepository, appContainer.playbackConnection, initiallyFavorites = true) }
                            })
                            val radioState by radioViewModel.state.collectAsStateWithLifecycle()
                            val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
                            RadioScreen(
                                state = radioState,
                                playbackState = playbackState,
                                onQueryChange = radioViewModel::setQuery,
                                onGenreChange = radioViewModel::setGenre,
                                onCountryChange = radioViewModel::setCountry,
                                onLanguageChange = radioViewModel::setLanguage,
                                onRetry = radioViewModel::refresh,
                                onPlay = radioViewModel::play,
                                onToggleFavorite = radioViewModel::toggleFavorite,
                                onShowFavorites = { if (!it) navController.navigateTopLevel(AppRoute.Radio.route) },
                                onTogglePlayPause = playbackViewModel::togglePlayPause,
                            )
                        }
                        "downloads" -> {
                            val catalogViewModel = catalogViewModel(appContainer, loadCatalog = false)
                            val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
                            catalogState.actionErrorRes?.let {
                                androidx.compose.material3.Text(stringResource(it), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                            }
                            OfflinePlaylistsScreen(
                                playlists = catalogState.playlists,
                                onOpenPlaylist = { navController.navigate(AppRoute.OfflinePlaylistDetail.create(it)) },
                                onDownloadPlaylist = catalogViewModel::downloadPlaylist,
                                onCreatePlaylist = catalogViewModel::createPlaylist,
                            )
                        }
                        "playlists" -> {
                            PlaylistsScreen(
                                libraryState = libraryState,
                                onSearch = { navController.navigateTopLevel(AppRoute.Search.route) },
                                onCreatePlaylist = libraryViewModel::createPlaylist,
                                onRenamePlaylist = libraryViewModel::renamePlaylist,
                                onDeletePlaylist = libraryViewModel::deletePlaylist,
                                onOpenPlaylist = { navController.navigate(AppRoute.PlaylistDetail.create(it)) },
                                onOpenSmartPlaylist = { navController.navigate(AppRoute.SmartPlaylistDetail.create(it.name)) },
                                contentPadding = PaddingValues(0.dp),
                            )
                        }
                        else -> {
                            SongsAlbumsArtistsScreen(
                                title = stringResource(R.string.plus_library),
                                section = when (selectedSection) {
                                    "albums" -> SongsSection.ALBUMS
                                    "artists" -> SongsSection.ARTISTS
                                    else -> SongsSection.SONGS
                                },
                                libraryState = libraryState,
                                settings = settings,
                                onSearch = { navController.navigateTopLevel(AppRoute.Search.route) },
                                onSortChange = libraryViewModel::setDefaultSortOption,
                                onGrantPermissionRescan = libraryViewModel::rescanLibrary,
                                onToggleFavorite = libraryViewModel::toggleFavorite,
                                onPlaySongs = playbackViewModel::playSong,
                                onAddToQueue = playbackViewModel::addToQueue,
                                onOpenAudioDetails = { navController.navigate(AppRoute.AudioDetails.create(it)) },
                                onOpenAlbum = { navController.navigate(AppRoute.AlbumDetail.create(it)) },
                                onOpenArtist = { navController.navigate(AppRoute.ArtistDetail.create(it)) },
                                playlists = libraryState.playlists,
                                onAddSongToPlaylist = libraryViewModel::addSongToPlaylist,
                                contentPadding = PaddingValues(0.dp),
                            )
                        }
                        }
                    }
                }
                composable(AppRoute.Albums.route) {
                    SongsAlbumsArtistsScreen(
                        title = "Albums",
                        section = SongsSection.ALBUMS,
                        libraryState = libraryState,
                        settings = settings,
                        onSearch = { navController.navigateTopLevel(AppRoute.Search.route) },
                        onSortChange = libraryViewModel::setDefaultSortOption,
                        onGrantPermissionRescan = libraryViewModel::rescanLibrary,
                        onToggleFavorite = libraryViewModel::toggleFavorite,
                        onPlaySongs = playbackViewModel::playSong,
                        onAddToQueue = playbackViewModel::addToQueue,
                        onOpenAudioDetails = { navController.navigate(AppRoute.AudioDetails.create(it)) },
                        onOpenAlbum = { navController.navigate(AppRoute.AlbumDetail.create(it)) },
                        onOpenArtist = { navController.navigate(AppRoute.ArtistDetail.create(it)) },
                        playlists = libraryState.playlists,
                        onAddSongToPlaylist = libraryViewModel::addSongToPlaylist,
                        contentPadding = PaddingValues(0.dp),
                    )
                }
                composable(AppRoute.Artists.route) {
                    SongsAlbumsArtistsScreen(
                        title = "Artists",
                        section = SongsSection.ARTISTS,
                        libraryState = libraryState,
                        settings = settings,
                        onSearch = { navController.navigateTopLevel(AppRoute.Search.route) },
                        onSortChange = libraryViewModel::setDefaultSortOption,
                        onGrantPermissionRescan = libraryViewModel::rescanLibrary,
                        onToggleFavorite = libraryViewModel::toggleFavorite,
                        onPlaySongs = playbackViewModel::playSong,
                        onAddToQueue = playbackViewModel::addToQueue,
                        onOpenAudioDetails = { navController.navigate(AppRoute.AudioDetails.create(it)) },
                        onOpenAlbum = { navController.navigate(AppRoute.AlbumDetail.create(it)) },
                        onOpenArtist = { navController.navigate(AppRoute.ArtistDetail.create(it)) },
                        playlists = libraryState.playlists,
                        onAddSongToPlaylist = libraryViewModel::addSongToPlaylist,
                        contentPadding = PaddingValues(0.dp),
                    )
                }
                composable(AppRoute.Playlists.route) {
                    PlaylistsScreen(
                        libraryState = libraryState,
                        onSearch = { navController.navigateTopLevel(AppRoute.Search.route) },
                        onCreatePlaylist = libraryViewModel::createPlaylist,
                        onRenamePlaylist = libraryViewModel::renamePlaylist,
                        onDeletePlaylist = libraryViewModel::deletePlaylist,
                        onOpenPlaylist = { navController.navigate(AppRoute.PlaylistDetail.create(it)) },
                        onOpenSmartPlaylist = { navController.navigate(AppRoute.SmartPlaylistDetail.create(it.name)) },
                        contentPadding = PaddingValues(0.dp),
                    )
                }
                composable(AppRoute.Settings.route) {
                    SettingsScreen(
                        settings = settings,
                        importedRoots = libraryState.importedRoots,
                        onSearch = { navController.navigateTopLevel(AppRoute.Search.route) },
                        onThemeModeChange = settingsViewModel::setThemeMode,
                        onShowFileNamesChange = settingsViewModel::setShowFileNamesWhenMetadataMissing,
                        onDefaultSortChange = settingsViewModel::setDefaultSortOption,
                        onRescan = settingsViewModel::rescanLibrary,
                        onRebuild = settingsViewModel::rebuildLibrary,
                        onAddImportedRoot = libraryViewModel::addImportedRoot,
                        onRemoveImportedRoot = libraryViewModel::removeImportedRoot,
                        contentPadding = PaddingValues(0.dp),
                        onBack = { navController.navigateUp() },
                    )
                }
                composable(AppRoute.Search.route) { entry ->
                    val catalogViewModel = catalogViewModel(appContainer, loadCatalog = true)
                    val streamingViewModel: StreamingViewModel = viewModel(factory = viewModelFactory {
                        initializer { StreamingViewModel(NewPipeStreamingRepository()) }
                    })
                    val streamingState by streamingViewModel.state.collectAsStateWithLifecycle()
                    var streamingSearch by rememberSaveable { mutableStateOf(false) }
                    var addFailed by remember { mutableStateOf(false) }
                    val scope = rememberCoroutineScope()
                    val artistQuery by entry.savedStateHandle.getStateFlow("artist_query", "").collectAsStateWithLifecycle()
                    LaunchedEffect(artistQuery) {
                        if (artistQuery.isNotBlank()) {
                            catalogViewModel.setQuery(artistQuery)
                            entry.savedStateHandle.remove<String>("artist_query")
                        }
                    }
                    val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
                    LaunchedEffect(catalogState.query) { libraryViewModel.setSearchQuery(catalogState.query) }
                    Column {
                        Row(modifier = Modifier.padding(horizontal = 12.dp)) {
                            FilterChip(selected = !streamingSearch, onClick = { streamingSearch = false },
                                label = { androidx.compose.material3.Text(stringResource(R.string.streaming_catalog)) }, modifier = Modifier.padding(end = 8.dp))
                            FilterChip(selected = streamingSearch, onClick = { streamingSearch = true },
                                label = { androidx.compose.material3.Text("YouTube / SoundCloud") })
                        }
                        if (streamingSearch) {
                            if (addFailed) androidx.compose.material3.Text(stringResource(R.string.streaming_add_error), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                            StreamingScreen(
                                state = streamingState,
                                onQueryChange = streamingViewModel::setQuery,
                                onProviderChange = streamingViewModel::setProvider,
                                onSearch = streamingViewModel::search,
                                playlists = libraryState.playlists,
                                onAddToPlaylist = { track, playlistId ->
                                    scope.launch {
                                        try {
                                            appContainer.streamingPlaylistRepository.add(playlistId, track)
                                            addFailed = false
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            addFailed = true
                                        }
                                    }
                                },
                                onPlay = { track ->
                                    val revision = appContainer.playbackConnection.reservePlaybackRequest()
                                    streamingViewModel.play(track) { selected, resolved ->
                                        scope.launch { appContainer.playbackConnection.playStream(selected, resolved, revision) }
                                    }
                                },
                            )
                        } else {
                        androidx.compose.material3.TextButton(onClick = { navController.navigate(AppRoute.LocalSearch.route) }) {
                            androidx.compose.material3.Text(stringResource(R.string.plus_local_search))
                        }
                        CatalogSearchScreen(
                            state = catalogState,
                            libraryState = libraryState,
                            settings = settings,
                            onQueryChange = {
                                libraryViewModel.setSearchQuery(it)
                                catalogViewModel.setQuery(it)
                            },
                            onProviderChange = catalogViewModel::setProvider,
                            onRetry = catalogViewModel::refresh,
                            onCreatePlaylist = catalogViewModel::createPlaylist,
                            onAddToPlaylist = catalogViewModel::add,
                            onPlayLocal = playbackViewModel::playSong,
                            onOpenOfflinePlaylist = { navController.navigate(AppRoute.OfflinePlaylistDetail.create(it)) },
                        )
                        }
                    }
                }
                composable(
                    route = AppRoute.OfflinePlaylistDetail.route,
                    arguments = listOf(navArgument("playlistId") { type = NavType.LongType }),
                ) { backStackEntry ->
                    val playlistId = backStackEntry.arguments?.getLong("playlistId") ?: -1L
                    val catalogViewModel = catalogViewModel(appContainer, loadCatalog = false)
                    val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
                    val playlistFlow = remember(playlistId) { appContainer.offlineRepository.observePlaylist(playlistId) }
                    val tracks by playlistFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                    Column {
                        catalogState.actionErrorRes?.let {
                            androidx.compose.material3.Text(stringResource(it), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                        }
                        OfflinePlaylistScreen(
                            name = catalogState.playlists.firstOrNull { it.playlistId == playlistId }?.name ?: "Playlist",
                            tracks = tracks,
                            onBack = { navController.navigateUp() },
                            onDownloadAll = { catalogViewModel.downloadPlaylist(playlistId) },
                            onRetry = catalogViewModel::retry,
                            onCancel = catalogViewModel::cancel,
                            onRemove = { catalogViewModel.remove(playlistId, it) },
                            onPlay = playbackViewModel::playSong,
                        )
                    }
                }
                composable(AppRoute.LocalSearch.route) {
                    SearchScreen(
                        libraryState = libraryState,
                        settings = settings,
                        onBack = navController::navigateUp,
                        onQueryChange = libraryViewModel::setSearchQuery,
                        onToggleFavorite = libraryViewModel::toggleFavorite,
                        onPlaySongs = playbackViewModel::playSong,
                        onAddToQueue = playbackViewModel::addToQueue,
                        onOpenAudioDetails = { navController.navigate(AppRoute.AudioDetails.create(it)) },
                        onOpenAlbum = { navController.navigate(AppRoute.AlbumDetail.create(it)) },
                        onOpenArtist = { navController.navigate(AppRoute.ArtistDetail.create(it)) },
                        playlists = libraryState.playlists,
                        onAddSongToPlaylist = libraryViewModel::addSongToPlaylist,
                        isTopLevel = false,
                    )
                }
                composable(
                    route = AppRoute.AlbumDetail.route,
                    arguments = listOf(navArgument("albumId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val albumId = backStackEntry.arguments?.getString("albumId").orEmpty()
                    AlbumDetailScreen(
                        albumId = albumId,
                        libraryState = libraryState,
                        settings = settings,
                        onBack = navController::navigateUp,
                        onPlaySongs = playbackViewModel::playSong,
                        onAddToQueue = playbackViewModel::addToQueue,
                        onToggleFavorite = libraryViewModel::toggleFavorite,
                        onOpenAudioDetails = { navController.navigate(AppRoute.AudioDetails.create(it)) },
                        onOpenAlbum = { navController.navigate(AppRoute.AlbumDetail.create(it)) },
                        onOpenArtist = { navController.navigate(AppRoute.ArtistDetail.create(it)) },
                        playlists = libraryState.playlists,
                        onAddSongToPlaylist = libraryViewModel::addSongToPlaylist,
                    )
                }
                composable(
                    route = AppRoute.ArtistDetail.route,
                    arguments = listOf(navArgument("artistId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val artistId = backStackEntry.arguments?.getString("artistId").orEmpty()
                    ArtistDetailScreen(
                        artistId = artistId,
                        libraryState = libraryState,
                        onBack = navController::navigateUp,
                        onOpenAlbum = { navController.navigate(AppRoute.AlbumDetail.create(it)) },
                    )
                }
                composable(
                    route = AppRoute.PlaylistDetail.route,
                    arguments = listOf(navArgument("playlistId") { type = NavType.LongType }),
                ) { backStackEntry ->
                    val playlistId = backStackEntry.arguments?.getLong("playlistId") ?: -1L
                    val scope = rememberCoroutineScope()
                    PlaylistDetailScreen(
                        playlistId = playlistId,
                        playlistName = libraryState.playlists.firstOrNull { it.id == playlistId }?.name ?: "Playlist",
                        playlistSongs = libraryViewModel.observePlaylistSongs(playlistId),
                        settings = settings,
                        onBack = navController::navigateUp,
                        onPlaySongs = playbackViewModel::playSong,
                        onPlayMixedQueue = { entries, index -> scope.launch { appContainer.playbackConnection.playMixedQueue(entries, index) } },
                        onToggleFavorite = libraryViewModel::toggleFavorite,
                        onRemoveSong = libraryViewModel::removeSongFromPlaylist,
                        onMoveSong = libraryViewModel::moveSongInPlaylist,
                    )
                }
                composable(
                    route = AppRoute.SmartPlaylistDetail.route,
                    arguments = listOf(navArgument("type") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val type = backStackEntry.arguments?.getString("type").orEmpty()
                    val scope = rememberCoroutineScope()
                    val smartType = runCatching { SmartPlaylistType.valueOf(type) }
                        .getOrDefault(SmartPlaylistType.FAVORITES)
                    PlaylistDetailScreen(
                        playlistId = -1L,
                        playlistName = if (smartType == SmartPlaylistType.FAVORITES) "Favorites" else "Recently played",
                        smartSongs = if (smartType == SmartPlaylistType.FAVORITES) {
                            libraryState.favorites
                        } else {
                            libraryState.recentlyPlayed
                        },
                        settings = settings,
                        onBack = navController::navigateUp,
                        onPlaySongs = playbackViewModel::playSong,
                        onPlayMixedQueue = { entries, index -> scope.launch { appContainer.playbackConnection.playMixedQueue(entries, index) } },
                        onToggleFavorite = libraryViewModel::toggleFavorite,
                    )
                }
                composable(AppRoute.NowPlaying.route) {
                    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
                    NowPlayingScreen(
                        playbackState = playbackState,
                        settings = settings,
                        onBack = navController::navigateUp,
                        onTogglePlayPause = playbackViewModel::togglePlayPause,
                        onSkipNext = playbackViewModel::skipNext,
                        onSkipPrevious = playbackViewModel::skipPrevious,
                        onSeekTo = playbackViewModel::seekTo,
                        onToggleShuffle = playbackViewModel::toggleShuffle,
                        onCycleRepeatMode = playbackViewModel::cycleRepeatMode,
                        onToggleFavorite = playbackViewModel::toggleFavoriteCurrent,
                        onOpenQueue = { navController.navigate(AppRoute.Queue.route) },
                        onOpenAudioDetails = { navController.navigate(AppRoute.AudioDetails.create(it)) },
                    )
                }
                composable(AppRoute.Queue.route) {
                    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
                    PlaybackQueueScreen(
                        playbackState = playbackState,
                        settings = settings,
                        onBack = navController::navigateUp,
                        onPlaySongAt = playbackViewModel::selectQueueItem,
                    )
                }
                composable(
                    route = AppRoute.AudioDetails.route,
                    arguments = listOf(navArgument("songId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val songId = backStackEntry.arguments?.getString("songId").orEmpty()
                    AudioDetailsRoute(
                        songId = songId,
                        onBack = navController::navigateUp,
                    )
                }
            }
        }
    }
}

internal fun isLibraryStartupReadyForFullyDrawn(state: LibraryScreenState): Boolean =
    state.songs.isNotEmpty() ||
        state.permissionRequired ||
        state.errorMessage != null ||
        !state.isLoading

@Composable
private fun BottomBarContent(
    currentRoute: String?,
    navController: androidx.navigation.NavHostController,
    playbackViewModel: PlaybackViewModel,
) {
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val isTopLevelRoute = currentRoute in topLevelRouteIds
    val showMiniPlayer = currentRoute != AppRoute.NowPlaying.route &&
        playbackState.hasCurrentMedia
    val chromeMode = resolveBottomChromeMode(
        isTopLevelRoute = isTopLevelRoute,
        showMiniPlayer = showMiniPlayer,
    )

    androidx.compose.foundation.layout.Column {
        if (showMiniPlayer) {
            MiniPlayer(
                state = playbackState,
                onOpenNowPlaying = { navController.navigate(AppRoute.NowPlaying.route) },
                onTogglePlayPause = playbackViewModel::togglePlayPause,
                onSkipNext = playbackViewModel::skipNext,
            )
        }
        when (chromeMode) {
            BottomChromeMode.BOTTOM_NAVIGATION -> {
                NavigationBar {
                    topLevelRoutes.forEach { destination ->
                        NavigationBarItem(
                            selected = currentRoute == destination.route,
                            onClick = {
                                if (currentRoute != destination.route) {
                                    navController.navigateTopLevel(destination.route)
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = stringResource(destination.label),
                                )
                            },
                        )
                    }
                }
            }
            BottomChromeMode.SYSTEM_NAVIGATION_INSET -> SystemNavigationInsetSpacer()
            BottomChromeMode.NONE -> Unit
        }
    }
}

@Composable
private fun SystemNavigationInsetSpacer() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.navigationBars),
        )
    }
}

private data class TopLevelDestination(
    val route: String,
    @param:StringRes val label: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

private val topLevelRoutes = listOf(
    TopLevelDestination(AppRoute.Search.route, R.string.plus_search, Icons.Filled.Search),
    TopLevelDestination(AppRoute.Radio.route, R.string.plus_radio, Icons.Filled.Radio),
    TopLevelDestination(AppRoute.Podcasts.route, R.string.plus_podcasts, Icons.Filled.Podcasts),
    TopLevelDestination(AppRoute.Library.route, R.string.plus_library, Icons.Filled.LibraryMusic),
)

private val topLevelRouteIds = topLevelRoutes.map(TopLevelDestination::route).toSet()

private fun androidx.navigation.NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(AppRoute.Library.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private val librarySections = listOf(
    "songs" to R.string.plus_music,
    "radio_favorites" to R.string.plus_radio_favorites,
    "podcast_favorites" to R.string.plus_podcast_favorites,
    "downloads" to R.string.plus_downloads,
    "albums" to R.string.plus_albums,
    "artists" to R.string.plus_artists,
    "playlists" to R.string.plus_playlists,
)

@Composable
private fun catalogViewModel(appContainer: AppContainer, loadCatalog: Boolean): CatalogViewModel =
    viewModel(factory = viewModelFactory {
        initializer { CatalogViewModel(appContainer.catalogRepository, appContainer.offlineRepository, loadCatalog) }
    })
