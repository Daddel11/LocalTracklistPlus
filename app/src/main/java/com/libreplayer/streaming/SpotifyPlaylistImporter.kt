package com.libreplayer.streaming

import android.content.ContentResolver
import android.net.Uri
import com.libreplayer.data.repository.PlaylistRepository
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class SpotifyTrack(val name: String, val artist: String)
internal data class SpotifyPlaylist(val name: String, val tracks: List<SpotifyTrack>)

private const val MAX_BYTES = 8 * 1024 * 1024
private const val MAX_PLAYLISTS = 200
private const val MAX_TRACKS = 10_000

internal fun parseSpotifyPlaylists(text: String): List<SpotifyPlaylist> {
    val root = JSONObject(text.removePrefix("\uFEFF"))
    val raw = root.optJSONArray("playlists") ?: error("No Spotify playlists in this file.")
    val playlists = mutableListOf<SpotifyPlaylist>()
    var total = 0
    for (index in 0 until minOf(raw.length(), MAX_PLAYLISTS)) {
        val item = raw.optJSONObject(index) ?: continue
        val name = item.optString("name").trim().ifBlank { "Playlist" }.take(200)
        val tracks = mutableListOf<SpotifyTrack>()
        val entries = item.optJSONArray("items") ?: continue
        for (entryIndex in 0 until entries.length()) {
            if (total >= MAX_TRACKS) break
            val track = entries.optJSONObject(entryIndex)?.optJSONObject("track") ?: continue
            val title = track.optString("trackName").trim()
            if (title.isEmpty()) continue
            tracks += SpotifyTrack(title.take(300), track.optString("artistName").trim().take(300))
            total++
        }
        if (tracks.isNotEmpty()) playlists += SpotifyPlaylist(name, tracks)
        if (total >= MAX_TRACKS) break
    }
    if (total == 0) error("No tracks in this file.")
    return playlists
}

internal fun spotifyQuery(track: SpotifyTrack): String = "${track.name} ${track.artist}".trim().take(512)

internal fun spotifyArtistQuery(track: SpotifyTrack): String = "${track.artist} ${track.name}".trim().take(512)

internal fun titleMatches(track: SpotifyTrack, result: StreamingTrack): Boolean {
    val candidate = normalizeMatch(result.title)
    val words = coreTitle(track.name).split(" ").filter { it.isNotEmpty() }
    return words.isNotEmpty() && words.all { candidate.contains(it) }
}

/** Prefers a result whose title contains the track name, then one whose channel matches the artist. */
internal fun chooseYouTubeMatch(track: SpotifyTrack, results: List<StreamingTrack>): StreamingTrack? {
    val title = coreTitle(track.name)
    val artist = normalizeMatch(track.artist)
    var best: StreamingTrack? = null
    var bestScore = -1
    for (result in results) {
        val candidate = normalizeMatch(result.title)
        val channel = normalizeMatch(result.artist)
        if (candidate.contains("cover") && artist.isNotEmpty() && !channel.contains(artist)) continue
        var score = 0
        if (title.isNotEmpty() && candidate.contains(title)) score += 2
        if (artist.isNotEmpty() && (channel.contains(artist) || candidate.contains(artist))) score += 1
        if (score > bestScore) {
            best = result
            bestScore = score
        }
    }
    return best
}

private fun coreTitle(value: String): String =
    normalizeMatch(value.replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ").substringBefore(" - "))

private fun normalizeMatch(value: String): String =
    value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

data class SpotifyImportProgress(val done: Int, val total: Int, val playlist: String)

class SpotifyPlaylistImporter(
    private val resolver: ContentResolver,
    private val playlists: PlaylistRepository,
    private val streamingPlaylists: StreamingPlaylistRepository,
    private val streaming: StreamingRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableProgress = MutableStateFlow<SpotifyImportProgress?>(null)
    val progress: StateFlow<SpotifyImportProgress?> = mutableProgress.asStateFlow()
    private val mutableResult = MutableStateFlow<String?>(null)
    val result: StateFlow<String?> = mutableResult.asStateFlow()
    private var job: Job? = null

    fun start(uri: Uri) {
        if (job?.isActive == true) return
        mutableResult.value = null
        job = scope.launch {
            try {
                mutableResult.value = runImport(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableResult.value = "Spotify import failed: ${error.message ?: "unknown error"}"
            } finally {
                mutableProgress.value = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
        mutableProgress.value = null
    }

    fun clearResult() {
        mutableResult.value = null
    }

    private suspend fun runImport(uri: Uri): String {
        val parsed = parseSpotifyPlaylists(read(uri))
        val total = parsed.sumOf { it.tracks.size }
        var done = 0
        var matched = 0
        var created = 0
        for (playlist in parsed) {
            coroutineContext.ensureActive()
            mutableProgress.value = SpotifyImportProgress(done, total, playlist.name)
            val playlistId = playlists.createPlaylist(playlist.name)
            var added = 0
            for (track in playlist.tracks) {
                coroutineContext.ensureActive()
                var match = search(track, spotifyQuery(track))
                if (match == null || !titleMatches(track, match)) {
                    val retry = search(track, spotifyArtistQuery(track))
                    if (retry != null && (match == null || titleMatches(track, retry))) match = retry
                }
                if (track.artist.isNotEmpty() && (match == null || !titleMatches(track, match))) {
                    val byArtist = search(track, track.artist.take(512))
                    if (byArtist != null && titleMatches(track, byArtist)) match = byArtist
                }
                if (match != null && runCatching { streamingPlaylists.add(playlistId, match) }.isSuccess) {
                    added++
                    matched++
                }
                done++
                mutableProgress.value = SpotifyImportProgress(done, total, playlist.name)
            }
            if (added == 0) playlists.deletePlaylist(playlistId) else created++
        }
        return "Created $created playlists with $matched of $total tracks. " +
            "${total - matched} tracks had no usable YouTube match. Playlists with no match were skipped."
    }

    private suspend fun search(track: SpotifyTrack, query: String): StreamingTrack? = try {
        chooseYouTubeMatch(track, streaming.search(StreamingProvider.YOUTUBE, query))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Choose a local Spotify export." }
        resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var size = 0
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                require(size <= MAX_BYTES) { "File exceeds the 8 MiB limit." }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        } ?: error("Spotify export is unavailable.")
    }
}
