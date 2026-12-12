package com.yawave.app.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3-band Butterworth crossover (250 Hz / 3200 Hz) + DJ bass-swap gain curves.
 * Ported from FckYMusic `yamusic-rs/crates/core/src/audio/fade.rs`.
 */
object DjCrossover {
    const val LOW_SPLIT_HZ = 250.0
    const val HIGH_SPLIT_HZ = 3200.0
    const val DJ_DURATION_SECS = 8.0f

    fun smoothstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** Returns (low, mid, high) gains for outgoing track at progress `p` in `0..1`. */
    fun outgoingGains(p: Float): Triple<Float, Float, Float> {
        val t = p.coerceIn(0f, 1f)
        return when {
            t < 0.44f -> {
                val k = smoothstep(t / 0.44f)
                Triple(1f, 1f - 0.16f * k, 1f - 0.10f * k)
            }
            t < 0.58f -> {
                val k = smoothstep((t - 0.44f) / 0.14f)
                Triple(1f - k, 0.84f, 0.90f)
            }
            else -> {
                val k = smoothstep((t - 0.58f) / 0.42f)
                Triple(0f, 0.84f * (1f - k), 0.90f * (1f - k))
            }
        }
    }

    /** Returns (low, mid, high) gains for incoming track at progress `p` in `0..1`. */
    fun incomingGains(p: Float): Triple<Float, Float, Float> {
        val t = p.coerceIn(0f, 1f)
        return when {
            t < 0.44f -> {
                val k = smoothstep(t / 0.44f)
                val kh = smoothstep(t / 0.35f)
                Triple(0f, 0.90f * k, kh)
            }
            t < 0.58f -> {
                val k = smoothstep((t - 0.44f) / 0.14f)
                Triple(k, 0.90f + 0.10f * k, 1f)
            }
            else -> Triple(1f, 1f, 1f)
        }
    }

    /** Weighted whole-track fallback for platforms without a band EQ on the player. */
    fun outgoingWeightedGain(p: Float): Float {
        val (low, mid, high) = outgoingGains(p)
        return 0.35f * low + 0.35f * mid + 0.30f * high
    }

    /** Weighted whole-track fallback for platforms without a band EQ on the player. */
    fun incomingWeightedGain(p: Float): Float {
        val (low, mid, high) = incomingGains(p)
        return 0.35f * low + 0.35f * mid + 0.30f * high
    }
}

private class Biquad2(
    private val b0: Float,
    private val b1: Float,
    private val b2: Float,
    private val a1: Float,
    private val a2: Float,
) {
    private var z1 = 0f
    private var z2 = 0f

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    companion object {
        private val Q = 1.0 / sqrt(2.0)

        fun lowpass(fc: Double, sr: Double): Biquad2 {
            val w0 = 2.0 * PI * fc / sr
            val c = cos(w0)
            val s = sin(w0)
            val alpha = s / (2.0 * Q)
            val a0 = 1.0 + alpha
            return Biquad2(
                b0 = ((1.0 - c) * 0.5 / a0).toFloat(),
                b1 = ((1.0 - c) / a0).toFloat(),
                b2 = ((1.0 - c) * 0.5 / a0).toFloat(),
                a1 = ((-2.0 * c) / a0).toFloat(),
                a2 = ((1.0 - alpha) / a0).toFloat(),
            )
        }

        fun highpass(fc: Double, sr: Double): Biquad2 {
            val w0 = 2.0 * PI * fc / sr
            val c = cos(w0)
            val s = sin(w0)
            val alpha = s / (2.0 * Q)
            val a0 = 1.0 + alpha
            return Biquad2(
                b0 = ((1.0 + c) * 0.5 / a0).toFloat(),
                b1 = (-(1.0 + c) / a0).toFloat(),
                b2 = ((1.0 + c) * 0.5 / a0).toFloat(),
                a1 = ((-2.0 * c) / a0).toFloat(),
                a2 = ((1.0 - alpha) / a0).toFloat(),
            )
        }
    }
}

class ThreeBandCrossover(
    sampleRate: Double = 48_000.0,
    channels: Int = 2,
) {
    private val lpLow = Array(channels) { Biquad2.lowpass(DjCrossover.LOW_SPLIT_HZ, sampleRate) }
    private val hpLow = Array(channels) { Biquad2.highpass(DjCrossover.LOW_SPLIT_HZ, sampleRate) }
    private val lpHigh = Array(channels) { Biquad2.lowpass(DjCrossover.HIGH_SPLIT_HZ, sampleRate) }
    private val hpHigh = Array(channels) { Biquad2.highpass(DjCrossover.HIGH_SPLIT_HZ, sampleRate) }

    fun process(channel: Int, sample: Float, lowGain: Float, midGain: Float, highGain: Float): Float {
        val ch = channel.coerceIn(0, lpLow.lastIndex)
        val low = lpLow[ch].process(sample)
        val rest = hpLow[ch].process(sample)
        val mid = lpHigh[ch].process(rest)
        val high = hpHigh[ch].process(rest)
        return low * lowGain + mid * midGain + high * highGain
    }
}
