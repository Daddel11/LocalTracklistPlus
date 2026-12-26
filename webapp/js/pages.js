import { state, favoriteSongs, recentSongs, playlistSongs } from './store.js';
import { player } from './player.js';
import {
  SortOption, sortSongs, sortAlbumTracks, sortAlbums, sortArtists,
} from './library.js';
import {
  resolvedTitle, resolvedArtist, resolvedAlbum, formatDuration, formatBytes, escapeHtml,
} from './util.js';
import {
  ICONS, ui, artBox, trackRow, trackHeader, registerSongList, emptyState, scanProgressText, scanProgressPercent,
} from './ui.js';

const SORT_LABELS = {
  TITLE: 'Titel (A–Z)',
  ARTIST: 'Interpret',
  ALBUM: 'Album',
  DURATION: 'Dauer',
  DATE_ADDED: 'Zuletzt hinzugefügt',
};

export function sortOptions(selected) {
  return Object.entries(SORT_LABELS)
    .map(([value, label]) => `<option value="${value}"${value === selected ? ' selected' : ''}>${escapeHtml(label)}</option>`)
    .join('');
}

function currentSort() {
  return state.settings.defaultSortOption || SortOption.TITLE;
}

function pageHead(title, subtitle, toolbar = '') {
  return `<div class="page-head"><div><h1>${escapeHtml(title)}</h1>${subtitle ? `<p>${escapeHtml(subtitle)}</p>` : ''}</div>${toolbar ? `<div class="toolbar">${toolbar}</div>` : ''}</div>`;
}

function albumCard(album) {
  return `<a class="media-card" href="#/album/${encodeURIComponent(album.id)}">
    ${artBox({ songId: album.artworkSongId, className: 'card-art' })}
    <div class="card-title">${escapeHtml(album.title)}</div>
    <div class="card-sub">${escapeHtml(resolvedArtist({ artist: album.artist }))} · ${album.songCount} ${album.songCount === 1 ? 'Song' : 'Songs'}</div>
  </a>`;
}

function artistCard(artist) {
  return `<a class="media-card" href="#/artist/${encodeURIComponent(artist.id)}">
    ${artBox({ songId: artist.artworkSongId, round: true, className: 'card-art' })}
    <div class="card-title">${escapeHtml(artist.name)}</div>
    <div class="card-sub">${artist.songCount} ${artist.songCount === 1 ? 'Song' : 'Songs'}</div>
  </a>`;
}

function section(title, moreHref, content, moreLabel = 'Alle anzeigen') {
  return `<section class="section">
    <div class="section-head"><h2>${escapeHtml(title)}</h2>${moreHref ? `<a href="${moreHref}">${escapeHtml(moreLabel)}</a>` : ''}</div>
    ${content}
  </section>`;
}

function songSection(title, songs, moreHref = '') {
  if (!songs.length) return '';
  const token = registerSongList(songs.map((song) => song.id));
  return section(title, moreHref, `<div class="track-list">${trackHeader()}
    ${songs.map((song, index) => trackRow(song, index, token, { favorite: state.favorites.has(song.id), showFileName: state.settings.showFileNamesWhenMetadataMissing })).join('')}
  </div>`);
}

/* ------------------------------------------------------------------ home */

function scanCard() {
  if (!state.scanProgress) return '';
  const progress = state.scanProgress;
  const percent = scanProgressPercent(progress);
  return `<div class="settings-card" style="margin-bottom:24px">
    <div class="setting-row"><div style="flex:1">
      <div class="setting-label" id="scan-status">${escapeHtml(scanProgressText(progress))}</div>
      <div class="progress-bar" style="margin-top:8px"><span id="scan-progress-bar" style="width:${percent}%"></span></div>
    </div></div>
  </div>`;
}

