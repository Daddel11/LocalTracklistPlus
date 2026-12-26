package com.libreplayer.data.podcast

import com.google.common.truth.Truth.assertThat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PodcastLibraryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `store persists across instances and refuses to overwrite corrupted library`() = runTest {
        val file = temp.newFile("podcast.preferences_pb")
        val firstJob = Job()
        val firstStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(coroutineContext + firstJob), produceFile = { file })
        val first = PodcastLibraryStore(firstStore)
        val show = Podcast(42, "Show", "Host", "https://example.com/art.jpg")
        val episode = PodcastEpisode(100, 42, "Show", "Episode", "https://media.simplecast.com/a.mp3", "", null)
        first.setFavorite(show, true)
        first.markListened(episode)
        firstJob.cancelAndJoin()

        val secondJob = Job()
        try {
            val secondStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(coroutineContext + secondJob), produceFile = { file })
            val second = PodcastLibraryStore(secondStore)
            assertThat(second.state.first()).isEqualTo(PodcastLibraryState(listOf(show), setOf(PodcastEpisodeId(42, 100))))
            val key = stringPreferencesKey("library")
            secondStore.edit { it[key] = "broken" }
            var failed = false
            try { second.setFavorite(show, false) } catch (_: Exception) { failed = true }
            assertThat(failed).isTrue()
            assertThat(secondStore.data.first()[key]).isEqualTo("broken")
        } finally {
            secondJob.cancelAndJoin()
        }
    }
    @Test fun `library round trips favorite metadata and composite episode identity`() {
        val original = PodcastLibraryState(
            favorites = listOf(Podcast(42, "Show", "Host")),
            listened = setOf(PodcastEpisodeId(42, 100), PodcastEpisodeId(43, 100)),
        )
        assertThat(PodcastLibraryCodec.decode(PodcastLibraryCodec.encode(original))).isEqualTo(original)
        assertThat(PodcastLibraryCodec.decode(null)).isEqualTo(PodcastLibraryState())
    }

    @Test fun `malformed unsupported and duplicate data fail rather than becoming empty`() {
        listOf("not json", "{}", """{"version":2,"favorites":[],"listened":[]} """,
            """{"version":1,"favorites":[],"listened":[{"podcastId":1,"episodeId":2},{"podcastId":1,"episodeId":2}]}""",
        ).forEach { raw -> assertThrows(Exception::class.java) { PodcastLibraryCodec.decode(raw) } }
    }

    @Test fun `legacy favorites and malformed artwork are handled without losing data`() {
        val old = """{"version":1,"favorites":[{"id":42,"title":"Show","author":"Host"}],"listened":[]}"""
        assertThat(PodcastLibraryCodec.decode(old).favorites).containsExactly(Podcast(42, "Show", "Host"))
        val malformed = """{"version":1,"favorites":[{"id":42,"title":"Show","author":"Host","artworkUrl":42}],"listened":[]}"""
        assertThrows(Exception::class.java) { PodcastLibraryCodec.decode(malformed) }
    }

    @Test fun `artwork enrichment preserves listened and never restores deleted or overwrites existing favorite`() = runTest {
        val file = temp.newFile("artwork.preferences_pb")
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(coroutineContext + job), produceFile = { file })
        try {
            val library = PodcastLibraryStore(dataStore)
            val show = Podcast(42, "Original", "Author")
            val episode = PodcastEpisode(100, 42, show.title, "Episode", "", "", null)
            library.setFavorite(show, true)
            library.markListened(episode)
            library.updateMissingArtwork(42, "https://example.com/first.jpg")
            library.updateMissingArtwork(42, "https://example.com/second.jpg")
            val state = library.state.first()
            assertThat(state.favorites).containsExactly(show.copy(artworkUrl = "https://example.com/first.jpg"))
            assertThat(state.listened).containsExactly(PodcastEpisodeId(42, 100))
            library.setFavorite(show, false)
            library.updateMissingArtwork(42, "https://example.com/late.jpg")
            assertThat(library.state.first().favorites).isEmpty()
            assertThat(library.state.first().listened).containsExactly(PodcastEpisodeId(42, 100))
        } finally { job.cancelAndJoin() }
    }

    @Test fun `oversized library is rejected`() {
        assertThrows(Exception::class.java) { PodcastLibraryCodec.decode(" ".repeat(2_000_001)) }
        val many = (1..PodcastLibraryCodec.MAX_LISTENED + 1).joinToString(",") { """{"podcastId":1,"episodeId":$it}""" }
        assertThrows(Exception::class.java) {
            PodcastLibraryCodec.decode("""{"version":1,"favorites":[],"listened":[$many]}""")
        }
    }
}
