package com.libreplayer.data.genre

import com.libreplayer.data.catalog.CatalogHttp
import com.libreplayer.data.catalog.CatalogTransport
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

enum class Genre(val apiValue: String) {
    ELECTRONIC("Electronic"), ROCK("Rock"), POP("Pop"), JAZZ("Jazz"),
    CLASSICAL("Classical"), AMBIENT("Ambient"), HIP_HOP("Hip-Hop/Rap"),
}

data class GenreArtist(val id: String, val name: String, val trackTitle: String, val trackRank: Int)

interface GenreRepository {
    suspend fun trendingArtists(genre: Genre): List<GenreArtist>
}

class AudiusGenreRepository internal constructor(private val transport: CatalogTransport) : GenreRepository {
    constructor() : this(CatalogHttp())

    override suspend fun trendingArtists(genre: Genre): List<GenreArtist> {
        val url = "https://api.audius.co/v1/tracks/trending".toHttpUrl().newBuilder()
            .addQueryParameter("genre", genre.apiValue)
            .addQueryParameter("time", "week")
            .addQueryParameter("limit", "30")
            .addQueryParameter("app_name", "LocalTracklistPlus")
            .build()
        return parseTrendingArtists(transport.json(url), genre)
    }
}

internal fun parseTrendingArtists(json: String, genre: Genre): List<GenreArtist> {
    val tracks = JSONObject(json).getJSONArray("data")
    val artists = linkedMapOf<String, GenreArtist>()
    for (index in 0 until minOf(tracks.length(), 30)) {
        val track = tracks.optJSONObject(index) ?: continue
        if (!track.optString("genre").equals(genre.apiValue, ignoreCase = true)) continue
        val user = track.optJSONObject("user") ?: continue
        val id = user.optString("id", "")
        val name = user.optString("name", "").trim()
        val title = track.optString("title", "").trim()
        if (!Regex("[A-Za-z0-9]{1,32}").matches(id) || name.isBlank() || title.isBlank() ||
            user.opt("is_available") == false || user.opt("is_deactivated") == true
        ) continue
        artists.putIfAbsent(id, GenreArtist(id, name.take(200), title.take(200), index + 1))
    }
    return artists.values.toList()
}