export function renderHome() {
  const songs = state.songs;
  const recent = recentSongs(8);
  const favorites = sortSongs(favoriteSongs(), currentSort()).slice(0, 8);
  const albums = state.albums.slice(0, 8);
  const stations = state.radioFavorites.slice(0, 4);

  if (!songs.length) {
    return `<div class="hero">
      <div class="decor"></div>
      <h1>Deine Musik. Direkt im Browser.</h1>
      <p>LocalTracklist spielt deine lokale Musiksammlung ab, ohne Konto und ohne Cloud. Wähle einen Musikordner – die Bibliothek bleibt auf deinem Rechner und wird beim nächsten Start wiederverwendet.</p>
      <div class="hero-actions">
        <button class="button primary" data-action="connect-library">Musikordner verbinden</button>
        <a class="button ghost" href="#/radio">Radio entdecken</a>
      </div>
      ${state.scanError ? `<p class="small" style="color:var(--danger);margin-top:16px">${escapeHtml(state.scanError)}</p>` : ''}
      <div class="stats">
        <div><strong>${state.playlists.length}</strong>Playlists</div>
        <div><strong>${state.radioFavorites.length}</strong>Radio-Favoriten</div>
        <div><strong>${state.podcastFavorites.length}</strong>Podcast-Abos</div>
      </div>
    </div>
    ${scanCard()}
    ${stations.length ? section('Radio-Favoriten', '#/radio', `<div class="list">${stations.map((station) => stationRow({ ...station, favorite: true })).join('')}</div>`) : ''}`;
  }

  return `${pageHead('Home', `${songs.length} Songs · ${state.albums.length} Alben · ${state.artists.length} Interpreten`,
    `<a class="button" href="#/library">${ICONS.search} Bibliothek</a>
     <button class="button primary" data-action="shuffle-all">Zufällig abspielen</button>`)}
  ${scanCard()}
  ${state.scanError ? `<div class="error-box">${escapeHtml(state.scanError)} <button class="button compact ghost" data-action="refresh-library">Erneut scannen</button></div>` : ''}
  ${recent.length ? songSection('Zuletzt gehört', recent, '#/library') : ''}
  ${favorites.length ? songSection('Favoriten', favorites, '#/favorites') : ''}
  ${albums.length ? section('Alben', '#/library', `<div class="card-grid">${albums.map(albumCard).join('')}</div>`) : ''}
  ${stations.length ? section('Radio-Favoriten', '#/radio', `<div class="list">${stations.map((station) => stationRow({ ...station, favorite: true })).join('')}</div>`) : ''}
  ${!recent.length && !favorites.length ? emptyState('Los geht’s', 'Starte die Wiedergabe über die Bibliothek. Zuletzt Gehörtes und Favoriten erscheinen hier.', 'Bibliothek öffnen', 'open-library') : ''}`;
}

/* --------------------------------------------------------------- library */

export function renderLibrary() {
  if (!state.songs.length) {
    return `${pageHead('Bibliothek')}
      ${emptyState('Bibliothek ist leer', 'Wähle einen Musikordner. Chrome oder Edge speichern den Zugriff, damit die Bibliothek beim nächsten Start direkt da ist.', 'Musikordner verbinden', 'connect-library')}
      ${scanCard()}`;
  }
  const tab = ui.libraryTab;
  const tabs = `<div class="tabs">
    <a href="#/library" data-action="library-tab" data-tab="songs" class="${tab === 'songs' ? 'active' : ''}">Songs</a>
    <a href="#/library" data-action="library-tab" data-tab="albums" class="${tab === 'albums' ? 'active' : ''}">Alben</a>
    <a href="#/library" data-action="library-tab" data-tab="artists" class="${tab === 'artists' ? 'active' : ''}">Interpreten</a>
  </div>`;

  if (tab === 'albums') {
    return `${pageHead('Bibliothek', `${state.albums.length} Alben`, `<button class="button" data-action="refresh-library">Neu scannen</button>`)}
      ${tabs}<div class="card-grid">${sortAlbums(state.albums).map(albumCard).join('')}</div>`;
  }
  if (tab === 'artists') {
    return `${pageHead('Bibliothek', `${state.artists.length} Interpreten`, `<button class="button" data-action="refresh-library">Neu scannen</button>`)}
      ${tabs}<div class="card-grid">${sortArtists(state.artists).map(artistCard).join('')}</div>`;
  }

  const songs = sortSongs(state.songs, currentSort());
  const token = registerSongList(songs.map((song) => song.id));
  return `${pageHead('Bibliothek', `${songs.length} Songs`, `
      <label class="toolbar"><span class="small muted" style="margin-right:6px">Sortierung</span>
        <select class="select" data-setting="defaultSortOption">${sortOptions(currentSort())}</select>
      </label>
      <button class="button" data-action="shuffle-all">Zufällig</button>
      <button class="button" data-action="refresh-library">Neu scannen</button>`)}
    ${tabs}
    <div class="track-list">${trackHeader()}
      ${songs.map((song, index) => trackRow(song, index, token, { favorite: state.favorites.has(song.id), showFileName: state.settings.showFileNamesWhenMetadataMissing })).join('')}
    </div>`;
}

/* ---------------------------------------------------------------- albums */

export function renderAlbum(album) {
  if (!album) return emptyState('Album nicht gefunden', 'Das Album gehört nicht zur aktuellen Bibliothek.');
  const songs = sortAlbumTracks(album.songs);
  const token = registerSongList(songs.map((song) => song.id));
  return `<a class="back-link" href="#/library">← Bibliothek</a>
    <div class="page-cover">
      ${artBox({ songId: album.artworkSongId, className: 'cover' })}
      <div>
        <div class="small muted" style="text-transform:uppercase;letter-spacing:.1em">Album</div>
        <h1>${escapeHtml(album.title)}</h1>
        <div class="meta">${escapeHtml(resolvedArtist({ artist: album.artist }))} · ${album.songCount} ${album.songCount === 1 ? 'Song' : 'Songs'} · ${formatDuration(album.totalDurationMs)}</div>
        <div class="toolbar">
          <button class="button primary" data-action="play-album" data-id="${escapeHtml(album.id)}">${ICONS.play} Abspielen</button>
          <button class="button" data-action="queue-album" data-id="${escapeHtml(album.id)}">${ICONS.queue} In Warteschlange</button>
          <button class="button" data-action="add-album-to-playlist" data-id="${escapeHtml(album.id)}">${ICONS.plus} Zu Playlist</button>
        </div>
      </div>
    </div>
    <div class="track-list">${trackHeader()}
      ${songs.map((song, index) => trackRow(song, index, token, { favorite: state.favorites.has(song.id) })).join('')}
    </div>`;
}

