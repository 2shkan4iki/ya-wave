package com.yawave.app.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Zero-allocation real-time Float32 PCM processor for DJ Mix V1/V2.
 * Safe to invoke directly on real-time CoreAudio / FFmpeg / JVM audio threads after [prepare].
 */
class DjDspProcessor {
    private var sampleRate: Double = 48_000.0
    private var channelCount: Int = 2

    @Volatile
    private var activeFrame: DjDeckDspFrame? = null

    // Parameter smoothing state
    private var smoothingInitialized = false
    private var smoothAlpha = 0.004f
    private var smoothVolume = 1f
    private var smoothLowGain = 1f
    private var smoothMidGain = 1f
    private var smoothHighGain = 1f
    private var smoothEchoWet = 0f
    private var smoothEchoFeedback = 0f
    private var smoothCutoffHz = 20f
    private var smoothFilterQ = 0.70710678f
    private var controlCounter = 0

    // Crossover coefficients (updated only when crossover Hz or filter order changes)
    private var currentLowCrossHz = -1f
    private var currentHighCrossHz = -1f
    private var currentOrder24Db = true

    private var lpLowB0 = 1f; private var lpLowB1 = 0f; private var lpLowB2 = 0f
    private var lpLowA1 = 0f; private var lpLowA2 = 0f
    private var hpLowB0 = 1f; private var hpLowB1 = 0f; private var hpLowB2 = 0f
    private var hpLowA1 = 0f; private var hpLowA2 = 0f

    private var lpHighB0 = 1f; private var lpHighB1 = 0f; private var lpHighB2 = 0f
    private var lpHighA1 = 0f; private var lpHighA2 = 0f
    private var hpHighB0 = 1f; private var hpHighB1 = 0f; private var hpHighB2 = 0f
    private var hpHighA1 = 0f; private var hpHighA2 = 0f

    // Crossover biquad delay states: [ch][stage * 2 + (0=z1, 1=z2)]
    private var lpLowZ = Array(2) { FloatArray(4) }
    private var hpLowZ = Array(2) { FloatArray(4) }
    private var lpHighZ = Array(2) { FloatArray(4) }
    private var hpHighZ = Array(2) { FloatArray(4) }

    // Color FX RBJ biquad coefficients and per-channel state [z1, z2]
    private var colorB0 = 1f; private var colorB1 = 0f; private var colorB2 = 0f
    private var colorA1 = 0f; private var colorA2 = 0f
    private var colorZ = Array(2) { FloatArray(2) }
    private var lastColorMode = DjDeckFilterMode.Bypass

    // Echo delay ring buffers
    private var echoBufferLen = 0
    private var echoBuffers = Array(2) { FloatArray(1) }
    private var echoWritePos = 0

    // Scratch array for processSamplePair to remain allocation-free
    private var pairScratch = FloatArray(2)

    init {
        prepare(48_000.0, 2)
    }

    fun prepare(sampleRate: Double, channels: Int) {
        val sr = (if (sampleRate.isFinite()) sampleRate else 48_000.0).coerceIn(8_000.0, 192_000.0)
        val ch = channels.coerceIn(1, MAX_CHANNELS)
        this.sampleRate = sr
        this.channelCount = ch
        this.smoothAlpha = (1.0 - exp(-1.0 / (0.005 * sr))).toFloat().coerceIn(0.0005f, 0.25f)

        lpLowZ = Array(ch) { FloatArray(4) }
        hpLowZ = Array(ch) { FloatArray(4) }
        lpHighZ = Array(ch) { FloatArray(4) }
        hpHighZ = Array(ch) { FloatArray(4) }
        colorZ = Array(ch) { FloatArray(2) }

        val bufLen = ceil(MAX_ECHO_SECONDS * sr).toInt() + 16
        echoBufferLen = bufLen
        echoBuffers = Array(ch) { FloatArray(bufLen) }
        echoWritePos = 0

        currentLowCrossHz = -1f
        currentHighCrossHz = -1f
        smoothingInitialized = false
        controlCounter = 0
        lastColorMode = DjDeckFilterMode.Bypass
    }

    fun reset() {
        for (c in 0 until channelCount) {
            lpLowZ[c].fill(0f)
            hpLowZ[c].fill(0f)
            lpHighZ[c].fill(0f)
            hpHighZ[c].fill(0f)
            colorZ[c].fill(0f)
            echoBuffers[c].fill(0f)
        }
        echoWritePos = 0
        smoothingInitialized = false
        controlCounter = 0
        lastColorMode = DjDeckFilterMode.Bypass
    }

