import { state, savePodcastFavorites, savePodcastListened } from './store.js';

const MAX_BYTES = 4 * 1024 * 1024;
let callbackCounter = 0;

function jsonp(url, timeoutMs = 20000) {
  return new Promise((resolve, reject) => {
    const name = `ltpItunesCallback${Date.now()}_${callbackCounter++}`;
    const script = document.createElement('script');
    const timer = setTimeout(() => cleanup(new Error('Zeitüberschreitung der Podcast-Suche.')), timeoutMs);
    function cleanup(error, data) {
      clearTimeout(timer);
      delete window[name];
      script.remove();
      if (error) reject(error);
      else resolve(data);
    }
    window[name] = (data) => cleanup(null, data);
    script.onerror = () => cleanup(new Error('Podcast-Suche nicht erreichbar.'));
    const target = new URL(url);
    target.searchParams.set('callback', name);
    script.src = target.toString();
    document.head.append(script);
  });
}

function artwork(item) {
  for (const key of ['artworkUrl600', 'artworkUrl100']) {
    const value = item[key];
    if (value && typeof value === 'string' && value.length <= 4096) return value;
  }
  return null;
}

export async function searchPodcasts(query) {
  const term = String(query || '').trim().slice(0, 200);
  if (!term) return [];
  const data = await jsonp(`https://itunes.apple.com/search?term=${encodeURIComponent(term)}&media=podcast&entity=podcast&limit=50`);
  if (!data || !Array.isArray(data.results)) throw new Error('Unerwartete Antwort der Podcast-Suche.');
  const podcasts = [];
  for (const item of data.results.slice(0, 50)) {
    const id = Number(item.collectionId);
    const title = String(item.collectionName || '').trim();
    if (item.kind !== 'podcast' || !(id > 0) || !title) continue;
    podcasts.push({ id, title: title.slice(0, 500), author: String(item.artistName || '').slice(0, 500), artworkUrl: artwork(item) });
  }
  return [...new Map(podcasts.map((podcast) => [podcast.id, podcast])).values()];
}

export async function lookupPodcast(podcast) {
  if (!(podcast.id > 0)) throw new Error('Ungültiger Podcast.');
  const data = await jsonp(`https://itunes.apple.com/lookup?id=${podcast.id}&entity=podcastEpisode&limit=50`);
  if (!data || !Array.isArray(data.results)) throw new Error('Unerwartete Antwort der Podcast-Suche.');
  const episodes = [];
  let artworkUrl = podcast.artworkUrl;
  for (const item of data.results.slice(0, 51)) {
    if (item.kind === 'podcast' && Number(item.collectionId) === podcast.id) artworkUrl = artwork(item) || artworkUrl;
    const id = Number(item.trackId);
    const title = String(item.trackName || '').trim();
    if (item.kind !== 'podcast-episode' || Number(item.collectionId) !== podcast.id || !(id > 0) || !title) continue;
    const streamUrl = String(item.episodeUrl || '').slice(0, 4096);
    if (!streamUrl.startsWith('https://')) continue;
    episodes.push({
      id,
      podcastId: podcast.id,
      podcastTitle: podcast.title,
      title: title.slice(0, 500),
      streamUrl,
      releaseDate: String(item.releaseDate || '').slice(0, 40),
      durationMs: Number(item.trackTimeMillis) > 0 ? Number(item.trackTimeMillis) : null,
      artworkUrl,
    });
  }
  return { episodes: [...new Map(episodes.map((episode) => [episode.id, episode])).values()].slice(0, 50), artworkUrl };
}

export function isPodcastFavorite(podcastId) {
  return state.podcastFavorites.some((podcast) => podcast.id === podcastId);
}

export function togglePodcastFavorite(podcast) {
  const favorites = [...state.podcastFavorites];
  const index = favorites.findIndex((entry) => entry.id === podcast.id);
  if (index >= 0) favorites.splice(index, 1);
  else favorites.unshift({ ...podcast, title: podcast.title.slice(0, 500), author: (podcast.author || '').slice(0, 500) });
  savePodcastFavorites(favorites);
  return index < 0;
}

export function isListened(episode) {
  return state.podcastListened.has(`${episode.podcastId}:${episode.id}`);
}

export function markListened(episode) {
  state.podcastListened.add(`${episode.podcastId}:${episode.id}`);
  savePodcastListened();
}

export function formatEpisodeDate(value) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleDateString('de-DE');
}
