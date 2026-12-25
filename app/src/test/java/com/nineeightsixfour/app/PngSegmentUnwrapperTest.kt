package com.nineeightsixfour.app

import com.nineeightsixfour.app.clipper.PngSegmentUnwrapper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream

class PngSegmentUnwrapperTest {

    private val pngSignature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    private fun fakeMpegTs(packetCount: Int = 5): ByteArray {
        val out = ByteArray(packetCount * 188)
        for (i in 0 until packetCount) {
            out[i * 188] = 0x47
            out[i * 188 + 1] = (i and 0xFF).toByte()
        }
        return out
    }

    private fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    private fun deflate(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        DeflaterOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(12 + data.size)
        buf.putInt(data.size)
        buf.put(type.toByteArray(Charsets.US_ASCII))
        buf.put(data)
        buf.putInt(0) // CRC not checked by unwrapper
        return buf.array()
    }

    @Test
    fun nonPngPassesThroughUnchanged() {
        val ts = fakeMpegTs(4)
        val out = PngSegmentUnwrapper.unwrapIfPng(ts)
        assertArrayEquals(ts, out)
    }

    @Test
    fun decodeKwp1RgbPayload() {
        val ts = fakeMpegTs(5)
        val rgb = ByteBuffer.allocate(8 + ts.size + 12)
            .put("KWP1".toByteArray(Charsets.US_ASCII))
            .putInt(ts.size)
            .put(ts)
            .array()

        val decoded = PngSegmentUnwrapper.decodeTikTikPxRgb(rgb)
        assertNotNull(decoded)
        assertArrayEquals(ts, decoded)
    }

    @Test
    fun decodeTiktikpxGzipWithCoverPrefix() {
        val ts = fakeMpegTs(6)
        val gz = gzip(ts)
        val coverPrefix = ByteArray(33) { 0x22 }
        val rgb = ByteBuffer.allocate(coverPrefix.size + 12 + gz.size + 9)
            .put(coverPrefix)
            .put("TIKTIKPX".toByteArray(Charsets.US_ASCII))
            .putInt(gz.size)
            .put(gz)
            .array()

        val decoded = PngSegmentUnwrapper.decodeTikTikPxRgb(rgb)
        assertNotNull(decoded)
        assertArrayEquals(ts, decoded)
    }

    @Test
    fun decodeLegacyPngPrefixedMpegTs() {
        val ts = fakeMpegTs(6)
        val padding = ByteArray(120) { 0x11 }
        val wrapped = pngSignature + padding + ts

        val decoded = PngSegmentUnwrapper.unwrapIfPng(wrapped)
        assertArrayEquals(ts, decoded)
    }

    @Test
    fun decodeItxtChunksUncompressedAndDeflatedOutOfOrder() {
        val ts = fakeMpegTs(5)
        val b64 = Base64.getEncoder().encodeToString(ts)
        val mid = b64.length / 2
        val part0 = b64.substring(0, mid).toByteArray(Charsets.UTF_8)
        val part1Deflated = deflate(b64.substring(mid).toByteArray(Charsets.UTF_8))

        val chunk0 = pngChunk(
            "iTXt",
            "payload-0".toByteArray(Charsets.UTF_8) + byteArrayOf(0, 0, 0, 0, 0) + part0
        )
        val chunk1 = pngChunk(
            "iTXt",
            "payload-1".toByteArray(Charsets.UTF_8) + byteArrayOf(0, 1, 0, 0, 0) + part1Deflated
        )
        val iend = pngChunk("IEND", ByteArray(0))

        // Deliberately write chunk1 before chunk0 to verify sorting by index
        val png = pngSignature + chunk1 + chunk0 + iend
        val decoded = PngSegmentUnwrapper.unwrapIfPng(png)
        assertArrayEquals(ts, decoded)
    }

    @Test
    fun detectsCorruptedJpegAndRawPngAsUndecodedImage() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val rawPng = pngSignature + ByteArray(32) { 0x00 }
        val ts = fakeMpegTs(4)

        assertTrue(PngSegmentUnwrapper.isJpeg(jpeg))
        assertTrue(PngSegmentUnwrapper.isUndecodedImage(jpeg))
        assertFalse(PngSegmentUnwrapper.isJpeg(rawPng))
        assertTrue(PngSegmentUnwrapper.isUndecodedImage(rawPng))
        assertFalse(PngSegmentUnwrapper.isJpeg(ts))
        assertFalse(PngSegmentUnwrapper.isUndecodedImage(ts))
    }
}
