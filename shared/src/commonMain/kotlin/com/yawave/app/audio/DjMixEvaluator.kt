package com.yawave.app.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

enum class DjDeckFilterMode {
    Bypass,
    HighPass,
    LowPass,
    BandPass,
}

data class DjDeckDspFrame(
    val volume: Float,
    val lowGain: Float,
    val midGain: Float,
    val highGain: Float,
    val lowCrossHz: Float,
    val highCrossHz: Float,
    val filterOrder24Db: Boolean,
    val filterMode: DjDeckFilterMode,
    val filterCutoffHz: Float,
    val filterQ: Float,
    val playbackRate: Float,
    val preservePitch: Boolean,
    val echoWet: Float,
    val echoFeedback: Float,
    val echoDelayMs: Float,
    val limiterMode: DjLimiterMode,
    val limiterCeilingLinear: Float,
) {
    /** Weighted scalar gain fallback for players without multi-band DSP. */
    fun weightedScalarGain(): Float =
        (volume * (0.45f * lowGain + 0.35f * midGain + 0.20f * highGain)).coerceIn(0f, 1.5f)
}

data class DjTransitionPair(
    val outgoing: DjDeckDspFrame,
    val incoming: DjDeckDspFrame,
    val effectiveSwapPoint: Float,
)

/**
 * Stateless evaluator computing per-deck DSP frames for both V1 (legacy 3-band crossover)
 * and V2 (Pro DJ Studio) transitions.
 */
object DjMixEvaluator {
    private const val V1_SWAP_POINT = 0.51f

    /**
     * Latches the bass swap point at transition start, nudging within ±0.06 toward the nearest
     * detected beat boundary when beat quantization is enabled and confidence >= 0.35.
     */
    fun resolveQuantizedSwapPoint(
        settings: DjMixSettings,
        beatPhase01: Float?,
        beatConfidence: Float,
    ): Float {
        val s = settings.sanitized()
        if (!s.beatQuantizeSwap ||
            beatPhase01 == null ||
            !beatPhase01.isFinite() ||
            !beatConfidence.isFinite() ||
            beatConfidence < 0.35f
        ) {
            return s.bassSwapPoint.coerceIn(0.12f, 0.88f)
        }
        val phase = beatPhase01.coerceIn(0f, 1f)
        val distToBeat = if (phase <= 0.5f) -phase else (1f - phase)
        val nudge = (distToBeat * 0.12f).coerceIn(-0.06f, 0.06f)
        return (s.bassSwapPoint + nudge).coerceIn(0.12f, 0.88f)
    }

    /**
     * Computes gain trim for the incoming track clamped within ±4 dB (`0.63f..1.58f`).
     */
    fun computeAutoGainTrim(outgoingRms: Float, incomingRms: Float): Float {
        if (!outgoingRms.isFinite() || !incomingRms.isFinite() ||
            outgoingRms <= 1e-4f || incomingRms <= 1e-4f
        ) {
            return 1f
        }
        return (outgoingRms / incomingRms).coerceIn(0.63f, 1.58f)
    }

    fun evaluate(
        settings: DjMixSettings,
        progress: Float,
        outgoingBpm: Float? = null,
        incomingBpm: Float? = null,
        quantizedSwapPoint: Float? = null,
        incomingGainTrim: Float = 1f,
    ): DjTransitionPair {
        val s = settings.sanitized()
        val p = (if (progress.isFinite()) progress else 0f).coerceIn(0f, 1f)

        if (s.engineVersion == DjEngineVersion.V1) {
            return evaluateV1(p)
        }
        return evaluateV2(
            s = s,
            p = p,
            outgoingBpm = outgoingBpm,
            incomingBpm = incomingBpm,
            quantizedSwapPoint = quantizedSwapPoint,
            incomingGainTrim = incomingGainTrim,
        )
    }

