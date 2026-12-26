// Spotify export (Playlist1.json) to YouTube search queries and stream song records.
export const MAX_TRACKS = 10_000;

export function parseSpotifyExport(text) {
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    throw new Error('Die Datei ist kein gültiges JSON.');
  }
  if (!Array.isArray(data?.playlists)) throw new Error('Keine Spotify-Playlists in der Datei gefunden.');
  let total = 0;
  const playlists = [];
  for (const raw of data.playlists) {
    const name = String(raw?.name || '').trim() || 'Playlist';
    const tracks = [];
    for (const item of Array.isArray(raw?.items) ? raw.items : []) {
      const track = item?.track;
      if (!track || typeof track.trackName !== 'string' || !track.trackName.trim()) continue;
      if (total >= MAX_TRACKS) break;
      total += 1;
      tracks.push({
        name: track.trackName.trim(),
        artist: typeof track.artistName === 'string' ? track.artistName.trim() : '',
        album: typeof track.albumName === 'string' ? track.albumName.trim() : '',
      });
    }
    if (tracks.length) playlists.push({ name, tracks });
    if (total >= MAX_TRACKS) break;
  }
  if (!total) throw new Error('Keine Titel in der Datei gefunden.');
  return playlists;
}

export function trackQuery(track) {
  return `${track.name} ${track.artist}`.trim().slice(0, 512);
}

export function artistQuery(track) {
  return `${track.artist} ${track.name}`.trim().slice(0, 512);
}

export function titleMatches(track, result) {
  const words = normalize(String(track.name).replace(/\([^)]*\)|\[[^\]]*\]/g, ' ').split(' - ')[0]).split(' ').filter(Boolean);
  return words.length > 0 && words.every((word) => normalize(result.title).includes(word));
}

function normalize(value) {
  return String(value || '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
}

export function streamSong(videoId, track, durationMs = 0) {
  return {
    id: `yt:${videoId}`,
    stream: true,
    videoId,
    title: track.name,
    artist: track.artist,
    album: track.album,
    displayName: `${track.artist ? `${track.artist} - ` : ''}${track.name}`,
    durationMs: Number(durationMs) || 0,
    hasArtwork: false,
  };
}
