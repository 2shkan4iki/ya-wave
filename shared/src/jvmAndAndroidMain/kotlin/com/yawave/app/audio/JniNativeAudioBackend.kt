package com.yawave.app.audio

import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock

internal data class JniSnapshotRaw(
    val statusCode: Int,
    val buffering: Boolean,
    val hasAudibleOutput: Boolean,
    val outgoingActive: Boolean,
    val preloadReady: Boolean,
    val preloadFailed: Boolean,
    val activeGenId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
    val playbackRate: Float,
    val audioCodec: String,
    val errorMessage: String?,
    val preloadCodec: String,
    val preloadDurationMs: Long,
    val preloadError: String?,
)

internal interface NativeAudioJniBridge {
    fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    )

    fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    )

    fun clearPreload()

    fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    )

    fun commitCrossfadeIfReady(newGenId: Long): Boolean
    fun finishCrossfade()
    fun play()
    fun pause()
    fun stop()
    fun seekTo(positionSec: Float)
    fun setVolume(volume: Float)
    fun setMuted(muted: Boolean)
    fun setDuckGain(duckGain: Float)
    fun setNormalizeEnabled(enabled: Boolean)
    fun setTrackNormalizationDb(gainDb: Float)
    fun setPlaybackRate(rate: Float, preservePitch: Boolean)
    fun setEqualizer(enabled: Boolean, preamp: Float, gainsDb: FloatArray)
    fun setDeckDspFrame(
        role: Int,
        enabled: Boolean,
        volume: Float,
        lowGain: Float,
        midGain: Float,
        highGain: Float,
        lowCrossHz: Float,
        highCrossHz: Float,
        filterOrder24Db: Boolean,
        filterMode: Int,
        filterCutoffHz: Float,
        filterQ: Float,
        playbackRate: Float,
        preservePitch: Boolean,
        echoWet: Float,
        echoFeedback: Float,
        echoDelayMs: Float,
        limiterMode: Int,
        limiterCeilingLinear: Float,
    )

    fun clearDeckDspFrame(role: Int)
    fun setPairHeadroom(headroomLinear: Float)
    fun setBassTapEnabled(enabled: Boolean)
    fun setKaraokeStem(instWavPath: String?, vocalLevel: Float)
    fun setKaraokeVocalLevel(vocalLevel: Float)
    fun getSnapshot(): JniSnapshotRaw
    fun exactPositionMs(): Long
    fun drainBassSamples(outTriples: FloatArray, maxCount: Int): Int
    fun estimatedOutputLatencyMs(): Long
    fun ensureOutputStarted()
    fun allowOutputIdleSleep()
    fun release()
}

