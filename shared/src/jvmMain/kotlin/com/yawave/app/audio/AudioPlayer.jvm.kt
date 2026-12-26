package com.yawave.app.audio

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private class JvmAudioLifecycleHook : NativeAudioLifecycleHook {
    private val windowsSessionLabeled = AtomicBoolean(false)

    override fun onWillStartPlayback(): Boolean {
        if (isWindowsDesktop && windowsSessionLabeled.compareAndSet(false, true)) {
            Thread({ labelWindowsAudioSession() }, "YaWave-WinAudioSession").apply {
                isDaemon = true
                start()
            }
        }
        return true
    }
}

actual fun createAudioPlayer(): AudioPlayer {
    if (JvmNativeAudioJni.isAvailable()) {
        return NativeAudioPlayer(
            backend = JvmNativeAudioBackend(),
            lifecycleHook = JvmAudioLifecycleHook(),
        )
    }
    return UnavailableAudioPlayer()
}

private class UnavailableAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
    private var playbackInstanceId = 0L

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Error,
            error = "Нативная аудиобиблиотека (${if (isWindowsDesktop) "yawave_audio.dll" else "libyawave_audio"}) не найдена. Переустановите YaWave.",
            playbackInstanceId = ++playbackInstanceId,
        )
    }

    override fun play() = Unit
    override fun pause() = Unit
    override fun stop() {
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = playbackInstanceId)
    }
    override fun seekTo(positionSec: Float) = Unit
    override fun setVolume(volume: Float) = Unit
    override fun setMuted(muted: Boolean) = Unit
    override fun release() = Unit
}
