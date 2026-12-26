package com.libreplayer.streaming

import com.libreplayer.data.radio.RadioDns
import java.net.InetAddress
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class NewPipeStreamingBackendTest {
    @Test fun mapsSearchResultToCanonicalIdentity() {
        val item = StreamInfoItem(0, "https://m.youtube.com/watch?v=abcdefghijk&feature=share", "  Song  ", StreamType.VIDEO_STREAM)
        item.uploaderName = " Artist "
        item.duration = 123
        assertEquals(
            StreamingTrack(StreamingProvider.YOUTUBE, "abcdefghijk", "Song", "Artist", "https://www.youtube.com/watch?v=abcdefghijk", 123000),
            mapStreamingItem(StreamingProvider.YOUTUBE, item),
        )
        item.duration = -1
        assertNull(mapStreamingItem(StreamingProvider.YOUTUBE, item)?.durationMs)
    }

    @Test fun rejectsSpoofedOrAmbiguousPages() {
        listOf(
            "https://youtube.com.evil.example/watch?v=abcdefghijk",
            "https://youtube.com@evil.example/watch?v=abcdefghijk",
            "http://youtube.com/watch?v=abcdefghijk",
            "https://youtube.com/watch?v=abcdefghijk&v=12345678901",
            "https://youtube.com:444/watch?v=abcdefghijk",
        ).forEach { assertNull(canonicalStreamingPage(StreamingProvider.YOUTUBE, it)) }
        assertEquals("artist/track" to "https://soundcloud.com/artist/track", canonicalStreamingPage(StreamingProvider.SOUNDCLOUD, "https://soundcloud.com/artist/track?utm=1"))
        assertNull(canonicalStreamingPage(StreamingProvider.SOUNDCLOUD, "https://soundcloud.com/artist/sets/album"))
    }

    @Test fun selectsOnlySafePlayableUrisAndCorrectMime() {
        val bad = AudioStream.Builder().setId("bad").setContent("https://127.0.0.1/a", true).setMediaFormat(MediaFormat.MP3).setAverageBitrate(999).build()
        val good = AudioStream.Builder().setId("good").setContent("https://cdn.example.com/a", true).setMediaFormat(MediaFormat.M4A).build()
        assertEquals(ResolvedStream("https://cdn.example.com/a", "audio/mp4"), selectAudio(listOf(bad, good), null, null))
        val hls = AudioStream.Builder().setId("hls").setContent("https://cdn.example.com/live", true).setDeliveryMethod(DeliveryMethod.HLS).build()
        assertEquals(ResolvedStream("https://cdn.example.com/live", "application/x-mpegURL"), selectAudio(listOf(hls), null, null))
        assertEquals(ResolvedStream("https://cdn.example.com/a.mpd", "application/dash+xml"), selectAudio(emptyList(), null, "https://cdn.example.com/a.mpd"))
        assertNull(selectAudio(emptyList(), "http://cdn.example.com/live", null))
    }

    @Test fun dnsRejectsMixedPublicAndPrivateAnswers() {
        val dns = RadioDns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(
                InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)),
                InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            )
        })
        assertThrows(java.io.IOException::class.java) { dns.lookup("example.com") }
    }
}
