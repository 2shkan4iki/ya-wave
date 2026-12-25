package com.yawave.app.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Shared real-time bass/beat level bus fed by audio decoding and polled by UI animations.
 * Exact 1:1 port of FckYMusic `ios-tweak/src/Customization/YMCustomizationHooks.xm`
 * (`YMProcessAudioPCMBufferForBeat` + `YMPlayerBeatPulseDriver.tick:`).
 */
object BassMeterBus {
    private const val STALE_AUDIO_TIMEOUT_NANOS = 350_000_000L
    private const val PEAK_HOLD_WINDOW_NANOS = 35_000_000L

    private val clockEpoch = TimeSource.Monotonic.markNow()

    @Volatile
    var targetEnergy: Float = 0f
        private set

    @Volatile
    var bassLevel: Float = 0f
        private set

    @Volatile
    var sharpness: Float = 0.35f
        private set

    @Volatile
    var hasLivePcmTap: Boolean = false
        private set

    /** True only when at least one beat-reactive pulse UI setting is enabled. */
    @Volatile
    var captureEnabled: Boolean = false

    /** False when the app UI is backgrounded or not visible, allowing audio capture to pause. */
    @Volatile
    var uiVisible: Boolean = true

    fun isCaptureActive(): Boolean = captureEnabled && uiVisible

    @Volatile
    private var lastAudioNanos: Long = -1L

    @Volatile
    private var peakHoldNanos: Long = -1L

    private fun nowMonotonicNanos(): Long = clockEpoch.elapsedNow().inWholeNanoseconds

    fun setSharpnessPercent(percent: Int) {
        val norm = percent.coerceIn(0, 100) / 100f
        sharpness = (0.15f + 0.85f * norm).coerceIn(0.15f, 1.0f)
    }

    fun setSharpnessRaw(value: Float) {
        sharpness = value.coerceIn(0.15f, 1.0f)
    }

    fun publishTargetEnergy(target: Float) {
        publishTargetEnergyNanos(target, nowMonotonicNanos())
    }

    fun publishTargetEnergyNanos(target: Float, nowNanos: Long) {
        hasLivePcmTap = true
        val clamped = target.coerceIn(0f, 1f)
        val holdNanos = peakHoldNanos
        if (clamped >= targetEnergy || holdNanos < 0L || (nowNanos - holdNanos) >= PEAK_HOLD_WINDOW_NANOS) {
            targetEnergy = clamped
            peakHoldNanos = nowNanos
        }
        lastAudioNanos = nowNanos
    }

    fun publishTargetEnergy(target: Float, mark: TimeMark) {
        val nowNanos = nowMonotonicNanos()
        val markAgeNanos = mark.elapsedNow().inWholeNanoseconds
        publishTargetEnergyNanos(target, (nowNanos - markAgeNanos).coerceAtLeast(0L))
    }

    fun publishPcmLevel(level: Float) {
        hasLivePcmTap = true
        bassLevel = level.coerceIn(0f, 1f)
    }

    fun isAudioFresh(): Boolean {
        val last = lastAudioNanos
        if (last < 0L) return false
        return (nowMonotonicNanos() - last) < STALE_AUDIO_TIMEOUT_NANOS
    }

    fun currentTargetEnergy(): Float =
        if (isAudioFresh()) targetEnergy else 0f

    fun clearPcmTap() {
        hasLivePcmTap = false
        targetEnergy = 0f
        bassLevel = 0f
        lastAudioNanos = -1L
        peakHoldNanos = -1L
    }

    fun reset() {
        targetEnergy = 0f
        bassLevel = 0f
        lastAudioNanos = -1L
        peakHoldNanos = -1L
    }
}

/**
 * Exact quadratic ease-out from `YMPlayerBeatPulseDriver.tick:` (`1 - (1 - v)^2`).
 */
fun easeBeat(visualBeat: Float): Float {
    val v = visualBeat.coerceIn(0f, 1f)
    return 1.0f - (1.0f - v) * (1.0f - v)
}

