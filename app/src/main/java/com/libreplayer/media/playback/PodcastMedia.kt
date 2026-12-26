package com.libreplayer.media.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.data.radio.RadioUrlPolicy
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingTrack
import com.libreplayer.streaming.ResolvedStream
import org.json.JSONObject

internal const val PODCAST_SCHEME = "podcast-https"
private const val PODCAST_DESCRIPTOR = "com.libreplayer.podcast.descriptor"

internal fun isPodcastMediaId(id: String?): Boolean = id?.startsWith("podcast:") == true
internal fun isStreamingMediaId(id: String?): Boolean = id?.startsWith("streaming:") == true
internal fun isRemoteMediaId(id: String?): Boolean = isRadioMediaId(id) || isPodcastMediaId(id) || isStreamingMediaId(id)

private const val STREAM_DESCRIPTOR = "com.libreplayer.streaming.descriptor"
private const val STREAM_UNRESOLVED = "com.libreplayer.streaming.unresolved"
private const val STREAM_RESTORED = "com.libreplayer.streaming.restored"
private const val MIXED_QUEUE = "com.libreplayer.mixed.queue"

internal fun MediaItem.asMixedQueueItem(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putBoolean(MIXED_QUEUE, true) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

internal fun MediaItem.isMixedQueueItem(): Boolean = mediaMetadata.extras?.getBoolean(MIXED_QUEUE) == true

internal fun StreamingTrack.streamingMediaId(): String = "streaming:${provider.name}:${android.net.Uri.encode(id)}"

internal fun StreamingTrack.toStreamingMediaItem(stream: ResolvedStream): MediaItem = MediaItem.Builder()
    .setMediaId(streamingMediaId())
    .setUri(stream.url)
    .setMimeType(stream.mimeType.takeIf { it.isNotBlank() })
    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setIsPlayable(true)
        .setExtras(Bundle().apply { putString(STREAM_DESCRIPTOR, encodeStreamingTrack(this@toStreamingMediaItem)) }).build())
    .build()

internal fun MediaItem.streamingTrack(): StreamingTrack? =
    decodeStreamingTrack(mediaMetadata.extras?.getString(STREAM_DESCRIPTOR))?.takeIf { it.streamingMediaId() == mediaId }

internal fun StreamingTrack.toUnresolvedStreamingMediaItem(): MediaItem {
    val item = toStreamingMediaItem(ResolvedStream("stream-unresolved://pending", ""))
    val extras = Bundle(item.mediaMetadata.extras ?: Bundle()).apply { putBoolean(STREAM_UNRESOLVED, true) }
    return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

internal fun MediaItem.isUnresolvedStream(): Boolean =
    isStreamingMediaId(mediaId) && mediaMetadata.extras?.getBoolean(STREAM_UNRESOLVED) == true

internal fun MediaItem.asRestoredStream(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putBoolean(STREAM_RESTORED, true) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

internal fun MediaItem.requiresStreamResolution(): Boolean = isUnresolvedStream() ||
    (isStreamingMediaId(mediaId) && mediaMetadata.extras?.getBoolean(STREAM_RESTORED) == true)

internal fun encodeStreamingTrack(track: StreamingTrack): String = JSONObject().apply {
    put("provider", track.provider.name)
    put("id", track.id)
    put("title", track.title)
    put("artist", track.artist)
    put("pageUrl", track.pageUrl)
    track.durationMs?.let { put("durationMs", it) }
}.toString()

internal fun decodeStreamingTrack(raw: String?): StreamingTrack? = runCatching {
    if (raw.isNullOrBlank()) return null
    val json = JSONObject(raw)
    StreamingTrack(StreamingProvider.valueOf(json.getString("provider")), json.getString("id"),
        json.getString("title"), json.getString("artist"), json.getString("pageUrl"),
        if (json.has("durationMs")) json.getLong("durationMs").takeIf { it > 0 } else null)
        .takeIf { it.id.isNotBlank() && it.title.isNotBlank() && isSafeStreamingUrl(it.pageUrl) }
}.getOrNull()

internal fun isSafeStreamingUrl(url: String): Boolean = runCatching {
    RadioUrlPolicy.requireHttpsUrl(url)
    true
}.getOrDefault(false)

internal fun PodcastEpisode.toPodcastMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId("podcast:$podcastId:$id")
    .setUri(streamUrl.replaceFirst("https://", "$PODCAST_SCHEME://", ignoreCase = true))
    .setMediaMetadata(MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(podcastTitle)
        .setAlbumTitle(podcastTitle)
        .setIsPlayable(true)
        .setExtras(Bundle().apply { putString(PODCAST_DESCRIPTOR, encodePodcastEpisode(this@toPodcastMediaItem)) })
        .build())
    .build()

internal fun MediaItem.podcastEpisode(): PodcastEpisode? =
    decodePodcastEpisode(mediaMetadata.extras?.getString(PODCAST_DESCRIPTOR))
        ?.takeIf { mediaId == "podcast:${it.podcastId}:${it.id}" }

internal fun encodePodcastEpisode(episode: PodcastEpisode): String = JSONObject().apply {
    put("id", episode.id)
    put("podcastId", episode.podcastId)
    put("podcastTitle", episode.podcastTitle)
    put("title", episode.title)
    put("streamUrl", episode.streamUrl)
    put("releaseDate", episode.releaseDate)
    episode.durationMillis?.let { put("durationMillis", it) }
}.toString()

internal fun decodePodcastEpisode(raw: String?): PodcastEpisode? = runCatching {
    if (raw.isNullOrBlank()) return null
    val json = JSONObject(raw)
    PodcastEpisode(json.getLong("id"), json.getLong("podcastId"), json.getString("podcastTitle"),
        json.getString("title"), json.getString("streamUrl"), json.optString("releaseDate"),
        if (json.has("durationMillis")) json.getLong("durationMillis").takeIf { it > 0 } else null)
        .takeIf { it.id > 0 && it.podcastId > 0 && it.title.isNotBlank() && it.isPlayable }
}.getOrNull()
