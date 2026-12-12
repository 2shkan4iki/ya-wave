package com.yawave.app.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.PowerManager
import com.yawave.app.ui.assets.PlatformAssetStorage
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

internal class AndroidAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var positionJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    private var visualizer: Visualizer? = null
    private var bassMeter: BassMeter? = null
    private var bassMeterSampleRate: Float = 0f
    private var lastWaveformNanos: Long = 0L
    private var lastVisualizerRetryMs: Long = 0L
    private var waveformScratch: FloatArray = FloatArray(1024)
    private var prepared = false
    private var desiredPlaying = false
    private var volume = 0.8f
    private var loudness = AudioLoudness.Square
    private var muted = false

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        releasePlayerOnly()
        prepared = false
        desiredPlaying = autoPlay
        _state.value = AudioPlaybackState(status = PlaybackStatus.Loading, positionSec = 0f, durationSec = 0f)

        val mp = MediaPlayer()
        mediaPlayer = mp
        try {
            PlatformAssetStorage.contextOrNull()?.let { ctx ->
                runCatching { mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK) }
            }
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            mp.setDataSource(url)
            applyVolume(mp)
            mp.setOnPreparedListener { player ->
                if (mediaPlayer !== player) return@setOnPreparedListener
                prepared = true
                val dur = (player.duration.coerceAtLeast(0)) / 1000f
                if (desiredPlaying) {
                    player.start()
                    if (BassMeterBus.captureEnabled) {
                        attachVisualizer(player, enabled = true)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Playing,
                        positionSec = 0f,
                        durationSec = dur,
                    )
                    startPositionPolling()
                } else {
                    if (BassMeterBus.captureEnabled) {
                        attachVisualizer(player, enabled = false)
                    }
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Paused,
                        positionSec = 0f,
                        durationSec = dur,
                    )
                }
            }
            mp.setOnCompletionListener { player ->
                if (mediaPlayer !== player) return@setOnCompletionListener
                positionJob?.cancel()
                setVisualizerEnabled(false)
                BassMeterBus.reset()
                val dur = (player.duration.coerceAtLeast(0)) / 1000f
                _state.update {
                    it.copy(
                        status = PlaybackStatus.Ended,
                        positionSec = if (dur > 0f) dur else it.positionSec,
                        durationSec = if (dur > 0f) dur else it.durationSec,
                    )
                }
            }
            mp.setOnErrorListener { player, what, extra ->
                if (mediaPlayer !== player) return@setOnErrorListener true
                positionJob?.cancel()
                releaseVisualizer()
                BassMeterBus.reset()
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "Ошибка MediaPlayer: $what/$extra",
                )
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Error,
                error = e.message ?: "Не удалось загрузить аудио",
            )
        }
    }

    override fun play() {
        desiredPlaying = true
        val mp = mediaPlayer ?: return
        if (!prepared) return
        runCatching {
            if (_state.value.status == PlaybackStatus.Ended) {
                mp.seekTo(0)
            }
            mp.start()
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

    override fun pause() {
        desiredPlaying = false
        val mp = mediaPlayer ?: return
        if (!prepared) return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
            }
            positionJob?.cancel()
            setVisualizerEnabled(false)
            BassMeterBus.reset()
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }
    }

    override fun stop() {
        desiredPlaying = false
        releasePlayerOnly()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
    }

    override fun seekTo(positionSec: Float) {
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
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        mediaPlayer?.let(::applyVolume)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        mediaPlayer?.let(::applyVolume)
    }

    override fun release() {
        releasePlayerOnly()
        scope.cancel()
    }

    private fun applyVolume(mp: MediaPlayer) {
        val v = if (muted) 0f else loudness.gainFor(volume)
        runCatching { mp.setVolume(v, v) }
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
    }

    private fun releasePlayerOnly() {
        positionJob?.cancel()
        positionJob = null
        prepared = false
        releaseVisualizer()
        BassMeterBus.reset()
        mediaPlayer?.let { mp ->
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
    }
}
