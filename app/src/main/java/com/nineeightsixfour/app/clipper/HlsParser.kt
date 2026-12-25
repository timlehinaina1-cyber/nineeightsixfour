package com.nineeightsixfour.app.clipper

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI

data class HlsVariant(
    val url: String,
    val label: String,
    val height: Int?,
    val bandwidth: Long,
    val audioUrl: String? = null
)

data class HlsKey(
    val method: String,
    val uri: String?,
    val ivHex: String?
)

data class HlsSegment(
    val index: Int,
    val url: String,
    val durationSec: Double,
    val startSec: Double,
    val endSec: Double,
    val key: HlsKey?,
    val initMapUrl: String?,
    val mediaSequence: Long,
    val byteRangeLength: Long? = null,
    val byteRangeOffset: Long? = null
)

sealed class HlsPlaylistResult {
    data class Master(val variants: List<HlsVariant>) : HlsPlaylistResult()
    data class Media(
        val segments: List<HlsSegment>,
        val totalDurationSec: Double,
        val targetDuration: Int,
        val playlistQuery: String? = null
    ) : HlsPlaylistResult()
}

object HlsParser {

    fun fetchAndParse(
        client: OkHttpClient,
        playlistUrl: String,
        headers: Map<String, String>
    ): HlsPlaylistResult {
        val reqBuilder = Request.Builder().url(playlistUrl)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val (finalUrl, body) = client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} fetching playlist")
            resp.request.url.toString() to resp.body?.string().orEmpty()
        }
        return parse(finalUrl, body)
    }

    fun parse(baseUrl: String, content: String): HlsPlaylistResult {
        val lines = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF") }

        if (isMaster) {
            // Map AUDIO GROUP-ID -> audio playlist URL (prefer DEFAULT=YES)
            val audioGroups = HashMap<String, String>()
            for (line in lines) {
                if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO")) {
                    val attrs = line.substringAfter(":")
                    val groupId = Regex("""GROUP-ID="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: continue
                    val uri = Regex("""URI="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: continue
                    val isDefault = attrs.contains("DEFAULT=YES")
                    if (isDefault || !audioGroups.containsKey(groupId)) {
                        audioGroups[groupId] = resolveUrl(baseUrl, uri)
                    }
                }
            }

            val variants = mutableListOf<HlsVariant>()
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val attrs = line.substringAfter(":")
                    val resolution = Regex("""RESOLUTION=(\d+x\d+)""").find(attrs)?.groupValues?.get(1)
                    val height = resolution?.substringAfter('x')?.toIntOrNull()
                    val bandwidth = Regex("""BANDWIDTH=(\d+)""").find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val audioGroup = Regex("""AUDIO="([^"]+)"""").find(attrs)?.groupValues?.get(1)
                    val audioUrl = audioGroup?.let { audioGroups[it] }

                    var nextIdx = i + 1
                    while (nextIdx < lines.size && lines[nextIdx].startsWith("#")) nextIdx++
                    if (nextIdx < lines.size) {
                        val variantUrl = resolveUrl(baseUrl, lines[nextIdx])
                        val label = buildString {
                            if (height != null) {
                                append("${height}p")
                            } else {
                                append("Stream")
                            }
                            if (bandwidth > 0) {
                                val mbps = bandwidth / 1_000_000.0
                                if (mbps >= 1.0) {
                                    append(" • %.1f Mbps".format(mbps))
                                } else {
                                    append(" • ${bandwidth / 1000} kbps")
                                }
                            }
                        }
                        variants.add(HlsVariant(variantUrl, label, height, bandwidth, audioUrl))
                        i = nextIdx
                    }
                }
                i++
            }
            return HlsPlaylistResult.Master(
                variants
                    .distinctBy { it.url }
                    .sortedWith(compareByDescending<HlsVariant> { it.height ?: 0 }.thenByDescending { it.bandwidth })
            )
        }

        val segments = mutableListOf<HlsSegment>()
        var currentKey: HlsKey? = null
        var currentInitMap: String? = null
        var mediaSequence = 0L
        var targetDuration = 10
        var elapsed = 0.0
        var pendingDuration: Double? = null
        var pendingByteRangeLength: Long? = null
        var pendingByteRangeOffset: Long? = null
        val lastOffsetByUri = HashMap<String, Long>()
        var segIndex = 0
        val playlistQuery = baseUrl.toHttpUrlOrNull()?.encodedQuery?.takeIf { it.isNotBlank() }

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    targetDuration = line.substringAfter(":").trim().toIntOrNull() ?: 10
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = line.substringAfter(":")
                    val method = Regex("""METHOD=([A-Z0-9-]+)""").find(attrs)?.groupValues?.get(1) ?: "NONE"
                    val uri = Regex("""URI="([^"]+)"""").find(attrs)?.groupValues?.get(1)?.let { resolveUrl(baseUrl, it) }
                    val iv = Regex("""IV=0[xX]([0-9a-fA-F]+)""").find(attrs)?.groupValues?.get(1)
                    currentKey = if (method == "NONE") null else HlsKey(method, uri, iv)
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val attrs = line.substringAfter(":")
                    val uri = Regex("""URI="([^"]+)"""").find(attrs)?.groupValues?.get(1)
                    if (uri != null) {
                        currentInitMap = resolveUrl(baseUrl, uri)
                    }
                }
                line.startsWith("#EXTINF:") -> {
                    pendingDuration = line.substringAfter(":").substringBefore(",").trim().toDoubleOrNull() ?: 0.0
                }
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    val spec = line.substringAfter(":").trim()
                    val lenPart = spec.substringBefore("@").trim()
                    val offPart = if (spec.contains("@")) spec.substringAfter("@").trim() else null
                    pendingByteRangeLength = lenPart.toLongOrNull()
                    pendingByteRangeOffset = offPart?.toLongOrNull()
                }
                !line.startsWith("#") && pendingDuration != null -> {
                    val dur = pendingDuration
                    val url = resolveUrl(baseUrl, line)
                    val brLen = pendingByteRangeLength
                    val brOffset = if (brLen != null) {
                        val resolvedOffset = pendingByteRangeOffset ?: lastOffsetByUri[url] ?: 0L
                        lastOffsetByUri[url] = resolvedOffset + brLen
                        resolvedOffset
                    } else {
                        null
                    }
                    segments.add(
                        HlsSegment(
                            index = segIndex,
                            url = url,
                            durationSec = dur,
                            startSec = elapsed,
                            endSec = elapsed + dur,
                            key = currentKey,
                            initMapUrl = currentInitMap,
                            mediaSequence = mediaSequence + segIndex,
                            byteRangeLength = brLen,
                            byteRangeOffset = brOffset
                        )
                    )
                    elapsed += dur
                    segIndex++
                    pendingDuration = null
                    pendingByteRangeLength = null
                    pendingByteRangeOffset = null
                }
            }
        }

        return HlsPlaylistResult.Media(
            segments = segments,
            totalDurationSec = elapsed,
            targetDuration = targetDuration,
            playlistQuery = playlistQuery
        )
    }

    fun resolveUrl(baseUrl: String, relative: String): String {
        val clean = relative.trim()
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
        baseUrl.toHttpUrlOrNull()?.resolve(clean)?.toString()?.let { return it }
        return runCatching { URI(baseUrl).resolve(clean).toString() }.getOrDefault(clean)
    }
}
