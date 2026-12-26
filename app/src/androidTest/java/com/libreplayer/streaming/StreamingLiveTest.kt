package com.libreplayer.streaming

import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.libreplayer.app.LibrePlayerApplication
import com.libreplayer.app.MainActivity
import com.libreplayer.migration.SourceMigrationTestRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

@RunWith(AndroidJUnit4::class)
class StreamingLiveTest {
    private val activityRule = ActivityScenarioRule(MainActivity::class.java)

    @get:Rule
    val liveRule: TestRule = RuleChain.outerRule(TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue(
                    "Requires explicit liveStreaming=true",
                    InstrumentationRegistry.getArguments().getString("liveStreaming") == "true",
                )
                check(InstrumentationRegistry.getInstrumentation() is SourceMigrationTestRunner) {
                    "Live streaming requires SourceMigrationTestRunner for isolation"
                }
                base.evaluate()
            }
        }
    }).around(activityRule)

    @Test
    fun youtubeSearchResolveAndPlay() = exercise(StreamingProvider.YOUTUBE)

    @Test
    fun soundcloudSearchResolveAndPlay() = exercise(StreamingProvider.SOUNDCLOUD)

    private fun exercise(provider: StreamingProvider) = runBlocking(Dispatchers.IO) {
        lateinit var application: LibrePlayerApplication
        activityRule.scenario.onActivity { application = it.application as LibrePlayerApplication }
        val connection = application.appContainer.playbackConnection
        val repository = NewPipeStreamingRepository()
        val tracks = bounded(provider, "search") { repository.search(provider, "lofi music") }
        val track = tracks.firstOrNull()
            ?: throw AssertionError("$provider category=search_empty; no tracks returned")
        val resolved = bounded(provider, "resolve") { repository.resolve(track) }
        try {
            bounded(provider, "playback") {
                connection.playStream(track, resolved)
                val state = connection.uiState.first {
                    (it.isPlaying && it.currentStream == track) || it.errorMessage != null
                }
                if (!state.isPlaying || state.currentStream != track) {
                    throw AssertionError("$provider category=playback_error; player reported an error (details omitted)")
                }
            }
        } finally {
            withContext(Dispatchers.Main) {
                val state = connection.uiState.value
                if (state.currentStream == track && state.playWhenReady) connection.togglePlayPause()
            }
        }
    }

    private suspend fun <T> bounded(provider: StreamingProvider, phase: String, block: suspend () -> T): T = try {
        withTimeout(45_000L) { block() }
    } catch (_: TimeoutCancellationException) {
        throw AssertionError("$provider category=${phase}_timeout; exceeded 45 seconds")
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        val cause = error.javaClass.simpleName.takeIf { it.matches(Regex("[A-Za-z0-9_]{1,80}")) } ?: "Exception"
        throw AssertionError("$provider category=${phase}_failure; cause=$cause; details omitted")
    }
}