export function renderArtist(artist) {
  if (!artist) return emptyState('Interpret nicht gefunden', 'Der Interpret gehört nicht zur aktuellen Bibliothek.');
  const albums = sortAlbums(state.albums.filter((album) => album.artist === artist.name));
  const songs = sortSongs(artist.songs, currentSort());
  const token = registerSongList(songs.map((song) => song.id));
  return `<a class="back-link" href="#/library" data-action="library-tab" data-tab="artists">← Interpreten</a>
    <div class="page-cover">
      ${artBox({ songId: artist.artworkSongId, round: true, className: 'cover round' })}
      <div>
        <div class="small muted" style="text-transform:uppercase;letter-spacing:.1em">Interpret</div>
        <h1>${escapeHtml(artist.name)}</h1>
        <div class="meta">${artist.songCount} ${artist.songCount === 1 ? 'Song' : 'Songs'} · ${albums.length} ${albums.length === 1 ? 'Album' : 'Alben'}</div>
        <div class="toolbar">
          <button class="button primary" data-action="play-artist" data-id="${escapeHtml(artist.id)}">${ICONS.play} Abspielen</button>
          <button class="button" data-action="queue-artist" data-id="${escapeHtml(artist.id)}">${ICONS.queue} In Warteschlange</button>
        </div>
      </div>
    </div>
    ${albums.length ? `<div class="section"><div class="section-head"><h2>Alben</h2></div><div class="card-grid">${albums.map(albumCard).join('')}</div></div>` : ''}
    <div class="section"><div class="section-head"><h2>Songs</h2></div>
      <div class="track-list">${trackHeader()}
        ${songs.map((song, index) => trackRow(song, index, token, { favorite: state.favorites.has(song.id) })).join('')}
      </div>
    </div>`;
}

/* ------------------------------------------------------------- favorites */

export function renderFavorites() {
  const songs = sortSongs(favoriteSongs(), currentSort());
  if (!songs.length) {
    return `${pageHead('Favoriten')}${emptyState('Noch keine Favoriten', 'Tippe bei einem Song auf das Herz, um ihn hier zu sammeln.')}`;
  }
  const token = registerSongList(songs.map((song) => song.id));
  return `${pageHead('Favoriten', `${songs.length} ${songs.length === 1 ? 'Song' : 'Songs'}`, `
      <select class="select" data-setting="defaultSortOption">${sortOptions(currentSort())}</select>
      <button class="button primary" data-action="play-favorites">Alle abspielen</button>`)}
    <div class="track-list">${trackHeader()}
      ${songs.map((song, index) => trackRow(song, index, token, { favorite: true })).join('')}
    </div>`;
}

/* ------------------------------------------------------------- playlists */

export function renderPlaylists() {
  const playlists = [...state.playlists].sort((a, b) => b.updatedAt - a.updatedAt);
  return `${pageHead('Playlists', `${playlists.length} ${playlists.length === 1 ? 'Playlist' : 'Playlists'}`, `
      <button class="button" data-action="import-m3u">${ICONS.upload} M3U importieren</button>
      <button class="button" data-action="import-spotify">${ICONS.upload} Spotify importieren</button>
      <button class="button primary" data-action="new-playlist">${ICONS.plus} Neue Playlist</button>`)}
    ${playlists.length ? `<div class="list">${playlists.map((playlist) => {
      const songs = playlistSongs(playlist);
      return `<a class="list-row" href="#/playlist/${playlist.id}">
        <div class="list-art">${ICONS.music}</div>
        <div class="list-main">
          <div class="list-title">${escapeHtml(playlist.name)}</div>
          <div class="list-sub">${songs.length} ${songs.length === 1 ? 'Song' : 'Songs'}${playlist.songIds.length > songs.length ? ` · ${playlist.songIds.length - songs.length} fehlend` : ''}</div>
        </div>
        <div class="list-actions"><button class="row-action" data-action="play-playlist" data-id="${playlist.id}" title="Abspielen" aria-label="Abspielen">${ICONS.play}</button></div>
      </a>`;
    }).join('')}</div>` : emptyState('Noch keine Playlist', 'Lege eine Playlist an oder importiere eine M3U-Datei aus deiner Musiksammlung.', 'Neue Playlist', 'new-playlist')}`;
}

