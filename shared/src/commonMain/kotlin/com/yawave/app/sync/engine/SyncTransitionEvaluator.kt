package com.yawave.app.sync.engine

import com.yawave.app.audio.DjCrossover
import com.yawave.app.audio.DjDeckDspFrame
import com.yawave.app.audio.DjDeckFilterMode
import com.yawave.app.audio.DjLimiterMode
import com.yawave.app.audio.DjTransitionPair
import com.yawave.app.sync.protocol.SyncEqPresetType
import com.yawave.app.sync.protocol.SyncTransitionCurve
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

data class SyncTransitionParams(
    val commandId: String = "",
    val fromTrackId: String,
    val toTrackId: String,
    val transitionStartHostMonoMs: Long,
    val durationMs: Long,
    val deckACueOutMs: Long = 0L,
    val deckBCueInMs: Long = 0L,
    val deckAStartRate: Float = 1.0f,
    val deckAEndRate: Float = 1.0f,
    val deckBStartRate: Float = 1.0f,
    val deckBEndRate: Float = 1.0f,
    val incomingGainTrim: Float = 1.0f,
    val curveType: SyncTransitionCurve = SyncTransitionCurve.EQUAL_POWER,
    val eqPresetType: SyncEqPresetType = SyncEqPresetType.NONE,
    val syncTempoBpm: Float? = null,
)

/**
 * Pure deterministic transition evaluator shared by Host and Guest so both evaluate identical
 * DSP gain, 3-band EQ, filter sweep, and tempo ramp frames from synchronized monotonic progress.
 */
object SyncTransitionEvaluator {
    private const val MIN_TEMPO_RATE = 0.75f
    private const val MAX_TEMPO_RATE = 1.35f

    fun evaluate(progress: Float, params: SyncTransitionParams): DjTransitionPair {
        val t = (if (progress.isFinite()) progress else 0f).coerceIn(0f, 1f)
        val (outGain, inGain) = evaluateVolumeCurve(t, params.curveType)

        val safeAStart = params.deckAStartRate.finiteOr(1.0f)
        val safeAEnd = params.deckAEndRate.finiteOr(1.0f)
        val safeBStart = params.deckBStartRate.finiteOr(1.0f)
        val safeBEnd = params.deckBEndRate.finiteOr(1.0f)
        val rateA = lerp(safeAStart, safeAEnd, t).coerceIn(MIN_TEMPO_RATE, MAX_TEMPO_RATE)
        val rateB = lerp(safeBStart, safeBEnd, t).coerceIn(MIN_TEMPO_RATE, MAX_TEMPO_RATE)

        val outLow: Float
        val outMid: Float
        val outHigh: Float
        val inLow: Float
        val inMid: Float
        val inHigh: Float
        val outFilterMode: DjDeckFilterMode
        val outFilterCutoffHz: Float
        val inFilterMode: DjDeckFilterMode
        val inFilterCutoffHz: Float

        when (params.eqPresetType) {
            SyncEqPresetType.NONE -> {
                outLow = outGain
                outMid = outGain
                outHigh = outGain
                inLow = inGain
                inMid = inGain
                inHigh = inGain
                outFilterMode = DjDeckFilterMode.Bypass
                outFilterCutoffHz = 20f
                inFilterMode = DjDeckFilterMode.Bypass
                inFilterCutoffHz = 18_000f
            }

            SyncEqPresetType.BASS_SWAP -> {
                val outBassCutK = smoothstep(((t - 0.25f) / 0.30f).coerceIn(0f, 1f))
                val inBassInK = smoothstep(((t - 0.45f) / 0.20f).coerceIn(0f, 1f))
                outLow = outGain * (1f - outBassCutK)
                outMid = outGain
                outHigh = outGain
                inLow = inGain * inBassInK
                inMid = inGain
                inHigh = inGain
                outFilterMode = DjDeckFilterMode.Bypass
                outFilterCutoffHz = 20f
                inFilterMode = DjDeckFilterMode.Bypass
                inFilterCutoffHz = 18_000f
            }

            SyncEqPresetType.FILTER_SWEEP -> {
                outLow = outGain
                outMid = outGain
                outHigh = outGain
                inLow = inGain
                inMid = inGain
                inHigh = inGain
                outFilterMode = DjDeckFilterMode.HighPass
                outFilterCutoffHz = logSweepHz(40f, 3500f, t)
                inFilterMode = DjDeckFilterMode.LowPass
                inFilterCutoffHz = logSweepHz(500f, 18_000f, t)
            }

            SyncEqPresetType.HYBRID_CLUB -> {
                val outBassCutK = smoothstep(((t - 0.25f) / 0.30f).coerceIn(0f, 1f))
                val inBassInK = smoothstep(((t - 0.45f) / 0.20f).coerceIn(0f, 1f))
                outLow = outGain * (1f - outBassCutK)
                outMid = outGain
                outHigh = outGain
                inLow = inGain * inBassInK
                inMid = inGain
                inHigh = inGain
                if (t > 0.55f) {
                    val tailT = ((t - 0.55f) / 0.45f).coerceIn(0f, 1f)
                    outFilterMode = DjDeckFilterMode.HighPass
                    outFilterCutoffHz = logSweepHz(40f, 2200f, tailT)
                } else {
                    outFilterMode = DjDeckFilterMode.Bypass
                    outFilterCutoffHz = 20f
                }
                inFilterMode = DjDeckFilterMode.Bypass
                inFilterCutoffHz = 18_000f
            }
        }

        val outgoing = DjDeckDspFrame(
            volume = 1f,
            lowGain = outLow.finiteOr(0f),
            midGain = outMid.finiteOr(0f),
            highGain = outHigh.finiteOr(0f),
            lowCrossHz = DjCrossover.LOW_SPLIT_HZ.toFloat(),
            highCrossHz = DjCrossover.HIGH_SPLIT_HZ.toFloat(),
            filterOrder24Db = true,
            filterMode = outFilterMode,
            filterCutoffHz = outFilterCutoffHz.finiteOr(20f),
            filterQ = 0.707f,
            playbackRate = rateA,
            preservePitch = true,
            echoWet = 0f,
            echoFeedback = 0f,
            echoDelayMs = 320f,
            limiterMode = DjLimiterMode.SoftTanh,
            limiterCeilingLinear = 1f,
        )
        val incoming = DjDeckDspFrame(
            volume = 1f,
            lowGain = inLow.finiteOr(0f),
            midGain = inMid.finiteOr(0f),
            highGain = inHigh.finiteOr(0f),
            lowCrossHz = DjCrossover.LOW_SPLIT_HZ.toFloat(),
            highCrossHz = DjCrossover.HIGH_SPLIT_HZ.toFloat(),
            filterOrder24Db = true,
            filterMode = inFilterMode,
            filterCutoffHz = inFilterCutoffHz.finiteOr(18_000f),
            filterQ = 0.707f,
            playbackRate = rateB,
            preservePitch = true,
            echoWet = 0f,
            echoFeedback = 0f,
            echoDelayMs = 320f,
            limiterMode = DjLimiterMode.SoftTanh,
            limiterCeilingLinear = 1f,
        )
        return DjTransitionPair(
            outgoing = outgoing,
            incoming = incoming,
            effectiveSwapPoint = 0.5f,
        )
    }

