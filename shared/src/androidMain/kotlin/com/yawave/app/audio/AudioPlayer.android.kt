package com.yawave.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.yawave.app.ui.assets.PlatformAssetStorage
import kotlin.math.log10
import kotlin.math.max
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
    private var incomingGain = 1f
    private var outgoingGain = 1f
    private var incomingEqualizer: Equalizer? = null
    private var outgoingEqualizer: Equalizer? = null
    private var visualizer: Visualizer? = null
    private var bassMeter: BassMeter? = null
    private var bassMeterSampleRate: Float = 0f
    private var lastWaveformNanos: Long = 0L
    private var lastVisualizerRetryMs: Long = 0L
    private var waveformScratch: FloatArray = FloatArray(1024)
    private var prepared = false
    private var desiredPlaying = false
    private var playbackInstanceId = 0L
    private var volume = 0.8f
    private var loudness = AudioLoudness.Square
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

    private companion object {
        const val DUCK_GAIN = 0.2f
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        releasePlayerOnly()
        preparePlayer(url, autoPlay)
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        val current = mediaPlayer
        if (!prepared || current == null || !runCatching { current.isPlaying }.getOrDefault(false) ||
            !durationSec.isFinite() || durationSec <= 0f
        ) {
            load(url, userAgent, autoPlay = true, expectFlac = expectFlac)
            return
        }
        finishCrossfade()
        positionJob?.cancel()
        positionJob = null
        releaseVisualizer()
        BassMeterBus.reset()
        outgoingPlayer = current
        current.setOnCompletionListener { player ->
            if (outgoingPlayer === player) finishCrossfade()
        }
        current.setOnErrorListener { player, _, _ ->
            if (outgoingPlayer === player) finishCrossfade()
            true
        }
        fadeDurationMs = (durationSec.coerceIn(0.5f, 12f) * 1000f).toLong()
        fadeElapsedMs = 0L
        fadeDjMode = djMode
        incomingGain = 0f
        preparePlayer(url, autoPlay = true)
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean) {
        if (released || url.isBlank() || url == preloadedUrl) return
        clearPreload()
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
        if (mediaPlayer !== player) return
        prepared = true
        val dur = (player.duration.coerceAtLeast(0)) / 1000f
        if (outgoingPlayer != null && fadeDjMode) {
            incomingEqualizer = createTransitionEqualizer(player)
            outgoingEqualizer = outgoingPlayer?.let(::createTransitionEqualizer)
        }
        applyCrossfadeProgress(0f)
        if (desiredPlaying) {
            when (requestAudioFocus()) {
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                    applyVolume(player)
                    outgoingPlayer?.let(::applyVolume)
                    player.start()
                    startCrossfade()
                    if (BassMeterBus.captureEnabled) {
                        attachVisualizer(player, enabled = true)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Playing,
                        positionSec = 0f,
                        durationSec = dur,
                        playbackInstanceId = instanceId,
                    )
                    startPositionPolling()
                }
                AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                    resumeOnFocusGain = true
                    desiredPlaying = false
                    outgoingPlayer?.let { outgoing -> runCatching { if (outgoing.isPlaying) outgoing.pause() } }
                    if (BassMeterBus.captureEnabled) {
                        attachVisualizer(player, enabled = false)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Paused,
                        positionSec = 0f,
                        durationSec = dur,
                        playbackInstanceId = instanceId,
                    )
                }
                else -> {
                    desiredPlaying = false
                    outgoingPlayer?.let { outgoing -> runCatching { if (outgoing.isPlaying) outgoing.pause() } }
                    if (BassMeterBus.captureEnabled) {
                        attachVisualizer(player, enabled = false)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Paused,
                        positionSec = 0f,
                        durationSec = dur,
                        playbackInstanceId = instanceId,
                    )
                }
            }
        } else {
            if (BassMeterBus.captureEnabled) {
                attachVisualizer(player, enabled = false)
            }
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Paused,
                positionSec = 0f,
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
                runCatching {
                    if (_state.value.status == PlaybackStatus.Ended) {
                        mp.seekTo(0)
                    }
                    mp.start()
                    applyVolume(mp)
                    outgoingPlayer?.let(::applyVolume)
                    startCrossfade()
                    if (BassMeterBus.captureEnabled) {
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
        clearPreload()
        releasePlayerOnly()
        abandonAudioFocus()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = playbackInstanceId)
    }

    override fun seekTo(positionSec: Float) {
        finishCrossfade()
        val clamped = positionSec.coerceAtLeast(0f)
        _state.update { it.copy(positionSec = clamped) }
        val mp = mediaPlayer ?: return
        if (!prepared) return
        runCatching {
            mp.seekTo((clamped * 1000f).toInt())
        }
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        mediaPlayer?.let(::applyVolume)
        outgoingPlayer?.let(::applyVolume)
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        mediaPlayer?.let(::applyVolume)
        outgoingPlayer?.let(::applyVolume)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        mediaPlayer?.let(::applyVolume)
        outgoingPlayer?.let(::applyVolume)
    }

    override fun release() {
        released = true
        desiredPlaying = false
        resumeOnFocusGain = false
        clearPreload()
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
        val factor = if (mp === outgoingPlayer) outgoingGain else incomingGain
        val v = if (muted) 0f else (loudness.gainFor(volume) * factor * duckGain).coerceIn(0f, 1f)
        runCatching { mp.setVolume(v, v) }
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
        incomingGain = transitionGain(incomingEqualizer, progress, incoming = true)
        outgoingGain = transitionGain(outgoingEqualizer, progress, incoming = false)
        applyVolume(incoming)
        applyVolume(outgoing)
    }

    private fun transitionGain(equalizer: Equalizer?, progress: Float, incoming: Boolean): Float {
        if (!fadeDjMode) return if (incoming) progress else 1f - progress
        val (low, mid, high) = if (incoming) {
            DjCrossover.incomingGains(progress)
        } else {
            DjCrossover.outgoingGains(progress)
        }
        val gain = max(low, max(mid, high))
        if (equalizer == null) {
            return if (incoming) {
                DjCrossover.incomingWeightedGain(progress)
            } else {
                DjCrossover.outgoingWeightedGain(progress)
            }
        }
        runCatching {
            val range = equalizer.bandLevelRange
            for (band in 0 until equalizer.numberOfBands.toInt()) {
                val frequencyHz = equalizer.getCenterFreq(band.toShort()) / 1000f
                val bandGain = when {
                    frequencyHz < DjCrossover.LOW_SPLIT_HZ -> low
                    frequencyHz < DjCrossover.HIGH_SPLIT_HZ -> mid
                    else -> high
                }
                val relativeGain = if (gain > 0f) bandGain / gain else 0f
                val level = if (relativeGain > 0f) (2_000f * log10(relativeGain)).toInt() else range[0].toInt()
                equalizer.setBandLevel(band.toShort(), level.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
            }
        }
        return gain
    }

    private fun createTransitionEqualizer(player: MediaPlayer): Equalizer? {
        val equalizer = runCatching { Equalizer(0, player.audioSessionId) }.getOrNull() ?: return null
        return try {
            equalizer.enabled = true
            equalizer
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
        incomingEqualizer?.let { runCatching { it.release() } }
        outgoingEqualizer?.let { runCatching { it.release() } }
        incomingEqualizer = null
        outgoingEqualizer = null
        outgoing?.let(::releaseMediaPlayer)
        incomingGain = 1f
        outgoingGain = 1f
        if (visualizer == null && waveformScratch.size > 2048) {
            waveformScratch = FloatArray(1024)
        }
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
                if (!BassMeterBus.captureEnabled) {
                    if (visualizer != null) {
                        releaseVisualizer()
                        BassMeterBus.reset()
                    }
                } else if (visualizer == null) {
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastVisualizerRetryMs >= 2_000L) {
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

    private fun attachVisualizer(mp: MediaPlayer, enabled: Boolean) {
        releaseVisualizer()
        runCatching {
            val sessionId = mp.audioSessionId
            if (sessionId == 0) return
            val vis = Visualizer(sessionId)
            val range = Visualizer.getCaptureSizeRange()
            val maxSize = range.getOrElse(1) { 1024 }
            val minSize = range.getOrElse(0) { 128 }
            val captureSize = 1024.coerceIn(minSize, maxSize)
            vis.captureSize = captureSize
            runCatching { vis.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED }
            val captureRate = Visualizer.getMaxCaptureRate().coerceAtLeast(1000)
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (waveform == null || waveform.isEmpty() || !desiredPlaying) return
                        val nowNanos = System.nanoTime()
                        val elapsedSec = if (lastWaveformNanos > 0L) {
                            ((nowNanos - lastWaveformNanos) / 1_000_000_000.0).toFloat().coerceIn(0.004f, 0.08f)
                        } else {
                            null
                        }
                        lastWaveformNanos = nowNanos
                        val sr = (samplingRate / 1000f).let { if (it < 8_000f) 44_100f else it }
                        var meter = bassMeter
                        if (meter == null || kotlin.math.abs(bassMeterSampleRate - sr) > 1f) {
                            meter = BassMeter(sampleRate = sr, channels = 1, blockSize = waveform.size)
                            bassMeter = meter
                            bassMeterSampleRate = sr
                        }
                        if (waveformScratch.size < waveform.size) {
                            waveformScratch = FloatArray(waveform.size)
                        }
                        val dst = waveformScratch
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
        bassMeter = null
        bassMeterSampleRate = 0f
        lastWaveformNanos = 0L
        if (waveformScratch.size > 2048) {
            waveformScratch = FloatArray(1024)
        }
    }

    private fun releasePlayerOnly() {
        positionJob?.cancel()
        positionJob = null
        finishCrossfade()
        prepared = false
        releaseVisualizer()
        BassMeterBus.reset()
        if (waveformScratch.size > 2048) {
            waveformScratch = FloatArray(1024)
        }
        val current = mediaPlayer
        mediaPlayer = null
        current?.let(::releaseMediaPlayer)
    }

    private fun releaseMediaPlayer(player: MediaPlayer) {
        runCatching { player.setOnPreparedListener(null) }
        runCatching { player.setOnCompletionListener(null) }
        runCatching { player.setOnErrorListener(null) }
        runCatching { player.setOnInfoListener(null) }
        runCatching { player.setOnBufferingUpdateListener(null) }
        runCatching { player.reset() }
        runCatching { player.release() }
    }
}
