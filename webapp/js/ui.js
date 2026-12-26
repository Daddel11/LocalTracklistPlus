import { db } from './store.js';
import { player } from './player.js';
import { escapeHtml, formatDuration, resolvedTitle, resolvedArtist, resolvedAlbum } from './util.js';

export { escapeHtml, formatDuration };

export const ui = {
  libraryTab: 'songs',
  search: '',
  radio: {
    filters: { query: '', genre: '', countryCode: '', language: '' },
    results: [],
    loading: false,
    error: null,
    searched: false,
    loaded: false,
  },
  podcasts: {
    query: '',
    results: [],
    loading: false,
    error: null,
    searched: false,
  },
  podcastDetail: { podcast: null, episodes: [], loading: false, error: null },
  genres: { selected: 'Electronic', items: [], loading: false, error: null, loaded: false },
  pendingSongIds: [],
  importing: false,
};

/* ------------------------------------------------------------------- icons */

export const ICONS = {
  play: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5v14l11-7z" fill="currentColor"/></svg>',
  pause: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 5h4v14H7zM14 5h4v14h-4z" fill="currentColor"/></svg>',
  heart: (filled) => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 20s-7-4.6-9-9a5 5 0 0 1 9-3 5 5 0 0 1 9 3c-2 4.4-9 9-9 9z" fill="${filled ? 'currentColor' : 'none'}" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/></svg>`,
  plus: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>',
  queue: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 6h12M4 12h12M4 18h8M20 12v7M17 16h6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>',
  music: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 18V5l11-2v13" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/><circle cx="6" cy="18" r="3" fill="none" stroke="currentColor" stroke-width="1.6"/><circle cx="17" cy="16" r="3" fill="none" stroke="currentColor" stroke-width="1.6"/></svg>',
  radio: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="2.5" fill="currentColor"/><path d="M7.8 7.8a6 6 0 0 0 0 8.4M16.2 7.8a6 6 0 0 1 0 8.4M5 5a10 10 0 0 0 0 14M19 5a10 10 0 0 1 0 14" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg>',
  mic: '<svg viewBox="0 0 24 24" aria-hidden="true"><rect x="9" y="3" width="6" height="11" rx="3" fill="none" stroke="currentColor" stroke-width="1.8"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3M9 21h6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>',
  trash: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M9 7V4h6v3M7 7l1 13h8l1-13" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"/></svg>',
  up: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 19V5M6 11l6-6 6 6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  down: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M6 13l6 6 6-6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  close: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"/></svg>',
  dots: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="5" cy="12" r="1.8" fill="currentColor"/><circle cx="12" cy="12" r="1.8" fill="currentColor"/><circle cx="19" cy="12" r="1.8" fill="currentColor"/></svg>',
  external: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  download: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 4v11M7 10l5 5 5-5M5 20h14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  upload: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 20V9M7 14l5-5 5 5M5 4h14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  search: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7" fill="none" stroke="currentColor" stroke-width="2"/><path d="M16.5 16.5L21 21" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>',
  shuffle: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M16 3h5v5M4 20L21 3M21 16v5h-5M15 15l6 6M4 4l5 5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  previous: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M19 5v14L8 12zM5 5v14" fill="currentColor"/></svg>',
  next: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 5v14l11-7zM19 5v14" fill="currentColor"/></svg>',
  repeat: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M17 3l4 4-4 4M3 7h18M7 21l-4-4 4-4M21 17H3" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
};

/* --------------------------------------------------------- song list tokens */

const songLists = new Map();
let listSequence = 0;

export function registerSongList(songIds) {
  const token = `list${listSequence++}`;
  songLists.set(token, songIds);
  if (songLists.size > 30) songLists.delete(songLists.keys().next().value);
  return token;
}

export function songListFor(token) {
  return songLists.get(token) || [];
}

/* --------------------------------------------------------------- artwork */

const artworkCache = new Map();
const ARTWORK_CACHE_LIMIT = 160;

function cacheArtwork(id, url) {
  if (artworkCache.size >= ARTWORK_CACHE_LIMIT) {
    const oldest = artworkCache.keys().next().value;
    URL.revokeObjectURL(artworkCache.get(oldest));
    artworkCache.delete(oldest);
  }
  artworkCache.set(id, url);
}

async function artworkUrlFor(id) {
  if (!id) return null;
  if (artworkCache.has(id)) return artworkCache.get(id);
  try {
    const blob = await db.getArtwork(id);
    if (!blob) return null;
    const url = URL.createObjectURL(blob);
    cacheArtwork(id, url);
    return url;
  } catch {
    return null;
  }
}

export function artBox({ songId = null, src = null, round = false, className = '' }) {
  const cls = `${className}${round ? ' round' : ''}`.trim();
  if (src) return `<div class="${escapeHtml(cls)}"><img src="${escapeHtml(src)}" alt="" loading="lazy"></div>`;
  if (songId) return `<div class="${escapeHtml(cls)}" data-artwork="${escapeHtml(songId)}">${ICONS.music}</div>`;
  return `<div class="${escapeHtml(cls)}">${ICONS.music}</div>`;
}

export async function hydrateArtwork(root) {
  const nodes = [...root.querySelectorAll('[data-artwork]')];
  await Promise.all(nodes.map(async (node) => {
    const id = node.dataset.artwork;
    if (!id || node.querySelector('img')) return;
    const url = await artworkUrlFor(id);
    if (!url || !node.isConnected) return;
    node.replaceChildren(Object.assign(document.createElement('img'), { src: url, alt: '', loading: 'lazy' }));
  }));
}

