import {
  state, favoriteSongs, playlistById, playlistSongs, createPlaylist, renamePlaylist,
  deletePlaylist, addSongsToPlaylist, removeSongFromPlaylist, movePlaylistSong, toggleFavorite,
  registerStreamSongs,
  saveSettings, chooseLibraryFolder, refreshLibrary,
  importFolderFallback, loadPersistedLibrary, clearLibrary,
} from './store.js';
import { SortOption, sortSongs, searchLibrary } from './library.js';
import { player, events as playerEvents, radioItem, podcastItem } from './player.js';
import { resolvedTitle, resolvedArtist, escapeHtml, formatDuration, downloadBlob } from './util.js';
import { parseM3u, resolveM3u, writeM3u, defaultPlaylistName, MAX_BYTES } from './m3u.js';
import { parseSpotifyExport, trackQuery, artistQuery, titleMatches, streamSong } from './spotify.js';
import { searchStations, resolveStation, toggleRadioFavorite } from './radio.js';
import { searchPodcasts, lookupPodcast, togglePodcastFavorite, markListened } from './podcasts.js';
import {
  ui, songListFor, hydrateArtwork, artBox, toast, updateScanStatus,
} from './ui.js';
import {
  renderHome, renderLibrary, renderAlbum, renderArtist, renderFavorites, renderPlaylists,
  renderPlaylist, renderSearch, renderRadio, renderPodcasts, renderPodcastDetail,
  renderGenres, renderSettings, renderNowPlaying, renderQueue, renderSongDetail,
} from './pages.js';

const view = document.getElementById('view');
const playerBar = document.getElementById('player-bar');
const playerArt = document.getElementById('player-art');
const playerTitle = document.getElementById('player-title');
const playerArtist = document.getElementById('player-artist');
const playButton = document.querySelector('.play-button[data-player="toggle"]');
const seekSlider = document.getElementById('player-seek');
const positionLabel = document.getElementById('player-position');
const durationLabel = document.getElementById('player-duration');
const volumeSlider = document.getElementById('player-volume');
const shuffleButton = document.getElementById('btn-shuffle');
const repeatButton = document.getElementById('btn-repeat');
const settingsDialog = document.getElementById('add-to-playlist-dialog');
const mobileMenuDialog = document.getElementById('mobile-menu-dialog');
const dialogOptions = document.getElementById('playlist-options');

/* -------------------------------------------------------------------- util */

