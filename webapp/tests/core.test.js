import { test } from 'node:test';
import assert from 'node:assert/strict';
import { normalizeKey, compareText, parseYear, parsePositiveOrdinal } from '../js/util.js';
import { SortOption, sortSongs, sortAlbumTracks, buildAlbums, buildArtists, searchLibrary, songIdForPath } from '../js/library.js';
import { parseM3u, resolveM3u, writeM3u, defaultPlaylistName, M3uStatus, MAX_ENTRIES } from '../js/m3u.js';

function song(overrides = {}) {
  const relativePath = overrides.relativePath || `Music/${overrides.displayName || 'song.mp3'}`;
  return {
    id: songIdForPath(relativePath),
    relativePath,
    displayName: relativePath.split('/').pop(),
    title: null,
    artist: null,
    album: null,
    albumArtist: null,
    trackNumber: null,
    discNumber: null,
    durationMs: 1000,
    dateAddedEpochSeconds: 1,
    hasArtwork: false,
    ...overrides,
  };
}

/* ------------------------------------------------------------------- util */

test('normalizeKey trims and lowercases', () => {
  assert.equal(normalizeKey('  ÄÖÜ  '), 'äöü');
  assert.equal(compareText('b', 'A'), 1);
});

test('ordinal and year parsing', () => {
  assert.equal(parsePositiveOrdinal('3/12'), 3);
  assert.equal(parsePositiveOrdinal('0'), null);
  assert.equal(parsePositiveOrdinal('x'), null);
  assert.equal(parseYear('1999-05-01'), 1999);
  assert.equal(parseYear('n/a'), null);
});

/* ---------------------------------------------------------------- sorting */

test('title sort falls back to filename and breaks ties by id', () => {
  const a = song({ displayName: 'b.mp3' });
  const b = song({ displayName: 'a.mp3' });
  const c = song({ displayName: 'a.mp3', relativePath: 'Music/Sub/a.mp3' });
  const sorted = sortSongs([a, b, c], SortOption.TITLE);
  assert.deepEqual(sorted.map((entry) => entry.id), [c.id, b.id, a.id].sort((x, y) => (x < y ? -1 : x > y ? 1 : 0)));
});

test('duration and date sort descending with missing values last', () => {
  const none = song({ displayName: 'none.mp3', durationMs: 0, dateAddedEpochSeconds: 0 });
  const short = song({ displayName: 'short.mp3', durationMs: 1000, dateAddedEpochSeconds: 10 });
  const long = song({ displayName: 'long.mp3', durationMs: 5000, dateAddedEpochSeconds: 20 });
  assert.deepEqual(sortSongs([none, short, long], SortOption.DURATION).map((entry) => entry.displayName), ['long.mp3', 'short.mp3', 'none.mp3']);
  assert.deepEqual(sortSongs([none, short, long], SortOption.DATE_ADDED).map((entry) => entry.displayName), ['long.mp3', 'short.mp3', 'none.mp3']);
});

test('album tracks sort by disc, track, title', () => {
  const one = song({ displayName: 'one.mp3', trackNumber: 2, discNumber: 1 });
  const two = song({ displayName: 'two.mp3', trackNumber: 1, discNumber: 2 });
  const three = song({ displayName: 'three.mp3', trackNumber: 1, discNumber: 1 });
  assert.deepEqual(sortAlbumTracks([one, two, three]).map((entry) => entry.displayName), ['three.mp3', 'one.mp3', 'two.mp3']);
});

/* ------------------------------------------------------------- aggregates */

test('albums group missing metadata and prefer album artist', () => {
  const first = song({ displayName: 'a.mp3', artist: 'Artist A', album: 'Album', albumArtist: 'VA', hasArtwork: true });
  const second = song({ displayName: 'b.mp3', artist: 'Artist B', album: 'Album', albumArtist: 'VA' });
  const albums = buildAlbums([first, second]);
  assert.equal(albums.length, 1);
  assert.equal(albums[0].title, 'Album');
  assert.equal(albums[0].artist, 'VA');
  assert.equal(albums[0].songCount, 2);
  assert.equal(albums[0].artworkSongId, first.id);
});

test('unknown artist and album are grouped', () => {
  const albums = buildAlbums([song({ displayName: 'x.mp3' })]);
  assert.equal(albums[0].title, 'Unknown album');
  assert.equal(albums[0].artist, null);
  const artists = buildArtists([song({ displayName: 'x.mp3' })]);
  assert.equal(artists[0].name, 'Unknown artist');
});