internal class JniNativeAudioBackend(
    private val bridge: NativeAudioJniBridge,
) : NativeAudioBackend {

    private val bassScratchLock = SyncReLock()
    private var bassScratch = FloatArray(DEFAULT_BASS_SCRATCH_FLOATS)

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
        bridge.load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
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
        bridge.preloadNext(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun clearPreload() = bridge.clearPreload()

    override fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        bridge.prepareCrossfade(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun commitCrossfadeIfReady(newGenId: Long): Boolean =
        bridge.commitCrossfadeIfReady(newGenId)

    override fun finishCrossfade() = bridge.finishCrossfade()

    override fun play() = bridge.play()

    override fun pause() = bridge.pause()

    override fun stop() = bridge.stop()

    override fun seekTo(positionSec: Float) = bridge.seekTo(positionSec)

    override fun setVolume(volume: Float) = bridge.setVolume(volume)

    override fun setMuted(muted: Boolean) = bridge.setMuted(muted)

    override fun setDuckGain(duckGain: Float) = bridge.setDuckGain(duckGain)

    override fun setNormalizeVolume(enabled: Boolean) = bridge.setNormalizeEnabled(enabled)

    override fun setTrackNormalizationGainDb(gainDb: Float) = bridge.setTrackNormalizationDb(gainDb)

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) =
        bridge.setPlaybackRate(rate, preservePitch)

    override fun setEqualizer(settings: AudioEqSettings) {
        val norm = settings.normalized()
        val gains = FloatArray(10) { i -> norm.gains.getOrElse(i) { 0f } }
        bridge.setEqualizer(norm.enabled, norm.preamp, gains)
    }

    override fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?) {
        if (frame == null) {
            bridge.clearDeckDspFrame(role.raw)
            return
        }
        val filterModeRaw = when (frame.filterMode) {
            DjDeckFilterMode.Bypass -> 0
            DjDeckFilterMode.HighPass -> 1
            DjDeckFilterMode.LowPass -> 2
            DjDeckFilterMode.BandPass -> 3
        }
        val limiterModeRaw = when (frame.limiterMode) {
            DjLimiterMode.Off -> 0
            DjLimiterMode.SoftTanh -> 1
            DjLimiterMode.ClubHard -> 2
        }
        bridge.setDeckDspFrame(
            role = role.raw,
            enabled = true,
            volume = frame.volume,
            lowGain = frame.lowGain,
            midGain = frame.midGain,
            highGain = frame.highGain,
            lowCrossHz = frame.lowCrossHz,
            highCrossHz = frame.highCrossHz,
            filterOrder24Db = frame.filterOrder24Db,
            filterMode = filterModeRaw,
            filterCutoffHz = frame.filterCutoffHz,
            filterQ = frame.filterQ,
            playbackRate = frame.playbackRate,
            preservePitch = frame.preservePitch,
            echoWet = frame.echoWet,
            echoFeedback = frame.echoFeedback,
            echoDelayMs = frame.echoDelayMs,
            limiterMode = limiterModeRaw,
            limiterCeilingLinear = frame.limiterCeilingLinear,
        )
    }

    override fun setPairHeadroom(headroomLinear: Float) = bridge.setPairHeadroom(headroomLinear)

    override fun setBassTapEnabled(enabled: Boolean) = bridge.setBassTapEnabled(enabled)

    override fun setKaraokeStem(instWavPath: String?, vocalLevel: Float) =
        bridge.setKaraokeStem(instWavPath, vocalLevel)

    override fun setKaraokeVocalLevel(vocalLevel: Float) =
        bridge.setKaraokeVocalLevel(vocalLevel)

    override fun getSnapshot(): NativeEngineSnapshot {
        val raw = bridge.getSnapshot()
        val status = when (raw.statusCode) {
            1 -> PlaybackStatus.Loading
            2 -> PlaybackStatus.Playing
            3 -> PlaybackStatus.Paused
            4 -> PlaybackStatus.Ended
            5 -> PlaybackStatus.Error
            else -> PlaybackStatus.Idle
        }
        return NativeEngineSnapshot(
            status = status,
            buffering = raw.buffering,
            hasAudibleOutput = raw.hasAudibleOutput,
            outgoingActive = raw.outgoingActive,
            preloadReady = raw.preloadReady,
            preloadFailed = raw.preloadFailed,
            activeGenId = raw.activeGenId,
            positionMs = raw.positionMs,
            durationMs = raw.durationMs,
            bufferedMs = raw.bufferedMs,
            playbackRate = raw.playbackRate,
            audioCodec = raw.audioCodec,
            errorMessage = raw.errorMessage,
            preloadCodec = raw.preloadCodec,
            preloadDurationMs = raw.preloadDurationMs,
            preloadError = raw.preloadError,
        )
    }

    override fun exactPositionMs(): Long = bridge.exactPositionMs()

    override fun drainBassSamples(maxCount: Int): List<NativeBassSample> {
        if (maxCount <= 0) return emptyList()
        val needed = maxCount * 3
        return bassScratchLock.withLock {
            val triples = if (bassScratch.size >= needed) {
                bassScratch
            } else {
                FloatArray(needed).also { bassScratch = it }
            }
            val count = bridge.drainBassSamples(triples, maxCount).coerceAtMost(maxCount)
            if (count <= 0) return emptyList()
            List(count) { i ->
                val base = i * 3
                NativeBassSample(
                    rmsLow = triples[base],
                    rmsMid = triples[base + 1],
                    dtSec = triples[base + 2],
                )
            }
        }
    }

    override fun estimatedOutputLatencyMs(): Long = bridge.estimatedOutputLatencyMs()

    override fun ensureOutputStarted() = bridge.ensureOutputStarted()

    override fun allowOutputIdleSleep() = bridge.allowOutputIdleSleep()

    override fun release() = bridge.release()

    private companion object {
        // Matches MAX_BASS_DRAIN_SAMPLES (32) * 3 floats (rmsLow, rmsMid, dtSec).
        const val DEFAULT_BASS_SCRATCH_FLOATS = 96
    }
}