/**
 * Display-rate two-stage frame-rate-independent envelope smoother, ported verbatim from
 * `YMPlayerBeatPulseDriver.tick:` in `FckYMusic/ios-tweak/src/Customization/YMCustomizationHooks.xm`.
 */
class BeatEnvelopeSmoother {
    var targetBeat: Float = 0f
        private set

    var visualBeat: Float = 0f
        private set

    fun reset() {
        targetBeat = 0f
        visualBeat = 0f
    }

    fun step(rawTarget: Float, dtSec: Double, sharpness: Float = BassMeterBus.sharpness): Float {
        val dt = dtSec.coerceIn(0.004, 0.05)
        val s = sharpness.coerceIn(0.15f, 1.0f)
        val target = rawTarget.coerceIn(0f, 1f)

        val tauAttack = 0.008f + (1.0f - s) * 0.016f
        val tauRelease = 0.105f + (1.0f - s) * 0.220f
        val tau = if (target > targetBeat) tauAttack else tauRelease
        val k1 = 1.0f - exp(-dt / tau.toDouble()).toFloat()
        targetBeat += (target - targetBeat) * k1

        val tauSmooth = if (targetBeat > visualBeat) {
            0.010f + (1.0f - s) * 0.018f
        } else {
            0.022f + (1.0f - s) * 0.042f
        }
        val k2 = 1.0f - exp(-dt / tauSmooth.toDouble()).toFloat()
        visualBeat += (targetBeat - visualBeat) * k2
        if (visualBeat < 0.003f) {
            visualBeat = 0.0f
        }
        return visualBeat.coerceIn(0f, 1f)
    }
}

/**
 * Adaptive 2-band beat/bass detector ported verbatim from `YMProcessAudioPCMBufferForBeat` in
 * `FckYMusic/ios-tweak/src/Customization/YMCustomizationHooks.xm`:
 * - Dual-band 1-pole filters (~160 Hz low + 160-1800 Hz mid/body)
 * - 1024-frame analysis block (`dt` clamped to `[0.004, 0.08]`)
 * - 0.72 * rmsLow + 0.28 * rmsMid energy with silence reset (> 0.40s)
 * - 1.8 s rolling EMA z-score + positive onset flux (`varLog` initialized to `0.09f`, `sigma >= 0.055f`)
 * - Sharpness-weighted power curve `pow(raw, 0.85 + 0.95 * s)`
 */