test('search matches title, artist, album and filename', () => {
  const tracks = [
    song({ displayName: 'winter.mp3', title: 'Snow', artist: 'Band', album: 'Cold' }),
    song({ displayName: 'summer.mp3', title: 'Heat', artist: 'Other', album: 'Warm' }),
  ];
  const albums = buildAlbums(tracks);
  const artists = buildArtists(tracks);
  assert.equal(searchLibrary('snow', tracks, albums, artists).songs.length, 1);
  assert.equal(searchLibrary('band', tracks, albums, artists).songs.length, 1);
  assert.equal(searchLibrary('warm', tracks, albums, artists).songs.length, 1);
  assert.equal(searchLibrary('summer', tracks, albums, artists).songs.length, 1);
  assert.equal(searchLibrary('missing', tracks, albums, artists).songs.length, 0);
});

/* -------------------------------------------------------------------- m3u */

test('parseM3u reads entries and counts malformed directives', () => {
  const text = '\uFEFF#EXTM3U\n#EXTINF:123,Artist - Title\nMusic/a.mp3\n#EXTINF:oops\nMusic/b.mp3\n';
  const parsed = parseM3u(new TextEncoder().encode(text));
  assert.equal(parsed.entries.length, 2);
  assert.equal(parsed.entries[0].reference, 'Music/a.mp3');
  assert.equal(parsed.malformedDirectives, 1);
});

test('parseM3u rejects invalid UTF-8 and oversized input', () => {
  assert.throws(() => parseM3u(new Uint8Array([0xff, 0xfe, 0xfd])));
  assert.throws(() => parseM3u(new Uint8Array(1_048_577)));
});

test('parseM3u enforces entry limit', () => {
  const lines = ['#EXTM3U', ...Array.from({ length: MAX_ENTRIES + 1 }, (_, index) => `Music/${index}.mp3`)];
  assert.throws(() => parseM3u(new TextEncoder().encode(lines.join('\n'))));
});

test('resolveM3u handles absolute, relative, remote and ambiguous references', () => {
  const a = song({ displayName: 'a.mp3', relativePath: 'Music/a.mp3' });
  const b = song({ displayName: 'same.mp3', relativePath: 'Music/x/same.mp3' });
  const c = song({ displayName: 'same.mp3', relativePath: 'Music/y/same.mp3' });
  const entries = [
    { number: 1, reference: '/Music/a.mp3' },
    { number: 2, reference: 'a.mp3' },
    { number: 3, reference: 'https://example.com/a.mp3' },
    { number: 4, reference: 'same.mp3' },
    { number: 5, reference: 'x/a.mp3' },
    { number: 6, reference: 'file:///Music/a.mp3' },
  ];
  const report = resolveM3u(entries, [a, b, c], null);
  assert.equal(report.results[0].status, M3uStatus.RESOLVED);
  assert.equal(report.results[1].status, M3uStatus.RESOLVED);
  assert.equal(report.results[2].status, M3uStatus.UNSUPPORTED_REMOTE);
  assert.equal(report.results[3].status, M3uStatus.AMBIGUOUS);
  assert.equal(report.results[4].status, M3uStatus.RELATIVE_CONTEXT_UNAVAILABLE);
  assert.equal(report.results[5].status, M3uStatus.UNSUPPORTED_SCHEME);
  assert.deepEqual(report.importIds, [a.id]);
});

test('resolveM3u deduplicates resolved ids and reports duplicates', () => {
  const a = song({ displayName: 'a.mp3', relativePath: 'Music/a.mp3' });
  const entries = [
    { number: 1, reference: '/Music/a.mp3' },
    { number: 2, reference: 'a.mp3' },
  ];
  const report = resolveM3u(entries, [a], null);
  assert.deepEqual(report.importIds, [a.id]);
  assert.equal(report.duplicateCount, 1);
  assert.equal(report.summary().unique, 1);
});

test('writeM3u uses relative paths and enforces limits', () => {
  const text = writeM3u([song({ displayName: 'a.mp3' })]);
  assert.equal(text, '#EXTM3U\nMusic/a.mp3\n');
  assert.throws(() => writeM3u([song({ displayName: 'bad\nname.mp3', relativePath: 'Music/bad\nname.mp3' })]));
});

