package com.yawave.app.audio

import kotlin.concurrent.Volatile

/**
 * Swift/Obj-C friendly snapshot mirroring `yw_engine_snapshot_t` and [NativeEngineSnapshot].
 */
data class IosNativeSnapshot(
    val statusRaw: Int = 0,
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
 * Swift/Obj-C friendly bass meter sample mirroring `yw_bass_sample_t` and [NativeBassSample].
 */
data class IosNativeBassSample(
    val rmsLow: Float,
    val rmsMid: Float,
    val dtSec: Float,
)

/**
 * Bridge implemented by the iOS app target (Swift + Obj-C++ `YWNativeAudioEngine`)
 * to drive the shared C++ `native-audio-core` engine on iOS.
 */
interface IosNativeAudioHandler {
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

    fun setEqualizer(
        enabled: Boolean,
        preamp: Float,
        gainsDb: List<Float>,
    )

    fun setDeckDspFrame(
        roleRaw: Int,
        enabled: Boolean,
        volume: Float,
        lowGain: Float,
        midGain: Float,
        highGain: Float,
        lowCrossHz: Float,
        highCrossHz: Float,
        filterOrder24Db: Boolean,
        filterModeRaw: Int,
        filterCutoffHz: Float,
        filterQ: Float,
        playbackRate: Float,
        preservePitch: Boolean,
        echoWet: Float,
        echoFeedback: Float,
        echoDelayMs: Float,
        limiterModeRaw: Int,
        limiterCeilingLinear: Float,
    )

    fun setPairHeadroom(headroomLinear: Float)

    fun setBassTapEnabled(enabled: Boolean)

    fun getSnapshot(): IosNativeSnapshot

    fun exactPositionMs(): Long

    fun drainBassSamples(maxCount: Int): List<IosNativeBassSample>

    fun estimatedOutputLatencyMs(): Long

    fun ensureOutputStarted()

    fun allowOutputIdleSleep()

    fun handleRouteOrSampleRateChange()

    fun rebuildAudioEngineAfterMediaServicesReset()

    fun releaseEngine()
}

object IosNativeAudioBridge {
    @Volatile
    private var registeredHandler: IosNativeAudioHandler? = null

    fun register(handler: IosNativeAudioHandler) {
        registeredHandler = handler
    }

    internal fun handler(): IosNativeAudioHandler? = registeredHandler
}

internal class IosNativeAudioBackend(
    private val handler: IosNativeAudioHandler,
) : NativeAudioBackend {

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    ) {
        handler.load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = startPositionSec,
            genId = genId,
            retireFadeOutMs = retireFadeOutMs,
        )
    }

    override fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        handler.preloadNext(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun clearPreload() = handler.clearPreload()

    override fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        handler.prepareCrossfade(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun commitCrossfadeIfReady(newGenId: Long): Boolean =
        handler.commitCrossfadeIfReady(newGenId)

    override fun finishCrossfade() = handler.finishCrossfade()

    override fun prepareSyncDeckB(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        cueInSec: Float,
    ) {
        handler.prepareSyncDeckB(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            cueInSec = cueInSec,
        )
    }

    override fun startSyncDeckB(): Boolean = handler.startSyncDeckB()

    override fun completeSyncTransition(newGenId: Long): Boolean =
        handler.completeSyncTransition(newGenId)

    override fun cancelSyncTransition(keepIncoming: Boolean, genId: Long) {
        handler.cancelSyncTransition(keepIncoming = keepIncoming, genId = genId)
    }

    override fun play() = handler.play()

    override fun pause() = handler.pause()

    override fun stop() = handler.stop()

    override fun seekTo(positionSec: Float) = handler.seekTo(positionSec)

    override fun setVolume(volume: Float) = handler.setVolume(volume)

    override fun setMuted(muted: Boolean) = handler.setMuted(muted)

    override fun setDuckGain(duckGain: Float) = handler.setDuckGain(duckGain)

    override fun setNormalizeVolume(enabled: Boolean) = handler.setNormalizeVolume(enabled)

    override fun setTrackNormalizationGainDb(gainDb: Float) =
        handler.setTrackNormalizationGainDb(gainDb)

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) =
        handler.setPlaybackRate(rate = rate, preservePitch = preservePitch)

    override fun setEqualizer(settings: AudioEqSettings) {
        val clean = settings.normalized()
        handler.setEqualizer(
            enabled = clean.enabled,
            preamp = clean.preamp,
            gainsDb = clean.gains,
        )
    }

    override fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?) {
        if (frame == null) {
            handler.setDeckDspFrame(
                roleRaw = role.raw,
                enabled = false,
                volume = 1f,
                lowGain = 1f,
                midGain = 1f,
                highGain = 1f,
                lowCrossHz = 250f,
                highCrossHz = 2500f,
                filterOrder24Db = false,
                filterModeRaw = 0,
                filterCutoffHz = 20_000f,
                filterQ = 0.707f,
                playbackRate = 1f,
                preservePitch = true,
                echoWet = 0f,
                echoFeedback = 0f,
                echoDelayMs = 250f,
                limiterModeRaw = 0,
                limiterCeilingLinear = 1f,
            )
            return
        }
        handler.setDeckDspFrame(
            roleRaw = role.raw,
            enabled = true,
            volume = frame.volume,
            lowGain = frame.lowGain,
            midGain = frame.midGain,
            highGain = frame.highGain,
            lowCrossHz = frame.lowCrossHz,
            highCrossHz = frame.highCrossHz,
            filterOrder24Db = frame.filterOrder24Db,
            filterModeRaw = frame.filterMode.toRaw(),
            filterCutoffHz = frame.filterCutoffHz,
            filterQ = frame.filterQ,
            playbackRate = frame.playbackRate,
            preservePitch = frame.preservePitch,
            echoWet = frame.echoWet,
            echoFeedback = frame.echoFeedback,
            echoDelayMs = frame.echoDelayMs,
            limiterModeRaw = frame.limiterMode.toRaw(),
            limiterCeilingLinear = frame.limiterCeilingLinear,
        )
    }

    override fun setPairHeadroom(headroomLinear: Float) =
        handler.setPairHeadroom(headroomLinear)

    override fun setBassTapEnabled(enabled: Boolean) =
        handler.setBassTapEnabled(enabled)

    override fun getSnapshot(): NativeEngineSnapshot {
        val s = handler.getSnapshot()
        return NativeEngineSnapshot(
            status = statusFromRaw(s.statusRaw),
            buffering = s.buffering,
            hasAudibleOutput = s.hasAudibleOutput,
            outgoingActive = s.outgoingActive,
            preloadReady = s.preloadReady,
            preloadFailed = s.preloadFailed,
            activeGenId = s.activeGenId,
            positionMs = s.positionMs,
            durationMs = s.durationMs,
            bufferedMs = s.bufferedMs,
            playbackRate = s.playbackRate,
            audioCodec = s.audioCodec,
            errorMessage = s.errorMessage?.takeIf { it.isNotEmpty() },
            preloadCodec = s.preloadCodec,
            preloadDurationMs = s.preloadDurationMs,
            preloadError = s.preloadError?.takeIf { it.isNotEmpty() },
        )
    }

    override fun exactPositionMs(): Long = handler.exactPositionMs()

    override fun drainBassSamples(maxCount: Int): List<NativeBassSample> {
        if (maxCount <= 0) return emptyList()
        return handler.drainBassSamples(maxCount).map { sample ->
            NativeBassSample(
                rmsLow = sample.rmsLow,
                rmsMid = sample.rmsMid,
                dtSec = sample.dtSec,
            )
        }
    }

    override fun estimatedOutputLatencyMs(): Long = handler.estimatedOutputLatencyMs()

    override fun ensureOutputStarted() = handler.ensureOutputStarted()

    override fun allowOutputIdleSleep() = handler.allowOutputIdleSleep()

    override fun release() = handler.releaseEngine()

    private fun statusFromRaw(raw: Int): PlaybackStatus = when (raw) {
        0 -> PlaybackStatus.Idle
        1 -> PlaybackStatus.Loading
        2 -> PlaybackStatus.Playing
        3 -> PlaybackStatus.Paused
        4 -> PlaybackStatus.Ended
        5 -> PlaybackStatus.Error
        else -> PlaybackStatus.Idle
    }

    private fun DjDeckFilterMode.toRaw(): Int = when (this) {
        DjDeckFilterMode.Bypass -> 0
        DjDeckFilterMode.HighPass -> 1
        DjDeckFilterMode.LowPass -> 2
        DjDeckFilterMode.BandPass -> 3
    }

    private fun DjLimiterMode.toRaw(): Int = when (this) {
        DjLimiterMode.Off -> 0
        DjLimiterMode.SoftTanh -> 1
        DjLimiterMode.ClubHard -> 2
    }
}
