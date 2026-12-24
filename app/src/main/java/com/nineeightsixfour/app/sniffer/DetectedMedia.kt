package com.nineeightsixfour.app.sniffer

enum class MediaType(val label: String) {
    HLS("HLS"),
    DASH("DASH"),
    DIRECT_VIDEO("MP4")
}

data class DetectedMedia(
    val url: String,
    val type: MediaType,
    val title: String,
    val pageUrl: String,
    val headers: Map<String, String>,
    val qualityLabel: String? = null,
    val detectedAt: Long = System.currentTimeMillis()
)
