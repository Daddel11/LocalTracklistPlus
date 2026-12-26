package com.libreplayer.data.podcast

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class PodcastTest {
    @Test fun `search parses only podcasts and deduplicates ids`() {
        val result = PodcastJson.search("""{"results":[
            {"kind":"podcast","collectionId":42,"collectionName":"Example","artistName":"Host"},
            {"kind":"podcast","collectionId":42,"collectionName":"Duplicate"},
            {"kind":"song","collectionId":99,"collectionName":"Not podcast"}
        ]}""")
        assertThat(result).containsExactly(Podcast(42, "Example", "Host"))
    }

    @Test fun `lookup ignores collection and unrelated episodes without hiding blocked urls`() {
        val podcast = Podcast(42, "Example", "Host")
        val lookup = PodcastJson.lookup("""{"results":[
            {"kind":"podcast","collectionId":42,"collectionName":"Example","artworkUrl600":"https://example.com/show.jpg"},
            {"kind":"podcast-episode","collectionId":42,"trackId":100,"trackName":"Episode","episodeUrl":"https://media.simplecast.com/audio.mp3","trackTimeMillis":12000},
            {"kind":"podcast-episode","collectionId":42,"trackId":101,"trackName":"HTTP","episodeUrl":"http://media.simplecast.com/audio.mp3"},
            {"kind":"podcast-episode","collectionId":43,"trackId":102,"trackName":"Other"}
        ]}""", podcast)
        val result = lookup.episodes
        assertThat(lookup.artworkUrl).isEqualTo("https://example.com/show.jpg")
        assertThat(result.map { it.id }).containsExactly(100L, 101L).inOrder()
        assertThat(result[0].isPlayable).isTrue()
        assertThat(result[0].durationMillis).isEqualTo(12000L)
        assertThat(result[1].isPlayable).isFalse()
    }

    @Test fun `invalid response does not masquerade as empty results`() {
        assertThrows(Exception::class.java) { PodcastJson.search("<rss/>") }
        assertThrows(Exception::class.java) { PodcastJson.search("{}") }
    }

    @Test fun `search selects bounded artwork with fallback`() {
        val shows = PodcastJson.search("""{"results":[
            {"kind":"podcast","collectionId":1,"collectionName":"One","artworkUrl600":"https://example.com/600.jpg","artworkUrl100":"https://example.com/100.jpg"},
            {"kind":"podcast","collectionId":2,"collectionName":"Two","artworkUrl600":null,"artworkUrl100":"https://example.com/100.jpg"}
        ]}""")
        assertThat(shows.map { it.artworkUrl }).containsExactly("https://example.com/600.jpg", "https://example.com/100.jpg").inOrder()
    }

    @Test fun `lookup artwork accepts only the requested show record`() {
        val raw = """{"results":[
            {"kind":"podcast-episode","collectionId":42,"artworkUrl600":"https://example.com/episode.jpg"},
            {"kind":"podcast","collectionId":43,"artworkUrl600":"https://example.com/other.jpg"},
            {"kind":"podcast","collectionId":42,"artworkUrl100":"https://example.com/show.jpg"}
        ]}"""
        assertThat(PodcastJson.lookup(raw, Podcast(42, "Show", "Host")).artworkUrl).isEqualTo("https://example.com/show.jpg")
        assertThat(PodcastJson.lookup(raw, Podcast(44, "Show", "Host")).artworkUrl).isNull()
    }

    @Test fun `stream policy rejects unsafe urls and playlists`() {
        listOf(
            "http://media.simplecast.com/test.mp3", "https://127.0.0.1/a.mp3",
            "https://media.simplecast.com@evil.example/a.mp3", "https://[ff02::1]/a.mp3",
            "https://192.168.1.1/a.mp3", "https://media.simplecast.com/a.m3u8",
            "https://media.simplecast.com/a.mp3#fragment", "file:///tmp/a.mp3",
        ).forEach { assertThat(PodcastStreamPolicy.isAllowed(it)).isFalse() }
        listOf("https://media.simplecast.com/a.mp3?token=1", "https://traffic.libsyn.com/a.mp3",
            "https://www.buzzsprout.com/123/episode.mp3", "https://chtbl.com/track/123/episode.mp3",
            "https://example.com:8443/a.mp3").forEach { assertThat(PodcastStreamPolicy.isAllowed(it)).isTrue() }
    }
}
