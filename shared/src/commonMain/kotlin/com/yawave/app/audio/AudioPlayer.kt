package com.yawave.app.audio

import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlinx.coroutines.flow.StateFlow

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
    val buffering: Boolean = false,
    val playbackInstanceId: Long = 0L,
    val bufferedPositionSec: Float = 0f,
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

    /**
     * Extended DJ Mix v2 crossfade entry point supporting [DjMixSettings], intro cue seek,
     * and outgoing BPM tempo sync. Defaults to delegating to the legacy 5-arg [crossfadeTo].
     */
    fun crossfadeTo(
        url: String,
        userAgent: String = "",
        expectFlac: Boolean = false,
        durationSec: Float,
        djMode: Boolean = false,
        djSettings: DjMixSettings,
        seekToSec: Float = 0f,
        outgoingBpm: Float? = null,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
        )
    }

    /**
     * Extended DJ Mix v2 crossfade entry point supporting [DjMixSettings], intro cue seek,
     * outgoing/incoming BPM tempo sync, and exact auto-gain trim.
     * Defaults to delegating to the 8-arg [crossfadeTo].
     */
    fun crossfadeTo(
        url: String,
        userAgent: String = "",
        expectFlac: Boolean = false,
        durationSec: Float,
        djMode: Boolean = false,
        djSettings: DjMixSettings,
        seekToSec: Float = 0f,
        outgoingBpm: Float? = null,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
        )
    }

    /** Updates active DJ Mix studio settings for the player. */
    fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {}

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

    /** Preload the upcoming track stream so skipping to it starts immediately. */
    fun preloadNext(
        url: String,
        userAgent: String = "",
        expectFlac: Boolean = false,
    ) {}

    /** Evict any preloaded upcoming track from memory. */
    fun clearPreload() {}

    /** Release underlying system audio resources. */
    fun release()

    /** Whether this player engine supports smooth playback rate adjustments for sync drift control. */
    val supportsPlaybackRateControl: Boolean get() = false

    /** Optional override for fallback hard-seek drift threshold when rate control is unavailable. */
    val recommendedFallbackHardSeekThresholdMs: Long? get() = null

    /** Adjusts playback speed (e.g. 0.98f..1.02f) for sync drift control (varispeed resampling when `preservePitch` is false). */
    fun setPlaybackRate(rate: Float, preservePitch: Boolean = true) {}

    /** Synchronous high-precision current playback position in milliseconds (bypassing 250ms StateFlow polling). */
    fun exactPositionMs(): Long = (state.value.positionSec * 1000f).toLong()

    /** Estimated hardware audio output latency in milliseconds, if reported by the OS. */
    fun estimatedOutputLatencyMs(): Long = 0L

    /** Whether this player engine supports synchronized dual-deck (A/B) playback for DJ room transitions. */
    val supportsSyncDualDeck: Boolean get() = false

    fun prepareSyncDeckB(
        url: String,
        cueInSec: Float = 0f,
        expectFlac: Boolean = false,
    ) {}

    fun startSyncDeckB() {}

    fun applySyncTransitionFrame(
        outgoing: DjDeckDspFrame,
        incoming: DjDeckDspFrame,
        outgoingRateMultiplier: Float = 1.0f,
        incomingRateMultiplier: Float = 1.0f,
        incomingGainTrim: Float = 1.0f,
    ) {}

    fun completeSyncTransition() {}

    fun cancelSyncTransition(keepIncoming: Boolean = false) {}
}

internal data class DetectedAudioFormat(
    val mimeType: String,
    val extension: String,
)

private val RECOGNIZED_AUDIO_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "mp4", "flac", "wav", "aiff", "aif", "caf", "ogg", "opus",
)

internal fun hasRecognizedAudioExtension(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#')
    val lastSeg = path.substringAfterLast('/')
    val ext = lastSeg.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    return ext in RECOGNIZED_AUDIO_EXTENSIONS
}

internal fun isGenericBinaryContentType(contentType: String?): Boolean {
    val ct = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (ct.isEmpty()) return true
    return ct == "application/octet-stream" ||
        ct == "binary/octet-stream" ||
        ct == "text/plain" ||
        !ct.startsWith("audio/")
}

internal fun detectAudioFormatFromMagic(bytes: ByteArray): DetectedAudioFormat? {
    if (bytes.size >= 4) {
        if (bytes[0] == 0x66.toByte() && bytes[1] == 0x4C.toByte() &&
            bytes[2] == 0x61.toByte() && bytes[3] == 0x43.toByte()
        ) {
            return DetectedAudioFormat("audio/flac", "flac")
        }
        if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte()
        ) {
            return DetectedAudioFormat("audio/wav", "wav")
        }
        if (bytes[0] == 0x4F.toByte() && bytes[1] == 0x67.toByte() &&
            bytes[2] == 0x67.toByte() && bytes[3] == 0x53.toByte()
        ) {
            return DetectedAudioFormat("audio/ogg", "ogg")
        }
    }
    if (bytes.size >= 8) {
        if (bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() &&
            bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()
        ) {
            return DetectedAudioFormat("audio/mp4", "m4a")
        }
    }
    if (bytes.size >= 3) {
        if (bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()) {
            return DetectedAudioFormat("audio/mpeg", "mp3")
        }
    }
    if (bytes.size >= 2) {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
            return DetectedAudioFormat("audio/mpeg", "mp3")
        }
    }
    return null
}

/**
 * Computes a shared linear multiplier in `(0f..1f]` based on combined RMS energy
 * so uncorrelated equal-power crossfade decks (`0.707, 0.707`) preserve unity loudness
 * (`1.0`, no `-3 dB` midpoint dip) while still capping combined RMS above `1.0f`.
 */
internal fun crossfadePairHeadroom(outgoingGain: Float, incomingGain: Float): Float {
    val safeOut = if (outgoingGain.isFinite()) outgoingGain.coerceAtLeast(0f) else 0f
    val safeIn = if (incomingGain.isFinite()) incomingGain.coerceAtLeast(0f) else 0f
    val rms = hypot(safeOut.toDouble(), safeIn.toDouble()).toFloat()
    return if (rms > 1f) 1f / rms else 1f
}

expect fun createAudioPlayer(): AudioPlayer
