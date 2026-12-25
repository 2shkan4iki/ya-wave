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

/** Standard perceived-loudness square volume curve (`v * v`). */
fun volumeToGain(volume: Float): Float {
    val v = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 0f
    return v * v
}

/** EBU R128 loudness normalization target in LUFS. */
const val NORMALIZATION_TARGET_LUFS = -14.0f

/**
 * Computes per-track loudness normalization gain in dB for EBU R128 metadata:
 * targets [NORMALIZATION_TARGET_LUFS], clamps raw gain to `[-12, +6]` dB, and
 * respects `-1.0 dBTP` true-peak headroom when [r128Tp] is provided.
 */
fun computeTrackNormalizationGainDb(r128I: Float?, r128Tp: Float? = null): Float {
    if (r128I == null || !r128I.isFinite()) return 0f
    val rawGainDb = (NORMALIZATION_TARGET_LUFS - r128I).coerceIn(-12f, 6f)
    return if (r128Tp != null && r128Tp.isFinite()) {
        minOf(rawGainDb, -1.0f - r128Tp).coerceAtLeast(-12f)
    } else {
        rawGainDb
    }
}

/**
 * Conservative fallback normalization attenuation (dB) when a track has neither API `r128`
 * metadata nor an analyzed audio profile. Commercial masters cluster around `-8..-10 LUFS`,
 * so `-4.0 dB` avoids sudden `+6..+8 dB` loudness jumps next to `-14 LUFS`-normalized tracks.
 */
const val DEFAULT_MISSING_R128_FALLBACK_DB = -4.0f

/**
 * Resolves the effective normalization gain in dB for a track:
 * 1. Exact EBU R128 metadata (`r128I`, `r128Tp`) when present;
 * 2. Analyzed loudness (`analyzedLoudnessDb`) when finite;
 * 3. Approximate integrated loudness from `meanRms` (`20 * log10(rms) - 0.691`);
 * 4. Conservative fallback [missingMetadataFallbackDb] instead of `0 dB` so tracks lacking
 *    metadata do not blast louder than `-14 LUFS`-normalized tracks.
 */
fun resolveEffectiveNormalizationGainDb(
    r128I: Float?,
    r128Tp: Float? = null,
    analyzedLoudnessDb: Float? = null,
    meanRms: Float? = null,
    missingMetadataFallbackDb: Float = DEFAULT_MISSING_R128_FALLBACK_DB,
): Float {
    if (r128I != null && r128I.isFinite()) {
        return computeTrackNormalizationGainDb(r128I, r128Tp)
    }
    if (analyzedLoudnessDb != null && analyzedLoudnessDb.isFinite() && analyzedLoudnessDb < 0f) {
        return computeTrackNormalizationGainDb(analyzedLoudnessDb, r128Tp)
    }
    if (meanRms != null && meanRms.isFinite() && meanRms > 1e-4f) {
        val approxLufs = (20.0 * log10(meanRms.toDouble()) - 0.691).toFloat()
        if (approxLufs.isFinite()) {
            return computeTrackNormalizationGainDb(approxLufs, r128Tp)
        }
    }
    return if (missingMetadataFallbackDb.isFinite()) missingMetadataFallbackDb.coerceIn(-12f, 6f) else 0f
}

/** Converts a gain in decibels to a linear amplitude multiplier. */
fun dbToLinearGain(db: Float): Float {
    if (!db.isFinite()) return 1f
    return 10.0.pow(db.toDouble() / 20.0).toFloat()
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
    val playbackRate: Float = 1f,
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

    /** Load an audio stream with explicit EBU R128 normalization gain in dB. */
    fun load(
        url: String,
        userAgent: String = "",
        autoPlay: Boolean = true,
        expectFlac: Boolean = false,
        normalizationGainDb: Float,
    ) {
        setTrackNormalizationGainDb(normalizationGainDb)
        load(url = url, userAgent = userAgent, autoPlay = autoPlay, expectFlac = expectFlac)
    }

    /**
     * Load an audio stream with explicit EBU R128 normalization gain in dB and an optional
     * [startPositionSec] that implementations should seek to BEFORE starting audible playback.
     */
    fun load(
        url: String,
        userAgent: String = "",
        autoPlay: Boolean = true,
        expectFlac: Boolean = false,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
        )
        if (startPositionSec.isFinite() && startPositionSec > 0f) {
            seekTo(startPositionSec)
        }
    }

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

    /** Crossfade into [url] with explicit incoming EBU R128 normalization gain in dB. */
    fun crossfadeTo(
        url: String,
        userAgent: String = "",
        expectFlac: Boolean = false,
        durationSec: Float,
        djMode: Boolean = false,
        normalizationGainDb: Float,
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

    /**
     * Extended DJ Mix v2 crossfade entry point supporting [DjMixSettings], intro cue seek,
     * outgoing/incoming BPM tempo sync, exact auto-gain trim, and incoming EBU R128 normalization gain.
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
        normalizationGainDb: Float,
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
            incomingBpm = incomingBpm,
            incomingGainTrim = incomingGainTrim,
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

    /** Enable or disable EBU R128 loudness normalization. */
    fun setNormalizeVolume(enabled: Boolean) {}

    /** Update the current track's EBU R128 normalization gain in dB immediately. */
    fun setTrackNormalizationGainDb(gainDb: Float) {}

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

    /** Preload the upcoming track stream with explicit EBU R128 normalization gain in dB. */
    fun preloadNext(
        url: String,
        userAgent: String = "",
        expectFlac: Boolean = false,
        normalizationGainDb: Float,
    ) {
        preloadNext(url = url, userAgent = userAgent, expectFlac = expectFlac)
    }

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

    fun prepareSyncDeckB(
        url: String,
        cueInSec: Float = 0f,
        expectFlac: Boolean = false,
        normalizationGainDb: Float,
    ) {
        prepareSyncDeckB(url = url, cueInSec = cueInSec, expectFlac = expectFlac)
    }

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
