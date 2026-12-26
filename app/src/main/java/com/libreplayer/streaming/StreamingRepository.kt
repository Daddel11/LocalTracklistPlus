package com.libreplayer.streaming

enum class StreamingProvider { YOUTUBE, SOUNDCLOUD }

data class StreamingTrack(
    val provider: StreamingProvider,
    val id: String,
    val title: String,
    val artist: String,
    val pageUrl: String,
    val durationMs: Long?,
)

data class ResolvedStream(val url: String, val mimeType: String)

interface StreamingRepository {
    suspend fun search(provider: StreamingProvider, query: String): List<StreamingTrack>
    suspend fun resolve(track: StreamingTrack): ResolvedStream
}
