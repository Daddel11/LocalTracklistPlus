import { state, addRecent, KEYS } from './store.js';
import { formatDuration, resolvedTitle, resolvedArtist } from './util.js';

export const events = new EventTarget();

const REPEAT_CYCLE = ['off', 'all', 'one'];
const PREVIOUS_RESTART_MS = 5000;

function load(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw === null ? fallback : JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function save(key, value) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch { /* storage full: playback still works */ }
}

export const player = {
  audio: new Audio(),
  queue: [],
  index: 0,
  shuffle: load(KEYS.shuffle, false),
  repeat: REPEAT_CYCLE.includes(load(KEYS.repeat, 'off')) ? load(KEYS.repeat, 'off') : 'off',
  shuffleOrder: [],
  restoring: false,
  currentUrl: null,
  error: null,

  init() {
    this.audio.preload = 'metadata';
    const volume = Number(load(KEYS.volume, 0.9));
    this.audio.volume = Number.isFinite(volume) ? Math.min(1, Math.max(0, volume)) : 0.9;

    this.audio.addEventListener('loadedmetadata', () => {
      if (this.restoring) {
        const position = this.pendingPosition || 0;
        this.audio.currentTime = Math.min(position / 1000, this.audio.duration || position / 1000);
        this.restoring = false;
      }
      this.emit('change');
    });
    this.audio.addEventListener('play', () => this.emit('change'));
    this.audio.addEventListener('pause', () => { this.emit('change'); this.persistSoon(); });
    this.audio.addEventListener('timeupdate', () => { this.emit('time'); this.persistSoon(); });
    this.audio.addEventListener('durationchange', () => this.emit('change'));
    this.audio.addEventListener('volumechange', () => save(KEYS.volume, this.audio.volume));
    this.audio.addEventListener('ended', () => this.handleEnded());
    this.audio.addEventListener('error', () => {
      this.error = this.audio.error ? `Wiedergabefehler (${this.audio.error.code})` : 'Wiedergabefehler';
      this.emit('error');
      this.emit('change');
    });
    this.audio.addEventListener('playing', () => { this.error = null; this.emit('change'); });
    this.setupMediaSession();
    setInterval(() => { if (!this.audio.paused) this.persistSnapshot(); }, 5000);
    window.addEventListener('pagehide', () => this.persistSnapshot());
    this.restoreSnapshot();
  },

  emit(name) {
    events.dispatchEvent(new Event(name));
  },

  /* ------------------------------------------------------------- queue */

  itemFor(song) {
    if (song.stream) {
      return {
        kind: 'youtube', id: song.id, videoId: song.videoId,
        title: song.title, artist: song.artist, album: song.album, durationMs: song.durationMs,
      };
    }
    return { kind: 'local', id: song.id, title: resolvedTitle(song), durationMs: song.durationMs };
  },

  current() {
    return this.queue[this.index] || null;
  },

  currentSong() {
    const item = this.current();
    return item?.kind === 'local' ? state.songMap.get(item.id) || null : null;
  },

  currentTitle() {
    const item = this.current();
    if (!item) return '';
    if (item.kind === 'local') {
      const song = state.songMap.get(item.id);
      return song ? resolvedTitle(song) : item.id;
    }
    if (item.kind === 'radio') return item.station.name;
    if (item.kind === 'youtube') return item.title;
    return item.episode.title;
  },

  currentArtist() {
    const item = this.current();
    if (!item) return '';
    if (item.kind === 'local') {
      const song = state.songMap.get(item.id);
      return song ? resolvedArtist(song) : '';
    }
    if (item.kind === 'radio') return [item.station.countryCode, item.station.tags].filter(Boolean).join(' · ');
    if (item.kind === 'youtube') return item.artist || '';
    return item.podcast?.title || '';
  },

  currentArtworkId() {
    const item = this.current();
    if (!item || item.kind !== 'local') return null;
    return item.id;
  },

  isLocal() {
    return this.current()?.kind === 'local';
  },

  playSongs(songs, startIndex = 0, { append = false } = {}) {
    const items = songs.map((song) => this.itemFor(song));
    if (!items.length) return;
    if (append) {
      this.queue = [...this.queue, ...items];
      this.rebuildShuffleOrder();
      this.emit('queue');
      return;
    }
    this.queue = items;
    this.index = Math.max(0, Math.min(startIndex, items.length - 1));
    this.rebuildShuffleOrder();
    this.loadCurrent(true);
    this.emit('queue');
  },

  playItem(item, autoplay = true) {
    this.queue = [item];
    this.index = 0;
    this.rebuildShuffleOrder();
    this.loadCurrent(autoplay);
    this.emit('queue');
  },

  addToQueue(item) {
    this.queue = [...this.queue, item];
    this.rebuildShuffleOrder();
    this.emit('queue');
  },

  playQueueIndex(index, autoplay = true) {
    if (index < 0 || index >= this.queue.length) return;
    this.index = index;
    this.loadCurrent(autoplay);
    this.emit('queue');
  },

  clearQueue() {
    this.stopAudio();
    this.queue = [];
    this.index = 0;
    this.shuffleOrder = [];
    this.emit('queue');
    this.emit('change');
  },

  rebuildShuffleOrder() {
    const indices = this.queue.map((_, index) => index);
    if (!this.shuffle) {
      this.shuffleOrder = indices;
      return;
    }
    const current = this.index;
    const rest = indices.filter((index) => index !== current);
    for (let i = rest.length - 1; i > 0; i -= 1) {
      const j = Math.floor(Math.random() * (i + 1));
      [rest[i], rest[j]] = [rest[j], rest[i]];
    }
    this.shuffleOrder = this.queue.length ? [current, ...rest] : [];
  },

  /* ---------------------------------------------------------- transport */

  async loadCurrent(autoplay) {
    const item = this.current();
    this.stopAudio();
    this.error = null;
    this.pendingPosition = 0;
    if (!item) {
      this.emit('change');
      return;
    }
    try {
      const source = await this.sourceFor(item);
      if (!source) throw new Error('Datei nicht verfügbar');
      const currentItem = this.current();
      if (currentItem !== item) return;
      this.audio.src = source;
      this.audio.load();
      if (autoplay) {
        try {
          await this.audio.play();
        } catch (error) {
          if (error.name !== 'AbortError') this.error = 'Wiedergabe vom Browser blockiert.';
        }
      }
      if (item.kind === 'local') addRecent(item.id);
      this.updateMediaSession();
      this.emit('change');
      this.emit('queue');
      this.persistSnapshot();
    } catch (error) {
      this.error = error.message || 'Quelle konnte nicht geladen werden.';
      this.emit('error');
      this.emit('change');
    }
  },

  async sourceFor(item) {
    if (item.kind === 'radio') return item.station.url || item.station.streamUrl;
    if (item.kind === 'podcast') return item.episode.streamUrl || item.episode.episodeUrl;
    if (item.kind === 'youtube') {
      const response = await fetch(`/api/yt/resolve?v=${encodeURIComponent(item.videoId)}`);
      const data = await response.json().catch(() => ({}));
      if (!response.ok || !data.url) throw new Error(data.error || 'YouTube-Audio nicht verfügbar.');
      return data.url;
    }
    const song = state.songMap.get(item.id);
    if (!song) throw new Error('Song ist nicht mehr in der Bibliothek.');
    let file = song.file || null;
    if (!file && song.fileHandle) {
      const permission = await song.fileHandle.queryPermission?.({ mode: 'read' });
      if (permission && permission !== 'granted') throw new Error('Kein Zugriff auf den Musikordner. Bibliothek erneut verbinden.');
      file = await song.fileHandle.getFile();
    }
    if (!file) throw new Error('Datei nicht verfügbar. Bibliothek neu scannen.');
    this.currentUrl = URL.createObjectURL(file);
    return this.currentUrl;
  },

  stopAudio() {
    this.audio.pause();
    this.audio.removeAttribute('src');
    this.audio.load();
    if (this.currentUrl) {
      URL.revokeObjectURL(this.currentUrl);
      this.currentUrl = null;
    }
  },

  toggle() {
    if (!this.current()) return;
    if (!this.audio.src) { this.loadCurrent(true); return; }
    if (this.audio.paused) this.audio.play().catch(() => { this.error = 'Wiedergabe blockiert.'; this.emit('change'); });
    else this.audio.pause();
  },

  play() {
    if (!this.current()) return;
    if (!this.audio.src) { this.loadCurrent(true); return; }
    this.audio.play().catch(() => {});
  },

  pause() {
    this.audio.pause();
  },

  seek(ms) {
    if (!this.isLocal() && !['podcast', 'youtube'].includes(this.current()?.kind)) return;
    const duration = Number.isFinite(this.audio.duration) ? this.audio.duration * 1000 : null;
    let target = Math.max(0, Number(ms) || 0);
    if (duration && duration > 0) target = Math.min(target, duration);
    this.audio.currentTime = target / 1000;
    this.emit('time');
    this.persistSoon();
  },

  seekBy(deltaMs) {
    this.seek((this.audio.currentTime * 1000) + deltaMs);
  },

  next() {
    if (this.queue.length < 2) {
      if (this.repeat === 'all' && this.queue.length === 1) { this.audio.currentTime = 0; this.play(); }
      return;
    }
    const order = this.shuffle ? this.shuffleOrder : this.queue.map((_, index) => index);
    const position = order.indexOf(this.index);
    const nextIndex = position + 1;
    if (nextIndex < order.length) {
      this.playQueueIndex(order[nextIndex]);
    } else if (this.repeat === 'all') {
      this.playQueueIndex(order[0]);
    }
  },

  previous() {
    if (this.audio.currentTime * 1000 > PREVIOUS_RESTART_MS) {
      this.audio.currentTime = 0;
      this.emit('time');
      this.persistSoon();
      return;
    }
    if (this.queue.length < 2) return;
    const order = this.shuffle ? this.shuffleOrder : this.queue.map((_, index) => index);
    const position = order.indexOf(this.index);
    if (position > 0) this.playQueueIndex(order[position - 1]);
    else if (this.repeat === 'all') this.playQueueIndex(order[order.length - 1]);
  },

  handleEnded() {
    if (this.repeat === 'one') {
      this.audio.currentTime = 0;
      this.play();
      return;
    }
    this.next();
    if (this.audio.paused && this.repeat === 'off') {
      this.emit('change');
      this.persistSnapshot();
    }
  },

  toggleShuffle() {
    this.shuffle = !this.shuffle;
    save(KEYS.shuffle, this.shuffle);
    this.rebuildShuffleOrder();
    this.emit('change');
  },

  cycleRepeat() {
    this.repeat = REPEAT_CYCLE[(REPEAT_CYCLE.indexOf(this.repeat) + 1) % REPEAT_CYCLE.length];
    save(KEYS.repeat, this.repeat);
    this.emit('change');
  },

  positionMs() {
    return Number.isFinite(this.audio.currentTime) ? this.audio.currentTime * 1000 : 0;
  },

  durationMs() {
    if (Number.isFinite(this.audio.duration) && this.audio.duration > 0) return this.audio.duration * 1000;
    const item = this.current();
    if (item?.kind === 'local') return state.songMap.get(item.id)?.durationMs || 0;
    if (item?.kind === 'youtube') return item.durationMs || 0;
    if (item?.kind === 'podcast') return item.episode.durationMs || 0;
    return 0;
  },

  /* ----------------------------------------------------------- media session */

  setupMediaSession() {
    if (!('mediaSession' in navigator)) return;
    const handlers = {
      play: () => this.play(),
      pause: () => this.pause(),
      previoustrack: () => this.previous(),
      nexttrack: () => this.next(),
      seekbackward: () => this.seekBy(-10000),
      seekforward: () => this.seekBy(10000),
      seekto: (details) => { if (details.seekTime != null) this.seek(details.seekTime * 1000); },
      stop: () => this.pause(),
    };
    for (const [action, handler] of Object.entries(handlers)) {
      try { navigator.mediaSession.setActionHandler(action, handler); } catch { /* unsupported action */ }
    }
  },

  updateMediaSession() {
    if (!('mediaSession' in navigator)) return;
    const item = this.current();
    if (!item) {
      navigator.mediaSession.metadata = null;
      return;
    }
    const artwork = item.kind === 'radio' && item.station.favicon
      ? [{ src: item.station.favicon }]
      : item.kind === 'youtube'
        ? [{ src: `https://i.ytimg.com/vi/${item.videoId}/mqdefault.jpg` }]
        : [];
    navigator.mediaSession.metadata = new MediaMetadata({
      title: this.currentTitle(),
      artist: this.currentArtist(),
      album: item.kind === 'local' ? (state.songMap.get(item.id)?.album || '') : (item.album || ''),
      artwork,
    });
  },

  /* ------------------------------------------------------------ persistence */

  persistSoon() {
    clearTimeout(this.persistTimer);
    this.persistTimer = setTimeout(() => this.persistSnapshot(), 1200);
  },

  snapshot() {
    const item = this.current();
    return {
      index: this.index,
      positionMs: Math.max(0, this.positionMs()),
      playing: !this.audio.paused,
      shuffle: this.shuffle,
      repeat: this.repeat,
      queue: this.queue,
      savedAt: Date.now(),
    };
  },

  persistSnapshot() {
    if (this.queue.length) save(KEYS.queue, this.snapshot());
  },

  restoreSnapshot() {
    const saved = load(KEYS.queue, null);
    if (!saved || !Array.isArray(saved.queue) || !saved.queue.length) return;
    this.queue = saved.queue;
    this.index = Math.max(0, Math.min(Number(saved.index) || 0, saved.queue.length - 1));
    this.shuffle = Boolean(saved.shuffle);
    this.repeat = REPEAT_CYCLE.includes(saved.repeat) ? saved.repeat : 'off';
    this.rebuildShuffleOrder();
    this.pendingPosition = Math.max(0, Number(saved.positionMs) || 0);
    this.restoring = true;
    this.sourceFor(this.current()).then((source) => {
      if (!source) return;
      this.audio.src = source;
      this.audio.load();
      this.updateMediaSession();
      this.emit('change');
    }).catch(() => { this.restoring = false; });
  },
};

export function radioItem(station) {
  return { kind: 'radio', station };
}

export function podcastItem(episode, podcast) {
  return { kind: 'podcast', episode, podcast };
}

export function itemLabel(item) {
  if (!item) return '';
  if (item.kind === 'local') return state.songMap.get(item.id)?.displayName || item.id;
  return item.kind === 'radio' ? item.station.name : item.episode.title;
}

export { formatDuration };
