@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.audio

import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.sync.lifecycle.PlatformSyncSessionKeeper
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionRouteSharingPolicyLongFormAudio
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.darwin.NSObjectProtocol

actual fun createAudioPlayer(): AudioPlayer = IosAudioPlayer()

/**
 * Thin iOS [AudioPlayer] shell delegating playback, DSP, crossfade, Sync Dual-Deck,
 * and bass telemetry to [NativeAudioPlayer] backed by `YWNativeAudioEngine`
 * (`AVAudioEngine` + `AVAudioSourceNode` + `native-audio-core`).
 */
private class IosAudioPlayer private constructor(
    private val delegate: NativeAudioPlayer,
) : AudioPlayer by delegate {

    companion object {
        operator fun invoke(): IosAudioPlayer {
            val handler = IosNativeAudioBridge.handler()
            val backend: NativeAudioBackend = if (handler != null) {
                IosNativeAudioBackend(handler)
            } else {
                NSLog("[IosAudioPlayer] IosNativeAudioBridge handler not registered; using fallback backend")
                UnavailableIosNativeAudioBackend()
            }
            val lifecycleHook = IosAudioLifecycleHook(handler)
            val player = NativeAudioPlayer(
                backend = backend,
                lifecycleHook = lifecycleHook,
            )
            lifecycleHook.attach(player)
            return IosAudioPlayer(player)
        }
    }
}