export function renderPlaylist(playlist) {
  if (!playlist) return emptyState('Playlist nicht gefunden', 'Diese Playlist existiert nicht mehr.');
  const songs = playlistSongs(playlist);
  const missing = playlist.songIds.length - songs.length;
  const hasStreams = songs.some((song) => song.stream);
  const token = registerSongList(songs.map((song) => song.id));
  return `<a class="back-link" href="#/playlists">← Playlists</a>
    <div class="page-cover">
      <div class="cover">${ICONS.music}</div>
      <div>
        <div class="small muted" style="text-transform:uppercase;letter-spacing:.1em">Playlist</div>
        <h1>${escapeHtml(playlist.name)}</h1>
        <div class="meta">${songs.length} ${songs.length === 1 ? 'Song' : 'Songs'}${missing > 0 ? ` · ${missing} nicht in der Bibliothek` : ''} · ${formatDuration(songs.reduce((sum, song) => sum + (song.durationMs || 0), 0))}</div>
        <div class="toolbar">
          <button class="button primary" data-action="play-playlist" data-id="${playlist.id}"${songs.length ? '' : ' disabled'}>${ICONS.play} Abspielen</button>
          <button class="button" data-action="export-m3u" data-id="${playlist.id}"${hasStreams ? ' disabled title="YouTube-Titel lassen sich nicht als M3U exportieren"' : ''}>${ICONS.download} M3U</button>
          <button class="button" data-action="rename-playlist" data-id="${playlist.id}">Umbenennen</button>
          <button class="button danger" data-action="delete-playlist" data-id="${playlist.id}">Löschen</button>
        </div>
      </div>
    </div>
    ${songs.length ? `<div class="track-list">${trackHeader()}
      ${songs.map((song, index) => trackRow(song, index, token, {
        favorite: state.favorites.has(song.id), playlistId: playlist.id,
        previous: index > 0, next: index < songs.length - 1,
      })).join('')}
    </div>` : emptyState('Playlist ist leer', 'Füge Songs über das Plus-Symbol in der Bibliothek hinzu.', 'Bibliothek öffnen', 'open-library')}`;
}

/* ---------------------------------------------------------------- search */

export function renderSearch(results) {
  const query = results.query || '';
  if (!query) {
    return `${pageHead('Suche')}<form class="search-panel" data-form="local-search">
      <input class="text-input" type="search" name="q" placeholder="Songs, Alben, Interpreten" value="" autofocus>
      <button class="button primary" type="submit">Suchen</button></form>
      ${emptyState('Wonach suchst du?', 'Durchsuche Titel, Interpreten, Alben und Dateinamen deiner Bibliothek.')}`;
  }
  const songsToken = registerSongList(results.songs.map((song) => song.id));
  return `${pageHead(`Suche: ${query}`, `${results.songs.length} ${results.songs.length === 1 ? 'Song' : 'Songs'} · ${results.albums.length} ${results.albums.length === 1 ? 'Album' : 'Alben'} · ${results.artists.length} ${results.artists.length === 1 ? 'Interpret' : 'Interpreten'}`)}
    <form class="search-panel" data-form="local-search">
      <input class="text-input" type="search" name="q" placeholder="Songs, Alben, Interpreten" value="${escapeHtml(query)}">
      <button class="button primary" type="submit">Suchen</button>
    </form>
    ${results.artists.length ? `<div class="section"><div class="section-head"><h2>Interpreten</h2></div><div class="card-grid">${results.artists.slice(0, 12).map(artistCard).join('')}</div></div>` : ''}
    ${results.albums.length ? `<div class="section"><div class="section-head"><h2>Alben</h2></div><div class="card-grid">${results.albums.slice(0, 12).map(albumCard).join('')}</div></div>` : ''}
    ${results.songs.length ? `<div class="section"><div class="section-head"><h2>Songs</h2></div><div class="track-list">${trackHeader()}
      ${results.songs.map((song, index) => trackRow(song, index, songsToken, { favorite: state.favorites.has(song.id) })).join('')}
    </div></div>` : ''}
    ${!results.songs.length && !results.albums.length && !results.artists.length ? emptyState('Nichts gefunden', `Keine Treffer für „${query}“.`) : ''}`;
}

/* ---------------------------------------------------------- radio shared */

export function stationRow(station, playing = false) {
  const bits = [station.countryCode, station.codec && `${station.codec}${station.bitrate ? ` ${station.bitrate} kbps` : ''}`, station.tags].filter(Boolean);
  return `<div class="list-row${playing ? ' current' : ''}">
    ${artBox({ src: station.favicon || null, className: 'list-art' })}
    <div class="list-main">
      <div class="list-title">${escapeHtml(station.name)}</div>
      <div class="list-sub">${escapeHtml(bits.join(' · ') || 'Radio')}</div>
    </div>
    <div class="list-actions">
      <button class="row-action${station.favorite ? ' favorite' : ''}" data-action="radio-favorite" data-uuid="${escapeHtml(station.stationUuid)}" title="Favorit" aria-label="Favorit">${ICONS.heart(station.favorite)}</button>
      <button class="row-action" data-action="play-radio" data-uuid="${escapeHtml(station.stationUuid)}" title="Abspielen" aria-label="Abspielen">${ICONS.play}</button>
    </div>
  </div>`;
}

/* ---------------------------------------------------------------- radio */

