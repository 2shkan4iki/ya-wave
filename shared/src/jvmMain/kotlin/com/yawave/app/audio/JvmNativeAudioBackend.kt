package com.yawave.app.audio

/**
 * Desktop JVM [NativeAudioBackend] implementation backed by `native-audio-desktop`
 * (`miniaudio` + FFmpeg + OkHttp Range streaming over JNI).
 */
internal class JvmNativeAudioBackend(
    private val jni: JvmNativeAudioJni = JvmNativeAudioJni(),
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
        jni.load(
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
        jni.preloadNext(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun clearPreload() = jni.clearPreload()

    override fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        jni.prepareCrossfade(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun commitCrossfadeIfReady(newGenId: Long): Boolean =
        jni.commitCrossfadeIfReady(newGenId)

    override fun finishCrossfade() = jni.finishCrossfade()

    override fun prepareSyncDeckB(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        cueInSec: Float,
    ) {
        jni.prepareSyncDeckB(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            cueInSec = cueInSec,
        )
    }

    override fun startSyncDeckB(): Boolean = jni.startSyncDeckB()

    override fun completeSyncTransition(newGenId: Long): Boolean =
        jni.completeSyncTransition(newGenId)

    override fun cancelSyncTransition(keepIncoming: Boolean, genId: Long) =
        jni.cancelSyncTransition(keepIncoming, genId)

    override fun play() = jni.play()

    override fun pause() = jni.pause()

    override fun stop() = jni.stop()

    override fun seekTo(positionSec: Float) = jni.seekTo(positionSec)

    override fun setVolume(volume: Float) = jni.setVolume(volume)

    override fun setMuted(muted: Boolean) = jni.setMuted(muted)

    override fun setDuckGain(duckGain: Float) = jni.setDuckGain(duckGain)

    override fun setNormalizeVolume(enabled: Boolean) = jni.setNormalizeEnabled(enabled)

    override fun setTrackNormalizationGainDb(gainDb: Float) = jni.setTrackNormalizationDb(gainDb)

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) =
        jni.setPlaybackRate(rate, preservePitch)

    override fun setEqualizer(settings: AudioEqSettings) {
        val norm = settings.normalized()
        val gains = FloatArray(10) { i -> norm.gains.getOrElse(i) { 0f } }
        jni.setEqualizer(norm.enabled, norm.preamp, gains)
    }

    override fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?) {
        if (frame == null) {
            jni.clearDeckDspFrame(role.raw)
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
        jni.setDeckDspFrame(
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

    override fun setPairHeadroom(headroomLinear: Float) = jni.setPairHeadroom(headroomLinear)

    override fun setBassTapEnabled(enabled: Boolean) = jni.setBassTapEnabled(enabled)

    override fun getSnapshot(): NativeEngineSnapshot {
        val raw = jni.getSnapshot()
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

    override fun exactPositionMs(): Long = jni.exactPositionMs()

    override fun drainBassSamples(maxCount: Int): List<NativeBassSample> {
        if (maxCount <= 0) return emptyList()
        val triples = FloatArray(maxCount * 3)
        val count = jni.drainBassSamples(triples, maxCount)
        if (count <= 0) return emptyList()
        return List(count) { i ->
            val base = i * 3
            NativeBassSample(
                rmsLow = triples[base],
                rmsMid = triples[base + 1],
                dtSec = triples[base + 2],
            )
        }
    }

    override fun estimatedOutputLatencyMs(): Long = jni.estimatedOutputLatencyMs()

    override fun ensureOutputStarted() = jni.ensureOutputStarted()

    override fun allowOutputIdleSleep() = jni.allowOutputIdleSleep()

    override fun release() = jni.release()
}
