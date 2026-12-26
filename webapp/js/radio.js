import { state, readRadioCache, writeRadioCache, saveRadioFavorites } from './store.js';

const MIRRORS = ['https://de1.api.radio-browser.info/', 'https://de2.api.radio-browser.info/'];
const PAGE_SIZE = 30;
const CACHE_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_BYTES = 2 * 1024 * 1024;

export class RadioError extends Error {}

function normalizeFilters(filters) {
  const text = (value) => String(value || '').trim().replace(/[^\x20-\x7e\u00a0-\uffff]/g, '').slice(0, 160);
  const country = text(filters.countryCode).toUpperCase();
  if (country && !/^[A-Z]{2}$/.test(country)) throw new RadioError('Ländercode muss aus zwei Buchstaben bestehen.');
  return { query: text(filters.query), genre: text(filters.genre), countryCode: country, language: text(filters.language) };
}

export function stationFromApi(raw) {
  const url = raw.url_resolved || raw.url || '';
  return {
    stationUuid: String(raw.stationuuid || ''),
    name: String(raw.name || '').trim().slice(0, 300),
    url,
    streamUrl: url,
    homepage: raw.homepage || '',
    countryCode: raw.countrycode || '',
    language: raw.language || '',
    tags: raw.tags || '',
    codec: raw.codec || '',
    bitrate: Number(raw.bitrate) || 0,
    lastCheckOk: raw.lastcheckok !== 0,
    listeners: Number(raw.clickcount) || 0,
    favicon: raw.favicon || '',
  };
}

function searchUrl(base, filters) {
  const url = new URL('json/stations/search', base);
  url.searchParams.set('limit', String(PAGE_SIZE));
  url.searchParams.set('offset', '0');
  url.searchParams.set('hidebroken', 'true');
  url.searchParams.set('order', 'clickcount');
  url.searchParams.set('reverse', 'true');
  url.searchParams.set('is_https', 'true');
  if (filters.query) url.searchParams.set('name', filters.query);
  if (filters.genre) url.searchParams.set('tag', filters.genre);
  if (filters.countryCode) url.searchParams.set('countrycode', filters.countryCode);
  if (filters.language) url.searchParams.set('language', filters.language);
  return url;
}

async function fetchBounded(url, timeoutMs = 20000) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(url, { signal: controller.signal, headers: { Accept: 'application/json' } });
    if (!response.ok) throw new RadioError(`Radio-Dienst HTTP ${response.status}`);
    const reader = response.body.getReader();
    const chunks = [];
    let size = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > MAX_BYTES) { controller.abort(); throw new RadioError('Antwort des Radio-Dienstes ist zu groß.'); }
      chunks.push(value);
    }
    const buffer = new Uint8Array(size);
    let offset = 0;
    for (const chunk of chunks) { buffer.set(chunk, offset); offset += chunk.length; }
    return JSON.parse(new TextDecoder().decode(buffer));
  } catch (error) {
    if (error instanceof RadioError) throw error;
    if (error.name === 'AbortError') throw new RadioError('Zeitüberschreitung beim Radio-Dienst.');
    throw new RadioError('Radio-Dienst nicht erreichbar.');
  } finally {
    clearTimeout(timer);
  }
}

async function request(pathBuilder) {
  let lastError = null;
  for (const mirror of MIRRORS) {
    try {
      return await fetchBounded(pathBuilder(mirror).toString());
    } catch (error) {
      lastError = error;
      if (!/HTTP 5\d\d|nicht erreichbar|Zeitüberschreitung/.test(error.message)) throw error;
    }
  }
  throw lastError || new RadioError('Radio-Dienst nicht erreichbar.');
}

export async function searchStations(filters) {
  const normalized = normalizeFilters(filters);
  const key = searchUrl(MIRRORS[0], normalized).search;
  try {
    const body = await request((mirror) => searchUrl(mirror, normalized));
    if (!Array.isArray(body)) throw new RadioError('Unerwartete Antwort des Radio-Dienstes.');
    const stations = body.map(stationFromApi).filter((station) => station.stationUuid && station.name && station.streamUrl).slice(0, PAGE_SIZE);
    writeRadioCache({ key, time: Date.now(), stations });
    return { stations, fromCache: false };
  } catch (error) {
    const cache = readRadioCache();
    if (cache && cache.key === key && Date.now() - cache.time <= CACHE_TTL_MS && Array.isArray(cache.stations)) {
      return { stations: cache.stations, fromCache: true };
    }
    throw error;
  }
}

export async function resolveStation(station) {
  if (!station.stationUuid) throw new RadioError('Ungültige Station.');
  try {
    const body = await request((mirror) => new URL(`json/url/${encodeURIComponent(station.stationUuid)}`, mirror));
    const resolved = Array.isArray(body) ? body[0] : body;
    if (resolved?.url) {
      return { ...station, url: resolved.url, streamUrl: resolved.url, lastCheckOk: resolved.ok !== false };
    }
  } catch (error) {
    if (!station.streamUrl) throw error;
  }
  return station;
}

export function isRadioFavorite(stationUuid) {
  return state.radioFavorites.some((station) => station.stationUuid === stationUuid);
}

export function toggleRadioFavorite(station) {
  const favorites = [...state.radioFavorites];
  const index = favorites.findIndex((entry) => entry.stationUuid === station.stationUuid);
  if (index >= 0) favorites.splice(index, 1);
  else favorites.unshift(station);
  saveRadioFavorites(favorites);
  return index < 0;
}

export const GENRES = ['Pop', 'Rock', 'Jazz', 'Classical', 'Electronic', 'Hip-Hop', 'Chillout', 'News', 'Talk', 'Country', 'Oldies', 'Metal'];
