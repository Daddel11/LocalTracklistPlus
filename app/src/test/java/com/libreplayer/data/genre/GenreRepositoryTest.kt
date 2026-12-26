package com.libreplayer.data.genre

import com.google.common.truth.Truth.assertThat
import com.libreplayer.data.catalog.CatalogTransport
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Test
import org.junit.Assert.assertThrows

class GenreRepositoryTest {
    @Test
    fun `requests weekly genre trending chart on public api`() = runTest {
        var requested: HttpUrl? = null
        val transport = object : CatalogTransport {
            override suspend fun json(url: HttpUrl): String { requested = url; return """{"data":[]}""" }
            override suspend fun evidence(url: HttpUrl): String = error("unexpected evidence request")
        }
        AudiusGenreRepository(transport).trendingArtists(Genre.HIP_HOP)
        val url = requireNotNull(requested)
        assertThat(url.toString()).startsWith("https://api.audius.co/v1/tracks/trending?")
        assertThat(url.queryParameter("genre")).isEqualTo("Hip-Hop/Rap")
        assertThat(url.queryParameter("time")).isEqualTo("week")
        assertThat(url.queryParameter("limit")).isEqualTo("30")
    }

    @Test
    fun `preserves chart rank and deduplicates uploaders not display names`() {
        val json = """{"data":[
            {"genre":"Rock","title":"One","user":{"id":"A1","name":"Same"}},
            {"genre":"Rock","title":"Two","user":{"id":"A1","name":"Same"}},
            {"genre":"Pop","title":"Wrong genre","user":{"id":"A2","name":"Other"}},
            {"genre":"Rock","title":"Three","user":{"id":"A3","name":"Same"}},
            {"genre":"Rock","title":"Missing","user":{"id":"","name":"No id"}}
        ]}"""
        assertThat(parseTrendingArtists(json, Genre.ROCK)).containsExactly(
            GenreArtist("A1", "Same", "One", 1), GenreArtist("A3", "Same", "Three", 4),
        ).inOrder()
    }

    @Test
    fun `invalid envelope fails instead of pretending chart is empty`() {
        assertThrows(Exception::class.java) { parseTrendingArtists("{}", Genre.ROCK) }
    }
}
