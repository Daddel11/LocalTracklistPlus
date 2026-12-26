package com.libreplayer.media.playback

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.libreplayer.data.radio.RadioStation
import com.libreplayer.data.podcast.PodcastEpisode
import com.libreplayer.streaming.StreamingProvider
import com.libreplayer.streaming.StreamingTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RadioSnapshotStoreTest {
    @Test
    fun `preparing mixed queue prevents old local autoplay without changing queue`() = runTest {
        val store = PlaybackSnapshotStore(MemoryStore(mutablePreferencesOf()))
        val local = PlaybackSnapshot(queueIds = listOf("a", "b"), currentIndex = 1, positionMs = 321L,
            repeatMode = 2, shuffleEnabled = true, playWhenReady = true)
        store.save(local)
        store.preventLocalAutoplay()
        assertThat(store.snapshot.first()).isEqualTo(local.copy(playWhenReady = false))
    }

    @Test
    fun `new explicit local playback may save autoplay after mixed protection`() = runTest {
        val store = PlaybackSnapshotStore(MemoryStore(mutablePreferencesOf()))
        store.save(PlaybackSnapshot(queueIds = listOf("old"), currentIndex = 0, playWhenReady = true))
        store.preventLocalAutoplay()
        val newer = PlaybackSnapshot(queueIds = listOf("new"), currentIndex = 0, playWhenReady = true)
        store.save(newer)
        assertThat(store.snapshot.first()).isEqualTo(newer)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `new playback save wins when pause write was already in flight`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val mutex = Mutex()
        var blockNext = false
        val dataStore = object : DataStore<Preferences> {
            override val data = MutableStateFlow<Preferences>(mutablePreferencesOf())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = mutex.withLock {
                if (blockNext) {
                    blockNext = false
                    entered.complete(Unit)
                    release.await()
                }
                transform(data.value).also { data.value = it }
            }
        }
        val store = PlaybackSnapshotStore(dataStore)
        store.save(PlaybackSnapshot(queueIds = listOf("old"), currentIndex = 0, playWhenReady = true))
        blockNext = true
        val pause = async { store.preventLocalAutoplay() }
        runCurrent()
        entered.await()
        val newer = PlaybackSnapshot(queueIds = listOf("new"), currentIndex = 0, playWhenReady = true)
        val save = async { store.save(newer) }
        runCurrent()
        release.complete(Unit)
        pause.await()
        save.await()
        assertThat(store.snapshot.first()).isEqualTo(newer)
    }

    @Test
    fun `stream snapshot stores canonical metadata and leaves local queue intact`() = runTest {
        val dataStore = MemoryStore(mutablePreferencesOf())
        val store = PlaybackSnapshotStore(dataStore)
        val track = StreamingTrack(StreamingProvider.YOUTUBE, "video-1", "Track", "Artist", "https://youtube.com/watch?v=video-1", 123000L)
        store.save(PlaybackSnapshot(queueIds = listOf("media:1"), currentIndex = 0, positionMs = 42))
        store.save(PlaybackSnapshot(activeSource = PlaybackSource.STREAMING, currentStream = track, streamPositionMs = 9000))
        val restored = store.snapshot.first()
        assertThat(restored.currentStream).isEqualTo(track)
        assertThat(restored.streamPositionMs).isEqualTo(9000L)
        assertThat(restored.queueIds).containsExactly("media:1")
        assertThat(dataStore.data.value.asMap().values.joinToString()).doesNotContain("expiring")
        assertThat(isRemoteMediaId("streaming:YOUTUBE:video-1")).isTrue()
        assertThat(isRadioMediaId("streaming:YOUTUBE:video-1")).isFalse()
        assertThat(isPodcastMediaId("streaming:YOUTUBE:video-1")).isFalse()
    }

    @Test
    fun `stream descriptor rejects invalid provider and private URLs`() {
        val track = StreamingTrack(StreamingProvider.SOUNDCLOUD, "id", "Title", "Artist", "https://soundcloud.com/a/b", null)
        val encoded = encodeStreamingTrack(track)
        assertThat(decodeStreamingTrack(encoded)).isEqualTo(track)
        assertThat(decodeStreamingTrack(encoded.replace("SOUNDCLOUD", "UNKNOWN"))).isNull()
        assertThat(decodeStreamingTrack(encoded.replace("https://soundcloud.com/a/b", "http://127.0.0.1/a"))).isNull()
        assertThat(isSafeStreamingUrl("https://cdn.example.com/playlist.m3u8")).isTrue()
        assertThat(isSafeStreamingUrl("http://cdn.example.com/file.mp3")).isFalse()
    }
    @Test
    fun `podcast snapshot preserves local queue and restores episode position`() = runTest {
        val store = PlaybackSnapshotStore(MemoryStore(mutablePreferencesOf()))
        val local = PlaybackSnapshot(queueIds = listOf("a", "b"), currentIndex = 1, positionMs = 1234L,
            repeatMode = 2, shuffleEnabled = true, playWhenReady = true)
        val episode = PodcastEpisode(7, 9, "Show", "Episode", "https://media.simplecast.com/test.mp3", "2026-01-01", 9000)
        store.save(local)
        store.save(PlaybackSnapshot(activeSource = PlaybackSource.PODCAST, currentPodcast = episode, podcastPositionMs = 5000))
        val restored = store.snapshot.first()
        assertThat(restored.activeSource).isEqualTo(PlaybackSource.PODCAST)
        assertThat(restored.currentPodcast).isEqualTo(episode)
        assertThat(restored.podcastPositionMs).isEqualTo(5000L)
        assertThat(restored.queueIds).containsExactly("a", "b").inOrder()
        assertThat(restored.currentIndex).isEqualTo(1)
        assertThat(restored.positionMs).isEqualTo(1234L)
        assertThat(restored.repeatMode).isEqualTo(2)
        assertThat(restored.shuffleEnabled).isTrue()
        assertThat(restored.playWhenReady).isTrue()
    }

    @Test
    fun `invalid or tampered podcast descriptors are rejected`() {
        val episode = PodcastEpisode(7, 9, "Show", "Episode", "https://media.simplecast.com/test.mp3", "", null)
        val encoded = encodePodcastEpisode(episode)
        assertThat(decodePodcastEpisode(encoded)).isEqualTo(episode)
        assertThat(decodePodcastEpisode(encoded.replace("https://media.simplecast.com", "http://127.0.0.1"))).isNull()
        assertThat(decodePodcastEpisode("{}")).isNull()
        assertThat(isRemoteMediaId("podcast:9:7")).isTrue()
        assertThat(isRadioMediaId("podcast:9:7")).isFalse()
        assertThat(isRemoteMediaId("media:7")).isFalse()
    }
    @Test
    fun `preferences without source fields remain a local snapshot`() = runTest {
        val store = PlaybackSnapshotStore(MemoryStore(mutablePreferencesOf(
            intPreferencesKey("playback_current_index") to 2,
            longPreferencesKey("playback_position_ms") to 1234L,
            booleanPreferencesKey("playback_shuffle_enabled") to true,
        )))

        val snapshot = store.snapshot.first()

        assertThat(snapshot.activeSource).isEqualTo(PlaybackSource.LOCAL)
        assertThat(snapshot.currentRadio).isNull()
        assertThat(snapshot.currentIndex).isEqualTo(2)
        assertThat(snapshot.positionMs).isEqualTo(1234L)
        assertThat(snapshot.shuffleEnabled).isTrue()
    }

    @Test
    fun `saving radio descriptor leaves all existing local preference keys untouched`() = runTest {
        val original = mutablePreferencesOf(
            stringPreferencesKey("playback_queue") to "[\"a\",\"b\",\"a\"]",
            intPreferencesKey("playback_current_index") to 2,
            longPreferencesKey("playback_position_ms") to 1234L,
            intPreferencesKey("playback_repeat_mode") to 2,
            booleanPreferencesKey("playback_shuffle_enabled") to true,
            booleanPreferencesKey("playback_play_when_ready") to true,
        )
        val dataStore = MemoryStore(original)
        val station = RadioStation("id", "Station", "https://stream.example.com/live")
        val store = PlaybackSnapshotStore(dataStore)

        store.save(PlaybackSnapshot(
            activeSource = PlaybackSource.RADIO,
            currentRadio = station,
        ))

        val saved = dataStore.data.value
        original.asMap().forEach { (key, value) -> assertThat(saved.asMap()[key]).isEqualTo(value) }
        assertThat(saved[stringPreferencesKey("playback_active_source")]).isEqualTo("RADIO")
        assertThat(decodeRadioStation(saved[stringPreferencesKey("playback_radio_descriptor")])).isEqualTo(station)

        val restored = store.snapshot.first()
        assertThat(restored.currentRadio).isEqualTo(station)
        assertThat(restored.activeSource).isEqualTo(PlaybackSource.RADIO)
        assertThat(restored.queueIds).containsExactly("a", "b", "a").inOrder()
        assertThat(restored.currentIndex).isEqualTo(2)
        assertThat(restored.positionMs).isEqualTo(1234L)
    }

    private class MemoryStore(initial: Preferences) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }
}
