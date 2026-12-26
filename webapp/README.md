# LocalTracklist Web

Browser-Version von LocalTracklist Plus. Spielt eine lokale Musiksammlung ab
und übernimmt die Semantik der Android-App:

- Metadaten-Fallbacks (`Unknown artist`, `Unknown album`, Dateiname als Titel)
- locale-unabhängige Sortierung mit deterministischem ID-Tiebreak
- Suche über Titel, Interpret, Album und Dateiname
- Favoriten, Verlauf, Playlists (inkl. Reihenfolge)
- Zufallswiedergabe, Wiederholung (`off` / `all` / `one`), 5-Sekunden-Regel für
  „Zurück“
- Radio über Radio Browser, Podcasts über den iTunes-Katalog, Genres über Audius
- M3U/M3U8-Import und -Export mit Größenlimits und konservativer Auflösung
- Spotify-Export (`Playlist1.json`) importieren; Titel werden über YouTube gesucht und werbefrei abgespielt

## Starten

```powershell
cd webapp
npm run serve
```

Dann <http://127.0.0.1:8080> öffnen. Ist der Port belegt, nimmt der Server
automatisch den nächsten freien Port bis 8100 und zeigt die Adresse an.

Für den dauerhaften Ordnerzugriff (Bibliothek bleibt nach einem Neustart
erhalten) **Chrome oder Edge** verwenden. Firefox und Safari können einen Ordner
nur für die laufende Sitzung einlesen (`webkitdirectory`-Fallback).

## Spotify-Import

Der Import braucht **Java 21** und Internet. Beim ersten Start lädt
`serve.mjs` die NewPipe-Extractor-JARs nach `sidecar/lib` (rund 3 MB) und
startet einen lokalen Java-Dienst auf Port 8099 (`SIDECAR_PORT` überschreibt
ihn). Ohne Java startet die Web-App normal, der Spotify-Import meldet dann
einen Fehler.

1. In Spotify: Konto → Datenschutz → Daten herunterladen, Archiv entpacken.
2. In der Web-App unter **Playlists** auf **Spotify importieren** klicken und
   `Playlist1.json` auswählen.
3. Die App sucht jeden Titel einzeln auf YouTube. Das dauert bei 150 Titeln
   einige Minuten; ein Fortschritt wird angezeigt.

Beim ersten Start lädt die Web-App zusätzlich `seed-playlists.json`: die 11
Playlists aus `Playlist1.json` mit bereits aufgelösten YouTube-IDs. Das dauert
keine Sekunde. Gleichnamige vorhandene Playlists werden übersprungen; wer eine
Playlist löscht, bekommt sie nicht zurück (Marker `ltp.seedPlaylists`).

Gefundene Titel werden als `yt:<videoId>` gespeichert und direkt aus der
YouTube-Audioquelle abgespielt (kein iframe, keine Werbung). Nicht gefundene
Titel werden übersprungen. YouTube-Playlists lassen sich nicht als M3U
exportieren.

Die Wiedergabe nutzt die inoffizielle InnerTube-Schnittstelle über
NewPipeExtractor. Das kann gegen YouTubes Nutzungsbedingungen verstoßen und
funktioniert nur lokal; URLs sind an die IP gebunden und laufen nach einigen
Stunden ab, deshalb wird vor jeder Wiedergabe neu aufgelöst.

## Tests

```powershell
npm test
```

Getestet werden Sortier- und Gruppierungsregeln, Suche, Metadaten-Fallbacks und
die M3U-Semantik (Limits, Status, Duplikate). Node 18 oder neuer.

## Aufbau

| Datei | Zweck |
| --- | --- |
| `index.html`, `css/app.css` | App-Shell, Navigation, Player-Leiste |
| `js/app.js` | Router, Aktionen, Player-Leiste, Startlogik |
| `js/pages.js` | Views: Home, Bibliothek, Alben, Interpreten, Playlists, Radio, Podcasts, Genres, Einstellungen, Wiedergabe |
| `js/store.js` | IndexedDB (Songs, Cover, Ordner-Handle) und localStorage (Favoriten, Playlists, Einstellungen) |
| `js/library.js` | Scan, Gruppierung, Sortierung, Suche |
| `js/metadata.js` | ID3/MP3, FLAC, Ogg, MP4, WAV – ohne externe Bibliothek |
| `js/player.js` | Queue, Shuffle/Repeat, Media Session, Snapshot/Restore |
| `js/m3u.js` | M3U-Parser, Auflösung, Export |
| `js/spotify.js` | Spotify-Export lesen, YouTube-Suchanfragen, Stream-Songs |
| `sidecar/Sidecar.java`, `sidecar/setup.mjs` | Lokaler NewPipe-Dienst für Suche und Audio-URLs |
| `js/radio.js`, `js/podcasts.js` | API-Clients inklusive Cache und Limits |
| `serve.mjs` | Statischer Server für lokale Entwicklung |

## Grenzen

- Wiedergabe hängt von den Codecs des Browsers ab (MP3, AAC/M4A, FLAC, Ogg,
  Opus, WAV, WebM). Exotische Formate werden nicht abgespielt.
- Die Bibliothek liegt lokal im Browser. „Bibliothek zurücksetzen“ löscht Songs,
  Cover, Ordnerzugriff und Favoriten; Playlists bleiben erhalten.
- Radio- und Podcast-Suche benötigt Internet. Radio-Ergebnisse werden 24 Stunden
  zwischengespeichert.
- M3U-Referenzen, die relativ zum Speicherort der Playlist aufgelöst werden
  müssten, lassen sich im Browser nicht auflösen, weil dieser Pfad nicht
  verfügbar ist. Absolute Pfade, exakte Bibliothekspfade und eindeutige
  Dateinamen funktionieren; exportierte Playlists lassen sich wieder importieren.

## Nicht übernommen

Diese Android-Funktionen haben im Browser keine sinnvolle Entsprechung oder
würden einen eigenen Netzwerk-Dienst voraussetzen:

- Katalogsuche über Archive.org, Openverse und ccMixter inklusive
  Offline-Downloads
- SomaFM als zweite Radioquelle
- Mehrere Quellordner gleichzeitig; die Web-Version verbindet einen Ordner
