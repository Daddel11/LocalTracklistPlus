package com.libreplayer.media.playback

import com.google.common.truth.Truth.assertThat
import androidx.media3.common.Player
import com.libreplayer.data.repository.Song
import com.libreplayer.streaming.ResolvedStream
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingRepository
import com.libreplayer.streaming.StreamingTrack
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MixedQueuePlannerTest {
    @Test
    fun `natural item transition does not invalidate a pending plan`() {
        assertThat(isMixedPlanUserAction(discontinuityReason = Player.DISCONTINUITY_REASON_AUTO_TRANSITION)).isFalse()
        assertThat(isMixedPlanUserAction(discontinuityReason = Player.DISCONTINUITY_REASON_SEEK)).isTrue()
        assertThat(isMixedPlanUserAction(playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)).isTrue()
        assertThat(isMixedPlanUserAction(playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)).isFalse()
        assertThat(canApplyMixedPlan(4L, 4L, sameController = true, samePlaylist = true)).isTrue()
        assertThat(canApplyMixedPlan(4L, 5L, sameController = true, samePlaylist = true)).isFalse()
        assertThat(canApplyMixedPlan(4L, 4L, sameController = false, samePlaylist = true)).isFalse()
        assertThat(canApplyMixedPlan(4L, 4L, sameController = true, samePlaylist = false)).isFalse()
    }

    @Test
    fun `fresh playback errors take priority over failed queue request`() {
        assertThat(preferredPlaybackError("playback failed", null, null, "queue failed")).isEqualTo("playback failed")
        assertThat(preferredPlaybackError(null, "player failed", null, "queue failed")).isEqualTo("player failed")
        assertThat(preferredPlaybackError(null, null, "stream unresolved", "queue failed")).isEqualTo("stream unresolved")
        assertThat(preferredPlaybackError(null, null, null, "queue failed")).isEqualTo("queue failed")
    }

    private fun track(last: Int) = StreamingTrack(
        StreamingProvider.YOUTUBE, "abcdefghij$last", "Track $last", "Artist",
        "https://www.youtube.com/watch?v=abcdefghij$last", 60_000L,
    )

    @Test
    fun `preserves local stream and duplicate order despite resolution order`() = runTest {
        val repository = mockk<StreamingRepository>()
        val first = CompletableDeferred<ResolvedStream>()
        val second = CompletableDeferred<ResolvedStream>()
        coEvery { repository.resolve(track(1)) } coAnswers { first.await() }
        coEvery { repository.resolve(track(2)) } coAnswers { second.await() }
        val local = MixedQueueEntry.Local(mockk<Song>())
        val entries = listOf(local, MixedQueueEntry.Stream(track(1)), local, MixedQueueEntry.Stream(track(2)))
        val job = async { planMixedQueue(entries, repository) }
        runCurrent()
        second.complete(ResolvedStream("https://cdn.example.com/2", "audio/mpeg"))
        first.complete(ResolvedStream("https://cdn.example.com/1", "audio/mpeg"))
        val result = job.await() as MixedQueuePlan.Ready
        assertThat(result.entries.map { it.entry }).containsExactlyElementsIn(entries).inOrder()
        assertThat(result.entries.map { it.stream?.url }).containsExactly(null, "https://cdn.example.com/1", null, "https://cdn.example.com/2").inOrder()
    }

    @Test
    fun `failure reports original position and never returns partial plan`() = runTest {
        val repository = mockk<StreamingRepository>()
        coEvery { repository.resolve(track(1)) } throws IOException("unavailable")
        val entries = listOf(MixedQueueEntry.Local(mockk()), MixedQueueEntry.Stream(track(1)))
        assertThat(planMixedQueue(entries, repository)).isEqualTo(MixedQueuePlan.Failed(1))
    }

    @Test
    fun `rejects noncanonical identities and unsafe resolved urls`() = runTest {
        val repository = mockk<StreamingRepository>()
        val invalid = track(1).copy(id = "other")
        assertThat(planMixedQueue(listOf(MixedQueueEntry.Stream(invalid)), repository)).isEqualTo(MixedQueuePlan.Failed(0))
        coVerify(exactly = 0) { repository.resolve(any()) }
        coEvery { repository.resolve(track(1)) } returns ResolvedStream("http://127.0.0.1/audio", "audio/mpeg")
        assertThat(planMixedQueue(listOf(MixedQueueEntry.Stream(track(1))), repository)).isEqualTo(MixedQueuePlan.Failed(0))
    }

    @Test
    fun `resolution is bounded and cancelling stops all active requests`() = runTest {
        val repository = mockk<StreamingRepository>()
        val waiting = CompletableDeferred<ResolvedStream>()
        var active = 0
        var peak = 0
        coEvery { repository.resolve(any()) } coAnswers {
            active++
            peak = maxOf(peak, active)
            try { waiting.await() } finally { active-- }
        }
        val entries = (0..5).map { MixedQueueEntry.Stream(track(it)) }
        val job = async { planMixedQueue(entries, repository) }
        runCurrent()
        assertThat(active).isEqualTo(3)
        assertThat(peak).isEqualTo(3)
        job.cancelAndJoin()
        assertThat(active).isEqualTo(0)
        coVerify(exactly = 3) { repository.resolve(any()) }
    }
}
