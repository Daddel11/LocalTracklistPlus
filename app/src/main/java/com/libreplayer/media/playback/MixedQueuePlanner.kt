package com.libreplayer.media.playback

import com.libreplayer.streaming.ResolvedStream
import com.libreplayer.streaming.StreamingRepository
import com.libreplayer.streaming.canonicalStreamingPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal data class PlannedMixedEntry(val entry: MixedQueueEntry, val stream: ResolvedStream? = null)

internal sealed interface MixedQueuePlan {
    data class Ready(val entries: List<PlannedMixedEntry>) : MixedQueuePlan
    data class Failed(val index: Int) : MixedQueuePlan
}

internal suspend fun planMixedQueue(
    entries: List<MixedQueueEntry>,
    repository: StreamingRepository,
): MixedQueuePlan = coroutineScope {
    val permits = Semaphore(3)
    val planned = entries.map { entry ->
        async {
            when (entry) {
                is MixedQueueEntry.Local -> PlannedMixedEntry(entry)
                is MixedQueueEntry.Stream -> {
                    val track = entry.track
                    val identity = canonicalStreamingPage(track.provider, track.pageUrl)
                    val valid = track.title.isNotBlank() && identity != null && identity.first == track.id && identity.second == track.pageUrl
                    val resolved = if (!valid) null else permits.withPermit {
                        try {
                            withTimeoutOrNull(20_000L) { repository.resolve(track) }
                                ?.takeIf { isSafeStreamingUrl(it.url) && it.mimeType.isNotBlank() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                    }
                    resolved?.let { PlannedMixedEntry(entry, it) }
                }
            }
        }
    }.awaitAll()
    val failed = planned.indexOfFirst { it == null }
    if (failed >= 0) MixedQueuePlan.Failed(failed)
    else MixedQueuePlan.Ready(planned.filterNotNull())
}
