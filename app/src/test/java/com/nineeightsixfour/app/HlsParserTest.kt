package com.nineeightsixfour.app

import com.nineeightsixfour.app.clipper.HlsParser
import com.nineeightsixfour.app.clipper.HlsPlaylistResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsParserTest {

    @Test
    fun parseMasterPlaylistWithSeparateAudioAndRedirects() {
        val baseUrl = "https://edge-cdn.example.com/videos/123/master.m3u8?token=abc"
        val content = """
            #EXTM3U
            #EXT-X-VERSION:4
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="English",DEFAULT=YES,URI="audio/en.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,AUDIO="aac"
            1080/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720,AUDIO="aac"
            720/index.m3u8
        """.trimIndent()

        val result = HlsParser.parse(baseUrl, content)
        assertTrue(result is HlsPlaylistResult.Master)
        val master = result as HlsPlaylistResult.Master
        assertEquals(2, master.variants.size)
        assertEquals(1080, master.variants[0].height)
        assertEquals("https://edge-cdn.example.com/videos/123/1080/index.m3u8", master.variants[0].url)
        assertEquals("https://edge-cdn.example.com/videos/123/audio/en.m3u8", master.variants[0].audioUrl)
        assertEquals(720, master.variants[1].height)
        assertEquals("https://edge-cdn.example.com/videos/123/720/index.m3u8", master.variants[1].url)
    }

    @Test
    fun parseMediaPlaylistWithAes128AndPlaylistQuery() {
        val baseUrl = "https://cdn.example.com/hls/stream/index.m3u8?sig=xyz&exp=999"
        val content = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-KEY:METHOD=AES-128,URI="keys/k1.key",IV=0x0000000000000000000000000000000A
            #EXTINF:6.0,
            seg10.ts
            #EXTINF:4.5,
            seg11.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val result = HlsParser.parse(baseUrl, content) as HlsPlaylistResult.Media
        assertEquals(2, result.segments.size)
        assertEquals(10.5, result.totalDurationSec, 0.001)
        assertEquals("sig=xyz&exp=999", result.playlistQuery)
        assertEquals("https://cdn.example.com/hls/stream/seg10.ts", result.segments[0].url)
        assertEquals(10L, result.segments[0].mediaSequence)
        assertNotNull(result.segments[0].key)
        assertEquals("AES-128", result.segments[0].key?.method)
        assertEquals("https://cdn.example.com/hls/stream/keys/k1.key", result.segments[0].key?.uri)
        assertEquals("0000000000000000000000000000000A", result.segments[0].key?.ivHex)
    }

    @Test
    fun parseByteRangeSegmentsTracksRunningOffset() {
        val baseUrl = "https://cdn.example.com/hls/main.m3u8"
        val content = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:5.0,
            #EXT-X-BYTERANGE:1000@0
            video.mp4
            #EXTINF:5.0,
            #EXT-X-BYTERANGE:2000
            video.mp4
            #EXTINF:5.0,
            #EXT-X-BYTERANGE:500@5000
            video.mp4
            #EXT-X-ENDLIST
        """.trimIndent()

        val result = HlsParser.parse(baseUrl, content) as HlsPlaylistResult.Media
        assertEquals(3, result.segments.size)
        assertNull(result.playlistQuery)

        assertEquals(1000L, result.segments[0].byteRangeLength)
        assertEquals(0L, result.segments[0].byteRangeOffset)
        assertEquals("https://cdn.example.com/hls/init.mp4", result.segments[0].initMapUrl)

        // Running offset automatically advances to 1000
        assertEquals(2000L, result.segments[1].byteRangeLength)
        assertEquals(1000L, result.segments[1].byteRangeOffset)

        // Explicit offset overrides running offset
        assertEquals(500L, result.segments[2].byteRangeLength)
        assertEquals(5000L, result.segments[2].byteRangeOffset)
    }

    @Test
    fun resolveUrlHandlesRelativeAndProtocolRelativePaths() {
        assertEquals(
            "https://cdn.example.com/root/seg.ts",
            HlsParser.resolveUrl("https://cdn.example.com/a/b/index.m3u8", "/root/seg.ts")
        )
        assertEquals(
            "https://other.example.com/seg.ts",
            HlsParser.resolveUrl("https://cdn.example.com/a/b/index.m3u8", "//other.example.com/seg.ts")
        )
    }
}
