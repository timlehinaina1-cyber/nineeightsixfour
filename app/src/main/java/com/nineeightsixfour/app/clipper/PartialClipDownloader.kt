package com.nineeightsixfour.app.clipper

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.nineeightsixfour.app.adblock.AdBlocker
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.nineeightsixfour.app.sniffer.DetectedMedia
import com.nineeightsixfour.app.sniffer.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OutputFormat(val ext: String, val mime: String, val label: String) {
    VIDEO_MP4("mp4", "video/mp4", "Video (.mp4)"),
    AUDIO_MP3("mp3", "audio/mpeg", "Audio (.mp3)"),
    AUDIO_M4A("m4a", "audio/mp4", "Audio (.m4a)")
}

data class ClipProgress(
    val message: String,
    val fraction: Float
)

data class ClipResult(
    val displayName: String,
    val savedLocation: String,
    val sizeBytes: Long
)

private class CorruptedImageSegmentException(message: String) : IllegalStateException(message)

class PartialClipDownloader(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun downloadClip(
        media: DetectedMedia,
        startMs: Long,
        endMs: Long,
        targetHeight: Int? = null,
        audioPlaylistUrl: String? = null,
        outputFormat: OutputFormat = OutputFormat.VIDEO_MP4,
        onProgress: (ClipProgress) -> Unit
    ): ClipResult {
        require(endMs > startMs) { "End time must be greater than start time" }

        val audioOnly = outputFormat != OutputFormat.VIDEO_MP4
        val workDir = File(context.cacheDir, "clip_${System.currentTimeMillis()}").apply { mkdirs() }
        val media3Ext = if (audioOnly) "m4a" else "mp4"
        val media3Output = File(workDir, "clipped.$media3Ext")

        try {
            val media3EndProgress = if (outputFormat == OutputFormat.AUDIO_MP3) 0.78f else 0.95f
            when (media.type) {
                MediaType.HLS -> {
                    val customResult = runCatching {
                        downloadHlsSection(
                            media = media,
                            startMs = startMs,
                            endMs = endMs,
                            targetHeight = if (audioOnly) null else targetHeight,
                            audioPlaylistUrl = audioPlaylistUrl,
                            audioOnly = audioOnly,
                            workDir = workDir,
                            outputFile = media3Output,
                            media3EndProgress = media3EndProgress,
                            onProgress = onProgress
                        )
                    }
                    if (customResult.isFailure) {
                        val customError = customResult.exceptionOrNull()
                        if (customError is CorruptedImageSegmentException) {
                            throw customError
                        }
                        // Clean any partial output file before attempting fallback
                        if (media3Output.exists()) media3Output.delete()

                        // Fallback to Media3's native HLS engine (same engine that plays the preview)
                        onProgress(ClipProgress("Switching to direct HLS clipper...", 0.15f))
                        val fallbackResult = runCatching {
                            runMedia3Clip(
                                sourceUri = Uri.parse(media.url),
                                headers = media.headers,
                                clipStartMs = startMs,
                                clipEndMs = endMs,
                                targetHeight = if (audioOnly) null else targetHeight,
                                audioOnly = audioOnly,
                                outputPath = media3Output.absolutePath,
                                progressStart = 0.15f,
                                progressEnd = media3EndProgress,
                                mimeType = MimeTypes.APPLICATION_M3U8,
                                onProgress = onProgress
                            )
                        }
                        if (fallbackResult.isFailure) {
                            val fbErr = fallbackResult.exceptionOrNull()
                            val detail = buildString {
                                append(customError?.message ?: "HLS segment download failed")
                                if (fbErr != null) {
                                    append(" | Fallback failed: ${fbErr.message ?: fbErr.javaClass.simpleName}")
                                }
                            }
                            throw IllegalStateException(detail, fbErr ?: customError)
                        }
                    }
                }
                MediaType.DASH, MediaType.DIRECT_VIDEO -> {
                    val label = if (audioOnly) "Extracting audio section..." else "Fetching & clipping selected section..."
                    onProgress(ClipProgress(label, 0.1f))
                    runMedia3Clip(
                        sourceUri = Uri.parse(media.url),
                        headers = media.headers,
                        clipStartMs = startMs,
                        clipEndMs = endMs,
                        targetHeight = if (audioOnly) null else targetHeight,
                        audioOnly = audioOnly,
                        outputPath = media3Output.absolutePath,
                        progressStart = 0.1f,
                        progressEnd = media3EndProgress,
                        mimeType = mimeTypeFor(media.type),
                        onProgress = onProgress
                    )
                }
            }

            val finalFile = if (outputFormat == OutputFormat.AUDIO_MP3) {
                onProgress(ClipProgress("Encoding to MP3 (192 kbps)...", 0.82f))
                val mp3File = File(workDir, "clipped.mp3")
                withContext(Dispatchers.Default) {
                    Mp3Converter.convertToMp3(media3Output, mp3File, workDir)
                }
                mp3File
            } else {
                media3Output
            }

            val targetFolder = if (audioOnly) "Music/nineeightsixfour" else "Movies/nineeightsixfour"
            onProgress(ClipProgress("Saving to $targetFolder...", 0.96f))
            val safeTitle = media.title.replace(Regex("""[^a-zA-Z0-9._ -]"""), "_").trim().ifBlank { "clip" }.take(36)
            val qualityTag = when {
                audioOnly -> "_audio"
                targetHeight != null -> "_${targetHeight}p"
                !media.qualityLabel.isNullOrBlank() -> "_${media.qualityLabel.substringBefore(" ")}"
                else -> ""
            }
            val fileName = "${safeTitle}${qualityTag}_${startMs / 1000}s-${endMs / 1000}s.${outputFormat.ext}"
            val savedPath = if (audioOnly) {
                saveToMusic(finalFile, fileName, outputFormat.mime)
            } else {
                saveToMovies(finalFile, fileName)
            }
            val size = finalFile.length()
            onProgress(ClipProgress("Saved $fileName", 1f))
            return ClipResult(fileName, savedPath, size)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private suspend fun downloadHlsSection(
        media: DetectedMedia,
        startMs: Long,
        endMs: Long,
        targetHeight: Int?,
        audioPlaylistUrl: String?,
        audioOnly: Boolean,
        workDir: File,
        outputFile: File,
        media3EndProgress: Float,
        onProgress: (ClipProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(ClipProgress("Parsing HLS playlist...", 0.05f))

        var resolvedAudioUrl = audioPlaylistUrl
        var playlist = HlsParser.fetchAndParse(httpClient, media.url, media.headers)
        if (playlist is HlsPlaylistResult.Master) {
            val best = if (audioOnly) {
                playlist.variants.lastOrNull() // smallest video if audio is muxed
            } else {
                playlist.variants.firstOrNull()
            } ?: error("No streams found in HLS master playlist")
            if (resolvedAudioUrl == null) resolvedAudioUrl = best.audioUrl
            playlist = HlsParser.fetchAndParse(httpClient, best.url, media.headers)
        }

        // Fast path: if audioOnly AND a dedicated HLS audio playlist exists, skip downloading video segments completely!
        if (audioOnly && resolvedAudioUrl != null) {
            val audioParsed = runCatching {
                HlsParser.fetchAndParse(httpClient, resolvedAudioUrl, media.headers)
            }.getOrNull()
            if (audioParsed is HlsPlaylistResult.Media && audioParsed.segments.isNotEmpty()) {
                val audioLocal = downloadSegmentsToLocalPlaylist(
                    mediaPlaylist = audioParsed,
                    headers = media.headers,
                    startMs = startMs,
                    endMs = endMs,
                    workDir = workDir,
                    prefix = "a",
                    playlistFileName = "local_audio.m3u8",
                    progressStart = 0.08f,
                    progressEnd = 0.60f,
                    label = "audio",
                    onProgress = onProgress
                )
                val localStartMs = (startMs - audioLocal.firstSegStartMs).coerceAtLeast(0L)
                val localEndMs = (endMs - audioLocal.firstSegStartMs).coerceAtLeast(localStartMs + 500L)
                onProgress(ClipProgress("Exporting audio (.m4a)...", 0.62f))
                runMedia3Clip(
                    sourceUri = Uri.fromFile(audioLocal.playlistFile),
                    headers = emptyMap(),
                    clipStartMs = localStartMs,
                    clipEndMs = localEndMs,
                    targetHeight = null,
                    audioOnly = true,
                    outputPath = outputFile.absolutePath,
                    progressStart = 0.62f,
                    progressEnd = media3EndProgress,
                    mimeType = MimeTypes.APPLICATION_M3U8,
                    onProgress = onProgress
                )
                return@withContext
            }
        }

        val mediaPlaylist = playlist as? HlsPlaylistResult.Media
            ?: error("Could not resolve HLS media playlist")

        val videoFile = downloadSegmentsToLocalPlaylist(
            mediaPlaylist = mediaPlaylist,
            headers = media.headers,
            startMs = startMs,
            endMs = endMs,
            workDir = workDir,
            prefix = "v",
            playlistFileName = "local_video.m3u8",
            progressStart = 0.08f,
            progressEnd = if (resolvedAudioUrl != null) 0.45f else 0.60f,
            label = "video",
            onProgress = onProgress
        )

        var sourcePlaylistFile = videoFile.playlistFile

        // If the HLS master specified a separate audio track, fetch ONLY the matching audio segments too
        if (resolvedAudioUrl != null) {
            runCatching {
                val audioParsed = HlsParser.fetchAndParse(httpClient, resolvedAudioUrl, media.headers)
                if (audioParsed is HlsPlaylistResult.Media && audioParsed.segments.isNotEmpty()) {
                    downloadSegmentsToLocalPlaylist(
                        mediaPlaylist = audioParsed,
                        headers = media.headers,
                        startMs = startMs,
                        endMs = endMs,
                        workDir = workDir,
                        prefix = "a",
                        playlistFileName = "local_audio.m3u8",
                        progressStart = 0.46f,
                        progressEnd = 0.60f,
                        label = "audio",
                        onProgress = onProgress
                    )
                    val masterFile = File(workDir, "local_master.m3u8")
                    masterFile.writeText(
                        """
                        #EXTM3U
                        #EXT-X-VERSION:7
                        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Audio",DEFAULT=YES,AUTOSELECT=YES,URI="local_audio.m3u8"
                        #EXT-X-STREAM-INF:BANDWIDTH=2000000,AUDIO="aud"
                        local_video.m3u8
                        """.trimIndent()
                    )
                    sourcePlaylistFile = masterFile
                }
            }
        }

        val localStartMs = (startMs - videoFile.firstSegStartMs).coerceAtLeast(0L)
        val localEndMs = (endMs - videoFile.firstSegStartMs).coerceAtLeast(localStartMs + 500L)

        onProgress(ClipProgress(if (audioOnly) "Extracting audio (.m4a)..." else "Trimming & muxing into MP4...", 0.62f))
        runMedia3Clip(
            sourceUri = Uri.fromFile(sourcePlaylistFile),
            headers = emptyMap(),
            clipStartMs = localStartMs,
            clipEndMs = localEndMs,
            targetHeight = targetHeight,
            audioOnly = audioOnly,
            outputPath = outputFile.absolutePath,
            progressStart = 0.62f,
            progressEnd = media3EndProgress,
            mimeType = MimeTypes.APPLICATION_M3U8,
            onProgress = onProgress
        )
    }

    private data class LocalPlaylistResult(
        val playlistFile: File,
        val firstSegStartMs: Long
    )

    private fun downloadSegmentsToLocalPlaylist(
        mediaPlaylist: HlsPlaylistResult.Media,
        headers: Map<String, String>,
        startMs: Long,
        endMs: Long,
        workDir: File,
        prefix: String,
        playlistFileName: String,
        progressStart: Float,
        progressEnd: Float,
        label: String,
        onProgress: (ClipProgress) -> Unit
    ): LocalPlaylistResult {
        val startSec = startMs / 1000.0
        val endSec = endMs / 1000.0

        val selected = mediaPlaylist.segments.filter { seg ->
            seg.endSec > startSec && seg.startSec < endSec
        }
        if (selected.isEmpty()) error("No HLS $label segments found in selected time range")

        val keyCache = HashMap<String, ByteArray>()
        val initMapCache = HashMap<String, String>()
        val localPlaylistLines = mutableListOf(
            "#EXTM3U",
            "#EXT-X-VERSION:7",
            "#EXT-X-TARGETDURATION:${mediaPlaylist.targetDuration}",
            "#EXT-X-PLAYLIST-TYPE:VOD",
            "#EXT-X-MEDIA-SEQUENCE:0"
        )

        val total = selected.size
        var lastWrittenMap: String? = null
        var writtenSegments = 0
        var corruptedImageCount = 0
        var lastSegmentError: Throwable? = null
        var firstWrittenSegStartMs: Long? = null

        selected.forEachIndexed { idx, seg ->
            val frac = progressStart + (idx.toFloat() / total) * (progressEnd - progressStart)
            onProgress(
                ClipProgress(
                    message = "Downloading $label segment ${idx + 1} of $total...",
                    fraction = frac
                )
            )

            val segResult = runCatching {
                val mapUrl = seg.initMapUrl
                var localMapNameForSeg: String? = null
                if (mapUrl != null) {
                    val localMapName = initMapCache.getOrPut(mapUrl) {
                        val name = "${prefix}_init_${initMapCache.size}.mp4"
                        val bytes = fetchBytes(mapUrl, headers, fallbackQuery = mediaPlaylist.playlistQuery)
                        File(workDir, name).writeBytes(bytes)
                        name
                    }
                    localMapNameForSeg = localMapName
                }

                var segBytes = fetchBytes(
                    url = seg.url,
                    headers = headers,
                    byteRangeLength = seg.byteRangeLength,
                    byteRangeOffset = seg.byteRangeOffset,
                    fallbackQuery = mediaPlaylist.playlistQuery
                )

                val key = seg.key
                if (key != null && key.method == "AES-128" && key.uri != null) {
                    val keyBytes = keyCache.getOrPut(key.uri) {
                        fetchBytes(key.uri, headers, fallbackQuery = mediaPlaylist.playlistQuery)
                    }
                    segBytes = decryptAes128(segBytes, keyBytes, key.ivHex, seg.mediaSequence)
                }

                // Unwrap PNG-disguised MPEG-TS segments (KWP1 / TIKTIKPX / iTXt / PNG-prefixed TS)
                segBytes = PngSegmentUnwrapper.unwrapIfPng(segBytes)

                if (PngSegmentUnwrapper.isUndecodedImage(segBytes)) {
                    corruptedImageCount++
                    throw CorruptedImageSegmentException(
                        "This server's CDN returned corrupted image files (png2jpeg) instead of video — try switching to another video server on the page."
                    )
                }

                val ext = if (mapUrl != null) "m4s" else "ts"
                val segFileName = "${prefix}_seg_${idx}.$ext"
                File(workDir, segFileName).writeBytes(segBytes)

                if (localMapNameForSeg != null && localMapNameForSeg != lastWrittenMap) {
                    localPlaylistLines.add("""#EXT-X-MAP:URI="$localMapNameForSeg"""")
                    lastWrittenMap = localMapNameForSeg
                }
                localPlaylistLines.add("#EXTINF:${seg.durationSec},")
                localPlaylistLines.add(segFileName)
                if (firstWrittenSegStartMs == null) {
                    firstWrittenSegStartMs = (seg.startSec * 1000.0).toLong()
                }
                writtenSegments++
            }

            segResult.onFailure { err ->
                lastSegmentError = err
                Log.w(
                    "NineEightSixFour",
                    "Skipping failed segment ${idx + 1}/$total (${seg.url}): ${err.message}"
                )
            }
        }

        if (writtenSegments == 0) {
            if (corruptedImageCount > 0) {
                throw CorruptedImageSegmentException(
                    "This server's CDN returned corrupted image files (png2jpeg) instead of video — try switching to another video server on the page."
                )
            }
            throw lastSegmentError ?: IllegalStateException("All HLS $label segments failed")
        }

        if (corruptedImageCount > 0 && writtenSegments < total) {
            Log.w("NineEightSixFour", "Skipped $corruptedImageCount corrupted image segment(s) (kept $writtenSegments/$total)")
        }

        localPlaylistLines.add("#EXT-X-ENDLIST")
        val localPlaylistFile = File(workDir, playlistFileName)
        localPlaylistFile.writeText(localPlaylistLines.joinToString("\n"))

        val firstSegStartMs = firstWrittenSegStartMs ?: (selected.first().startSec * 1000.0).toLong()
        return LocalPlaylistResult(localPlaylistFile, firstSegStartMs)
    }

    @OptIn(UnstableApi::class)
    private suspend fun runMedia3Clip(
        sourceUri: Uri,
        headers: Map<String, String>,
        clipStartMs: Long,
        clipEndMs: Long,
        targetHeight: Int?,
        audioOnly: Boolean,
        outputPath: String,
        progressStart: Float,
        progressEnd: Float,
        mimeType: String? = null,
        onProgress: (ClipProgress) -> Unit
    ) = withContext(Dispatchers.Main) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (headers.isNotEmpty()) {
                    setDefaultRequestProperties(headers)
                }
            }
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val mediaItem = MediaItem.Builder()
            .setUri(sourceUri)
            .apply {
                if (!mimeType.isNullOrBlank()) {
                    setMimeType(mimeType)
                }
            }
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clipStartMs)
                    .setEndPositionMs(clipEndMs)
                    .build()
            )
            .build()

        val editedMediaItem = EditedMediaItem.Builder(mediaItem)
            .apply {
                if (audioOnly) {
                    setRemoveVideo(true)
                } else if (targetHeight != null) {
                    setEffects(
                        Effects(
                            emptyList(),
                            listOf(Presentation.createForHeight(targetHeight))
                        )
                    )
                }
            }
            .build()

        var finished = false
        val transformer = Transformer.Builder(context)
            .setAssetLoaderFactory(
                androidx.media3.transformer.ExoPlayerAssetLoader.Factory(
                    context,
                    androidx.media3.transformer.DefaultDecoderFactory.Builder(context).build(),
                    androidx.media3.common.util.Clock.DEFAULT,
                    mediaSourceFactory
                )
            )
            .build()

        val progressHolder = ProgressHolder()

        suspendCancellableCoroutine<Unit> { cont ->
            transformer.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finished = true
                    if (cont.isActive) cont.resume(Unit)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    finished = true
                    if (cont.isActive) cont.resumeWithException(exportException)
                }
            })

            transformer.start(editedMediaItem, outputPath)

            cont.invokeOnCancellation {
                transformer.cancel()
            }

            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            val pollRunnable = object : Runnable {
                override fun run() {
                    if (finished || !cont.isActive) return
                    val state = transformer.getProgress(progressHolder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val p = progressHolder.progress / 100f
                        val mapped = progressStart + p * (progressEnd - progressStart)
                        val label = when {
                            audioOnly -> "Exporting audio (.m4a)"
                            targetHeight != null -> "Exporting MP4 (${targetHeight}p)"
                            else -> "Exporting MP4"
                        }
                        onProgress(ClipProgress("$label ${progressHolder.progress}%...", mapped))
                    }
                    handler.postDelayed(this, 250)
                }
            }
            handler.postDelayed(pollRunnable, 250)
        }
    }

    private fun mimeTypeFor(type: MediaType): String = when (type) {
        MediaType.HLS -> MimeTypes.APPLICATION_M3U8
        MediaType.DASH -> MimeTypes.APPLICATION_MPD
        MediaType.DIRECT_VIDEO -> MimeTypes.VIDEO_MP4
    }

    private fun fetchBytes(
        url: String,
        headers: Map<String, String>,
        byteRangeLength: Long? = null,
        byteRangeOffset: Long? = null,
        fallbackQuery: String? = null
    ): ByteArray {
        val refererHost = headers.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            ?.let { runCatching { URI(it).host }.getOrNull() }
        val userAgent = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value

        fun isCrossOriginCookie(targetUrl: String): Boolean {
            if (refererHost.isNullOrBlank()) return false
            val targetHost = runCatching { URI(targetUrl).host }.getOrNull() ?: return false
            val refBase = AdBlocker.baseDomain(refererHost)
            val tgtBase = AdBlocker.baseDomain(targetHost)
            return refBase.isNotEmpty() && tgtBase.isNotEmpty() && refBase != tgtBase
        }

        fun buildRequest(targetUrl: String, cleanHeadersOnly: Boolean): Request {
            val reqBuilder = Request.Builder().url(targetUrl)
            if (cleanHeadersOnly) {
                if (!userAgent.isNullOrBlank()) {
                    reqBuilder.header("User-Agent", userAgent)
                }
            } else {
                val stripCookie = isCrossOriginCookie(targetUrl)
                headers.forEach { (k, v) ->
                    if (k.equals("Range", ignoreCase = true)) return@forEach
                    if (stripCookie && k.equals("Cookie", ignoreCase = true)) return@forEach
                    reqBuilder.header(k, v)
                }
            }
            if (byteRangeLength != null && byteRangeLength > 0L) {
                val start = (byteRangeOffset ?: 0L).coerceAtLeast(0L)
                val end = start + byteRangeLength - 1L
                reqBuilder.header("Range", "bytes=$start-$end")
            }
            return reqBuilder.build()
        }

        fun shortTarget(targetUrl: String): String {
            return runCatching {
                val u = URI(targetUrl)
                val path = (u.rawPath ?: "").take(48)
                "${u.host}$path"
            }.getOrDefault(targetUrl.take(64))
        }

        var lastCode = 0
        var lastUrl = url

        // Attempt 1: normal headers (with cross-origin Cookie stripped)
        httpClient.newCall(buildRequest(url, cleanHeadersOnly = false)).execute().use { resp ->
            if (resp.isSuccessful || resp.code == 206) {
                return resp.body?.bytes() ?: error("Empty response body")
            }
            lastCode = resp.code
            lastUrl = resp.request.url.toString()
        }

        if (lastCode == 403 || lastCode == 404) {
            // Attempt 2: append playlist query tokens if segment has none (signed CDNs)
            if (!fallbackQuery.isNullOrBlank() && !url.contains("?")) {
                val retryUrl = "$url?$fallbackQuery"
                httpClient.newCall(buildRequest(retryUrl, cleanHeadersOnly = false)).execute().use { retryResp ->
                    if (retryResp.isSuccessful || retryResp.code == 206) {
                        return retryResp.body?.bytes() ?: error("Empty response body")
                    }
                    lastCode = retryResp.code
                    lastUrl = retryResp.request.url.toString()
                }
            }

            // Attempt 3: clean headers (User-Agent only — strips foreign Referer/Origin/Cookie)
            httpClient.newCall(buildRequest(url, cleanHeadersOnly = true)).execute().use { cleanResp ->
                if (cleanResp.isSuccessful || cleanResp.code == 206) {
                    return cleanResp.body?.bytes() ?: error("Empty response body")
                }
                lastCode = cleanResp.code
                lastUrl = cleanResp.request.url.toString()
            }
        }

        Log.e("NineEightSixFour", "HTTP $lastCode downloading segment: $lastUrl")
        error("HTTP $lastCode downloading segment (${shortTarget(lastUrl)})")
    }

    private fun decryptAes128(
        encrypted: ByteArray,
        key: ByteArray,
        ivHex: String?,
        mediaSequence: Long
    ): ByteArray {
        val iv = ByteArray(16)
        if (!ivHex.isNullOrBlank()) {
            val clean = ivHex.padStart(32, '0').takeLast(32)
            for (i in 0 until 16) {
                iv[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } else {
            ByteBuffer.wrap(iv).putLong(8, mediaSequence)
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(encrypted)
    }

    private fun saveToMusic(sourceFile: File, displayName: String, mimeType: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/nineeightsixfour")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore audio entry")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input -> input.copyTo(out) }
            } ?: error("Failed to open MediaStore audio output stream")
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Music/nineeightsixfour/$displayName"
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "nineeightsixfour"
            ).apply { mkdirs() }
            val dest = File(dir, displayName)
            FileInputStream(sourceFile).use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            dest.absolutePath
        }
    }

    private fun saveToMovies(sourceFile: File, displayName: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/nineeightsixfour")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore entry")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input -> input.copyTo(out) }
            } ?: error("Failed to open MediaStore output stream")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Movies/nineeightsixfour/$displayName"
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "nineeightsixfour"
            ).apply { mkdirs() }
            val dest = File(dir, displayName)
            FileInputStream(sourceFile).use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            dest.absolutePath
        }
    }
}
