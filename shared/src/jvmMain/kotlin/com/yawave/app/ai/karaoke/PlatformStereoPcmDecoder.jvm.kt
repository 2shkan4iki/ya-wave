package com.yawave.app.ai.karaoke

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

actual object PlatformStereoPcmDecoder {
    private const val SAMPLE_RATE = KaraokeStemSeparator.SAMPLE_RATE
    private const val DECODE_TIMEOUT_MS = 60_000L

    actual suspend fun decodeStereo44k(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        maxDurationSec: Float,
    ): Pair<FloatArray, FloatArray>? {
        if (urlOrPath.isBlank() || !JvmNativeAudioJni.isAvailable()) return null
        val maxFrames = (maxDurationSec.coerceIn(10f, 1800f) * SAMPLE_RATE).toInt()
        val maxInterleavedSamples = maxFrames * 2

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

                    val chunks = ArrayList<ShortArray>(512)
                    var totalSamples = 0
                    val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DECODE_TIMEOUT_MS)

                    val rc = JvmNativeAudioJni.analyzeTrackStereoS16le(
                        url = urlOrPath,
                        userAgent = userAgent,
                        targetSampleRate = SAMPLE_RATE,
                        callback = JvmNativePcmCallback { samples, count ->
                            if (!coroutineContext.isActive || System.nanoTime() > deadlineNanos) {
                                false
                            } else {
                                val alignedCount = count and 1.inv()
                                val remaining = (maxInterleavedSamples - totalSamples) and 1.inv()
                                val take = alignedCount.coerceAtMost(remaining)
                                if (take > 0) {
                                    chunks.add(samples.copyOf(take))
                                    totalSamples += take
                                }
                                totalSamples < maxInterleavedSamples
                            }
                        },
                        cancelToken = activeToken,
                    )
                    coroutineContext.ensureActive()
                    val totalFrames = totalSamples / 2
                    if ((rc == 1 && totalFrames < SAMPLE_RATE * 5) ||
                        totalFrames < SAMPLE_RATE * 2
                    ) {
                        return@withTimeoutOrNull null
                    }

                    val left = FloatArray(totalFrames)
                    val right = FloatArray(totalFrames)
                    var frameOff = 0
                    for (chunk in chunks) {
                        var i = 0
                        val limit = chunk.size and 1.inv()
                        while (i < limit && frameOff < totalFrames) {
                            left[frameOff] = chunk[i].toFloat() / 32768.0f
                            right[frameOff] = chunk[i + 1].toFloat() / 32768.0f
                            frameOff++
                            i += 2
                        }
                    }
                    left to right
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
