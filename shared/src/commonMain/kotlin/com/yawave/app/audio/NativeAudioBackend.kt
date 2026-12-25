package com.yawave.app.audio

/**
 * Deck role matching `yw_deck_role_t` in `native-audio-core/include/yawave_audio.h`.
 */
enum class NativeDeckRole(val raw: Int) {
    Active(0),
    Outgoing(1),
    Preload(2),
}

/**
 * Snapshot of the native audio engine state, mirroring `yw_engine_snapshot_t`.
 */
data class NativeEngineSnapshot(
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val buffering: Boolean = false,
    val hasAudibleOutput: Boolean = false,
    val outgoingActive: Boolean = false,
    val preloadReady: Boolean = false,
    val preloadFailed: Boolean = false,
    val activeGenId: Long = 0L,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val playbackRate: Float = 1f,
    val audioCodec: String = "",
    val errorMessage: String? = null,
    val preloadCodec: String = "",
    val preloadDurationMs: Long = 0L,
    val preloadError: String? = null,
)

/**
 * Pre-filtered dual-band RMS sample drained from the native audio engine,
 * mirroring `yw_bass_sample_t`.
 */
data class NativeBassSample(
    val rmsLow: Float,
    val rmsMid: Float,
    val dtSec: Float,
)

/**
 * Platform-independent Kotlin binding surface mirroring every control and query
 * function in `native-audio-core/include/yawave_audio.h`.
 */
interface NativeAudioBackend {
    fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    )

    fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    )

    fun clearPreload()

    fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    )

    fun commitCrossfadeIfReady(newGenId: Long): Boolean

    fun finishCrossfade()

    fun prepareSyncDeckB(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        cueInSec: Float,
    )

    fun startSyncDeckB(): Boolean

    fun completeSyncTransition(newGenId: Long): Boolean

    fun cancelSyncTransition(keepIncoming: Boolean, genId: Long)

    fun play()

    fun pause()

    fun stop()

    fun seekTo(positionSec: Float)

    fun setVolume(volume: Float)

    fun setMuted(muted: Boolean)

    fun setDuckGain(duckGain: Float)

    fun setNormalizeVolume(enabled: Boolean)

    fun setTrackNormalizationGainDb(gainDb: Float)

    fun setPlaybackRate(rate: Float, preservePitch: Boolean)

    fun setEqualizer(settings: AudioEqSettings)

    fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?)

    fun setPairHeadroom(headroomLinear: Float)

    fun setBassTapEnabled(enabled: Boolean)

    fun getSnapshot(): NativeEngineSnapshot

    fun exactPositionMs(): Long

    fun drainBassSamples(maxCount: Int): List<NativeBassSample>

    fun estimatedOutputLatencyMs(): Long

    fun ensureOutputStarted()

    fun allowOutputIdleSleep()

    fun release()
}

/**
 * Platform lifecycle hook for OS audio session / AudioFocus integration.
 */
interface NativeAudioLifecycleHook {
    /**
     * Called immediately before starting audible playback.
     * Returning `false` denies/delays playback start (e.g. Android AudioFocus denied);
     * [NativeAudioPlayer] stays in [PlaybackStatus.Paused] and records a pending start.
     */
    fun onWillStartPlayback(): Boolean = true

    /** Called when playback state, play/pause status, or audibility changes. */
    fun onPlaybackStateChanged(
        isPlaying: Boolean,
        isAudible: Boolean,
        status: PlaybackStatus,
    ) {}

    /** Called when [NativeAudioPlayer.release] completes. */
    fun onReleased() {}

    companion object {
        val NoOp: NativeAudioLifecycleHook = object : NativeAudioLifecycleHook {}
    }
}
