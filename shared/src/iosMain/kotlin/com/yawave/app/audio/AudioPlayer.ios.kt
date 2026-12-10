package com.yawave.app.audio

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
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
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionRouteSharingPolicyLongFormAudio
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerStatusFailed
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.allowsExternalPlayback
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
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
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
    private var failedObserver: NSObjectProtocol? = null
    private var interruptionObserver: NSObjectProtocol? = null
    private var routeChangeObserver: NSObjectProtocol? = null
    private var positionJob: Job? = null
    private var desiredPlaying: Boolean = false
    private var wasPlayingBeforeInterruption: Boolean = false
    private var volume: Float = 0.8f
    private var loudness: AudioLoudness = AudioLoudness.Square
    private var muted: Boolean = false

    init {
        configureAudioSession()
        registerSessionObservers()
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        clearItemObservers()
        wasPlayingBeforeInterruption = false
        desiredPlaying = autoPlay

        val nsUrl = NSURL.URLWithString(url)
        if (nsUrl == null) {
            _state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = "Некорректная ссылка на аудио")
            return
        }

        configureAudioSession()

        val item = if (userAgent.isNotBlank()) {
            val options = mapOf<Any?, Any?>(
                "AVURLAssetHTTPHeaderFieldsKey" to mapOf("User-Agent" to userAgent),
            )
            val asset = AVURLAsset.URLAssetWithURL(nsUrl, options = options)
            AVPlayerItem.playerItemWithAsset(asset)
        } else {
            AVPlayerItem.playerItemWithURL(nsUrl)
        }

        val avPlayer = player ?: AVPlayer().also {
            it.allowsExternalPlayback = true
            player = it
        }
        avPlayer.replaceCurrentItemWithPlayerItem(item)
        avPlayer.volume = loudness.gainFor(volume)
        avPlayer.muted = muted

        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            desiredPlaying = false
            positionJob?.cancel()
            _state.update { cur ->
                cur.copy(
                    status = PlaybackStatus.Ended,
                    positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                )
            }
        }

        failedObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemFailedToPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val nsError = notification?.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError
            reportError(nsError?.localizedDescription ?: "Ошибка воспроизведения аудио")
        }

        _state.value = AudioPlaybackState(status = PlaybackStatus.Loading, positionSec = 0f, durationSec = 0f)
        if (autoPlay) {
            avPlayer.play()
        } else {
            avPlayer.pause()
        }
        startPolling()
    }

    override fun play() {
        val avPlayer = player ?: return
        val item = avPlayer.currentItem ?: return
        if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
            reportError(item.error?.localizedDescription ?: avPlayer.error?.localizedDescription ?: "Ошибка воспроизведения аудио")
            return
        }
        wasPlayingBeforeInterruption = false
        desiredPlaying = true
        configureAudioSession()
        if (_state.value.status == PlaybackStatus.Ended) {
            avPlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
        }
        avPlayer.play()
        val nextStatus = if (item.status == AVPlayerItemStatusReadyToPlay) {
            PlaybackStatus.Playing
        } else {
            PlaybackStatus.Loading
        }
        _state.update { it.copy(status = nextStatus, error = null) }
        startPolling()
    }

    override fun pause() {
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        player?.pause()
        positionJob?.cancel()
        if (_state.value.status != PlaybackStatus.Idle && _state.value.status != PlaybackStatus.Error) {
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }
    }

    override fun stop() {
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        clearItemObservers()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
    }

    override fun seekTo(positionSec: Float) {
        if (!positionSec.isFinite()) return
        val clamped = positionSec.coerceAtLeast(0f)
        _state.update { cur ->
            val nextStatus = if (cur.status == PlaybackStatus.Ended && (cur.durationSec <= 0f || clamped < cur.durationSec)) {
                PlaybackStatus.Paused
            } else {
                cur.status
            }
            cur.copy(status = nextStatus, positionSec = clamped)
        }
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
        clearItemObservers()
        clearSessionObservers()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        player = null
        deactivateAudioSession()
        scope.cancel()
    }

    private fun configureAudioSession() {
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            session.setCategory(
                category = AVAudioSessionCategoryPlayback,
                mode = AVAudioSessionModeDefault,
                routeSharingPolicy = AVAudioSessionRouteSharingPolicyLongFormAudio,
                options = 0uL,
                error = errorPtr.ptr,
            )
            session.setActive(true, error = errorPtr.ptr)
        }
    }

    private fun deactivateAudioSession() {
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            session.setActive(
                false,
                withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = errorPtr.ptr,
            )
        }
    }

    private fun registerSessionObservers() {
        val center = NSNotificationCenter.defaultCenter
        val session = AVAudioSession.sharedInstance()

        interruptionObserver = center.addObserverForName(
            name = AVAudioSessionInterruptionNotification,
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val typeValue = userInfo[AVAudioSessionInterruptionTypeKey].toULongOrNull()
                ?: return@addObserverForName
            when (typeValue) {
                AVAudioSessionInterruptionTypeBegan -> {
                    val wasActive = desiredPlaying || _state.value.status == PlaybackStatus.Playing
                    wasPlayingBeforeInterruption = wasActive
                    if (wasActive) {
                        desiredPlaying = false
                        player?.pause()
                        positionJob?.cancel()
                        _state.update { it.copy(status = PlaybackStatus.Paused) }
                    }
                }
                AVAudioSessionInterruptionTypeEnded -> {
                    val optionsValue = userInfo[AVAudioSessionInterruptionOptionKey].toULongOrNull()
                        ?: 0uL
                    val shouldResume = (optionsValue and AVAudioSessionInterruptionOptionShouldResume) != 0uL
                    val resume = wasPlayingBeforeInterruption && shouldResume
                    wasPlayingBeforeInterruption = false
                    if (resume) {
                        play()
                    }
                }
            }
        }

        routeChangeObserver = center.addObserverForName(
            name = AVAudioSessionRouteChangeNotification,
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val reason = userInfo[AVAudioSessionRouteChangeReasonKey].toULongOrNull()
                ?: return@addObserverForName
            if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                wasPlayingBeforeInterruption = false
                if (desiredPlaying || _state.value.status == PlaybackStatus.Playing) {
                    pause()
                }
            }
        }
    }

    private fun reportError(message: String) {
        desiredPlaying = false
        wasPlayingBeforeInterruption = false
        positionJob?.cancel()
        _state.update {
            it.copy(
                status = PlaybackStatus.Error,
                error = message,
            )
        }
    }

    private fun startPolling() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive) {
                delay(250L)
                val avPlayer = player ?: break
                val item = avPlayer.currentItem ?: break

                if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
                    val errMsg = item.error?.localizedDescription
                        ?: avPlayer.error?.localizedDescription
                        ?: "Не удалось загрузить аудио"
                    reportError(errMsg)
                    break
                }

                val pos = CMTimeGetSeconds(avPlayer.currentTime())
                val dur = CMTimeGetSeconds(item.duration)
                val safePos = if (pos.isFinite() && pos >= 0.0) pos.toFloat() else _state.value.positionSec
                val safeDur = if (dur.isFinite() && dur > 0.0) dur.toFloat() else _state.value.durationSec

                if (item.status == AVPlayerItemStatusReadyToPlay) {
                    val nextStatus = if (desiredPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                    _state.update {
                        it.copy(
                            status = nextStatus,
                            positionSec = safePos,
                            durationSec = safeDur,
                            error = null,
                        )
                    }
                    if (!desiredPlaying) {
                        break
                    }
                } else {
                    _state.update { it.copy(positionSec = safePos, durationSec = safeDur) }
                }
            }
        }
    }

    private fun clearItemObservers() {
        positionJob?.cancel()
        positionJob = null
        val center = NSNotificationCenter.defaultCenter
        endObserver?.let { center.removeObserver(it) }
        endObserver = null
        failedObserver?.let { center.removeObserver(it) }
        failedObserver = null
    }

    private fun clearSessionObservers() {
        val center = NSNotificationCenter.defaultCenter
        interruptionObserver?.let { center.removeObserver(it) }
        interruptionObserver = null
        routeChangeObserver?.let { center.removeObserver(it) }
        routeChangeObserver = null
    }

    /**
     * Kotlin/Native bridges NSNumber values inside NSDictionary (e.g. notification.userInfo)
     * to Kotlin Number types (Long/Int/etc.) rather than NSNumber, so handle both forms.
     */
    private fun Any?.toULongOrNull(): ULong? = when (this) {
        is ULong -> this
        is Long -> toULong()
        is Int -> toULong()
        is UInt -> toULong()
        is Number -> toLong().toULong()
        is NSNumber -> unsignedLongValue
        else -> null
    }
}
