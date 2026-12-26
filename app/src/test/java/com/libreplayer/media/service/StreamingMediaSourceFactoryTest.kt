package com.libreplayer.media.service

import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.MediaSource
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class StreamingMediaSourceFactoryTest {
    @Test
    fun `each playlist item selects its own source factory`() {
        val localFactory = mockk<MediaSource.Factory>()
        val streamFactory = mockk<MediaSource.Factory>()
        val local = MediaItem.Builder().setMediaId("media:1").build()
        val stream = MediaItem.Builder().setMediaId("streaming:YOUTUBE:abcdefghijk").build()
        val localSource = mockk<MediaSource>()
        val streamSource = mockk<MediaSource>()
        every { localFactory.createMediaSource(local) } returns localSource
        every { streamFactory.createMediaSource(stream) } returns streamSource
        val factory = StreamingMediaSourceFactory(localFactory, streamFactory)

        assertThat(factory.createMediaSource(local)).isSameInstanceAs(localSource)
        assertThat(factory.createMediaSource(stream)).isSameInstanceAs(streamSource)
        assertThat(factory.createMediaSource(local)).isSameInstanceAs(localSource)
        verify(exactly = 2) { localFactory.createMediaSource(local) }
        verify(exactly = 1) { streamFactory.createMediaSource(stream) }
    }

    @Test
    fun `supported types include both source factories`() {
        val localFactory = mockk<MediaSource.Factory>()
        val streamFactory = mockk<MediaSource.Factory>()
        every { localFactory.supportedTypes } returns intArrayOf(1, 2)
        every { streamFactory.supportedTypes } returns intArrayOf(2, 3)
        assertThat(StreamingMediaSourceFactory(localFactory, streamFactory).supportedTypes.asList())
            .containsExactly(1, 2, 3).inOrder()
    }
}