    private fun evaluateV1(p: Float): DjTransitionPair {
        val (outLow, outMid, outHigh) = DjCrossover.outgoingGains(p)
        val (inLow, inMid, inHigh) = DjCrossover.incomingGains(p)
        val outgoing = DjDeckDspFrame(
            volume = 1f,
            lowGain = outLow,
            midGain = outMid,
            highGain = outHigh,
            lowCrossHz = DjCrossover.LOW_SPLIT_HZ.toFloat(),
            highCrossHz = DjCrossover.HIGH_SPLIT_HZ.toFloat(),
            filterOrder24Db = false,
            filterMode = DjDeckFilterMode.Bypass,
            filterCutoffHz = 20f,
            filterQ = 0.707f,
            playbackRate = 1f,
            preservePitch = true,
            echoWet = 0f,
            echoFeedback = 0f,
            echoDelayMs = 320f,
            limiterMode = DjLimiterMode.Off,
            limiterCeilingLinear = 1f,
        )
        val incoming = outgoing.copy(
            lowGain = inLow,
            midGain = inMid,
            highGain = inHigh,
        )
        return DjTransitionPair(
            outgoing = outgoing,
            incoming = incoming,
            effectiveSwapPoint = V1_SWAP_POINT,
        )
    }

    private fun evaluateV2(
        s: DjMixSettings,
        p: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        quantizedSwapPoint: Float?,
        incomingGainTrim: Float,
    ): DjTransitionPair {
        val swapPoint = (quantizedSwapPoint?.takeIf { it.isFinite() } ?: s.bassSwapPoint)
            .coerceIn(0.12f, 0.88f)
        val swapHalf = (s.bassSwapWidth * 0.5f).coerceAtLeast(0.01f)
        val swapStart = (swapPoint - swapHalf).coerceIn(0.02f, 0.90f)
        val swapEnd = (swapPoint + swapHalf).coerceIn(swapStart + 0.02f, 0.98f)
        val bassKillLinear = if (s.bassKillDb <= -58f) 0f else 10f.pow(s.bassKillDb / 20f)

        // Overlap window mapping
        val outEnd = (0.5f + 0.5f * s.overlapRatio).coerceIn(0.5f, 1.0f)
        val inStart = (0.5f - 0.5f * s.overlapRatio).coerceIn(0.0f, 0.5f)
        val outT = (p / outEnd).coerceIn(0f, 1f)
        val inT = ((p - inStart) / (1f - inStart).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)

        var outVol = evaluateCurve(1f - outT, s.volumeCurve, s.curveTension)
        var inVol = evaluateCurve(inT, s.volumeCurve, s.curveTension)

        val swapK = smoothstep(((p - swapStart) / (swapEnd - swapStart)).coerceIn(0f, 1f))
        val midBell = sin(p * PI.toFloat()).coerceIn(0f, 1f)

        var outLow: Float
        var outMid: Float
        var outHigh: Float
        var inLow: Float
        var inMid: Float
        var inHigh: Float

        when (s.transitionStyle) {
            DjTransitionStyle.BassSwap -> {
                outLow = lerp(1f, bassKillLinear, swapK)
                inLow = lerp(bassKillLinear, 1f, swapK)
                outMid = (1f - s.midDuckDepth * 0.5f * midBell).coerceIn(0f, 1f)
                inMid = lerp(1f - s.midDuckDepth * 0.5f, 1f, swapK).coerceIn(0f, 1f)
                outHigh = lerp(1f, 0.5f + 0.5f * s.highBlend, outT).coerceIn(0f, 1f)
                inHigh = lerp(0.5f * (1f - s.highBlend), 1f, smoothstep((inT / 0.65f).coerceIn(0f, 1f)))
                    .coerceIn(0f, 1f)
            }
            DjTransitionStyle.FilterSweep -> {
                // Keep bands relatively open so the Color FX filter provides the tonal contour
                outLow = lerp(1f, bassKillLinear.coerceAtLeast(0.25f), swapK * 0.5f)
                inLow = lerp(0.5f, 1f, swapK)
                outMid = 1f
                inMid = 1f
                outHigh = 1f
                inHigh = lerp(0.75f, 1f, inT)
            }
            DjTransitionStyle.HybridClub -> {
                outLow = lerp(1f, bassKillLinear, swapK)
                inLow = lerp(bassKillLinear, 1f, swapK)
                outMid = (1f - s.midDuckDepth * midBell).coerceIn(0f, 1f)
                inMid = lerp(1f - s.midDuckDepth * 0.65f, 1f, smoothstep((p / swapEnd).coerceIn(0f, 1f)))
                    .coerceIn(0f, 1f)
                outHigh = lerp(1f, s.highBlend, smoothstep((p / outEnd).coerceIn(0f, 1f))).coerceIn(0f, 1f)
                inHigh = lerp(1f - s.highBlend, 1f, smoothstep((inT / 0.5f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
            }
            DjTransitionStyle.DropSlam -> {
                val preDropK = smoothstep((p / swapStart).coerceIn(0f, 1f))
                val postDropK = smoothstep(((p - swapStart) / (1f - swapStart).coerceAtLeast(1e-4f)).coerceIn(0f, 1f))
                outVol = (1f - postDropK.pow(0.75f)).coerceIn(0f, 1f)
                inVol = if (p < swapStart) 0.12f * preDropK else lerp(0.35f, 1f, swapK)
                outLow = lerp(1f, bassKillLinear, swapK)
                inLow = if (p < swapStart) 0f else lerp(bassKillLinear, 1f, swapK)
                outMid = lerp(1f, 0.35f, postDropK)
                inMid = if (p < swapStart) 0.30f * preDropK else lerp(0.65f, 1f, swapK)
                outHigh = lerp(1f, 0.25f, postDropK)
                inHigh = lerp(0.55f, 1f, swapK)
            }
            DjTransitionStyle.EchoWash -> {
                val dryFade = smoothstep(((p - 0.15f) / 0.65f).coerceIn(0f, 1f))
                outVol = (outVol * (1f - 0.55f * dryFade)).coerceIn(0f, 1f)
                outLow = lerp(1f, bassKillLinear, swapK)
                inLow = lerp(bassKillLinear, 1f, swapK)
                outMid = lerp(1f, 1f - s.midDuckDepth, dryFade).coerceIn(0f, 1f)
                inMid = lerp(0.75f, 1f, swapK)
                outHigh = lerp(1f, s.highBlend, dryFade).coerceIn(0f, 1f)
                inHigh = lerp(0.65f, 1f, inT)
            }
            DjTransitionStyle.VinylBrake -> {
                val brakeK = smoothstep(((p - 0.20f) / 0.80f).coerceIn(0f, 1f))
                outVol = (1f - brakeK.pow(1.4f)).coerceIn(0f, 1f)
                inVol = smoothstep(((p - 0.15f) / 0.55f).coerceIn(0f, 1f))
                outLow = lerp(1f, bassKillLinear.coerceAtLeast(0.15f), brakeK)
                inLow = lerp(0.25f, 1f, swapK)
                outMid = lerp(1f, 0.6f, brakeK)
                inMid = lerp(0.7f, 1f, inVol)
                outHigh = lerp(1f, 0.45f, brakeK)
                inHigh = lerp(0.75f, 1f, inVol)
            }
            DjTransitionStyle.VocalDuck -> {
                val vocalDuck = s.midDuckDepth.coerceAtLeast(0.45f)
                outLow = lerp(1f, bassKillLinear, swapK)
                inLow = lerp(bassKillLinear, 1f, swapK)
                outMid = lerp(1f, 1f - vocalDuck, smoothstep((p / swapEnd).coerceIn(0f, 1f))).coerceIn(0f, 1f)
                inMid = lerp(1f - vocalDuck, 1f, smoothstep(((p - swapStart) / (1f - swapStart).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)))
                    .coerceIn(0f, 1f)
                outHigh = lerp(1f, 0.80f, outT)
                inHigh = lerp(0.60f, 1f, inT)
            }
        }

        // Exact endpoints for clean track boundaries
        if (p <= 0f) {
            outVol = 1f
            inVol = 0f
            outLow = 1f
            outMid = 1f
            outHigh = 1f
        } else if (p >= 1f) {
            outVol = 0f
            inVol = 1f
            inLow = 1f
            inMid = 1f
            inHigh = 1f
        }

        // Color FX sweeps
        val effectiveDepth = if (s.transitionStyle == DjTransitionStyle.FilterSweep) {
            s.filterSweepDepth.coerceAtLeast(0.75f)
        } else {
            s.filterSweepDepth
        }
        val (outFilterMode, outCutoff, outFilterQ, inFilterMode, inCutoff) = evaluateColorFilters(
            type = s.filterType,
            p = p,
            depth = effectiveDepth,
            baseQ = s.filterResonanceQ,
        )

        // Echo tail
        val echoActive = s.echoTailEnabled || s.transitionStyle == DjTransitionStyle.EchoWash
        val outEchoWet = if (echoActive) {
            val wetTarget = if (s.transitionStyle == DjTransitionStyle.EchoWash) {
                s.echoWetMix.coerceAtLeast(0.35f)
            } else {
                s.echoWetMix
            }
            val ramp = smoothstep(((p - 0.15f) / 0.70f).coerceIn(0f, 1f))
            (wetTarget * ramp).coerceIn(0f, 0.85f)
        } else {
            0f
        }
        val outEchoFeedback = if (echoActive) s.echoFeedback else 0f

        // Tempo sync & vinyl brake playback rate
        val outRate: Float
        val outPreservePitch: Boolean
        if (s.transitionStyle == DjTransitionStyle.VinylBrake) {
            val brakeT = smoothstep(((p - 0.20f) / 0.80f).coerceIn(0f, 1f))
            val minRate = (1f - 0.85f * s.vinylBrakeDepth).coerceAtLeast(0.15f)
            outRate = lerp(1f, minRate, brakeT).coerceIn(0.15f, 1f)
            outPreservePitch = false
        } else {
            outRate = 1f
            outPreservePitch = s.keyLock
        }

        val inRate = evaluateIncomingPlaybackRate(s, p, outgoingBpm, incomingBpm)

        // Auto-gain match tapering smoothly back to unity at p = 1
        if (s.autoGainMatch && p < 1f) {
            val trim = (if (incomingGainTrim.isFinite()) incomingGainTrim else 1f).coerceIn(0.63f, 1.58f)
            val effectiveTrim = lerp(trim, 1f, smoothstep(p))
            inVol = (inVol * effectiveTrim).coerceIn(0f, 1.6f)
        }

        val ceilingLinear = 10f.pow(s.limiterCeilingDb / 20f).coerceIn(0.5f, 1.0f)

        val outgoing = DjDeckDspFrame(
            volume = outVol.finiteOr(0f),
            lowGain = outLow.finiteOr(0f),
            midGain = outMid.finiteOr(0f),
            highGain = outHigh.finiteOr(0f),
            lowCrossHz = s.lowCrossHz.toFloat(),
            highCrossHz = s.highCrossHz.toFloat(),
            filterOrder24Db = s.filterOrder24Db,
            filterMode = outFilterMode,
            filterCutoffHz = outCutoff.finiteOr(20f),
            filterQ = outFilterQ.finiteOr(s.filterResonanceQ),
            playbackRate = outRate.finiteOr(1f),
            preservePitch = outPreservePitch,
            echoWet = outEchoWet.finiteOr(0f),
            echoFeedback = outEchoFeedback.finiteOr(0f),
            echoDelayMs = s.echoDelayMs.toFloat(),
            limiterMode = s.limiterMode,
            limiterCeilingLinear = ceilingLinear,
        )
        val incoming = DjDeckDspFrame(
            volume = inVol.finiteOr(0f),
            lowGain = inLow.finiteOr(0f),
            midGain = inMid.finiteOr(0f),
            highGain = inHigh.finiteOr(0f),
            lowCrossHz = s.lowCrossHz.toFloat(),
            highCrossHz = s.highCrossHz.toFloat(),
            filterOrder24Db = s.filterOrder24Db,
            filterMode = inFilterMode,
            filterCutoffHz = inCutoff.finiteOr(18_000f),
            filterQ = s.filterResonanceQ,
            playbackRate = inRate.finiteOr(1f),
            preservePitch = s.keyLock,
            echoWet = 0f,
            echoFeedback = 0f,
            echoDelayMs = s.echoDelayMs.toFloat(),
            limiterMode = s.limiterMode,
            limiterCeilingLinear = ceilingLinear,
        )
        return DjTransitionPair(
            outgoing = outgoing,
            incoming = incoming,
            effectiveSwapPoint = swapPoint,
        )
    }

    private fun evaluateCurve(u: Float, curve: DjVolumeCurve, tension: Float): Float {
        val x = u.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val tensionExp = 2f.pow(-tension.coerceIn(-1f, 1f))
        val warped = x.pow(tensionExp).coerceIn(0f, 1f)
        return when (curve) {
            DjVolumeCurve.EqualPower -> sin(warped * (PI * 0.5)).toFloat().coerceIn(0f, 1f)
            DjVolumeCurve.Linear -> warped
            DjVolumeCurve.Exponential -> (warped * warped).coerceIn(0f, 1f)
            DjVolumeCurve.SCurve -> smoothstep(warped)
            DjVolumeCurve.ClubLog -> (1f - (1f - warped).pow(2.4f)).coerceIn(0f, 1f)
        }
    }

    private data class ColorFilterEval(
        val outMode: DjDeckFilterMode,
        val outCutoff: Float,
        val outQ: Float,
        val inMode: DjDeckFilterMode,
        val inCutoff: Float,
    )

    private fun evaluateColorFilters(
        type: DjColorFilterType,
        p: Float,
        depth: Float,
        baseQ: Float,
    ): ColorFilterEval {
        if (type == DjColorFilterType.Off || depth <= 0.001f) {
            return ColorFilterEval(DjDeckFilterMode.Bypass, 20f, baseQ, DjDeckFilterMode.Bypass, 18_000f)
        }
        val sweep = (p * depth).coerceIn(0f, 1f)
        return when (type) {
            DjColorFilterType.Off ->
                ColorFilterEval(DjDeckFilterMode.Bypass, 20f, baseQ, DjDeckFilterMode.Bypass, 18_000f)
            DjColorFilterType.HpfOut ->
                ColorFilterEval(
                    outMode = DjDeckFilterMode.HighPass,
                    outCutoff = logSweepHz(25f, 3500f, sweep),
                    outQ = baseQ,
                    inMode = DjDeckFilterMode.Bypass,
                    inCutoff = 18_000f,
                )
            DjColorFilterType.LpfOut ->
                ColorFilterEval(
                    outMode = DjDeckFilterMode.LowPass,
                    outCutoff = logSweepHz(18_000f, 220f, sweep),
                    outQ = baseQ,
                    inMode = DjDeckFilterMode.Bypass,
                    inCutoff = 18_000f,
                )
            DjColorFilterType.DualOpposing -> {
                val inSweep = (1f - (1f - p) * depth).coerceIn(0f, 1f)
                ColorFilterEval(
                    outMode = DjDeckFilterMode.HighPass,
                    outCutoff = logSweepHz(25f, 3200f, sweep),
                    outQ = baseQ,
                    inMode = DjDeckFilterMode.LowPass,
                    inCutoff = logSweepHz(350f, 18_000f, inSweep),
                )
            }
            DjColorFilterType.BandpassWash -> {
                if (p <= 0.005f) {
                    ColorFilterEval(
                        outMode = DjDeckFilterMode.Bypass,
                        outCutoff = 500f,
                        outQ = 0.55f,
                        inMode = DjDeckFilterMode.Bypass,
                        inCutoff = 18_000f,
                    )
                } else {
                    val qRamp = smoothstep(((p - 0.005f) / 0.175f).coerceIn(0f, 1f))
                    ColorFilterEval(
                        outMode = DjDeckFilterMode.BandPass,
                        outCutoff = logSweepHz(500f, 2800f, sweep),
                        outQ = lerp(0.55f, baseQ, qRamp),
                        inMode = DjDeckFilterMode.Bypass,
                        inCutoff = 18_000f,
                    )
                }
            }
        }
    }

    private fun evaluateIncomingPlaybackRate(
        s: DjMixSettings,
        p: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
    ): Float {
        if (s.tempoSyncMode == DjTempoSyncMode.Off ||
            outgoingBpm == null || incomingBpm == null ||
            !outgoingBpm.isFinite() || !incomingBpm.isFinite() ||
            outgoingBpm <= 20f || incomingBpm <= 20f
        ) {
            return 1f
        }
        // Octave-normalize outgoing BPM relative to incoming BPM (handles e.g. 75 <-> 150 BPM)
        var targetBpm = outgoingBpm
        while (targetBpm < incomingBpm * 0.7071f) targetBpm *= 2f
        while (targetBpm > incomingBpm * 1.4142f) targetBpm *= 0.5f

        val maxShift = (s.maxPitchShiftPct / 100f).coerceIn(0.02f, 0.12f)
        val matchedRate = (targetBpm / incomingBpm).coerceIn(1f - maxShift, 1f + maxShift)

        return when (s.tempoSyncMode) {
            DjTempoSyncMode.Off -> 1f
            DjTempoSyncMode.LockRange -> matchedRate
            DjTempoSyncMode.RampBack -> lerp(matchedRate, 1f, smoothstep(p))
        }
    }

    private fun smoothstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)

    private fun logSweepHz(startHz: Float, endHz: Float, t: Float): Float {
        val u = t.coerceIn(0f, 1f).toDouble()
        return exp(ln(startHz.toDouble()) + (ln(endHz.toDouble()) - ln(startHz.toDouble())) * u).toFloat()
    }

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
}
