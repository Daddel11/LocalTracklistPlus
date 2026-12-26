export const AUDIO_EXTENSIONS = new Set([
  'mp3', 'm4a', 'm4b', 'aac', 'flac', 'ogg', 'oga', 'opus', 'wav', 'webm',
]);

export const UNKNOWN_ARTIST = 'Unknown artist';
export const UNKNOWN_ALBUM = 'Unknown album';

export function extensionOf(name) {
  const dot = name.lastIndexOf('.');
  return dot < 0 ? '' : name.slice(dot + 1).toLowerCase();
}

export function isAudioFile(name) {
  return AUDIO_EXTENSIONS.has(extensionOf(name));
}

/** Q3.3: trim + locale-independent lowercase. */
export function normalizeKey(value) {
  return String(value ?? '').trim().toLowerCase();
}

export function compareText(a, b) {
  a = normalizeKey(a);
  b = normalizeKey(b);
  return a < b ? -1 : a > b ? 1 : 0;
}

export function compareRaw(a, b) {
  return a < b ? -1 : a > b ? 1 : 0;
}

export function resolvedTitle(song) {
  return song.title && song.title.trim() ? song.title : song.displayName.replace(/\.[^./\\]*$/, '');
}

export function resolvedArtist(song) {
  return song.artist && song.artist.trim() ? song.artist : UNKNOWN_ARTIST;
}

export function resolvedAlbum(song) {
  return song.album && song.album.trim() ? song.album : UNKNOWN_ALBUM;
}

export function formatDuration(ms) {
  if (!Number.isFinite(ms) || ms <= 0) return '--:--';
  const total = Math.round(ms / 1000);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  return h > 0
    ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
    : `${m}:${String(s).padStart(2, '0')}`;
}

export function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${value.toFixed(value >= 100 || unit === 0 ? 0 : 1)} ${units[unit]}`;
}

export function escapeHtml(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

export function debounce(fn, wait) {
  let timer = 0;
  return (...args) => {
    clearTimeout(timer);
    timer = setTimeout(() => fn(...args), wait);
  };
}

export function clamp(value, min, max) {
  return Math.min(max, Math.max(min, value));
}

export function uid(prefix = '') {
  return prefix + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
}

export function parsePositiveOrdinal(value) {
  if (value === null || value === undefined) return null;
  const head = String(value).split('/')[0].trim();
  if (!/^\d+$/.test(head)) return null;
  const number = Number(head);
  return number > 0 ? number : null;
}

export function parseYear(value) {
  if (value === null || value === undefined) return null;
  const match = String(value).match(/^\s*(\d{1,4})(?!\d)/);
  if (!match) return null;
  const year = Number(match[1]);
  return year >= 1 && year <= 9999 ? year : null;
}

export function downloadBlob(filename, blob) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
}

export function splitLines(text) {
  return text.replace(/\r\n?/g, '\n').split('\n');
}

export function debounceAsync(fn, wait) {
  let timer = 0;
  let running = null;
  return (...args) => {
    clearTimeout(timer);
    return new Promise((resolve, reject) => {
      timer = setTimeout(async () => {
        try {
          running = fn(...args);
          resolve(await running);
        } catch (error) {
          reject(error);
        }
      }, wait);
    });
  };
}
