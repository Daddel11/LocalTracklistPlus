// Bounded M3U/M3U8 interchange. Browser version stores scan-relative paths, so
// export writes those relative paths instead of Android content URIs.

export const MAX_BYTES = 1_048_576;
export const MAX_ENTRIES = 10_000;
export const MAX_LINE_CHARS = 8_192;

const schemePattern = /^[A-Za-z][A-Za-z0-9+.-]*:/;

export function parseM3u(bytes) {
  if (bytes.length > MAX_BYTES) throw new Error('Playlist exceeds the 1 MiB input limit.');
  let text;
  try {
    text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  } catch {
    throw new Error('Playlist is not valid UTF-8.');
  }
  text = text.replace(/^\uFEFF/, '');
  const entries = [];
  let malformedDirectives = 0;
  let pendingInfo = false;
  text.replace(/\r\n?/g, '\n').split('\n').forEach((line, index) => {
    if (line.length > MAX_LINE_CHARS) throw new Error('Playlist line exceeds the 8192-character limit.');
    if (!line.trim()) return;
    if (line.startsWith('#EXTINF')) {
      if (pendingInfo) malformedDirectives += 1;
      const duration = Number(line.slice(line.indexOf(':') + 1, line.indexOf(',')));
      pendingInfo = line.startsWith('#EXTINF:') && line.includes(',') && Number.isFinite(duration);
      if (!pendingInfo) malformedDirectives += 1;
      return;
    }
    if (line.startsWith('#')) return;
    if (entries.length >= MAX_ENTRIES) throw new Error('Playlist exceeds the 10000-reference limit.');
    entries.push({ number: index + 1, reference: line });
    pendingInfo = false;
  });
  if (pendingInfo) malformedDirectives += 1;
  return { entries, malformedDirectives };
}

export const M3uStatus = Object.freeze({
  RESOLVED: 'RESOLVED',
  MISSING: 'MISSING',
  AMBIGUOUS: 'AMBIGUOUS',
  UNSUPPORTED_REMOTE: 'UNSUPPORTED_REMOTE',
  UNSUPPORTED_SCHEME: 'UNSUPPORTED_SCHEME',
  RELATIVE_CONTEXT_UNAVAILABLE: 'RELATIVE_CONTEXT_UNAVAILABLE',
});

function normalizePath(path) {
  if (!path.startsWith('/')) return null;
  const parts = [];
  for (const part of path.replaceAll('\\', '/').split('/')) {
    if (!part || part === '.') continue;
    if (part === '..') {
      if (!parts.length) return null;
      parts.pop();
    } else {
      parts.push(part);
    }
  }
  return '/' + parts.join('/');
}

function relativeKey(path) {
  return normalizePath('/' + path)?.slice(1) ?? null;
}

/** Resolves against the current library only. Never touches the network. */
export function resolveM3u(entries, songs, directory) {
  const byPath = new Map();
  const byName = new Map();
  for (const song of songs) {
    const key = relativeKey(song.relativePath || song.displayName);
    if (key) byPath.set(key.toLowerCase(), song);
    const name = song.displayName.toLowerCase();
    if (!byName.has(name)) byName.set(name, []);
    byName.get(name).push(song);
  }
  const results = entries.map((entry) => {
    const reference = entry.reference;
    const scheme = schemePattern.exec(reference)?.[0]?.slice(0, -1)?.toLowerCase();
    const result = (status, song = null) => ({ ...entry, status, songId: song?.id ?? null });
    if ([...reference].some((character) => character.charCodeAt(0) < 32)) return result(M3uStatus.MISSING);
    if (scheme === 'http' || scheme === 'https' || reference.startsWith('//')) {
      return result(M3uStatus.UNSUPPORTED_REMOTE);
    }
    if (scheme) return result(M3uStatus.UNSUPPORTED_SCHEME);
    const absolute = reference.startsWith('/') ? reference : (directory ? `/${directory}/${reference}` : null);
    if (absolute) {
      const key = relativeKey(absolute);
      const song = key ? byPath.get(key.toLowerCase()) : null;
      return song ? result(M3uStatus.RESOLVED, song) : result(M3uStatus.MISSING);
    }
    const directKey = relativeKey(reference);
    const direct = directKey ? byPath.get(directKey.toLowerCase()) : null;
    if (direct) return result(M3uStatus.RESOLVED, direct);
    if (!reference.includes('/') && !reference.includes('\\')) {
      const candidates = byName.get(reference.toLowerCase()) || [];
      if (candidates.length === 1) return result(M3uStatus.RESOLVED, candidates[0]);
      if (candidates.length > 1) return result(M3uStatus.AMBIGUOUS);
      return result(M3uStatus.MISSING);
    }
    return result(M3uStatus.RELATIVE_CONTEXT_UNAVAILABLE);
  });
  const resolvedIds = results.map((item) => item.songId).filter(Boolean);
  const importIds = [...new Set(resolvedIds)];
  return {
    results,
    malformedDirectives: 0,
    resolvedCount: resolvedIds.length,
    importIds,
    duplicateCount: resolvedIds.length - importIds.length,
    summary() {
      const counts = Object.values(M3uStatus)
        .filter((status) => status !== M3uStatus.RESOLVED)
        .map((status) => [status, results.filter((item) => item.status === status).length])
        .filter(([, count]) => count > 0);
      return { entries: entries.length, resolved: resolvedIds.length, unique: importIds.length, duplicates: resolvedIds.length - importIds.length, problems: counts };
    },
  };
}

export function writeM3u(songs) {
  if (songs.length > MAX_ENTRIES) throw new Error('Playlist exceeds the 10000-entry export limit.');
  const lines = ['#EXTM3U'];
  for (const song of songs) {
    const reference = song.relativePath || song.displayName;
    if (!reference || reference.includes('\n') || reference.length > MAX_LINE_CHARS) {
      throw new Error('Song reference cannot be represented safely in M3U.');
    }
    lines.push(reference);
  }
  const text = lines.join('\n') + '\n';
  if (new TextEncoder().encode(text).length > MAX_BYTES) throw new Error('Playlist exceeds the 1 MiB export limit.');
  return text;
}

export function defaultPlaylistName(fileName) {
  const stem = fileName.includes('.') ? fileName.slice(0, fileName.lastIndexOf('.')) : fileName;
  return stem.trim() || 'New playlist';
}
