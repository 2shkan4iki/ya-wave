package com.yawave.app.audio

import kotlinx.cinterop.ExperimentalForeignApi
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
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSURL
import platform.darwin.NSObjectProtocol

actual fun createAudioPlayer(): AudioPlayer = IosAudioPlayer()

@OptIn(ExperimentalForeignApi::class)
internal class IosAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: AVPlayer? = null
    private var endObserver: NSObjectProtocol? = null
    private var positionJob: Job? = null
    private var volume: Float = 0.8f
    private var loudness: AudioLoudness = AudioLoudness.Square
    private var muted: Boolean = false

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        clearObservers()
        val nsUrl = NSURL.URLWithString(url)
        if (nsUrl == null) {
            _state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = "Некорректная ссылка на аудио")
            return
        }
        val item = AVPlayerItem.playerItemWithURL(nsUrl)
        val avPlayer = player ?: AVPlayer().also { player = it }
        avPlayer.replaceCurrentItemWithPlayerItem(item)
        avPlayer.volume = loudness.gainFor(volume)
        avPlayer.muted = muted

        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = null,
        ) { _ ->
            positionJob?.cancel()
            _state.update { cur ->
                cur.copy(
                    status = PlaybackStatus.Ended,
                    positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                )
            }
        }

        if (autoPlay) {
            avPlayer.play()
            _state.value = AudioPlaybackState(status = PlaybackStatus.Playing, positionSec = 0f, durationSec = 0f)
            startPolling()
        } else {
            avPlayer.pause()
            _state.value = AudioPlaybackState(status = PlaybackStatus.Paused, positionSec = 0f, durationSec = 0f)
        }
    }

    override fun play() {
        val avPlayer = player ?: return
        if (_state.value.status == PlaybackStatus.Ended) {
            avPlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
        }
        avPlayer.play()
        _state.update { it.copy(status = PlaybackStatus.Playing) }
        startPolling()
    }

    override fun pause() {
        player?.pause()
        positionJob?.cancel()
        _state.update { it.copy(status = PlaybackStatus.Paused) }
    }

    override fun stop() {
        clearObservers()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
    }

    override fun seekTo(positionSec: Float) {
        val clamped = positionSec.coerceAtLeast(0f)
        _state.update { it.copy(positionSec = clamped) }
        player?.seekToTime(CMTimeMakeWithSeconds(clamped.toDouble(), 1000))
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        player?.volume = loudness.gainFor(this.volume)
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        player?.volume = loudness.gainFor(this.volume)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        player?.muted = muted
    }

    override fun release() {
        clearObservers()
        player?.pause()
        player = null
        scope.cancel()
    }

    private fun startPolling() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive) {
                delay(250L)
                val avPlayer = player ?: break
                val pos = CMTimeGetSeconds(avPlayer.currentTime())
                val dur = avPlayer.currentItem?.let { CMTimeGetSeconds(it.duration) } ?: Double.NaN
                val safePos = if (pos.isFinite() && pos >= 0.0) pos.toFloat() else _state.value.positionSec
                val safeDur = if (dur.isFinite() && dur > 0.0) dur.toFloat() else _state.value.durationSec
                _state.update { it.copy(positionSec = safePos, durationSec = safeDur) }
            }
        }
    }

    private fun clearObservers() {
        positionJob?.cancel()
        positionJob = null
        endObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        endObserver = null
    }
}
