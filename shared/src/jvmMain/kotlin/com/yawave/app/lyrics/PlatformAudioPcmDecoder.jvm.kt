package com.yawave.app.lyrics

import com.yawave.app.audio.JvmNativeAudioJni
import com.yawave.app.audio.JvmNativePcmCallback
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

actual object PlatformAudioPcmDecoder {
    private const val DECODE_TIMEOUT_MS = 45_000L

    actual suspend fun decodeMono16k(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        maxDurationSec: Float,
    ): FloatArray? = decodeMono(
        trackId = trackId,
        urlOrPath = urlOrPath,
        userAgent = userAgent,
        sampleRate = KaldiFbankExtractor.SAMPLE_RATE,
        maxDurationSec = maxDurationSec,
    )

    actual suspend fun decodeMono(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        sampleRate: Int,
        maxDurationSec: Float,
    ): FloatArray? {
        if (urlOrPath.isBlank() || sampleRate <= 0 || !JvmNativeAudioJni.isAvailable()) return null
        val maxSamples = (maxDurationSec.coerceIn(10f, 1800f) * sampleRate).toInt()

        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(DECODE_TIMEOUT_MS) {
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

                    val chunks = ArrayList<ShortArray>(256)
                    var totalSamples = 0
                    val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DECODE_TIMEOUT_MS)

                    val rc = JvmNativeAudioJni.analyzeTrackMono8k(
                        url = urlOrPath,
                        userAgent = userAgent,
                        targetSampleRate = sampleRate,
                        callback = JvmNativePcmCallback { samples, count ->
                            if (!coroutineContext.isActive || System.nanoTime() > deadlineNanos) {
                                false
                            } else {
                                val take = count.coerceAtMost(maxSamples - totalSamples)
                                if (take > 0) {
                                    chunks.add(samples.copyOf(take))
                                    totalSamples += take
                                }
                                totalSamples < maxSamples
                            }
                        },
                        cancelToken = activeToken,
                    )
                    coroutineContext.ensureActive()
                    if ((rc == 1 && totalSamples < sampleRate * 5) ||
                        totalSamples < sampleRate * 2
                    ) {
                        runCatching {
                            com.yawave.app.network.ErrorLogStorage.appendError(
                                "lyrics-sync-decode(jvm): track=$trackId rc=$rc samples=$totalSamples",
                            )
                        }
                        return@withTimeoutOrNull null
                    }

                    val out = FloatArray(totalSamples)
                    var off = 0
                    for (chunk in chunks) {
                        for (i in chunk.indices) {
                            out[off++] = chunk[i].toFloat() / 32768.0f
                        }
                    }
                    out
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
}
