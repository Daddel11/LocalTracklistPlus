import {
  AUDIO_EXTENSIONS, compareRaw, compareText, extensionOf, isAudioFile, normalizeKey,
  parseYear, parsePositiveOrdinal, resolvedAlbum, resolvedArtist, resolvedTitle,
} from './util.js';
import { parseAudioFile } from './metadata.js';

export const SortOption = Object.freeze({
  TITLE: 'TITLE',
  ARTIST: 'ARTIST',
  ALBUM: 'ALBUM',
  DURATION: 'DURATION',
  DATE_ADDED: 'DATE_ADDED',
});

const MIME_TYPES = {
  mp3: 'audio/mpeg', m4a: 'audio/mp4', m4b: 'audio/mp4', aac: 'audio/aac',
  flac: 'audio/flac', ogg: 'audio/ogg', oga: 'audio/ogg', opus: 'audio/ogg',
  wav: 'audio/wav', webm: 'audio/webm',
};

/* ------------------------------------------------------------- grouping IDs */

function groupingComponent(value) {
  const normalized = value && value.trim() ? normalizeKey(value) : null;
  return normalized === null ? 'missing' : `value:${normalized.length}:${normalized}`;
}

export function artistGroupingKey(trackArtist) {
  return `artist:${groupingComponent(trackArtist)}`;
}

export function albumGroupingKey(album, albumArtist, trackArtist) {
  const groupingArtist = albumArtist && albumArtist.trim() ? albumArtist : trackArtist;
  return `album:${groupingComponent(album)}|artist:${groupingComponent(groupingArtist)}`;
}

export function albumGroupingArtist(song) {
  return song.albumArtist && song.albumArtist.trim()
    ? song.albumArtist
    : (song.artist && song.artist.trim() ? song.artist : null);
}

/* ------------------------------------------------------------------ sorting */

function descendingMissingLast(a, b) {
  const aMissing = !(a > 0);
  const bMissing = !(b > 0);
  if (aMissing !== bMissing) return aMissing ? 1 : -1;
  return compareRaw(b, a);
}

export function songComparator(option) {
  switch (option) {
    case SortOption.ARTIST:
      return (a, b) => compareText(resolvedArtist(a), resolvedArtist(b))
        || compareText(resolvedAlbum(a), resolvedAlbum(b))
        || compareText(resolvedTitle(a), resolvedTitle(b))
        || compareRaw(a.id, b.id);
    case SortOption.ALBUM:
      return (a, b) => compareText(resolvedAlbum(a), resolvedAlbum(b))
        || compareText(resolvedArtist(a), resolvedArtist(b))
        || compareRaw(ordinalKey(a.discNumber), ordinalKey(b.discNumber))
        || compareRaw(ordinalKey(a.trackNumber), ordinalKey(b.trackNumber))
        || compareText(resolvedTitle(a), resolvedTitle(b))
        || compareRaw(a.id, b.id);
    case SortOption.DURATION:
      return (a, b) => descendingMissingLast(a.durationMs, b.durationMs)
        || compareText(resolvedTitle(a), resolvedTitle(b))
        || compareText(resolvedArtist(a), resolvedArtist(b))
        || compareText(resolvedAlbum(a), resolvedAlbum(b))
        || compareRaw(a.id, b.id);
    case SortOption.DATE_ADDED:
      return (a, b) => descendingMissingLast(a.dateAddedEpochSeconds, b.dateAddedEpochSeconds)
        || compareText(resolvedTitle(a), resolvedTitle(b))
        || compareText(resolvedArtist(a), resolvedArtist(b))
        || compareText(resolvedAlbum(a), resolvedAlbum(b))
        || compareRaw(a.id, b.id);
    case SortOption.TITLE:
    default:
      return (a, b) => compareText(resolvedTitle(a), resolvedTitle(b))
        || compareText(resolvedArtist(a), resolvedArtist(b))
        || compareText(resolvedAlbum(a), resolvedAlbum(b))
        || compareRaw(a.id, b.id);
  }
}

function ordinalKey(value) {
  return value && value > 0 ? String(value).padStart(9, '0') : '\uffff';
}

export function sortSongs(songs, option) {
  return [...songs].sort(songComparator(option));
}

export function sortAlbumTracks(songs) {
  return [...songs].sort((a, b) => compareRaw(ordinalKey(a.discNumber), ordinalKey(b.discNumber))
    || compareRaw(ordinalKey(a.trackNumber), ordinalKey(b.trackNumber))
    || compareText(resolvedTitle(a), resolvedTitle(b))
    || compareRaw(a.id, b.id));
}