/* ------------------------------------------------------------------- rows */

export function trackRow(song, index, token, options = {}) {
  const {
    showAlbum = true, showArtist = true, playlistId = null,
    previous = false, next = false, queue = true,
  } = options;
  const favorite = options.favorite ?? false;
  const current = options.current ?? (['local', 'youtube'].includes(player.current()?.kind) && player.current().id === song.id);
  const subtitle = showArtist
    ? `${escapeHtml(resolvedArtist(song))}${showAlbum ? ` · ${escapeHtml(resolvedAlbum(song))}` : ''}`
    : (song.displayName || '');
  const actions = [
    `<button class="row-action${favorite ? ' favorite' : ''}" data-action="toggle-favorite" data-id="${escapeHtml(song.id)}" title="Favorit" aria-label="Favorit">${ICONS.heart(favorite)}</button>`,
    `<button class="row-action" data-action="add-to-playlist" data-id="${escapeHtml(song.id)}" title="Zu Playlist" aria-label="Zu Playlist">${ICONS.plus}</button>`,
    queue ? `<button class="row-action" data-action="add-to-queue" data-id="${escapeHtml(song.id)}" title="Zur Warteschlange" aria-label="Zur Warteschlange">${ICONS.queue}</button>` : '',
    playlistId ? `<button class="row-action" data-action="playlist-up" data-playlist="${escapeHtml(playlistId)}" data-id="${escapeHtml(song.id)}" title="Nach oben" aria-label="Nach oben"${previous ? '' : ' disabled'}>${ICONS.up}</button>` : '',
    playlistId ? `<button class="row-action" data-action="playlist-down" data-playlist="${escapeHtml(playlistId)}" data-id="${escapeHtml(song.id)}" title="Nach unten" aria-label="Nach unten"${next ? '' : ' disabled'}>${ICONS.down}</button>` : '',
    playlistId ? `<button class="row-action" data-action="playlist-remove" data-playlist="${escapeHtml(playlistId)}" data-id="${escapeHtml(song.id)}" title="Entfernen" aria-label="Entfernen">${ICONS.close}</button>` : '',
  ].join('');
  const gridClass = showAlbum && showArtist ? '' : ' compact-grid';
  return `<div class="track-row${gridClass}${current ? ' current' : ''}" data-song-row="${escapeHtml(song.id)}">
    <span class="track-index">${current ? ICONS.play : index + 1}</span>
    ${artBox({ songId: song.hasArtwork ? song.id : null, className: 'track-art' })}
    <div class="track-main" data-action="play-song" data-list="${token}" data-index="${index}">
      <div class="track-title">${escapeHtml(resolvedTitle(song))}</div>
      <div class="track-sub">${subtitle}${options.showFileName && !song.title ? ` · ${escapeHtml(song.displayName)}` : ''}</div>
    </div>
    ${showArtist ? `<div class="track-cell artist">${escapeHtml(resolvedArtist(song))}</div>` : ''}
    ${showAlbum ? `<div class="track-cell album">${escapeHtml(resolvedAlbum(song))}</div>` : ''}
    <span class="track-duration">${formatDuration(song.durationMs)}</span>
    <div class="track-actions">${actions}</div>
  </div>`;
}

export function trackHeader(options = {}) {
  const { showAlbum = true, showArtist = true } = options;
  const compact = showAlbum && showArtist ? '' : ' compact-grid';
  return `<div class="col-head${compact}"><span>#</span><span></span><span>Titel</span>${showArtist ? '<span class="artist">Interpret</span>' : ''}${showAlbum ? '<span class="album">Album</span>' : ''}<span class="duration" style="text-align:right">Dauer</span><span></span></div>`;
}

export function emptyState(title, text, actionLabel = '', action = '', icon = ICONS.music) {
  return `<div class="empty"><div style="width:44px;height:44px;margin:0 auto 12px;color:var(--muted)">${icon}</div>
    <h3>${escapeHtml(title)}</h3><p>${escapeHtml(text)}</p>
    ${actionLabel ? `<button class="button primary" data-action="${escapeHtml(action)}">${escapeHtml(actionLabel)}</button>` : ''}
  </div>`;
}

export function loadingState(label = 'Wird geladen …') {
  return `<div class="loading"><span class="spinner"></span><span>${escapeHtml(label)}</span></div>`;
}

export function errorState(message) {
  return `<div class="error-box">${escapeHtml(message)}</div>`;
}

/* ----------------------------------------------------------------- toast */

let toastTimer = 0;
export function toast(message) {
  const element = document.getElementById('toast');
  if (!element) return;
  element.textContent = message;
  element.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { element.hidden = true; }, 3200);
}

/* ------------------------------------------------------------ scan status */

export function scanProgressText(progress) {
  if (!progress) return '';
  if (progress.phase === 'discovering') return `${progress.found} Dateien gefunden`;
  if (progress.phase === 'done') return `${progress.done} Dateien gefunden`;
  if (progress.phase === 'reading') return `Scanne … ${progress.done} / ${progress.total}`;
  return 'Scanne …';
}

export function scanProgressPercent(progress) {
  if (!progress || !progress.total) return 0;
  return Math.min(100, (progress.done / progress.total) * 100);
}

export function updateScanStatus(progress) {
  const label = document.getElementById('scan-status');
  const bar = document.getElementById('scan-progress-bar');
  if (!label && !bar) return;
  if (!progress) return;
  if (label) label.textContent = scanProgressText(progress);
  if (bar) bar.style.width = `${scanProgressPercent(progress)}%`;
}
