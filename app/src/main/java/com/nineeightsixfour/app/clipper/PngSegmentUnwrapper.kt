package com.nineeightsixfour.app.clipper

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

/**
 * Unwraps HLS video segments disguised as PNG images (e.g., soccerfull.net's
 * TikTikPx / KWP1 / iTXt / legacy PNG-prefixed MPEG-TS formats).
 */
object PngSegmentUnwrapper {

    private const val MAX_DECODED_BYTES = 32 * 1024 * 1024
    private const val MAX_ITXT_TOTAL_BYTES = 128 * 1024 * 1024
    private const val MAX_ITXT_PARTS = 20_000

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    private val KWP1_MARKER = byteArrayOf(75, 87, 80, 49) // "KWP1"
    private val TIKTIKPX_MARKER = byteArrayOf(84, 73, 75, 84, 73, 75, 80, 88) // "TIKTIKPX"
    private val PAYLOAD_KEYWORD_REGEX = Regex("""^payload-(\d+)$""")

    fun isPng(bytes: ByteArray): Boolean {
        if (bytes.size < PNG_SIGNATURE.size) return false
        for (i in PNG_SIGNATURE.indices) {
            if (bytes[i] != PNG_SIGNATURE[i]) return false
        }
        return true
    }

    fun isJpeg(bytes: ByteArray): Boolean {
        return bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
    }

    /**
     * Returns true if bytes are still a JPEG or raw PNG after unwrapping
     * (e.g. a CDN re-compressed a PNG-wrapped segment into lossy JPEG via png2jpeg).
     */
    fun isUndecodedImage(bytes: ByteArray): Boolean = isJpeg(bytes) || isPng(bytes)

    fun unwrapIfPng(bytes: ByteArray): ByteArray {
        if (!isPng(bytes)) return bytes

        // 1. iTXt Base64 chunk payload
        runCatching { decodeItxtSegment(bytes) }.getOrNull()?.let { return it }

        // 2. RGB pixel payload (KWP1 / TIKTIKPX+gzip)
        runCatching { decodeRgbSegment(bytes) }.getOrNull()?.let { return it }

        // 3. Legacy PNG-prefixed raw MPEG-TS
        decodeLegacyPngPrefixedTs(bytes)?.let { return it }

        return bytes
    }

