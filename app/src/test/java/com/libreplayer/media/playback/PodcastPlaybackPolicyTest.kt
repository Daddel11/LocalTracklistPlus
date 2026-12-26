package com.libreplayer.media.playback

import com.google.common.truth.Truth.assertThat
import com.libreplayer.data.podcast.PodcastStreamPolicy
import com.libreplayer.media.service.streamingPlaybackClient
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertThrows
import org.junit.Test

class PodcastPlaybackPolicyTest {
    @Test
    fun `stream redirects reject private and cleartext destinations`() {
        for (target in listOf("https://127.0.0.1/audio", "http://cdn.example.com/audio")) {
            val request = Request.Builder().url("https://cdn.example.com/audio").build()
            val chain = mockk<Interceptor.Chain>()
            every { chain.request() } returns request
            every { chain.proceed(any()) } answers {
                Response.Builder().request(firstArg()).protocol(Protocol.HTTP_1_1).code(302)
                    .message("Redirect").header("Location", target).body("".toResponseBody()).build()
            }
            assertThrows(IOException::class.java) { streamingPlaybackClient().interceptors.single().intercept(chain) }
        }
    }

    @Test
    fun `stream requests allow manifests and preserve range without credentials`() {
        val request = Request.Builder().url("https://cdn.example.com/list.m3u8")
            .header("Authorization", "secret").header("Cookie", "secret").header("Range", "bytes=10-").build()
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns request
        every { chain.proceed(any()) } answers {
            val actual = firstArg<Request>()
            assertThat(actual.header("Authorization")).isNull()
            assertThat(actual.header("Cookie")).isNull()
            assertThat(actual.header("Range")).isEqualTo("bytes=10-")
            Response.Builder().request(actual).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body("#EXTM3U".toResponseBody()).build()
        }
        streamingPlaybackClient().interceptors.single().intercept(chain).close()
    }
    @Test
    fun `podcast redirects reject unsafe destinations`() {
        for (target in listOf("https://127.0.0.1/audio", "http://traffic.libsyn.com/audio", "https://user@traffic.libsyn.com/audio", "https://@traffic.libsyn.com/audio", "https://[ff02::1]/audio", "https://localhost/audio", "https://traffic.libsyn.com/list.m3u8")) {
            val request = Request.Builder().url("https://media.simplecast.com/audio.mp3").build()
            val chain = mockk<Interceptor.Chain>()
            every { chain.request() } returns request
            every { chain.proceed(any()) } answers {
                Response.Builder().request(firstArg()).protocol(Protocol.HTTP_1_1).code(302)
                    .message("Redirect").header("Location", target).body("".toResponseBody()).build()
            }
            val interceptor = PodcastStreamPolicy.createPlaybackClient().interceptors.single()
            assertThrows(IOException::class.java) { interceptor.intercept(chain) }
        }
    }

    @Test
    fun `allowed redirects retain range but strip credentials`() {
        val request = Request.Builder().url("https://media.simplecast.com/audio.mp3")
            .header("Authorization", "secret").header("Proxy-Authorization", "secret").header("Cookie", "secret")
            .header("X-Api-Key", "secret").header("Referer", "https://media.simplecast.com/private")
            .header("Range", "bytes=100-").build()
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns request
        val requests = mutableListOf<Request>()
        every { chain.proceed(any()) } answers {
            val next = firstArg<Request>()
            requests.add(next)
            val builder = Response.Builder().request(next).protocol(Protocol.HTTP_1_1)
            if (requests.size == 1) builder.code(302).message("Redirect").header("Location", "https://traffic.libsyn.com/audio.mp3").body("".toResponseBody()).build()
            else builder.code(206).message("Partial").header("Content-Type", "audio/mpeg").body("".toResponseBody()).build()
        }
        PodcastStreamPolicy.createPlaybackClient().interceptors.single().intercept(chain).close()
        assertThat(requests).hasSize(2)
        requests.forEach {
            assertThat(it.header("Authorization")).isNull()
            assertThat(it.header("Proxy-Authorization")).isNull()
            assertThat(it.header("Cookie")).isNull()
            assertThat(it.header("Range")).isEqualTo("bytes=100-")
        }
        assertThat(requests[1].url.host).isEqualTo("traffic.libsyn.com")
        assertThat(requests[1].header("X-Api-Key")).isNull()
        assertThat(requests[1].header("Referer")).isNull()
    }
}
