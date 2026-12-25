import Foundation
import Shared

final class IosNativeAudioBridgeAdapter: NSObject, IosNativeAudioHandler {
    private let engine = YWNativeAudioEngine()

    func load(
        url: String,
        userAgent: String,
        autoPlay: Bool,
        expectFlac: Bool,
        normalizationGainDb: Float,
        startPositionSec: Float,
        genId: Int64,
        retireFadeOutMs: Float
    ) {
        engine.loadURL(
            url,
            userAgent: userAgent,
            autoPlay: autoPlay,
            expectFlac: expectFlac,
            normalizationDb: normalizationGainDb,
            startPositionSec: startPositionSec,
            genId: genId,
            retireFadeOutMs: retireFadeOutMs
        )
    }

    func preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Bool,
        normalizationGainDb: Float,
        startPositionSec: Float
    ) {
        engine.preloadNextURL(
            url,
            userAgent: userAgent,
            expectFlac: expectFlac,
            normalizationDb: normalizationGainDb,
            startPositionSec: startPositionSec
        )
    }

    func clearPreload() {
        engine.clearPreload()
    }

    func prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Bool,
        normalizationGainDb: Float,
        startPositionSec: Float
    ) {
        engine.prepareCrossfadeURL(
            url,
            userAgent: userAgent,
            expectFlac: expectFlac,
            normalizationDb: normalizationGainDb,
            startPositionSec: startPositionSec
        )
    }

    func commitCrossfadeIfReady(newGenId: Int64) -> Bool {
        engine.commitCrossfadeIfReady(withNewGenId: newGenId)
    }

    func finishCrossfade() {
        engine.finishCrossfade()
    }

    func prepareSyncDeckB(
        url: String,
        userAgent: String,
        expectFlac: Bool,
        normalizationGainDb: Float,
        cueInSec: Float
    ) {
        engine.prepareSyncDeckBURL(
            url,
            userAgent: userAgent,
            expectFlac: expectFlac,
            normalizationDb: normalizationGainDb,
            cueInSec: cueInSec
        )
    }

    func startSyncDeckB_() -> Bool {
        engine.startSyncDeckB()
    }

    func completeSyncTransition(newGenId: Int64) -> Bool {
        engine.completeSyncTransition(withNewGenId: newGenId)
    }

    func cancelSyncTransition(keepIncoming: Bool, genId: Int64) {
        engine.cancelSyncTransitionKeepingIncoming(keepIncoming, genId: genId)
    }

    func play() {
        engine.play()
    }

    func pause() {
        engine.pause()
    }

    func stop() {
        engine.stop()
    }

    func seekTo(positionSec: Float) {
        engine.seek(toSeconds: positionSec)
    }

    func setVolume(volume: Float) {
        engine.setVolume(volume)
    }

    func setMuted(muted: Bool) {
        engine.setMuted(muted)
    }

    func setDuckGain(duckGain: Float) {
        engine.setDuckGain(duckGain)
    }

    func setNormalizeVolume(enabled: Bool) {
        engine.setNormalizeEnabled(enabled)
    }

    func setTrackNormalizationGainDb(gainDb: Float) {
        engine.setTrackNormalizationDb(gainDb)
    }

    func setPlaybackRate(rate: Float, preservePitch: Bool) {
        engine.setPlaybackRate(rate, preservePitch: preservePitch)
    }

    func setEqualizer(enabled: Bool, preamp: Float, gainsDb: [KotlinFloat]) {
        let boxedGains = gainsDb.map { NSNumber(value: $0.floatValue) }
        engine.setEqualizerEnabled(enabled, preamp: preamp, gainsDb: boxedGains)
    }

    func setDeckDspFrame(
        roleRaw: Int32,
        enabled: Bool,
        volume: Float,
        lowGain: Float,
        midGain: Float,
        highGain: Float,
        lowCrossHz: Float,
        highCrossHz: Float,
        filterOrder24Db: Bool,
        filterModeRaw: Int32,
        filterCutoffHz: Float,
        filterQ: Float,
        playbackRate: Float,
        preservePitch: Bool,
        echoWet: Float,
        echoFeedback: Float,
        echoDelayMs: Float,
        limiterModeRaw: Int32,
        limiterCeilingLinear: Float
    ) {
        engine.setDeckDspFrame(
            forRoleRaw: roleRaw,
            enabled: enabled,
            volume: volume,
            lowGain: lowGain,
            midGain: midGain,
            highGain: highGain,
            lowCrossHz: lowCrossHz,
            highCrossHz: highCrossHz,
            filterOrder24Db: filterOrder24Db,
            filterModeRaw: filterModeRaw,
            filterCutoffHz: filterCutoffHz,
            filterQ: filterQ,
            playbackRate: playbackRate,
            preservePitch: preservePitch,
            echoWet: echoWet,
            echoFeedback: echoFeedback,
            echoDelayMs: echoDelayMs,
            limiterModeRaw: limiterModeRaw,
            limiterCeilingLinear: limiterCeilingLinear
        )
    }

    func setPairHeadroom(headroomLinear: Float) {
        engine.setPairHeadroom(headroomLinear)
    }

    func setBassTapEnabled(enabled: Bool) {
        engine.setBassTapEnabled(enabled)
    }

    func getSnapshot() -> IosNativeSnapshot {
        let s = engine.snapshot()
        return IosNativeSnapshot(
            statusRaw: s.statusRaw,
            buffering: s.buffering,
            hasAudibleOutput: s.hasAudibleOutput,
            outgoingActive: s.outgoingActive,
            preloadReady: s.preloadReady,
            preloadFailed: s.preloadFailed,
            activeGenId: s.activeGenId,
            positionMs: s.positionMs,
            durationMs: s.durationMs,
            bufferedMs: s.bufferedMs,
            playbackRate: s.playbackRate,
            audioCodec: s.audioCodec,
            errorMessage: s.errorMessage,
            preloadCodec: s.preloadCodec,
            preloadDurationMs: s.preloadDurationMs,
            preloadError: s.preloadError
        )
    }

    func exactPositionMs() -> Int64 {
        engine.exactPositionMs()
    }

    func drainBassSamples(maxCount: Int32) -> [IosNativeBassSample] {
        engine.drainBassSamples(withMaxCount: maxCount).map { sample in
            IosNativeBassSample(
                rmsLow: sample.rmsLow,
                rmsMid: sample.rmsMid,
                dtSec: sample.dtSec
            )
        }
    }

    func estimatedOutputLatencyMs() -> Int64 {
        engine.estimatedOutputLatencyMs()
    }

    func ensureOutputStarted() {
        engine.ensureOutputStarted()
    }

    func allowOutputIdleSleep() {
        engine.allowOutputIdleSleep()
    }

    func handleRouteOrSampleRateChange() {
        engine.handleRouteOrSampleRateChange()
    }

    func rebuildAudioEngineAfterMediaServicesReset() {
        engine.rebuildAudioEngineAfterMediaServicesReset()
    }

    func releaseEngine() {
        engine.releaseEngine()
    }
}