test('exported M3U imports again without directory context', () => {
  const songs = [
    song({ displayName: 'a.mp3', relativePath: 'Music/a.mp3' }),
    song({ displayName: 'b.mp3', relativePath: 'Music/Sub/b.mp3' }),
  ];
  const report = resolveM3u(parseM3u(new TextEncoder().encode(writeM3u(songs))).entries, songs, null);
  assert.deepEqual(report.importIds, songs.map((item) => item.id));
  assert.equal(report.results.every((entry) => entry.status === M3uStatus.RESOLVED), true);
});

test('defaultPlaylistName strips extension', () => {
  assert.equal(defaultPlaylistName('Roadtrip.m3u8'), 'Roadtrip');
  assert.equal(defaultPlaylistName('.m3u'), 'New playlist');
});

test('parseAudioFile reads ID3v2 tags and MP3 duration', async () => {
  const { parseAudioFile } = await import('../js/metadata.js');
  const frame = (id, text) => {
    const bytes = new TextEncoder().encode(`\u0000${text}`);
    const out = new Uint8Array(10 + bytes.length);
    out.set(new TextEncoder().encode(id), 0);
    out.set([0, 0, 0, bytes.length, 0, 0], 4);
    out.set(bytes, 10);
    return out;
  };
  const frames = [frame('TIT2', 'Song Title'), frame('TPE1', 'The Artist'), frame('TALB', 'The Album'), frame('TRCK', '3/9')];
  const body = new Uint8Array(frames.reduce((sum, part) => sum + part.length, 0));
  let offset = 0;
  for (const part of frames) { body.set(part, offset); offset += part.length; }
  const size = body.length;
  const tag = new Uint8Array(10 + size);
  tag.set(new TextEncoder().encode('ID3'), 0);
  tag.set([3, 0, 0, (size >> 21) & 0x7f, (size >> 14) & 0x7f, (size >> 7) & 0x7f, size & 0x7f], 3);
  tag.set(body, 10);
  const audio = new Uint8Array(417 * 4);
  for (let i = 0; i < audio.length; i += 417) audio.set([0xff, 0xfb, 0x90, 0x64], i);
  const file = new File([tag, audio], 'tagged.mp3', { type: 'audio/mpeg' });
  const parsed = await parseAudioFile(file);
  assert.equal(parsed.title, 'Song Title');
  assert.equal(parsed.artist, 'The Artist');
  assert.equal(parsed.album, 'The Album');
  assert.equal(parsed.trackNumber, 3);
  assert.equal(parsed.technical.codec, 'MP3');
  assert.ok(parsed.durationMs > 0);
});

/* --------------------------------------------------------------- spotify */

test('parseSpotifyExport reads track metadata and skips episodes', async () => {
  const { parseSpotifyExport } = await import('../js/spotify.js');
  const playlists = parseSpotifyExport(JSON.stringify({
    playlists: [{
      name: ' Road ',
      items: [
        { track: { trackName: 'New Day', artistName: 'Monkey Safari', albumName: 'HI' } },
        { episode: { name: 'Podcast' } },
        { track: { trackName: '   ', artistName: 'Nobody' } },
      ],
    }],
  }));
  assert.equal(playlists.length, 1);
  assert.equal(playlists[0].name, 'Road');
  assert.deepEqual(playlists[0].tracks, [{ name: 'New Day', artist: 'Monkey Safari', album: 'HI' }]);
});

test('trackQuery and streamSong keep the Spotify fallback metadata', async () => {
  const { trackQuery, streamSong } = await import('../js/spotify.js');
  assert.equal(trackQuery({ name: 'New Day', artist: 'Monkey Safari' }), 'New Day Monkey Safari');
  const song = streamSong('Mnw4QtOEZh4', { name: 'New Day', artist: 'Monkey Safari', album: 'HI' }, 498000);
  assert.equal(song.id, 'yt:Mnw4QtOEZh4');
  assert.equal(song.stream, true);
  assert.equal(song.displayName, 'Monkey Safari - New Day');
  assert.equal(song.durationMs, 498000);
});

test('parseSpotifyExport rejects unrelated JSON', async () => {
  const { parseSpotifyExport } = await import('../js/spotify.js');
  assert.throws(() => parseSpotifyExport('{"playlists":[]}'), /Keine Titel/);
  assert.throws(() => parseSpotifyExport('nope'), /kein gültiges JSON/);
});
