package com.nineeightsixfour.app.sniffer

import android.net.Uri
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit

object MediaProbe {

    private const val MAX_PROBED_URLS = 512
    private const val MIN_DIRECT_VIDEO_BYTES = 150_000L // Filter out tiny video ads / tracking pixels
    private const val MIN_TS_CHUNK_BYTES = 2_000_000L

    private val probeDispatcher = Dispatcher().apply {
        maxRequests = 4
        maxRequestsPerHost = 2
    }

    private val probeClient = OkHttpClient.Builder()
        .dispatcher(probeDispatcher)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // Bounded insertion-order set to avoid re-probing the same URL
    private val probedUrls: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(128, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                    return size > MAX_PROBED_URLS
                }
            }
        )
    )

    fun resetCache() {
        probedUrls.clear()
    }

    fun probeAsync(
        url: String,
        headers: Map<String, String>,
        pageUrl: String,
        pageTitle: String,
        onDetected: (DetectedMedia) -> Unit
    ) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        if (!probedUrls.add(url)) return

        val reqBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-511")

        headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) &&
                !k.equals("Accept-Encoding", ignoreCase = true)
            ) {
                reqBuilder.header(k, v)
            }
        }

        probeClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Ignore failed probes quietly
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) return

                    val finalUrl = resp.request.url.toString()
                    val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
                    val totalSize = parseTotalLength(resp)
                    val firstBytes = runCatching {
                        val source = resp.body?.source() ?: return@runCatching ByteArray(0)
                        source.request(512)
                        val count = source.buffer.size.coerceAtMost(512L).toInt()
                        if (count > 0) source.buffer.snapshot(count).toByteArray() else ByteArray(0)
                    }.getOrDefault(ByteArray(0))

                    val mediaType = classifyResponse(contentType, firstBytes, totalSize) ?: return

                    // Also mark the final redirected URL as probed
                    probedUrls.add(finalUrl)

                    val title = cleanTitle(pageTitle, finalUrl)
                    val detected = DetectedMedia(
                        url = finalUrl,
                        type = mediaType,
                        title = title,
                        pageUrl = pageUrl,
                        headers = headers
                    )
                    onDetected(detected)
                }
            }
        })
    }

    internal fun classifyResponse(
        contentType: String,
        firstBytes: ByteArray,
        totalSize: Long?
    ): MediaType? {
        val ct = contentType.lowercase()

        // 1. Check Content-Type header
        if (ct.contains("mpegurl") || ct.contains("x-mpegurl") || ct.contains("vnd.apple.mpegurl")) {
            return MediaType.HLS
        }
        if (ct.contains("dash+xml")) {
            return MediaType.DASH
        }

        // 2. Check magic bytes (handles fake extensions like .jpg / .txt / .html serving playlists or MP4)
        if (firstBytes.isNotEmpty()) {
            val textPrefix = runCatching {
                String(firstBytes, Charsets.UTF_8).trimStart()
            }.getOrDefault("")

            if (textPrefix.startsWith("#EXTM3U")) {
                return MediaType.HLS
            }
            if (textPrefix.startsWith("<MPD") || (textPrefix.startsWith("<?xml") && textPrefix.contains("<MPD"))) {
                return MediaType.DASH
            }
            // MP4 / ISO BMFF: bytes 4..7 == "ftyp"
            if (firstBytes.size >= 8 &&
                firstBytes[4] == 'f'.code.toByte() &&
                firstBytes[5] == 't'.code.toByte() &&
                firstBytes[6] == 'y'.code.toByte() &&
                firstBytes[7] == 'p'.code.toByte()
            ) {
                if (totalSize != null && totalSize in 1 until MIN_DIRECT_VIDEO_BYTES) return null
                return MediaType.DIRECT_VIDEO
            }
            // WebM / Matroska EBML header: 0x1A 0x45 0xDF 0xA3
            if (firstBytes.size >= 4 &&
                firstBytes[0] == 0x1A.toByte() &&
                firstBytes[1] == 0x45.toByte() &&
                firstBytes[2] == 0xDF.toByte() &&
                firstBytes[3] == 0xA3.toByte()
            ) {
                if (totalSize != null && totalSize in 1 until MIN_DIRECT_VIDEO_BYTES) return null
                return MediaType.DIRECT_VIDEO
            }
        }

        // 3. Fallback to video/* Content-Type
        if (ct.startsWith("video/")) {
            val isTs = ct.contains("mp2t") || ct.contains("mpeg-ts")
            if (isTs) {
                // Skip individual HLS .ts chunks; only accept if > 2MB
                if (totalSize == null || totalSize < MIN_TS_CHUNK_BYTES) return null
            } else {
                if (totalSize != null && totalSize in 1 until MIN_DIRECT_VIDEO_BYTES) return null
            }
            return MediaType.DIRECT_VIDEO
        }

        return null
    }

    private fun parseTotalLength(resp: Response): Long? {
        val contentRange = resp.header("Content-Range")
        if (!contentRange.isNullOrBlank()) {
            val totalPart = contentRange.substringAfter('/', "").trim()
            if (totalPart.isNotEmpty() && totalPart != "*") {
                totalPart.toLongOrNull()?.let { return it }
            }
        }
        return resp.header("Content-Length")?.trim()?.toLongOrNull()
    }

    private fun cleanTitle(pageTitle: String, fallbackUrl: String): String {
        val trimmed = pageTitle.trim()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("http")) {
            return trimmed.take(80)
        }
        val segment = runCatching { Uri.parse(fallbackUrl).lastPathSegment.orEmpty() }.getOrDefault("")
        return segment.ifBlank { "Video" }.take(80)
    }
}