    fun setFrame(frame: DjDeckDspFrame?) {
        activeFrame = frame
    }

    fun processNonInterleaved(channelsData: Array<FloatArray>, frameCount: Int) {
        val frame = activeFrame ?: return
        val safeChannels = minOf(channelCount, channelsData.size)
        if (safeChannels <= 0 || frameCount <= 0) return
        var safeFrames = frameCount
        for (c in 0 until safeChannels) {
            safeFrames = minOf(safeFrames, channelsData[c].size)
        }
        if (safeFrames <= 0) return

        ensureCrossoverCoeffs(frame)
        syncSmoothingOnFirstFrame(frame)

        for (f in 0 until safeFrames) {
            stepControlAndSmoothing(frame)
            val delaySamples = computeDelaySamples(frame.echoDelayMs)
            for (c in 0 until safeChannels) {
                channelsData[c][f] = processSampleInternal(
                    sample = channelsData[c][f],
                    ch = c,
                    frame = frame,
                    delaySamples = delaySamples,
                )
            }
            advanceEchoWritePos()
        }
    }

    fun processInterleaved(samples: FloatArray, frameCount: Int, channels: Int) {
        val frame = activeFrame ?: return
        val safeInputCh = channels.coerceAtLeast(1)
        val safeFrames = minOf(frameCount, samples.size / safeInputCh)
        if (safeFrames <= 0) return

        ensureCrossoverCoeffs(frame)
        syncSmoothingOnFirstFrame(frame)

        val activeCh = minOf(safeInputCh, channelCount)
        var baseIdx = 0
        for (f in 0 until safeFrames) {
            stepControlAndSmoothing(frame)
            val delaySamples = computeDelaySamples(frame.echoDelayMs)
            for (c in 0 until activeCh) {
                samples[baseIdx + c] = processSampleInternal(
                    sample = samples[baseIdx + c],
                    ch = c,
                    frame = frame,
                    delaySamples = delaySamples,
                )
            }
            advanceEchoWritePos()
            baseIdx += safeInputCh
        }
    }

    fun processSamplePair(left: Float, right: Float, out: FloatArray) {
        if (out.size < 2) return
        val frame = activeFrame
        if (frame == null) {
            out[0] = left
            out[1] = right
            return
        }
        ensureCrossoverCoeffs(frame)
        syncSmoothingOnFirstFrame(frame)
        stepControlAndSmoothing(frame)
        val delaySamples = computeDelaySamples(frame.echoDelayMs)
        out[0] = processSampleInternal(left, 0, frame, delaySamples)
        out[1] = if (channelCount >= 2) {
            processSampleInternal(right, 1, frame, delaySamples)
        } else {
            out[0]
        }
        advanceEchoWritePos()
    }

    private fun processSampleInternal(
        sample: Float,
        ch: Int,
        frame: DjDeckDspFrame,
        delaySamples: Float,
    ): Float {
        val x = if (sample.isFinite()) sample else 0f

        // 1. 3-band Linkwitz-Riley crossover
        val low = processCrossoverLow(ch, x, frame.filterOrder24Db)
        val rest = processCrossoverHpLow(ch, x, frame.filterOrder24Db)
        val mid = processCrossoverLpHigh(ch, rest, frame.filterOrder24Db)
        val high = processCrossoverHpHigh(ch, rest, frame.filterOrder24Db)

        // LR2 (12 dB/oct, Q=0.5) sums flat when mid is inverted (`low - mid + high`),
        // whereas LR4 (24 dB/oct, cascaded Q=0.7071) sums flat directly (`low + mid + high`).
        val bandSum = if (frame.filterOrder24Db) {
            low * smoothLowGain + mid * smoothMidGain + high * smoothHighGain
        } else {
            low * smoothLowGain - mid * smoothMidGain + high * smoothHighGain
        }

        // 2. Color FX RBJ biquad
        val filtered = if (frame.filterMode == DjDeckFilterMode.Bypass) {
            bandSum
        } else {
            val z = colorZ[ch]
            val y = colorB0 * bandSum + z[0]
            z[0] = colorB1 * bandSum - colorA1 * y + z[1]
            z[1] = colorB2 * bandSum - colorA2 * y
            y
        }

        val dry = filtered * smoothVolume

        // 3. Stereo feedback echo ring buffer with fractional linear interpolation
        val buf = echoBuffers[ch]
        val wetOut = if (smoothEchoWet > 1e-5f || smoothEchoFeedback > 1e-5f) {
            var readPos = echoWritePos - delaySamples
            if (readPos < 0f) readPos += echoBufferLen
            val idx0 = floor(readPos).toInt() % echoBufferLen
            val idx1 = (idx0 + 1) % echoBufferLen
            val frac = readPos - floor(readPos)
            val delayed = buf[idx0] * (1f - frac) + buf[idx1] * frac

            val fb = smoothEchoFeedback.coerceIn(0f, 0.75f)
            val toStore = tanh((dry + delayed * fb).toDouble()).toFloat()
            buf[echoWritePos] = if (toStore.isFinite()) toStore else 0f

            dry + delayed * smoothEchoWet
        } else {
            buf[echoWritePos] = 0f
            dry
        }

        // 4. Master limiter
        return applyLimiter(wetOut, frame.limiterMode, frame.limiterCeilingLinear)
    }

