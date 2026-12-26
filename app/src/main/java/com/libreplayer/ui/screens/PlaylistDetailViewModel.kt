package com.libreplayer.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.libreplayer.data.repository.PlaylistSong
import com.libreplayer.media.playback.MixedQueueEntry
import com.libreplayer.streaming.StreamingTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class StreamingPlaylistEntry(val entryId: String, val position: Int, val track: StreamingTrack)

internal sealed interface PlaylistDetailEntry {
    val position: Int
    val entryId: String
    data class Local(val value: PlaylistSong) : PlaylistDetailEntry {
        override val position get() = value.position
        override val entryId get() = value.songId
    }
    data class Stream(val value: StreamingPlaylistEntry) : PlaylistDetailEntry {
        override val position get() = value.position
        override val entryId get() = value.entryId
    }
}

internal fun mixedPlaylistEntries(local: List<PlaylistSong>, streaming: List<StreamingPlaylistEntry>): List<PlaylistDetailEntry> =
    (local.map { PlaylistDetailEntry.Local(it) } + streaming.map { PlaylistDetailEntry.Stream(it) }).sortedBy { it.position }

internal fun playlistQueue(entries: List<PlaylistDetailEntry>): List<MixedQueueEntry> = entries.map {
    when (it) {
        is PlaylistDetailEntry.Local -> MixedQueueEntry.Local(it.value.song)
        is PlaylistDetailEntry.Stream -> MixedQueueEntry.Stream(it.value.track)
    }
}

internal fun playlistMoveIndices(entries: List<PlaylistDetailEntry>, rawIds: List<String>, index: Int, direction: Int): Pair<Int, Int>? {
    if (direction != -1 && direction != 1) return null
    val from = entries.getOrNull(index) ?: return null
    val to = entries.getOrNull(index + direction) ?: return null
    val fromIndex = rawIds.indexOf(from.entryId)
    val toIndex = rawIds.indexOf(to.entryId)
    return if (fromIndex >= 0 && toIndex >= 0) fromIndex to toIndex else null
}

class PlaylistDetailViewModel : ViewModel() {
    private val mutableMessage = MutableStateFlow<String?>(null)
    val message = mutableMessage.asStateFlow()
    fun move(playlistId: Long, fromIndex: Int, toIndex: Int, moveEntry: suspend (Long, Int, Int) -> Unit) {
        viewModelScope.launch {
            mutableMessage.value = null
            try {
                moveEntry(playlistId, fromIndex, toIndex)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableMessage.value = "Could not reorder this playlist. Please try again."
            }
        }
    }
}
