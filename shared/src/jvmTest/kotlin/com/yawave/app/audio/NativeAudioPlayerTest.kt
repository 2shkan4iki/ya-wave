package com.yawave.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NativeAudioPlayerTest {

    @AfterTest
    fun resetGlobalBuses() {
        BassMeterBus.captureEnabled = false
        BassMeterBus.uiVisible = true
        BassMeterBus.clearPcmTap()
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        DjTelemetryBus.resetTrack()
    }

    private data class LoadCall(
        val url: String,
        val userAgent: String,
        val autoPlay: Boolean,
        val expectFlac: Boolean,
        val normalizationGainDb: Float,
        val startPositionSec: Float,
        val genId: Long,
        val retireFadeOutMs: Float,
    )

    private data class PreloadCall(
        val url: String,
        val userAgent: String,
        val expectFlac: Boolean,
        val normalizationGainDb: Float,
        val startPositionSec: Float,
    )

    private data class PrepareSyncCall(
        val url: String,
        val userAgent: String,
        val expectFlac: Boolean,
        val normalizationGainDb: Float,
        val cueInSec: Float,
    )

    private class FakeNativeAudioBackend : NativeAudioBackend {
        var currentSnapshot: NativeEngineSnapshot = NativeEngineSnapshot()
        var exactPosMsValue: Long = 0L
        var outputLatencyMsValue: Long = 42L

        val loadCalls = mutableListOf<LoadCall>()
        val preloadCalls = mutableListOf<PreloadCall>()
        val prepareCrossfadeCalls = mutableListOf<PreloadCall>()
        val prepareSyncCalls = mutableListOf<PrepareSyncCall>()
        val dspFrames = mutableMapOf<NativeDeckRole, DjDeckDspFrame?>()
        val dspFrameHistory = mutableListOf<Pair<NativeDeckRole, DjDeckDspFrame?>>()
        val callLog = mutableListOf<String>()
        val headroomHistory = mutableListOf<Float>()
        val bassSamplesQueue = ArrayDeque<NativeBassSample>()

        var clearPreloadCount = 0
        var commitCrossfadeCount = 0
        var finishCrossfadeCount = 0
        var startSyncDeckBCount = 0
        var completeSyncCount = 0
        var cancelSyncCalls = mutableListOf<Pair<Boolean, Long>>()
        var playCount = 0
        var pauseCount = 0
        var stopCount = 0
        var seekCalls = mutableListOf<Float>()
        var lastVolume: Float? = null
        var lastMuted: Boolean? = null
        var lastDuckGain: Float? = null
        var lastNormalizeVolume: Boolean? = null
        var lastTrackNormDb: Float? = null
        var lastPlaybackRate: Pair<Float, Boolean>? = null
        var lastEqualizer: AudioEqSettings? = null
        var bassTapEnabledHistory = mutableListOf<Boolean>()
        var ensureOutputStartedCount = 0
        var allowOutputIdleSleepCount = 0
        var releaseCount = 0
        var currentSnapshotPollCount = 0

        var commitCrossfadeSucceeds: Boolean = true
        var startSyncDeckBSucceeds: Boolean = true
        var completeSyncSucceeds: Boolean = true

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
            loadCalls += LoadCall(
                url = url,
                userAgent = userAgent,
                autoPlay = autoPlay,
                expectFlac = expectFlac,
                normalizationGainDb = normalizationGainDb,
                startPositionSec = startPositionSec,
                genId = genId,
                retireFadeOutMs = retireFadeOutMs,
            )
            currentSnapshot = currentSnapshot.copy(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                buffering = false,
                hasAudibleOutput = autoPlay,
                activeGenId = genId,
                positionMs = (startPositionSec * 1000f).toLong(),
                durationMs = 180_000L,
                errorMessage = null,
            )
            exactPosMsValue = (startPositionSec * 1000f).toLong()
        }

        override fun preloadNext(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            normalizationGainDb: Float,
            startPositionSec: Float,
        ) {
            preloadCalls += PreloadCall(url, userAgent, expectFlac, normalizationGainDb, startPositionSec)
        }

        override fun clearPreload() {
            clearPreloadCount++
            callLog += "clearPreload"
            currentSnapshot = currentSnapshot.copy(
                preloadReady = false,
                preloadFailed = false,
                preloadError = null,
            )
        }

        override fun prepareCrossfade(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            normalizationGainDb: Float,
            startPositionSec: Float,
        ) {
            prepareCrossfadeCalls += PreloadCall(url, userAgent, expectFlac, normalizationGainDb, startPositionSec)
            currentSnapshot = currentSnapshot.copy(
                preloadReady = false,
                preloadFailed = false,
                preloadError = null,
            )
        }

        override fun commitCrossfadeIfReady(newGenId: Long): Boolean {
            commitCrossfadeCount++
            callLog += "commitCrossfadeIfReady"
            if (!commitCrossfadeSucceeds || !currentSnapshot.preloadReady) return false
            currentSnapshot = currentSnapshot.copy(
                status = PlaybackStatus.Playing,
                buffering = false,
                hasAudibleOutput = true,
                outgoingActive = true,
                preloadReady = false,
                activeGenId = newGenId,
                positionMs = (prepareCrossfadeCalls.lastOrNull()?.startPositionSec?.times(1000f))?.toLong() ?: 0L,
                durationMs = if (currentSnapshot.preloadDurationMs > 0L) currentSnapshot.preloadDurationMs else 200_000L,
                audioCodec = currentSnapshot.preloadCodec.ifBlank { currentSnapshot.audioCodec },
                errorMessage = null,
            )
            exactPosMsValue = currentSnapshot.positionMs
            return true
        }

        override fun finishCrossfade() {
            finishCrossfadeCount++
            callLog += "finishCrossfade"
            currentSnapshot = currentSnapshot.copy(outgoingActive = false)
        }

        override fun prepareSyncDeckB(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            normalizationGainDb: Float,
            cueInSec: Float,
        ) {
            prepareSyncCalls += PrepareSyncCall(url, userAgent, expectFlac, normalizationGainDb, cueInSec)
        }

        override fun startSyncDeckB(): Boolean {
            startSyncDeckBCount++
            callLog += "startSyncDeckB"
            if (startSyncDeckBSucceeds) {
                currentSnapshot = currentSnapshot.copy(outgoingActive = true, hasAudibleOutput = true)
            }
            return startSyncDeckBSucceeds
        }

        override fun completeSyncTransition(newGenId: Long): Boolean {
            completeSyncCount++
            if (!completeSyncSucceeds) return false
            currentSnapshot = currentSnapshot.copy(
                activeGenId = newGenId,
                outgoingActive = false,
                status = PlaybackStatus.Playing,
                hasAudibleOutput = true,
                durationMs = 240_000L,
            )
            return true
        }

        override fun cancelSyncTransition(keepIncoming: Boolean, genId: Long) {
            cancelSyncCalls += keepIncoming to genId
            currentSnapshot = currentSnapshot.copy(
                outgoingActive = false,
                activeGenId = genId,
            )
        }

        override fun play() {
            playCount++
            currentSnapshot = currentSnapshot.copy(
                status = PlaybackStatus.Playing,
                hasAudibleOutput = true,
            )
        }

        override fun pause() {
            pauseCount++
            currentSnapshot = currentSnapshot.copy(
                status = PlaybackStatus.Paused,
                hasAudibleOutput = false,
            )
        }

        override fun stop() {
            stopCount++
            currentSnapshot = NativeEngineSnapshot(
                status = PlaybackStatus.Idle,
                hasAudibleOutput = false,
            )
            exactPosMsValue = 0L
        }

        override fun seekTo(positionSec: Float) {
            seekCalls += positionSec
            val posMs = (positionSec * 1000f).toLong()
            currentSnapshot = currentSnapshot.copy(positionMs = posMs)
            exactPosMsValue = posMs
        }

        override fun setVolume(volume: Float) {
            lastVolume = volume
        }

        override fun setMuted(muted: Boolean) {
            lastMuted = muted
        }

        override fun setDuckGain(duckGain: Float) {
            lastDuckGain = duckGain
        }

        override fun setNormalizeVolume(enabled: Boolean) {
            lastNormalizeVolume = enabled
        }

        override fun setTrackNormalizationGainDb(gainDb: Float) {
            lastTrackNormDb = gainDb
        }

        override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
            lastPlaybackRate = rate to preservePitch
            currentSnapshot = currentSnapshot.copy(playbackRate = rate)
        }

        override fun setEqualizer(settings: AudioEqSettings) {
            lastEqualizer = settings
        }

        override fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?) {
            dspFrames[role] = frame
            dspFrameHistory += role to frame
            callLog += "setDeckDspFrame:${role.name}:${frame?.volume}"
        }

        override fun setPairHeadroom(headroomLinear: Float) {
            headroomHistory += headroomLinear
        }

        override fun setBassTapEnabled(enabled: Boolean) {
            bassTapEnabledHistory += enabled
        }

        override fun getSnapshot(): NativeEngineSnapshot {
            currentSnapshotPollCount++
            return currentSnapshot
        }

        override fun exactPositionMs(): Long = exactPosMsValue

        override fun drainBassSamples(maxCount: Int): List<NativeBassSample> {
            val out = mutableListOf<NativeBassSample>()
            while (out.size < maxCount && bassSamplesQueue.isNotEmpty()) {
                out += bassSamplesQueue.removeFirst()
            }
            return out
        }

        override fun estimatedOutputLatencyMs(): Long = outputLatencyMsValue

        override fun ensureOutputStarted() {
            ensureOutputStartedCount++
        }

        override fun allowOutputIdleSleep() {
            allowOutputIdleSleepCount++
        }

        override fun release() {
            releaseCount++
        }
    }

    private fun TestScope.createPlayer(
        backend: FakeNativeAudioBackend = FakeNativeAudioBackend(),
        hook: NativeAudioLifecycleHook = NativeAudioLifecycleHook.NoOp,
        clockMs: () -> Long = { testScheduler.currentTime },
    ): Pair<NativeAudioPlayer, FakeNativeAudioBackend> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val player = NativeAudioPlayer(
            backend = backend,
            lifecycleHook = hook,
            dispatcher = dispatcher,
            clockMs = clockMs,
        )
        return player to backend
    }

    @Test
    fun synchronousPlaybackInstanceIdPublishedOnAllTransitions() = runTest {
        val (player, backend) = createPlayer()
        try {
            assertEquals(0L, player.state.value.playbackInstanceId)

            // 1. load() updates playbackInstanceId synchronously before returning
            player.load("https://example.com/a.mp3", userAgent = "UA", autoPlay = true)
            val loadId = player.state.value.playbackInstanceId
            assertTrue(loadId > 0L)
            assertEquals(loadId, backend.loadCalls.single().genId)
            advanceTimeBy(60L)
            runCurrent()

            // 2. crossfadeTo() updates playbackInstanceId synchronously before returning
            player.crossfadeTo("https://example.com/b.mp3", durationSec = 2f, djMode = false)
            val crossfadeId = player.state.value.playbackInstanceId
            assertTrue(crossfadeId > loadId)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertTrue(player.state.value.buffering)

            // 3. completeSyncTransition() updates playbackInstanceId synchronously
            player.prepareSyncDeckB("https://example.com/c.mp3", cueInSec = 1f)
            player.startSyncDeckB()
            player.completeSyncTransition()
            val syncCompleteId = player.state.value.playbackInstanceId
            assertTrue(syncCompleteId > crossfadeId)

            // 4. cancelSyncTransition(keepIncoming = true) updates playbackInstanceId synchronously
            player.cancelSyncTransition(keepIncoming = true)
            val syncKeepId = player.state.value.playbackInstanceId
            assertTrue(syncKeepId > syncCompleteId)

            // 5. stop() updates playbackInstanceId synchronously and resets to Idle
            player.stop()
            val stopId = player.state.value.playbackInstanceId
            assertTrue(stopId > syncKeepId)
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
        } finally {
            player.release()
        }
    }

    @Test
    fun loadForwardsStartPositionNormalizationAndRetireFadeOut() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load(
                url = "https://example.com/track.flac",
                userAgent = "YaWave/1.0",
                autoPlay = true,
                expectFlac = true,
                normalizationGainDb = -3.5f,
                startPositionSec = 12.25f,
            )

            val call = backend.loadCalls.single()
            assertEquals("https://example.com/track.flac", call.url)
            assertEquals("YaWave/1.0", call.userAgent)
            assertTrue(call.autoPlay)
            assertTrue(call.expectFlac)
            assertEquals(-3.5f, call.normalizationGainDb)
            assertEquals(12.25f, call.startPositionSec)
            assertEquals(150f, call.retireFadeOutMs)
            assertEquals(1, backend.ensureOutputStartedCount)
            assertEquals(12.25f, player.state.value.positionSec)
        } finally {
            player.release()
        }
    }

    @Test
    fun expectFlacPassesThroughActualNonFlacAudioCodec() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load(
                url = "https://example.com/stream",
                autoPlay = true,
                expectFlac = true,
            )
            backend.currentSnapshot = backend.currentSnapshot.copy(
                status = PlaybackStatus.Playing,
                audioCodec = "AAC",
                durationMs = 210_000L,
            )
            advanceTimeBy(60L)
            runCurrent()

            assertEquals("AAC", player.state.value.audioCodec)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertEquals(210f, player.state.value.durationSec)
        } finally {
            player.release()
        }
    }

    @Test
    fun standardCrossfadeBuffersAdvancesFreezesOnPauseAndCompletes() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/out.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()
            assertEquals(PlaybackStatus.Playing, player.state.value.status)

            // Start 1s equal-power crossfade with cueIn = 5s
            player.crossfadeTo(
                url = "https://example.com/in.mp3",
                expectFlac = false,
                durationSec = 1.0f,
                djMode = false,
                djSettings = DjMixSettings(),
                seekToSec = 5.0f,
            )
            val incomingGenId = player.state.value.playbackInstanceId

            // While incoming is still buffering, position stays anchored to cueInSec (5s)
            backend.currentSnapshot = backend.currentSnapshot.copy(positionMs = 95_000L, preloadReady = false)
            advanceTimeBy(32L)
            runCurrent()
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertTrue(player.state.value.buffering)
            assertEquals(5.0f, player.state.value.positionSec)
            assertEquals(5_000L, player.exactPositionMs())
            assertEquals(0, backend.commitCrossfadeCount)

            // Mark incoming ready -> next tick commits crossfade at t=0
            backend.currentSnapshot = backend.currentSnapshot.copy(
                preloadReady = true,
                preloadCodec = "MP3",
                preloadDurationMs = 240_000L,
            )
            advanceTimeBy(16L)
            runCurrent()
            assertEquals(1, backend.commitCrossfadeCount)
            assertFalse(player.state.value.buffering)
            assertEquals(240f, player.state.value.durationSec)
            assertEquals("MP3", player.state.value.audioCodec)
            assertEquals(incomingGenId, player.state.value.playbackInstanceId)

            // Advance 400ms (~40% progress)
            advanceTimeBy(400L)
            runCurrent()
            val midOut = assertNotNull(backend.dspFrames[NativeDeckRole.Outgoing])
            val midIn = assertNotNull(backend.dspFrames[NativeDeckRole.Active])
            assertTrue(midOut.volume in 0.5f..0.95f, "Expected outgoing volume mid-fade, got ${midOut.volume}")
            assertTrue(midIn.volume in 0.35f..0.85f, "Expected incoming volume mid-fade, got ${midIn.volume}")
            assertEquals(0, backend.finishCrossfadeCount)

            // Pause must FREEZE the crossfade envelope even after waiting > durationSec
            player.pause()
            advanceTimeBy(2_000L)
            runCurrent()
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            assertEquals(0, backend.finishCrossfadeCount)

            // Resume -> remaining ~600ms completes the crossfade
            player.play()
            advanceTimeBy(200L)
            runCurrent()
            assertEquals(0, backend.finishCrossfadeCount, "Crossfade should still be in progress right after resume")

            advanceTimeBy(500L)
            runCurrent()
            assertEquals(1, backend.finishCrossfadeCount)
            assertNull(backend.dspFrames[NativeDeckRole.Active])
            assertNull(backend.dspFrames[NativeDeckRole.Outgoing])
            assertEquals(1f, backend.headroomHistory.last())
            assertEquals(1f to true, backend.lastPlaybackRate)
        } finally {
            player.release()
        }
    }

    @Test
    fun djMixV2CrossfadeAppliesEvaluatorFramesAndHonorsNormalizeVolumeTrim() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.setNormalizeVolume(true)
            val djSettings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                transitionStyle = DjTransitionStyle.HybridClub,
                autoGainMatch = true,
                tempoSyncMode = DjTempoSyncMode.RampBack,
            )
            player.setDjSettings(djSettings, enabled = true)

            player.load("https://example.com/out.flac", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()

            player.crossfadeTo(
                url = "https://example.com/in.flac",
                expectFlac = true,
                durationSec = 1.0f,
                djMode = true,
                djSettings = djSettings,
                seekToSec = 2.0f,
                outgoingBpm = 128f,
                incomingBpm = 124f,
                incomingGainTrim = 1.5f, // Must be overridden to 1.0f because normalizeVolume == true
                normalizationGainDb = -2.0f,
            )

            assertEquals(-2.0f, backend.prepareCrossfadeCalls.single().normalizationGainDb)
            backend.currentSnapshot = backend.currentSnapshot.copy(
                preloadReady = true,
                preloadCodec = "FLAC",
                preloadDurationMs = 190_000L,
            )
            advanceTimeBy(16L)
            runCurrent()
            advanceTimeBy(250L)
            runCurrent()

            val inFrame = assertNotNull(backend.dspFrames[NativeDeckRole.Active])
            val outFrame = assertNotNull(backend.dspFrames[NativeDeckRole.Outgoing])
            // Tempo sync should adjust incoming playback rate toward 128/124 > 1.0
            assertTrue(inFrame.playbackRate > 1.005f, "Expected tempo-synced rate > 1.0, got ${inFrame.playbackRate}")
            // Because normalizeVolume=true, incoming volume should not exceed 1.0 (no 1.5x trim boost)
            assertTrue(inFrame.volume <= 1.01f, "Expected unity gain trim under normalizeVolume, got ${inFrame.volume}")
            assertTrue(outFrame.volume in 0f..1f)
            assertTrue(DjTelemetryBus.isTransitionActive)

            // Finish transition
            advanceTimeBy(900L)
            runCurrent()
            assertEquals(1, backend.finishCrossfadeCount)
            assertFalse(DjTelemetryBus.isTransitionActive)
            assertNull(backend.dspFrames[NativeDeckRole.Active])
            assertNull(backend.dspFrames[NativeDeckRole.Outgoing])
        } finally {
            player.release()
        }
    }

    @Test
    fun crossfadeFailedIncomingAbortsCleanlyAndKeepsOutgoingPlaying() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/out.mp3", autoPlay = true)
            val outgoingGenId = player.state.value.playbackInstanceId
            advanceTimeBy(60L)
            runCurrent()

            player.crossfadeTo("https://example.com/missing.mp3", durationSec = 2f, djMode = true)
            val incomingGenId = player.state.value.playbackInstanceId
            assertNotEquals(outgoingGenId, incomingGenId)

            backend.currentSnapshot = backend.currentSnapshot.copy(
                status = PlaybackStatus.Playing,
                hasAudibleOutput = true,
                preloadFailed = true,
                preloadError = "HTTP 404",
            )
            advanceTimeBy(32L)
            runCurrent()

            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertEquals("HTTP 404", player.state.value.error)
            assertEquals(incomingGenId, player.state.value.playbackInstanceId)
            assertFalse(player.state.value.buffering)
            assertEquals(1, backend.clearPreloadCount)
            assertNull(backend.dspFrames[NativeDeckRole.Active])
            assertNull(backend.dspFrames[NativeDeckRole.Outgoing])
            assertEquals(1f, backend.headroomHistory.last())
            assertEquals(0, backend.stopCount)

            // Subsequent snapshots from the still-playing outgoing deck (activeGenId == outgoingGenId)
            // must continue propagating with playbackInstanceId pinned to incomingGenId.
            backend.currentSnapshot = backend.currentSnapshot.copy(
                status = PlaybackStatus.Ended,
                hasAudibleOutput = false,
                positionMs = 180_000L,
                preloadFailed = false,
                preloadError = null,
            )
            advanceTimeBy(60L)
            runCurrent()
            assertEquals(PlaybackStatus.Ended, player.state.value.status)
            assertEquals(incomingGenId, player.state.value.playbackInstanceId)
        } finally {
            player.release()
        }
    }

    @Test
    fun syncDualDeckMapsOutgoingToActiveIncomingToOutgoingAndCompletesOrCancels() = runTest {
        val (player, backend) = createPlayer()
        try {
            assertTrue(player.supportsSyncDualDeck)
            player.load("https://example.com/deckA.mp3", userAgent = "SyncUA", autoPlay = true)
            val initialGen = player.state.value.playbackInstanceId
            advanceTimeBy(60L)
            runCurrent()

            player.prepareSyncDeckB(
                url = "https://example.com/deckB.mp3",
                cueInSec = 4.5f,
                expectFlac = true,
                normalizationGainDb = -1.5f,
            )
            val prep = backend.prepareSyncCalls.single()
            assertEquals("https://example.com/deckB.mp3", prep.url)
            assertEquals("SyncUA", prep.userAgent)
            assertTrue(prep.expectFlac)
            assertEquals(-1.5f, prep.normalizationGainDb)
            assertEquals(4.5f, prep.cueInSec)

            val beforeEnsure = backend.ensureOutputStartedCount
            player.startSyncDeckB()
            assertEquals(beforeEnsure + 1, backend.ensureOutputStartedCount)
            assertEquals(1, backend.startSyncDeckBCount)

            val pair = DjMixEvaluator.evaluate(DjMixSettings(engineVersion = DjEngineVersion.V1), progress = 0.5f)
            player.applySyncTransitionFrame(
                outgoing = pair.outgoing,
                incoming = pair.incoming,
                outgoingRateMultiplier = 1.01f,
                incomingRateMultiplier = 0.99f,
                incomingGainTrim = 0.8f,
            )

            // Deck A (outgoing) -> NativeDeckRole.Active; Deck B (incoming) -> NativeDeckRole.Outgoing
            val activeFrame = assertNotNull(backend.dspFrames[NativeDeckRole.Active])
            val outgoingFrame = assertNotNull(backend.dspFrames[NativeDeckRole.Outgoing])
            assertEquals(1.01f, activeFrame.playbackRate)
            assertEquals(pair.outgoing.lowGain, activeFrame.lowGain)
            assertEquals(0.99f, outgoingFrame.playbackRate)
            assertEquals(pair.incoming.volume * 0.8f, outgoingFrame.volume, 1e-4f)
            val expectedHeadroom = crossfadePairHeadroom(
                pair.outgoing.weightedScalarGain(),
                pair.incoming.weightedScalarGain() * 0.8f,
            )
            assertEquals(expectedHeadroom, backend.headroomHistory.last(), 1e-4f)

            // Complete sync transition
            player.completeSyncTransition()
            val completedGen = player.state.value.playbackInstanceId
            assertTrue(completedGen > initialGen)
            assertEquals(1, backend.completeSyncCount)
            assertNull(backend.dspFrames[NativeDeckRole.Active])
            assertNull(backend.dspFrames[NativeDeckRole.Outgoing])
            assertEquals(1f, backend.headroomHistory.last())

            // Cancel sync transition (keepIncoming = false keeps genId)
            player.cancelSyncTransition(keepIncoming = false)
            assertEquals(completedGen, player.state.value.playbackInstanceId)
            assertEquals(false to completedGen, backend.cancelSyncCalls.last())

            // Cancel sync transition (keepIncoming = true bumps genId)
            player.cancelSyncTransition(keepIncoming = true)
            assertTrue(player.state.value.playbackInstanceId > completedGen)
            assertEquals(true to player.state.value.playbackInstanceId, backend.cancelSyncCalls.last())
        } finally {
            player.release()
        }
    }

    @Test
    fun bassSamplesFeedBassMeterBusWhenCaptureActive() = runTest {
        val (player, backend) = createPlayer()
        try {
            BassMeterBus.captureEnabled = true
            BassMeterBus.uiVisible = true

            player.load("https://example.com/beat.mp3", autoPlay = true)
            // Enqueue several bass pulses to prime and trigger adaptive z-score
            repeat(6) { idx ->
                val amp = if (idx % 2 == 0) 0.05f else 0.45f
                backend.bassSamplesQueue.addLast(NativeBassSample(rmsLow = amp, rmsMid = amp * 0.4f, dtSec = 0.023f))
            }

            advanceTimeBy(100L)
            runCurrent()

            assertTrue(backend.bassTapEnabledHistory.lastOrNull() == true)
            assertTrue(backend.bassSamplesQueue.isEmpty(), "Expected bass samples to be drained")
            assertTrue(BassMeterBus.hasLivePcmTap)
            assertTrue(BassMeterBus.targetEnergy > 0f)
            assertTrue(DjTelemetryBus.recentRms > 0f)

            // Disabling capture should turn off bass tap on next poll
            BassMeterBus.captureEnabled = false
            advanceTimeBy(100L)
            runCurrent()
            assertEquals(false, backend.bassTapEnabledHistory.last())
        } finally {
            player.release()
        }
    }

    @Test
    fun idleBatterySleepTriggersAfter250msAndWakesOnPlay() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/song.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()
            assertEquals(0, backend.allowOutputIdleSleepCount)

            player.pause()
            advanceTimeBy(200L)
            runCurrent()
            assertEquals(0, backend.allowOutputIdleSleepCount, "Should not sleep before 250ms idle threshold")

            advanceTimeBy(150L)
            runCurrent()
            assertEquals(1, backend.allowOutputIdleSleepCount, "Should enter idle sleep after >= 250ms")

            // Poll loop should now be suspended (no further polls while sleeping)
            val pollsAtSleep = backend.currentSnapshotPollCount
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(pollsAtSleep, backend.currentSnapshotPollCount, "Poll loop must stay suspended while sleeping")

            // play() wakes output and resumes polling
            val ensureBeforePlay = backend.ensureOutputStartedCount
            player.play()
            assertEquals(ensureBeforePlay + 1, backend.ensureOutputStartedCount)
            advanceTimeBy(100L)
            runCurrent()
            assertTrue(backend.currentSnapshotPollCount > pollsAtSleep)
        } finally {
            player.release()
        }
    }

    @Test
    fun lifecycleHookDenialStoresPendingStartAndDuckGainForwards() = runTest {
        var allowStart = false
        val stateChanges = mutableListOf<Triple<Boolean, Boolean, PlaybackStatus>>()
        var releasedCalled = false
        val hook = object : NativeAudioLifecycleHook {
            override fun onWillStartPlayback(): Boolean = allowStart
            override fun onPlaybackStateChanged(isPlaying: Boolean, isAudible: Boolean, status: PlaybackStatus) {
                stateChanges += Triple(isPlaying, isAudible, status)
            }
            override fun onReleased() {
                releasedCalled = true
            }
        }
        val (player, backend) = createPlayer(hook = hook)
        try {
            // Focus denied on load(autoPlay = true) -> stays Paused, output NOT started
            player.load("https://example.com/focus.mp3", autoPlay = true)
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            assertFalse(backend.loadCalls.single().autoPlay)
            assertEquals(0, backend.ensureOutputStartedCount)
            assertFalse(player.isPlayingOrLoading())

            // Direct play() while still denied -> remains Paused
            player.play()
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            assertEquals(0, backend.playCount)

            // Focus granted -> resumeFromSystemEvent() fulfills pending start!
            allowStart = true
            player.resumeFromSystemEvent()
            assertEquals(1, backend.ensureOutputStartedCount)
            assertEquals(1, backend.playCount)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertTrue(player.isPlayingOrLoading())

            // System interruption pause & resume
            player.pauseForSystemEvent()
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            player.resumeFromSystemEvent()
            assertEquals(PlaybackStatus.Playing, player.state.value.status)

            // Duck gain forwarding (clamped 0..1)
            player.setDuckGain(0.25f)
            assertEquals(0.25f, backend.lastDuckGain)
            player.setDuckGain(2.5f)
            assertEquals(1.0f, backend.lastDuckGain)

            assertTrue(stateChanges.isNotEmpty())
        } finally {
            player.release()
        }
        assertTrue(releasedCalled)
    }

    @Test
    fun controlsAndDspParametersForwardCleanlyToBackend() = runTest {
        val (player, backend) = createPlayer()
        try {
            assertTrue(player.supportsPlaybackRateControl)
            assertEquals(42L, player.estimatedOutputLatencyMs())

            val eq = AudioEqSettings(
                enabled = true,
                presetIndex = 2,
                preamp = 1.25f,
                gains = listOf(2f, 1f, 0f, -1f, -2f, 0f, 1f, 2f, 3f, 4f),
            )
            player.setEqualizer(eq)
            assertEquals(eq.normalized(), backend.lastEqualizer)

            player.setVolume(0.75f)
            assertEquals(0.75f, backend.lastVolume)

            player.setMuted(true)
            assertEquals(true, backend.lastMuted)

            player.setNormalizeVolume(true)
            assertEquals(true, backend.lastNormalizeVolume)

            player.setTrackNormalizationGainDb(-4.2f)
            assertEquals(-4.2f, backend.lastTrackNormDb)

            player.setPlaybackRate(1.05f, preservePitch = false)
            assertEquals(1.05f to false, backend.lastPlaybackRate)
            assertEquals(1.05f, player.state.value.playbackRate)

            player.preloadNext(
                url = "https://example.com/next.flac",
                userAgent = "UA",
                expectFlac = true,
                normalizationGainDb = -1.2f,
            )
            val pre = backend.preloadCalls.single()
            assertEquals("https://example.com/next.flac", pre.url)
            assertTrue(pre.expectFlac)
            assertEquals(-1.2f, pre.normalizationGainDb)

            player.clearPreload()
            assertEquals(1, backend.clearPreloadCount)

            player.load("https://example.com/seek.mp3", autoPlay = true)
            player.seekTo(33.5f)
            assertEquals(33.5f, backend.seekCalls.single())
            assertEquals(33_500L, player.exactPositionMs())

            player.stop()
            assertEquals(0L, player.exactPositionMs())
        } finally {
            player.release()
        }
        assertEquals(1, backend.releaseCount)
        // Idempotent release
        player.release()
        assertEquals(1, backend.releaseCount)
    }

    @Test
    fun pauseDuringCrossfadePreloadDefersCommitUntilPlay() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/out.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()

            player.crossfadeTo("https://example.com/in.mp3", durationSec = 2.0f, djMode = false)
            player.pause()
            assertEquals(PlaybackStatus.Paused, player.state.value.status)

            // Incoming becomes ready while userPaused == true -> must NOT commit crossfade
            backend.currentSnapshot = backend.currentSnapshot.copy(
                preloadReady = true,
                preloadCodec = "MP3",
                preloadDurationMs = 210_000L,
            )
            advanceTimeBy(500L)
            runCurrent()
            assertEquals(0, backend.commitCrossfadeCount)
            assertEquals(PlaybackStatus.Paused, player.state.value.status)

            // Resuming via play() commits the crossfade
            player.play()
            advanceTimeBy(32L)
            runCurrent()
            assertEquals(1, backend.commitCrossfadeCount)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
        } finally {
            player.release()
        }
    }

    @Test
    fun crossfadeAndSyncDualDeckStageSilentPreloadFrameBeforeStart() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/out.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()

            backend.callLog.clear()
            player.crossfadeTo("https://example.com/in.mp3", durationSec = 1.0f, djMode = false)
            backend.currentSnapshot = backend.currentSnapshot.copy(
                preloadReady = true,
                preloadCodec = "MP3",
                preloadDurationMs = 200_000L,
            )
            advanceTimeBy(16L)
            runCurrent()

            val preloadStageIdx = backend.callLog.indexOf("setDeckDspFrame:Preload:0.0")
            val commitIdx = backend.callLog.indexOf("commitCrossfadeIfReady")
            assertTrue(preloadStageIdx >= 0, "Expected Preload t=0 silent frame before commit, log=${backend.callLog}")
            assertTrue(commitIdx > preloadStageIdx, "Expected Preload frame staged BEFORE commitCrossfadeIfReady, log=${backend.callLog}")

            // Sync Dual-Deck start must also stage a silent Preload frame before startSyncDeckB()
            backend.callLog.clear()
            player.prepareSyncDeckB("https://example.com/syncB.mp3", cueInSec = 2.0f)
            player.startSyncDeckB()

            val syncPreloadIdx = backend.callLog.indexOf("setDeckDspFrame:Preload:0.0")
            val syncStartIdx = backend.callLog.indexOf("startSyncDeckB")
            assertTrue(syncPreloadIdx >= 0, "Expected Preload t=0 silent frame before startSyncDeckB, log=${backend.callLog}")
            assertTrue(syncStartIdx > syncPreloadIdx, "Expected Preload frame staged BEFORE startSyncDeckB, log=${backend.callLog}")
        } finally {
            player.release()
        }
    }

    @Test
    fun overlappingCrossfadeToCleanlyFinishesPreviousSession() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/a.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()

            // Start crossfade A -> B and commit it
            player.crossfadeTo("https://example.com/b.mp3", durationSec = 2.0f, djMode = false)
            val genB = player.state.value.playbackInstanceId
            backend.currentSnapshot = backend.currentSnapshot.copy(
                preloadReady = true,
                preloadCodec = "MP3",
                preloadDurationMs = 200_000L,
            )
            advanceTimeBy(16L)
            runCurrent()
            assertEquals(1, backend.commitCrossfadeCount)
            assertEquals(0, backend.finishCrossfadeCount)

            // Overlapping crossfadeTo(C) while B crossfade is committed -> finishes previous crossfade
            player.crossfadeTo("https://example.com/c.mp3", durationSec = 2.0f, djMode = false)
            val genC = player.state.value.playbackInstanceId
            assertTrue(genC > genB)
            assertEquals(1, backend.finishCrossfadeCount)

            // Overlapping crossfadeTo(D) while C is still preloading -> clears previous preload
            player.crossfadeTo("https://example.com/d.mp3", durationSec = 2.0f, djMode = false)
            val genD = player.state.value.playbackInstanceId
            assertTrue(genD > genC)
            assertEquals(1, backend.clearPreloadCount)
        } finally {
            player.release()
        }
    }

    @Test
    fun playAfterEndedTransitionsOutOfEndedImmediately() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/track.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()

            backend.currentSnapshot = backend.currentSnapshot.copy(
                status = PlaybackStatus.Ended,
                hasAudibleOutput = false,
                buffering = false,
            )
            advanceTimeBy(60L)
            runCurrent()
            assertEquals(PlaybackStatus.Ended, player.state.value.status)

            player.play()
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertFalse(player.state.value.buffering)
            assertEquals(1, backend.playCount)
        } finally {
            player.release()
        }
    }

    @Test
    fun preloadNextDuringUncommittedCrossfadeIsDeferredUntilCommit() = runTest {
        val (player, backend) = createPlayer()
        try {
            player.load("https://example.com/track1.mp3", autoPlay = true)
            advanceTimeBy(60L)
            runCurrent()

            // Start crossfade to track 2 (uncommitted while buffering)
            player.crossfadeTo("https://example.com/track2.mp3", durationSec = 2.0f, djMode = false)
            assertEquals(1, backend.prepareCrossfadeCalls.size)
            assertEquals("https://example.com/track2.mp3", backend.prepareCrossfadeCalls.single().url)

            // AppStore immediately schedules preloadNext(track 3) after seeing Playing state!
            player.preloadNext(
                url = "https://example.com/track3.mp3",
                userAgent = "UA",
                expectFlac = false,
                normalizationGainDb = -2.0f,
            )
            // Must NOT clobber track 2 in backend's preload slot before crossfade commits!
            assertTrue(backend.preloadCalls.isEmpty())

            // AppStore clearPreload() while crossfade is uncommitted must also NOT clear track 2
            player.clearPreload()
            assertEquals(0, backend.clearPreloadCount)

            // Re-queue track 3 preload while still uncommitted
            player.preloadNext(
                url = "https://example.com/track3.mp3",
                userAgent = "UA",
                expectFlac = false,
                normalizationGainDb = -2.0f,
            )
            assertTrue(backend.preloadCalls.isEmpty())

            // Now track 2 finishes loading -> crossfade commits track 2 and ONLY THEN flushes track 3!
            backend.currentSnapshot = backend.currentSnapshot.copy(
                preloadReady = true,
                preloadCodec = "mp3",
                preloadDurationMs = 180_000L,
            )
            advanceTimeBy(16L)
            runCurrent()

            assertEquals(1, backend.commitCrossfadeCount)
            assertEquals(1, backend.preloadCalls.size)
            assertEquals("https://example.com/track3.mp3", backend.preloadCalls.single().url)
        } finally {
            player.release()
        }
    }

    @Test
    fun backgroundPollIntervalThrottlesTo250msAndTightensNearTrackEnd() = runTest {
        val (player, backend) = createPlayer()
        try {
            BassMeterBus.uiVisible = false
            player.load("https://example.com/bg.mp3", autoPlay = true)
            backend.currentSnapshot = backend.currentSnapshot.copy(
                status = PlaybackStatus.Playing,
                hasAudibleOutput = true,
                positionMs = 30_000L,
                durationMs = 180_000L,
            )
            // Initial tick observes 30s / 180s
            advanceTimeBy(10L)
            runCurrent()

            val pollsMidStart = backend.currentSnapshotPollCount
            advanceTimeBy(500L)
            runCurrent()
            val midDelta = backend.currentSnapshotPollCount - pollsMidStart
            assertTrue(
                midDelta in 1..3,
                "Expected ~2 polls in 500ms at 250ms background interval, got $midDelta",
            )

            // Move within the 2s end-of-track guard window -> should tighten to 50ms
            backend.currentSnapshot = backend.currentSnapshot.copy(positionMs = 179_000L)
            advanceTimeBy(250L)
            runCurrent()
            val pollsNearEndStart = backend.currentSnapshotPollCount
            advanceTimeBy(250L)
            runCurrent()
            val nearEndDelta = backend.currentSnapshotPollCount - pollsNearEndStart
            assertTrue(
                nearEndDelta >= 4,
                "Expected >=4 polls in 250ms at 50ms near-end interval, got $nearEndDelta",
            )
        } finally {
            BassMeterBus.uiVisible = true
            player.release()
        }
    }

    @Test
    fun backgroundBassTapGatingDisablesMidTrackAndEnablesInDjWindowOrCrossfade() = runTest {
        val (player, backend) = createPlayer()
        try {
            BassMeterBus.captureEnabled = true
            BassMeterBus.uiVisible = false
            player.setDjSettings(DjMixSettings(durationSec = 10f, earlyOutroOffsetSec = 2f), enabled = true)

            player.load("https://example.com/dj-bg.mp3", autoPlay = true)
            backend.currentSnapshot = backend.currentSnapshot.copy(
                status = PlaybackStatus.Playing,
                hasAudibleOutput = true,
                positionMs = 30_000L,
                durationMs = 180_000L,
            )
            advanceTimeBy(300L)
            runCurrent()
            assertFalse(
                backend.bassTapEnabledHistory.lastOrNull() == true,
                "BassTap should stay disabled mid-track while UI is backgrounded",
            )

            // Enter DJ telemetry window (duration 10s + outro 2s + 10s lead = 22s before end -> 160s/180s) -> BassTap enables
            backend.currentSnapshot = backend.currentSnapshot.copy(positionMs = 160_000L)
            advanceTimeBy(600L)
            runCurrent()
            assertEquals(true, backend.bassTapEnabledHistory.lastOrNull())

            // Seek back to mid-track -> BassTap disables again
            backend.currentSnapshot = backend.currentSnapshot.copy(positionMs = 30_000L)
            advanceTimeBy(600L)
            runCurrent()
            assertEquals(false, backend.bassTapEnabledHistory.lastOrNull())

            // Starting a crossfade enables BassTap even in background
            player.crossfadeTo("https://example.com/dj-next.mp3", durationSec = 2.0f, djMode = true)
            assertEquals(true, backend.bassTapEnabledHistory.lastOrNull())
        } finally {
            BassMeterBus.captureEnabled = false
            BassMeterBus.uiVisible = true
            player.release()
        }
    }
}