    private fun processCrossoverLow(ch: Int, x: Float, order24Db: Boolean): Float {
        val z = lpLowZ[ch]
        val y1 = lpLowB0 * x + z[0]
        z[0] = lpLowB1 * x - lpLowA1 * y1 + z[1]
        z[1] = lpLowB2 * x - lpLowA2 * y1
        if (!order24Db) return y1
        val y2 = lpLowB0 * y1 + z[2]
        z[2] = lpLowB1 * y1 - lpLowA1 * y2 + z[3]
        z[3] = lpLowB2 * y1 - lpLowA2 * y2
        return y2
    }

    private fun processCrossoverHpLow(ch: Int, x: Float, order24Db: Boolean): Float {
        val z = hpLowZ[ch]
        val y1 = hpLowB0 * x + z[0]
        z[0] = hpLowB1 * x - hpLowA1 * y1 + z[1]
        z[1] = hpLowB2 * x - hpLowA2 * y1
        if (!order24Db) return y1
        val y2 = hpLowB0 * y1 + z[2]
        z[2] = hpLowB1 * y1 - hpLowA1 * y2 + z[3]
        z[3] = hpLowB2 * y1 - hpLowA2 * y2
        return y2
    }

    private fun processCrossoverLpHigh(ch: Int, x: Float, order24Db: Boolean): Float {
        val z = lpHighZ[ch]
        val y1 = lpHighB0 * x + z[0]
        z[0] = lpHighB1 * x - lpHighA1 * y1 + z[1]
        z[1] = lpHighB2 * x - lpHighA2 * y1
        if (!order24Db) return y1
        val y2 = lpHighB0 * y1 + z[2]
        z[2] = lpHighB1 * y1 - lpHighA1 * y2 + z[3]
        z[3] = lpHighB2 * y1 - lpHighA2 * y2
        return y2
    }

    private fun processCrossoverHpHigh(ch: Int, x: Float, order24Db: Boolean): Float {
        val z = hpHighZ[ch]
        val y1 = hpHighB0 * x + z[0]
        z[0] = hpHighB1 * x - hpHighA1 * y1 + z[1]
        z[1] = hpHighB2 * x - hpHighA2 * y1
        if (!order24Db) return y1
        val y2 = hpHighB0 * y1 + z[2]
        z[2] = hpHighB1 * y1 - hpHighA1 * y2 + z[3]
        z[3] = hpHighB2 * y1 - hpHighA2 * y2
        return y2
    }

    private fun syncSmoothingOnFirstFrame(frame: DjDeckDspFrame) {
        if (smoothingInitialized) return
        smoothingInitialized = true
        smoothVolume = finiteOr(frame.volume, 1f).coerceIn(0f, 2f)
        smoothLowGain = finiteOr(frame.lowGain, 1f).coerceIn(0f, 2f)
        smoothMidGain = finiteOr(frame.midGain, 1f).coerceIn(0f, 2f)
        smoothHighGain = finiteOr(frame.highGain, 1f).coerceIn(0f, 2f)
        smoothEchoWet = finiteOr(frame.echoWet, 0f).coerceIn(0f, 1f)
        smoothEchoFeedback = finiteOr(frame.echoFeedback, 0f).coerceIn(0f, 0.75f)
        smoothCutoffHz = finiteOr(frame.filterCutoffHz, 20f).coerceIn(20f, (sampleRate * 0.45).toFloat())
        smoothFilterQ = finiteOr(frame.filterQ, 0.70710678f).coerceIn(0.5f, 5.0f)
        updateColorCoeffs(frame.filterMode, smoothCutoffHz.toDouble(), smoothFilterQ.toDouble())
        lastColorMode = frame.filterMode
        controlCounter = 0
    }

