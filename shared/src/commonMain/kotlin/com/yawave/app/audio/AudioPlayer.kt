package com.yawave.app.audio

import kotlinx.coroutines.flow.StateFlow
import kotlin.math.log10
import kotlin.math.pow

enum class PlaybackStatus {
    Idle,
    Loading,
    Playing,
    Paused,
    Ended,
    Error,
}

/**
 * Volume loudness curve.
 * - [Square]: quadratic slider mapping (`v * v`)
 * - [Decibels]: 50 dB logarithmic scale (`10^((v - 1) * 50 / 20)`)
 */
enum class AudioLoudness {
    Square,
    Decibels;

    fun gainFor(volume: Float): Float {
        val v = volume.coerceIn(0f, 1f)
        return when (this) {
            Square -> v * v
            Decibels -> if (v <= 0f) 0f else 10.0.pow(((v - 1f) * 50f / 20f).toDouble()).toFloat()
        }
    }

    fun gainDbFor(volume: Float): Double {
        val gain = gainFor(volume)
        if (gain <= 0.0001f) return -100.0
        return 20.0 * log10(gain.toDouble())
    }
}

data class AudioPlaybackState(
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val positionSec: Float = 0f,
    val durationSec: Float = 0f,
    val audioCodec: String = "",
    val error: String? = null,
)

/**
 * Cross-platform audio player for Yandex Music streams.
 */
interface AudioPlayer {
    val state: StateFlow<AudioPlaybackState>

    /** Load an audio stream by URL and start playback immediately when `autoPlay` is true. */
    fun load(
        url: String,
        userAgent: String = "",
        autoPlay: Boolean = true,
        expectFlac: Boolean = false,
    )

    /**
     * Crossfade from the currently playing stream into [url] over [durationSec] seconds.
     * When [djMode] is true, applies 3-band bass-swap crossover curves.
     */
    fun crossfadeTo(
        url: String,
        userAgent: String = "",
        expectFlac: Boolean = false,
        durationSec: Float,
        djMode: Boolean = false,
    ) {
        load(url = url, userAgent = userAgent, autoPlay = true, expectFlac = expectFlac)
    }

    fun play()
    fun pause()
    fun stop()

    /** Seek to the specified position in seconds. */
    fun seekTo(positionSec: Float)

    /** Volume in the 0f..1f range. */
    fun setVolume(volume: Float)

    /** Volume loudness curve mode. */
    fun setLoudness(loudness: AudioLoudness) {}

    /** Enable or disable loudness normalization (ReplayGain / dynamic normalization). */
    fun setNormalizeVolume(enabled: Boolean) {}

    /** 10-band equalizer and preamp settings. */
    fun setEqualizer(settings: AudioEqSettings) {}

    /** Enable or disable mute. */
    fun setMuted(muted: Boolean)

    /** Release underlying system audio resources. */
    fun release()
}

expect fun createAudioPlayer(): AudioPlayer
