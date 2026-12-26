import { buildAlbums, buildArtists, scanLibrary, scanFileList } from './library.js';
import { SortOption } from './library.js';

const DB_NAME = 'localtracklist-web';
const DB_VERSION = 1;

const KEYS = {
  settings: 'ltp.settings',
  favorites: 'ltp.favorites',
  playlists: 'ltp.playlists',
  recent: 'ltp.recent',
  queue: 'ltp.queue',
  radioFavorites: 'ltp.radioFavorites',
  radioCache: 'ltp.radioCache',
  podcastFavorites: 'ltp.podcastFavorites',
  podcastListened: 'ltp.podcastListened',
  volume: 'ltp.volume',
  shuffle: 'ltp.shuffle',
  repeat: 'ltp.repeat',
  libraryFallback: 'ltp.libraryFallback',
  streamTracks: 'ltp.streamTracks',
};

const DEFAULT_SETTINGS = { themeMode: 'DARK', showFileNamesWhenMetadataMissing: true, defaultSortOption: SortOption.TITLE };

function readJson(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw === null ? fallback : JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function writeJson(key, value) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch (error) {
    console.warn('Could not persist', key, error);
  }
}

let dbPromise = null;

function openDb() {
  if (!dbPromise) {
    dbPromise = new Promise((resolve, reject) => {
      const request = indexedDB.open(DB_NAME, DB_VERSION);
      request.onupgradeneeded = () => {
        const db = request.result;
        if (!db.objectStoreNames.contains('library')) db.createObjectStore('library', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('artwork')) db.createObjectStore('artwork');
        if (!db.objectStoreNames.contains('roots')) db.createObjectStore('roots');
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  }
  return dbPromise;
}

async function tx(storeName, mode, action) {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const transaction = db.transaction(storeName, mode);
    const store = transaction.objectStore(storeName);
    let result;
    try {
      result = action(store);
    } catch (error) {
      reject(error);
      return;
    }
    transaction.oncomplete = () => resolve(result);
    transaction.onerror = () => reject(transaction.error);
  });
}

function requestPromise(request) {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

export const db = {
  async loadSongs() {
    const dbh = await openDb();
    const store = dbh.transaction('library', 'readonly').objectStore('library');
    return requestPromise(store.getAll());
  },
  async saveSongs(records, removedIds = []) {
    const dbh = await openDb();
    return new Promise((resolve, reject) => {
      const transaction = dbh.transaction('library', 'readwrite');
      const store = transaction.objectStore('library');
      for (const record of records) {
        const { file, ...persisted } = record;
        store.put(persisted);
      }
      for (const id of removedIds) store.delete(id);
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
    });
  },
  async clearLibrary() {
    const dbh = await openDb();
    return new Promise((resolve, reject) => {
      const transaction = dbh.transaction(['library', 'artwork'], 'readwrite');
      transaction.objectStore('library').clear();
      transaction.objectStore('artwork').clear();
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
    });
  },
  async saveArtwork(id, blob) {
    const dbh = await openDb();
    return new Promise((resolve, reject) => {
      const transaction = dbh.transaction('artwork', 'readwrite');
      transaction.objectStore('artwork').put(blob, id);
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
    });
  },
  async getArtwork(id) {
    const dbh = await openDb();
    const store = dbh.transaction('artwork', 'readonly').objectStore('artwork');
    return requestPromise(store.get(id));
  },
  async deleteArtwork(ids) {
    if (!ids.length) return;
    const dbh = await openDb();
    return new Promise((resolve, reject) => {
      const transaction = dbh.transaction('artwork', 'readwrite');
      const store = transaction.objectStore('artwork');
      for (const id of ids) store.delete(id);
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
    });
  },
  async setRootHandle(handle) {
    const dbh = await openDb();
    return new Promise((resolve, reject) => {
      const transaction = dbh.transaction('roots', 'readwrite');
      transaction.objectStore('roots').put(handle, 'root');
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
    });
  },
  async getRootHandle() {
    const dbh = await openDb();
    const store = dbh.transaction('roots', 'readonly').objectStore('roots');
    return requestPromise(store.get('root'));
  },
  async clearRootHandle() {
    const dbh = await openDb();
    return new Promise((resolve, reject) => {
      const transaction = dbh.transaction('roots', 'readwrite');
      transaction.objectStore('roots').delete('root');
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
    });
  },
};

export const state = {
  songs: [],
  albums: [],
  artists: [],
  songMap: new Map(),
  favorites: new Set(readJson(KEYS.favorites, [])),
  playlists: readJson(KEYS.playlists, []),
  streamSongs: readJson(KEYS.streamTracks, []),
  recent: readJson(KEYS.recent, []),
  settings: { ...DEFAULT_SETTINGS, ...readJson(KEYS.settings, {}) },
  radioFavorites: readJson(KEYS.radioFavorites, []),
  podcastFavorites: readJson(KEYS.podcastFavorites, []),
  podcastListened: new Set(readJson(KEYS.podcastListened, [])),
  rootName: null,
  hasRootHandle: false,
  libraryLoaded: false,
  scanProgress: null,
  scanError: null,
  view: { hash: '#/home', params: {} },
};
state.songMap = new Map(state.streamSongs.map((song) => [song.id, song]));

export function applyLibrary(songs) {
  state.songs = songs;
  state.songMap = new Map([...songs, ...state.streamSongs].map((song) => [song.id, song]));
  state.albums = buildAlbums(songs);
  state.artists = buildArtists(songs);
  state.libraryLoaded = true;
}

export function persistFavorites() {
  state.favorites = new Set(state.favorites);
  writeJson(KEYS.favorites, [...state.favorites]);
}

export function toggleFavorite(songId) {
  if (state.favorites.has(songId)) state.favorites.delete(songId);
  else state.favorites.add(songId);
  persistFavorites();
  return state.favorites.has(songId);
}

export function favoriteSongs() {
  return state.songs.filter((song) => state.favorites.has(song.id));
}

export function saveSettings(patch) {
  state.settings = { ...state.settings, ...patch };
  writeJson(KEYS.settings, state.settings);
}

export function addRecent(songId) {
  if (!songId) return;
  state.recent = [{ id: songId, at: Date.now() }, ...state.recent.filter((entry) => entry.id !== songId)].slice(0, 100);
  writeJson(KEYS.recent, state.recent);
}

export function recentSongs(limit = 20) {
  const result = [];
  for (const entry of state.recent) {
    const song = state.songMap.get(entry.id);
    if (song) result.push(song);
    if (result.length >= limit) break;
  }
  return result;
}

/* ---------------------------------------------------------------- playlists */

function persistPlaylists() {
  writeJson(KEYS.playlists, state.playlists);
}

export function playlistById(id) {
  return state.playlists.find((playlist) => playlist.id === Number(id)) || null;
}

export function playlistSongs(playlist) {
  if (!playlist) return [];
  return playlist.songIds.map((id) => state.songMap.get(id)).filter(Boolean);
}

/** Registers imported YouTube tracks outside the scanned library and returns their ids. */
export function registerStreamSongs(tracks) {
  const known = new Set(state.streamSongs.map((song) => song.id));
  for (const track of tracks) {
    if (known.has(track.id)) continue;
    known.add(track.id);
    state.streamSongs.push(track);
    state.songMap.set(track.id, track);
  }
  writeJson(KEYS.streamTracks, state.streamSongs);
  return tracks.map((track) => track.id);
}

export function createPlaylist(name, songIds = []) {
  const id = Date.now() + Math.floor(Math.random() * 1000);
  const trimmed = (name || '').trim() || 'New playlist';
  const playlist = {
    id,
    name: trimmed,
    createdAt: Date.now(),
    updatedAt: Date.now(),
    songIds: [...new Set(songIds.filter((songId) => state.songMap.has(songId)))],
  };
  state.playlists = [...state.playlists, playlist];
  persistPlaylists();
  return playlist;
}

export function renamePlaylist(id, name) {
  const playlist = playlistById(id);
  if (!playlist) return;
  const trimmed = (name || '').trim();
  if (trimmed) playlist.name = trimmed;
  playlist.updatedAt = Date.now();
  persistPlaylists();
}

export function deletePlaylist(id) {
  state.playlists = state.playlists.filter((playlist) => playlist.id !== Number(id));
  persistPlaylists();
}

export function addSongsToPlaylist(id, songIds) {
  const playlist = playlistById(id);
  if (!playlist) return 0;
  const existing = new Set(playlist.songIds);
  const additions = songIds.filter((songId) => state.songMap.has(songId) && !existing.has(songId));
  if (additions.length) {
    playlist.songIds = [...playlist.songIds, ...additions];
    playlist.updatedAt = Date.now();
    persistPlaylists();
  }
  return additions.length;
}

export function removeSongFromPlaylist(id, songId) {
  const playlist = playlistById(id);
  if (!playlist) return;
  playlist.songIds = playlist.songIds.filter((entry) => entry !== songId);
  playlist.updatedAt = Date.now();
  persistPlaylists();
}

export function movePlaylistSong(id, songId, direction) {
  const playlist = playlistById(id);
  if (!playlist) return;
  const index = playlist.songIds.indexOf(songId);
  const target = index + direction;
  if (index < 0 || target < 0 || target >= playlist.songIds.length) return;
  const ids = [...playlist.songIds];
  [ids[index], ids[target]] = [ids[target], ids[index]];
  playlist.songIds = ids;
  playlist.updatedAt = Date.now();
  persistPlaylists();
}

/* ------------------------------------------------------------------- radio */

export function saveRadioFavorites(stations) {
  state.radioFavorites = stations.slice(0, 200);
  writeJson(KEYS.radioFavorites, state.radioFavorites);
}

export function readRadioCache() {
  return readJson(KEYS.radioCache, null);
}

export function writeRadioCache(value) {
  writeJson(KEYS.radioCache, value);
}

/* ---------------------------------------------------------------- podcasts */

export function savePodcastFavorites(podcasts) {
  state.podcastFavorites = podcasts;
  writeJson(KEYS.podcastFavorites, podcasts);
}

export function savePodcastListened() {
  writeJson(KEYS.podcastListened, [...state.podcastListened]);
}

/* ------------------------------------------------------------------ library */

export function setLibraryFallback(songs) {
  state.libraryLoaded = true;
  state.rootName = songs[0]?.relativePath?.split('/')[0] || 'Lokaler Ordner';
  state.hasRootHandle = false;
  applyLibrary(songs);
  writeJson(KEYS.libraryFallback, { savedAt: Date.now(), count: songs.length });
}

export async function refreshLibrary({ onProgress, requestPermission = false, useFallback = false } = {}) {
  if (useFallback || !window.showDirectoryPicker) {
    throw new Error('Für die dauerhafte Bibliothek wird Chrome oder Edge mit Ordnerzugriff benötigt.');
  }
  const handle = await db.getRootHandle();
  if (!handle) throw new Error('Kein Bibliotheksordner ausgewählt.');
  let permission = await handle.queryPermission({ mode: 'read' });
  if (permission !== 'granted' && requestPermission) {
    permission = await handle.requestPermission({ mode: 'read' });
  }
  if (permission !== 'granted') throw new Error('Zugriff auf den Bibliotheksordner wurde nicht erlaubt.');
  state.rootName = handle.name;
  state.hasRootHandle = true;
  state.scanError = null;
  const cached = await db.loadSongs();
  const cache = new Map(cached.map((song) => [song.id, song]));
  const songs = await scanLibrary(handle, cache, {
    saveArtwork: db.saveArtwork,
    onProgress: (progress) => {
      state.scanProgress = progress;
      onProgress?.(progress);
    },
  });
  const currentIds = new Set(songs.map((song) => song.id));
  const removed = cached.filter((song) => !currentIds.has(song.id)).map((song) => song.id);
  await db.saveSongs(songs, removed);
  if (removed.length) await db.deleteArtwork(removed);
  applyLibrary(songs);
  return songs;
}

export async function chooseLibraryFolder() {
  if (!window.showDirectoryPicker) throw new Error('Dieser Browser unterstützt keinen dauerhaften Ordnerzugriff. Nutze Chrome oder Edge.');
  const handle = await window.showDirectoryPicker({ id: 'music-library', mode: 'read' });
  await db.setRootHandle(handle);
  state.rootName = handle.name;
  state.hasRootHandle = true;
  return handle;
}

export async function importFolderFallback(fileList, onProgress) {
  const songs = await scanFileList(fileList, { saveArtwork: db.saveArtwork, onProgress });
  setLibraryFallback(songs);
  return songs;
}

export async function loadPersistedLibrary(onProgress) {
  state.albums = [];
  state.artists = [];
  const handle = await db.getRootHandle();
  if (handle) {
    state.rootName = handle.name;
    state.hasRootHandle = true;
    const permission = await handle.queryPermission({ mode: 'read' });
    if (permission === 'granted') {
      try {
        await refreshLibrary({ onProgress });
        return true;
      } catch (error) {
        state.scanError = error.message;
      }
    }
    const cached = await db.loadSongs();
    if (cached.length) {
      applyLibrary(cached);
      return true;
    }
    return false;
  }
  return false;
}

export async function clearLibrary() {
  await db.clearLibrary();
  await db.clearRootHandle();
  state.songs = [];
  state.albums = [];
  state.artists = [];
  state.songMap = new Map(state.streamSongs.map((song) => [song.id, song]));
  state.libraryLoaded = false;
  state.rootName = null;
  state.hasRootHandle = false;
  state.favorites = new Set();
  persistFavorites();
  localStorage.removeItem(KEYS.libraryFallback);
}

export { KEYS };