    /**
     * Exact trapezoidal integral of the linear rate ramp `r(u) = startRate + (endRate - startRate) * (u / durationMs)`
     * over `u in [0, min(elapsedMs, durationMs)]`, plus `endRate * max(0, elapsedMs - durationMs)`.
     */
    fun expectedPositionMsWithRateRamp(
        startPositionMs: Long,
        elapsedMs: Long,
        durationMs: Long,
        startRate: Float,
        endRate: Float,
    ): Long {
        if (elapsedMs <= 0L) return startPositionMs
        val safeStart = (if (startRate.isFinite()) startRate.toDouble() else 1.0).coerceAtLeast(0.0)
        val safeEnd = (if (endRate.isFinite()) endRate.toDouble() else 1.0).coerceAtLeast(0.0)
        val safeElapsed = elapsedMs.toDouble()
        if (durationMs <= 0L) {
            return startPositionMs + (safeEnd * safeElapsed).roundToLong()
        }
        val dur = durationMs.toDouble()
        val rampElapsed = min(safeElapsed, dur)
        val rateAtRampEnd = safeStart + (safeEnd - safeStart) * (rampElapsed / dur)
        val rampAdvance = 0.5 * (safeStart + rateAtRampEnd) * rampElapsed
        val postRampElapsed = (safeElapsed - dur).coerceAtLeast(0.0)
        val postAdvance = safeEnd * postRampElapsed
        return startPositionMs + (rampAdvance + postAdvance).roundToLong()
    }

    private fun evaluateVolumeCurve(t: Float, curveType: SyncTransitionCurve): Pair<Float, Float> {
        if (t <= 0f) return 1f to 0f
        if (t >= 1f) return 0f to 1f
        return when (curveType) {
            SyncTransitionCurve.LINEAR -> (1f - t) to t
            SyncTransitionCurve.EQUAL_POWER -> {
                val angle = t.toDouble() * (PI * 0.5)
                cos(angle).toFloat().coerceIn(0f, 1f) to sin(angle).toFloat().coerceIn(0f, 1f)
            }
            SyncTransitionCurve.S_CURVE -> {
                val s = smoothstep(t)
                (1f - s) to s
            }
        }
    }

    private fun smoothstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float =
        a + (b - a) * t.coerceIn(0f, 1f)

    private fun logSweepHz(startHz: Float, endHz: Float, t: Float): Float {
        val u = t.coerceIn(0f, 1f).toDouble()
        return exp(ln(startHz.toDouble()) + (ln(endHz.toDouble()) - ln(startHz.toDouble())) * u).toFloat()
    }

    private fun Float.finiteOr(fallback: Float): Float =
        if (isFinite()) this else fallback
}