    private fun decodeRgbSegment(pngBytes: ByteArray): ByteArray? {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
            inScaled = false
        }
        val bitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts) ?: return null
        val rgb: ByteArray
        try {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return null
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            rgb = ByteArray(pixels.size * 3)
            var j = 0
            for (p in pixels) {
                rgb[j++] = ((p shr 16) and 0xFF).toByte()
                rgb[j++] = ((p shr 8) and 0xFF).toByte()
                rgb[j++] = (p and 0xFF).toByte()
            }
        } finally {
            bitmap.recycle()
        }
        return decodeTikTikPxRgb(rgb)
    }

    internal fun decodeTikTikPxRgb(rgb: ByteArray): ByteArray? {
        // KWP1: "KWP1" + big-endian uint32 length + raw MPEG-TS bytes
        if (rgb.size >= 8 && matchesAt(rgb, 0, KWP1_MARKER)) {
            val length = readUInt32Be(rgb, 4)
            if (length < 564 || length > MAX_DECODED_BYTES || length > rgb.size - 8) return null
            val ts = rgb.copyOfRange(8, 8 + length.toInt())
            return if (isValidMpegTs(ts)) ts else null
        }

        if (rgb.size < 14) return null

        fun gzipHeaderLengthAt(at: Int): Long {
            if (at + 14 > rgb.size) return 0L
            val length = readUInt32Be(rgb, at + 8)
            val isGzip = (rgb[at + 12].toInt() and 0xFF) == 0x1F &&
                (rgb[at + 13].toInt() and 0xFF) == 0x8B
            return if (length > 0 && length <= (rgb.size - at - 12).toLong() && isGzip) length else 0L
        }

        var start = -1
        var payloadLen = 0L

        // Search for "TIKTIKPX" marker (supports cover image rows above the payload)
        val searchLimit = rgb.size - 14
        var at = 0
        while (at <= searchLimit) {
            if (rgb[at] == TIKTIKPX_MARKER[0] && matchesAt(rgb, at, TIKTIKPX_MARKER)) {
                val len = gzipHeaderLengthAt(at)
                if (len > 0) {
                    start = at
                    payloadLen = len
                    break
                }
            }
            at++
        }

        // Fallback: earlier markerless variant with length at offset 8 and gzip magic at 12
        if (start < 0) {
            val len = gzipHeaderLengthAt(0)
            if (len > 0) {
                start = 0
                payloadLen = len
            }
        }

        if (start < 0 || payloadLen <= 0L) return null

        val gzipSlice = rgb.copyOfRange(start + 12, start + 12 + payloadLen.toInt())
        val ts = gunzipBounded(gzipSlice, MAX_DECODED_BYTES) ?: return null
        return if (isValidMpegTs(ts)) ts else null
    }

    internal fun decodeItxtSegment(bytes: ByteArray): ByteArray? {
        if (!isPng(bytes)) return null

        val parts = ArrayList<Pair<Int, String>>()
        var offset = 8
        var totalDecodedBytes = 0
        var ended = false

        while (offset + 12 <= bytes.size) {
            val lengthLong = readUInt32Be(bytes, offset)
            val start = offset + 8
            val endLong = start.toLong() + lengthLong
            if (endLong + 4 > bytes.size.toLong()) return null
            val end = endLong.toInt()
            val kind = String(bytes, offset + 4, 4, Charsets.US_ASCII)

            if (kind == "iTXt") {
                val keywordEnd = indexOfZero(bytes, start, end) ?: return null
                val keyword = String(bytes, start, keywordEnd - start, Charsets.UTF_8)
                val m = PAYLOAD_KEYWORD_REGEX.matchEntire(keyword)
                if (m != null) {
                    if (keywordEnd + 3 >= end) return null
                    val flag = bytes[keywordEnd + 1].toInt() and 0xFF
                    val method = bytes[keywordEnd + 2].toInt() and 0xFF
                    if (flag > 1 || method != 0) return null
                    val langEnd = indexOfZero(bytes, keywordEnd + 3, end) ?: return null
                    val transEnd = indexOfZero(bytes, langEnd + 1, end) ?: return null
                    var payload = bytes.copyOfRange(transEnd + 1, end)
                    if (flag == 1) {
                        payload = inflateBounded(payload, MAX_ITXT_TOTAL_BYTES - totalDecodedBytes) ?: return null
                    }
                    totalDecodedBytes += payload.size
                    if (totalDecodedBytes > MAX_ITXT_TOTAL_BYTES || parts.size >= MAX_ITXT_PARTS) return null
                    val idx = m.groupValues[1].toIntOrNull() ?: return null
                    parts.add(idx to String(payload, Charsets.UTF_8))
                }
            }

            offset = end + 4
            if (kind == "IEND") {
                ended = true
                break
            }
        }

        if (!ended || parts.isEmpty()) return null
        parts.sortBy { it.first }
        for (i in parts.indices) {
            if (i > 0 && parts[i].first != parts[i - 1].first + 1) return null
        }

        val joined = parts.joinToString(separator = "") { it.second }.trim()
        if (joined.isEmpty()) return null
        val decoded = runCatching { Base64.getMimeDecoder().decode(joined) }.getOrNull() ?: return null
        return if (decoded.isNotEmpty()) decoded else null
    }

    internal fun decodeLegacyPngPrefixedTs(bytes: ByteArray): ByteArray? {
        if (!isPng(bytes)) return null
        val limit = minOf(65_536, bytes.size - 188 * 4)
        var offset = 8
        while (offset < limit) {
            var valid = true
            for (packet in 0 until 5) {
                if (bytes[offset + packet * 188] != 0x47.toByte()) {
                    valid = false
                    break
                }
            }
            if (valid) {
                return bytes.copyOfRange(offset, bytes.size)
            }
            offset++
        }
        return null
    }

    private fun isValidMpegTs(ts: ByteArray): Boolean {
        return ts.size >= 564 &&
            ts[0] == 0x47.toByte() &&
            ts[188] == 0x47.toByte() &&
            ts[376] == 0x47.toByte()
    }

    private fun matchesAt(data: ByteArray, offset: Int, pattern: ByteArray): Boolean {
        if (offset < 0 || offset + pattern.size > data.size) return false
        for (i in pattern.indices) {
            if (data[offset + i] != pattern[i]) return false
        }
        return true
    }

    private fun readUInt32Be(data: ByteArray, offset: Int): Long {
        return ByteBuffer.wrap(data, offset, 4).int.toLong() and 0xFFFF_FFFFL
    }

    private fun indexOfZero(data: ByteArray, start: Int, end: Int): Int? {
        for (i in start until end) {
            if (data[i] == 0.toByte()) return i
        }
        return null
    }

    private fun gunzipBounded(compressed: ByteArray, maxBytes: Int): ByteArray? {
        return runCatching {
            GZIPInputStream(ByteArrayInputStream(compressed)).use { gis ->
                readBounded(gis, maxBytes)
            }
        }.getOrNull()
    }

    private fun inflateBounded(compressed: ByteArray, maxBytes: Int): ByteArray? {
        return runCatching {
            InflaterInputStream(ByteArrayInputStream(compressed)).use { iis ->
                readBounded(iis, maxBytes)
            }
        }.getOrNull()
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
