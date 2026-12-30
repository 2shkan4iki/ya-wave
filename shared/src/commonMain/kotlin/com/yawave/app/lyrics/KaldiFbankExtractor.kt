package com.yawave.app.lyrics

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 80-bin Kaldi log-mel filterbank feature extractor matching
 * TinyASR / onnx-asr `kaldi_vosk` preprocessing (16 kHz, n_fft=512, win=400, hop=160,
 * Povey window, pre-emphasis=0.97, DC removal, symmetric padding, 20..7600 Hz).
 *
 * Also provides a lightweight zero-allocation-overhead vocal-band biquad filter
 * (150 Hz highpass + 5500 Hz lowpass) that attenuates bass/kick/hi-hat energy
 * before acoustic encoding.
 */
object KaldiFbankExtractor {
    const val SAMPLE_RATE: Int = 16_000
    const val N_FFT: Int = 512
    const val WIN_LENGTH: Int = 400
    const val HOP_LENGTH: Int = 160
    const val NUM_MEL_BINS: Int = 80
    const val LOW_FREQ_HZ: Double = 20.0
    const val HIGH_FREQ_HZ: Double = 7600.0
    private const val PREEMPH: Float = 0.97f
    private const val FLOAT_EPS: Float = 1.1920929e-7f

    private val nBins: Int = N_FFT / 2 + 1 // 257

    /** Povey window: hanning(400)^0.85 matching Kaldi/numpy.hanning(400)**0.85 */
    private val poveyWindow: FloatArray = FloatArray(WIN_LENGTH) { i ->
        val h = 0.5 - 0.5 * cos(2.0 * PI * i.toDouble() / (WIN_LENGTH - 1).toDouble())
        h.coerceAtLeast(0.0).pow(0.85).toFloat()
    }

    /** Sparse mel filterbank: for each mel bin, [startBin, endBinExclusive) and weights. */
    private class MelFilter(
        val startBin: Int,
        val weights: FloatArray,
    )

    private val melFilters: Array<MelFilter> = buildKaldiMelFilters()

    /** Precomputed bit-reversal and twiddle tables for radix-2 512-point FFT. */
    private val bitRev: IntArray = IntArray(N_FFT).also { table ->
        val bits = 9 // 2^9 = 512
        for (i in 0 until N_FFT) {
            var x = i
            var r = 0
            for (b in 0 until bits) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            table[i] = r
        }
    }

    private val cosTable: FloatArray = FloatArray(N_FFT / 2) { k ->
        cos(-2.0 * PI * k.toDouble() / N_FFT.toDouble()).toFloat()
    }
    private val sinTable: FloatArray = FloatArray(N_FFT / 2) { k ->
        sin(-2.0 * PI * k.toDouble() / N_FFT.toDouble()).toFloat()
    }

