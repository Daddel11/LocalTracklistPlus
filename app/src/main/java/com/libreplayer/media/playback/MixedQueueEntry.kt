package com.libreplayer.media.playback

import com.libreplayer.data.repository.Song
import com.libreplayer.streaming.StreamingTrack

sealed interface MixedQueueEntry {
    data class Local(val song: Song) : MixedQueueEntry
    data class Stream(val track: StreamingTrack) : MixedQueueEntry
}
