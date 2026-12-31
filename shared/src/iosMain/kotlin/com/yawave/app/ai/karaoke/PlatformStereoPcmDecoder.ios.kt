@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.ai.karaoke

import com.yawave.app.audio.detectAudioFormatFromMagic
import com.yawave.app.audio.hasRecognizedAudioExtension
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
import kotlinx.cinterop.autoreleasepool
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

actual object PlatformStereoPcmDecoder {
    private const val SAMPLE_RATE = KaraokeStemSeparator.SAMPLE_RATE
    private const val DECODE_TIMEOUT_MS = 60_000L
    private const val MAX_DOWNLOAD_BYTES = 60L * 1024L * 1024L
    private const val BUFFER_CHUNK_SIZE = 32_768

    private val httpClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 20_000
                requestTimeoutMillis = DECODE_TIMEOUT_MS
            }
        }
    }

    private val tempDir: String? by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: return@lazy null
        val dir = "$caches/ya-wave-karaoke-decode"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        dir
    }

    actual suspend fun decodeStereo44k(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        maxDurationSec: Float,
    ): Pair<FloatArray, FloatArray>? {
        if (urlOrPath.isBlank()) return null
        val maxFrames = (maxDurationSec.coerceIn(10f, 1800f) * SAMPLE_RATE).toInt()

        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(DECODE_TIMEOUT_MS) {
                var tempPath: String? = null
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
                            val downloaded = downloadToTempFile(trackId, urlOrPath, userAgent)
                                ?: return@withTimeoutOrNull null
                            tempPath = downloaded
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
                        AVSampleRateKey?.let { put(it, SAMPLE_RATE.toDouble()) }
                        AVNumberOfChannelsKey?.let { put(it, 2) }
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

                    val leftShorts = ArrayList<ShortArray>(512)
                    val rightShorts = ArrayList<ShortArray>(512)
                    var totalFrames = 0
                    var pcmBuf = ByteArray(BUFFER_CHUNK_SIZE)

                    while (totalFrames < maxFrames) {
                        coroutineContext.ensureActive()
                        val hasMore = autoreleasepool {
                            val sampleBuffer = output.copyNextSampleBuffer() ?: return@autoreleasepool false
                            try {
                                val blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) ?: return@autoreleasepool true
                                val dataLen = CMBlockBufferGetDataLength(blockBuffer)
                                if (dataLen == 0uL || dataLen > 16uL * 1024uL * 1024uL) return@autoreleasepool true
                                val lenInt = dataLen.toInt()
                                if (lenInt > pcmBuf.size) pcmBuf = ByteArray(lenInt)
                                val status = CMBlockBufferCopyDataBytes(
                                    theSourceBuffer = blockBuffer,
                                    offsetToData = 0uL,
                                    dataLength = dataLen,
                                    destination = pcmBuf.refTo(0),
                                )
                                if (status == kCMBlockBufferNoErr) {
                                    val frameCount = (lenInt / 4).coerceAtMost(maxFrames - totalFrames)
                                    if (frameCount > 0) {
                                        val lChunk = ShortArray(frameCount)
                                        val rChunk = ShortArray(frameCount)
                                        for (i in 0 until frameCount) {
                                            val base = i * 4
                                            val lLo = pcmBuf[base].toInt() and 0xFF
                                            val lHi = pcmBuf[base + 1].toInt()
                                            val rLo = pcmBuf[base + 2].toInt() and 0xFF
                                            val rHi = pcmBuf[base + 3].toInt()
                                            lChunk[i] = ((lHi shl 8) or lLo).toShort()
                                            rChunk[i] = ((rHi shl 8) or rLo).toShort()
                                        }
                                        leftShorts.add(lChunk)
                                        rightShorts.add(rChunk)
                                        totalFrames += frameCount
                                    }
                                }
                            } finally {
                                CFRelease(sampleBuffer)
                            }
                            true
                        }
                        if (!hasMore) break
                    }

                    reader?.let { r -> runCatching { r.cancelReading() } }
                    reader = null
                    pcmBuf = ByteArray(0)

                    if (totalFrames < SAMPLE_RATE * 2) return@withTimeoutOrNull null

                    val emptyShort = ShortArray(0)
                    val left = FloatArray(totalFrames)
                    var off = 0
                    for (idx in leftShorts.indices) {
                        val lc = leftShorts[idx]
                        leftShorts[idx] = emptyShort
                        for (i in lc.indices) {
                            left[off + i] = lc[i].toFloat() / 32768.0f
                        }
                        off += lc.size
                    }
                    leftShorts.clear()

                    val right = FloatArray(totalFrames)
                    off = 0
                    for (idx in rightShorts.indices) {
                        val rc = rightShorts[idx]
                        rightShorts[idx] = emptyShort
                        for (i in rc.indices) {
                            right[off + i] = rc[i].toFloat() / 32768.0f
                        }
                        off += rc.size
                    }
                    rightShorts.clear()

                    left to right
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                } finally {
                    reader?.let { r -> runCatching { r.cancelReading() } }
                    tempPath?.let { path ->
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
        val dir = tempDir ?: return null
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
                if (userAgent.isNotBlank()) header(HttpHeaders.UserAgent, userAgent)
            }.execute { resp ->
                if (!resp.status.isSuccess()) return@execute null
                val expectedLen = resp.contentLength()
                if (expectedLen != null && expectedLen > MAX_DOWNLOAD_BYTES) return@execute null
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
                val ext = knownExt ?: detectAudioFormatFromMagic(magicSlice)?.extension ?: "mp3"
                val targetPath = "$dir/$sanitizedId-$nonce.$ext"
                createdPath = targetPath
                val file = fopen(targetPath, "wb") ?: return@execute null
                var closed = false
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
                    closed = true
                    targetPath
                } finally {
                    if (!closed) runCatching { fclose(file) }
                }
            }
            succeeded = resultPath != null
            return resultPath
        } finally {
            if (!succeeded) {
                createdPath?.let { p ->
                    runCatching { NSFileManager.defaultManager.removeItemAtPath(p, error = null) }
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
}