export function sortAlbums(albums) {
  return [...albums].sort((a, b) => compareText(a.title, b.title)
    || compareText(resolvedArtist({ artist: a.artist }), resolvedArtist({ artist: b.artist }))
    || compareRaw(a.id, b.id));
}

export function sortArtists(artists) {
  return [...artists].sort((a, b) => compareText(a.name, b.name) || compareRaw(a.id, b.id));
}

/* --------------------------------------------------------------- aggregates */

export function buildAlbums(songs) {
  const groups = new Map();
  for (const song of songs) {
    const id = albumGroupingKey(song.album, song.albumArtist, song.artist);
    let group = groups.get(id);
    if (!group) {
      group = { id, title: resolvedAlbum(song), artist: albumGroupingArtist(song), songs: [] };
      groups.set(id, group);
    }
    group.songs.push(song);
  }
  return sortAlbums([...groups.values()].map((group) => {
    const tracks = sortAlbumTracks(group.songs);
    const artworkSong = tracks.find((song) => song.hasArtwork) || null;
    return {
      ...group,
      songs: tracks,
      songCount: tracks.length,
      totalDurationMs: tracks.reduce((sum, song) => sum + (song.durationMs || 0), 0),
      artworkSongId: artworkSong ? artworkSong.id : null,
    };
  }));
}

export function buildArtists(songs) {
  const groups = new Map();
  for (const song of songs) {
    const id = artistGroupingKey(song.artist);
    let group = groups.get(id);
    if (!group) {
      group = { id, name: resolvedArtist(song), songs: [] };
      groups.set(id, group);
    }
    group.songs.push(song);
  }
  return sortArtists([...groups.values()].map((group) => {
    const artworkSong = group.songs.find((song) => song.hasArtwork) || null;
    return {
      ...group,
      songCount: group.songs.length,
      totalDurationMs: group.songs.reduce((sum, song) => sum + (song.durationMs || 0), 0),
      artworkSongId: artworkSong ? artworkSong.id : null,
    };
  }));
}

/* ------------------------------------------------------------------ search */

export function searchLibrary(query, songs, albums, artists) {
  const normalized = normalizeKey(query);
  const result = { query: normalized, songs: [], albums: [], artists: [] };
  if (!normalized) return result;
  const matches = (value) => normalizeKey(value).includes(normalized);
  result.songs = songs.filter((song) => matches(resolvedTitle(song))
    || matches(resolvedArtist(song))
    || matches(resolvedAlbum(song))
    || matches(song.displayName));
  result.albums = albums.filter((album) => matches(album.title)
    || (album.artist && matches(album.artist)));
  result.artists = artists.filter((artist) => matches(artist.name));
  return result;
}

/* ------------------------------------------------------------ scan helpers */

export function songIdForPath(relativePath) {
  return `file:${relativePath}`;
}

function mimeFor(name) {
  return MIME_TYPES[extensionOf(name)] || 'audio/*';
}

async function* walkDirectory(directory, prefix, depth = 0) {
  if (depth > 32) return;
  for await (const entry of directory.values()) {
    const name = entry.name;
    if (!name || name.startsWith('.')) continue;
    if (entry.kind === 'file') {
      if (isAudioFile(name)) yield { fileHandle: entry, relativePath: prefix + name };
    } else if (entry.kind === 'directory') {
      if (name === 'node_modules' || name === 'build' || name === 'AppData') continue;
      yield* walkDirectory(entry, `${prefix}${name}/`, depth + 1);
    }
  }
}

async function readCachedSong(cache, relativePath, fileHandle) {
  const id = songIdForPath(relativePath);
  const cached = cache.get(id);
  if (!cached) return null;
  const file = await fileHandle.getFile();
  if (cached.size !== file.size || cached.lastModified !== file.lastModified) return null;
  return { ...cached, displayName: file.name, size: file.size, lastModified: file.lastModified };
}

function emptySong(relativePath, file) {
  const displayName = file.name;
  return {
    id: songIdForPath(relativePath),
    sourceType: 'DOCUMENT',
    contentUri: songIdForPath(relativePath),
    title: null,
    artist: null,
    album: null,
    albumArtist: null,
    durationMs: 0,
    trackNumber: null,
    discNumber: null,
    year: null,
    genre: null,
    dateAddedEpochSeconds: Math.max(0, Math.floor(file.lastModified / 1000)),
    dateModifiedEpochSeconds: Math.max(0, Math.floor(file.lastModified / 1000)),
    displayName,
    relativePath,
    folder: relativePath.includes('/') ? relativePath.slice(0, relativePath.lastIndexOf('/')) : '',
    mimeType: mimeFor(displayName),
    size: file.size,
    lastModified: file.lastModified,
    technical: {},
    hasArtwork: false,
    fileHandle,
  };
}

