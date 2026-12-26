package com.yawave.app.audio

import kotlinx.serialization.Serializable

/**
 * 10-band equalizer constants, presets, and settings.
 */
object AudioEq {
    val FREQS: List<Float> = listOf(60f, 170f, 310f, 600f, 1000f, 3000f, 6000f, 12000f, 14000f, 16000f)
    val FREQ_LABELS: List<String> = listOf("60", "170", "310", "600", "1k", "3k", "6k", "12k", "14k", "16k")

    const val MIN_GAIN_DB: Float = -12f
    const val MAX_GAIN_DB: Float = 12f
    const val MIN_PREAMP: Float = 0.5f
    const val MAX_PREAMP: Float = 1.5f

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
