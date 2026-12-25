package com.yawave.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

actual fun createAudioPlayer(): AudioPlayer = AndroidAudioPlayer()

internal class AndroidAudioPlayer(
    private val mediaPlayerFactory: () -> MediaPlayer = ::MediaPlayer,
) : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
    override val supportsPlaybackRateControl: Boolean = true
    override val supportsSyncDualDeck: Boolean = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var positionJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    private var outgoingPlayer: MediaPlayer? = null
    private var preloadedPlayer: MediaPlayer? = null
    private var preloadedUrl: String? = null
    private var preloadedPrepared: Boolean = false
    private var fadeJob: Job? = null
    private var fadeDurationMs = 0L
    private var fadeElapsedMs = 0L
    private var fadeDjMode = false
    private var djMixEnabled = false
    private var activeDjSettings: DjMixSettings = DjMixSettings()
    private var fadeDjSettings: DjMixSettings = DjMixSettings()
    private var fadeQuantizedSwapPoint: Float? = null
    private var fadeOutgoingBpm: Float? = null
    private var fadeIncomingBpm: Float? = null
    private var fadeIncomingGainTrim: Float = 1f
    private var incomingTrimLatched: Boolean = false
    private var pendingCueInSec: Float = 0f
    private var pendingCueSeekInstanceId: Long = -1L
    private var lastIncomingRate: Float = 1f
    private var lastIncomingPreservePitch: Boolean = true
    private var lastIncomingPlaybackParamsMs: Long = 0L
    private var lastOutgoingRate: Float = 1f
    private var lastOutgoingPreservePitch: Boolean = true
    private var lastOutgoingPlaybackParamsMs: Long = 0L
    private var needsPlaybackParamsReset: Boolean = false
    private var syncPlaybackRate: Float = 1f
    private var syncPreservePitch: Boolean = true
    private data class PendingSeekState(
        val seq: Long,
        val targetMs: Long,
        val untilMonoMs: Long,
    )

    @Volatile
    private var pendingSeek: PendingSeekState? = null
    private val pendingSeekSeqGen = AtomicLong(0L)
    private var incomingGain = 1f
    private var outgoingGain = 1f
    private var activeEqualizer: CachedEqualizer? = null
    private var incomingEqualizer: CachedEqualizer? = null
    private var outgoingEqualizer: CachedEqualizer? = null
    @Volatile
    private var syncDeckBPlayer: MediaPlayer? = null
    private var syncDeckBEqualizer: CachedEqualizer? = null
    @Volatile
    private var syncDeckBPrepared: Boolean = false
    @Volatile
    private var syncDeckBPendingStart: Boolean = false
    private var syncDeckBGen: Long = 0L
    @Volatile
    private var syncTransitionActive: Boolean = false
    private var visualizer: Visualizer? = null
    private var lastVisualizerRetryMs: Long = 0L
    private var visualizerRetryFailures: Int = 0
    private var visualizerPermanentlyDisabled: Boolean = false
    private var prepared = false
    private var desiredPlaying = false
    private var playbackInstanceId = 0L
    private var volume = 0.8f
    private var normalizeVolume = false
    private var activeNormGainDb = 0f
    private var outgoingNormGainDb = 0f
    private var preloadedNormGainDb = 0f
    private var syncDeckBNormGainDb = 0f
    private var activeLoudnessEnhancer: LoudnessEnhancer? = null
    private var outgoingLoudnessEnhancer: LoudnessEnhancer? = null
    private var syncDeckBLoudnessEnhancer: LoudnessEnhancer? = null
    private var muted = false
    private var duckGain = 1f
    private var hasAudioFocus = false
    private var resumeOnFocusGain = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var released = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (Looper.myLooper() == Looper.getMainLooper()) {
            handleAudioFocusChange(focusChange)
        } else {
            mainHandler.post { handleAudioFocusChange(focusChange) }
        }
    }

    private class VisualizerCallbackState {
        var bassMeter: BassMeter? = null
        var bassMeterSampleRate: Float = 0f
        var lastWaveformNanos: Long = 0L
        var waveformScratch: FloatArray = FloatArray(1024)
    }

    private class CachedEqualizer(val eq: Equalizer) {
        val minMb: Int
        val maxMb: Int
        val bandCount: Int
        val centerFreqsHz: FloatArray
        val scratchBandGains: FloatArray
        val scratchTargetMb: ShortArray
        private val lastBandLevels: ShortArray
        private var lastUpdateMs: Long = 0L
        var lastHeadroom: Float = 1f
            private set

        init {
            val range = runCatching { eq.bandLevelRange }.getOrNull()
            minMb = range?.getOrNull(0)?.toInt() ?: -1500
            maxMb = range?.getOrNull(1)?.toInt() ?: 1500
            bandCount = runCatching { eq.numberOfBands.toInt() }.getOrDefault(0).coerceAtLeast(0)
            centerFreqsHz = FloatArray(bandCount) { idx ->
                runCatching { eq.getCenterFreq(idx.toShort()) / 1000f }.getOrDefault(1000f)
            }
            scratchBandGains = FloatArray(bandCount)
            scratchTargetMb = ShortArray(bandCount)
            lastBandLevels = ShortArray(bandCount)
            resetFlat()
        }

        fun applyBands(targetMb: ShortArray, headroom: Float, force: Boolean = false): Float {
            if (bandCount <= 0 || targetMb.size < bandCount) return 1f
            val nowMs = SystemClock.elapsedRealtime()
            if (!force && lastUpdateMs != 0L && nowMs - lastUpdateMs < 90L) {
                return lastHeadroom
            }
            var anyChanged = false
            for (i in 0 until bandCount) {
                val changed = if (force) {
                    targetMb[i] != lastBandLevels[i]
                } else {
                    abs(targetMb[i].toInt() - lastBandLevels[i].toInt()) >= 50
                }
                if (changed) {
                    anyChanged = true
                    break
                }
            }
            if (!anyChanged) return lastHeadroom
            lastUpdateMs = nowMs
            lastHeadroom = headroom
            runCatching {
                for (i in 0 until bandCount) {
                    val delta = abs(targetMb[i].toInt() - lastBandLevels[i].toInt())
                    if (if (force) targetMb[i] != lastBandLevels[i] else delta >= 50) {
                        eq.setBandLevel(i.toShort(), targetMb[i])
                        lastBandLevels[i] = targetMb[i]
                    }
                }
            }
            return lastHeadroom
        }

        fun resetFlat() {
            if (bandCount <= 0) return
            lastHeadroom = 1f
            lastUpdateMs = 0L
            runCatching {
                val flatMb = 0.coerceIn(minMb, maxMb).toShort()
                for (i in 0 until bandCount) {
                    eq.setBandLevel(i.toShort(), flatMb)
                    lastBandLevels[i] = flatMb
                }
            }
        }

        fun release() {
            runCatching { eq.release() }
        }
    }

    private companion object {
        const val DUCK_GAIN = 0.2f
        const val MAX_VISUALIZER_RETRIES = 5
    }

    override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
        activeDjSettings = settings.sanitized()
        djMixEnabled = enabled
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        load(url = url, userAgent = userAgent, autoPlay = autoPlay, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        pendingCueInSec = 0f
        pendingSeekSeqGen.incrementAndGet()
        pendingSeek = null
        syncPlaybackRate = 1f
        syncPreservePitch = true
        restorePlaybackParams(mediaPlayer)
        lastIncomingRate = 1f
        lastIncomingPreservePitch = true
        lastIncomingPlaybackParamsMs = 0L
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = true
        lastOutgoingPlaybackParamsMs = 0L
        releaseSyncDeckBOnly()
        syncTransitionActive = false
        releasePlayerOnly()
        activeNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        preparePlayer(url, autoPlay)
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
            djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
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
        val current = mediaPlayer
        if (!prepared || current == null || !runCatching { current.isPlaying }.getOrDefault(false) ||
            !durationSec.isFinite() || durationSec <= 0f
        ) {
            load(url, userAgent, autoPlay = true, expectFlac = expectFlac, normalizationGainDb = normalizationGainDb)
            return
        }
        finishCrossfade()
        releaseSyncDeckBOnly()
        syncTransitionActive = false
        positionJob?.cancel()
        positionJob = null
        releaseVisualizer()
        resetVisualizerRetryState()
        DjTelemetryBus.snapshotOutgoingTelemetry()
        val cleanSettings = djSettings.sanitized()
        fadeDjSettings = cleanSettings
        fadeOutgoingBpm = outgoingBpm?.takeIf { it.isFinite() && it > 20f } ?: DjTelemetryBus.lastOutgoingBpm
        fadeIncomingBpm = incomingBpm?.takeIf { it.isFinite() && it > 20f }
        fadeQuantizedSwapPoint = DjMixEvaluator.resolveQuantizedSwapPoint(
            settings = cleanSettings,
            beatPhase01 = DjTelemetryBus.beatPhase01,
            beatConfidence = DjTelemetryBus.bpmConfidence,
        )
        if (incomingGainTrim != null && incomingGainTrim.isFinite()) {
            fadeIncomingGainTrim = incomingGainTrim.coerceIn(0.5f, 2.0f)
            incomingTrimLatched = true
        } else {
            fadeIncomingGainTrim = 1f
            incomingTrimLatched = false
        }
        pendingCueInSec = if (seekToSec.isFinite() && seekToSec > 0f) seekToSec else 0f
        lastIncomingRate = 1f
        lastIncomingPreservePitch = true
        lastIncomingPlaybackParamsMs = 0L
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = true
        lastOutgoingPlaybackParamsMs = 0L
        BassMeterBus.reset()
        DjTelemetryBus.resetTrack()
        outgoingPlayer = current
        outgoingEqualizer = activeEqualizer
        activeEqualizer = null
        outgoingNormGainDb = activeNormGainDb
        activeNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        outgoingLoudnessEnhancer = activeLoudnessEnhancer
        activeLoudnessEnhancer = null
        current.setOnCompletionListener { player ->
            if (outgoingPlayer === player) finishCrossfade()
        }
        current.setOnErrorListener { player, _, _ ->
            if (outgoingPlayer === player) finishCrossfade()
            true
        }
        fadeDurationMs = (durationSec.coerceIn(0.5f, 35f) * 1000f).toLong()
        fadeElapsedMs = 0L
        fadeDjMode = djMode
        incomingGain = 0f
        outgoingGain = 1f
        preparePlayer(url, autoPlay = true)
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean) {
        preloadNext(url = url, userAgent = userAgent, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean, normalizationGainDb: Float) {
        if (released || url.isBlank() || url == preloadedUrl) return
        clearPreload()
        preloadedNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        val mp = mediaPlayerFactory()
        preloadedPlayer = mp
        preloadedUrl = url
        preloadedPrepared = false
        try {
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(url)
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener { player ->
                if (preloadedPlayer === player) {
                    preloadedPrepared = true
                }
            }
            mp.setOnErrorListener { player, _, _ ->
                if (preloadedPlayer === player) {
                    clearPreload()
                }
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            if (preloadedPlayer === mp) {
                clearPreload()
            } else {
                releaseMediaPlayer(mp)
            }
        }
    }

    override fun clearPreload() {
        val old = preloadedPlayer
        preloadedPlayer = null
        preloadedUrl = null
        preloadedPrepared = false
        old?.let(::releaseMediaPlayer)
    }

    private fun preparePlayer(url: String, autoPlay: Boolean) {
        val instanceId = ++playbackInstanceId
        prepared = false
        pendingCueSeekInstanceId = -1L
        desiredPlaying = autoPlay
        resumeOnFocusGain = false
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            buffering = autoPlay,
            playbackInstanceId = instanceId,
        )

        val preloaded = preloadedPlayer
        if (preloadedUrl == url && preloaded != null) {
            val alreadyPrepared = preloadedPrepared
            preloadedPlayer = null
            preloadedUrl = null
            preloadedPrepared = false
            mediaPlayer = preloaded
            try {
                PlatformAssetStorage.contextOrNull()?.let { ctx ->
                    runCatching { preloaded.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK) }
                }
                applyVolume(preloaded)
                installPlayerListeners(preloaded)
                if (alreadyPrepared) {
                    preloaded.setOnPreparedListener(null)
                    onPlayerPrepared(preloaded, instanceId)
                } else {
                    preloaded.setOnPreparedListener { player ->
                        onPlayerPrepared(player, instanceId)
                    }
                }
            } catch (e: Exception) {
                handleCurrentPlayerFailure(preloaded, e.message ?: "Не удалось загрузить аудио")
            }
            return
        }

        clearPreload()
        val mp = mediaPlayerFactory()
        mediaPlayer = mp
        try {
            PlatformAssetStorage.contextOrNull()?.let { ctx ->
                runCatching { mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK) }
            }
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(url)
            applyVolume(mp)
            mp.setOnPreparedListener { player ->
                onPlayerPrepared(player, instanceId)
            }
            installPlayerListeners(mp)
            mp.prepareAsync()
        } catch (e: Exception) {
            handleCurrentPlayerFailure(mp, e.message ?: "Не удалось загрузить аудио")
        }
    }

    private fun onPlayerPrepared(player: MediaPlayer, instanceId: Long) {
        if (mediaPlayer !== player || playbackInstanceId != instanceId) return
        val dur = (player.duration.coerceAtLeast(0)) / 1000f
        var initialPosSec = 0f
        val cueIn = pendingCueInSec
        pendingCueInSec = 0f
        val clampedCue = if (cueIn > 0.05f) {
            if (dur > 0f) {
                val fadeDurSec = fadeDurationMs / 1000f
                val maxCue = (dur - fadeDurSec - 2f).coerceAtLeast(0f)
                cueIn.coerceIn(0f, maxCue)
            } else {
                cueIn.coerceIn(0f, 360f)
            }
        } else {
            0f
        }
        if (outgoingPlayer != null && fadeDjMode) {
            incomingEqualizer = createTransitionEqualizer(player)
            if (outgoingEqualizer == null) {
                outgoingEqualizer = outgoingPlayer?.let(::createTransitionEqualizer)
            }
        } else if (djMixEnabled) {
            activeEqualizer = createTransitionEqualizer(player)
        }
        applyCrossfadeProgress(0f)

        if (clampedCue > 0.05f) {
            initialPosSec = clampedCue
            pendingCueSeekInstanceId = instanceId
            var seekHandled = false
            fun completeSeekStart() {
                if (seekHandled || released || mediaPlayer !== player ||
                    playbackInstanceId != instanceId || pendingCueSeekInstanceId != instanceId
                ) return
                seekHandled = true
                pendingCueSeekInstanceId = -1L
                runCatching { player.setOnSeekCompleteListener(null) }
                completePlayerPreparedStart(player, instanceId, dur, initialPosSec)
            }
            player.setOnSeekCompleteListener {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    completeSeekStart()
                } else {
                    mainHandler.post { completeSeekStart() }
                }
            }
            scope.launch {
                delay(1_500L)
                completeSeekStart()
            }
            val seekStarted = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    player.seekTo((clampedCue * 1000f).toLong(), MediaPlayer.SEEK_CLOSEST)
                } else {
                    player.seekTo((clampedCue * 1000f).toInt())
                }
                true
            }.getOrDefault(false)
            if (!seekStarted) {
                completeSeekStart()
            }
            return
        }

        pendingCueSeekInstanceId = -1L
        completePlayerPreparedStart(player, instanceId, dur, initialPosSec)
    }

    private fun completePlayerPreparedStart(
        player: MediaPlayer,
        instanceId: Long,
        dur: Float,
        initialPosSec: Float,
    ) {
        if (released || mediaPlayer !== player || playbackInstanceId != instanceId) return
        prepared = true
        if (desiredPlaying) {
            when (requestAudioFocus()) {
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                    applyVolume(player)
                    outgoingPlayer?.let(::applyVolume)
                    if (outgoingPlayer != null && fadeDjMode && fadeDjSettings.engineVersion == DjEngineVersion.V2) {
                        val initPair = DjMixEvaluator.evaluate(
                            settings = fadeDjSettings,
                            progress = 0f,
                            outgoingBpm = fadeOutgoingBpm,
                            incomingBpm = fadeIncomingBpm,
                            quantizedSwapPoint = fadeQuantizedSwapPoint,
                            incomingGainTrim = fadeIncomingGainTrim,
                        )
                        applyPlaybackParams(
                            mp = player,
                            rate = initPair.incoming.playbackRate,
                            preservePitch = initPair.incoming.preservePitch,
                            isIncoming = true,
                            beforeStart = true,
                        )
                    } else if (outgoingPlayer == null && abs(syncPlaybackRate - 1f) >= 0.001f) {
                        applyPlaybackParams(
                            mp = player,
                            rate = syncPlaybackRate,
                            preservePitch = syncPreservePitch,
                            isIncoming = true,
                            beforeStart = true,
                            minDelta = 0.001f,
                            minIntervalMs = 0L,
                        )
                    }
                    player.start()
                    startCrossfade()
                    if (BassMeterBus.isCaptureActive()) {
                        attachVisualizer(player, enabled = true)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Playing,
                        positionSec = initialPosSec,
                        durationSec = dur,
                        playbackInstanceId = instanceId,
                    )
                    startPositionPolling()
                }
                AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                    resumeOnFocusGain = true
                    desiredPlaying = false
                    outgoingPlayer?.let { outgoing -> runCatching { if (outgoing.isPlaying) outgoing.pause() } }
                    if (BassMeterBus.isCaptureActive()) {
                        attachVisualizer(player, enabled = false)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Paused,
                        positionSec = initialPosSec,
                        durationSec = dur,
                        playbackInstanceId = instanceId,
                    )
                }
                else -> {
                    desiredPlaying = false
                    outgoingPlayer?.let { outgoing -> runCatching { if (outgoing.isPlaying) outgoing.pause() } }
                    if (BassMeterBus.isCaptureActive()) {
                        attachVisualizer(player, enabled = false)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Paused,
                        positionSec = initialPosSec,
                        durationSec = dur,
                        playbackInstanceId = instanceId,
                    )
                }
            }
        } else {
            if (BassMeterBus.isCaptureActive()) {
                attachVisualizer(player, enabled = false)
            }
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Paused,
                positionSec = initialPosSec,
                durationSec = dur,
                playbackInstanceId = instanceId,
            )
        }
    }

    private fun installPlayerListeners(mp: MediaPlayer) {
        mp.setOnInfoListener { player, what, _ ->
            if (mediaPlayer !== player) return@setOnInfoListener false
            when (what) {
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                    _state.update { it.copy(buffering = desiredPlaying) }
                    true
                }
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                    _state.update {
                        it.copy(
                            buffering = false,
                            status = if (prepared && desiredPlaying) PlaybackStatus.Playing else it.status,
                        )
                    }
                    true
                }
                else -> false
            }
        }
        mp.setOnBufferingUpdateListener { player, percent ->
            if (mediaPlayer !== player) return@setOnBufferingUpdateListener
            _state.update { it.copy(bufferedPositionSec = it.durationSec * percent.coerceIn(0, 100) / 100f) }
        }
        mp.setOnCompletionListener { player ->
            if (mediaPlayer !== player) return@setOnCompletionListener
            desiredPlaying = false
            positionJob?.cancel()
            finishCrossfade()
            setVisualizerEnabled(false)
            BassMeterBus.reset()
            val dur = (player.duration.coerceAtLeast(0)) / 1000f
            _state.update {
                it.copy(
                    status = PlaybackStatus.Ended,
                    positionSec = if (dur > 0f) dur else it.positionSec,
                    durationSec = if (dur > 0f) dur else it.durationSec,
                    buffering = false,
                )
            }
        }
        mp.setOnErrorListener { player, what, extra ->
            if (mediaPlayer !== player) return@setOnErrorListener true
            handleCurrentPlayerFailure(player, "Ошибка MediaPlayer: $what/$extra")
            true
        }
    }

    private fun handleCurrentPlayerFailure(failed: MediaPlayer, message: String) {
        if (mediaPlayer !== failed) return
        desiredPlaying = false
        resumeOnFocusGain = false
        releasePlayerOnly()
        abandonAudioFocus()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = message, playbackInstanceId = playbackInstanceId)
    }

    override fun play() {
        resumeOnFocusGain = false
        val mp = mediaPlayer ?: run {
            desiredPlaying = true
            return
        }
        if (!prepared) {
            desiredPlaying = true
            _state.update { it.copy(status = PlaybackStatus.Loading, buffering = true) }
            return
        }
        when (requestAudioFocus()) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                desiredPlaying = true
                outgoingPlayer?.let { runCatching { it.start() } }
                if (syncTransitionActive && syncDeckBPrepared) {
                    syncDeckBPlayer?.let { deckB -> runCatching { if (!deckB.isPlaying) deckB.start() } }
                }
                runCatching {
                    if (_state.value.status == PlaybackStatus.Ended) {
                        mp.seekTo(0)
                    }
                    mp.start()
                    if (outgoingPlayer == null && abs(syncPlaybackRate - 1f) >= 0.001f) {
                        applyPlaybackParams(
                            mp = mp,
                            rate = syncPlaybackRate,
                            preservePitch = syncPreservePitch,
                            isIncoming = true,
                            beforeStart = false,
                            minDelta = 0.001f,
                            minIntervalMs = 0L,
                        )
                    } else if (needsPlaybackParamsReset && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        runCatching {
                            mp.playbackParams = mp.playbackParams.setSpeed(1f).setPitch(1f)
                        }
                        needsPlaybackParamsReset = false
                        lastIncomingRate = 1f
                        lastIncomingPreservePitch = true
                    }
                    applyVolume(mp)
                    outgoingPlayer?.let(::applyVolume)
                    startCrossfade()
                    if (BassMeterBus.isCaptureActive()) {
                        if (visualizer == null) {
                            attachVisualizer(mp, enabled = true)
                        } else {
                            setVisualizerEnabled(true)
                        }
                    } else if (visualizer != null) {
                        releaseVisualizer()
                    }
                    _state.update { it.copy(status = PlaybackStatus.Playing) }
                    startPositionPolling()
                }
            }
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                resumeOnFocusGain = true
                desiredPlaying = false
                _state.update { it.copy(status = PlaybackStatus.Paused, buffering = false) }
            }
            else -> {
                desiredPlaying = false
                _state.update { it.copy(status = PlaybackStatus.Paused, buffering = false) }
            }
        }
    }

    override fun pause() {
        resumeOnFocusGain = false
        pauseInternal()
        abandonAudioFocus()
    }

    private fun pauseInternal() {
        desiredPlaying = false
        fadeJob?.cancel()
        fadeJob = null
        outgoingPlayer?.let { player -> runCatching { if (player.isPlaying) player.pause() } }
        if (syncTransitionActive && syncDeckBPrepared) {
            syncDeckBPlayer?.let { deckB -> runCatching { if (deckB.isPlaying) deckB.pause() } }
        }
        val mp = mediaPlayer ?: return
        if (!prepared) {
            _state.update { it.copy(status = PlaybackStatus.Paused, buffering = false) }
            return
        }
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
            }
            positionJob?.cancel()
            setVisualizerEnabled(false)
            BassMeterBus.reset()
            _state.update { it.copy(status = PlaybackStatus.Paused, buffering = false) }
        }
    }

    override fun stop() {
        desiredPlaying = false
        resumeOnFocusGain = false
        pendingCueInSec = 0f
        pendingSeekSeqGen.incrementAndGet()
        pendingSeek = null
        syncPlaybackRate = 1f
        syncPreservePitch = true
        clearPreload()
        releaseSyncDeckBOnly()
        syncTransitionActive = false
        releasePlayerOnly()
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        abandonAudioFocus()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = playbackInstanceId)
    }

    override fun seekTo(positionSec: Float) {
        finishCrossfade()
        val clamped = positionSec.coerceAtLeast(0f)
        val targetMs = (clamped * 1000f).toLong()
        _state.update { it.copy(positionSec = clamped) }
        val mp = mediaPlayer ?: run {
            pendingSeekSeqGen.incrementAndGet()
            pendingSeek = null
            return
        }
        val cancellingCueSeek = pendingCueSeekInstanceId == playbackInstanceId
        if (cancellingCueSeek) {
            pendingCueSeekInstanceId = -1L
            runCatching { mp.setOnSeekCompleteListener(null) }
        }
        if (!prepared) {
            if (cancellingCueSeek) {
                val dur = runCatching { (mp.duration.coerceAtLeast(0)) / 1000f }.getOrDefault(0f)
                val seq = pendingSeekSeqGen.incrementAndGet()
                pendingSeek = PendingSeekState(seq, targetMs, SystemClock.elapsedRealtime() + 600L)
                runCatching {
                    mp.setOnSeekCompleteListener {
                        if (pendingSeek?.seq == seq) {
                            pendingSeek = null
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        mp.seekTo(targetMs, MediaPlayer.SEEK_CLOSEST)
                    } else {
                        mp.seekTo(targetMs.toInt())
                    }
                }.onFailure {
                    if (pendingSeek?.seq == seq) {
                        pendingSeek = null
                    }
                }
                completePlayerPreparedStart(mp, playbackInstanceId, dur, clamped)
            }
            return
        }
        val seq = pendingSeekSeqGen.incrementAndGet()
        pendingSeek = PendingSeekState(seq, targetMs, SystemClock.elapsedRealtime() + 600L)
        runCatching {
            mp.setOnSeekCompleteListener {
                if (pendingSeek?.seq == seq) {
                    pendingSeek = null
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mp.seekTo(targetMs, MediaPlayer.SEEK_CLOSEST)
            } else {
                mp.seekTo(targetMs.toInt())
            }
        }.onFailure {
            if (pendingSeek?.seq == seq) {
                pendingSeek = null
            }
        }
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        if (!syncTransitionActive) {
            mediaPlayer?.let(::applyVolume)
            outgoingPlayer?.let(::applyVolume)
        }
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        this.normalizeVolume = enabled
        if (!syncTransitionActive) {
            mediaPlayer?.let(::applyVolume)
            outgoingPlayer?.let(::applyVolume)
        }
    }

    override fun setTrackNormalizationGainDb(gainDb: Float) {
        this.activeNormGainDb = if (gainDb.isFinite()) gainDb else 0f
        if (!syncTransitionActive) {
            mediaPlayer?.let(::applyVolume)
        }
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        if (syncTransitionActive) {
            if (muted) {
                mediaPlayer?.let { runCatching { it.setVolume(0f, 0f) } }
                syncDeckBPlayer?.let { runCatching { it.setVolume(0f, 0f) } }
                disableLoudnessEnhancer(activeLoudnessEnhancer)
                disableLoudnessEnhancer(syncDeckBLoudnessEnhancer)
            }
        } else {
            mediaPlayer?.let(::applyVolume)
            outgoingPlayer?.let(::applyVolume)
        }
    }

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
        if (released) return
        val clamped = if (rate.isFinite()) rate.coerceIn(0.5f, 2.0f) else 1f
        syncPlaybackRate = clamped
        syncPreservePitch = preservePitch
        if (outgoingPlayer != null || fadeJob?.isActive == true) return
        val mp = mediaPlayer ?: return
        if (!prepared) return
        val isPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
        if (!isPlaying) return
        val isResetToNormal = abs(clamped - 1.0f) < 0.0005f
        val effectiveMinDelta = if (isResetToNormal) 0.0005f else 0.002f
        val targetPitch = if (preservePitch) 1f else clamped
        val prevPitch = if (lastIncomingPreservePitch) 1f else lastIncomingRate
        if (abs(clamped - lastIncomingRate) < effectiveMinDelta && abs(targetPitch - prevPitch) < effectiveMinDelta) {
            lastIncomingPreservePitch = preservePitch
            return
        }
        applyPlaybackParams(
            mp = mp,
            rate = clamped,
            preservePitch = preservePitch,
            isIncoming = true,
            beforeStart = false,
            minDelta = effectiveMinDelta,
            minIntervalMs = if (isResetToNormal) 0L else 250L,
        )
    }

    override fun exactPositionMs(): Long {
        val pending = pendingSeek
        if (pending != null && SystemClock.elapsedRealtime() < pending.untilMonoMs) {
            return pending.targetMs
        }
        val mp = mediaPlayer
        if (mp != null && prepared) {
            val pos = runCatching { mp.currentPosition.toLong() }.getOrNull()
            if (pos != null && pos >= 0L) return pos
        }
        return (state.value.positionSec * 1000f).toLong()
    }

    override fun release() {
        released = true
        desiredPlaying = false
        resumeOnFocusGain = false
        clearPreload()
        releaseSyncDeckBOnly()
        syncTransitionActive = false
        releasePlayerOnly()
        abandonAudioFocus()
        mainHandler.removeCallbacksAndMessages(null)
        scope.cancel()
    }

    private fun applyVolumeToPlayers() {
        mediaPlayer?.let(::applyVolume)
        outgoingPlayer?.let(::applyVolume)
    }

    private fun applyVolume(mp: MediaPlayer) {
        val isOutgoing = mp === outgoingPlayer
        val factor = if (isOutgoing) outgoingGain else incomingGain
        val normGainDb = if (isOutgoing) outgoingNormGainDb else activeNormGainDb
        val normLinear = if (normalizeVolume) dbToLinearGain(normGainDb) else 1f
        val targetLinear = if (muted) 0f else volumeToGain(volume) * factor * duckGain * normLinear
        val v = targetLinear.coerceIn(0f, 1f)
        runCatching { mp.setVolume(v, v) }
        val residualBoostDb = if (!muted && normalizeVolume && targetLinear > 1.005f) {
            (20.0 * log10(targetLinear.toDouble())).toFloat()
        } else {
            0f
        }
        updateLoudnessEnhancer(mp, isOutgoing = isOutgoing, isSyncDeckB = false, residualBoostDb = residualBoostDb)
    }

    private fun disableLoudnessEnhancer(enhancer: LoudnessEnhancer?) {
        enhancer ?: return
        runCatching {
            enhancer.setTargetGain(0)
            enhancer.enabled = false
        }
    }

    private fun releaseLoudnessEnhancer(enhancer: LoudnessEnhancer?) {
        enhancer ?: return
        runCatching { enhancer.enabled = false }
        runCatching { enhancer.release() }
    }

    private fun updateLoudnessEnhancer(
        mp: MediaPlayer,
        isOutgoing: Boolean,
        isSyncDeckB: Boolean,
        residualBoostDb: Float,
    ) {
        val existing = when {
            isSyncDeckB -> syncDeckBLoudnessEnhancer
            isOutgoing -> outgoingLoudnessEnhancer
            else -> activeLoudnessEnhancer
        }
        if (!normalizeVolume || muted || residualBoostDb <= 0.05f) {
            disableLoudnessEnhancer(existing)
            return
        }
        val enhancer = existing ?: runCatching {
            val sessionId = mp.audioSessionId
            if (sessionId == 0) return@runCatching null
            LoudnessEnhancer(sessionId)
        }.getOrNull()?.also { created ->
            when {
                isSyncDeckB -> syncDeckBLoudnessEnhancer = created
                isOutgoing -> outgoingLoudnessEnhancer = created
                else -> activeLoudnessEnhancer = created
            }
        } ?: return
        val targetMb = (residualBoostDb * 100f).roundToInt().coerceIn(0, 600)
        runCatching {
            enhancer.setTargetGain(targetMb)
            if (!enhancer.enabled) enhancer.enabled = true
        }
    }

    private fun audioManager(): AudioManager? =
        PlatformAssetStorage.contextOrNull()?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun requestAudioFocus(): Int {
        if (hasAudioFocus) {
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val manager = audioManager() ?: return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(audioFocusChangeListener, mainHandler)
                .build()
                .also { audioFocusRequest = it }
            manager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return result
    }

    private fun abandonAudioFocus() {
        hasAudioFocus = false
        if (duckGain != 1f) {
            duckGain = 1f
            applyVolumeToPlayers()
        }
        val manager = audioManager() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { request ->
                manager.abandonAudioFocusRequest(request)
                audioFocusRequest = null
            }
        } else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        if (released) return
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                duckGain = DUCK_GAIN
                applyVolumeToPlayers()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                duckGain = 1f
                applyVolumeToPlayers()
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    play()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                if (_state.value.status != PlaybackStatus.Ended &&
                    (desiredPlaying || _state.value.status == PlaybackStatus.Playing)
                ) {
                    resumeOnFocusGain = true
                    pauseInternal()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                duckGain = 1f
                hasAudioFocus = false
                if (_state.value.status != PlaybackStatus.Ended) {
                    pauseInternal()
                }
                abandonAudioFocus()
            }
        }
    }

    private fun startCrossfade() {
        val incoming = mediaPlayer ?: return
        val outgoing = outgoingPlayer ?: return
        fadeJob?.cancel()
        val elapsedBeforeStart = fadeElapsedMs
        val startedAtMs = SystemClock.elapsedRealtime()
        fadeJob = scope.launch {
            while (isActive && mediaPlayer === incoming && outgoingPlayer === outgoing) {
                fadeElapsedMs = elapsedBeforeStart + SystemClock.elapsedRealtime() - startedAtMs
                val progress = (fadeElapsedMs.toFloat() / fadeDurationMs).coerceIn(0f, 1f)
                applyCrossfadeProgress(progress)
                if (progress >= 1f) {
                    finishCrossfade()
                    return@launch
                }
                delay(25L)
            }
        }
    }

    private fun applyCrossfadeProgress(progress: Float) {
        val outgoing = outgoingPlayer ?: return
        val incoming = mediaPlayer ?: return
        if (!fadeDjMode) {
            incomingGain = progress
            outgoingGain = 1f - progress
            val pairHeadroom = crossfadePairHeadroom(outgoingGain, incomingGain)
            incomingGain *= pairHeadroom
            outgoingGain *= pairHeadroom
            applyVolume(incoming)
            applyVolume(outgoing)
            return
        }
        if (fadeDjSettings.engineVersion == DjEngineVersion.V1) {
            incomingGain = transitionGainV1(incomingEqualizer, progress, incoming = true)
            outgoingGain = transitionGainV1(outgoingEqualizer, progress, incoming = false)
            val pairHeadroom = crossfadePairHeadroom(outgoingGain, incomingGain)
            incomingGain *= pairHeadroom
            outgoingGain *= pairHeadroom
            applyVolume(incoming)
            applyVolume(outgoing)
            return
        }

        val liveIncomingBpm = DjTelemetryBus.detectedBpm.takeIf { it > 20f && DjTelemetryBus.bpmConfidence >= 0.30f }
        val resolvedIncomingBpm = fadeIncomingBpm ?: liveIncomingBpm
        var pair = DjMixEvaluator.evaluate(
            settings = fadeDjSettings,
            progress = progress,
            outgoingBpm = fadeOutgoingBpm,
            incomingBpm = resolvedIncomingBpm,
            quantizedSwapPoint = fadeQuantizedSwapPoint,
            incomingGainTrim = fadeIncomingGainTrim,
        )
        if (!incomingTrimLatched && fadeDjSettings.autoGainMatch &&
            progress >= 0.35f && pair.incoming.volume >= 0.65f && DjTelemetryBus.recentRms > 0.005f
        ) {
            val outRms = DjTelemetryBus.lastOutgoingRms
            val inRms = DjTelemetryBus.recentRms
            if (outRms != null && outRms > 1e-4f) {
                fadeIncomingGainTrim = DjMixEvaluator.computeAutoGainTrim(outRms, inRms)
                incomingTrimLatched = true
                pair = DjMixEvaluator.evaluate(
                    settings = fadeDjSettings,
                    progress = progress,
                    outgoingBpm = fadeOutgoingBpm,
                    incomingBpm = resolvedIncomingBpm,
                    quantizedSwapPoint = fadeQuantizedSwapPoint,
                    incomingGainTrim = fadeIncomingGainTrim,
                )
            }
        }
        DjTelemetryBus.onTransitionState(
            active = true,
            progress = progress,
            style = fadeDjSettings.transitionStyle,
        )

        incomingGain = if (incomingEqualizer != null) {
            val headroom = applyDjBandsToEqualizer(incomingEqualizer!!, pair.incoming)
            pair.incoming.volume * headroom
        } else {
            pair.incoming.weightedScalarGain()
        }
        outgoingGain = if (outgoingEqualizer != null) {
            val headroom = applyDjBandsToEqualizer(outgoingEqualizer!!, pair.outgoing)
            pair.outgoing.volume * headroom
        } else {
            pair.outgoing.weightedScalarGain()
        }
        val pairHeadroom = crossfadePairHeadroom(outgoingGain, incomingGain)
        incomingGain *= pairHeadroom
        outgoingGain *= pairHeadroom
        applyVolume(incoming)
        applyVolume(outgoing)
        applyPlaybackParams(incoming, pair.incoming.playbackRate, pair.incoming.preservePitch, isIncoming = true)
        applyPlaybackParams(outgoing, pair.outgoing.playbackRate, pair.outgoing.preservePitch, isIncoming = false)
    }

    private fun transitionGainV1(equalizer: CachedEqualizer?, progress: Float, incoming: Boolean): Float {
        val (low, mid, high) = if (incoming) {
            DjCrossover.incomingGains(progress)
        } else {
            DjCrossover.outgoingGains(progress)
        }
        val gain = max(low, max(mid, high))
        if (equalizer == null || equalizer.bandCount <= 0) {
            return if (incoming) {
                DjCrossover.incomingWeightedGain(progress)
            } else {
                DjCrossover.outgoingWeightedGain(progress)
            }
        }
        val targetMb = equalizer.scratchTargetMb
        for (band in 0 until equalizer.bandCount) {
            val frequencyHz = equalizer.centerFreqsHz[band]
            val bandGain = when {
                frequencyHz < DjCrossover.LOW_SPLIT_HZ -> low
                frequencyHz < DjCrossover.HIGH_SPLIT_HZ -> mid
                else -> high
            }
            val relativeGain = if (gain > 0f) bandGain / gain else 0f
            val level = if (relativeGain > 0f) (2_000f * log10(relativeGain)).toInt() else equalizer.minMb
            targetMb[band] = level.coerceIn(equalizer.minMb, equalizer.maxMb).toShort()
        }
        equalizer.applyBands(targetMb, headroom = 1f)
        return gain
    }

    private fun applyDjBandsToEqualizer(eq: CachedEqualizer, frame: DjDeckDspFrame): Float {
        val bandCount = eq.bandCount
        if (bandCount <= 0) return 1f
        val bandGains = eq.scratchBandGains
        var maxBandGain = 1f
        for (i in 0 until bandCount) {
            val centerHz = eq.centerFreqsHz[i]
            val baseGain = when {
                centerHz < frame.lowCrossHz -> frame.lowGain
                centerHz < frame.highCrossHz -> frame.midGain
                else -> frame.highGain
            }
            val combined = baseGain * computeColorFilterGain(centerHz, frame)
            bandGains[i] = combined
            if (combined > maxBandGain) maxBandGain = combined
        }
        val headroom = if (maxBandGain > 1.0f) 1f / maxBandGain else 1f
        val targetMb = eq.scratchTargetMb
        for (i in 0 until bandCount) {
            val combined = bandGains[i]
            val mb = if (combined > 1e-4f) {
                (2_000f * log10(combined)).toInt()
            } else {
                eq.minMb
            }
            targetMb[i] = mb.coerceIn(eq.minMb, eq.maxMb).toShort()
        }
        return eq.applyBands(targetMb, headroom = headroom)
    }

    private fun computeColorFilterGain(centerHz: Float, frame: DjDeckDspFrame): Float {
        if (frame.filterMode == DjDeckFilterMode.Bypass) return 1f
        val cutoff = frame.filterCutoffHz.coerceAtLeast(20f)
        val q = frame.filterQ.coerceIn(0.5f, 3.0f)
        val r = (centerHz / cutoff).coerceAtLeast(1e-3f)
        val r2 = r * r
        val oneMinusR2 = 1f - r2
        val rOverQ = r / q
        val denom = sqrt(oneMinusR2 * oneMinusR2 + rOverQ * rOverQ).coerceAtLeast(1e-4f)
        return when (frame.filterMode) {
            DjDeckFilterMode.Bypass -> 1f
            DjDeckFilterMode.HighPass -> {
                var mag = r2 / denom
                if (frame.filterOrder24Db && r < 1f) {
                    val bwDenom = sqrt(oneMinusR2 * oneMinusR2 + 2f * r2).coerceAtLeast(1e-4f)
                    mag *= (r2 / bwDenom)
                }
                mag.coerceIn(0f, 1.4f)
            }
            DjDeckFilterMode.LowPass -> {
                var mag = 1f / denom
                if (frame.filterOrder24Db && r > 1f) {
                    val bwDenom = sqrt(oneMinusR2 * oneMinusR2 + 2f * r2).coerceAtLeast(1e-4f)
                    mag *= (1f / bwDenom)
                }
                mag.coerceIn(0f, 1.4f)
            }
            DjDeckFilterMode.BandPass -> {
                val mag = rOverQ / denom
                val shaped = if (frame.filterOrder24Db) mag * mag else mag
                shaped.coerceIn(0f, 1.4f)
            }
        }
    }

    private fun applyPlaybackParams(
        mp: MediaPlayer,
        rate: Float,
        preservePitch: Boolean,
        isIncoming: Boolean,
        beforeStart: Boolean = false,
        minDelta: Float = 0.015f,
        minIntervalMs: Long = 100L,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val speed = rate.coerceIn(0.25f, 2.0f)
        val prevRate = if (isIncoming) lastIncomingRate else lastOutgoingRate
        val prevPreserve = if (isIncoming) lastIncomingPreservePitch else lastOutgoingPreservePitch
        val pitch = if (preservePitch) 1f else speed
        val prevPitch = if (prevPreserve) 1f else prevRate
        if (abs(speed - prevRate) < minDelta && abs(pitch - prevPitch) < minDelta) return
        val nowMs = SystemClock.elapsedRealtime()
        val prevMs = if (isIncoming) lastIncomingPlaybackParamsMs else lastOutgoingPlaybackParamsMs
        if (!beforeStart && minIntervalMs > 0L && prevMs != 0L && nowMs - prevMs < minIntervalMs) return
        runCatching {
            if (!beforeStart && !mp.isPlaying) return
            mp.playbackParams = mp.playbackParams.setSpeed(speed).setPitch(pitch)
            if (isIncoming) {
                lastIncomingRate = speed
                lastIncomingPreservePitch = preservePitch
                lastIncomingPlaybackParamsMs = nowMs
                needsPlaybackParamsReset = abs(speed - 1f) >= 0.001f || abs(pitch - 1f) >= 0.001f
            } else {
                lastOutgoingRate = speed
                lastOutgoingPreservePitch = preservePitch
                lastOutgoingPlaybackParamsMs = nowMs
            }
        }
    }

    private fun restorePlaybackParams(mp: MediaPlayer?) {
        if (mp == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (!needsPlaybackParamsReset) return
        val isPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
        if (isPlaying) {
            runCatching {
                mp.playbackParams = mp.playbackParams.setSpeed(1f).setPitch(1f)
                needsPlaybackParamsReset = false
                lastIncomingRate = 1f
                lastIncomingPreservePitch = true
            }
        } else {
            needsPlaybackParamsReset = true
        }
    }

    private fun createTransitionEqualizer(player: MediaPlayer): CachedEqualizer? {
        val equalizer = runCatching { Equalizer(0, player.audioSessionId) }.getOrNull() ?: return null
        return try {
            equalizer.enabled = true
            CachedEqualizer(equalizer)
        } catch (_: Exception) {
            runCatching { equalizer.release() }
            null
        }
    }

    private fun finishCrossfade() {
        fadeJob?.cancel()
        fadeJob = null
        val outgoing = outgoingPlayer
        outgoingPlayer = null
        outgoingEqualizer?.release()
        outgoingEqualizer = null
        releaseLoudnessEnhancer(outgoingLoudnessEnhancer)
        outgoingLoudnessEnhancer = null
        outgoingNormGainDb = 0f
        val keptIncoming = incomingEqualizer
        incomingEqualizer = null
        if (djMixEnabled && keptIncoming != null && mediaPlayer != null) {
            keptIncoming.resetFlat()
            activeEqualizer?.release()
            activeEqualizer = keptIncoming
        } else {
            keptIncoming?.release()
        }
        outgoing?.let(::releaseMediaPlayer)
        lastIncomingRate = 1f
        lastIncomingPreservePitch = true
        lastIncomingPlaybackParamsMs = 0L
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = true
        lastOutgoingPlaybackParamsMs = 0L
        val current = mediaPlayer
        if (current != null && abs(syncPlaybackRate - 1f) >= 0.001f) {
            if (prepared && runCatching { current.isPlaying }.getOrDefault(false)) {
                applyPlaybackParams(
                    mp = current,
                    rate = syncPlaybackRate,
                    preservePitch = syncPreservePitch,
                    isIncoming = true,
                    beforeStart = false,
                    minDelta = 0.001f,
                    minIntervalMs = 0L,
                )
            }
        } else {
            restorePlaybackParams(current)
        }
        fadeIncomingBpm = null
        incomingGain = 1f
        outgoingGain = 1f
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        mediaPlayer?.let(::applyVolume)
    }

    private fun startPositionPolling() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive) {
                delay(250L)
                val mp = mediaPlayer ?: break
                if (!prepared) continue
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                if (!playing) continue
                if (!BassMeterBus.isCaptureActive()) {
                    if (visualizer != null) {
                        releaseVisualizer()
                        BassMeterBus.reset()
                    }
                } else if (visualizer == null &&
                    !visualizerPermanentlyDisabled &&
                    visualizerRetryFailures < MAX_VISUALIZER_RETRIES
                ) {
                    val nowMs = System.currentTimeMillis()
                    val backoffMs = visualizerRetryBackoffMs(visualizerRetryFailures)
                    if (nowMs - lastVisualizerRetryMs >= backoffMs) {
                        lastVisualizerRetryMs = nowMs
                        attachVisualizer(mp, enabled = true)
                    }
                }
                val pos = runCatching { mp.currentPosition / 1000f }.getOrDefault(0f)
                val dur = runCatching { mp.duration / 1000f }.getOrDefault(0f)
                _state.update { cur ->
                    cur.copy(
                        positionSec = pos,
                        durationSec = if (dur > 0f) dur else cur.durationSec,
                    )
                }
            }
        }
    }

    private fun visualizerRetryBackoffMs(failures: Int): Long = when (failures) {
        0 -> 2_000L
        1 -> 4_000L
        2 -> 8_000L
        3 -> 16_000L
        else -> 30_000L
    }

    private fun resetVisualizerRetryState() {
        visualizerRetryFailures = 0
        visualizerPermanentlyDisabled = false
        lastVisualizerRetryMs = 0L
    }

    private fun attachVisualizer(mp: MediaPlayer, enabled: Boolean) {
        if (visualizerPermanentlyDisabled) return
        releaseVisualizer()
        var createdVis: Visualizer? = null
        try {
            val sessionId = mp.audioSessionId
            if (sessionId == 0) return
            val vis = Visualizer(sessionId)
            createdVis = vis
            val range = Visualizer.getCaptureSizeRange()
            val maxSize = range.getOrElse(1) { 1024 }
            val minSize = range.getOrElse(0) { 128 }
            val captureSize = 1024.coerceIn(minSize, maxSize)
            vis.captureSize = captureSize
            runCatching { vis.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED }
            val captureRate = Visualizer.getMaxCaptureRate().coerceAtLeast(1000)
            val callbackState = VisualizerCallbackState()
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (waveform == null || waveform.isEmpty() || !desiredPlaying || !BassMeterBus.isCaptureActive()) {
                            return
                        }
                        val nowNanos = System.nanoTime()
                        val prevNanos = callbackState.lastWaveformNanos
                        val elapsedSec = if (prevNanos > 0L) {
                            ((nowNanos - prevNanos) / 1_000_000_000.0).toFloat().coerceIn(0.004f, 0.5f)
                        } else {
                            null
                        }
                        callbackState.lastWaveformNanos = nowNanos
                        val sr = (samplingRate / 1000f).let { if (it < 8_000f) 44_100f else it }
                        var meter = callbackState.bassMeter
                        if (meter == null || kotlin.math.abs(callbackState.bassMeterSampleRate - sr) > 1f) {
                            meter = BassMeter(sampleRate = sr, channels = 1, blockSize = waveform.size)
                            callbackState.bassMeter = meter
                            callbackState.bassMeterSampleRate = sr
                        }
                        if (callbackState.waveformScratch.size < waveform.size) {
                            callbackState.waveformScratch = FloatArray(waveform.size)
                        }
                        val dst = callbackState.waveformScratch
                        for (i in waveform.indices) {
                            dst[i] = ((waveform[i].toInt() and 0xFF) - 128) / 128f
                        }
                        meter.processFloatBuffer(dst, frames = waveform.size, dtSecOverride = elapsedSec)
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int,
                    ) = Unit
                },
                captureRate,
                true,
                false,
            )
            vis.enabled = enabled
            visualizer = vis
            visualizerRetryFailures = 0
        } catch (t: Throwable) {
            createdVis?.let { v ->
                runCatching { v.enabled = false }
                runCatching { v.setDataCaptureListener(null, 0, false, false) }
                runCatching { v.release() }
            }
            if (t is SecurityException || t is UnsupportedOperationException) {
                visualizerPermanentlyDisabled = true
            } else {
                visualizerRetryFailures = (visualizerRetryFailures + 1).coerceAtMost(MAX_VISUALIZER_RETRIES)
            }
        }
    }

    private fun setVisualizerEnabled(enabled: Boolean) {
        visualizer?.let { vis ->
            runCatching { vis.enabled = enabled }
        }
    }

    private fun releaseVisualizer() {
        visualizer?.let { vis ->
            runCatching { vis.enabled = false }
            runCatching { vis.setDataCaptureListener(null, 0, false, false) }
            runCatching { vis.release() }
        }
        visualizer = null
    }

    override fun prepareSyncDeckB(url: String, cueInSec: Float, expectFlac: Boolean) {
        prepareSyncDeckB(url = url, cueInSec = cueInSec, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun prepareSyncDeckB(
        url: String,
        cueInSec: Float,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        if (released || url.isBlank()) return
        releaseSyncDeckBOnly()
        syncDeckBNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        syncTransitionActive = false
        val deckBGen = ++syncDeckBGen
        syncDeckBPrepared = false
        syncDeckBPendingStart = false
        lastIncomingRate = 1f
        lastIncomingPreservePitch = true
        lastIncomingPlaybackParamsMs = 0L
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = true
        lastOutgoingPlaybackParamsMs = 0L

        if (activeEqualizer == null) {
            mediaPlayer?.let { deckA ->
                activeEqualizer = createTransitionEqualizer(deckA)
            }
        }

        val mp = mediaPlayerFactory()
        syncDeckBPlayer = mp
        try {
            PlatformAssetStorage.contextOrNull()?.let { ctx ->
                runCatching { mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK) }
            }
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(url)
            mp.setVolume(0f, 0f)
            mp.setOnErrorListener { player, _, _ ->
                if (syncDeckBPlayer === player && syncDeckBGen == deckBGen) {
                    releaseSyncDeckBOnly()
                }
                true
            }
            mp.setOnPreparedListener { player ->
                val handlePrepared = {
                    if (!released && syncDeckBPlayer === player && syncDeckBGen == deckBGen) {
                        onSyncDeckBPrepared(player, deckBGen, cueInSec)
                    }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    handlePrepared()
                } else {
                    mainHandler.post(handlePrepared)
                }
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            if (syncDeckBPlayer === mp) {
                releaseSyncDeckBOnly()
            } else {
                releaseMediaPlayer(mp)
            }
        }
    }

    private fun onSyncDeckBPrepared(player: MediaPlayer, deckBGen: Long, cueInSec: Float) {
        if (released || syncDeckBPlayer !== player || syncDeckBGen != deckBGen) return
        runCatching { player.setVolume(0f, 0f) }
        if (syncDeckBEqualizer == null) {
            syncDeckBEqualizer = createTransitionEqualizer(player)
        }
        if (activeEqualizer == null) {
            mediaPlayer?.let { deckA ->
                activeEqualizer = createTransitionEqualizer(deckA)
            }
        }
        val dur = (player.duration.coerceAtLeast(0)) / 1000f
        val clampedCue = if (cueInSec.isFinite() && cueInSec > 0.05f) {
            if (dur > 0f) {
                cueInSec.coerceIn(0f, (dur - 1f).coerceAtLeast(0f))
            } else {
                cueInSec.coerceIn(0f, 360f)
            }
        } else {
            0f
        }
        if (clampedCue > 0.05f) {
            var seekHandled = false
            fun completeSeek() {
                if (seekHandled || released || syncDeckBPlayer !== player || syncDeckBGen != deckBGen) return
                seekHandled = true
                runCatching { player.setOnSeekCompleteListener(null) }
                syncDeckBPrepared = true
                if (syncDeckBPendingStart) {
                    startSyncDeckBNow(player, deckBGen)
                }
            }
            player.setOnSeekCompleteListener {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    completeSeek()
                } else {
                    mainHandler.post { completeSeek() }
                }
            }
            scope.launch {
                delay(1_500L)
                completeSeek()
            }
            val seekStarted = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    player.seekTo((clampedCue * 1000f).toLong(), MediaPlayer.SEEK_CLOSEST)
                } else {
                    player.seekTo((clampedCue * 1000f).toInt())
                }
                true
            }.getOrDefault(false)
            if (!seekStarted) {
                completeSeek()
            }
            return
        }
        syncDeckBPrepared = true
        if (syncDeckBPendingStart) {
            startSyncDeckBNow(player, deckBGen)
        }
    }

    override fun startSyncDeckB() {
        if (released) return
        val deckB = syncDeckBPlayer ?: return
        syncDeckBPendingStart = true
        syncTransitionActive = true
        if (syncDeckBPrepared) {
            startSyncDeckBNow(deckB, syncDeckBGen)
        }
    }

    private fun startSyncDeckBNow(deckB: MediaPlayer, deckBGen: Long) {
        if (released || syncDeckBPlayer !== deckB || syncDeckBGen != deckBGen || !syncDeckBPrepared) return
        syncDeckBPendingStart = false
        syncTransitionActive = true
        runCatching {
            deckB.setVolume(0f, 0f)
            if (!deckB.isPlaying) {
                deckB.start()
            }
        }
    }

    override fun applySyncTransitionFrame(
        outgoing: DjDeckDspFrame,
        incoming: DjDeckDspFrame,
        outgoingRateMultiplier: Float,
        incomingRateMultiplier: Float,
        incomingGainTrim: Float,
    ) {
        if (released) return
        syncTransitionActive = true
        val safeTrim = if (incomingGainTrim.isFinite()) incomingGainTrim.coerceIn(0.5f, 2.0f) else 1f
        val headroom = crossfadePairHeadroom(outgoing.weightedScalarGain(), incoming.weightedScalarGain() * safeTrim)
        val baseGain = if (muted) 0f else volumeToGain(volume) * duckGain

        val deckA = mediaPlayer
        if (deckA != null) {
            val outEq = activeEqualizer
            val outScalar = if (outEq != null) {
                val eqHeadroom = applyDjBandsToEqualizer(outEq, outgoing)
                outgoing.volume * eqHeadroom
            } else {
                outgoing.weightedScalarGain()
            }
            val outNorm = if (normalizeVolume) dbToLinearGain(activeNormGainDb) else 1f
            val deckATarget = baseGain * outScalar * headroom * outNorm
            val deckAVol = deckATarget.coerceIn(0f, 1f)
            runCatching { deckA.setVolume(deckAVol, deckAVol) }
            val outBoostDb = if (!muted && normalizeVolume && deckATarget > 1.005f) {
                (20.0 * log10(deckATarget.toDouble())).toFloat()
            } else {
                0f
            }
            updateLoudnessEnhancer(deckA, isOutgoing = false, isSyncDeckB = false, residualBoostDb = outBoostDb)
            val outMult = if (outgoingRateMultiplier.isFinite()) outgoingRateMultiplier else 1f
            applyPlaybackParams(
                mp = deckA,
                rate = (outgoing.playbackRate * outMult).coerceIn(0.5f, 2.0f),
                preservePitch = outgoing.preservePitch,
                isIncoming = false,
            )
        }

        val deckB = syncDeckBPlayer
        if (deckB != null && syncDeckBPrepared) {
            val inEq = syncDeckBEqualizer
            val inScalar = if (inEq != null) {
                val eqHeadroom = applyDjBandsToEqualizer(inEq, incoming)
                incoming.volume * eqHeadroom
            } else {
                incoming.weightedScalarGain()
            }
            val inNorm = if (normalizeVolume) dbToLinearGain(syncDeckBNormGainDb) else 1f
            val deckBTarget = baseGain * inScalar * safeTrim * headroom * inNorm
            val deckBVol = deckBTarget.coerceIn(0f, 1f)
            runCatching { deckB.setVolume(deckBVol, deckBVol) }
            val inBoostDb = if (!muted && normalizeVolume && deckBTarget > 1.005f) {
                (20.0 * log10(deckBTarget.toDouble())).toFloat()
            } else {
                0f
            }
            updateLoudnessEnhancer(deckB, isOutgoing = false, isSyncDeckB = true, residualBoostDb = inBoostDb)
            val inMult = if (incomingRateMultiplier.isFinite()) incomingRateMultiplier else 1f
            applyPlaybackParams(
                mp = deckB,
                rate = (incoming.playbackRate * inMult).coerceIn(0.5f, 2.0f),
                preservePitch = incoming.preservePitch,
                isIncoming = true,
            )
        }
    }

    override fun completeSyncTransition() {
        if (released) return
        syncTransitionActive = false
        syncDeckBPendingStart = false
        val newDeckA = syncDeckBPlayer
        val newEqA = syncDeckBEqualizer
        val newEnhancerA = syncDeckBLoudnessEnhancer
        val newNormDb = syncDeckBNormGainDb
        val newPrepared = syncDeckBPrepared
        syncDeckBGen++
        syncDeckBPlayer = null
        syncDeckBEqualizer = null
        syncDeckBLoudnessEnhancer = null
        syncDeckBNormGainDb = 0f
        syncDeckBPrepared = false

        if (newDeckA == null) {
            restoreDeckAAfterSyncCancel()
            return
        }

        positionJob?.cancel()
        positionJob = null
        finishCrossfade()
        releaseVisualizer()
        resetVisualizerRetryState()
        BassMeterBus.reset()
        activeEqualizer?.release()
        activeEqualizer = null
        releaseLoudnessEnhancer(activeLoudnessEnhancer)
        activeLoudnessEnhancer = null
        val oldDeckA = mediaPlayer
        mediaPlayer = null
        oldDeckA?.let { old ->
            runCatching { old.setOnSeekCompleteListener(null) }
            releaseMediaPlayer(old)
        }

        val instanceId = ++playbackInstanceId
        mediaPlayer = newDeckA
        prepared = newPrepared
        newEqA?.resetFlat()
        activeEqualizer = newEqA
        activeLoudnessEnhancer = newEnhancerA
        activeNormGainDb = newNormDb
        syncPlaybackRate = 1f
        syncPreservePitch = true
        lastIncomingRate = 1f
        lastIncomingPreservePitch = true
        lastIncomingPlaybackParamsMs = 0L
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = true
        lastOutgoingPlaybackParamsMs = 0L
        incomingGain = 1f
        outgoingGain = 1f

        if (newPrepared) {
            if (desiredPlaying && !runCatching { newDeckA.isPlaying }.getOrDefault(false)) {
                runCatching { newDeckA.start() }
            }
            val isPlayingNow = runCatching { newDeckA.isPlaying }.getOrDefault(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && isPlayingNow) {
                runCatching {
                    newDeckA.playbackParams = newDeckA.playbackParams.setSpeed(1f).setPitch(1f)
                    needsPlaybackParamsReset = false
                }.onFailure {
                    needsPlaybackParamsReset = true
                }
            } else {
                needsPlaybackParamsReset = true
            }
            applyVolume(newDeckA)
            installPlayerListeners(newDeckA)
            if (BassMeterBus.isCaptureActive()) {
                attachVisualizer(newDeckA, enabled = desiredPlaying)
            }
            val pos = runCatching { newDeckA.currentPosition / 1000f }.getOrDefault(0f).coerceAtLeast(0f)
            val dur = runCatching { newDeckA.duration / 1000f }.getOrDefault(0f).coerceAtLeast(0f)
            _state.value = AudioPlaybackState(
                status = if (isPlayingNow) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = pos,
                durationSec = dur,
                buffering = false,
                playbackInstanceId = instanceId,
            )
            if (isPlayingNow) {
                startPositionPolling()
            }
        } else {
            needsPlaybackParamsReset = false
            applyVolume(newDeckA)
            installPlayerListeners(newDeckA)
            newDeckA.setOnPreparedListener { player ->
                onPlayerPrepared(player, instanceId)
            }
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Loading,
                buffering = desiredPlaying,
                playbackInstanceId = instanceId,
            )
        }
    }

    override fun cancelSyncTransition(keepIncoming: Boolean) {
        if (released) return
        if (keepIncoming) {
            completeSyncTransition()
            return
        }
        syncTransitionActive = false
        releaseSyncDeckBOnly()
        restoreDeckAAfterSyncCancel()
    }

    private fun restoreDeckAAfterSyncCancel() {
        activeEqualizer?.resetFlat()
        syncPlaybackRate = 1f
        syncPreservePitch = true
        lastIncomingRate = 1f
        lastIncomingPreservePitch = true
        lastIncomingPlaybackParamsMs = 0L
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = true
        lastOutgoingPlaybackParamsMs = 0L
        incomingGain = 1f
        outgoingGain = 1f
        mediaPlayer?.let { deckA ->
            val isPlayingNow = prepared && runCatching { deckA.isPlaying }.getOrDefault(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && isPlayingNow) {
                runCatching {
                    deckA.playbackParams = deckA.playbackParams.setSpeed(1f).setPitch(1f)
                    needsPlaybackParamsReset = false
                }.onFailure {
                    needsPlaybackParamsReset = true
                }
            } else {
                needsPlaybackParamsReset = true
            }
            applyVolume(deckA)
        }
    }

    private fun releaseSyncDeckBOnly() {
        syncDeckBGen++
        syncDeckBPrepared = false
        syncDeckBPendingStart = false
        syncDeckBEqualizer?.release()
        syncDeckBEqualizer = null
        releaseLoudnessEnhancer(syncDeckBLoudnessEnhancer)
        syncDeckBLoudnessEnhancer = null
        syncDeckBNormGainDb = 0f
        val oldDeckB = syncDeckBPlayer
        syncDeckBPlayer = null
        oldDeckB?.let(::releaseMediaPlayer)
    }

    private fun releasePlayerOnly() {
        positionJob?.cancel()
        positionJob = null
        finishCrossfade()
        activeEqualizer?.release()
        activeEqualizer = null
        releaseLoudnessEnhancer(activeLoudnessEnhancer)
        activeLoudnessEnhancer = null
        prepared = false
        pendingCueSeekInstanceId = -1L
        pendingSeekSeqGen.incrementAndGet()
        pendingSeek = null
        releaseVisualizer()
        resetVisualizerRetryState()
        BassMeterBus.reset()
        val current = mediaPlayer
        mediaPlayer = null
        needsPlaybackParamsReset = false
        current?.let { player ->
            runCatching { player.setOnSeekCompleteListener(null) }
            releaseMediaPlayer(player)
        }
    }

    private fun releaseMediaPlayer(player: MediaPlayer) {
        runCatching { player.setOnPreparedListener(null) }
        runCatching { player.setOnSeekCompleteListener(null) }
        runCatching { player.setOnCompletionListener(null) }
        runCatching { player.setOnErrorListener(null) }
        runCatching { player.setOnInfoListener(null) }
        runCatching { player.setOnBufferingUpdateListener(null) }
        runCatching { player.reset() }
        runCatching { player.release() }
    }
}
