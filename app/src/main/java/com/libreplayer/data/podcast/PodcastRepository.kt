package com.libreplayer.data.podcast

import com.libreplayer.data.radio.RadioDns
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.json.JSONObject

data class Podcast(val id: Long, val title: String, val author: String, val artworkUrl: String? = null)

data class PodcastEpisode(
    val id: Long,
    val podcastId: Long,
    val podcastTitle: String,
    val title: String,
    val streamUrl: String,
    val releaseDate: String,
    val durationMillis: Long?,
) {
    val isPlayable: Boolean get() = PodcastStreamPolicy.isAllowed(streamUrl)
}

interface PodcastRepository {
    suspend fun search(query: String): List<Podcast>
    suspend fun episodes(podcast: Podcast): List<PodcastEpisode>
}

data class PodcastLookup(val episodes: List<PodcastEpisode>, val artworkUrl: String?)

interface PodcastLookupRepository {
    suspend fun lookup(podcast: Podcast): PodcastLookup
}

class ApplePodcastRepository : PodcastRepository, PodcastLookupRepository {
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(RadioDns())
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun search(query: String): List<Podcast> {
        val term = query.trim().take(200)
        if (term.isEmpty()) return emptyList()
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", term).addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast").addQueryParameter("limit", "50").build()
        val raw = fetch(url.toString())
        return withContext(Dispatchers.Default) { PodcastJson.search(raw) }
    }

    override suspend fun episodes(podcast: Podcast): List<PodcastEpisode> = lookup(podcast).episodes

    override suspend fun lookup(podcast: Podcast): PodcastLookup {
        require(podcast.id > 0)
        val url = "https://itunes.apple.com/lookup".toHttpUrl().newBuilder()
            .addQueryParameter("id", podcast.id.toString()).addQueryParameter("entity", "podcastEpisode")
            .addQueryParameter("limit", "50").build()
        val raw = fetch(url.toString())
        return withContext(Dispatchers.Default) { PodcastJson.lookup(raw, podcast) }
    }

    private suspend fun fetch(url: String): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "LocalTracklistPlus/1.1").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val text = response.use {
                        if (!it.isSuccessful) throw IOException("Podcast API HTTP ${it.code}")
                        val type = it.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                        if (type !in setOf("application/json", "text/javascript")) throw IOException("Unexpected podcast response")
                        val body = it.body ?: throw IOException("Empty podcast response")
                        if (body.contentLength() > MAX_BYTES) throw IOException("Podcast response too large")
                        val buffer = Buffer()
                        while (true) {
                            val count = body.source().read(buffer, minOf(8192L, MAX_BYTES + 1 - buffer.size))
                            if (count == -1L) break
                            if (buffer.size > MAX_BYTES) throw IOException("Podcast response too large")
                        }
                        buffer.readUtf8()
                    }
                    if (continuation.isActive) continuation.resume(text)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }

    private companion object { const val MAX_BYTES = 4L * 1024 * 1024 }
}

internal object PodcastJson {
    private fun artwork(item: JSONObject): String? =
        listOf("artworkUrl600", "artworkUrl100").firstNotNullOfOrNull { key ->
            (item.opt(key) as? String)?.takeIf { it.isNotBlank() && it.length <= 4096 }
        }

    fun search(raw: String): List<Podcast> {
        val results = JSONObject(raw).getJSONArray("results")
        return (0 until minOf(results.length(), 50)).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optLong("collectionId")
            val title = item.optString("collectionName").trim()
            if (item.optString("kind") != "podcast" || id <= 0 || title.isEmpty()) null
            else Podcast(id, title.take(500), item.optString("artistName").take(500), artwork(item))
        }.distinctBy { it.id }
    }

    fun lookup(raw: String, podcast: Podcast): PodcastLookup {
        val results = JSONObject(raw).getJSONArray("results")
        val artworkUrl = (0 until minOf(results.length(), 51)).firstNotNullOfOrNull { index ->
            val item = results.optJSONObject(index) ?: return@firstNotNullOfOrNull null
            if (item.optString("kind") == "podcast" && item.optLong("collectionId") == podcast.id) artwork(item) else null
        }
        val episodes = (0 until minOf(results.length(), 51)).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optLong("trackId")
            val title = item.optString("trackName").trim()
            if (item.optString("kind") != "podcast-episode" || item.optLong("collectionId") != podcast.id || id <= 0 || title.isEmpty()) {
                null
            } else PodcastEpisode(id, podcast.id, podcast.title, title.take(500),
                item.optString("episodeUrl").take(4096), item.optString("releaseDate").take(40),
                item.optLong("trackTimeMillis").takeIf { it > 0 })
        }.distinctBy { it.id }.take(50)
        return PodcastLookup(episodes, artworkUrl)
    }
}