    private fun hzToMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)

    private fun buildKaldiMelFilters(): Array<MelFilter> {
        val fftBinWidth = SAMPLE_RATE.toDouble() / N_FFT.toDouble()
        val melLow = hzToMel(LOW_FREQ_HZ)
        val melHigh = hzToMel(HIGH_FREQ_HZ)
        val melDelta = (melHigh - melLow) / (NUM_MEL_BINS + 1).toDouble()
        val binMels = DoubleArray(nBins) { k -> hzToMel(k * fftBinWidth) }

        return Array(NUM_MEL_BINS) { b ->
            val leftMel = melLow + b * melDelta
            val centerMel = melLow + (b + 1) * melDelta
            val rightMel = melLow + (b + 2) * melDelta

            var first = -1
            var last = -1
            val raw = FloatArray(nBins)
            for (k in 0 until nBins - 1) { // Nyquist bin is zeroed in Kaldi
                val m = binMels[k]
                val up = (m - leftMel) / (centerMel - leftMel)
                val down = (rightMel - m) / (rightMel - centerMel)
                val w = max(0.0, min(up, down)).toFloat()
                if (w > 0f) {
                    if (first < 0) first = k
                    last = k
                    raw[k] = w
                }
            }
            if (first < 0) {
                MelFilter(0, FloatArray(0))
            } else {
                MelFilter(first, raw.copyOfRange(first, last + 1))
            }
        }
    }

    data class FbankResult(
        val features: FloatArray,
        val numFrames: Int,
    )

    /**
     * In-place vocal-band Butterworth biquad cascade (150 Hz HPF + 5500 Hz LPF at 16 kHz).
     * Suppresses sub-bass/kick and bright hi-hat/cymbal bleed without any ML overhead.
     */
    fun applyVocalBandFilterInPlace(samples: FloatArray, sampleRate: Int = SAMPLE_RATE) {
        if (samples.size < 4) return
        applyBiquadHighPass(samples, cutoffHz = 150.0, sampleRate = sampleRate.toDouble())
        applyBiquadLowPass(samples, cutoffHz = 5500.0, sampleRate = sampleRate.toDouble())
    }

    private fun applyBiquadHighPass(samples: FloatArray, cutoffHz: Double, sampleRate: Double) {
        val omega = 2.0 * PI * cutoffHz / sampleRate
        val cosW = cos(omega)
        val alpha = sin(omega) / sqrt(2.0)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 + cosW) * 0.5 / a0).toFloat()
        val b1 = (-(1.0 + cosW) / a0).toFloat()
        val b2 = b0
        val a1 = (-2.0 * cosW / a0).toFloat()
        val a2 = ((1.0 - alpha) / a0).toFloat()
        runBiquad(samples, b0, b1, b2, a1, a2)
    }

    private fun applyBiquadLowPass(samples: FloatArray, cutoffHz: Double, sampleRate: Double) {
        val omega = 2.0 * PI * cutoffHz / sampleRate
        val cosW = cos(omega)
        val alpha = sin(omega) / sqrt(2.0)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 - cosW) * 0.5 / a0).toFloat()
        val b1 = ((1.0 - cosW) / a0).toFloat()
        val b2 = b0
        val a1 = (-2.0 * cosW / a0).toFloat()
        val a2 = ((1.0 - alpha) / a0).toFloat()
        runBiquad(samples, b0, b1, b2, a1, a2)
    }

    private fun runBiquad(
        samples: FloatArray,
        b0: Float,
        b1: Float,
        b2: Float,
        a1: Float,
        a2: Float,
    ) {
        var z1 = 0f
        var z2 = 0f
        for (i in samples.indices) {
            val x = samples[i]
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            samples[i] = y
        }
    }

    /**
     * Extract `[numFrames, 80]` log-mel features from mono 16 kHz float PCM in [-1, 1].
     */
    fun extract(wav: FloatArray, offset: Int = 0, length: Int = wav.size - offset): FbankResult {
        val len = length.coerceIn(0, (wav.size - offset).coerceAtLeast(0))
        if (len <= 0) return FbankResult(FloatArray(0), 0)

        val padLeft = WIN_LENGTH / 2 - HOP_LENGTH / 2 // 120
        val padRight = WIN_LENGTH / 2 // 200
        val paddedLen = padLeft + len + padRight

        // Symmetric padding matching numpy.pad(..., mode="symmetric")
        val padded = FloatArray(paddedLen)
        wav.copyInto(padded, destinationOffset = padLeft, startIndex = offset, endIndex = offset + len)
        for (i in 0 until padLeft) {
            val src = reflectSymmetricIndex(i - padLeft, len)
            padded[i] = wav[offset + src]
        }
        for (i in 0 until padRight) {
            val src = reflectSymmetricIndex(len + i, len)
            padded[padLeft + len + i] = wav[offset + src]
        }

        val candidateFrames = 1 + (len + HOP_LENGTH / 2) / HOP_LENGTH
        val maxFitFrames = ((paddedLen - WIN_LENGTH) / HOP_LENGTH + 1).coerceAtLeast(0)
        val numFrames = min(candidateFrames, maxFitFrames)
        if (numFrames <= 0) return FbankResult(FloatArray(0), 0)

        val out = FloatArray(numFrames * NUM_MEL_BINS)
        val re = FloatArray(N_FFT)
        val im = FloatArray(N_FFT)
        val power = FloatArray(nBins)
        val frameBuf = FloatArray(WIN_LENGTH)

        for (f in 0 until numFrames) {
            val base = f * HOP_LENGTH

            // 1. Copy frame + compute mean for DC removal
            var meanAcc = 0.0
            for (i in 0 until WIN_LENGTH) {
                val v = padded[base + i]
                frameBuf[i] = v
                meanAcc += v.toDouble()
            }
            val mean = (meanAcc / WIN_LENGTH.toDouble()).toFloat()
            for (i in 0 until WIN_LENGTH) {
                frameBuf[i] -= mean
            }

            // 2. Pre-emphasis (reverse order for in-place) + Povey window
            for (i in WIN_LENGTH - 1 downTo 1) {
                frameBuf[i] = (frameBuf[i] - PREEMPH * frameBuf[i - 1]) * poveyWindow[i]
            }
            frameBuf[0] = (frameBuf[0] * (1.0f - PREEMPH)) * poveyWindow[0]

            // 3. Bit-reversed copy into 512-point complex FFT buffer (zero-padded 400..511)
            for (i in 0 until N_FFT) {
                val rev = bitRev[i]
                re[rev] = if (i < WIN_LENGTH) frameBuf[i] else 0f
                im[rev] = 0f
            }

            // 4. Iterative radix-2 Cooley-Tukey FFT
            var size = 2
            while (size <= N_FFT) {
                val half = size ushr 1
                val step = N_FFT / size
                var i = 0
                while (i < N_FFT) {
                    var k = 0
                    for (j in 0 until half) {
                        val wr = cosTable[k]
                        val wi = sinTable[k]
                        val idx1 = i + j
                        val idx2 = idx1 + half
                        val tr = wr * re[idx2] - wi * im[idx2]
                        val ti = wr * im[idx2] + wi * re[idx2]
                        re[idx2] = re[idx1] - tr
                        im[idx2] = im[idx1] - ti
                        re[idx1] += tr
                        im[idx1] += ti
                        k += step
                    }
                    i += size
                }
                size = size shl 1
            }

            // 5. Power spectrum |X[k]|^2
            for (k in 0 until nBins) {
                val r = re[k]
                val m = im[k]
                power[k] = r * r + m * m
            }

            // 6. Sparse Mel dot product + log clamp
            val outOffset = f * NUM_MEL_BINS
            for (b in 0 until NUM_MEL_BINS) {
                val filter = melFilters[b]
                val w = filter.weights
                var energy = 0.0f
                val startBin = filter.startBin
                for (j in w.indices) {
                    energy += power[startBin + j] * w[j]
                }
                out[outOffset + b] = ln(max(energy, FLOAT_EPS))
            }
        }

        return FbankResult(out, numFrames)
    }

    private fun reflectSymmetricIndex(idx: Int, len: Int): Int {
        if (len <= 1) return 0
        var i = idx
        while (i < 0 || i >= len) {
            if (i < 0) {
                i = -i - 1
            } else {
                i = 2 * len - i - 1
            }
        }
        return i
    }
}