export function renderRadio() {
  const { filters, results, loading, error, searched } = ui.radio;
  const favorites = state.radioFavorites.map((station) => ({ ...station, favorite: true }));
  return `${pageHead('Radio', 'Tausende freie Sender über Radio Browser', `<a class="button ghost" href="https://www.radio-browser.info" target="_blank" rel="noopener">Quelle ${ICONS.external}</a>`)}
    <form class="search-panel" data-form="radio-search">
      <input class="text-input" type="search" name="query" placeholder="Sender suchen (z. B. Bayern 3)" value="${escapeHtml(filters.query)}">
      <button class="button primary" type="submit">Suchen</button>
    </form>
    <div class="filters">
      <form class="filters" data-form="radio-filter" style="margin:0">
        <select class="select" name="genre" data-radio-filter="genre">
          <option value="">Alle Genres</option>
          ${['Pop', 'Rock', 'Jazz', 'Classical', 'Electronic', 'Hip-Hop', 'Chillout', 'News', 'Talk', 'Country', 'Oldies', 'Metal'].map((genre) => `<option value="${genre}"${filters.genre === genre ? ' selected' : ''}>${genre}</option>`).join('')}
        </select>
        <input class="text-input" style="max-width:120px" name="countryCode" maxlength="2" placeholder="Land (DE)" value="${escapeHtml(filters.countryCode)}" data-radio-filter="countryCode">
        <input class="text-input" style="max-width:160px" name="language" placeholder="Sprache" value="${escapeHtml(filters.language)}" data-radio-filter="language">
        <button class="button" type="submit">Filter anwenden</button>
      </form>
    </div>
    ${favorites.length ? `<div class="section"><div class="section-head"><h2>Favoriten</h2></div><div class="list">${favorites.map((station) => stationRow(station, isCurrentRadio(station.stationUuid))).join('')}</div></div>` : ''}
    ${error ? `<div class="error-box">${escapeHtml(error)}</div>` : ''}
    ${loading ? `<div class="loading"><span class="spinner"></span><span>Sender werden geladen …</span></div>` : ''}
    ${!loading && results.length ? `<div class="section"><div class="section-head"><h2>${searched ? 'Ergebnisse' : 'Beliebte Sender'}</h2><span class="small muted">${results.length} Sender</span></div><div class="list">${results.map((station) => stationRow({ ...station, favorite: state.radioFavorites.some((entry) => entry.stationUuid === station.stationUuid) }, isCurrentRadio(station.stationUuid))).join('')}</div></div>` : ''}
    ${!loading && searched && !results.length && !error ? emptyState('Keine Sender gefunden', 'Probiere einen anderen Suchbegriff oder entferne die Filter.') : ''}`;
}

function isCurrentRadio(uuid) {
  const item = player.current();
  return item?.kind === 'radio' && item.station.stationUuid === uuid;
}

/* -------------------------------------------------------------- podcasts */

export function renderPodcasts() {
  const { query, results, loading, error, searched } = ui.podcasts;
  const favorites = state.podcastFavorites;
  return `${pageHead('Podcasts', 'Suche über den iTunes-Katalog', `<a class="button ghost" href="https://podcasts.apple.com" target="_blank" rel="noopener">Quelle ${ICONS.external}</a>`)}
    <form class="search-panel" data-form="podcast-search">
      <input class="text-input" type="search" name="query" placeholder="Podcast suchen" value="${escapeHtml(query)}">
      <button class="button primary" type="submit">Suchen</button>
    </form>
    ${favorites.length ? `<div class="section"><div class="section-head"><h2>Abos</h2></div><div class="list">${favorites.map(podcastRow).join('')}</div></div>` : ''}
    ${error ? `<div class="error-box">${escapeHtml(error)}</div>` : ''}
    ${loading ? `<div class="loading"><span class="spinner"></span><span>Podcasts werden geladen …</span></div>` : ''}
    ${!loading && results.length ? `<div class="section"><div class="section-head"><h2>${searched ? 'Ergebnisse' : 'Beliebt'}</h2><span class="small muted">${results.length} Podcasts</span></div><div class="list">${results.map(podcastRow).join('')}</div></div>` : ''}
    ${!loading && searched && !results.length && !error ? emptyState('Keine Podcasts gefunden', 'Probiere einen anderen Suchbegriff.') : ''}`;
}

function podcastRow(podcast) {
  const favorite = state.podcastFavorites.some((entry) => entry.id === podcast.id);
  return `<div class="list-row">
    ${artBox({ src: podcast.artworkUrl || null, className: 'list-art' })}
    <a class="list-main" href="#/podcast/${podcast.id}">
      <div class="list-title">${escapeHtml(podcast.title)}</div>
      <div class="list-sub">${escapeHtml(podcast.author || 'Podcast')}</div>
    </a>
    <div class="list-actions">
      <button class="row-action${favorite ? ' favorite' : ''}" data-action="podcast-favorite" data-id="${podcast.id}" title="Abo" aria-label="Abo">${ICONS.heart(favorite)}</button>
      <a class="row-action" href="#/podcast/${podcast.id}" title="Öffnen" aria-label="Öffnen">${ICONS.play}</a>
    </div>
  </div>`;
}

