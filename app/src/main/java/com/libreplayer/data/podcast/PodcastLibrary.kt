package com.libreplayer.data.podcast

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.podcastLibraryDataStore by preferencesDataStore(name = "podcast_library_v1")

data class PodcastEpisodeId(val podcastId: Long, val episodeId: Long)

data class PodcastLibraryState(
    val favorites: List<Podcast> = emptyList(),
    val listened: Set<PodcastEpisodeId> = emptySet(),
)

interface PodcastLibrary {
    val state: Flow<PodcastLibraryState>
    suspend fun setFavorite(podcast: Podcast, favorite: Boolean)
    suspend fun markListened(episode: PodcastEpisode)
}

interface PodcastArtworkLibrary {
    suspend fun updateMissingArtwork(podcastId: Long, artworkUrl: String)
}

class PodcastLibraryStore internal constructor(private val store: DataStore<Preferences>) : PodcastLibrary, PodcastArtworkLibrary {
    constructor(context: Context) : this(context.applicationContext.podcastLibraryDataStore)
    private val key = stringPreferencesKey("library")

    override val state: Flow<PodcastLibraryState> = store.data.map { PodcastLibraryCodec.decode(it[key]) }

    override suspend fun setFavorite(podcast: Podcast, favorite: Boolean) {
        require(podcast.id > 0 && podcast.title.isNotBlank())
        store.edit { preferences ->
            val state = PodcastLibraryCodec.decode(preferences[key])
            val favorites = if (favorite) {
                if (state.favorites.any { it.id == podcast.id }) state.favorites
                else state.favorites + podcast.copy(title = podcast.title.take(500), author = podcast.author.take(500), artworkUrl = podcast.artworkUrl?.take(4096))
            } else state.favorites.filterNot { it.id == podcast.id }
            require(favorites.size <= PodcastLibraryCodec.MAX_FAVORITES)
            preferences[key] = PodcastLibraryCodec.encode(state.copy(favorites = favorites))
        }
    }

    override suspend fun markListened(episode: PodcastEpisode) {
        require(episode.podcastId > 0 && episode.id > 0)
        store.edit { preferences ->
            val state = PodcastLibraryCodec.decode(preferences[key])
            val listened = state.listened + PodcastEpisodeId(episode.podcastId, episode.id)
            require(listened.size <= PodcastLibraryCodec.MAX_LISTENED)
            preferences[key] = PodcastLibraryCodec.encode(state.copy(listened = listened))
        }
    }

    override suspend fun updateMissingArtwork(podcastId: Long, artworkUrl: String) {
        require(podcastId > 0 && artworkUrl.isNotBlank() && artworkUrl.length <= 4096)
        store.edit { preferences ->
            val state = PodcastLibraryCodec.decode(preferences[key])
            val favorites = state.favorites.map {
                if (it.id == podcastId && it.artworkUrl.isNullOrBlank()) it.copy(artworkUrl = artworkUrl) else it
            }
            if (favorites != state.favorites) preferences[key] = PodcastLibraryCodec.encode(state.copy(favorites = favorites))
        }
    }
}

internal object PodcastLibraryCodec {
    const val MAX_FAVORITES = 500
    const val MAX_LISTENED = 5000

    fun decode(raw: String?): PodcastLibraryState {
        if (raw == null) return PodcastLibraryState()
        require(raw.length <= 2_000_000)
        val root = JSONObject(raw)
        require(root.getInt("version") == 1)
        val favorites = root.getJSONArray("favorites")
        val listened = root.getJSONArray("listened")
        require(favorites.length() <= MAX_FAVORITES && listened.length() <= MAX_LISTENED)
        val shows = (0 until favorites.length()).map { index ->
            val item = favorites.getJSONObject(index)
            val artwork = if (!item.has("artworkUrl") || item.isNull("artworkUrl")) null else {
                require(item.get("artworkUrl") is String)
                item.getString("artworkUrl").also { require(it.length <= 4096) }
            }
            Podcast(item.getLong("id"), item.getString("title"), item.getString("author"), artwork).also {
                require(it.id > 0 && it.title.isNotBlank() && it.title.length <= 500 && it.author.length <= 500)
            }
        }
        val episodes = (0 until listened.length()).map { index ->
            val item = listened.getJSONObject(index)
            PodcastEpisodeId(item.getLong("podcastId"), item.getLong("episodeId")).also {
                require(it.podcastId > 0 && it.episodeId > 0)
            }
        }
        require(shows.map { it.id }.toSet().size == shows.size && episodes.toSet().size == episodes.size)
        return PodcastLibraryState(shows, episodes.toSet())
    }

    fun encode(state: PodcastLibraryState): String = JSONObject().apply {
        put("version", 1)
        put("favorites", JSONArray().apply { state.favorites.forEach { podcast ->
            put(JSONObject().put("id", podcast.id).put("title", podcast.title).put("author", podcast.author).apply {
                podcast.artworkUrl?.let { put("artworkUrl", it) }
            })
        } })
        put("listened", JSONArray().apply { state.listened.forEach { episode ->
            put(JSONObject().put("podcastId", episode.podcastId).put("episodeId", episode.episodeId))
        } })
    }.toString().also { require(it.length <= 2_000_000) }
}
