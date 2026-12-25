package com.nineeightsixfour.app.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.nineeightsixfour.app.clipper.*
import com.nineeightsixfour.app.sniffer.DetectedMedia
import com.nineeightsixfour.app.sniffer.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private data class OutputResolutionOption(val label: String, val height: Int?)

private val outputResolutionOptions = listOf(
    OutputResolutionOption("Original", null),
    OutputResolutionOption("1080p", 1080),
    OutputResolutionOption("720p", 720),
    OutputResolutionOption("480p", 480),
    OutputResolutionOption("360p", 360)
)

@OptIn(UnstableApi::class)
@Composable
fun ClipTrimmerSheet(
    media: DetectedMedia,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloader = remember { PartialClipDownloader(context) }

    var activeMedia by remember(media) { mutableStateOf(media) }
    var hlsVariants by remember(media) { mutableStateOf<List<HlsVariant>>(emptyList()) }
    var selectedVariant by remember(media) { mutableStateOf<HlsVariant?>(null) }
    var selectedOutputHeight by remember(media) { mutableStateOf<Int?>(null) }
    var outputFormat by remember(media) { mutableStateOf(OutputFormat.VIDEO_MP4) }
    val audioOnly = outputFormat != OutputFormat.VIDEO_MP4

    var durationMs by remember(media) { mutableLongStateOf(0L) }
    var currentPosMs by remember(media) { mutableLongStateOf(0L) }
    var startMs by remember(media) { mutableLongStateOf(0L) }
    var endMs by remember(media) { mutableLongStateOf(30_000L) }
    var rangeInitialized by remember(media) { mutableStateOf(false) }

    var isDownloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ClipProgress?>(null) }
    var result by remember { mutableStateOf<ClipResult?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var previewError by remember(media) { mutableStateOf<String?>(null) }

    // Fetch HLS master variants & total duration upfront if HLS
    LaunchedEffect(media) {
        if (media.type == MediaType.HLS) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val client = OkHttpClient.Builder()
                        .connectTimeout(15, TimeUnit.SECONDS)
                        .readTimeout(15, TimeUnit.SECONDS)
                        .build()
                    when (val parsed = HlsParser.fetchAndParse(client, media.url, media.headers)) {
                        is HlsPlaylistResult.Master -> {
                            hlsVariants = parsed.variants
                            parsed.variants.firstOrNull()?.let { first ->
                                selectedVariant = first
                                activeMedia = media.copy(url = first.url, qualityLabel = first.label)
                                val sub = HlsParser.fetchAndParse(client, first.url, media.headers)
                                if (sub is HlsPlaylistResult.Media && sub.totalDurationSec > 0) {
                                    val ms = (sub.totalDurationSec * 1000).toLong()
                                    if (durationMs <= 0L) {
                                        durationMs = ms
                                        if (!rangeInitialized) {
                                            endMs = ms.coerceAtMost(30_000L).coerceAtLeast(1_000L)
                                            rangeInitialized = true
                                        }
                                    }
                                }
                            }
                        }
                        is HlsPlaylistResult.Media -> {
                            if (parsed.totalDurationSec > 0) {
                                val ms = (parsed.totalDurationSec * 1000).toLong()
                                if (durationMs <= 0L) {
                                    durationMs = ms
                                    if (!rangeInitialized) {
                                        endMs = ms.coerceAtMost(30_000L).coerceAtLeast(1_000L)
                                        rangeInitialized = true
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Keep ExoPlayer pointed at the master URL when an HLS variant has separate audio
    // so preview stays audible while PartialClipDownloader fetches the chosen variant + audio.
    val previewUrl = if (media.type == MediaType.HLS && selectedVariant?.audioUrl != null) {
        media.url
    } else {
        activeMedia.url
    }

    val previewMimeType = when (media.type) {
        MediaType.HLS -> MimeTypes.APPLICATION_M3U8
        MediaType.DASH -> MimeTypes.APPLICATION_MPD
        MediaType.DIRECT_VIDEO -> MimeTypes.VIDEO_MP4
    }

    // Preview ExoPlayer using exact captured WebView headers + explicit MIME type
    val exoPlayer = remember(previewUrl) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(activeMedia.headers)
        val previewItem = MediaItem.Builder()
            .setUri(Uri.parse(previewUrl))
            .setMimeType(previewMimeType)
            .build()
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build().apply {
                setMediaItem(previewItem)
                prepare()
                playWhenReady = false
            }
    }

    DisposableEffect(exoPlayer) {
        previewError = null
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val dur = exoPlayer.duration
                if (dur > 0 && dur != androidx.media3.common.C.TIME_UNSET) {
                    durationMs = dur
                    if (!rangeInitialized) {
                        startMs = 0L
                        endMs = dur.coerceAtMost(30_000L).coerceAtLeast(1_000L)
                        rangeInitialized = true
                    } else if (endMs > dur) {
                        endMs = dur
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                previewError = "Preview unavailable (${error.errorCodeName}) — you can still try downloading"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration
            if (dur > 0 && dur != androidx.media3.common.C.TIME_UNSET && durationMs <= 0L) {
                durationMs = dur
                if (!rangeInitialized) {
                    endMs = dur.coerceAtMost(30_000L).coerceAtLeast(1_000L)
                    rangeInitialized = true
                }
            }
            delay(300)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${media.type.label} • ${if (durationMs > 0) formatMs(durationMs) else "Loading duration..."}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDismiss, enabled = !isDownloading) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
        }

        // Live preview player
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { it.player = exoPlayer }
        )

        previewError?.let { pErr ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    text = pErr,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        // Output format: Video (.mp4) vs Audio (.mp3) vs Audio (.m4a)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutputFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = outputFormat == fmt,
                    enabled = !isDownloading,
                    onClick = { outputFormat = fmt },
                    leadingIcon = {
                        Icon(
                            imageVector = if (fmt == OutputFormat.VIDEO_MP4) Icons.Default.Videocam else Icons.Default.Audiotrack,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(fmt.label) }
                )
            }
        }

        // Quality selector (only shown when downloading video)
        if (!audioOnly) {
            if (hlsVariants.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Stream Quality (native HLS renditions)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        hlsVariants.forEach { variant ->
                            FilterChip(
                                selected = selectedVariant?.url == variant.url,
                                enabled = !isDownloading,
                                onClick = {
                                    selectedVariant = variant
                                    selectedOutputHeight = null
                                    activeMedia = media.copy(url = variant.url, qualityLabel = variant.label)
                                },
                                label = { Text(variant.label) }
                            )
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Download Quality",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        outputResolutionOptions.forEach { opt ->
                            FilterChip(
                                selected = selectedOutputHeight == opt.height,
                                enabled = !isDownloading,
                                onClick = { selectedOutputHeight = opt.height },
                                label = { Text(opt.label) }
                            )
                        }
                    }
                }
            }
        }

        // Range slider
        val maxSlider = durationMs.coerceAtLeast(60_000L).toFloat()
        val safeStart = startMs.coerceIn(0L, maxSlider.toLong() - 1000L).toFloat()
        val safeEnd = endMs.coerceIn(safeStart.toLong() + 1000L, maxSlider.toLong()).toFloat()

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Start: ${formatMs(safeStart.toLong())}", fontWeight = FontWeight.Medium)
                Text(
                    "Clip: ${formatMs((safeEnd - safeStart).toLong())}",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text("End: ${formatMs(safeEnd.toLong())}", fontWeight = FontWeight.Medium)
            }

            RangeSlider(
                value = safeStart..safeEnd,
                onValueChange = { range ->
                    val newStart = range.start.toLong()
                    val newEnd = range.endInclusive.toLong().coerceAtLeast(newStart + 1000L)
                    if (newStart != startMs) exoPlayer.seekTo(newStart)
                    startMs = newStart
                    endMs = newEnd
                },
                valueRange = 0f..maxSlider,
                enabled = !isDownloading
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    enabled = !isDownloading,
                    onClick = {
                        val pos = currentPosMs
                        startMs = pos
                        if (endMs <= pos + 1000L) {
                            endMs = (pos + 15_000L).coerceAtMost(maxSlider.toLong())
                        }
                    }
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Set Start (${formatMs(currentPosMs)})", maxLines = 1)
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    enabled = !isDownloading,
                    onClick = {
                        val pos = currentPosMs.coerceAtLeast(startMs + 1000L)
                        endMs = pos
                    }
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Set End (${formatMs(currentPosMs)})", maxLines = 1)
                }
            }
        }

        // Progress / Result / Error
        progress?.let { p ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { p.fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(p.message, style = MaterialTheme.typography.bodySmall)
            }
        }

        result?.let { r ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(if (audioOnly) "Audio saved!" else "Clip saved!", fontWeight = FontWeight.Bold)
                    Text(
                        "${r.savedLocation} (${formatBytes(r.sizeBytes)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        errorMsg?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    text = err,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        val chosenQualityText = selectedVariant?.label?.substringBefore(" ")
            ?: selectedOutputHeight?.let { "${it}p" }
            ?: "Original"

        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !isDownloading && endMs > startMs,
            onClick = {
                exoPlayer.pause()
                isDownloading = true
                errorMsg = null
                result = null
                scope.launch {
                    runCatching {
                        downloader.downloadClip(
                            media = activeMedia,
                            startMs = startMs,
                            endMs = endMs,
                            targetHeight = selectedOutputHeight,
                            audioPlaylistUrl = selectedVariant?.audioUrl,
                            outputFormat = outputFormat,
                            onProgress = { p -> progress = p }
                        )
                    }.onSuccess { clipRes ->
                        result = clipRes
                    }.onFailure { t ->
                        errorMsg = t.message ?: "Failed to process clip"
                    }
                    isDownloading = false
                }
            }
        ) {
            Icon(if (audioOnly) Icons.Default.Audiotrack else Icons.Default.Download, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    isDownloading && audioOnly -> "Extracting ${outputFormat.ext.uppercase()}..."
                    isDownloading -> "Downloading Section..."
                    audioOnly -> "Extract Audio .${outputFormat.ext} (${formatMs(endMs - startMs)})"
                    else -> "Download $chosenQualityText (${formatMs(endMs - startMs)})"
                }
            )
        }
    }
}

fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) "%.1f MB".format(mb) else "${bytes / 1024} KB"
}