export function renderPodcastDetail() {
  const { podcast, episodes, loading, error } = ui.podcastDetail;
  if (!podcast) return emptyState('Podcast nicht gefunden', 'Öffne einen Podcast aus der Suche oder den Abos.');
  const favorite = state.podcastFavorites.some((entry) => entry.id === podcast.id);
  const art = episodes.find((episode) => episode.artworkUrl)?.artworkUrl || podcast.artworkUrl;
  return `<a class="back-link" href="#/podcasts">← Podcasts</a>
    <div class="page-cover">
      ${artBox({ src: art || null, className: 'cover' })}
      <div>
        <div class="small muted" style="text-transform:uppercase;letter-spacing:.1em">Podcast</div>
        <h1>${escapeHtml(podcast.title)}</h1>
        <div class="meta">${escapeHtml(podcast.author || '')}${episodes.length ? ` · ${episodes.length} Folgen` : ''}</div>
        <div class="toolbar">
          <button class="button${favorite ? ' primary' : ''}" data-action="podcast-favorite" data-id="${podcast.id}">${ICONS.heart(favorite)} ${favorite ? 'Abonniert' : 'Abonnieren'}</button>
        </div>
      </div>
    </div>
    ${error ? `<div class="error-box">${escapeHtml(error)}</div>` : ''}
    ${loading ? `<div class="loading"><span class="spinner"></span><span>Folgen werden geladen …</span></div>` : ''}
    <div class="list">${episodes.map((episode, index) => {
      const listened = state.podcastListened.has(`${episode.podcastId}:${episode.id}`);
      return `<div class="list-row">
        ${artBox({ src: episode.artworkUrl || podcast.artworkUrl || null, className: 'list-art' })}
        <div class="list-main">
          <div class="list-title">${escapeHtml(episode.title)}${listened ? '<span class="badge">gehört</span>' : ''}</div>
          <div class="list-sub">${escapeHtml([formatEpisodeDate(episode.releaseDate), formatDuration(episode.durationMs)].filter(Boolean).join(' · '))}</div>
        </div>
        <div class="list-actions">
          <button class="row-action" data-action="play-episode" data-index="${index}" title="Abspielen" aria-label="Abspielen">${ICONS.play}</button>
        </div>
      </div>`;
    }).join('')}</div>`;
}

function formatEpisodeDate(value) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleDateString('de-DE');
}

/* ---------------------------------------------------------------- genres */

export function renderGenres() {
  const { selected, items, loading, error } = ui.genres;
  const genres = ['Electronic', 'Hip-Hop/Rap', 'Rock', 'Pop', 'Jazz', 'Classical', 'Ambient', 'R&B/Soul'];
  return `${pageHead('Genres', 'Trending-Künstler über Audius', `<a class="button ghost" href="https://audius.co" target="_blank" rel="noopener">Audius ${ICONS.external}</a>`)}
    <div class="chips" style="margin-bottom:20px">${genres.map((genre) => `<button class="chip${genre === selected ? ' active' : ''}" data-action="genre-select" data-genre="${escapeHtml(genre)}">${escapeHtml(genre)}</button>`).join('')}</div>
    ${error ? `<div class="error-box">${escapeHtml(error)}</div>` : ''}
    ${loading ? `<div class="loading"><span class="spinner"></span><span>Künstler werden geladen …</span></div>` : ''}
    ${!loading && items.length ? `<div class="list">${items.map((item) => `<div class="list-row">
      ${artBox({ src: item.artwork || null, round: true, className: 'list-art' })}
      <div class="list-main">
        <div class="list-title">${escapeHtml(item.name)}</div>
        <div class="list-sub">${escapeHtml(item.trackCount)} ${item.trackCount === 1 ? 'Track' : 'Tracks'} · ${item.followers.toLocaleString('de-DE')} Follower</div>
      </div>
      <div class="list-actions"><a class="row-action" href="${escapeHtml(item.url)}" target="_blank" rel="noopener" title="Auf Audius öffnen" aria-label="Auf Audius öffnen">${ICONS.external}</a></div>
    </div>`).join('')}</div>` : (!loading && !error ? emptyState('Keine Künstler', 'Für dieses Genre wurden keine Trending-Künstler gefunden.') : '')}`;
}

/* -------------------------------------------------------------- settings */

