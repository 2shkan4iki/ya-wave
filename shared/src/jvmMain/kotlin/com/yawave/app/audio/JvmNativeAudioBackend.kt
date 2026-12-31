package com.yawave.app.audio

/**
 * Desktop JVM [NativeAudioBackend] implementation backed by `native-audio-desktop`
 * (`miniaudio` + FFmpeg + OkHttp Range streaming over JNI).
 */
internal class JvmNativeAudioBackend(
    jni: JvmNativeAudioJni = JvmNativeAudioJni(),
) : NativeAudioBackend by JniNativeAudioBackend(JvmNativeAudioJniBridge(jni))

private class JvmNativeAudioJniBridge(
    private val jni: JvmNativeAudioJni,
) : NativeAudioJniBridge {
    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    ) = jni.load(url, userAgent, autoPlay, expectFlac, normalizationDb, startPositionSec, genId, retireFadeOutMs)

    override fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    ) = jni.preloadNext(url, userAgent, expectFlac, normalizationDb, startPositionSec)

    override fun clearPreload() = jni.clearPreload()

    override fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    ) = jni.prepareCrossfade(url, userAgent, expectFlac, normalizationDb, startPositionSec)

    override fun commitCrossfadeIfReady(newGenId: Long): Boolean = jni.commitCrossfadeIfReady(newGenId)
    override fun finishCrossfade() = jni.finishCrossfade()
    override fun play() = jni.play()
    override fun pause() = jni.pause()
    override fun stop() = jni.stop()
    override fun seekTo(positionSec: Float) = jni.seekTo(positionSec)
    override fun setVolume(volume: Float) = jni.setVolume(volume)
    override fun setMuted(muted: Boolean) = jni.setMuted(muted)
    override fun setDuckGain(duckGain: Float) = jni.setDuckGain(duckGain)
    override fun setNormalizeEnabled(enabled: Boolean) = jni.setNormalizeEnabled(enabled)
    override fun setTrackNormalizationDb(gainDb: Float) = jni.setTrackNormalizationDb(gainDb)
    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) = jni.setPlaybackRate(rate, preservePitch)
    override fun setEqualizer(enabled: Boolean, preamp: Float, gainsDb: FloatArray) = jni.setEqualizer(enabled, preamp, gainsDb)
    override fun setDeckDspFrame(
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
    ) = jni.setDeckDspFrame(
        role = role,
        enabled = enabled,
        volume = volume,
        lowGain = lowGain,
        midGain = midGain,
        highGain = highGain,
        lowCrossHz = lowCrossHz,
        highCrossHz = highCrossHz,
        filterOrder24Db = filterOrder24Db,
        filterMode = filterMode,
        filterCutoffHz = filterCutoffHz,
        filterQ = filterQ,
        playbackRate = playbackRate,
        preservePitch = preservePitch,
        echoWet = echoWet,
        echoFeedback = echoFeedback,
        echoDelayMs = echoDelayMs,
        limiterMode = limiterMode,
        limiterCeilingLinear = limiterCeilingLinear,
    )

    override fun clearDeckDspFrame(role: Int) = jni.clearDeckDspFrame(role)
    override fun setPairHeadroom(headroomLinear: Float) = jni.setPairHeadroom(headroomLinear)
    override fun setBassTapEnabled(enabled: Boolean) = jni.setBassTapEnabled(enabled)
    override fun setKaraokeStem(instWavPath: String?, vocalLevel: Float) =
        jni.setKaraokeStem(instWavPath, vocalLevel)
    override fun setKaraokeVocalLevel(vocalLevel: Float) =
        jni.setKaraokeVocalLevel(vocalLevel)

    override fun getSnapshot(): JniSnapshotRaw {
        val raw = jni.getSnapshot()
        return JniSnapshotRaw(
            statusCode = raw.statusCode,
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
    override fun drainBassSamples(outTriples: FloatArray, maxCount: Int): Int = jni.drainBassSamples(outTriples, maxCount)
    override fun estimatedOutputLatencyMs(): Long = jni.estimatedOutputLatencyMs()
    override fun ensureOutputStarted() = jni.ensureOutputStarted()
    override fun allowOutputIdleSleep() = jni.allowOutputIdleSleep()
    override fun release() = jni.release()
}
