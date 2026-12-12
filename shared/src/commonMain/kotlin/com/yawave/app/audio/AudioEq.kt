package com.yawave.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.math.withSign
import kotlinx.serialization.Serializable

/**
 * 10-band equalizer with preamp and soft limiter.
 */
object AudioEq {
    val FREQS: List<Float> = listOf(60f, 170f, 310f, 600f, 1000f, 3000f, 6000f, 12000f, 14000f, 16000f)
    val FREQ_LABELS: List<String> = listOf("60", "170", "310", "600", "1k", "3k", "6k", "12k", "14k", "16k")

    const val Q: Float = 1.4f
    const val MIN_GAIN_DB: Float = -12f
    const val MAX_GAIN_DB: Float = 12f
    const val MIN_PREAMP: Float = 0.5f
    const val MAX_PREAMP: Float = 1.5f
    const val LIMIT_KNEE: Float = 0.9f

    data class Preset(
        val name: String,
        val gains: List<Float>,
    )

    val PRESETS: List<Preset> = listOf(
        Preset("Своя настройка", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("По умолчанию", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("Классическая музыка", listOf(-0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -3.5f, -3.5f, -3.5f, -4.5f)),
        Preset("Клубная музыка", listOf(-0.5f, -0.5f, 4.0f, 2.5f, 2.5f, 2.5f, 1.5f, -0.5f, -0.5f, -0.5f)),
        Preset("Танцевальная музыка", listOf(4.5f, 3.5f, 1.0f, -0.5f, -0.5f, -2.5f, -3.5f, -3.5f, -0.5f, -0.5f)),
        Preset("Усиление НЧ", listOf(4.0f, 4.5f, 4.5f, 2.5f, 0.5f, -2.0f, -4.0f, -5.0f, -5.5f, -5.5f)),
        Preset("Усиление НЧ и ВЧ", listOf(3.5f, 2.5f, -0.5f, -3.5f, -2.0f, 0.5f, 4.0f, 5.5f, 6.0f, 6.0f)),
        Preset("Усиление ВЧ", listOf(-4.5f, -4.5f, -4.5f, -2.0f, 1.0f, 5.5f, 8.0f, 8.0f, 8.0f, 8.0f)),
        Preset("Колонки ноутбука", listOf(2.0f, 5.5f, 2.5f, -1.5f, -1.0f, 0.5f, 2.0f, 4.5f, 6.0f, 7.0f)),
        Preset("Большой зал", listOf(5.0f, 5.0f, 2.5f, 2.5f, -0.5f, -2.0f, -2.0f, -2.0f, -0.5f, -0.5f)),
        Preset("Концерт", listOf(-2.0f, -0.5f, 2.0f, 2.5f, 2.5f, 2.5f, 2.0f, 1.0f, 1.0f, 1.0f)),
        Preset("Вечеринка", listOf(3.5f, 3.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 3.5f, 3.5f)),
        Preset("Поп", listOf(-0.5f, 2.0f, 3.5f, 4.0f, 2.5f, -0.5f, -1.0f, -1.0f, -0.5f, -0.5f)),
        Preset("Регги", listOf(-0.5f, -0.5f, -0.5f, -2.5f, -0.5f, 3.0f, 3.0f, -0.5f, -0.5f, -0.5f)),
        Preset("Рок", listOf(4.0f, 2.0f, -2.5f, -4.0f, -1.5f, 2.0f, 4.0f, 5.5f, 5.5f, 5.5f)),
        Preset("Ска", listOf(-1.0f, -2.0f, -2.0f, -0.5f, 2.0f, 2.5f, 4.0f, 4.5f, 5.5f, 4.5f)),
        Preset("Мягкое звучание", listOf(2.0f, 0.5f, -0.5f, -1.0f, -0.5f, 2.0f, 4.0f, 4.5f, 5.5f, 6.0f)),
        Preset("Софт-рок", listOf(2.0f, 2.0f, 1.0f, -0.5f, -2.0f, -2.5f, -1.5f, -0.5f, 1.0f, 4.0f)),
        Preset("Техно", listOf(4.0f, 2.5f, -0.5f, -2.5f, -2.0f, -0.5f, 4.0f, 4.5f, 4.5f, 4.0f)),
    )

    /** Soft limiter that leaves signals within ±0.9 untouched and smoothly saturates toward ±1. */
    fun softLimit(sample: Float): Float {
        val magnitude = abs(sample)
        if (magnitude <= LIMIT_KNEE) return sample
        val rise = (1f - LIMIT_KNEE) * tanh(((magnitude - LIMIT_KNEE) / (1f - LIMIT_KNEE)).toDouble()).toFloat()
        return (LIMIT_KNEE + rise).withSign(sample)
    }

    /** RBJ peaking EQ filter with Q = 1.4. */
    data class Biquad(
        val b0: Float = 1f,
        val b1: Float = 0f,
        val b2: Float = 0f,
        val a1: Float = 0f,
        val a2: Float = 0f,
    ) {
        companion object {
            fun peaking(freq: Float, gainDb: Float, sampleRate: Float): Biquad {
                val a = 10.0.pow((gainDb / 40f).toDouble()).toFloat()
                val clampedFreq = freq.coerceAtMost(sampleRate * 0.45f)
                val w0 = (2.0 * PI * clampedFreq / sampleRate).toFloat()
                val alpha = sin(w0.toDouble()).toFloat() / (2f * Q)
                val cosW0 = cos(w0.toDouble()).toFloat()
                val a0 = 1f + alpha / a
                return Biquad(
                    b0 = (1f + alpha * a) / a0,
                    b1 = (-2f * cosW0) / a0,
                    b2 = (1f - alpha * a) / a0,
                    a1 = (-2f * cosW0) / a0,
                    a2 = (1f - alpha / a) / a0,
                )
            }
        }
    }
}

@Serializable
data class AudioEqSettings(
    val enabled: Boolean = false,
    val presetIndex: Int = 1,
    val preamp: Float = 1.0f,
    val gains: List<Float> = List(10) { 0f },
) {
    fun normalized(): AudioEqSettings {
        val cleanPreamp = if (preamp.isFinite()) preamp.coerceIn(AudioEq.MIN_PREAMP, AudioEq.MAX_PREAMP) else 1.0f
        val cleanPreset = presetIndex.coerceIn(0, AudioEq.PRESETS.lastIndex)
        val cleanGains = List(10) { i ->
            val v = gains.getOrNull(i) ?: 0f
            if (v.isFinite()) v.coerceIn(AudioEq.MIN_GAIN_DB, AudioEq.MAX_GAIN_DB) else 0f
        }
        return copy(
            presetIndex = cleanPreset,
            preamp = cleanPreamp,
            gains = cleanGains,
        )
    }
}

/**
 * 10-band equalizer processor for raw PCM audio streams.
 */
class AudioEqProcessor(
    private val sampleRate: Float = 48_000f,
    private val channels: Int = 2,
) {
    private var settings = AudioEqSettings()
    private var filters = Array(10) { AudioEq.Biquad() }
    private val state = Array(channels.coerceAtLeast(1)) { Array(10) { FloatArray(4) } }

    fun update(newSettings: AudioEqSettings) {
        val normalized = newSettings.normalized()
        if (normalized == settings) return
        settings = normalized
        for (i in 0 until 10) {
            filters[i] = AudioEq.Biquad.peaking(AudioEq.FREQS[i], normalized.gains[i], sampleRate)
        }
    }

    fun reset() {
        for (ch in state) {
            for (band in ch) {
                band.fill(0f)
            }
        }
    }

    fun processSample(sample: Float, channel: Int): Float {
        if (!settings.enabled) return sample
        var y = sample * settings.preamp
        val chState = state[channel % state.size]
        for (i in 0 until 10) {
            val f = filters[i]
            val s = chState[i]
            val out = f.b0 * y + f.b1 * s[0] + f.b2 * s[1] - f.a1 * s[2] - f.a2 * s[3]
            s[1] = s[0]
            s[0] = y
            s[3] = s[2]
            s[2] = out
            y = out
        }
        return AudioEq.softLimit(y)
    }
}
