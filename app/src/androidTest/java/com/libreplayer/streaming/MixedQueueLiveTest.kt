package com.libreplayer.streaming

import android.content.ComponentName
import android.net.Uri
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.libreplayer.app.LibrePlayerApplication
import com.libreplayer.app.MainActivity
import com.libreplayer.data.repository.Song
import com.libreplayer.data.repository.SongSourceType
import com.libreplayer.media.playback.MixedQueueEntry
import com.libreplayer.media.playback.PlaybackConnection
import com.libreplayer.media.service.PlaybackService
import com.libreplayer.migration.SourceMigrationTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

@RunWith(AndroidJUnit4::class)
class MixedQueueLiveTest {
    private val activityRule = ActivityScenarioRule(MainActivity::class.java)

    @get:Rule
    val liveRule: TestRule = RuleChain.outerRule(TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("Requires explicit liveMixed=true", InstrumentationRegistry.getArguments().getString("liveMixed") == "true")
                check(InstrumentationRegistry.getInstrumentation() is SourceMigrationTestRunner) {
                    "Mixed queue live test requires SourceMigrationTestRunner for isolation"
                }
                base.evaluate()
            }
        }
    }).around(activityRule)

    @Test
    fun localYoutubeLocalPlaybackAndNavigation() = runBlocking(Dispatchers.IO) {
        lateinit var application: LibrePlayerApplication
        activityRule.scenario.onActivity { application = it.application as LibrePlayerApplication }
        val connection = application.appContainer.playbackConnection
        var fixture: File? = null
        var controller: MediaController? = null
        try {
            val tracks = bounded("search") { NewPipeStreamingRepository().search(StreamingProvider.YOUTUBE, "lofi music") }
            val track = tracks.firstOrNull() ?: throw AssertionError("category=search_empty; no tracks returned")
            val wav = File.createTempFile("mixed-live-fixture-", ".wav", application.filesDir)
            fixture = wav
            val dataSize = 180 * 8_000 * 2
            val bytes = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + dataSize)
                .put("WAVE".toByteArray(Charsets.US_ASCII))
                .put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
                .putShort(1.toShort()).putShort(1.toShort())
                .putInt(8_000).putInt(16_000).putShort(2.toShort()).putShort(16.toShort())
                .put("data".toByteArray(Charsets.US_ASCII)).putInt(dataSize).array()
            wav.writeBytes(bytes)
            val song = Song(
                id = "document:mixed-live-fixture", sourceType = SongSourceType.DOCUMENT,
                contentUri = Uri.fromFile(wav).toString(), title = "Silent mixed queue fixture",
                artist = null, album = null, durationMs = 180_000L, trackNumber = null,
                discNumber = null, year = null, dateAddedEpochSeconds = 0L,
                dateModifiedEpochSeconds = 0L, displayName = wav.name, relativePath = null,
                mimeType = "audio/wav", artworkUri = null, isFavorite = false,
            )
            val future = withContext(Dispatchers.Main) {
                MediaController.Builder(application, SessionToken(application, ComponentName(application, PlaybackService::class.java))).buildAsync()
            }
            try {
                controller = bounded("controller") { future.get(45, TimeUnit.SECONDS) }
            } catch (error: Throwable) {
                future.cancel(true)
                throw error
            }
            val observer = requireNotNull(controller)
            val expectedIds = listOf(song.id, "streaming:${track.provider.name}:${Uri.encode(track.id)}", song.id)

            bounded("start_local") {
                connection.playMixedQueue(listOf(MixedQueueEntry.Local(song), MixedQueueEntry.Stream(track), MixedQueueEntry.Local(song)), 0)
                awaitPlaying(connection, 0, song.id, null)
                assertTimeline(observer, expectedIds)
            }
            bounded("next_stream") {
                withContext(Dispatchers.Main) { connection.skipNext() }
                awaitPlaying(connection, 1, null, track)
                assertTimeline(observer, expectedIds)
            }
            bounded("next_local") {
                withContext(Dispatchers.Main) { connection.skipNext() }
                awaitPlaying(connection, 2, song.id, null)
                assertTimeline(observer, expectedIds)
            }
            bounded("previous_stream") {
                withContext(Dispatchers.Main) {
                    connection.seekTo(0L)
                    connection.skipPrevious()
                }
                awaitPlaying(connection, 1, null, track)
                assertTimeline(observer, expectedIds)
            }
        } finally {
            try {
                bounded("cleanup_pause") {
                    withContext(Dispatchers.Main) {
                        if (connection.uiState.value.playWhenReady) connection.togglePlayPause()
                    }
                    connection.uiState.first { !it.playWhenReady && !it.isPlaying }
                }
            } finally {
                try {
                    withContext(Dispatchers.Main) { controller?.release() }
                } finally {
                    fixture?.let { assertTrue("Could not delete test WAV", !it.exists() || it.delete()) }
                }
            }
        }
    }

    private suspend fun awaitPlaying(connection: PlaybackConnection, index: Int, songId: String?, track: StreamingTrack?) {
        val state = connection.uiState.first {
            it.errorMessage != null || (it.isPlaying && it.isMixedQueue && it.currentIndex == index &&
                it.currentSong?.id == songId && it.currentStream == track)
        }
        if (state.errorMessage != null) throw AssertionError("category=playback_error; details omitted")
    }

    private suspend fun assertTimeline(controller: MediaController, expectedIds: List<String>) {
        while (true) {
            val matches = withContext(Dispatchers.Main) {
                List(controller.mediaItemCount) { controller.getMediaItemAt(it).mediaId } == expectedIds
            }
            if (matches) return
            delay(100L)
        }
    }

    private suspend fun <T> bounded(phase: String, block: suspend () -> T): T = try {
        withTimeout(45_000L) { block() }
    } catch (_: TimeoutCancellationException) {
        throw AssertionError("category=${phase}_timeout; exceeded 45 seconds")
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        val cause = error.javaClass.simpleName.takeIf { it.matches(Regex("[A-Za-z0-9_]{1,80}")) } ?: "Exception"
        throw AssertionError("category=${phase}_failure; cause=$cause; details omitted")
    }
}
