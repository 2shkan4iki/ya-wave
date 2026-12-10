package com.yawave.app.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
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
                    _state.value = AudioPlaybackState(
                        status = PlaybackStatus.Playing,
                        positionSec = 0f,
                        durationSec = dur,
                    )
                    startPositionPolling()
                } else {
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

    private fun releasePlayerOnly() {
        positionJob?.cancel()
        positionJob = null
        prepared = false
        mediaPlayer?.let { mp ->
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
    }
}
