package com.yawave.app.audio

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Full-track or metadata-derived structural & spectral profile used by the Auto DJ planner,
 * Manual SmartPhrase cueing, and waveform/transition UI previews.
 */
@Immutable
data class TrackAudioProfile(
    val trackId: String,
    val durationSec: Float,
    val isFullAnalysis: Boolean,
    val energyCurve: List<Float>,
    val bassCurve: List<Float>,
    val vocalCurve: List<Float>,
    val highCurve: List<Float>,
    val energyScaleRms: Float,
    val bpm: Float?,
    val bpmConfidence: Float,
    val beatPeriodSec: Float?,
    val integratedRms: Float,
    val integratedDb: Float,
    val peakDb: Float,
    val dynamicRangeDb: Float,
    val firstBeatSec: Float,
    val firstDropSec: Float,
    val peakHookSec: Float,
    val breakdownPointsSec: List<Float>,
    val phraseCuesSec: List<Float>,
    val outroStartSec: Float,
    val endOfAudioSec: Float,
    val beatsSec: List<Float> = emptyList(),
    val downbeatsSec: List<Float> = emptyList(),
    val musicalKey: String? = null,
    val camelotKey: String? = null,
    val keyConfidence: Float = 0f,
    val aiAnalyzed: Boolean = false,
) {
    /** Linearly samples a 0..1 curve at [timeSec], guarding empty/non-finite inputs. */
    fun sampleCurve(curve: List<Float>, timeSec: Float): Float {
        if (curve.isEmpty()) return 0f
        if (curve.size == 1 || !durationSec.isFinite() || durationSec <= 0f || !timeSec.isFinite()) {
            val v = curve.first()
            return if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        }
        val norm = (timeSec / durationSec).coerceIn(0f, 1f)
        val pos = norm * (curve.size - 1)
        val lo = floor(pos).toInt().coerceIn(0, curve.size - 1)
        val hi = (lo + 1).coerceAtMost(curve.size - 1)
        val frac = (pos - lo).coerceIn(0f, 1f)
        val a = curve[lo].let { if (it.isFinite()) it else 0f }
        val b = curve[hi].let { if (it.isFinite()) it else 0f }
        return (a + (b - a) * frac).coerceIn(0f, 1f)
    }

    /** Computes the mean of [curve] over `[startSec, endSec]` using [steps] samples. */
    fun meanCurve(curve: List<Float>, startSec: Float, endSec: Float, steps: Int = 12): Float {
        if (curve.isEmpty()) return 0f
        val safeDur = if (durationSec.isFinite() && durationSec > 0f) durationSec else 0f
        val s = (if (startSec.isFinite()) startSec else 0f).coerceIn(0f, safeDur)
        val e = (if (endSec.isFinite()) endSec else s).coerceIn(s, safeDur)
        if (e - s <= 1e-4f) return sampleCurve(curve, s)
        val safeSteps = steps.coerceAtLeast(1)
        var acc = 0f
        for (i in 0 until safeSteps) {
            val t = s + (e - s) * ((i + 0.5f) / safeSteps)
            acc += sampleCurve(curve, t)
        }
        return (acc / safeSteps).coerceIn(0f, 1f)
    }

    /** Estimates absolute linear RMS in `[startSec, endSec]` from [energyCurve] and [energyScaleRms]. */
    fun windowRms(startSec: Float, endSec: Float): Float {
        val scale = if (energyScaleRms.isFinite() && energyScaleRms > 1e-6f) {
            energyScaleRms
        } else {
            return if (integratedRms.isFinite() && integratedRms > 0f) integratedRms else 0.1f
        }
        if (energyCurve.isEmpty()) {
            return if (integratedRms.isFinite() && integratedRms > 0f) integratedRms else scale
        }
        val safeDur = if (durationSec.isFinite() && durationSec > 0f) durationSec else 0f
        val s = (if (startSec.isFinite()) startSec else 0f).coerceIn(0f, safeDur)
        val e = (if (endSec.isFinite()) endSec else s).coerceIn(s, safeDur)
        if (e - s <= 1e-4f) {
            return (sampleCurve(energyCurve, s) * scale).coerceAtLeast(1e-5f)
        }
        val steps = 16
        var sumSq = 0f
        for (i in 0 until steps) {
            val t = s + (e - s) * ((i + 0.5f) / steps)
            val v = sampleCurve(energyCurve, t) * scale
            sumSq += v * v
        }
        return sqrt((sumSq / steps).coerceAtLeast(1e-10f))
    }

    /** Snaps [timeSec] to the nearest neural downbeat (when available) or 4-beat bar within `[minSec, maxSec]`. */
    fun snapToBar(timeSec: Float, minSec: Float, maxSec: Float): Float {
        val safeDur = if (durationSec.isFinite() && durationSec > 0f) durationSec else 0f
        val lo = (if (minSec.isFinite()) minSec else 0f).coerceIn(0f, safeDur)
        val hi = (if (maxSec.isFinite()) maxSec else lo).coerceIn(lo, safeDur)
        val t = (if (timeSec.isFinite()) timeSec else lo).coerceIn(lo, hi)

        if (downbeatsSec.isNotEmpty()) {
            val neuralDownbeat = findNearestTimestamp(downbeatsSec, t, lo, hi)
            if (neuralDownbeat != null) return neuralDownbeat
        }
        if (beatsSec.isNotEmpty()) {
            val neuralBeat = findNearestTimestamp(beatsSec, t, lo, hi)
            if (neuralBeat != null) return neuralBeat
        }

        val beat = beatPeriodSec?.takeIf { it.isFinite() && it > 0.1f }
        if (beat == null || !bpmConfidence.isFinite() || bpmConfidence < 0.25f) {
            return t
        }
        val anchor = if (firstBeatSec.isFinite() && firstBeatSec >= 0f) firstBeatSec else 0f
        val bar = beat * 4f
        val barCandidate = findNearestGridPoint(t, anchor, bar, lo, hi)
        if (barCandidate != null) return barCandidate
        return findNearestGridPoint(t, anchor, beat, lo, hi) ?: t
    }

    private fun findNearestTimestamp(
        timestamps: List<Float>,
        target: Float,
        lo: Float,
        hi: Float,
    ): Float? {
        var best: Float? = null
        var bestDist = Float.POSITIVE_INFINITY
        for (ts in timestamps) {
            if (!ts.isFinite() || ts < lo || ts > hi) continue
            val d = kotlin.math.abs(ts - target)
            if (d < bestDist) {
                bestDist = d
                best = ts
            }
        }
        return best
    }

    private fun findNearestGridPoint(
        target: Float,
        anchor: Float,
        period: Float,
        lo: Float,
        hi: Float,
    ): Float? {
        if (period <= 1e-4f) return null
        val kCenter = ((target - anchor) / period).roundToInt()
        var best: Float? = null
        var bestDist = Float.POSITIVE_INFINITY
        for (dk in -2..2) {
            val cand = anchor + (kCenter + dk) * period
            if (cand in lo..hi) {
                val dist = kotlin.math.abs(cand - target)
                if (dist < bestDist) {
                    bestDist = dist
                    best = cand
                }
            }
        }
        return best
    }

    companion object {
        const val CURVE_BINS: Int = 128

        /**
         * Synthesizes a coarse metadata-driven profile when PCM decoding is unavailable or
         * skipped, honoring Yandex R128 loudness and fade cues when present.
         */
        fun fromMetadata(
            trackId: String,
            durationSec: Float,
            energyHint: Float? = null,
            r128I: Float? = null,
            fadeInStartSec: Float? = null,
            fadeInStopSec: Float? = null,
            fadeOutStartSec: Float? = null,
            fadeOutStopSec: Float? = null,
        ): TrackAudioProfile {
            val dur = (if (durationSec.isFinite() && durationSec > 0f) durationSec else 180f).coerceAtLeast(1f)
            val energyBase = (energyHint?.takeIf { it.isFinite() } ?: 0.55f).coerceIn(0.15f, 1.0f)
            val intDb = (r128I?.takeIf { it.isFinite() } ?: -14f).coerceIn(-40f, -1f)
            val intRms = 10f.pow(intDb / 20f).coerceIn(1e-4f, 1f)
            val scaleRms = (intRms * 1.35f).coerceIn(1e-4f, 1f)
            val peakDb = (intDb + 8f).coerceIn(-30f, -0.2f)

            val firstBeat = (fadeInStartSec?.takeIf { it.isFinite() && it >= 0f } ?: (dur * 0.02f))
                .coerceIn(0f, dur * 0.25f)
            val firstDrop = (fadeInStopSec?.takeIf { it.isFinite() && it > firstBeat } ?: (dur * 0.16f))
                .coerceIn(firstBeat, dur * 0.45f)
            val endOfAudio = (fadeOutStopSec?.takeIf { it.isFinite() && it > firstDrop } ?: dur)
                .coerceIn((dur * 0.55f).coerceAtLeast(firstDrop), dur)
            val outroStart = (fadeOutStartSec?.takeIf { it.isFinite() && it > firstDrop }
                ?: (endOfAudio - 16f).coerceAtLeast(dur * 0.75f))
                .coerceIn(firstDrop, endOfAudio)
            val peakHook = (dur * 0.48f).coerceIn(firstDrop, outroStart)
            val breakdown = if (dur >= 60f) {
                listOf((dur * 0.62f).coerceIn(firstDrop, outroStart))
            } else {
                emptyList()
            }

            val energyCurve = List(CURVE_BINS) { idx ->
                val t = dur * idx.toFloat() / (CURVE_BINS - 1)
                val shape = when {
                    t < firstBeat -> 0.18f
                    t < firstDrop -> {
                        val u = ((t - firstBeat) / (firstDrop - firstBeat).coerceAtLeast(0.5f)).coerceIn(0f, 1f)
                        0.28f + 0.55f * u
                    }
                    t < outroStart -> {
                        val midDip = if (breakdown.isNotEmpty()) {
                            val d = kotlin.math.abs(t - breakdown.first()) / (dur * 0.08f).coerceAtLeast(1f)
                            if (d < 1f) 0.30f * (1f - d) else 0f
                        } else {
                            0f
                        }
                        (0.70f + 0.30f * energyBase - midDip).coerceIn(0.25f, 1f)
                    }
                    t <= endOfAudio -> {
                        val u = ((t - outroStart) / (endOfAudio - outroStart).coerceAtLeast(0.5f)).coerceIn(0f, 1f)
                        (0.70f * (1f - u) + 0.08f).coerceIn(0.05f, 1f)
                    }
                    else -> 0.02f
                }
                shape.coerceIn(0f, 1f)
            }
            val bassCurve = List(CURVE_BINS) { idx ->
                val t = dur * idx.toFloat() / (CURVE_BINS - 1)
                val e = energyCurve[idx]
                when {
                    t < firstDrop -> (e * 0.45f).coerceIn(0f, 1f)
                    t > outroStart -> (e * 0.50f).coerceIn(0f, 1f)
                    else -> (e * 0.92f).coerceIn(0f, 1f)
                }
            }
            val vocalCurve = List(CURVE_BINS) { idx ->
                val t = dur * idx.toFloat() / (CURVE_BINS - 1)
                val e = energyCurve[idx]
                when {
                    t < firstDrop -> 0.18f
                    t > outroStart -> 0.20f
                    else -> (0.45f + 0.35f * e).coerceIn(0f, 1f)
                }
            }
            val highCurve = List(CURVE_BINS) { idx ->
                (energyCurve[idx] * 0.78f + 0.10f).coerceIn(0f, 1f)
            }

            val cues = buildList {
                add(firstBeat)
                add(firstDrop)
                if (peakHook > firstDrop + 4f && peakHook < outroStart - 4f) add(peakHook)
                addAll(breakdown)
                add(outroStart)
            }.distinct().sorted()

            return TrackAudioProfile(
                trackId = trackId,
                durationSec = dur,
                isFullAnalysis = false,
                energyCurve = energyCurve,
                bassCurve = bassCurve,
                vocalCurve = vocalCurve,
                highCurve = highCurve,
                energyScaleRms = scaleRms,
                bpm = null,
                bpmConfidence = 0f,
                beatPeriodSec = null,
                integratedRms = intRms,
                integratedDb = intDb,
                peakDb = peakDb,
                dynamicRangeDb = (peakDb - intDb).coerceIn(0f, 30f),
                firstBeatSec = firstBeat,
                firstDropSec = firstDrop,
                peakHookSec = peakHook,
                breakdownPointsSec = breakdown,
                phraseCuesSec = cues,
                outroStartSec = outroStart,
                endOfAudioSec = endOfAudio,
            )
        }

        /**
         * Realistic pre-baked track profiles (200s @ 126 BPM outgoing, 190s @ 128 BPM incoming)
         * for UI previewing and tests.
         */
        fun demoProfile(outgoing: Boolean): TrackAudioProfile {
            val dur = if (outgoing) 200f else 190f
            val bpm = if (outgoing) 126f else 128f
            val beat = 60f / bpm
            val firstBeat = if (outgoing) 1.9f else 1.875f
            val firstDrop = if (outgoing) 30.48f else 28.125f
            val breakdown = if (outgoing) listOf(96.0f) else listOf(92.0f)
            val peakHook = if (outgoing) 126.0f else 120.0f
            val outroStart = if (outgoing) 168.0f else 160.0f
            val endOfAudio = if (outgoing) 196.0f else 186.0f

            val energyCurve = List(CURVE_BINS) { idx ->
                val t = dur * idx.toFloat() / (CURVE_BINS - 1)
                val groove = 0.06f * sin(2f * PI.toFloat() * idx / 8f)
                val base = when {
                    t < firstBeat -> 0.12f
                    t < firstDrop -> 0.30f + 0.45f * ((t - firstBeat) / (firstDrop - firstBeat))
                    t < breakdown[0] - 8f -> 0.85f + groove
                    t < breakdown[0] + 14f -> {
                        val u = kotlin.math.abs(t - (breakdown[0] + 3f)) / 11f
                        0.32f + 0.48f * u.coerceIn(0f, 1f)
                    }
                    t < outroStart -> 0.90f + 0.05f * cos(2f * PI.toFloat() * idx / 10f)
                    t <= endOfAudio -> 0.72f * (1f - ((t - outroStart) / (endOfAudio - outroStart)).coerceIn(0f, 1f)) + 0.08f
                    else -> 0.02f
                }
                base.coerceIn(0f, 1f)
            }
            val bassCurve = List(CURVE_BINS) { idx ->
                val t = dur * idx.toFloat() / (CURVE_BINS - 1)
                val e = energyCurve[idx]
                when {
                    t < firstDrop -> (e * 0.35f).coerceIn(0f, 1f)
                    t in (breakdown[0] - 4f)..(breakdown[0] + 10f) -> (e * 0.28f).coerceIn(0f, 1f)
                    t > outroStart + 6f -> (e * 0.30f).coerceIn(0f, 1f)
                    else -> (e * 0.95f).coerceIn(0f, 1f)
                }
            }
            val vocalCurve = List(CURVE_BINS) { idx ->
                val t = dur * idx.toFloat() / (CURVE_BINS - 1)
                when {
                    t < firstDrop -> 0.12f
                    t in (breakdown[0] - 2f)..(breakdown[0] + 12f) -> 0.78f
                    t in (peakHook - 12f)..(peakHook + 20f) -> 0.85f
                    t > outroStart -> 0.14f
                    else -> 0.48f
                }
            }
            val highCurve = List(CURVE_BINS) { idx ->
                (energyCurve[idx] * 0.80f + 0.12f).coerceIn(0f, 1f)
            }
            val intDb = if (outgoing) -10.5f else -11.2f
            val intRms = 10f.pow(intDb / 20f)
            return TrackAudioProfile(
                trackId = if (outgoing) "demo-outgoing" else "demo-incoming",
                durationSec = dur,
                isFullAnalysis = true,
                energyCurve = energyCurve,
                bassCurve = bassCurve,
                vocalCurve = vocalCurve,
                highCurve = highCurve,
                energyScaleRms = intRms * 1.40f,
                bpm = bpm,
                bpmConfidence = 0.92f,
                beatPeriodSec = beat,
                integratedRms = intRms,
                integratedDb = intDb,
                peakDb = -0.8f,
                dynamicRangeDb = (-0.8f - intDb),
                firstBeatSec = firstBeat,
                firstDropSec = firstDrop,
                peakHookSec = peakHook,
                breakdownPointsSec = breakdown,
                phraseCuesSec = listOf(firstBeat, firstDrop, breakdown[0], peakHook, outroStart),
                outroStartSec = outroStart,
                endOfAudioSec = endOfAudio,
            )
        }
    }
}