class BassMeter(
    sampleRate: Float = 48_000f,
    private val channels: Int = 2,
    private val blockSize: Int = DEFAULT_BLOCK_SIZE,
) {
    private val sr: Double = if (sampleRate < 8_000f) 44_100.0 else sampleRate.toDouble()
    private val alphaLow: Float = (1.0 - exp(-2.0 * PI * 160.0 / sr)).toFloat()
    private val alphaMid: Float = (1.0 - exp(-2.0 * PI * 1800.0 / sr)).toFloat()

    private var lpLow = 0f
    private var lpMid = 0f
    private var sumSqLow = 0.0
    private var sumSqMid = 0.0
    private var frameCount = 0

    private var primed = false
    private var silentSec = 0f
    private var meanLog = 0f
    private var varLog = 0.09f
    private var prevLog = 0f

    private val internalSmoother = BeatEnvelopeSmoother()
    private val bpmTracker = BpmTracker()
    private var elapsedMs = 0.0

    var lastTargetEnergy: Float = 0f
        private set

    fun reset() {
        lpLow = 0f
        lpMid = 0f
        sumSqLow = 0.0
        sumSqMid = 0.0
        frameCount = 0
        primed = false
        silentSec = 0f
        meanLog = 0f
        varLog = 0.09f
        prevLog = 0f
        lastTargetEnergy = 0f
        elapsedMs = 0.0
        internalSmoother.reset()
        bpmTracker.reset()
        BassMeterBus.reset()
        DjTelemetryBus.resetTrack()
    }

    /**
     * Processes a full float PCM buffer directly in one analysis block, mirroring
     * `YMProcessAudioPCMBufferForBeat(AVAudioPCMBuffer *buffer)`.
     */
    fun processFloatBuffer(
        ch0: FloatArray,
        ch1: FloatArray? = null,
        frames: Int = ch0.size,
        sharpness: Float = BassMeterBus.sharpness,
        dtSecOverride: Float? = null,
        publishToBus: Boolean = true,
    ): Float {
        val safeFrames = minOf(frames, ch0.size, ch1?.size ?: frames)
        if (safeFrames <= 0) return lastTargetEnergy
        var localLpLow = lpLow
        var localLpMid = lpMid
        var localSumSqLow = 0.0
        var localSumSqMid = 0.0
        for (i in 0 until safeFrames) {
            val x = if (ch1 != null) 0.5f * (ch0[i] + ch1[i]) else ch0[i]
            localLpLow += alphaLow * (x - localLpLow)
            localLpMid += alphaMid * (x - localLpMid)
            val mid = localLpMid - localLpLow
            localSumSqLow += (localLpLow * localLpLow).toDouble()
            localSumSqMid += (mid * mid).toDouble()
        }
        lpLow = localLpLow
        lpMid = localLpMid
        return finishBlock(
            blockSumSqLow = localSumSqLow,
            blockSumSqMid = localSumSqMid,
            frames = safeFrames,
            sharpness = sharpness,
            dtSecOverride = dtSecOverride,
            publishToBus = publishToBus,
        )
    }

    /**
     * Processes an interleaved float PCM buffer in one analysis block.
     */
    fun processInterleavedFloat(
        samples: FloatArray,
        frames: Int,
        channelCount: Int = channels,
        sharpness: Float = BassMeterBus.sharpness,
    ): Float {
        val safeChannels = channelCount.coerceAtLeast(1)
        val maxFrames = samples.size / safeChannels
        val safeFrames = minOf(frames, maxFrames)
        if (safeFrames <= 0) return lastTargetEnergy
        var localLpLow = lpLow
        var localLpMid = lpMid
        var localSumSqLow = 0.0
        var localSumSqMid = 0.0
        var idx = 0
        for (f in 0 until safeFrames) {
            val x = if (safeChannels >= 2) {
                0.5f * (samples[idx] + samples[idx + 1])
            } else {
                samples[idx]
            }
            idx += safeChannels
            localLpLow += alphaLow * (x - localLpLow)
            localLpMid += alphaMid * (x - localLpMid)
            val mid = localLpMid - localLpLow
            localSumSqLow += (localLpLow * localLpLow).toDouble()
            localSumSqMid += (mid * mid).toDouble()
        }
        lpLow = localLpLow
        lpMid = localLpMid
        return finishBlock(localSumSqLow, localSumSqMid, safeFrames, sharpness)
    }

    fun processPcm16Le(buf: ByteArray, length: Int) {
        val safeChannels = channels.coerceAtLeast(1)
        val safeLength = length.coerceIn(0, buf.size)
        val bytesPerFrame = safeChannels * 2
        val frames = safeLength / bytesPerFrame
        var offset = 0
        for (f in 0 until frames) {
            var mono = 0f
            for (c in 0 until safeChannels) {
                val lo = buf[offset].toInt() and 0xFF
                val hi = buf[offset + 1].toInt()
                val s16 = (hi shl 8) or lo
                mono += s16 / 32768f
                offset += 2
            }
            mono /= safeChannels.toFloat()
            processMonoSample(mono)
        }
    }

    fun processMonoSample(mono: Float) {
        lpLow += alphaLow * (mono - lpLow)
        lpMid += alphaMid * (mono - lpMid)
        val mid = lpMid - lpLow
        sumSqLow += (lpLow * lpLow).toDouble()
        sumSqMid += (mid * mid).toDouble()
        frameCount++

        if (frameCount >= blockSize) {
            val sLow = sumSqLow
            val sMid = sumSqMid
            val count = frameCount
            sumSqLow = 0.0
            sumSqMid = 0.0
            frameCount = 0
            finishBlock(sLow, sMid, count, BassMeterBus.sharpness)
        }
    }

    /**
     * Feeds pre-filtered dual-band RMS values (~160 Hz low and 160-1800 Hz mid) into the
     * exact ios-tweak adaptive beat energy detector.
     */
    fun processBandRms(
        rmsLow: Float,
        rmsMid: Float,
        dtSec: Float = (blockSize.toDouble() / sr).toFloat(),
        sharpness: Float = BassMeterBus.sharpness,
        publishToBus: Boolean = true,
        updateDjTelemetry: Boolean = BassMeterBus.captureEnabled,
    ): Float {
        val safeLow = if (rmsLow.isFinite() && rmsLow > 0f) rmsLow else 0f
        val safeMid = if (rmsMid.isFinite() && rmsMid > 0f) rmsMid else 0f
        val energy = 0.72f * safeLow + 0.28f * safeMid
        val dt = (if (dtSec.isFinite()) dtSec else 0.023f).coerceIn(0.004f, 0.08f)
        val realDtSec = if (dtSec.isFinite()) dtSec.coerceIn(0.001f, 0.5f) else dt

        var target = 0f
        var fluxForBpm = 0f
        if (energy < 1.5e-4f) {
            silentSec += dt
            if (silentSec > 0.40f) {
                primed = false
            }
        } else {
            silentSec = 0f
            val x = ln(energy * 64.0f + 1.0f)
            if (!primed) {
                primed = true
                meanLog = x
                varLog = 0.09f
                prevLog = x
            } else {
                val alphaStats = (1.0 - exp((-dt / 1.8f).toDouble())).toFloat()
                val delta = x - meanLog
                meanLog += alphaStats * delta
                varLog += alphaStats * (delta * delta - varLog)
                val sigma = sqrt(max(0f, varLog)).coerceAtLeast(0.055f)

                val z = (x - meanLog) / sigma
                val flux = max(0f, x - prevLog) / sigma
                fluxForBpm = flux
                prevLog = x

                val normZ = ((z + 0.40f) / 1.95f).coerceIn(0f, 1f)
                val normFlux = (flux / 1.35f).coerceIn(0f, 1f)

                val s = sharpness.coerceIn(0.15f, 1.0f)
                val wZ = 0.92f - 0.32f * s
                val wFlux = 0.25f + 0.45f * s
                val raw = (normZ * wZ + normFlux * wFlux).coerceIn(0f, 1f)
                target = raw.toDouble().pow((0.85f + 0.95f * s).toDouble()).toFloat()
            }
        }

        elapsedMs += realDtSec.toDouble() * 1000.0
        bpmTracker.onBandEnergy(safeLow, safeMid, fluxForBpm, elapsedMs.toLong())

        if (updateDjTelemetry) {
            DjTelemetryBus.updateFromTracker(bpmTracker)
        }

        lastTargetEnergy = target
        if (publishToBus) {
            BassMeterBus.publishTargetEnergy(target)
            val smoothed = internalSmoother.step(target, dt.toDouble(), sharpness)
            BassMeterBus.publishPcmLevel(smoothed)
        }
        return target
    }

    private fun finishBlock(
        blockSumSqLow: Double,
        blockSumSqMid: Double,
        frames: Int,
        sharpness: Float,
        dtSecOverride: Float? = null,
        publishToBus: Boolean = true,
    ): Float {
        val rmsLow = sqrt((blockSumSqLow / frames.toDouble()).toFloat())
        val rmsMid = sqrt((blockSumSqMid / frames.toDouble()).toFloat())
        val dt = dtSecOverride ?: (frames.toDouble() / sr).toFloat()
        return processBandRms(
            rmsLow = rmsLow,
            rmsMid = rmsMid,
            dtSec = dt,
            sharpness = sharpness,
            publishToBus = publishToBus,
        )
    }

    companion object {
        const val DEFAULT_BLOCK_SIZE: Int = 1024
    }
}
