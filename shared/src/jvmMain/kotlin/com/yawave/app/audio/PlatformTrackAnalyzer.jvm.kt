package com.yawave.app.audio

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

actual object PlatformTrackAnalyzer {
    private const val ANALYSIS_TIMEOUT_MS = 25_000L
    private const val READ_BUFFER_SIZE = 16_384
    private const val TARGET_SAMPLE_RATE = 8000
    private const val MIN_DECODED_DURATION_SEC = 3f

    actual suspend fun analyzeTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile? {
        if (urlOrPath.isBlank()) return null

        if (JvmNativeAudioJni.isAvailable()) {
            return analyzeViaNativeJni(
                trackId = trackId,
                urlOrPath = urlOrPath,
                userAgent = userAgent,
                durationHintSec = durationHintSec,
            )
        }

        val ffmpeg = DesktopMediaTools().ffmpeg() ?: return null
        return analyzeViaFfmpegSubprocess(
            ffmpeg = ffmpeg,
            trackId = trackId,
            urlOrPath = urlOrPath,
            userAgent = userAgent,
            durationHintSec = durationHintSec,
        )
    }

    private suspend fun analyzeViaNativeJni(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile? {
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                val tokenLock = Any()
                var activeToken = JvmNativeAudioJni.createCancelToken()
                var cancelHandle: DisposableHandle? = null
                try {
                    if (activeToken != 0L) {
                        cancelHandle = coroutineContext.job.invokeOnCompletion {
                            synchronized(tokenLock) {
                                if (activeToken != 0L) {
                                    JvmNativeAudioJni.cancelToken(activeToken)
                                }
                            }
                        }
                    }

                    val analyzer = StreamingTrackAnalyzer(TARGET_SAMPLE_RATE)
                    val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ANALYSIS_TIMEOUT_MS)
                    val rc = JvmNativeAudioJni.analyzeTrackMono8k(
                        url = urlOrPath,
                        userAgent = userAgent,
                        targetSampleRate = TARGET_SAMPLE_RATE,
                        callback = JvmNativePcmCallback { samples, count ->
                            if (!coroutineContext.isActive || System.nanoTime() > deadlineNanos) {
                                false
                            } else {
                                analyzer.feedPcm16(samples, count)
                                true
                            }
                        },
                        cancelToken = activeToken,
                    )
                    coroutineContext.ensureActive()
                    if (rc == 1) return@withTimeoutOrNull null

                    val exitedOk = (rc == 0)
                    val decodedSec = analyzer.decodedDurationSec
                    val hasValidHint = durationHintSec.isFinite() && durationHintSec >= 10f
                    val truncatedByHint = hasValidHint && decodedSec < durationHintSec * 0.70f
                    val failedIncomplete = !exitedOk && (!hasValidHint || decodedSec < durationHintSec * 0.90f)

                    if (decodedSec < MIN_DECODED_DURATION_SEC || truncatedByHint || failedIncomplete) {
                        null
                    } else {
                        analyzer.finish(trackId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                } finally {
                    cancelHandle?.dispose()
                    val toDestroy = synchronized(tokenLock) {
                        val t = activeToken
                        activeToken = 0L
                        t
                    }
                    if (toDestroy != 0L) {
                        JvmNativeAudioJni.destroyCancelToken(toDestroy)
                    }
                }
            }
        }
    }

    private suspend fun analyzeViaFfmpegSubprocess(
        ffmpeg: String,
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile? {
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                var process: Process? = null
                var cancelHandle: DisposableHandle? = null
                try {
                    val cmd = buildList {
                        add(ffmpeg)
                        add("-v")
                        add("error")
                        add("-nostdin")
                        val isHttp = urlOrPath.startsWith("http://", ignoreCase = true) ||
                            urlOrPath.startsWith("https://", ignoreCase = true)
                        if (isHttp) {
                            add("-rw_timeout")
                            add("10000000")
                            if (userAgent.isNotBlank()) {
                                add("-user_agent")
                                add(userAgent)
                            }
                        }
                        add("-i")
                        add(urlOrPath)
                        add("-vn")
                        add("-sn")
                        add("-dn")
                        add("-ac")
                        add("1")
                        add("-ar")
                        add(TARGET_SAMPLE_RATE.toString())
                        add("-f")
                        add("s16le")
                        add("pipe:1")
                    }
                    val proc = ProcessBuilder(cmd)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                    process = proc
                    cancelHandle = coroutineContext.job.invokeOnCompletion {
                        runCatching { proc.destroyForcibly() }
                    }

                    val analyzer = StreamingTrackAnalyzer(TARGET_SAMPLE_RATE)
                    val buf = ByteArray(READ_BUFFER_SIZE)
                    proc.inputStream.use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read > 0) {
                                analyzer.feedPcm16LeBytes(buf, read)
                            }
                        }
                    }

                    val exitedOk = runCatching {
                        proc.waitFor(2, TimeUnit.SECONDS) && proc.exitValue() == 0
                    }.getOrDefault(false)
                    val decodedSec = analyzer.decodedDurationSec
                    val hasValidHint = durationHintSec.isFinite() && durationHintSec >= 10f
                    val truncatedByHint = hasValidHint && decodedSec < durationHintSec * 0.70f
                    val failedIncomplete = !exitedOk && (!hasValidHint || decodedSec < durationHintSec * 0.90f)

                    if (decodedSec < MIN_DECODED_DURATION_SEC || truncatedByHint || failedIncomplete) {
                        null
                    } else {
                        analyzer.finish(trackId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                } finally {
                    cancelHandle?.dispose()
                    process?.let { proc ->
                        runCatching { proc.destroy() }
                        runCatching { if (proc.isAlive) proc.destroyForcibly() }
                    }
                }
            }
        }
    }
}
