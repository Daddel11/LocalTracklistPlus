package com.libreplayer.streaming

import android.content.Context
import com.libreplayer.data.repository.PlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val PREFERENCES = "bundled_playlists"
private const val SEED_VERSION = 1
private const val ASSET = "seed-playlists.json"
private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

/** Imports the shipped Spotify playlists once; existing playlists with the same name are kept. */
suspend fun seedBundledPlaylists(
    context: Context,
    playlists: PlaylistRepository,
    streamingPlaylists: StreamingPlaylistRepository,
) = withContext(Dispatchers.IO) {
    val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    if (preferences.getInt("version", 0) >= SEED_VERSION) return@withContext
    val root = JSONObject(context.assets.open(ASSET).bufferedReader().use { it.readText() })
    val array = root.optJSONArray("playlists") ?: return@withContext
    val existing = playlists.observePlaylists().first().map { it.name }.toSet()
    for (index in 0 until array.length()) {
        val playlist = array.optJSONObject(index) ?: continue
        val name = playlist.optString("name").trim().take(200)
        if (name.isEmpty() || name in existing) continue
        val entries = playlist.optJSONArray("tracks") ?: continue
        val playlistId = playlists.createPlaylist(name)
        var added = 0
        for (entryIndex in 0 until entries.length()) {
            val track = entries.optJSONObject(entryIndex) ?: continue
            val videoId = track.optString("videoId")
            if (!VIDEO_ID.matches(videoId)) continue
            streamingPlaylists.add(
                playlistId,
                StreamingTrack(
                    StreamingProvider.YOUTUBE,
                    videoId,
                    track.optString("title").trim(),
                    track.optString("artist").trim(),
                    "https://www.youtube.com/watch?v=$videoId",
                    track.optLong("durationMs").takeIf { it > 0 },
                ),
            )
            added++
        }
        if (added == 0) playlists.deletePlaylist(playlistId)
    }
    preferences.edit().putInt("version", SEED_VERSION).apply()
}