    private fun stepControlAndSmoothing(frame: DjDeckDspFrame) {
        val a = smoothAlpha
        smoothVolume += a * (finiteOr(frame.volume, 1f).coerceIn(0f, 2f) - smoothVolume)
        smoothLowGain += a * (finiteOr(frame.lowGain, 1f).coerceIn(0f, 2f) - smoothLowGain)
        smoothMidGain += a * (finiteOr(frame.midGain, 1f).coerceIn(0f, 2f) - smoothMidGain)
        smoothHighGain += a * (finiteOr(frame.highGain, 1f).coerceIn(0f, 2f) - smoothHighGain)
        smoothEchoWet += a * (finiteOr(frame.echoWet, 0f).coerceIn(0f, 1f) - smoothEchoWet)
        smoothEchoFeedback += a * (finiteOr(frame.echoFeedback, 0f).coerceIn(0f, 0.75f) - smoothEchoFeedback)

        val targetFc = finiteOr(frame.filterCutoffHz, 20f).coerceIn(20f, (sampleRate * 0.45).toFloat())
        val targetQ = finiteOr(frame.filterQ, 0.70710678f).coerceIn(0.5f, 5.0f)
        smoothCutoffHz += a * (targetFc - smoothCutoffHz)
        smoothFilterQ += a * (targetQ - smoothFilterQ)

        if (frame.filterMode != lastColorMode) {
            if (frame.filterMode == DjDeckFilterMode.Bypass || lastColorMode == DjDeckFilterMode.Bypass) {
                for (c in 0 until channelCount) {
                    colorZ[c].fill(0f)
                }
            }
            lastColorMode = frame.filterMode
            updateColorCoeffs(frame.filterMode, smoothCutoffHz.toDouble(), smoothFilterQ.toDouble())
            controlCounter = 0
        } else if ((controlCounter and 31) == 0 && frame.filterMode != DjDeckFilterMode.Bypass) {
            updateColorCoeffs(frame.filterMode, smoothCutoffHz.toDouble(), smoothFilterQ.toDouble())
        }
        controlCounter++
    }

    private fun ensureCrossoverCoeffs(frame: DjDeckDspFrame) {
        val lowHz = finiteOr(frame.lowCrossHz, 250f).coerceIn(40f, (sampleRate * 0.40).toFloat())
        val highHz = finiteOr(frame.highCrossHz, 3200f)
            .coerceIn(lowHz + 200f, (sampleRate * 0.45).toFloat())
        if (abs(lowHz - currentLowCrossHz) <= 1f &&
            abs(highHz - currentHighCrossHz) <= 1f &&
            frame.filterOrder24Db == currentOrder24Db
        ) {
            return
        }
        currentLowCrossHz = lowHz
        currentHighCrossHz = highHz
        currentOrder24Db = frame.filterOrder24Db

        // LR4 uses two cascaded 2nd-order Butterworth stages (Q = 1/sqrt(2));
        // LR2 uses one 2nd-order Linkwitz-Riley stage (Q = 0.5).
        val q = if (frame.filterOrder24Db) BUTTERWORTH_Q else LR2_Q

        computeLowpass(lowHz.toDouble(), q) { b0, b1, b2, a1, a2 ->
            lpLowB0 = b0; lpLowB1 = b1; lpLowB2 = b2; lpLowA1 = a1; lpLowA2 = a2
        }
        computeHighpass(lowHz.toDouble(), q) { b0, b1, b2, a1, a2 ->
            hpLowB0 = b0; hpLowB1 = b1; hpLowB2 = b2; hpLowA1 = a1; hpLowA2 = a2
        }
        computeLowpass(highHz.toDouble(), q) { b0, b1, b2, a1, a2 ->
            lpHighB0 = b0; lpHighB1 = b1; lpHighB2 = b2; lpHighA1 = a1; lpHighA2 = a2
        }
        computeHighpass(highHz.toDouble(), q) { b0, b1, b2, a1, a2 ->
            hpHighB0 = b0; hpHighB1 = b1; hpHighB2 = b2; hpHighA1 = a1; hpHighA2 = a2
        }
    }

