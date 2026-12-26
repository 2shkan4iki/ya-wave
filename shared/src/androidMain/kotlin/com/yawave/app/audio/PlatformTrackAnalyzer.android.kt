package com.yawave.app.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.ui.assets.PlatformAssetStorage
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

actual object PlatformTrackAnalyzer {
    private const val ANALYSIS_TIMEOUT_MS = 25_000L
    private const val MAX_DOWNLOAD_BYTES = 40L * 1024L * 1024L
    private const val DOWNLOAD_CHUNK_SIZE = 16_384
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val MAX_OUTPUT_RETRY_AFTER_EOS = 50
    private const val TARGET_SAMPLE_RATE = 8000
    private const val MIN_DECODED_DURATION_SEC = 3f
    private const val FLOAT_CHUNK_SIZE = 2048

    private val httpClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = ANALYSIS_TIMEOUT_MS
            }
        }
    }

    private fun resolveAnalyzeCacheDir(): File {
        val base = runCatching { PlatformAssetStorage.resolveConfigDir() }
            .getOrElse { File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp") }
        return File(base, "dj-analyze-cache").apply { mkdirs() }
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
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                var tempDownloadFile: File? = null
                try {
                    when {
                        urlOrPath.startsWith("/") -> extractor.setDataSource(urlOrPath)
                        urlOrPath.startsWith("file://", ignoreCase = true) -> {
                            val localPath = Uri.parse(urlOrPath).path ?: urlOrPath.removePrefix("file://")
                            extractor.setDataSource(localPath)
                        }
                        urlOrPath.startsWith("http://", ignoreCase = true) ||
                            urlOrPath.startsWith("https://", ignoreCase = true) -> {
                            val downloaded = downloadToTempFile(
                                trackId = trackId,
                                url = urlOrPath,
                                userAgent = userAgent,
                            ) ?: return@withTimeoutOrNull null
                            tempDownloadFile = downloaded
                            extractor.setDataSource(downloaded.absolutePath)
                        }
                        else -> extractor.setDataSource(urlOrPath)
                    }

                    var audioTrackIdx = -1
                    var audioFormat: MediaFormat? = null
                    var mime = ""
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val trackMime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (trackMime.startsWith("audio/")) {
                            audioTrackIdx = i
                            audioFormat = fmt
                            mime = trackMime
                            break
                        }
                    }
                    if (audioTrackIdx < 0 || audioFormat == null || mime.isEmpty()) {
                        return@withTimeoutOrNull null
                    }
                    extractor.selectTrack(audioTrackIdx)

                    var sampleRate = audioFormat.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100).coerceAtLeast(1)
                    var channelCount = audioFormat.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceAtLeast(1)
                    var pcmEncoding = audioFormat.intOrDefault(
                        MediaFormat.KEY_PCM_ENCODING,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )

                    val decoder = MediaCodec.createDecoderByType(mime)
                    codec = decoder
                    decoder.configure(audioFormat, null, null, 0)
                    decoder.start()

                    val analyzer = StreamingTrackAnalyzer(TARGET_SAMPLE_RATE)
                    val resampler = BoxResampler(sampleRate, TARGET_SAMPLE_RATE)
                    val floatChunk = FloatArray(FLOAT_CHUNK_SIZE)
                    val bufferInfo = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    var eosWaitRetries = 0

                    while (!outputDone) {
                        coroutineContext.ensureActive()

                        if (!inputDone) {
                            val inIdx = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                            if (inIdx >= 0) {
                                val inBuf = decoder.getInputBuffer(inIdx)
                                if (inBuf != null) {
                                    inBuf.clear()
                                    val sampleSize = extractor.readSampleData(inBuf, 0)
                                    if (sampleSize < 0) {
                                        decoder.queueInputBuffer(
                                            inIdx,
                                            0,
                                            0,
                                            0L,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                        )
                                        inputDone = true
                                    } else {
                                        val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                        decoder.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                        extractor.advance()
                                    }
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                                }
                            }
                        }

                        val outIdx = decoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (inputDone) {
                                    eosWaitRetries++
                                    if (eosWaitRetries > MAX_OUTPUT_RETRY_AFTER_EOS) {
                                        outputDone = true
                                    }
                                }
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                eosWaitRetries = 0
                                val outFmt = decoder.outputFormat
                                sampleRate = outFmt.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate).coerceAtLeast(1)
                                channelCount = outFmt.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount).coerceAtLeast(1)
                                pcmEncoding = outFmt.intOrDefault(
                                    MediaFormat.KEY_PCM_ENCODING,
                                    AudioFormat.ENCODING_PCM_16BIT,
                                )
                                resampler.updateInputRate(sampleRate)
                            }
                            outIdx >= 0 -> {
                                eosWaitRetries = 0
                                var unsupportedEncoding = false
                                try {
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                        bufferInfo.size > 0
                                    ) {
                                        val outBuf = decoder.getOutputBuffer(outIdx)
                                        if (outBuf != null) {
                                            outBuf.position(bufferInfo.offset)
                                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                            unsupportedEncoding = !feedOutputBuffer(
                                                outBuf = outBuf,
                                                byteCount = bufferInfo.size,
                                                channelCount = channelCount,
                                                pcmEncoding = pcmEncoding,
                                                resampler = resampler,
                                                floatChunk = floatChunk,
                                                analyzer = analyzer,
                                            )
                                        }
                                    }
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                        outputDone = true
                                    }
                                } finally {
                                    decoder.releaseOutputBuffer(outIdx, false)
                                }
                                if (unsupportedEncoding) {
                                    return@withTimeoutOrNull null
                                }
                            }
                        }
                    }

                    val decodedSec = analyzer.decodedDurationSec
                    val truncatedByHint = durationHintSec.isFinite() &&
                        durationHintSec >= 10f &&
                        decodedSec < durationHintSec * 0.70f
                    if (decodedSec < MIN_DECODED_DURATION_SEC || truncatedByHint) {
                        null
                    } else {
                        analyzer.finish(trackId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                } finally {
                    codec?.let { c ->
                        runCatching { c.stop() }
                        runCatching { c.release() }
                    }
                    runCatching { extractor.release() }
                    tempDownloadFile?.let { file ->
                        runCatching { file.delete() }
                    }
                }
            }
        }
    }

    private fun MediaFormat.intOrDefault(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default

    private suspend fun downloadToTempFile(
        trackId: String,
        url: String,
        userAgent: String,
    ): File? {
        val dir = resolveAnalyzeCacheDir()
        val sanitizedId = buildString(trackId.length.coerceAtMost(64)) {
            for (ch in trackId) {
                if (length >= 64) break
                append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
            }
        }.ifEmpty { "track" }
        val nonce = UUID.randomUUID().toString().replace("-", "").take(12)
        val knownExt = if (hasRecognizedAudioExtension(url)) {
            url.substringBefore('?').substringBefore('#')
                .substringAfterLast('/')
                .substringAfterLast('.', missingDelimiterValue = "")
                .lowercase()
                .takeIf { it.isNotEmpty() }
        } else {
            null
        }

        var createdFile: File? = null
        var succeeded = false
        try {
            val resultFile = httpClient.prepareGet(url) {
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
                val chunk = ByteArray(DOWNLOAD_CHUNK_SIZE)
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

                val targetFile = File(dir, "$sanitizedId-$nonce.$ext")
                createdFile = targetFile
                FileOutputStream(targetFile).use { out ->
                    out.write(chunk, 0, firstLen)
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
                        out.write(chunk, 0, n)
                    }
                }
                targetFile
            }
            succeeded = resultFile != null
            return resultFile
        } finally {
            if (!succeeded) {
                createdFile?.let { file -> runCatching { file.delete() } }
            }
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

    private fun bytesPerSampleForEncoding(pcmEncoding: Int): Int? = when {
        pcmEncoding == AudioFormat.ENCODING_PCM_16BIT -> 2
        pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT -> 4
        pcmEncoding == AudioFormat.ENCODING_PCM_8BIT -> 1
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            pcmEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            pcmEncoding == AudioFormat.ENCODING_PCM_32BIT -> 4
        else -> null
    }

    private fun feedOutputBuffer(
        outBuf: ByteBuffer,
        byteCount: Int,
        channelCount: Int,
        pcmEncoding: Int,
        resampler: BoxResampler,
        floatChunk: FloatArray,
        analyzer: StreamingTrackAnalyzer,
    ): Boolean {
        val bytesPerSample = bytesPerSampleForEncoding(pcmEncoding) ?: return false
        outBuf.order(ByteOrder.nativeOrder())
        val frameSizeBytes = channelCount * bytesPerSample
        if (frameSizeBytes <= 0) return true
        val frameCount = byteCount / frameSizeBytes
        if (frameCount <= 0) return true

        val is24Bit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            pcmEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED
        val is32Bit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            pcmEncoding == AudioFormat.ENCODING_PCM_32BIT

        val invChannels = 1.0 / channelCount.toDouble()
        var outCount = 0

        for (f in 0 until frameCount) {
            var chSum = 0.0
            when {
                pcmEncoding == AudioFormat.ENCODING_PCM_16BIT -> {
                    for (c in 0 until channelCount) {
                        chSum += outBuf.getShort().toDouble() / 32768.0
                    }
                }
                pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT -> {
                    for (c in 0 until channelCount) {
                        chSum += outBuf.getFloat().toDouble()
                    }
                }
                pcmEncoding == AudioFormat.ENCODING_PCM_8BIT -> {
                    for (c in 0 until channelCount) {
                        chSum += ((outBuf.get().toInt() and 0xFF) - 128) / 128.0
                    }
                }
                is24Bit -> {
                    for (c in 0 until channelCount) {
                        val b0 = outBuf.get().toInt()
                        val b1 = outBuf.get().toInt()
                        val b2 = outBuf.get().toInt()
                        val sample24 = (b0 and 0xFF) or ((b1 and 0xFF) shl 8) or (b2 shl 16)
                        chSum += sample24 / 8388608.0
                    }
                }
                is32Bit -> {
                    for (c in 0 until channelCount) {
                        chSum += outBuf.getInt().toDouble() / 2147483648.0
                    }
                }
                else -> return false
            }
            val mono = chSum * invChannels
            outCount = resampler.push(mono, floatChunk, outCount) { fullCount ->
                analyzer.feedFloat(floatChunk, fullCount)
                0
            }
        }
        if (outCount > 0) {
            analyzer.feedFloat(floatChunk, outCount)
        }
        return true
    }

    private class BoxResampler(
        inputSampleRate: Int,
        private val targetSampleRate: Int,
    ) {
        private var samplesPerOut = inputSampleRate.toDouble() / targetSampleRate.toDouble()
        private var binRemaining = samplesPerOut
        private var binSum = 0.0
        private var binWeight = 0.0

        fun updateInputRate(inputSampleRate: Int) {
            val next = inputSampleRate.toDouble() / targetSampleRate.toDouble()
            if (next > 0.0) {
                samplesPerOut = next
                if (binWeight == 0.0) {
                    binRemaining = samplesPerOut
                } else if (binRemaining > samplesPerOut) {
                    binRemaining = samplesPerOut
                }
            }
        }

        inline fun push(
            monoSample: Double,
            outBuf: FloatArray,
            currentCount: Int,
            onFull: (Int) -> Int,
        ): Int {
            var count = currentCount
            var remaining = 1.0
            while (remaining > 1e-12) {
                val take = min(remaining, binRemaining)
                binSum += monoSample * take
                binWeight += take
                binRemaining -= take
                remaining -= take
                if (binRemaining <= 1e-9) {
                    val sample = if (binWeight > 0.0) (binSum / binWeight).toFloat() else 0f
                    outBuf[count++] = sample
                    if (count == outBuf.size) {
                        count = onFull(count)
                    }
                    binSum = 0.0
                    binWeight = 0.0
                    binRemaining = samplesPerOut
                }
            }
            return count
        }
    }
}