export function renderSettings() {
  const settings = state.settings;
  const themeMode = settings.themeMode || 'DARK';
  return `${pageHead('Einstellungen')}
    <div class="settings-grid">
      <div class="settings-card">
        <h3>Darstellung</h3>
        <div class="setting-row">
          <div><div class="setting-label">Design</div><div class="setting-hint">Dunkel, hell oder wie das Betriebssystem.</div></div>
          <select class="select" data-setting="themeMode">
            <option value="SYSTEM"${themeMode === 'SYSTEM' ? ' selected' : ''}>System</option>
            <option value="DARK"${themeMode === 'DARK' ? ' selected' : ''}>Dunkel</option>
            <option value="LIGHT"${themeMode === 'LIGHT' ? ' selected' : ''}>Hell</option>
          </select>
        </div>
        <div class="setting-row">
          <div><div class="setting-label">Standard-Sortierung</div><div class="setting-hint">Gilt für Songlisten in Bibliothek und Favoriten.</div></div>
          <select class="select" data-setting="defaultSortOption">${sortOptions(settings.defaultSortOption)}</select>
        </div>
        <div class="setting-row">
          <div><div class="setting-label">Dateinamen anzeigen</div><div class="setting-hint">Zeigt den Dateinamen, wenn Metadaten fehlen.</div></div>
          <label class="switch"><input type="checkbox" data-setting="showFileNamesWhenMetadataMissing"${settings.showFileNamesWhenMetadataMissing ? ' checked' : ''}><span></span></label>
        </div>
      </div>
      <div class="settings-card">
        <h3>Bibliothek</h3>
        <div class="setting-row">
          <div><div class="setting-label">${state.rootName ? escapeHtml(state.rootName) : 'Kein Ordner verbunden'}</div><div class="setting-hint">${state.songs.length} Songs · ${state.albums.length} Alben · ${state.artists.length} Interpreten</div></div>
          <div class="toolbar">
            <button class="button compact" data-action="refresh-library">Neu scannen</button>
            <button class="button compact" data-action="connect-library">Ordner ändern</button>
          </div>
        </div>
        ${state.scanError ? `<div class="error-box" style="margin-top:12px">${escapeHtml(state.scanError)}</div>` : ''}
        <div class="setting-row">
          <div><div class="setting-label">Bibliothek zurücksetzen</div><div class="setting-hint">Entfernt Songs, Cover-Cache, Ordnerzugriff und Favoriten. Playlists bleiben erhalten.</div></div>
          <button class="button compact danger" data-action="clear-library">Zurücksetzen</button>
        </div>
        <div class="setting-row">
          <div><div class="setting-label">Browser-Speicher</div><div class="setting-hint">${storageHint()}</div></div>
          <button class="button compact" data-action="persist-storage">Speicher anfordern</button>
        </div>
      </div>
      <div class="settings-card">
        <h3>Über LocalTracklist</h3>
        <p class="small muted" style="line-height:1.6;margin:0">Web-Version der Android-App LocalTracklist Plus. Bibliothek, Playlists, Favoriten und Einstellungen bleiben lokal im Browser. Radio über Radio Browser, Podcasts über den iTunes-Katalog, Genres über Audius.</p>
      </div>
    </div>`;
}

function storageHint() {
  return 'Dauerhafter Speicher schützt Bibliothek und Cover vor automatischem Löschen durch den Browser.';
}

/* ----------------------------------------------------------- now playing */

export function renderNowPlaying() {
  const item = player.current();
  if (!item) {
    return `${pageHead('Wiedergabe')}${emptyState('Nichts wird abgespielt', 'Starte einen Song aus der Bibliothek oder einen Sender.', 'Bibliothek öffnen', 'open-library')}`;
  }
  const song = item.kind === 'local' ? state.songMap.get(item.id) : null;
  const title = player.currentTitle();
  const artist = player.currentArtist();
  const album = song ? resolvedAlbum(song) : (item.kind === 'radio' ? 'Radio' : item.podcast?.title || 'Podcast');
  const live = item.kind === 'radio';
  const playing = !player.audio.paused;
  const position = player.positionMs();
  const duration = player.durationMs();
  const art = item.kind === 'local'
    ? artBox({ songId: song?.hasArtwork ? song.id : null, className: 'now-art' })
    : artBox({ src: item.kind === 'radio' ? item.station.favicon || null : item.episode.artworkUrl || item.podcast?.artworkUrl || null, className: 'now-art' });
  return `${pageHead('Wiedergabe')}
    <div class="now-playing">
      ${art}
      <div class="now-info">
        <div class="small muted" style="text-transform:uppercase;letter-spacing:.12em">${live ? 'Live-Radio' : item.kind === 'podcast' ? 'Podcast' : 'Song'}</div>
        <h1>${escapeHtml(title)}</h1>
        <div class="artist">${escapeHtml(artist)}</div>
        <div class="album">${escapeHtml(album)}</div>
        <div class="now-controls">
          <button class="icon-button${player.shuffle ? ' active' : ''}" data-player="shuffle" title="Zufall" aria-label="Zufall">${ICONS.shuffle}</button>
          <button class="icon-button" data-player="previous" title="Zurück" aria-label="Zurück">${ICONS.previous}</button>
          <button class="play-button${playing ? ' playing' : ''}" data-player="toggle" aria-label="Wiedergabe">${ICONS.play}${ICONS.pause}</button>
          <button class="icon-button" data-player="next" title="Weiter" aria-label="Weiter">${ICONS.next}</button>
          <button class="icon-button${player.repeat !== 'off' ? ' active' : ''}" data-player="repeat" title="Wiederholen" aria-label="Wiederholen">${ICONS.repeat}</button>
        </div>
        <div class="now-seek">
          <span id="now-position">${formatDuration(position)}</span>
          <input type="range" min="0" max="1000" value="${duration ? Math.round((position / duration) * 1000) : 0}" data-action="seek-input" aria-label="Position"${live ? ' disabled' : ''}>
          <span id="now-duration">${live ? 'LIVE' : formatDuration(duration)}</span>
        </div>
        <div class="now-extra">
          ${song ? `<button class="button compact" data-action="toggle-favorite" data-id="${escapeHtml(song.id)}">${ICONS.heart(state.favorites.has(song.id))} Favorit</button>
            <button class="button compact" data-action="add-to-playlist" data-id="${escapeHtml(song.id)}">${ICONS.plus} Playlist</button>
            <a class="button compact" href="#/song/${encodeURIComponent(song.id)}">Details</a>` : ''}
          <a class="button compact" href="#/queue">Warteschlange</a>
        </div>
      </div>
    </div>`;
}