/**
 * Scans a directory handle incrementally. Unchanged files reuse cached metadata.
 * The caller stores the returned records and artwork blobs.
 */
export async function scanLibrary(rootHandle, cache, options = {}) {
  const {
    onProgress = () => {},
    saveArtwork = async () => {},
    shouldCancel = () => false,
    concurrency = 4,
  } = options;

  const files = [];
  for await (const item of walkDirectory(rootHandle, '')) {
    if (shouldCancel()) throw new Error('Scan cancelled');
    files.push(item);
    if (files.length % 200 === 0) onProgress({ phase: 'discovering', found: files.length });
  }

  const songs = new Array(files.length);
  let done = 0;
  let nextIndex = 0;

  async function worker() {
    while (nextIndex < files.length) {
      if (shouldCancel()) throw new Error('Scan cancelled');
      const index = nextIndex++;
      const { fileHandle, relativePath } = files[index];
      const file = await fileHandle.getFile();
      let song = await readCachedSong(cache, relativePath, fileHandle);
      if (!song) {
        song = emptySong(relativePath, file);
        try {
          const parsed = await parseAudioFile(file);
          song.title = parsed.title;
          song.artist = parsed.artist;
          song.album = parsed.album;
          song.albumArtist = parsed.albumArtist;
          song.trackNumber = parsed.trackNumber;
          song.discNumber = parsed.discNumber;
          song.year = parsed.year;
          song.genre = parsed.genre;
          song.durationMs = parsed.durationMs;
          song.technical = parsed.technical;
          if (parsed.picture && parsed.picture.data && parsed.picture.data.length > 0) {
            const blob = new Blob([parsed.picture.data], { type: parsed.picture.mime || 'image/jpeg' });
            song.hasArtwork = true;
            await saveArtwork(song.id, blob);
          }
        } catch (error) {
          console.warn('Metadata read failed', relativePath, error);
        }
      }
      song.fileHandle = fileHandle;
      songs[index] = song;
      done += 1;
      if (done === files.length || done % 10 === 0) {
        onProgress({ phase: 'reading', done, total: files.length, current: relativePath });
      }
    }
  }

  await Promise.all(Array.from({ length: Math.min(concurrency, Math.max(1, files.length)) }, worker));
  onProgress({ phase: 'done', done: files.length, total: files.length });
  return songs.filter(Boolean);
}

export function isSupportedFile(name) {
  return AUDIO_EXTENSIONS.has(extensionOf(name));
}

/** Fallback for browsers without the File System Access API. Not persisted. */
export async function scanFileList(files, options = {}) {
  const { onProgress = () => {}, saveArtwork = async () => {}, concurrency = 4 } = options;
  const input = [...files].filter((file) => isAudioFile(file.name));
  const songs = new Array(input.length);
  let nextIndex = 0;
  let done = 0;
  async function worker() {
    while (nextIndex < input.length) {
      const index = nextIndex++;
      const file = input[index];
      const relativePath = (file.webkitRelativePath || file.name).replaceAll('\\', '/');
      const song = emptySong(relativePath, file);
      song.file = file;
      song.fileHandle = null;
      try {
        const parsed = await parseAudioFile(file);
        song.title = parsed.title;
        song.artist = parsed.artist;
        song.album = parsed.album;
        song.albumArtist = parsed.albumArtist;
        song.trackNumber = parsed.trackNumber;
        song.discNumber = parsed.discNumber;
        song.year = parsed.year;
        song.genre = parsed.genre;
        song.durationMs = parsed.durationMs;
        song.technical = parsed.technical;
        if (parsed.picture?.data?.length) {
          song.hasArtwork = true;
          await saveArtwork(song.id, new Blob([parsed.picture.data], { type: parsed.picture.mime || 'image/jpeg' }));
        }
      } catch (error) {
        console.warn('Metadata read failed', relativePath, error);
      }
      songs[index] = song;
      done += 1;
      if (done === input.length || done % 10 === 0) onProgress({ phase: 'reading', done, total: input.length, current: relativePath });
    }
  }
  await Promise.all(Array.from({ length: Math.min(concurrency, Math.max(1, input.length)) }, worker));
  onProgress({ phase: 'done', done: input.length, total: input.length });
  return songs.filter(Boolean);
}

export { parsePositiveOrdinal, parseYear };