function readRoute() {
  const raw = location.hash.replace(/^#/, '') || '/home';
  const [path, queryString] = raw.split('?');
  return {
    parts: path.split('/').filter(Boolean).map((part) => decodeURIComponent(part)),
    query: new URLSearchParams(queryString || ''),
  };
}

function shuffled(songs) {
  const result = [...songs];
  for (let i = result.length - 1; i > 0; i -= 1) {
    const j = Math.floor(Math.random() * (i + 1));
    [result[i], result[j]] = [result[j], result[i]];
  }
  return result;
}

function songById(id) {
  return state.songMap.get(id) || null;
}

function setArt(element, { songId = null, src = null }) {
  element.innerHTML = artBox({ songId, src, className: '' });
  hydrateArtwork(element);
}

/* ------------------------------------------------------------------ theme */

function systemIsDark() {
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? true;
}

function applyTheme() {
  const mode = state.settings.themeMode || 'DARK';
  const dark = mode === 'DARK' || (mode === 'SYSTEM' && systemIsDark());
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
}

window.matchMedia?.('(prefers-color-scheme: dark)').addEventListener?.('change', () => {
  if (state.settings.themeMode === 'SYSTEM') applyTheme();
});

/* ----------------------------------------------------------------- router */

function setNavigation(root) {
  const map = { home: 'home', library: 'library', album: 'library', artist: 'library', song: 'library', favorites: 'favorites', playlists: 'playlists', playlist: 'playlists', radio: 'radio', podcasts: 'podcasts', podcast: 'podcasts', genres: 'genres', settings: 'settings', search: 'library', queue: 'library', 'now-playing': 'library' };
  const active = map[root] || '';
  document.querySelectorAll('[data-nav]').forEach((link) => {
    link.classList.toggle('active', link.dataset.nav === active);
  });
}

function renderRoute() {
  const { parts, query } = readRoute();
  const root = parts[0] || 'home';
  let html = '';
  let title = 'LocalTracklist';

  switch (root) {
    case 'home':
      html = renderHome();
      break;
    case 'library':
      html = renderLibrary();
      title = 'Bibliothek · LocalTracklist';
      break;
    case 'album': {
      const album = state.albums.find((entry) => entry.id === parts[1]);
      html = album ? renderAlbum(album) : renderAlbum(null);
      title = album ? `${album.title} · LocalTracklist` : 'Album · LocalTracklist';
      break;
    }
    case 'artist': {
      const artist = state.artists.find((entry) => entry.id === parts[1]);
      html = artist ? renderArtist(artist) : renderArtist(null);
      title = artist ? `${artist.name} · LocalTracklist` : 'Interpret · LocalTracklist';
      break;
    }
    case 'favorites':
      html = renderFavorites();
      title = 'Favoriten · LocalTracklist';
      break;
    case 'playlists':
      html = renderPlaylists();
      title = 'Playlists · LocalTracklist';
      break;
    case 'playlist':
      html = renderPlaylist(playlistById(parts[1]));
      title = 'Playlist · LocalTracklist';
      break;
    case 'search': {
      const q = query.get('q') || ui.search || '';
      ui.search = q;
      const searchInput = document.getElementById('global-search-input');
      if (searchInput && document.activeElement !== searchInput) searchInput.value = q;
      html = renderSearch(searchLibrary(q, state.songs, state.albums, state.artists));
      title = q ? `Suche: ${q} · LocalTracklist` : 'Suche · LocalTracklist';
      break;
    }
    case 'radio':
      html = renderRadio();
      title = 'Radio · LocalTracklist';
      break;
    case 'podcasts':
      html = renderPodcasts();
      title = 'Podcasts · LocalTracklist';
      break;
    case 'podcast': {
      const id = Number(parts[1]);
      if (ui.podcastDetail.podcast?.id !== id) {
        const podcast = state.podcastFavorites.find((entry) => entry.id === id)
          || ui.podcasts.results.find((entry) => entry.id === id);
        if (podcast) {
          ui.podcastDetail = { podcast, episodes: [], loading: true, error: null };
          queueMicrotask(() => loadPodcastDetail(podcast));
        } else {
          ui.podcastDetail = { podcast: null, episodes: [], loading: false, error: null };
        }
      }
      html = renderPodcastDetail();
      title = 'Podcast · LocalTracklist';
      break;
    }
    case 'genres':
      html = renderGenres();
      title = 'Genres · LocalTracklist';
      break;
    case 'settings':
      html = renderSettings();
      title = 'Einstellungen · LocalTracklist';
      break;
    case 'now-playing':
      html = renderNowPlaying();
      title = 'Wiedergabe · LocalTracklist';
      break;
    case 'queue':
      html = renderQueue();
      title = 'Warteschlange · LocalTracklist';
      break;
    case 'song': {
      const song = songById(parts[1]);
      html = renderSongDetail(song);
      title = song ? `${resolvedTitle(song)} · LocalTracklist` : 'Song · LocalTracklist';
      break;
    }
    default:
      location.hash = '#/home';
      return;
  }

  view.innerHTML = html;
  hydrateArtwork(view);
  setNavigation(root);
  document.title = title;
  if (root === 'radio' && !ui.radio.loaded) queueMicrotask(() => loadRadio(true));
  if (root === 'genres' && !ui.genres.loaded) queueMicrotask(loadGenres);
  updatePlayerBar();
}

mobileMenuDialog.addEventListener('click', (event) => {
  if (event.target.closest('a')) mobileMenuDialog.close();
});

window.addEventListener('hashchange', () => {
  renderRoute();
  window.scrollTo(0, 0);
});

/* -------------------------------------------------------------- data load */

async function connectLibraryFolder() {
  try {
    if (!window.showDirectoryPicker) {
      pickFilesFallback();
      return;
    }
    await chooseLibraryFolder();
    await scanLibrary(true);
  } catch (error) {
    if (error.name === 'AbortError') return;
    state.scanError = error.message;
    toast(error.message);
    renderRoute();
  }
}

function pickFilesFallback() {
  const input = document.createElement('input');
  input.type = 'file';
  input.multiple = true;
  input.webkitdirectory = true;
  input.addEventListener('change', async () => {
    if (!input.files?.length) return;
    try {
      state.scanError = null;
      state.scanProgress = { phase: 'scan', discovered: input.files.length, processed: 0, songs: 0 };
      renderRoute();
      await importFolderFallback(input.files, (progress) => {
        state.scanProgress = progress;
        updateScanStatus(progress);
      });
      toast(`${state.songs.length} Songs geladen (nur für diese Sitzung).`);
    } catch (error) {
      state.scanError = error.message;
      toast(error.message);
    } finally {
      state.scanProgress = null;
      renderRoute();
    }
  });
  input.click();
}

async function scanLibrary(requestPermission = false) {
  state.scanError = null;
  try {
    await refreshLibrary({
      requestPermission,
      onProgress: (progress) => {
        state.scanProgress = progress;
        updateScanStatus(progress);
      },
    });
    toast(`${state.songs.length} Songs in der Bibliothek.`);
  } catch (error) {
    state.scanError = error.message;
    toast(error.message);
  } finally {
    state.scanProgress = null;
    renderRoute();
  }
}

async function loadRadio(popular = false) {
  if (ui.radio.loading) return;
  ui.radio.loading = true;
  ui.radio.error = null;
  ui.radio.searched = !popular;
  ui.radio.loaded = true;
  renderRoute();
  try {
    const { stations, fromCache } = await searchStations(ui.radio.filters);
    ui.radio.results = stations;
    if (fromCache) toast('Radio-Dienst offline – gespeicherte Sender werden angezeigt.');
  } catch (error) {
    ui.radio.results = [];
    ui.radio.error = error.message;
  } finally {
    ui.radio.loading = false;
    renderRoute();
  }
}

async function searchPodcastsNow(query) {
  ui.podcasts.query = query;
  if (!query.trim()) {
    ui.podcasts.results = [];
    ui.podcasts.error = null;
    renderRoute();
    return;
  }
  ui.podcasts.loading = true;
  ui.podcasts.error = null;
  ui.podcasts.searched = true;
  renderRoute();
  try {
    ui.podcasts.results = await searchPodcasts(query);
  } catch (error) {
    ui.podcasts.results = [];
    ui.podcasts.error = error.message;
  } finally {
    ui.podcasts.loading = false;
    renderRoute();
  }
}

async function loadPodcastDetail(podcast) {
  try {
    const { episodes } = await lookupPodcast(podcast);
    ui.podcastDetail = { podcast: { ...podcast, artworkUrl: podcast.artworkUrl }, episodes, loading: false, error: null };
  } catch (error) {
    ui.podcastDetail = { podcast, episodes: [], loading: false, error: error.message };
  }
  if (readRoute().parts[0] === 'podcast') renderRoute();
}

async function loadGenres() {
  if (ui.genres.loading) return;
  ui.genres.loaded = true;
  ui.genres.loading = true;
  ui.genres.error = null;
  renderRoute();
  try {
    const url = new URL('https://api.audius.co/v1/tracks/trending');
    url.searchParams.set('genre', ui.genres.selected);
    url.searchParams.set('time', 'week');
    url.searchParams.set('limit', '40');
    url.searchParams.set('app_name', 'LocalTracklist');
    const response = await fetch(url);
    if (!response.ok) throw new Error(`Audius HTTP ${response.status}`);
    const body = await response.json();
    const artists = new Map();
    for (const track of body.data || []) {
      const user = track.user;
      if (!user?.id || !user.name) continue;
      const entry = artists.get(user.id) || {
        id: user.id,
        name: user.name,
        artwork: user.profile_picture?.['150x150'] || track.artwork?.['150x150'] || null,
        trackCount: 0,
        followers: Number(user.follower_count) || 0,
        url: user.handle ? `https://audius.co/${encodeURIComponent(user.handle)}` : 'https://audius.co',
      };
      entry.trackCount += 1;
      artists.set(user.id, entry);
    }
    ui.genres.items = [...artists.values()].sort((a, b) => b.followers - a.followers);
  } catch (error) {
    ui.genres.items = [];
    ui.genres.error = error.message;
  } finally {
    ui.genres.loading = false;
    renderRoute();
  }
}

/* ---------------------------------------------------------------- dialog */

function openAddToPlaylist(songIds) {
  ui.pendingSongIds = songIds;
  dialogOptions.innerHTML = state.playlists.length
    ? state.playlists.map((playlist) => `<label class="playlist-option"><input type="checkbox" value="${playlist.id}"> ${escapeHtml(playlist.name)} <span class="small muted">(${playlist.songIds.length})</span></label>`).join('')
    : '<p class="small muted">Noch keine Playlist vorhanden. Lege unten eine neue an.</p>';
  document.getElementById('new-playlist-name').value = '';
  settingsDialog.showModal();
}

settingsDialog.addEventListener('click', (event) => {
  if (event.target === settingsDialog) settingsDialog.close();
  if (event.target === mobileMenuDialog) mobileMenuDialog.close();
});

document.getElementById('confirm-add-button').addEventListener('click', (event) => {
  event.preventDefault();
  const chosen = [...dialogOptions.querySelectorAll('input:checked')].map((input) => Number(input.value));
  if (!chosen.length) { toast('Wähle mindestens eine Playlist.'); return; }
  for (const id of chosen) addSongsToPlaylist(id, ui.pendingSongIds);
  settingsDialog.close();
  toast('Playlist aktualisiert.');
  renderRoute();
});

document.getElementById('create-playlist-button').addEventListener('click', (event) => {
  event.preventDefault();
  const name = document.getElementById('new-playlist-name').value.trim();
  if (!name) { toast('Bitte einen Namen eingeben.'); return; }
  const playlist = createPlaylist(name, ui.pendingSongIds);
  settingsDialog.close();
  toast('Playlist angelegt.');
  location.hash = `#/playlist/${playlist.id}`;
});

/* ------------------------------------------------------------ m3u import */

function importM3uFile() {
  const input = document.createElement('input');
  input.type = 'file';
  input.accept = '.m3u,.m3u8,audio/x-mpegurl';
  input.addEventListener('change', async () => {
    const file = input.files?.[0];
    if (!file) return;
    try {
      if (file.size > MAX_BYTES) throw new Error('Playlist ist größer als 1 MiB.');
      const bytes = new Uint8Array(await file.arrayBuffer());
      const document_ = parseM3u(bytes);
      const report = resolveM3u(document_.entries, state.songs, null);
      report.malformedDirectives = document_.malformedDirectives;
      const summary = report.summary();
      const problems = summary.problems.map(([status, count]) => `${status}: ${count}`).join(', ');
      if (!summary.unique) throw new Error(`Keine Songs aus der Playlist in der Bibliothek gefunden.${problems ? ` (${problems})` : ''}`);
      const confirmed = window.confirm(`${summary.entries} Einträge, ${summary.resolved} aufgelöst, ${summary.unique} eindeutig.${summary.duplicates ? ` ${summary.duplicates} Duplikate entfernt.` : ''}${problems ? `\nProbleme: ${problems}` : ''}\n\nPlaylist anlegen?`);
      if (!confirmed) return;
      const playlist = createPlaylist(defaultPlaylistName(file.name), report.importIds);
      toast(`Playlist mit ${playlist.songIds.length} Songs importiert.`);
      location.hash = `#/playlist/${playlist.id}`;
    } catch (error) {
      toast(error.message);
    }
  });
  input.click();
}

/* --------------------------------------------------------- spotify import */

async function apiSearch(query) {
  const response = await fetch(`/api/yt/search?q=${encodeURIComponent(query)}`);
  const data = await response.json().catch(() => ({}));
  if (!response.ok) {
    const error = new Error(data.error || 'YouTube-Suche fehlgeschlagen.');
    error.fatal = response.status === 503;
    throw error;
  }
  return Array.isArray(data) ? data : [];
}

async function importSpotifyPlaylists(playlists) {
  const total = playlists.reduce((sum, playlist) => sum + playlist.tracks.length, 0);
  let done = 0;
  let matched = 0;
  let created = 0;
  toast(`Importiere 0/${total} Titel …`);
  for (const playlist of playlists) {
    const seen = new Set();
    const songs = [];
    for (const track of playlist.tracks) {
      try {
        let best = (await apiSearch(trackQuery(track)))[0];
        if (!best || !titleMatches(track, best)) {
          const retry = await apiSearch(artistQuery(track));
          const candidate = retry.find((result) => titleMatches(track, result)) || best || retry[0];
          if (candidate) best = candidate;
        }
        if (track.artist && (!best || !titleMatches(track, best))) {
          const byArtist = await apiSearch(track.artist);
          const candidate = byArtist.find((result) => titleMatches(track, result));
          if (candidate) best = candidate;
        }
        if (best && !seen.has(best.id)) {
          seen.add(best.id);
          songs.push(streamSong(best.id, track, best.durationMs));
          matched += 1;
        }
      } catch (error) {
        if (error.fatal) throw error;
      }
      done += 1;
      if (done % 5 === 0 || done === total) toast(`Importiere ${done}/${total} Titel …`);
    }
    if (songs.length) {
      const ids = registerStreamSongs(songs);
      createPlaylist(playlist.name, ids);
      created += 1;
    }
  }
  toast(`${created} Playlists mit ${matched} von ${total} Titeln importiert.`);
  renderRoute();
}

async function loadBundledPlaylists() {
  const marker = 'ltp.seedPlaylists';
  const version = 'playlists-v1';
  if (localStorage.getItem(marker) === version) return;
  try {
    const response = await fetch('seed-playlists.json', { cache: 'no-store' });
    if (!response.ok) return;
    const data = await response.json();
    let added = 0;
    for (const playlist of Array.isArray(data.playlists) ? data.playlists : []) {
      if (!playlist?.name || state.playlists.some((existing) => existing.name === playlist.name)) continue;
      const songs = (Array.isArray(playlist.tracks) ? playlist.tracks : [])
        .filter((track) => track && track.videoId)
        .map((track) => streamSong(track.videoId, { name: track.title, artist: track.artist, album: track.album }, track.durationMs));
      if (!songs.length) continue;
      createPlaylist(playlist.name, registerStreamSongs(songs));
      added += 1;
    }
    localStorage.setItem(marker, version);
    if (added) {
      toast(`${added} mitgelieferte Playlists geladen.`);
      renderRoute();
    }
  } catch {
    /* no bundled playlists */
  }
}

function importSpotifyFile() {
  const input = document.createElement('input');
  input.type = 'file';
  input.accept = '.json,application/json';
  input.addEventListener('change', async () => {
    const file = input.files?.[0];
    if (!file) return;
    try {
      if (file.size > 8 * 1024 * 1024) throw new Error('Die Datei ist größer als 8 MiB.');
      const playlists = parseSpotifyExport(await file.text());
      const total = playlists.reduce((sum, playlist) => sum + playlist.tracks.length, 0);
      if (!window.confirm(`${playlists.length} Playlists mit ${total} Titeln über YouTube suchen und anlegen? Das dauert einige Minuten.`)) return;
      await importSpotifyPlaylists(playlists);
    } catch (error) {
      toast(error.message);
    }
  });
  input.click();
}

/* --------------------------------------------------------------- actions */

async function handleAction(dataset) {
  const action = dataset.action;
  const id = dataset.id;

  switch (action) {
    case 'connect-library':
      await connectLibraryFolder();
      return;
    case 'refresh-library':
      await scanLibrary(true);
      return;
    case 'library-tab':
      ui.libraryTab = dataset.tab;
      renderRoute();
      return;
    case 'open-library':
      location.hash = '#/library';
      return;
    case 'new-playlist':
      openAddToPlaylist([]);
      return;
    case 'play-song': {
      const songs = songListFor(dataset.list).map(songById).filter(Boolean);
      player.playSongs(songs, Number(dataset.index) || 0);
      return;
    }
    case 'play-song-detail': {
      const song = songById(id);
      if (song) player.playItem(player.itemFor(song));
      return;
    }
    case 'shuffle-all': {
      const songs = shuffled(state.songs);
      if (!songs.length) { toast('Die Bibliothek ist leer.'); return; }
      player.playSongs(songs, 0);
      return;
    }
    case 'play-album': {
      const album = state.albums.find((entry) => entry.id === id);
      if (album) player.playSongs(album.songs, 0);
      return;
    }
    case 'queue-album': {
      const album = state.albums.find((entry) => entry.id === id);
      if (album) enqueue(album.songs);
      return;
    }
    case 'play-artist': {
      const artist = state.artists.find((entry) => entry.id === id);
      if (artist) player.playSongs(artist.songs, 0);
      return;
    }
    case 'queue-artist': {
      const artist = state.artists.find((entry) => entry.id === id);
      if (artist) enqueue(artist.songs);
      return;
    }
    case 'play-favorites':
      player.playSongs(sortSongs(favoriteSongs(), state.settings.defaultSortOption), 0);
      return;
    case 'play-playlist': {
      const playlist = playlistById(id);
      if (playlist) player.playSongs(playlistSongs(playlist), 0);
      return;
    }
    case 'toggle-favorite': {
      const favorite = toggleFavorite(id);
      toast(favorite ? 'Zu Favoriten hinzugefügt.' : 'Aus Favoriten entfernt.');
      renderRoute();
      return;
    }
    case 'add-to-playlist':
      openAddToPlaylist([id]);
      return;
    case 'open-mobile-menu':
      mobileMenuDialog.showModal();
      return;
    case 'close-mobile-menu':
      mobileMenuDialog.close();
      return;
    case 'add-album-to-playlist': {
      const album = state.albums.find((entry) => entry.id === id);
      if (album) openAddToPlaylist(album.songs.map((song) => song.id));
      return;
    }
    case 'add-to-queue': {
      const song = songById(id);
      if (song) {
        player.addToQueue(player.itemFor(song));
        toast('Zur Warteschlange hinzugefügt.');
      }
      return;
    }
    case 'playlist-up':
      movePlaylistSong(Number(dataset.playlist), id, 'up');
      renderRoute();
      return;
    case 'playlist-down':
      movePlaylistSong(Number(dataset.playlist), id, 'down');
      renderRoute();
      return;
    case 'playlist-remove':
      removeSongFromPlaylist(Number(dataset.playlist), id);
      renderRoute();
      return;
    case 'rename-playlist': {
      const playlist = playlistById(id);
      if (!playlist) return;
      const name = window.prompt('Neuer Playlist-Name', playlist.name);
      if (name && name.trim()) { renamePlaylist(Number(id), name.trim()); renderRoute(); }
      return;
    }
    case 'delete-playlist': {
      const playlist = playlistById(id);
      if (!playlist) return;
      if (!window.confirm(`Playlist „${playlist.name}“ löschen?`)) return;
      deletePlaylist(Number(id));
      toast('Playlist gelöscht.');
      location.hash = '#/playlists';
      return;
    }
    case 'export-m3u': {
      const playlist = playlistById(id);
      if (!playlist) return;
      try {
        const text = writeM3u(playlistSongs(playlist));
        const name = playlist.name.replace(/[\\/:*?"<>|]/g, '_');
        downloadBlob(`${name}.m3u8`, new Blob([text], { type: 'audio/x-mpegurl' }));
      } catch (error) {
        toast(error.message);
      }
      return;
    }
    case 'import-m3u':
      importM3uFile();
      return;
    case 'import-spotify':
      importSpotifyFile();
      return;
    case 'play-radio': {
      const station = [...ui.radio.results, ...state.radioFavorites].find((entry) => entry.stationUuid === dataset.uuid);
      if (!station) return;
      try {
        toast('Sender wird verbunden …');
        const resolved = await resolveStation(station);
        player.playItem(radioItem(resolved));
      } catch (error) {
        toast(error.message);
      }
      return;
    }
    case 'radio-favorite': {
      const station = [...ui.radio.results, ...state.radioFavorites].find((entry) => entry.stationUuid === dataset.uuid);
      if (!station) return;
      const favorite = toggleRadioFavorite(station);
      toast(favorite ? 'Sender zu Favoriten hinzugefügt.' : 'Sender entfernt.');
      renderRoute();
      return;
    }
    case 'podcast-favorite': {
      const podcast = [ui.podcastDetail.podcast, ...ui.podcasts.results, ...state.podcastFavorites]
        .find((entry) => entry && entry.id === Number(id));
      if (!podcast) return;
      const favorite = togglePodcastFavorite(podcast);
      toast(favorite ? 'Podcast abonniert.' : 'Abo entfernt.');
      renderRoute();
      return;
    }
    case 'play-episode': {
      const episode = ui.podcastDetail.episodes[Number(dataset.index)];
      const podcast = ui.podcastDetail.podcast;
      if (!episode || !podcast) return;
      player.playItem(podcastItem(episode, podcast));
      markListened(episode);
      renderRoute();
      return;
    }
    case 'genre-select':
      ui.genres.selected = dataset.genre;
      loadGenres();
      return;
    case 'play-queue-index':
      player.playQueueIndex(Number(dataset.index));
      renderRoute();
      return;
    case 'clear-queue':
      player.clearQueue();
      renderRoute();
      return;
    case 'clear-library': {
      if (!window.confirm('Bibliothek zurücksetzen? Songs, Cover, Ordnerzugriff und Favoriten werden entfernt. Playlists bleiben.')) return;
      await clearLibrary();
      player.clearQueue();
      toast('Bibliothek zurückgesetzt.');
      renderRoute();
      return;
    }
    case 'persist-storage': {
      const persisted = await navigator.storage?.persist?.();
      toast(persisted ? 'Dauerhafter Speicher aktiviert.' : 'Browser gewährt keinen dauerhaften Speicher.');
      return;
    }
    default:
  }
}

function enqueue(songs) {
  if (!songs.length) return;
  if (!player.queue.length) {
    player.playSongs(songs, 0);
    return;
  }
  for (const song of songs) player.addToQueue(player.itemFor(song));
  toast(`${songs.length} Songs zur Warteschlange hinzugefügt.`);
}

/* --------------------------------------------------------------- events */

document.addEventListener('click', async (event) => {
  const target = event.target.closest('[data-action]');
  if (target) {
    if (target.dataset.action === 'seek-input') return;
    event.preventDefault();
    try {
      await handleAction(target.dataset);
    } catch (error) {
      toast(error.message || 'Aktion fehlgeschlagen.');
    }
    return;
  }
  if (event.target.closest('#theme-toggle')) {
    const dark = document.documentElement.dataset.theme !== 'light';
    saveSettings({ themeMode: dark ? 'LIGHT' : 'DARK' });
    applyTheme();
  }
});

document.addEventListener('submit', (event) => {
  const form = event.target.closest('[data-form]');
  if (form) {
    event.preventDefault();
    const data = new FormData(form);
    switch (form.dataset.form) {
      case 'local-search': {
        const q = String(data.get('q') || '').trim();
        ui.search = q;
        location.hash = q ? `#/search?q=${encodeURIComponent(q)}` : '#/search';
        break;
      }
      case 'radio-search':
        ui.radio.filters.query = String(data.get('query') || '').trim();
        loadRadio(false);
        break;
      case 'radio-filter':
        ui.radio.filters.genre = String(data.get('genre') || '');
        ui.radio.filters.countryCode = String(data.get('countryCode') || '').toUpperCase();
        ui.radio.filters.language = String(data.get('language') || '');
        loadRadio(false);
        break;
      case 'podcast-search':
        searchPodcastsNow(String(data.get('query') || '').trim());
        break;
      default:
    }
    return;
  }
  if (event.target.id === 'global-search-form') {
    event.preventDefault();
    const q = document.getElementById('global-search-input').value.trim();
    ui.search = q;
    const target = q ? `#/search?q=${encodeURIComponent(q)}` : '#/search';
    if (location.hash === target) renderRoute();
    else location.hash = target;
  }
});

document.addEventListener('change', (event) => {
  const setting = event.target.closest('[data-setting]');
  if (setting) {
    const key = setting.dataset.setting;
    const value = setting.type === 'checkbox' ? setting.checked : setting.value;
    saveSettings({ [key]: value });
    if (key === 'themeMode') applyTheme();
    if (key === 'defaultSortOption') renderRoute();
    return;
  }
  if (event.target.id === 'player-volume') {
    player.audio.volume = Number(event.target.value) / 100;
  }
  if (event.target.id === 'player-seek') {
    const duration = player.durationMs();
    if (duration) player.seek((Number(event.target.value) / 1000) * duration);
  }
  if (event.target.matches('[data-action="seek-input"]')) {
    const duration = player.durationMs();
    if (duration) player.seek((Number(event.target.value) / 1000) * duration);
  }
});

document.addEventListener('input', (event) => {
  if (event.target.id === 'player-seek' || event.target.matches('[data-action="seek-input"]')) {
    const duration = player.durationMs();
    if (!duration) return;
    const position = (Number(event.target.value) / 1000) * duration;
    if (event.target.id === 'player-seek') positionLabel.textContent = formatDuration(position);
    const now = document.getElementById('now-position');
    if (now) now.textContent = formatDuration(position);
  }
});

document.addEventListener('keydown', (event) => {
  if (event.code !== 'Space' || event.target.closest('input, textarea, select, button, a')) return;
  event.preventDefault();
  player.toggle();
});

document.addEventListener('click', (event) => {
  const control = event.target.closest('[data-player]');
  if (!control) return;
  event.preventDefault();
  switch (control.dataset.player) {
    case 'toggle': player.toggle(); break;
    case 'next': player.next(); break;
    case 'previous': player.previous(); break;
    case 'shuffle': player.toggleShuffle(); break;
    case 'repeat': player.cycleRepeat(); break;
    default:
  }
  updatePlayerBar();
  if (['now-playing', 'queue'].includes(readRoute().parts[0])) renderRoute();
});

/* ----------------------------------------------------------- player bar */

function updatePlayerBar() {
  const item = player.current();
  playerBar.hidden = !item;
  if (!item) return;

  const title = player.currentTitle();
  playerTitle.textContent = title;
  playerTitle.href = '#/now-playing';
  playerArtist.textContent = player.currentArtist() || '';
  playButton.classList.toggle('playing', !player.audio.paused);
  shuffleButton.classList.toggle('active', player.shuffle);
  repeatButton.classList.toggle('active', player.repeat !== 'off');
  repeatButton.classList.toggle('repeat-one-mode', player.repeat === 'one');

  if (item.kind === 'local') {
    const song = songById(item.id);
    setArt(playerArt, { songId: song?.hasArtwork ? song.id : null });
  } else if (item.kind === 'radio') {
    setArt(playerArt, { src: item.station.favicon || null });
  } else if (item.kind === 'youtube') {
    setArt(playerArt, { src: `https://i.ytimg.com/vi/${item.videoId}/mqdefault.jpg` });
  } else {
    setArt(playerArt, { src: item.episode.artworkUrl || item.podcast?.artworkUrl || null });
  }

  const duration = player.durationMs();
  const position = player.positionMs();
  seekSlider.value = duration ? String(Math.round((position / duration) * 1000)) : '0';
  positionLabel.textContent = formatDuration(position);
  durationLabel.textContent = item.kind === 'radio' ? 'LIVE' : formatDuration(duration);
  seekSlider.disabled = item.kind === 'radio';
  volumeSlider.value = String(Math.round(player.audio.volume * 100));
}

function updateProgress() {
  const item = player.current();
  if (!item) return;
  const duration = player.durationMs();
  const position = player.positionMs();
  if (readRoute().parts[0] === 'now-playing') {
    const nowPosition = document.getElementById('now-position');
    const nowDuration = document.getElementById('now-duration');
    if (nowPosition) nowPosition.textContent = formatDuration(position);
    if (nowDuration) nowDuration.textContent = item.kind === 'radio' ? 'LIVE' : formatDuration(duration);
  }
  const nowSeek = view.querySelector('[data-action="seek-input"]');
  if (nowSeek && duration) nowSeek.value = String(Math.round((position / duration) * 1000));
  seekSlider.value = duration ? String(Math.round((position / duration) * 1000)) : '0';
  positionLabel.textContent = formatDuration(position);
  durationLabel.textContent = item.kind === 'radio' ? 'LIVE' : formatDuration(duration);
}

playerEvents.addEventListener('time', updateProgress);
playerEvents.addEventListener('change', () => {
  updatePlayerBar();
  const root = readRoute().parts[0];
  if (root === 'now-playing' || root === 'queue') renderRoute();
});
playerEvents.addEventListener('queue', () => {
  updatePlayerBar();
  const root = readRoute().parts[0];
  if (root === 'now-playing' || root === 'queue' || root === 'radio') renderRoute();
});
playerEvents.addEventListener('error', () => {
  toast(player.error || 'Wiedergabefehler.');
});

/* ------------------------------------------------------------------ init */

player.init();
applyTheme();
loadBundledPlaylists();
renderRoute();
updatePlayerBar();

loadPersistedLibrary((progress) => {
  state.scanProgress = progress;
  updateScanStatus(progress);
}).then(() => {
  state.scanProgress = null;
  renderRoute();
  updatePlayerBar();
}).catch((error) => {
  state.scanError = error.message;
  state.scanProgress = null;
  renderRoute();
});