/* --------------------------------------------------------------- queue */

export function renderQueue() {
  const queue = player.queue;
  if (!queue.length) {
    return `${pageHead('Warteschlange')}${emptyState('Warteschlange ist leer', 'Starte Songs oder Sender, um sie hier zu sehen.')}`;
  }
  return `${pageHead('Warteschlange', `${queue.length} Einträge`, `<button class="button danger compact" data-action="clear-queue">Leeren</button>`)}
    <div class="list">${queue.map((item, index) => {
      const song = item.kind === 'local' ? state.songMap.get(item.id) : null;
      const title = item.kind === 'local' ? (song ? resolvedTitle(song) : item.id) : item.kind === 'radio' ? item.station.name : item.episode.title;
      const sub = item.kind === 'local' ? (song ? resolvedArtist(song) : '') : item.kind === 'radio' ? 'Radio' : item.podcast?.title || 'Podcast';
      const src = item.kind === 'radio' ? item.station.favicon : item.kind === 'podcast' ? (item.episode.artworkUrl || item.podcast?.artworkUrl) : null;
      return `<div class="list-row${index === player.index ? ' current' : ''}">
        ${item.kind === 'local' ? artBox({ songId: song?.hasArtwork ? song.id : null, className: 'list-art' }) : artBox({ src: src || null, className: 'list-art' })}
        <div class="list-main">
          <div class="list-title">${escapeHtml(title)}</div>
          <div class="list-sub">${escapeHtml(sub)}</div>
        </div>
        <div class="list-actions">
          <button class="row-action" data-action="play-queue-index" data-index="${index}" title="Abspielen" aria-label="Abspielen">${ICONS.play}</button>
        </div>
      </div>`;
    }).join('')}</div>`;
}

/* --------------------------------------------------------- song details */

export function renderSongDetail(song) {
  if (!song) return emptyState('Song nicht gefunden', 'Der Song gehört nicht zur aktuellen Bibliothek.');
  const t = song.technical || {};
  const rows = [
    ['Titel', resolvedTitle(song)],
    ['Interpret', resolvedArtist(song)],
    ['Album', resolvedAlbum(song)],
    ['Album-Interpret', song.albumArtist || ''],
    ['Track', song.trackNumber ? `${song.trackNumber}${song.trackTotal ? ` / ${song.trackTotal}` : ''}` : ''],
    ['Disc', song.discNumber ? `${song.discNumber}${song.discTotal ? ` / ${song.discTotal}` : ''}` : ''],
    ['Jahr', song.year || ''],
    ['Genre', song.genre || ''],
    ['Datei', song.displayName],
    ['Pfad', song.relativePath || ''],
    ['Größe', formatBytes(song.fileSize)],
    ['Dauer', formatDuration(song.durationMs)],
    ['Container', t.container || ''],
    ['Codec', t.codec || ''],
    ['Bitrate', t.bitrateKbps ? `${t.bitrateKbps} kbps` : ''],
    ['Abtastrate', t.sampleRate ? `${t.sampleRate} Hz` : ''],
    ['Kanäle', t.channels || ''],
    ['Verlustfrei', t.lossless ? 'Ja' : 'Nein'],
    ['Geändert', song.lastModified ? new Date(song.lastModified).toLocaleString('de-DE') : ''],
  ].filter(([, value]) => value !== '' && value !== null && value !== undefined);
  return `<a class="back-link" href="#/library">← Bibliothek</a>
    <div class="page-cover">
      ${artBox({ songId: song.hasArtwork ? song.id : null, className: 'cover' })}
      <div>
        <div class="small muted" style="text-transform:uppercase;letter-spacing:.1em">Audiodetails</div>
        <h1>${escapeHtml(resolvedTitle(song))}</h1>
        <div class="meta">${escapeHtml(resolvedArtist(song))} · ${escapeHtml(resolvedAlbum(song))}</div>
        <div class="toolbar">
          <button class="button primary" data-action="play-song-detail" data-id="${escapeHtml(song.id)}">${ICONS.play} Abspielen</button>
          <button class="button" data-action="toggle-favorite" data-id="${escapeHtml(song.id)}">${ICONS.heart(state.favorites.has(song.id))} Favorit</button>
          <button class="button" data-action="add-to-playlist" data-id="${escapeHtml(song.id)}">${ICONS.plus} Playlist</button>
        </div>
      </div>
    </div>
    <div class="song-detail"><dl style="margin:0">
      ${rows.map(([label, value]) => `<div class="detail-row"><dt>${escapeHtml(label)}</dt><dd>${escapeHtml(value)}</dd></div>`).join('')}
    </dl></div>`;
}
