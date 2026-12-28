package com.yawave.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming, low-memory full-track analyzer operating on mono PCM chunks (default 8 kHz).
 *
 * Splits incoming audio via two cascaded 2nd-order Butterworth LPFs (2200 Hz and 250 Hz,
 * forming 24 dB/oct Linkwitz-Riley-equivalent crossovers) into low, mid, and high energy bands,
 * records ~23 ms RMS frames up to [MAX_FRAMES], and extracts 128-bin curves, gated loudness,
 * global BPM via harmonic-comb onset autocorrelation, beat phase, and structural cues.
 */
class StreamingTrackAnalyzer(val sampleRate: Int = 8000) {
    private val safeSampleRate: Int = sampleRate.coerceIn(4000, 192_000)
    private var activeHopSize: Int = (safeSampleRate * 0.023f).roundToInt().coerceAtLeast(64)
    private var activeFramePeriodSec: Float = activeHopSize.toFloat() / safeSampleRate.toFloat()

    // Cascaded 2nd-order Butterworth LPF @ min(2200 Hz, 0.45 * sr)
    private val lpHighCutB0: Double
    private val lpHighCutB1: Double
    private val lpHighCutB2: Double
    private val lpHighCutA1: Double
    private val lpHighCutA2: Double
    private var lpHighCutZ1a = 0.0
    private var lpHighCutZ2a = 0.0
    private var lpHighCutZ1b = 0.0
    private var lpHighCutZ2b = 0.0

    // Cascaded 2nd-order Butterworth LPF @ min(250 Hz, 0.40 * sr)
    private val lpLowCutB0: Double
    private val lpLowCutB1: Double
    private val lpLowCutB2: Double
    private val lpLowCutA1: Double
    private val lpLowCutA2: Double
    private var lpLowCutZ1a = 0.0
    private var lpLowCutZ2a = 0.0
    private var lpLowCutZ1b = 0.0
    private var lpLowCutZ2b = 0.0

    // Per-hop accumulators
    private var hopCount = 0
    private var sumSqTotal = 0.0
    private var sumSqLow = 0.0
    private var sumSqMid = 0.0
    private var sumSqHigh = 0.0
    private var totalSamples = 0L
    private var globalPeak = 0f

    // Odd-byte carry for feedPcm16LeBytes
    private var hasCarryByte = false
    private var carryByte: Byte = 0

    // Growing frame buffers capped at MAX_FRAMES
    private var capacity = 2048
    private var frameCount = 0
    private var frameTotal = FloatArray(capacity)
    private var frameLow = FloatArray(capacity)
    private var frameMid = FloatArray(capacity)
    private var frameHigh = FloatArray(capacity)

    init {
        val q = 1.0 / sqrt(2.0)
        val highFc = min(2200.0, safeSampleRate * 0.45)
        val lowFc = min(250.0, safeSampleRate * 0.40)

        val highCoeffs = computeButterworthLpf(highFc, safeSampleRate.toDouble(), q)
        lpHighCutB0 = highCoeffs[0]
        lpHighCutB1 = highCoeffs[1]
        lpHighCutB2 = highCoeffs[2]
        lpHighCutA1 = highCoeffs[3]
        lpHighCutA2 = highCoeffs[4]

        val lowCoeffs = computeButterworthLpf(lowFc, safeSampleRate.toDouble(), q)
        lpLowCutB0 = lowCoeffs[0]
        lpLowCutB1 = lowCoeffs[1]
        lpLowCutB2 = lowCoeffs[2]
        lpLowCutA1 = lowCoeffs[3]
        lpLowCutA2 = lowCoeffs[4]
    }

    val decodedDurationSec: Float
        get() = totalSamples.toFloat() / safeSampleRate.toFloat()

    fun feedFloat(samples: FloatArray, count: Int = samples.size) {
        val n = count.coerceIn(0, samples.size)
        for (i in 0 until n) {
            val raw = samples[i]
            val s = if (raw.isFinite()) raw.coerceIn(-4f, 4f) else 0f
            processSample(s)
        }
    }

    fun feedPcm16(samples: ShortArray, count: Int = samples.size) {
        val n = count.coerceIn(0, samples.size)
        for (i in 0 until n) {
            processSample(samples[i].toFloat() / 32768f)
        }
    }

