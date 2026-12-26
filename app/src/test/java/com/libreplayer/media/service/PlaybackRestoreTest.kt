package com.libreplayer.media.service

import com.google.common.truth.Truth.assertThat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.libreplayer.streaming.ResolvedStream
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingRepository
import com.libreplayer.streaming.StreamingTrack
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PlaybackRestoreTest {
    private val savedQueue = listOf("a", "b", "c", "d")
    private val stream = StreamingTrack(StreamingProvider.YOUTUBE, "abcdefghijk", "Track", "Artist", "https://www.youtube.com/watch?v=abcdefghijk", 60000L)

    @Test
    fun `restoring podcast does not prepare or start playback`() {
        val player = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("podcast:1:2").build()
        installPausedPodcast(player, item, 12345L)
        verify(exactly = 1) { player.setPlayWhenReady(false) }
        verify(exactly = 1) { player.setMediaItem(item, 12345L) }
        verify(exactly = 0) { player.prepare() }
        verify(exactly = 0) { player.play() }
    }

    @Test
    fun `restoring stream preserves position without preparing or autoplaying`() {
        val player = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("streaming:YOUTUBE:abcdefghijk").build()
        installStreamItem(player, item, 12345L, autoPlay = false)
        verify(exactly = 1) { player.setPlayWhenReady(false) }
        verify(exactly = 1) { player.setMediaItem(item, 12345L) }
        verify(exactly = 0) { player.prepare() }
        verify(exactly = 0) { player.play() }
    }

    @Test
    fun `explicit stream retry starts only the newly resolved item`() {
        val player = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("streaming:YOUTUBE:abcdefghijk").build()
        installStreamItem(player, item, 12345L, autoPlay = true)
        verify(exactly = 1) { player.setMediaItem(item, 12345L) }
        verify(exactly = 1) { player.prepare() }
        verify(exactly = 1) { player.play() }
    }

    @Test
    fun `mixed stream retry replaces only selected entry`() {
        val player = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("streaming:YOUTUBE:abcdefghijk").build()
        installMixedStreamItem(player, 2, item, 12345L, autoPlay = true)
        verify(exactly = 1) { player.replaceMediaItem(2, item) }
        verify(exactly = 1) { player.seekTo(2, 12345L) }
        verify(exactly = 0) { player.setMediaItem(any()) }
        verify(exactly = 0) { player.setMediaItems(any()) }
        verify(exactly = 1) { player.prepare() }
        verify(exactly = 1) { player.play() }
    }

    @Test
    fun `failed mixed stream resolution leaves queue paused`() {
        val player = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("streaming:YOUTUBE:abcdefghijk").build()
        installMixedStreamItem(player, 1, item, 0L, autoPlay = false)
        verify(exactly = 1) { player.replaceMediaItem(1, item) }
        verify(exactly = 0) { player.prepare() }
        verify(exactly = 0) { player.play() }
    }

    @Test
    fun `resolution returns fresh permitted URL and rejects failures and unsafe URLs`() = runTest {
        val repository = mockk<StreamingRepository>()
        coEvery { repository.resolve(stream) } returns ResolvedStream("https://cdn.example.com/fresh.m3u8", "application/x-mpegURL")
        assertThat(resolveFreshStream(repository, stream)?.url).isEqualTo("https://cdn.example.com/fresh.m3u8")
        coEvery { repository.resolve(stream) } returns ResolvedStream("http://127.0.0.1/stale", "audio/mpeg")
        assertThat(resolveFreshStream(repository, stream)).isNull()
        coEvery { repository.resolve(stream) } throws IOException("offline")
        assertThat(resolveFreshStream(repository, stream)).isNull()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `cancelling resolution cancels the repository request`() = runTest {
        val repository = mockk<StreamingRepository>()
        val waiting = CompletableDeferred<ResolvedStream>()
        var cancelled = false
        coEvery { repository.resolve(stream) } coAnswers {
            try { waiting.await() } finally { cancelled = true }
        }
        val job = async { resolveFreshStream(repository, stream) }
        runCurrent()
        job.cancelAndJoin()
        assertThat(cancelled).isTrue()
        assertThat(job.isCancelled).isTrue()
    }

    @Test
    fun `resolution timeout retains recoverable failure`() = runTest {
        val repository = mockk<StreamingRepository>()
        val waiting = CompletableDeferred<ResolvedStream>()
        var cancelled = false
        coEvery { repository.resolve(stream) } coAnswers {
            try { waiting.await() } finally { cancelled = true }
        }
        assertThat(resolveFreshStream(repository, stream)).isNull()
        assertThat(cancelled).isTrue()
    }

    @Test
    fun `resolution cannot replace a newer request or changed item`() {
        val original = MediaItem.Builder().setMediaId("streaming:YOUTUBE:first").build()
        val newer = MediaItem.Builder().setMediaId("streaming:YOUTUBE:second").build()
        assertThat(shouldApplyStreamResolution(3, 3, original, original)).isTrue()
        assertThat(shouldApplyStreamResolution(3, 4, original, original)).isFalse()
        assertThat(shouldApplyStreamResolution(3, 3, original, newer)).isFalse()
        assertThat(shouldApplyStreamResolution(3, 3, original, null)).isFalse()
    }

    @Test
    fun `missing item before current restores current by media id`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 2,
            restoredIds = listOf("a", "c", "d"),
            savedPositionMs = 12_345L,
        )

        assertThat(selection.index).isEqualTo(1)
        assertThat(selection.positionMs).isEqualTo(12_345L)
    }

    @Test
    fun `missing current item clamps and resets position`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 2,
            restoredIds = listOf("a", "b", "d"),
            savedPositionMs = 12_345L,
        )

        assertThat(selection.index).isEqualTo(2)
        assertThat(selection.positionMs).isEqualTo(0L)
    }

    @Test
    fun `missing item after current preserves index and position`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 2,
            restoredIds = listOf("a", "b", "c"),
            savedPositionMs = 12_345L,
        )

        assertThat(selection.index).isEqualTo(2)
        assertThat(selection.positionMs).isEqualTo(12_345L)
    }

    @Test
    fun `duplicate media ids restore the saved occurrence`() {
        val selection = restoredQueueSelection(
            queueIds = listOf("a", "b", "a"),
            savedCurrentIndex = 2,
            restoredIds = listOf("a", "b", "a"),
            savedPositionMs = 12_345L,
        )

        assertThat(selection.index).isEqualTo(2)
        assertThat(selection.positionMs).isEqualTo(12_345L)
    }

    @Test
    fun `no surviving items restores an empty selection`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 2,
            restoredIds = emptyList(),
            savedPositionMs = 12_345L,
        )

        assertThat(selection.index).isEqualTo(-1)
        assertThat(selection.positionMs).isEqualTo(0L)
    }

    @Test
    fun `restored position is never negative`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 1,
            restoredIds = savedQueue,
            savedPositionMs = -1L,
        )

        assertThat(selection.index).isEqualTo(1)
        assertThat(selection.positionMs).isEqualTo(0L)
    }

    @Test
    fun `restored position is bounded by known duration`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 1,
            restoredIds = savedQueue,
            restoredDurationsMs = listOf(60_000L, 90_000L, 60_000L, 60_000L),
            savedPositionMs = 120_000L,
        )

        assertThat(selection.index).isEqualTo(1)
        assertThat(selection.positionMs).isEqualTo(90_000L)
    }

    @Test
    fun `restored position just before known duration is preserved`() {
        val selection = restoredQueueSelection(
            queueIds = savedQueue,
            savedCurrentIndex = 1,
            restoredIds = savedQueue,
            restoredDurationsMs = listOf(60_000L, 90_000L, 60_000L, 60_000L),
            savedPositionMs = 89_999L,
        )

        assertThat(selection.index).isEqualTo(1)
        assertThat(selection.positionMs).isEqualTo(89_999L)
    }

    @Test
    fun `duplicate occurrence uses its own duration when restoring position`() {
        val selection = restoredQueueSelection(
            queueIds = listOf("a", "b", "a"),
            savedCurrentIndex = 2,
            restoredIds = listOf("a", "b", "a"),
            restoredDurationsMs = listOf(10_000L, 20_000L, 30_000L),
            savedPositionMs = 25_000L,
        )

        assertThat(selection.index).isEqualTo(2)
        assertThat(selection.positionMs).isEqualTo(25_000L)
    }
}
