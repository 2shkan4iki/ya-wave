package com.yawave.app.audio

import com.yawave.audio.nativeengine.NativeAudioJni
import com.yawave.audio.nativeengine.NativePcmCallback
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
    private const val TARGET_SAMPLE_RATE = 8000
    private const val MIN_DECODED_DURATION_SEC = 3f

    actual suspend fun analyzeTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile? {
        if (urlOrPath.isBlank()) return null

        return analyzeViaNativeJni(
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
                var activeToken = NativeAudioJni.createCancelToken()
                var cancelHandle: DisposableHandle? = null
                try {
                    if (activeToken != 0L) {
                        cancelHandle = coroutineContext.job.invokeOnCompletion {
                            synchronized(tokenLock) {
                                if (activeToken != 0L) {
                                    NativeAudioJni.cancelToken(activeToken)
                                }
                            }
                        }
                    }

                    val analyzer = StreamingTrackAnalyzer(TARGET_SAMPLE_RATE)
                    val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ANALYSIS_TIMEOUT_MS)
                    val rc = NativeAudioJni.analyzeAudioMonoS16le(
                        url = urlOrPath,
                        userAgent = userAgent,
                        targetSampleRate = TARGET_SAMPLE_RATE,
                        callback = NativePcmCallback { samples, count ->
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
                        NativeAudioJni.destroyCancelToken(toDestroy)
                    }
                }
            }
        }
    }
}