    private fun updateColorCoeffs(mode: DjDeckFilterMode, fc: Double, q: Double) {
        val safeFc = fc.coerceIn(20.0, sampleRate * 0.45)
        val safeQ = q.coerceIn(0.5, 5.0)
        when (mode) {
            DjDeckFilterMode.Bypass -> {
                colorB0 = 1f; colorB1 = 0f; colorB2 = 0f; colorA1 = 0f; colorA2 = 0f
            }
            DjDeckFilterMode.HighPass -> computeHighpass(safeFc, safeQ) { b0, b1, b2, a1, a2 ->
                colorB0 = b0; colorB1 = b1; colorB2 = b2; colorA1 = a1; colorA2 = a2
            }
            DjDeckFilterMode.LowPass -> computeLowpass(safeFc, safeQ) { b0, b1, b2, a1, a2 ->
                colorB0 = b0; colorB1 = b1; colorB2 = b2; colorA1 = a1; colorA2 = a2
            }
            DjDeckFilterMode.BandPass -> computeBandpass(safeFc, safeQ) { b0, b1, b2, a1, a2 ->
                colorB0 = b0; colorB1 = b1; colorB2 = b2; colorA1 = a1; colorA2 = a2
            }
        }
    }

    private inline fun computeLowpass(
        fc: Double,
        q: Double,
        assign: (Float, Float, Float, Float, Float) -> Unit,
    ) {
        val w0 = 2.0 * PI * fc / sampleRate
        val c = cos(w0)
        val s = sin(w0)
        val alpha = s / (2.0 * q)
        val invA0 = 1.0 / (1.0 + alpha)
        assign(
            (((1.0 - c) * 0.5) * invA0).toFloat(),
            ((1.0 - c) * invA0).toFloat(),
            (((1.0 - c) * 0.5) * invA0).toFloat(),
            ((-2.0 * c) * invA0).toFloat(),
            ((1.0 - alpha) * invA0).toFloat(),
        )
    }

    private inline fun computeHighpass(
        fc: Double,
        q: Double,
        assign: (Float, Float, Float, Float, Float) -> Unit,
    ) {
        val w0 = 2.0 * PI * fc / sampleRate
        val c = cos(w0)
        val s = sin(w0)
        val alpha = s / (2.0 * q)
        val invA0 = 1.0 / (1.0 + alpha)
        assign(
            (((1.0 + c) * 0.5) * invA0).toFloat(),
            (-(1.0 + c) * invA0).toFloat(),
            (((1.0 + c) * 0.5) * invA0).toFloat(),
            ((-2.0 * c) * invA0).toFloat(),
            ((1.0 - alpha) * invA0).toFloat(),
        )
    }

    private inline fun computeBandpass(
        fc: Double,
        q: Double,
        assign: (Float, Float, Float, Float, Float) -> Unit,
    ) {
        val w0 = 2.0 * PI * fc / sampleRate
        val c = cos(w0)
        val s = sin(w0)
        val alpha = s / (2.0 * q)
        val invA0 = 1.0 / (1.0 + alpha)
        assign(
            (alpha * invA0).toFloat(),
            0f,
            (-alpha * invA0).toFloat(),
            ((-2.0 * c) * invA0).toFloat(),
            ((1.0 - alpha) * invA0).toFloat(),
        )
    }

    private fun computeDelaySamples(echoDelayMs: Float): Float {
        val ms = finiteOr(echoDelayMs, 320f).coerceIn(10f, 620f)
        return (ms * 0.001 * sampleRate).toFloat().coerceIn(1f, (echoBufferLen - 2).toFloat())
    }

    private fun advanceEchoWritePos() {
        echoWritePos++
        if (echoWritePos >= echoBufferLen) {
            echoWritePos = 0
        }
    }

    private fun finiteOr(v: Float, fallback: Float): Float = if (v.isFinite()) v else fallback

    companion object {
        private const val MAX_CHANNELS = 8
        private const val MAX_ECHO_SECONDS = 0.65
        private val BUTTERWORTH_Q = 1.0 / sqrt(2.0)
        private const val LR2_Q = 0.5

        fun applyLimiter(sample: Float, mode: DjLimiterMode, ceiling: Float): Float {
            if (!sample.isFinite()) return 0f
            val ceil = (if (ceiling.isFinite()) ceiling else 1f).coerceIn(0.05f, 2.0f)
            return when (mode) {
                DjLimiterMode.Off -> sample
                DjLimiterMode.SoftTanh -> (ceil * tanh((sample / ceil).toDouble()).toFloat())
                DjLimiterMode.ClubHard -> sample.coerceIn(-ceil, ceil)
            }
        }
    }
}
