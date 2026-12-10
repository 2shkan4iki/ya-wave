package com.yawave.app.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shared real-time bass/beat level bus fed by audio decoding and polled by UI animations.
 * Ported from FckYMusic `yamusic-rs/crates/core/src/audio/meter.rs`.
 */
object BassMeterBus {
    @Volatile
    var bassLevel: Float = 0f
        private set

    @Volatile
    var sharpness: Float = 0.35f
        private set

    @Volatile
    var hasLivePcmTap: Boolean = false
        private set

    fun setSharpnessPercent(percent: Int) {
        val norm = percent.coerceIn(0, 100) / 100f
        sharpness = (0.15f + 0.85f * norm).coerceIn(0.15f, 1.0f)
    }

    fun publishPcmLevel(level: Float) {
        hasLivePcmTap = true
        bassLevel = level.coerceIn(0f, 1f)
    }

    fun clearPcmTap() {
        hasLivePcmTap = false
        bassLevel = 0f
    }

    fun reset() {
        bassLevel = 0f
    }
}

/**
 * Adaptive 2-band beat/bass envelope detector (160 Hz low + 1800 Hz mid, 12 ms hop,
 * 1.8 s rolling EMA z-score + onset flux, C1 two-stage asymmetric smoothing).
 */
class BassMeter(
    sampleRate: Float = 48_000f,
    private val channels: Int = 2,
) {
    private val sr = sampleRate.coerceAtLeast(8_000f)
    private val alphaLow = 1f - exp((-2.0 * PI * 160.0 / sr).toDouble()).toFloat()
    private val alphaMid = 1f - exp((-2.0 * PI * 1800.0 / sr).toDouble()).toFloat()
    private val hopFrames = max(64, (sr * 0.012f).roundToInt())
    private val dt = hopFrames / sr
    private val alphaStats = 1f - exp((-dt / 1.8f).toDouble()).toFloat()

    private var lpLow = 0f
    private var lpMid = 0f
    private var sumLowSq = 0f
    private var sumMidSq = 0f
    private var frameCount = 0

    private var primed = false
    private var silenceSec = 0f
    private var mean = 0f
    private var variance = 0.04f
    private var prevLog = 0f
    private var env = 0f
    private var visual = 0f

    fun reset() {
        lpLow = 0f
        lpMid = 0f
        sumLowSq = 0f
        sumMidSq = 0f
        frameCount = 0
        primed = false
        silenceSec = 0f
        mean = 0f
        variance = 0.04f
        prevLog = 0f
        env = 0f
        visual = 0f
        BassMeterBus.publishPcmLevel(0f)
    }

    fun processPcm16Le(buf: ByteArray, length: Int) {
        val bytesPerFrame = channels * 2
        val frames = length / bytesPerFrame
        var offset = 0
        for (f in 0 until frames) {
            var mono = 0f
            for (c in 0 until channels) {
                val lo = buf[offset].toInt() and 0xFF
                val hi = buf[offset + 1].toInt()
                val s16 = (hi shl 8) or lo
                mono += s16 / 32768f
                offset += 2
            }
            mono /= channels.toFloat()
            processMonoSample(mono)
        }
    }

    fun processMonoSample(mono: Float) {
        lpLow += alphaLow * (mono - lpLow)
        lpMid += alphaMid * (mono - lpMid)
        val mid = lpMid - lpLow
        sumLowSq += lpLow * lpLow
        sumMidSq += mid * mid
        frameCount++

        if (frameCount >= hopFrames) {
            val inv = 1f / frameCount.toFloat()
            val rmsLow = sqrt(sumLowSq * inv)
            val rmsMid = sqrt(sumMidSq * inv)
            sumLowSq = 0f
            sumMidSq = 0f
            frameCount = 0
            stepHop(rmsLow, rmsMid)
        }
    }

    private fun stepHop(rmsLow: Float, rmsMid: Float) {
        val energy = 0.72f * rmsLow + 0.28f * rmsMid
        val s = BassMeterBus.sharpness.coerceIn(0.15f, 1.0f)

        val target = if (energy < 1.5e-4f) {
            silenceSec += dt
            if (silenceSec >= 0.40f) {
                primed = false
            }
            0f
        } else {
            silenceSec = 0f
            val x = ln(energy * 64f + 1f)
            if (!primed) {
                primed = true
                mean = x
                variance = 0.04f
                prevLog = x
                0f
            } else {
                val delta = x - mean
                mean += alphaStats * delta
                variance += alphaStats * (delta * delta - variance)
                val sigma = max(sqrt(variance.coerceAtLeast(0f)), 0.055f)
                val z = (x - mean) / sigma
                val flux = max(x - prevLog, 0f) / sigma
                prevLog = x

                val normZ = ((z + 0.40f) / 1.95f).coerceIn(0f, 1f)
                val normFlux = (flux / 1.35f).coerceIn(0f, 1f)
                val wZ = 0.92f - 0.32f * s
                val wFlux = 0.25f + 0.45f * s
                val raw = (normZ * wZ + normFlux * wFlux).coerceIn(0f, 1f)
                raw.toDouble().pow((0.85f + 0.95f * s).toDouble()).toFloat()
            }
        }

        val tauEnv = if (target > env) {
            0.016f + (1f - s) * 0.036f
        } else {
            0.105f + (1f - s) * 0.220f
        }
        env += (target - env) * (1f - exp((-dt / tauEnv).toDouble()).toFloat())

        val tauSmooth = 0.022f + (1f - s) * 0.042f
        visual += (env - visual) * (1f - exp((-dt / tauSmooth).toDouble()).toFloat())
        val out = if (visual < 0.003f) 0f else visual.coerceIn(0f, 1f)
        BassMeterBus.publishPcmLevel(out)
    }
}
