package com.yawave.app.audio

import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val nativeAudioClockEpoch = TimeSource.Monotonic.markNow()

private fun defaultNativeAudioClockMs(): Long =
    nativeAudioClockEpoch.elapsedNow().inWholeMilliseconds

/**
 * Unified cross-platform audio player orchestrator backed by [NativeAudioBackend].
 *
 * Manages synchronous `playbackInstanceId` publication, equal-power & DJ Mix V1/V2
 * crossfade envelopes, [BassMeter]/[BassMeterBus]
 * telemetry draining, platform audio lifecycle hooks, and idle battery sleep.
 */
@OptIn(ExperimentalAtomicApi::class)
class NativeAudioPlayer(
    private val backend: NativeAudioBackend,
    private val lifecycleHook: NativeAudioLifecycleHook = NativeAudioLifecycleHook.NoOp,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMs: () -> Long = ::defaultNativeAudioClockMs,
) : AudioPlayer {

    override val supportsPlaybackRateControl: Boolean = true

    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    private val genIdCounter = AtomicLong(0L)
    private val currentGenId = AtomicLong(0L)
    private val fallbackBackendGenId = AtomicLong(0L)

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var userPaused: Boolean = true

    @Volatile
    private var pendingStartOnResume: Boolean = false

    @Volatile
    private var wasPlayingBeforeSystemEvent: Boolean = false

    @Volatile
    private var normalizeVolumeEnabled: Boolean = false

    @Volatile
    private var djSettings: DjMixSettings = DjMixSettings()

    @Volatile
    private var djEnabled: Boolean = false

    @Volatile
    private var basePlaybackRate: Float = 1f

    @Volatile
    private var basePreservePitch: Boolean = true

    @Volatile
    private var lastUserAgent: String = ""

    @Volatile
    private var crossfadeSession: CrossfadeSession? = null

    @Volatile
    private var deferredPreload: PendingPreload? = null

    private data class PendingPreload(
        val url: String,
        val userAgent: String,
        val expectFlac: Boolean,
        val normalizationGainDb: Float,
        val startPositionSec: Float,
    )

    @Volatile
    private var lastBassTapEnabled: Boolean = false

    @Volatile
    private var lastPositionMs: Long = 0L

    @Volatile
    private var lastDurationMs: Long = 0L

    private val pollStarted = AtomicBoolean(false)

    private val stateLock = SyncReLock()
    private val pollLock = SyncReLock()

    private val bassMeter = BassMeter()

    private var idleSinceMs: Long = -1L
    private var outputSleeping: Boolean = false
    private var outputGeneration: Long = 0L

    private data class LifecycleNotification(
        val isPlaying: Boolean,
        val isAudible: Boolean,
        val status: PlaybackStatus,
    )

    private data class PollHeader(
        val expectedGen: Long,
        val expectedOutputGen: Long,
        val session: CrossfadeSession?,
        val tapEnabled: Boolean,
    )

    private data class PollTickResult(
        val shouldSleep: Boolean,
        val notification: LifecycleNotification? = null,
    )

    @Volatile
    private var lastNotifiedPlaying: Boolean = false

    @Volatile
    private var lastNotifiedAudible: Boolean = false

    @Volatile
    private var lastNotifiedStatus: PlaybackStatus = PlaybackStatus.Idle

    private class CrossfadeSession(
        val genId: Long,
        val outgoingGenId: Long,
        val incomingUrl: String,
        val incomingUserAgent: String,
        val incomingExpectFlac: Boolean,
        val incomingNormalizationGainDb: Float,
        val durationMs: Long,
        val cueInSec: Float,
        val djMode: Boolean,
        val djSettings: DjMixSettings,
        val outgoingBpm: Float?,
        val incomingBpm: Float?,
        val quantizedSwapPoint: Float?,
        val incomingGainTrim: Float,
        @Volatile var committed: Boolean = false,
        @Volatile var fadeElapsedMs: Long = 0L,
        @Volatile var lastTickMs: Long = 0L,
    )

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
    ) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = 0f,
            startPositionSec = 0f,
        )
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = 0f,
        )
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        if (released) return
        val safeNormDb = normalizationGainDb.finiteOr(0f)
        val safeStartPos = startPositionSec.finiteOr(0f).coerceAtLeast(0f)

        val effectiveAutoPlay = if (autoPlay) {
            lifecycleHook.onWillStartPlayback()
        } else {
            false
        }

        val initialStatus = if (effectiveAutoPlay) PlaybackStatus.Loading else PlaybackStatus.Paused
        val notif = stateLock.withLock {
            if (released) return
            lastUserAgent = userAgent
            clearCrossfadeStateLocked(resetDsp = true)
            deferredPreload = null
            DjTelemetryBus.resetTrack()
            bassMeter.reset()

            val newGenId = allocateNextGenId()
            pendingStartOnResume = autoPlay && !effectiveAutoPlay
            userPaused = !effectiveAutoPlay
            idleSinceMs = -1L
            outputSleeping = false
            outputGeneration++

            if (effectiveAutoPlay) {
                backend.ensureOutputStarted()
            }

            backend.load(
                url = url,
                userAgent = userAgent,
                autoPlay = effectiveAutoPlay,
                expectFlac = expectFlac,
                normalizationGainDb = safeNormDb,
                startPositionSec = safeStartPos,
                genId = newGenId,
                retireFadeOutMs = MANUAL_SWITCH_RETIRE_FADE_MS,
            )

            lastPositionMs = (safeStartPos * 1000f).toLong()
            lastDurationMs = 0L
            _state.value = AudioPlaybackState(
                status = initialStatus,
                positionSec = safeStartPos,
                durationSec = 0f,
                audioCodec = "",
                error = null,
                buffering = effectiveAutoPlay,
                playbackInstanceId = newGenId,
                bufferedPositionSec = safeStartPos,
                playbackRate = basePlaybackRate,
            )
            syncBassTapEnabledLocked()
            recordLifecycleIfChangedLocked(
                isPlaying = false,
                isAudible = false,
                status = initialStatus,
            )
        }
        dispatchLifecycleNotification(notif)
        wakePollLoop()
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = 0f,
            outgoingBpm = null,
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        normalizationGainDb: Float,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = 0f,
            outgoingBpm = null,
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = normalizationGainDb,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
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
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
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
            incomingBpm = incomingBpm,
            incomingGainTrim = incomingGainTrim,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
        normalizationGainDb: Float,
    ) {
        if (released) return
        val safeDurationSec = durationSec.finiteOr(0f)
        val safeCueInSec = seekToSec.finiteOr(0f).coerceAtLeast(0f)
        val safeNormDb = normalizationGainDb.finiteOr(0f)
        lastUserAgent = userAgent

        val curStatus = _state.value.status
        val canCrossfade = safeDurationSec > 0.05f &&
            (curStatus == PlaybackStatus.Playing || curStatus == PlaybackStatus.Loading)
        if (!canCrossfade) {
            load(
                url = url,
                userAgent = userAgent,
                autoPlay = true,
                expectFlac = expectFlac,
                normalizationGainDb = safeNormDb,
                startPositionSec = safeCueInSec,
            )
            return
        }

        if (!lifecycleHook.onWillStartPlayback()) {
            stateLock.withLock {
                if (released) return
                pendingStartOnResume = true
                userPaused = true
            }
            load(
                url = url,
                userAgent = userAgent,
                autoPlay = false,
                expectFlac = expectFlac,
                normalizationGainDb = safeNormDb,
                startPositionSec = safeCueInSec,
            )
            return
        }

        val notif = stateLock.withLock {
            if (released) return
            if (crossfadeSession != null) {
                clearCrossfadeStateLocked(resetDsp = true)
            }

            DjTelemetryBus.snapshotOutgoingTelemetry()
            val sanitizedDj = djSettings.sanitized()
            val resolvedOutBpm = outgoingBpm?.takeIf { it.isFinite() && it > 20f }
                ?: DjTelemetryBus.lastOutgoingBpm
            val resolvedInBpm = incomingBpm?.takeIf { it.isFinite() && it > 20f }
            val quantizedSwap = if (djMode) {
                DjMixEvaluator.resolveQuantizedSwapPoint(
                    settings = sanitizedDj,
                    beatPhase01 = DjTelemetryBus.beatPhase01,
                    beatConfidence = DjTelemetryBus.bpmConfidence,
                )
            } else {
                null
            }
            val effectiveGainTrim = if (normalizeVolumeEnabled) {
                1.0f
            } else {
                incomingGainTrim?.takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f) ?: 1.0f
            }

            val outgoingGenId = currentGenId.load()
            val nowMs = clockMs()

            deferredPreload = null
            pendingStartOnResume = false
            userPaused = false
            idleSinceMs = -1L
            outputSleeping = false
            outputGeneration++

            // IMPORTANT: Prepare incoming track in the backend's preload slot BEFORE publishing
            // crossfadeSession / currentGenId so the background poll loop can never observe a stale
            // preloadReady=true from an earlier preloadNext() call and commit the wrong track!
            backend.ensureOutputStarted()
            backend.prepareCrossfade(
                url = url,
                userAgent = userAgent,
                expectFlac = expectFlac,
                normalizationGainDb = safeNormDb,
                startPositionSec = safeCueInSec,
            )

            val newGenId = allocateNextGenId()
            val session = CrossfadeSession(
                genId = newGenId,
                outgoingGenId = outgoingGenId,
                incomingUrl = url,
                incomingUserAgent = userAgent,
                incomingExpectFlac = expectFlac,
                incomingNormalizationGainDb = safeNormDb,
                durationMs = (safeDurationSec * 1000f).toLong().coerceAtLeast(100L),
                cueInSec = safeCueInSec,
                djMode = djMode,
                djSettings = sanitizedDj,
                outgoingBpm = resolvedOutBpm,
                incomingBpm = resolvedInBpm,
                quantizedSwapPoint = quantizedSwap,
                incomingGainTrim = effectiveGainTrim,
                committed = false,
                fadeElapsedMs = 0L,
                lastTickMs = nowMs,
            )
            crossfadeSession = session
            syncBassTapEnabledLocked()

            DjTelemetryBus.onTransitionState(
                active = true,
                progress = 0f,
                style = if (djMode) sanitizedDj.transitionStyle else null,
            )

            // Publish synchronously before returning so AppStore/Now Playing immediately see
            // the incoming generation, cueInSec position, and buffering=true.
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Playing,
                positionSec = safeCueInSec,
                durationSec = 0f,
                audioCodec = "",
                error = null,
                buffering = true,
                playbackInstanceId = newGenId,
                bufferedPositionSec = safeCueInSec,
                playbackRate = 1f,
            )
            recordLifecycleIfChangedLocked(
                isPlaying = true,
                isAudible = true,
                status = PlaybackStatus.Playing,
            )
        }
        dispatchLifecycleNotification(notif)
        wakePollLoop()
    }

    override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
        stateLock.withLock {
            djSettings = settings.sanitized()
            djEnabled = enabled
            if (!released) {
                syncBassTapEnabledLocked()
            }
        }
    }

    override fun play() {
        if (released) return
        if (!lifecycleHook.onWillStartPlayback()) {
            val nextStatus = PlaybackStatus.Paused
            val notif = stateLock.withLock {
                if (released) return
                pendingStartOnResume = true
                userPaused = true
                _state.value = _state.value.copy(
                    status = nextStatus,
                    buffering = false,
                )
                recordLifecycleIfChangedLocked(
                    isPlaying = false,
                    isAudible = false,
                    status = nextStatus,
                )
            }
            dispatchLifecycleNotification(notif)
            return
        }

        val notif = stateLock.withLock {
            if (released) return
            pendingStartOnResume = false
            userPaused = false
            idleSinceMs = -1L
            outputSleeping = false
            outputGeneration++
            crossfadeSession?.let { it.lastTickMs = clockMs() }

            backend.ensureOutputStarted()
            backend.play()

            val cur = _state.value
            val nextStatus = when (cur.status) {
                PlaybackStatus.Paused, PlaybackStatus.Ended -> PlaybackStatus.Playing
                else -> cur.status
            }
            val nextBuffering = if (cur.status == PlaybackStatus.Ended) false else cur.buffering
            if (nextStatus != cur.status || nextBuffering != cur.buffering) {
                _state.value = cur.copy(status = nextStatus, buffering = nextBuffering)
            }
            recordLifecycleIfChangedLocked(
                isPlaying = nextStatus == PlaybackStatus.Playing,
                isAudible = nextStatus == PlaybackStatus.Playing,
                status = nextStatus,
            )
        }
        dispatchLifecycleNotification(notif)
        wakePollLoop()
    }

    override fun pause() {
        val notif = stateLock.withLock {
            if (released) return
            pendingStartOnResume = false
            userPaused = true

            val session = crossfadeSession
            if (session != null) {
                if (session.committed) {
                    clearCrossfadeStateLocked(resetDsp = true)
                    backend.pause()
                    syncBassTapEnabledLocked()
                } else {
                    // Paused while incoming track was still preloading for crossfade.
                    // AppStore already switched currentTrack to the incoming track and currentGenId
                    // is already session.genId, so cancel the pending transition and load the
                    // incoming track paused at cueInSec with no crossfade.
                    clearCrossfadeStateLocked(resetDsp = true)
                    fallbackBackendGenId.store(0L)
                    backend.load(
                        url = session.incomingUrl,
                        userAgent = session.incomingUserAgent,
                        autoPlay = false,
                        expectFlac = session.incomingExpectFlac,
                        normalizationGainDb = session.incomingNormalizationGainDb,
                        startPositionSec = session.cueInSec,
                        genId = session.genId,
                        retireFadeOutMs = 0f,
                    )
                    lastPositionMs = (session.cueInSec * 1000f).toLong()
                    lastDurationMs = 0L
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Paused,
                        positionSec = session.cueInSec,
                        durationSec = 0f,
                        audioCodec = "",
                        error = null,
                        buffering = false,
                        playbackInstanceId = session.genId,
                        bufferedPositionSec = session.cueInSec,
                        playbackRate = basePlaybackRate,
                    )
                    flushDeferredPreloadLocked()
                    syncBassTapEnabledLocked()
                    return@withLock recordLifecycleIfChangedLocked(
                        isPlaying = false,
                        isAudible = false,
                        status = PlaybackStatus.Paused,
                    )
                }
            } else {
                backend.pause()
            }

            val cur = _state.value
            val nextStatus = if (cur.status == PlaybackStatus.Playing || cur.status == PlaybackStatus.Loading) {
                PlaybackStatus.Paused
            } else {
                cur.status
            }
            if (nextStatus != cur.status || cur.buffering) {
                _state.value = cur.copy(status = nextStatus, buffering = false)
            }
            recordLifecycleIfChangedLocked(
                isPlaying = false,
                isAudible = false,
                status = nextStatus,
            )
        }
        dispatchLifecycleNotification(notif)
        wakePollLoop()
    }

    override fun stop() {
        val notif = stateLock.withLock {
            if (released) return
            pendingStartOnResume = false
            wasPlayingBeforeSystemEvent = false
            userPaused = true
            deferredPreload = null
            idleSinceMs = -1L
            outputSleeping = false
            outputGeneration++
            clearCrossfadeStateLocked(resetDsp = true)
            DjTelemetryBus.resetTrack()
            bassMeter.reset()

            val newGenId = allocateNextGenId()
            backend.stop()
            lastPositionMs = 0L
            lastDurationMs = 0L

            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Idle,
                playbackInstanceId = newGenId,
            )
            syncBassTapEnabledLocked()
            recordLifecycleIfChangedLocked(
                isPlaying = false,
                isAudible = false,
                status = PlaybackStatus.Idle,
            )
        }
        dispatchLifecycleNotification(notif)
        wakePollLoop()
    }

    override fun seekTo(positionSec: Float) {
        val safePos = positionSec.finiteOr(0f).coerceAtLeast(0f)
        stateLock.withLock {
            if (released) return
            val session = crossfadeSession
            if (session != null && session.committed) {
                clearCrossfadeStateLocked(resetDsp = true)
                syncBassTapEnabledLocked()
            }
            backend.seekTo(safePos)
            lastPositionMs = (safePos * 1000f).toLong()
            _state.value = _state.value.copy(positionSec = safePos)
        }
        wakePollLoop()
    }

    override fun setVolume(volume: Float) {
        if (released) return
        val safeVol = volume.finiteOr(1f).coerceIn(0f, 1f)
        backend.setVolume(safeVol)
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        normalizeVolumeEnabled = enabled
        if (!released) {
            backend.setNormalizeVolume(enabled)
        }
    }

    override fun setTrackNormalizationGainDb(gainDb: Float) {
        if (released) return
        backend.setTrackNormalizationGainDb(gainDb.finiteOr(0f))
    }

    override fun setEqualizer(settings: AudioEqSettings) {
        if (released) return
        backend.setEqualizer(settings.normalized())
    }

    override fun setMuted(muted: Boolean) {
        if (released) return
        backend.setMuted(muted)
    }

    override fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
    ) {
        preloadNext(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationGainDb = 0f,
        )
    }

    override fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        val safeNormDb = normalizationGainDb.finiteOr(0f)
        stateLock.withLock {
            if (released) return
            lastUserAgent = userAgent.ifBlank { lastUserAgent }
            // Do not overwrite the backend's preload slot while an uncommitted crossfade is actively
            // loading in it — defer and flush as soon as the transition commits or cancels.
            if (crossfadeSession?.committed == false) {
                deferredPreload = PendingPreload(
                    url = url,
                    userAgent = userAgent,
                    expectFlac = expectFlac,
                    normalizationGainDb = safeNormDb,
                    startPositionSec = 0f,
                )
                return
            }
            deferredPreload = null
            backend.preloadNext(
                url = url,
                userAgent = userAgent,
                expectFlac = expectFlac,
                normalizationGainDb = safeNormDb,
                startPositionSec = 0f,
            )
        }
    }

    override fun clearPreload() {
        stateLock.withLock {
            if (released) return
            deferredPreload = null
            if (crossfadeSession?.committed == false) {
                return
            }
            backend.clearPreload()
        }
    }

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
        val safeRate = rate.finiteOr(1f).coerceIn(0.5f, 2.0f)
        stateLock.withLock {
            basePlaybackRate = safeRate
            basePreservePitch = preservePitch
            if (!released) {
                backend.setPlaybackRate(safeRate, preservePitch)
                _state.value = _state.value.copy(playbackRate = safeRate)
            }
        }
    }

    override fun setKaraokeStem(instWavPath: String?, vocalLevel: Float) {
        val safeLevel = vocalLevel.finiteOr(1f).coerceIn(0f, 1f)
        stateLock.withLock {
            if (!released) {
                backend.setKaraokeStem(instWavPath, safeLevel)
            }
        }
    }

    override fun setKaraokeVocalLevel(vocalLevel: Float) {
        val safeLevel = vocalLevel.finiteOr(1f).coerceIn(0f, 1f)
        stateLock.withLock {
            if (!released) {
                backend.setKaraokeVocalLevel(safeLevel)
            }
        }
    }

    override fun exactPositionMs(): Long {
        if (released) return 0L
        val st = _state.value
        if (st.status == PlaybackStatus.Idle || st.status == PlaybackStatus.Ended) return 0L
        val session = crossfadeSession
        if (session != null && !session.committed) {
            return (session.cueInSec * 1000f).toLong().coerceAtLeast(0L)
        }
        return backend.exactPositionMs().coerceAtLeast(0L)
    }

    override fun estimatedOutputLatencyMs(): Long =
        if (released) 0L else backend.estimatedOutputLatencyMs().coerceAtLeast(0L)

    /** Platform helper for transient audio ducking (e.g. Android AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK). */
    fun setDuckGain(gain: Float) {
        if (released) return
        backend.setDuckGain(gain.finiteOr(1f).coerceIn(0f, 1f))
    }

    /** Platform helper for OS interruptions (becoming noisy, audio session interruption, focus loss). */
    fun pauseForSystemEvent() {
        stateLock.withLock {
            if (released) return
            wasPlayingBeforeSystemEvent = isPlayingOrLoading()
        }
        pause()
    }

    /** Platform helper for resuming after OS interruptions or delayed audio focus grant. */
    fun resumeFromSystemEvent() {
        val shouldPlay = stateLock.withLock {
            if (released) return@withLock false
            if (wasPlayingBeforeSystemEvent || pendingStartOnResume) {
                wasPlayingBeforeSystemEvent = false
                true
            } else {
                false
            }
        }
        if (shouldPlay) {
            play()
        }
    }

    /** Returns true when playback is actively playing or loading. */
    fun isPlayingOrLoading(): Boolean {
        val status = _state.value.status
        return status == PlaybackStatus.Playing || status == PlaybackStatus.Loading
    }

    override fun release() {
        val shouldRelease = stateLock.withLock {
            if (released) return@withLock false
            released = true
            deferredPreload = null
            lastPositionMs = 0L
            lastDurationMs = 0L
            crossfadeSession = null
            lastBassTapEnabled = false
            outputGeneration++
            true
        }
        if (!shouldRelease) return

        scope.cancel()
        wakeSignal.close()

        // Fence against any active pollOnce() tick so late ticks can never call backend.*
        // after backend.release() or re-dirty DjTelemetryBus / BassMeterBus.
        pollLock.withLock {
            DjTelemetryBus.resetTrack()
            BassMeterBus.reset()
            bassMeter.reset()
            backend.release()
        }
        lifecycleHook.onReleased()
    }

    private fun allocateNextGenId(): Long {
        val id = genIdCounter.addAndFetch(1L)
        currentGenId.store(id)
        fallbackBackendGenId.store(0L)
        return id
    }

    private fun wakePollLoop() {
        if (released) return
        if (pollStarted.compareAndSet(false, true)) {
            scope.launch { runPollLoop() }
        }
        wakeSignal.trySend(Unit)
    }

    private suspend fun runPollLoop() {
        while (scope.isActive && !released) {
            // Consume any wakeup queued before this tick so a fresh wakeup during or after
            // pollOnce() is preserved.
            wakeSignal.tryReceive()
            val shouldSleep = pollOnce()
            if (shouldSleep) {
                val received = wakeSignal.receiveCatching()
                if (received.isClosed) break
                stateLock.withLock {
                    idleSinceMs = -1L
                    outputSleeping = false
                    outputGeneration++
                }
            } else {
                val intervalMs = when {
                    crossfadeSession != null -> CROSSFADE_POLL_INTERVAL_MS
                    BassMeterBus.uiVisible -> ACTIVE_POLL_INTERVAL_MS
                    lastDurationMs > 0L && (lastDurationMs - lastPositionMs) in 0L..BACKGROUND_TRACK_END_GUARD_MS ->
                        ACTIVE_POLL_INTERVAL_MS
                    else -> BACKGROUND_POLL_INTERVAL_MS
                }
                val woke = withTimeoutOrNull(intervalMs) { wakeSignal.receiveCatching() }
                if (woke != null && woke.isClosed) break
            }
        }
    }

    /**
     * Executes one poll tick. Returns `true` when the engine has been idle long enough
     * to enter battery sleep and suspend the poll loop until woken.
     */
    private fun pollOnce(): Boolean {
        var notifyPayload: LifecycleNotification? = null
        val shouldSleep = pollLock.withLock poll@{
            val header = stateLock.withLock {
                if (released) return@poll true
                syncBassTapEnabledLocked()
                PollHeader(
                    expectedGen = currentGenId.load(),
                    expectedOutputGen = outputGeneration,
                    session = crossfadeSession,
                    tapEnabled = lastBassTapEnabled,
                )
            }
            val nowMs = clockMs()

            if (header.tapEnabled) {
                val samples = backend.drainBassSamples(MAX_BASS_DRAIN_SAMPLES)
                if (samples.isNotEmpty()) {
                    stateLock.withLock {
                        if (!released && currentGenId.load() == header.expectedGen) {
                            val publishBus = BassMeterBus.isCaptureActive()
                            val updateDj = shouldEnableBassTapLocked()
                            for (sample in samples) {
                                bassMeter.processBandRms(
                                    rmsLow = sample.rmsLow,
                                    rmsMid = sample.rmsMid,
                                    dtSec = sample.dtSec,
                                    publishToBus = publishBus,
                                    updateDjTelemetry = updateDj,
                                )
                            }
                        }
                    }
                }
            }

            val snap = backend.getSnapshot()
            val result = stateLock.withLock {
                if (released || currentGenId.load() != header.expectedGen) {
                    return@withLock PollTickResult(shouldSleep = false)
                }

                val session = header.session
                if (session != null && session.genId == header.expectedGen) {
                    if (crossfadeSession !== session) {
                        return@withLock PollTickResult(shouldSleep = false)
                    }
                    val notif = handleCrossfadeTickLocked(session, snap, nowMs)
                    return@withLock PollTickResult(shouldSleep = false, notification = notif)
                }

                // Ignore snapshots belonging to an older generation while a new load is starting.
                // Also accept snapshots from a still-playing outgoing deck after a failed crossfade preload
                // while keeping published playbackInstanceId pinned to expectedGen (session.genId).
                val fallbackGen = fallbackBackendGenId.load()
                var notif: LifecycleNotification? = null
                if (snap.activeGenId == header.expectedGen ||
                    (fallbackGen > 0L && snap.activeGenId == fallbackGen) ||
                    header.expectedGen == 0L
                ) {
                    lastPositionMs = snap.positionMs.coerceAtLeast(0L)
                    lastDurationMs = snap.durationMs.coerceAtLeast(0L)
                    val nextState = snapshotToPlaybackState(snap, playbackInstanceId = header.expectedGen)
                    if (_state.value != nextState) {
                        _state.value = nextState
                    }
                    notif = recordLifecycleIfChangedLocked(
                        isPlaying = snap.status == PlaybackStatus.Playing,
                        isAudible = snap.hasAudibleOutput,
                        status = snap.status,
                    )
                }

                // Never enter idle sleep if output was started/restarted concurrently while
                // backend.getSnapshot() was in flight, or if a crossfade became active.
                if (outputGeneration != header.expectedOutputGen || crossfadeSession != null) {
                    return@withLock PollTickResult(shouldSleep = false, notification = notif)
                }

                if (!snap.hasAudibleOutput && snap.status.isIdleForSleep()) {
                    val sleepDelayMs = if (snap.status == PlaybackStatus.Ended) {
                        ENDED_IDLE_SLEEP_DELAY_MS
                    } else {
                        IDLE_SLEEP_DELAY_MS
                    }
                    if (idleSinceMs < 0L) {
                        idleSinceMs = nowMs
                    } else if ((nowMs - idleSinceMs) >= sleepDelayMs) {
                        if (!outputSleeping) {
                            outputSleeping = true
                            backend.allowOutputIdleSleep()
                        }
                        return@withLock PollTickResult(shouldSleep = true, notification = notif)
                    }
                } else {
                    idleSinceMs = -1L
                    outputSleeping = false
                }

                PollTickResult(shouldSleep = false, notification = notif)
            }
            notifyPayload = result.notification
            result.shouldSleep
        }
        dispatchLifecycleNotification(notifyPayload)
        return shouldSleep
    }

    private fun handleCrossfadeTickLocked(
        session: CrossfadeSession,
        initialSnap: NativeEngineSnapshot,
        nowMs: Long,
    ): LifecycleNotification? {
        if (!session.committed) {
            if (initialSnap.preloadFailed) {
                // Incoming failed: abort crossfade cleanly and keep outgoing track playing.
                // Keep currentGenId and published playbackInstanceId pinned to session.genId
                // so AppStore (which cached expectedAudioInstance = session.genId) never drops
                // subsequent ticks, errors, or Ended events from the outgoing deck.
                crossfadeSession = null
                backend.clearPreload()
                resetTransitionDspLocked()
                DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
                syncBassTapEnabledLocked()
                flushDeferredPreloadLocked()

                fallbackBackendGenId.store(session.outgoingGenId)
                val outSnap = backend.getSnapshot()
                val errMsg = initialSnap.preloadError?.takeIf { it.isNotBlank() }
                    ?: "Crossfade preload failed"
                _state.value = snapshotToPlaybackState(
                    snapshot = outSnap,
                    playbackInstanceId = session.genId,
                    errorOverride = errMsg,
                )
                return recordLifecycleIfChangedLocked(
                    isPlaying = outSnap.status == PlaybackStatus.Playing,
                    isAudible = outSnap.hasAudibleOutput,
                    status = outSnap.status,
                )
            }

            if (!userPaused && initialSnap.preloadReady) {
                val initialIncomingFrame = if (session.djMode) {
                    DjMixEvaluator.evaluate(
                        settings = session.djSettings,
                        progress = 0f,
                        outgoingBpm = session.outgoingBpm,
                        incomingBpm = session.incomingBpm,
                        quantizedSwapPoint = session.quantizedSwapPoint,
                        incomingGainTrim = session.incomingGainTrim,
                    ).incoming
                } else {
                    unityDspFrame(0f)
                }
                backend.setDeckDspFrame(NativeDeckRole.Preload, initialIncomingFrame)
                val committed = backend.commitCrossfadeIfReady(session.genId)
                if (committed) {
                    fallbackBackendGenId.store(0L)
                    session.committed = true
                    session.fadeElapsedMs = 0L
                    session.lastTickMs = nowMs
                    applyCrossfadeFrameLocked(session, progress = 0f)
                    flushDeferredPreloadLocked()
                    val postSnap = backend.getSnapshot()
                    _state.value = snapshotToPlaybackState(postSnap, playbackInstanceId = session.genId)
                    return recordLifecycleIfChangedLocked(
                        isPlaying = postSnap.status == PlaybackStatus.Playing,
                        isAudible = postSnap.hasAudibleOutput,
                        status = postSnap.status,
                    )
                }
            }

            // Still buffering incoming track; keep Lock Screen / Now Playing anchored to incoming.
            val desiredStatus = if (userPaused) PlaybackStatus.Paused else PlaybackStatus.Playing
            val desiredState = _state.value.copy(
                status = desiredStatus,
                buffering = !userPaused,
                positionSec = session.cueInSec,
                playbackInstanceId = session.genId,
            )
            if (_state.value != desiredState) {
                _state.value = desiredState
            }
            return null
        }

        // Committed crossfade: advance envelope strictly while Playing && !buffering && !userPaused.
        val canAdvance = !userPaused &&
            initialSnap.status == PlaybackStatus.Playing &&
            !initialSnap.buffering
        if (canAdvance) {
            val deltaMs = (nowMs - session.lastTickMs).coerceAtLeast(0L)
            session.lastTickMs = nowMs
            session.fadeElapsedMs += deltaMs
        } else {
            session.lastTickMs = nowMs
        }

        val progress = (session.fadeElapsedMs.toFloat() / session.durationMs.toFloat()).coerceIn(0f, 1f)
        if (progress >= 1f) {
            crossfadeSession = null
            backend.finishCrossfade()
            resetTransitionDspLocked()
            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
            syncBassTapEnabledLocked()
        } else {
            applyCrossfadeFrameLocked(session, progress)
        }

        val nextState = snapshotToPlaybackState(initialSnap, playbackInstanceId = session.genId)
        if (_state.value != nextState) {
            _state.value = nextState
        }
        return recordLifecycleIfChangedLocked(
            isPlaying = initialSnap.status == PlaybackStatus.Playing,
            isAudible = initialSnap.hasAudibleOutput,
            status = initialSnap.status,
        )
    }

    private fun applyCrossfadeFrameLocked(session: CrossfadeSession, progress: Float) {
        val t = progress.coerceIn(0f, 1f)
        if (session.djMode) {
            val pair = DjMixEvaluator.evaluate(
                settings = session.djSettings,
                progress = t,
                outgoingBpm = session.outgoingBpm,
                incomingBpm = session.incomingBpm,
                quantizedSwapPoint = session.quantizedSwapPoint,
                incomingGainTrim = session.incomingGainTrim,
            )
            backend.setDeckDspFrame(NativeDeckRole.Outgoing, pair.outgoing)
            backend.setDeckDspFrame(NativeDeckRole.Active, pair.incoming)
            backend.setPairHeadroom(
                crossfadePairHeadroom(
                    pair.outgoing.weightedScalarGain(),
                    pair.incoming.weightedScalarGain(),
                ),
            )
            DjTelemetryBus.onTransitionState(
                active = true,
                progress = t,
                style = session.djSettings.transitionStyle,
            )
        } else {
            val angle = t.toDouble() * (PI * 0.5)
            val outVol = cos(angle).toFloat().coerceIn(0f, 1f)
            val inVol = sin(angle).toFloat().coerceIn(0f, 1f)
            backend.setDeckDspFrame(NativeDeckRole.Outgoing, unityDspFrame(outVol))
            backend.setDeckDspFrame(NativeDeckRole.Active, unityDspFrame(inVol))
            backend.setPairHeadroom(crossfadePairHeadroom(outVol, inVol))
            DjTelemetryBus.onTransitionState(active = true, progress = t, style = null)
        }
    }

    private fun clearCrossfadeStateLocked(resetDsp: Boolean) {
        val prev = crossfadeSession
        crossfadeSession = null
        if (prev != null) {
            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
            if (resetDsp && !released) {
                if (prev.committed) {
                    backend.finishCrossfade()
                } else {
                    backend.clearPreload()
                }
                resetTransitionDspLocked()
            }
        }
    }

    private fun flushDeferredPreloadLocked() {
        if (released || crossfadeSession?.committed == false) return
        val pending = deferredPreload ?: return
        deferredPreload = null
        backend.preloadNext(
            url = pending.url,
            userAgent = pending.userAgent,
            expectFlac = pending.expectFlac,
            normalizationGainDb = pending.normalizationGainDb,
            startPositionSec = pending.startPositionSec,
        )
    }

    private fun resetTransitionDspLocked() {
        backend.setDeckDspFrame(NativeDeckRole.Active, null)
        backend.setDeckDspFrame(NativeDeckRole.Outgoing, null)
        backend.setPairHeadroom(1f)
        backend.setPlaybackRate(basePlaybackRate, basePreservePitch)
    }

    private fun backgroundDjBassWindowMs(durationMs: Long): Long {
        val tailWindowMs =
            ((djSettings.durationSec + djSettings.earlyOutroOffsetSec) * 1000f).toLong() +
                BACKGROUND_DJ_BASS_LEAD_MS
        var windowMs = maxOf(BACKGROUND_DJ_BASS_WINDOW_MS, tailWindowMs)
        if (djSettings.engineVersion == DjEngineVersion.V2 && durationMs > 0L) {
            if (djSettings.autoAllowMidTrackOut) {
                val fromMinPct =
                    ((1f - djSettings.autoMixOutMinPct).coerceIn(0f, 1f) * durationMs).toLong() +
                        BACKGROUND_DJ_BASS_LEAD_MS
                windowMs = maxOf(windowMs, fromMinPct)
            }
            if (djSettings.mixOutMode == DjMixOutMode.Percent) {
                val fromPct =
                    ((1f - djSettings.mixOutPercent).coerceIn(0f, 1f) * durationMs).toLong() +
                        BACKGROUND_DJ_BASS_LEAD_MS
                windowMs = maxOf(windowMs, fromPct)
            }
        }
        return windowMs
    }

    private fun shouldEnableBassTapLocked(): Boolean {
        if (crossfadeSession != null) return true
        if (BassMeterBus.uiVisible) {
            return BassMeterBus.isCaptureActive() || djEnabled
        }
        if (!djEnabled || lastDurationMs <= 0L) return false
        val remainingMs = lastDurationMs - lastPositionMs
        return remainingMs <= backgroundDjBassWindowMs(lastDurationMs)
    }

    private fun syncBassTapEnabledLocked() {
        val shouldTap = shouldEnableBassTapLocked()
        if (shouldTap != lastBassTapEnabled) {
            lastBassTapEnabled = shouldTap
            backend.setBassTapEnabled(shouldTap)
        }
    }

    private fun recordLifecycleIfChangedLocked(
        isPlaying: Boolean,
        isAudible: Boolean,
        status: PlaybackStatus,
    ): LifecycleNotification? {
        if (isPlaying != lastNotifiedPlaying ||
            isAudible != lastNotifiedAudible ||
            status != lastNotifiedStatus
        ) {
            lastNotifiedPlaying = isPlaying
            lastNotifiedAudible = isAudible
            lastNotifiedStatus = status
            return LifecycleNotification(
                isPlaying = isPlaying,
                isAudible = isAudible,
                status = status,
            )
        }
        return null
    }

    private fun dispatchLifecycleNotification(notification: LifecycleNotification?) {
        if (notification == null || released) return
        lifecycleHook.onPlaybackStateChanged(
            isPlaying = notification.isPlaying,
            isAudible = notification.isAudible,
            status = notification.status,
        )
    }

    private fun snapshotToPlaybackState(
        snapshot: NativeEngineSnapshot,
        playbackInstanceId: Long,
        errorOverride: String? = null,
    ): AudioPlaybackState = AudioPlaybackState(
        status = snapshot.status,
        positionSec = (snapshot.positionMs.coerceAtLeast(0L) / 1000f),
        durationSec = (snapshot.durationMs.coerceAtLeast(0L) / 1000f),
        audioCodec = snapshot.audioCodec,
        error = errorOverride ?: snapshot.errorMessage,
        buffering = snapshot.buffering,
        playbackInstanceId = playbackInstanceId,
        bufferedPositionSec = (snapshot.bufferedMs.coerceAtLeast(0L) / 1000f),
        playbackRate = snapshot.playbackRate.finiteOr(1f),
    )

    private fun PlaybackStatus.isIdleForSleep(): Boolean =
        this == PlaybackStatus.Idle ||
            this == PlaybackStatus.Paused ||
            this == PlaybackStatus.Ended ||
            this == PlaybackStatus.Error

    private fun unityDspFrame(volume: Float): DjDeckDspFrame = DjDeckDspFrame(
        volume = volume,
        lowGain = 1f,
        midGain = 1f,
        highGain = 1f,
        lowCrossHz = DjCrossover.LOW_SPLIT_HZ.toFloat(),
        highCrossHz = DjCrossover.HIGH_SPLIT_HZ.toFloat(),
        filterOrder24Db = false,
        filterMode = DjDeckFilterMode.Bypass,
        filterCutoffHz = 20f,
        filterQ = 0.707f,
        playbackRate = 1f,
        preservePitch = true,
        echoWet = 0f,
        echoFeedback = 0f,
        echoDelayMs = 320f,
        limiterMode = DjLimiterMode.Off,
        limiterCeilingLinear = 1f,
    )

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

    companion object {
        const val MANUAL_SWITCH_RETIRE_FADE_MS: Float = 150f
        internal const val CROSSFADE_POLL_INTERVAL_MS: Long = 16L
        internal const val ACTIVE_POLL_INTERVAL_MS: Long = 50L
        internal const val BACKGROUND_POLL_INTERVAL_MS: Long = 250L
        internal const val IDLE_SLEEP_DELAY_MS: Long = 250L
        internal const val ENDED_IDLE_SLEEP_DELAY_MS: Long = 1800L
        private const val BACKGROUND_TRACK_END_GUARD_MS: Long = 2000L
        private const val BACKGROUND_DJ_BASS_WINDOW_MS: Long = 15_000L
        private const val BACKGROUND_DJ_BASS_LEAD_MS: Long = 10_000L
        private const val MAX_BASS_DRAIN_SAMPLES: Int = 32
    }
}
