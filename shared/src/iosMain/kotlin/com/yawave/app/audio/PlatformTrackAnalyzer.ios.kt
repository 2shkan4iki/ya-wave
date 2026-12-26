@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.audio

import com.yawave.app.network.HttpClientFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlin.coroutines.coroutineContext
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.refTo
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVLinearPCMIsNonInterleavedKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusFailed
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.tracksWithMediaType
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.CoreMedia.kCMBlockBufferNoErr
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite

actual object PlatformTrackAnalyzer {
    private const val ANALYSIS_TIMEOUT_MS = 25_000L
    private const val MAX_DOWNLOAD_BYTES = 40L * 1024L * 1024L
    private const val TARGET_SAMPLE_RATE = 8000
    private const val MIN_DECODED_DURATION_SEC = 3f
    private const val BUFFER_CHUNK_SIZE = 16_384

    private val httpClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = ANALYSIS_TIMEOUT_MS
            }
        }
    }

    private val analyzeCacheDir: String? by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(
            NSCachesDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: return@lazy null
        val dir = "$caches/ya-wave-dj-analyze"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        dir
    }

    actual suspend fun analyzeTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile? {
        if (urlOrPath.isBlank()) return null

        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                var tempDownloadPath: String? = null
                var reader: AVAssetReader? = null
                try {
                    val fileUrl: NSURL = when {
                        urlOrPath.startsWith("/") -> NSURL.fileURLWithPath(urlOrPath)
                        urlOrPath.startsWith("file://", ignoreCase = true) -> {
                            NSURL.URLWithString(urlOrPath)
                                ?: NSURL.fileURLWithPath(urlOrPath.removePrefix("file://"))
                        }
                        urlOrPath.startsWith("http://", ignoreCase = true) ||
                            urlOrPath.startsWith("https://", ignoreCase = true) -> {
                            val downloaded = downloadToTempFile(
                                trackId = trackId,
                                url = urlOrPath,
                                userAgent = userAgent,
                            ) ?: return@withTimeoutOrNull null
                            tempDownloadPath = downloaded
                            NSURL.fileURLWithPath(downloaded)
                        }
                        else -> return@withTimeoutOrNull null
                    }

                    val asset = AVURLAsset(uRL = fileUrl, options = null)
                    val audioTrack = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack
                        ?: return@withTimeoutOrNull null

                    val assetReader = AVAssetReader.assetReaderWithAsset(asset = asset, error = null)
                        ?: return@withTimeoutOrNull null
                    reader = assetReader

                    val outputSettings: Map<Any?, Any?> = buildMap {
                        AVFormatIDKey?.let { put(it, kAudioFormatLinearPCM.toInt()) }
                        AVSampleRateKey?.let { put(it, TARGET_SAMPLE_RATE.toDouble()) }
                        AVNumberOfChannelsKey?.let { put(it, 1) }
                        AVLinearPCMBitDepthKey?.let { put(it, 16) }
                        AVLinearPCMIsFloatKey?.let { put(it, false) }
                        AVLinearPCMIsBigEndianKey?.let { put(it, false) }
                        AVLinearPCMIsNonInterleavedKey?.let { put(it, false) }
                    }
                    val output = AVAssetReaderTrackOutput(
                        track = audioTrack,
                        outputSettings = outputSettings,
                    ).apply {
                        alwaysCopiesSampleData = false
                    }
                    if (!assetReader.canAddOutput(output)) return@withTimeoutOrNull null
                    assetReader.addOutput(output)
                    if (!assetReader.startReading()) return@withTimeoutOrNull null

                    val analyzer = StreamingTrackAnalyzer(TARGET_SAMPLE_RATE)
                    var pcmBuf = ByteArray(BUFFER_CHUNK_SIZE)

                    while (true) {
                        coroutineContext.ensureActive()
                        val sampleBuffer = output.copyNextSampleBuffer() ?: break
                        try {
                            val blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) ?: continue
                            val dataLen = CMBlockBufferGetDataLength(blockBuffer)
                            if (dataLen == 0uL || dataLen > 16uL * 1024uL * 1024uL) continue
                            val lenInt = dataLen.toInt()
                            if (lenInt > pcmBuf.size) {
                                pcmBuf = ByteArray(lenInt)
                            }
                            val copyStatus = CMBlockBufferCopyDataBytes(
                                theSourceBuffer = blockBuffer,
                                offsetToData = 0uL,
                                dataLength = dataLen,
                                destination = pcmBuf.refTo(0),
                            )
                            if (copyStatus == kCMBlockBufferNoErr) {
                                analyzer.feedPcm16LeBytes(pcmBuf, lenInt)
                            }
                        } finally {
                            CFRelease(sampleBuffer)
                        }
                    }

                    val decodedSec = analyzer.decodedDurationSec
                    val hasValidHint = durationHintSec.isFinite() && durationHintSec >= 10f
                    if (assetReader.status == AVAssetReaderStatusFailed &&
                        (!hasValidHint || decodedSec < durationHintSec * 0.90f)
                    ) {
                        return@withTimeoutOrNull null
                    }
                    if (decodedSec < MIN_DECODED_DURATION_SEC ||
                        (hasValidHint && decodedSec < durationHintSec * 0.70f)
                    ) {
                        null
                    } else {
                        analyzer.finish(trackId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                } finally {
                    reader?.let { r -> runCatching { r.cancelReading() } }
                    tempDownloadPath?.let { path ->
                        runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
                    }
                }
            }
        }
    }

    private suspend fun downloadToTempFile(
        trackId: String,
        url: String,
        userAgent: String,
    ): String? {
        val dir = analyzeCacheDir ?: return null
        val sanitizedId = buildString(trackId.length.coerceAtMost(64)) {
            for (ch in trackId) {
                if (length >= 64) break
                append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
            }
        }.ifEmpty { "track" }
        val nonce = NSUUID().UUIDString.lowercase().take(12)
        val knownExt = if (hasRecognizedAudioExtension(url)) {
            url.substringBefore('?').substringBefore('#')
                .substringAfterLast('/')
                .substringAfterLast('.', missingDelimiterValue = "")
                .lowercase()
                .takeIf { it.isNotEmpty() }
        } else {
            null
        }

        var createdPath: String? = null
        var succeeded = false
        try {
            val resultPath = httpClient.prepareGet(url) {
                if (userAgent.isNotBlank()) {
                    header(HttpHeaders.UserAgent, userAgent)
                }
            }.execute { resp ->
                if (!resp.status.isSuccess()) return@execute null
                val expectedLen = resp.contentLength()
                if (expectedLen != null && expectedLen > MAX_DOWNLOAD_BYTES) {
                    return@execute null
                }

                val channel = resp.bodyAsChannel()
                val chunk = ByteArray(BUFFER_CHUNK_SIZE)
                var firstLen = 0
                while (firstLen < 16) {
                    coroutineContext.ensureActive()
                    val n = channel.readAvailable(chunk, firstLen, chunk.size - firstLen)
                    if (n < 0) break
                    if (n == 0) {
                        if (channel.isClosedForRead) break
                        continue
                    }
                    firstLen += n
                }
                if (firstLen <= 0) return@execute null

                val magicSlice = if (firstLen >= 16) chunk.copyOf(16) else chunk.copyOf(firstLen)
                val ext = knownExt
                    ?: detectAudioFormatFromMagic(magicSlice)?.extension
                    ?: extensionFromContentType(resp.headers[HttpHeaders.ContentType])
                    ?: "mp3"

                val targetPath = "$dir/$sanitizedId-$nonce.$ext"
                createdPath = targetPath
                val file = fopen(targetPath, "wb") ?: return@execute null
                var fileClosed = false
                try {
                    if (!writeBytes(file, chunk, firstLen)) return@execute null
                    var totalBytes = firstLen.toLong()
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = channel.readAvailable(chunk, 0, chunk.size)
                        if (n < 0) break
                        if (n == 0) {
                            if (channel.isClosedForRead) break
                            continue
                        }
                        totalBytes += n.toLong()
                        if (totalBytes > MAX_DOWNLOAD_BYTES) return@execute null
                        if (!writeBytes(file, chunk, n)) return@execute null
                    }
                    if (fclose(file) != 0) return@execute null
                    fileClosed = true
                    targetPath
                } finally {
                    if (!fileClosed) {
                        runCatching { fclose(file) }
                    }
                }
            }
            succeeded = resultPath != null
            return resultPath
        } finally {
            if (!succeeded) {
                createdPath?.let { path ->
                    runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
                }
            }
        }
    }

    private fun writeBytes(file: CPointer<FILE>, bytes: ByteArray, length: Int): Boolean {
        if (length <= 0) return true
        return bytes.usePinned { pinned ->
            fwrite(pinned.addressOf(0), 1uL, length.toULong(), file) == length.toULong()
        }
    }

    private fun extensionFromContentType(contentType: String?): String? {
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when (ct) {
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/mp4", "audio/aac", "audio/m4a", "audio/x-m4a" -> "m4a"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/mpeg", "audio/mp3" -> "mp3"
            else -> null
        }
    }
}