private class IosAudioLifecycleHook(
    private val handler: IosNativeAudioHandler?,
) : NativeAudioLifecycleHook {

    @Volatile
    private var player: NativeAudioPlayer? = null

    @Volatile
    private var audioSessionConfigured: Boolean = false

    @Volatile
    private var audioSessionActive: Boolean = false

    @Volatile
    private var wasPlayingBeforeInterruption: Boolean = false

    private var interruptionObserver: NSObjectProtocol? = null
    private var routeChangeObserver: NSObjectProtocol? = null
    private var mediaResetObserver: NSObjectProtocol? = null

    fun attach(nativePlayer: NativeAudioPlayer) {
        player = nativePlayer
        registerSessionObservers()
    }

    override fun onWillStartPlayback(): Boolean {
        activateAudioSession(force = false)
        return true
    }

    override fun onPlaybackStateChanged(
        isPlaying: Boolean,
        isAudible: Boolean,
        status: PlaybackStatus,
    ) {
        OfflineDownloadBridge.isMusicPlaying = isPlaying
        if (status == PlaybackStatus.Idle ||
            status == PlaybackStatus.Ended ||
            status == PlaybackStatus.Error
        ) {
            deactivateAudioSession()
        }
    }

    override fun onReleased() {
        clearSessionObservers()
        wasPlayingBeforeInterruption = false
        OfflineDownloadBridge.isMusicPlaying = false
        BassMeterBus.reset()
        deactivateAudioSession()
        player = null
    }

    private fun activateAudioSession(force: Boolean = false) {
        if (!force && audioSessionConfigured && audioSessionActive) return
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            if (force || !audioSessionConfigured) {
                val ok = session.setCategory(
                    category = AVAudioSessionCategoryPlayback,
                    mode = AVAudioSessionModeDefault,
                    routeSharingPolicy = AVAudioSessionRouteSharingPolicyLongFormAudio,
                    options = 0uL,
                    error = errorPtr.ptr,
                )
                if (ok && errorPtr.value == null) {
                    audioSessionConfigured = true
                } else {
                    logSessionError("setCategory(LongFormAudio) failed", errorPtr.value)
                    errorPtr.value = null
                    val fallbackOk = session.setCategory(
                        AVAudioSessionCategoryPlayback,
                        error = errorPtr.ptr,
                    )
                    if (fallbackOk && errorPtr.value == null) {
                        audioSessionConfigured = true
                    } else {
                        logSessionError("setCategory(Playback) fallback failed", errorPtr.value)
                    }
                }
            }
            if (force || !audioSessionActive) {
                errorPtr.value = null
                val activeOk = session.setActive(true, error = errorPtr.ptr)
                if (activeOk && errorPtr.value == null) {
                    audioSessionActive = true
                } else {
                    logSessionError("setActive(true) failed", errorPtr.value)
                }
            }
        }
    }

    private fun deactivateAudioSession() {
        // Keep the audio session active while offline track downloads or sync sessions
        // are in progress so iOS does not suspend the background keep-alive.
        if (OfflineDownloadBridge.isDownloadActive || PlatformSyncSessionKeeper.hasActiveSession) {
            return
        }
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            session.setActive(
                false,
                withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = errorPtr.ptr,
            )
        }
        audioSessionActive = false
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
            val optionsValue = userInfo[AVAudioSessionInterruptionOptionKey].toULongOrNull() ?: 0uL
            val currentPlayer = player ?: return@addObserverForName

            when (typeValue) {
                AVAudioSessionInterruptionTypeBegan -> {
                    audioSessionActive = false
                    audioSessionConfigured = false
                    wasPlayingBeforeInterruption = currentPlayer.isPlayingOrLoading()
                    currentPlayer.pauseForSystemEvent()
                    OfflineDownloadBridge.isMusicPlaying = false
                    BassMeterBus.reset()
                }
                AVAudioSessionInterruptionTypeEnded -> {
                    val shouldResume =
                        (optionsValue and AVAudioSessionInterruptionOptionShouldResume) != 0uL
                    val resume = wasPlayingBeforeInterruption && shouldResume
                    wasPlayingBeforeInterruption = false
                    if (resume) {
                        activateAudioSession(force = true)
                        currentPlayer.resumeFromSystemEvent()
                    }
                }
            }
        }

        routeChangeObserver = center.addObserverForName(
            name = AVAudioSessionRouteChangeNotification,
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo
            val reason = userInfo?.get(AVAudioSessionRouteChangeReasonKey).toULongOrNull()
            if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                wasPlayingBeforeInterruption = false
                player?.pauseForSystemEvent()
            }
            handler?.handleRouteOrSampleRateChange()
        }

        mediaResetObserver = center.addObserverForName(
            name = AVAudioSessionMediaServicesWereResetNotification,
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            audioSessionActive = false
            audioSessionConfigured = false
            if (player?.isPlayingOrLoading() == true) {
                activateAudioSession(force = true)
            }
            handler?.rebuildAudioEngineAfterMediaServicesReset()
        }
    }

    private fun clearSessionObservers() {
        val center = NSNotificationCenter.defaultCenter
        interruptionObserver?.let { center.removeObserver(it) }
        interruptionObserver = null
        routeChangeObserver?.let { center.removeObserver(it) }
        routeChangeObserver = null
        mediaResetObserver?.let { center.removeObserver(it) }
        mediaResetObserver = null
    }

    private fun logSessionError(context: String, error: NSError?) {
        val detail = error?.localizedDescription ?: "unknown error"
        NSLog("[IosAudioPlayer] AVAudioSession %@: %@", context, detail)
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

/**
 * Safe fallback backend when [IosNativeAudioBridge] has not been registered (e.g. isolated unit tests).
 */
private class UnavailableIosNativeAudioBackend : NativeAudioBackend {
    @Volatile
    private var snapshot = NativeEngineSnapshot()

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
        snapshot = NativeEngineSnapshot(
            status = PlaybackStatus.Error,
            activeGenId = genId,
            errorMessage = "iOS native audio engine is not registered",
        )
    }

    override fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) = Unit

    override fun clearPreload() = Unit

    override fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) = Unit

    override fun commitCrossfadeIfReady(newGenId: Long): Boolean = false
    override fun finishCrossfade() = Unit

    override fun prepareSyncDeckB(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        cueInSec: Float,
    ) = Unit

    override fun startSyncDeckB(): Boolean = false
    override fun completeSyncTransition(newGenId: Long): Boolean = false
    override fun cancelSyncTransition(keepIncoming: Boolean, genId: Long) = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun stop() {
        snapshot = NativeEngineSnapshot()
    }

    override fun seekTo(positionSec: Float) = Unit
    override fun setVolume(volume: Float) = Unit
    override fun setMuted(muted: Boolean) = Unit
    override fun setDuckGain(duckGain: Float) = Unit
    override fun setNormalizeVolume(enabled: Boolean) = Unit
    override fun setTrackNormalizationGainDb(gainDb: Float) = Unit
    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) = Unit
    override fun setEqualizer(settings: AudioEqSettings) = Unit
    override fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?) = Unit
    override fun setPairHeadroom(headroomLinear: Float) = Unit
    override fun setBassTapEnabled(enabled: Boolean) = Unit
    override fun getSnapshot(): NativeEngineSnapshot = snapshot
    override fun exactPositionMs(): Long = 0L
    override fun drainBassSamples(maxCount: Int): List<NativeBassSample> = emptyList()
    override fun estimatedOutputLatencyMs(): Long = 0L
    override fun ensureOutputStarted() = Unit
    override fun allowOutputIdleSleep() = Unit
    override fun release() {
        snapshot = NativeEngineSnapshot()
    }
}
