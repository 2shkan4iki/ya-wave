package com.yawave.app.audio

/**
 * 3-band Butterworth crossover split frequencies and DJ bass-swap gain curves.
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
}
