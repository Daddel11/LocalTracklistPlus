package com.libreplayer.streaming

import com.libreplayer.data.radio.RadioUrlPolicy
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class NewPipeStreamingRepository : StreamingRepository {
    override suspend fun search(provider: StreamingProvider, query: String): List<StreamingTrack> {
        val text = query.trim()
        require(text.length <= 512) { "Search query too long" }
        if (text.isEmpty()) return emptyList()
        return extract {
            val service = when (provider) {
                StreamingProvider.YOUTUBE -> ServiceList.YouTube
                StreamingProvider.SOUNDCLOUD -> ServiceList.SoundCloud
            }
            val extractor = service.getSearchExtractor(text)
            extractor.fetchPage()
            SearchInfo.getInfo(extractor).relatedItems.asSequence()
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { mapStreamingItem(provider, it) }
                .distinctBy { it.id }.take(50).toList()
        }
    }

    override suspend fun resolve(track: StreamingTrack): ResolvedStream = extract {
        val identity = canonicalStreamingPage(track.provider, track.pageUrl)
            ?: throw IOException("Invalid track page")
        if (track.id != identity.first || track.pageUrl != identity.second) throw IOException("Track identity mismatch")
        val service = when (track.provider) {
            StreamingProvider.YOUTUBE -> ServiceList.YouTube
            StreamingProvider.SOUNDCLOUD -> ServiceList.SoundCloud
        }
        val info = StreamInfo.getInfo(service, identity.second)
        selectAudio(info.audioStreams, info.hlsUrl, info.dashMpdUrl)
            ?: throw IOException("No supported audio stream")
    }

    private suspend fun <T> extract(block: () -> T): T = suspendCancellableCoroutine { continuation ->
        val calls = ExtractionCalls()
        val worker = CoroutineScope(Dispatchers.IO).launch(extractionCalls.asContextElement(calls)) {
            try {
                initialized
                continuation.resumeWith(Result.success(block()))
            } catch (error: Exception) {
                continuation.resumeWith(Result.failure(error))
            }
        }
        continuation.invokeOnCancellation {
            calls.cancel()
            worker.cancel()
        }
    }

    private companion object {
        val initialized: Unit by lazy { NewPipe.init(NewPipeMetadataDownloader()) }
    }
}

internal fun canonicalStreamingPage(provider: StreamingProvider, value: String): Pair<String, String>? {
    val url = try { RadioUrlPolicy.requireHttpsUrl(value) } catch (_: IOException) { return null }
    if (url.port != 443) return null
    return when (provider) {
        StreamingProvider.YOUTUBE -> {
            if (url.host !in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")) return null
            val id = when {
                url.host == "youtu.be" && url.pathSegments.size == 1 -> url.pathSegments[0]
                url.encodedPath == "/watch" -> url.queryParameterValues("v").singleOrNull()
                url.pathSegments.size == 2 && url.pathSegments[0] in setOf("shorts", "live") -> url.pathSegments[1]
                else -> null
            } ?: return null
            if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return null
            id to "https://www.youtube.com/watch?v=$id"
        }
        StreamingProvider.SOUNDCLOUD -> {
            if (url.host !in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")) return null
            val parts = url.pathSegments
            if (parts.size != 2 || parts.any { !it.matches(Regex("[A-Za-z0-9_-]{1,100}")) } || parts[0].lowercase() in setOf("discover", "search", "you", "stream", "charts")) return null
            val id = parts.joinToString("/")
            id to "https://soundcloud.com/$id"
        }
    }
}

internal fun mapStreamingItem(provider: StreamingProvider, item: StreamInfoItem): StreamingTrack? {
    val (id, page) = canonicalStreamingPage(provider, item.url ?: return null) ?: return null
    val title = item.name?.trim().orEmpty()
    if (title.isEmpty()) return null
    val duration = item.duration.takeIf { it >= 0 && it <= Long.MAX_VALUE / 1000 }?.times(1000)
    return StreamingTrack(provider, id, title, item.uploaderName?.trim().orEmpty(), page, duration)
}

internal fun selectAudio(streams: List<AudioStream>, hls: String?, dash: String?): ResolvedStream? {
    fun candidate(url: String?, mime: String?): ResolvedStream? {
        if (url.isNullOrBlank() || mime.isNullOrBlank()) return null
        return try {
            RadioUrlPolicy.requireHttpsUrl(url)
            ResolvedStream(url, mime)
        } catch (_: IOException) { null }
    }
    streams.sortedByDescending { it.averageBitrate }.forEach { stream ->
        val selected = when (stream.deliveryMethod) {
            DeliveryMethod.PROGRESSIVE_HTTP -> if (stream.isUrl) candidate(stream.content, stream.format?.mimeType) else null
            DeliveryMethod.HLS -> candidate(if (stream.isUrl) stream.content else stream.manifestUrl, "application/x-mpegURL")
            DeliveryMethod.DASH -> candidate(stream.manifestUrl, "application/dash+xml")
            else -> null
        }
        if (selected != null) return selected
    }
    return candidate(hls, "application/x-mpegURL") ?: candidate(dash, "application/dash+xml")
}