    fun feedPcm16LeBytes(bytes: ByteArray, byteCount: Int = bytes.size) {
        val n = byteCount.coerceIn(0, bytes.size)
        if (n <= 0) return
        var i = 0
        if (hasCarryByte) {
            val lo = carryByte.toInt() and 0xFF
            val hi = bytes[0].toInt() shl 8
            val sample = (hi or lo).toShort()
            processSample(sample.toFloat() / 32768f)
            hasCarryByte = false
            i = 1
        }
        while (i + 1 < n) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt() shl 8
            val sample = (hi or lo).toShort()
            processSample(sample.toFloat() / 32768f)
            i += 2
        }
        if (i < n) {
            carryByte = bytes[i]
            hasCarryByte = true
        }
    }

    private fun processSample(sample: Float) {
        totalSamples++
        val absSample = abs(sample)
        if (absSample > globalPeak) globalPeak = absSample

        val x = sample.toDouble()
        // 2 cascaded RBJ Butterworth 2nd-order LPFs at 2200 Hz
        val y1h = lpHighCutB0 * x + lpHighCutZ1a
        lpHighCutZ1a = lpHighCutB1 * x - lpHighCutA1 * y1h + lpHighCutZ2a
        lpHighCutZ2a = lpHighCutB2 * x - lpHighCutA2 * y1h

        val lowPlusMid = lpHighCutB0 * y1h + lpHighCutZ1b
        lpHighCutZ1b = lpHighCutB1 * y1h - lpHighCutA1 * lowPlusMid + lpHighCutZ2b
        lpHighCutZ2b = lpHighCutB2 * y1h - lpHighCutA2 * lowPlusMid

        val high = x - lowPlusMid

        // 2 cascaded RBJ Butterworth 2nd-order LPFs at 250 Hz
        val y1l = lpLowCutB0 * lowPlusMid + lpLowCutZ1a
        lpLowCutZ1a = lpLowCutB1 * lowPlusMid - lpLowCutA1 * y1l + lpLowCutZ2a
        lpLowCutZ2a = lpLowCutB2 * lowPlusMid - lpLowCutA2 * y1l

        val low = lpLowCutB0 * y1l + lpLowCutZ1b
        lpLowCutZ1b = lpLowCutB1 * y1l - lpLowCutA1 * low + lpLowCutZ2b
        lpLowCutZ2b = lpLowCutB2 * y1l - lpLowCutA2 * low

        val mid = lowPlusMid - low

        sumSqTotal += x * x
        sumSqLow += low * low
        sumSqMid += mid * mid
        sumSqHigh += high * high
        hopCount++

        if (hopCount >= activeHopSize) {
            flushFrame(hopCount)
        }
    }

    private fun flushFrame(samplesInHop: Int) {
        if (samplesInHop <= 0) return
        if (frameCount >= capacity && capacity < MAX_FRAMES) {
            val nextCap = min(MAX_FRAMES, capacity * 2)
            frameTotal = frameTotal.copyOf(nextCap)
            frameLow = frameLow.copyOf(nextCap)
            frameMid = frameMid.copyOf(nextCap)
            frameHigh = frameHigh.copyOf(nextCap)
            capacity = nextCap
        }
        val inv = 1.0 / samplesInHop.toDouble()
        frameTotal[frameCount] = sqrt((sumSqTotal * inv).coerceAtLeast(0.0)).toFloat()
        frameLow[frameCount] = sqrt((sumSqLow * inv).coerceAtLeast(0.0)).toFloat()
        frameMid[frameCount] = sqrt((sumSqMid * inv).coerceAtLeast(0.0)).toFloat()
        frameHigh[frameCount] = sqrt((sumSqHigh * inv).coerceAtLeast(0.0)).toFloat()
        frameCount++

        hopCount = 0
        sumSqTotal = 0.0
        sumSqLow = 0.0
        sumSqMid = 0.0
        sumSqHigh = 0.0

        if (frameCount >= MAX_FRAMES) {
            foldFrames2x()
        }
    }

    private fun foldFrames2x() {
        val half = frameCount / 2
        for (i in 0 until half) {
            val a = 2 * i
            val b = a + 1
            frameTotal[i] = sqrt(0.5f * (frameTotal[a] * frameTotal[a] + frameTotal[b] * frameTotal[b]))
            frameLow[i] = sqrt(0.5f * (frameLow[a] * frameLow[a] + frameLow[b] * frameLow[b]))
            frameMid[i] = sqrt(0.5f * (frameMid[a] * frameMid[a] + frameMid[b] * frameMid[b]))
            frameHigh[i] = sqrt(0.5f * (frameHigh[a] * frameHigh[a] + frameHigh[b] * frameHigh[b]))
        }
        frameCount = half
        activeHopSize *= 2
        activeFramePeriodSec *= 2f
    }

    fun finish(trackId: String): TrackAudioProfile {
        if (hopCount > 0 && (frameCount == 0 || hopCount >= activeHopSize / 2)) {
            flushFrame(hopCount)
        }

        val dur = decodedDurationSec.let { if (it.isFinite() && it > 0f) it else 0f }
        if (dur < 1.0f || frameCount < 4) {
            return buildShortFallbackProfile(trackId, dur)
        }

        val n = frameCount
        val peakDb = (20f * log10(globalPeak.coerceAtLeast(1e-6f))).coerceIn(-96f, 0f)

        // Two-stage gated integrated RMS (absolute -80 dB gate, then -10 dB relative gate)
        var absSumSq = 0.0
        var absCount = 0
        for (i in 0 until n) {
            val v = frameTotal[i]
            if (v >= 1e-4f) {
                absSumSq += v.toDouble() * v.toDouble()
                absCount++
            }
        }
        val ungatedRms = if (absCount > 0) sqrt(absSumSq / absCount).toFloat() else 1e-4f
        val relGate = (ungatedRms * 0.31622777f).coerceAtLeast(1e-4f)
        var gatedSumSq = 0.0
        var gatedCount = 0
        for (i in 0 until n) {
            val v = frameTotal[i]
            if (v >= relGate) {
                gatedSumSq += v.toDouble() * v.toDouble()
                gatedCount++
            }
        }
        val integratedRms = (if (gatedCount > 0) sqrt(gatedSumSq / gatedCount).toFloat() else ungatedRms)
            .coerceIn(1e-4f, 4f)
        val integratedDb = (20f * log10(integratedRms)).coerceIn(-96f, 0f)
        val dynamicRangeDb = (peakDb - integratedDb).coerceIn(0f, 40f)

        // 95th percentile scales for 128-bin normalized curves
        val energyScaleRms = percentile95(frameTotal, n).coerceAtLeast(1e-4f)
        val lowScale = max(percentile95(frameLow, n), energyScaleRms * 0.25f)
        val midScale = max(percentile95(frameMid, n), energyScaleRms * 0.25f)
        val highScale = max(percentile95(frameHigh, n), energyScaleRms * 0.25f)

        val energyCurve = buildNormalizedCurve(frameTotal, n, energyScaleRms)
        val bassCurve = buildNormalizedCurve(frameLow, n, lowScale)
        val vocalCurve = buildNormalizedCurve(frameMid, n, midScale)
        val highCurve = buildNormalizedCurve(frameHigh, n, highScale)

        // Multi-band onset flux + harmonic comb autocorrelation BPM detection (65..185 BPM)
        val onset = buildOnsetEnvelope(n)
        val bpmResult = detectGlobalBpm(onset, n)
        val detectedBpm = bpmResult.bpm
        val bpmConfidence = bpmResult.confidence
        val beatPeriodSec = detectedBpm?.let { 60f / it }

        // Structural cues & beat grid
        val endOfAudioSec = detectEndOfAudio(n, energyScaleRms, dur)
        val firstBeatSec = detectFirstBeat(onset, n, energyScaleRms, beatPeriodSec, dur)
        val outroStartSec = detectOutroStart(n, energyScaleRms, firstBeatSec, endOfAudioSec, dur, beatPeriodSec)
        val firstDropSec = detectFirstDrop(
            n = n,
            energyScaleRms = energyScaleRms,
            lowScale = lowScale,
            firstBeatSec = firstBeatSec,
            outroStartSec = outroStartSec,
            dur = dur,
        )
        val breakdownPointsSec = detectBreakdowns(n, energyScaleRms, firstDropSec, outroStartSec)
        val peakHookSec = detectPeakHook(n, energyScaleRms, midScale, firstDropSec, outroStartSec)
        val phraseCuesSec = buildPhraseCues(
            dur = dur,
            beatPeriodSec = beatPeriodSec,
            firstBeatSec = firstBeatSec,
            firstDropSec = firstDropSec,
            breakdownPointsSec = breakdownPointsSec,
            peakHookSec = peakHookSec,
            outroStartSec = outroStartSec,
            endOfAudioSec = endOfAudioSec,
        )

        return TrackAudioProfile(
            trackId = trackId,
            durationSec = dur,
            isFullAnalysis = true,
            energyCurve = energyCurve,
            bassCurve = bassCurve,
            vocalCurve = vocalCurve,
            highCurve = highCurve,
            energyScaleRms = energyScaleRms.finiteOr(0.1f),
            bpm = detectedBpm?.takeIf { it.isFinite() },
            bpmConfidence = bpmConfidence.finiteOr(0f).coerceIn(0f, 1f),
            beatPeriodSec = beatPeriodSec?.takeIf { it.isFinite() },
            integratedRms = integratedRms.finiteOr(0.1f),
            integratedDb = integratedDb.finiteOr(-20f),
            peakDb = peakDb.finiteOr(-1f),
            dynamicRangeDb = dynamicRangeDb.finiteOr(8f),
            firstBeatSec = firstBeatSec.finiteOr(0f).coerceIn(0f, dur),
            firstDropSec = firstDropSec.finiteOr(dur * 0.15f).coerceIn(0f, dur),
            peakHookSec = peakHookSec.finiteOr(dur * 0.5f).coerceIn(0f, dur),
            breakdownPointsSec = breakdownPointsSec.filter { it.isFinite() && it in 0f..dur },
            phraseCuesSec = phraseCuesSec.filter { it.isFinite() && it in 0f..dur },
            outroStartSec = outroStartSec.finiteOr(dur * 0.85f).coerceIn(0f, dur),
            endOfAudioSec = endOfAudioSec.finiteOr(dur).coerceIn(0f, dur),
        )
    }

    private fun buildShortFallbackProfile(trackId: String, durRaw: Float): TrackAudioProfile {
        val dur = durRaw.coerceAtLeast(0.1f)
        val peakDb = (20f * log10(globalPeak.coerceAtLeast(1e-6f))).coerceIn(-96f, 0f)
        val meanRms = if (frameCount > 0) {
            var s = 0.0
            for (i in 0 until frameCount) s += frameTotal[i] * frameTotal[i]
            sqrt(s / frameCount).toFloat().coerceIn(1e-4f, 4f)
        } else {
            1e-4f
        }
        val intDb = (20f * log10(meanRms)).coerceIn(-96f, 0f)
        val flatCurve = List(TrackAudioProfile.CURVE_BINS) { if (meanRms > 1e-3f) 0.5f else 0f }
        return TrackAudioProfile(
            trackId = trackId,
            durationSec = dur,
            isFullAnalysis = true,
            energyCurve = flatCurve,
            bassCurve = flatCurve,
            vocalCurve = flatCurve,
            highCurve = flatCurve,
            energyScaleRms = meanRms.coerceAtLeast(1e-4f),
            bpm = null,
            bpmConfidence = 0f,
            beatPeriodSec = null,
            integratedRms = meanRms,
            integratedDb = intDb,
            peakDb = peakDb,
            dynamicRangeDb = (peakDb - intDb).coerceIn(0f, 40f),
            firstBeatSec = 0f,
            firstDropSec = (dur * 0.2f).coerceIn(0f, dur),
            peakHookSec = (dur * 0.5f).coerceIn(0f, dur),
            breakdownPointsSec = emptyList(),
            phraseCuesSec = emptyList(),
            outroStartSec = (dur * 0.85f).coerceIn(0f, dur),
            endOfAudioSec = dur,
        )
    }

    private fun buildNormalizedCurve(src: FloatArray, n: Int, scale: Float): List<Float> {
        val invScale = 1f / scale.coerceAtLeast(1e-4f)
        val bins = TrackAudioProfile.CURVE_BINS
        return List(bins) { b ->
            val startIdx = (b * n) / bins
            val endIdx = (((b + 1) * n) / bins).coerceAtLeast(startIdx + 1).coerceAtMost(n)
            var sumSq = 0.0
            for (i in startIdx until endIdx) {
                val v = src[i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / (endIdx - startIdx)).toFloat()
            (rms * invScale).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
        }
    }

    private fun buildOnsetEnvelope(n: Int): FloatArray {
        val raw = FloatArray(n)
        var prevL = ln(1f + 24f * frameLow[0])
        var prevM = ln(1f + 24f * frameMid[0])
        var prevH = ln(1f + 24f * frameHigh[0])
        for (i in 1 until n) {
            val curL = ln(1f + 24f * frameLow[i])
            val curM = ln(1f + 24f * frameMid[i])
            val curH = ln(1f + 24f * frameHigh[i])
            val dL = max(0f, curL - prevL)
            val dM = max(0f, curM - prevM)
            val dH = max(0f, curH - prevH)
            raw[i] = 0.55f * dL + 0.30f * dM + 0.15f * dH
            prevL = curL
            prevM = curM
            prevH = curH
        }
        // Adaptive local mean subtraction (~0.35s half-window)
        val halfWin = (0.35f / activeFramePeriodSec).roundToInt().coerceIn(4, 24)
        val onset = FloatArray(n)
        val prefix = FloatArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + raw[i]
        for (i in 0 until n) {
            val a = (i - halfWin).coerceAtLeast(0)
            val b = (i + halfWin + 1).coerceAtMost(n)
            val mean = (prefix[b] - prefix[a]) / (b - a).toFloat()
            onset[i] = max(0f, raw[i] - mean * 0.90f)
        }
        return onset
    }

    private data class BpmEstimate(val bpm: Float?, val confidence: Float)

    private fun detectGlobalBpm(onset: FloatArray, n: Int): BpmEstimate {
        if (n < 64) return BpmEstimate(null, 0f)
        var acf0 = 0.0
        for (i in 0 until n) {
            val v = onset[i].toDouble()
            acf0 += v * v
        }
        if (acf0 <= 1e-8) return BpmEstimate(null, 0f)

        val frameRate = 1f / activeFramePeriodSec
        val minLag = floor(60f * frameRate / 185f).toInt().coerceAtLeast(2)
        val maxLag = ceil(60f * frameRate / 65f).toInt().coerceAtMost(n / 3)
        if (maxLag <= minLag + 2) return BpmEstimate(null, 0f)

        val acfLimit = (maxLag * 2 + 1).coerceAtMost(n / 2)
        val acf = FloatArray(acfLimit + 1)
        val minComputedLag = (minLag / 2).coerceAtLeast(1)
        for (lag in minComputedLag..acfLimit) {
            var sum = 0.0
            val count = n - lag
            for (i in 0 until count) {
                sum += onset[i].toDouble() * onset[i + lag].toDouble()
            }
            val norm = acf0 * (count.toDouble() / n.toDouble())
            acf[lag] = if (norm > 1e-12) (sum / norm).toFloat().coerceIn(0f, 1f) else 0f
        }

        val scores = FloatArray(maxLag + 2)
        val combs = FloatArray(maxLag + 2)
        var bestLag = -1
        var bestScore = -1f
        val priorSigma = 0.62f
        val ln2 = ln(2f)

        for (lag in minLag..maxLag) {
            val bpm = 60f * frameRate / lag.toFloat()
            val r1 = acf[lag]
            val r2 = if (lag * 2 <= acfLimit) acf[lag * 2] else 0f
            val rHalf = if (lag / 2 >= minComputedLag) {
                0.5f * (acf[lag / 2] + acf[((lag + 1) / 2).coerceAtMost(acfLimit)])
            } else {
                0f
            }
            val comb = r1 + 0.35f * r2 + 0.20f * rHalf
            combs[lag] = comb
            val octDist = ln(bpm / 120f) / ln2
            val prior = exp(-0.5f * (octDist / priorSigma) * (octDist / priorSigma))
            val score = comb * prior
            scores[lag] = score
            if (bpm in 65f..185f && score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }

        if (bestLag < minLag) return BpmEstimate(null, 0f)

        val sPrev = if (bestLag > minLag) scores[bestLag - 1] else scores[bestLag]
        val sCurr = scores[bestLag]
        val sNext = if (bestLag < maxLag) scores[bestLag + 1] else scores[bestLag]
        val denom = 2f * (sPrev - 2f * sCurr + sNext)
        val delta = if (abs(denom) > 1e-6f && bestLag > minLag && bestLag < maxLag) {
            ((sPrev - sNext) / denom).coerceIn(-0.5f, 0.5f)
        } else {
            0f
        }
        val refinedLag = (bestLag.toFloat() + delta).coerceAtLeast(minLag.toFloat())
        val bpm = (60f * frameRate / refinedLag).coerceIn(65f, 185f)

        val combCount = maxLag - minLag + 1
        val validCombs = FloatArray(combCount) { combs[minLag + it] }
        validCombs.sort()
        val medianComb = if (combCount > 0) validCombs[combCount / 2] else 0f
        val bestComb = combs[bestLag]
        val rawPeak = acf[bestLag]
        val confidence = (rawPeak * 0.65f + (bestComb - medianComb).coerceAtLeast(0f) * 0.65f)
            .coerceIn(0f, 1f)

        return if (confidence >= 0.15f) {
            BpmEstimate(bpm = bpm, confidence = confidence)
        } else {
            BpmEstimate(bpm = null, confidence = confidence)
        }
    }

    private fun detectFirstBeat(
        onset: FloatArray,
        n: Int,
        energyScaleRms: Float,
        beatPeriodSec: Float?,
        dur: Float,
    ): Float {
        val activeThreshold = energyScaleRms * 0.15f
        var firstActiveIdx = 0
        for (i in 0 until n) {
            if (frameTotal[i] >= activeThreshold) {
                firstActiveIdx = i
                break
            }
        }
        val firstActiveSec = (firstActiveIdx * activeFramePeriodSec).coerceIn(0f, dur * 0.25f)
        if (beatPeriodSec == null || beatPeriodSec <= 0.1f) {
            return firstActiveSec
        }

        val phaseSteps = 24
        var bestPhase = 0f
        var bestPhaseScore = -1f
        val maxSearchSec = min(dur, 48f)
        for (p in 0 until phaseSteps) {
            val phi = beatPeriodSec * (p.toFloat() / phaseSteps.toFloat())
            var score = 0f
            var t = phi
            while (t < maxSearchSec) {
                val idx = (t / activeFramePeriodSec).roundToInt()
                if (idx in 0 until n) {
                    val peakLocal = max(
                        onset[idx],
                        max(
                            if (idx > 0) onset[idx - 1] else 0f,
                            if (idx + 1 < n) onset[idx + 1] else 0f,
                        ),
                    )
                    score += peakLocal
                }
                t += beatPeriodSec
            }
            if (score > bestPhaseScore) {
                bestPhaseScore = score
                bestPhase = phi
            }
        }

        // Align to first beat at or near first active audio
        var candidate = bestPhase
        while (candidate + beatPeriodSec * 0.4f < firstActiveSec && candidate + beatPeriodSec < dur * 0.25f) {
            candidate += beatPeriodSec
        }
        return candidate.coerceIn(0f, dur * 0.25f)
    }

    private fun detectEndOfAudio(n: Int, energyScaleRms: Float, dur: Float): Float {
        val silenceThresh = max(1e-3f, energyScaleRms * 0.04f)
        for (i in n - 1 downTo 0) {
            if (frameTotal[i] >= silenceThresh) {
                return ((i + 1) * activeFramePeriodSec + 0.25f).coerceIn(min(dur, 1f), dur)
            }
        }
        return dur
    }

    private fun detectOutroStart(
        n: Int,
        energyScaleRms: Float,
        firstBeatSec: Float,
        endOfAudioSec: Float,
        dur: Float,
        beatPeriodSec: Float?,
    ): Float {
        val smooth = smoothArray(frameTotal, n, radiusFrames = (0.75f / activeFramePeriodSec).roundToInt().coerceAtLeast(8))
        val medEnergy = medianAbove(smooth, n, energyScaleRms * 0.15f).coerceAtLeast(energyScaleRms * 0.45f)
        val bodyThreshold = medEnergy * 0.55f
        val endIdx = ((endOfAudioSec / activeFramePeriodSec).roundToInt()).coerceIn(1, n - 1)
        val minIdx = ((max(firstBeatSec + 4f, dur * 0.55f) / activeFramePeriodSec).roundToInt()).coerceIn(0, endIdx)

        var outroIdx = (endIdx - (4f / activeFramePeriodSec).roundToInt()).coerceAtLeast(minIdx)
        for (i in endIdx downTo minIdx) {
            if (smooth[i] >= bodyThreshold) {
                outroIdx = i
                break
            }
        }
        var outroSec = (outroIdx * activeFramePeriodSec).coerceIn(dur * 0.55f, endOfAudioSec)
        if (beatPeriodSec != null && beatPeriodSec > 0.1f) {
            val bar = beatPeriodSec * 4f
            val k = ((outroSec - firstBeatSec) / bar).roundToInt()
            val snapped = firstBeatSec + k * bar
            if (snapped in (dur * 0.55f)..endOfAudioSec) {
                outroSec = snapped
            }
        }
        return outroSec.coerceIn(min(firstBeatSec + 1f, dur), endOfAudioSec)
    }

    private fun detectFirstDrop(
        n: Int,
        energyScaleRms: Float,
        lowScale: Float,
        firstBeatSec: Float,
        outroStartSec: Float,
        dur: Float,
    ): Float {
        val radius = (0.75f / activeFramePeriodSec).roundToInt().coerceAtLeast(8)
        val smoothE = smoothArray(frameTotal, n, radius)
        val smoothL = smoothArray(frameLow, n, radius)

        val startIdx = ((firstBeatSec / activeFramePeriodSec).roundToInt()).coerceIn(0, n - 1)
        val endIdx = ((min(dur * 0.55f, outroStartSec) / activeFramePeriodSec).roundToInt()).coerceIn(startIdx, n - 1)
        val jumpOffset = (2.0f / activeFramePeriodSec).roundToInt().coerceAtLeast(10)

        for (i in startIdx..endIdx) {
            val eHigh = smoothE[i] >= energyScaleRms * 0.72f
            val lHigh = smoothL[i] >= lowScale * 0.55f
            val prevE = smoothE[(i - jumpOffset).coerceAtLeast(0)]
            val jumped = (smoothE[i] - prevE) >= energyScaleRms * 0.22f
            if (eHigh && lHigh && (jumped || i <= startIdx + jumpOffset)) {
                return (i * activeFramePeriodSec).coerceIn(firstBeatSec, outroStartSec)
            }
        }
        for (i in startIdx..endIdx) {
            if (smoothE[i] >= energyScaleRms * 0.72f && smoothL[i] >= lowScale * 0.50f) {
                return (i * activeFramePeriodSec).coerceIn(firstBeatSec, outroStartSec)
            }
        }
        return min(dur * 0.12f, outroStartSec).coerceAtLeast(firstBeatSec)
    }

    private fun detectBreakdowns(
        n: Int,
        energyScaleRms: Float,
        firstDropSec: Float,
        outroStartSec: Float,
    ): List<Float> {
        if (outroStartSec - firstDropSec < 20f) return emptyList()
        val smooth = smoothArray(frameTotal, n, radiusFrames = (2.0f / activeFramePeriodSec).roundToInt().coerceAtLeast(16))
        val medEnergy = medianAbove(smooth, n, energyScaleRms * 0.15f).coerceAtLeast(energyScaleRms * 0.45f)
        val startIdx = (((firstDropSec + 8f) / activeFramePeriodSec).roundToInt()).coerceIn(1, n - 2)
        val endIdx = (((outroStartSec - 8f) / activeFramePeriodSec).roundToInt()).coerceIn(startIdx, n - 2)
        if (endIdx <= startIdx) return emptyList()

        val lookback = (6.0f / activeFramePeriodSec).roundToInt().coerceAtLeast(20)
        val step = (0.5f / activeFramePeriodSec).roundToInt().coerceAtLeast(4)
        val candidates = mutableListOf<Pair<Float, Float>>()

        var i = startIdx
        while (i <= endIdx) {
            val cur = smooth[i]
            if (cur < medEnergy * 0.55f) {
                val prevPeak = smooth[(i - lookback).coerceAtLeast(0)]
                if (prevPeak - cur >= medEnergy * 0.25f) {
                    var localMin = cur
                    var minIdx = i
                    val searchEnd = (i + lookback).coerceAtMost(endIdx)
                    for (j in i..searchEnd) {
                        if (smooth[j] < localMin) {
                            localMin = smooth[j]
                            minIdx = j
                        }
                    }
                    candidates += (minIdx * activeFramePeriodSec) to localMin
                    i = searchEnd
                }
            }
            i += step
        }

        val out = mutableListOf<Float>()
        for ((t, _) in candidates.sortedBy { it.second }) {
            if (out.none { abs(it - t) < 12f }) {
                out += t
                if (out.size >= 4) break
            }
        }
        return out.sorted()
    }

    private fun detectPeakHook(
        n: Int,
        energyScaleRms: Float,
        midScale: Float,
        firstDropSec: Float,
        outroStartSec: Float,
    ): Float {
        val loSec = firstDropSec.coerceIn(0f, outroStartSec)
        val hiSec = outroStartSec.coerceAtLeast(loSec)
        if (hiSec - loSec <= 2f) return loSec

        val winFrames = (8.0f / activeFramePeriodSec).roundToInt().coerceIn(8, n)
        val startIdx = ((loSec / activeFramePeriodSec).roundToInt()).coerceIn(0, (n - 1).coerceAtLeast(0))
        val endIdx = ((hiSec / activeFramePeriodSec).roundToInt()).coerceIn(startIdx, (n - 1).coerceAtLeast(0))

        val prefE = FloatArray(n + 1)
        val prefM = FloatArray(n + 1)
        val invE = 1f / energyScaleRms.coerceAtLeast(1e-4f)
        val invM = 1f / midScale.coerceAtLeast(1e-4f)
        for (i in 0 until n) {
            prefE[i + 1] = prefE[i] + (frameTotal[i] * invE).coerceIn(0f, 1.5f)
            prefM[i + 1] = prefM[i] + (frameMid[i] * invM).coerceIn(0f, 1.5f)
        }

        val step = (0.5f / activeFramePeriodSec).roundToInt().coerceAtLeast(1)
        var bestScore = -1f
        var bestIdx = startIdx
        var i = startIdx
        while (i <= endIdx) {
            val b = (i + winFrames).coerceAtMost(n)
            val len = (b - i).coerceAtLeast(1).toFloat()
            val meanE = (prefE[b] - prefE[i]) / len
            val meanM = (prefM[b] - prefM[i]) / len
            val score = 0.60f * meanE + 0.40f * meanM
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
            i += step
        }
        return (bestIdx * activeFramePeriodSec).coerceIn(loSec, hiSec)
    }

    private fun buildPhraseCues(
        dur: Float,
        beatPeriodSec: Float?,
        firstBeatSec: Float,
        firstDropSec: Float,
        breakdownPointsSec: List<Float>,
        peakHookSec: Float,
        outroStartSec: Float,
        endOfAudioSec: Float,
    ): List<Float> {
        val cues = mutableListOf<Float>()
        fun addCue(t: Float) {
            if (!t.isFinite() || t < 0f || t > endOfAudioSec) return
            if (cues.none { abs(it - t) < 3.5f }) {
                cues += t
            }
        }
        addCue(firstBeatSec)
        addCue(firstDropSec)
        breakdownPointsSec.forEach(::addCue)
        addCue(peakHookSec)
        addCue(outroStartSec)

        val phraseStep = if (beatPeriodSec != null && beatPeriodSec > 0.1f) {
            (beatPeriodSec * 32f).coerceIn(10f, 24f)
        } else {
            16f
        }
        var t = firstBeatSec + phraseStep
        while (t < endOfAudioSec - 4f) {
            addCue(t)
            t += phraseStep
        }
        return cues.sorted().coerceSizeCap(32)
    }

    private fun List<Float>.coerceSizeCap(maxItems: Int): List<Float> =
        if (size <= maxItems) this else subList(0, maxItems)

    private fun smoothArray(src: FloatArray, n: Int, radiusFrames: Int): FloatArray {
        val prefix = FloatArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + src[i]
        val out = FloatArray(n)
        for (i in 0 until n) {
            val a = (i - radiusFrames).coerceAtLeast(0)
            val b = (i + radiusFrames + 1).coerceAtMost(n)
            out[i] = (prefix[b] - prefix[a]) / (b - a).toFloat()
        }
        return out
    }

    private fun medianAbove(src: FloatArray, n: Int, threshold: Float): Float {
        if (n <= 0) return threshold
        val filtered = FloatArray(n)
        var count = 0
        for (i in 0 until n) {
            val v = src[i]
            if (v >= threshold) {
                filtered[count++] = v
            }
        }
        if (count == 0) return threshold
        filtered.sort(0, count)
        return filtered[count / 2]
    }

    private fun percentile95(src: FloatArray, n: Int): Float {
        if (n <= 0) return 0f
        val copy = src.copyOf(n)
        copy.sort()
        val idx = ((n - 1) * 0.95f).roundToInt().coerceIn(0, n - 1)
        return copy[idx]
    }

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

    companion object {
        const val MAX_FRAMES: Int = 32_768

        private fun computeButterworthLpf(fc: Double, sampleRate: Double, q: Double): DoubleArray {
            val w0 = 2.0 * PI * fc / sampleRate
            val c = cos(w0)
            val s = sin(w0)
            val alpha = s / (2.0 * q)
            val invA0 = 1.0 / (1.0 + alpha)
            return doubleArrayOf(
                ((1.0 - c) * 0.5) * invA0,
                (1.0 - c) * invA0,
                ((1.0 - c) * 0.5) * invA0,
                (-2.0 * c) * invA0,
                (1.0 - alpha) * invA0,
            )
        }
    }
}
