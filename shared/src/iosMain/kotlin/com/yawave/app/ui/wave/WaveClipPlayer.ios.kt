@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.readValue
import kotlinx.coroutines.delay
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVPlayerActionAtItemEndAdvance
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVPlayerLooper
import platform.AVFoundation.AVQueuePlayer
import platform.AVFoundation.actionAtItemEnd
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.currentItem
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.preventsDisplaySleepDuringVideoPlayback
import platform.AVFoundation.volume
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.QuartzCore.CATransaction
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIBlurEffect
import platform.UIKit.UIBlurEffectStyle
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIVisualEffectView
import platform.darwin.NSObjectProtocol

@Composable
actual fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap? = null

private class WaveClipPlayerView : UIView(frame = CGRectZero.readValue()) {
    val playerLayer: AVPlayerLayer = AVPlayerLayer()
    private val blurView: UIVisualEffectView = UIVisualEffectView(
        effect = UIBlurEffect.effectWithStyle(UIBlurEffectStyle.UIBlurEffectStyleDark),
    )

    init {
        userInteractionEnabled = false
        clipsToBounds = true
        playerLayer.videoGravity = AVLayerVideoGravityResizeAspectFill
        setReadyForDisplay(false)
        layer.addSublayer(playerLayer)
        blurView.userInteractionEnabled = false
        blurView.alpha = 0.0
        blurView.hidden = true
        addSubview(blurView)
    }

    fun setBlurProgress(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f).toDouble()
        blurView.alpha = clamped
        blurView.hidden = clamped <= 0.005
    }

    fun setReadyForDisplay(ready: Boolean) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        if (ready) {
            opaque = true
            backgroundColor = UIColor.blackColor
            playerLayer.backgroundColor = UIColor.blackColor.CGColor
        } else {
            opaque = false
            backgroundColor = UIColor.clearColor
            playerLayer.backgroundColor = null
        }
        CATransaction.commit()
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        playerLayer.frame = bounds
        CATransaction.commit()
        blurView.setFrame(bounds)
    }
}

private enum class StartupPollState {
    LOADING,
    READY,
    FAILED,
}

private class IosWaveClipController(
    private val onReadyChanged: (Boolean) -> Unit,
) {
    // Muted AVQueuePlayer plays silently alongside AVAudioEngine without touching AVAudioSession.
    private val player: AVQueuePlayer = AVQueuePlayer().apply {
        muted = true
        volume = 0f
        preventsDisplaySleepDuringVideoPlayback = false
        automaticallyWaitsToMinimizeStalling = false
        actionAtItemEnd = AVPlayerActionAtItemEndAdvance
    }

    private var looper: AVPlayerLooper? = null
    private var attachedView: WaveClipPlayerView? = null
    private var currentUrl: String? = null
    private var desiredPlaying: Boolean = false
    private var reportedReady: Boolean = false
    private var hasFailed: Boolean = false
    private var released: Boolean = false
    private var backgroundObserver: NSObjectProtocol? = null
    private var foregroundObserver: NSObjectProtocol? = null
    private var failedToPlayObserver: NSObjectProtocol? = null

    var appInBackground: Boolean by mutableStateOf(
        UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground,
    )
        private set

    fun startObservers() {
        if (released) return
        registerObservers()
    }

    fun attach(view: WaveClipPlayerView) {
        if (released) return
        attachedView = view
        view.setReadyForDisplay(reportedReady)
        view.playerLayer.player = player
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        view.playerLayer.frame = view.bounds
        CATransaction.commit()
    }

    fun detach(view: WaveClipPlayerView) {
        view.setReadyForDisplay(false)
        view.playerLayer.player = null
        if (attachedView === view) {
            attachedView = null
        }
    }

    fun update(url: String?, playing: Boolean) {
        if (released) return
        if (url != currentUrl) {
            currentUrl = url
            hasFailed = false
            clearItems()
            desiredPlaying = playing
            if (!url.isNullOrBlank()) {
                val nsUrl = NSURL.URLWithString(url)
                if (nsUrl != null) {
                    val item = AVPlayerItem(uRL = nsUrl)
                    looper = AVPlayerLooper.playerLooperWithPlayer(
                        player = player,
                        templateItem = item,
                    )
                    applyPlaybackState()
                } else {
                    markFailed()
                }
            }
            return
        }
        setPlaying(playing)
    }

    fun setPlaying(playing: Boolean) {
        if (released) return
        desiredPlaying = playing
        applyPlaybackState()
    }

    fun isSettledFor(url: String?): Boolean =
        currentUrl == url && (reportedReady || hasFailed)

    fun pollStartupState(): StartupPollState {
        if (released || hasFailed) return StartupPollState.FAILED
        val item = player.currentItem
        if (item != null && item.status == AVPlayerItemStatusFailed) {
            markFailed()
            return StartupPollState.FAILED
        }
        val layerReady = attachedView?.playerLayer?.isReadyForDisplay() == true
        val itemReady = item?.status == AVPlayerItemStatusReadyToPlay
        if (layerReady && itemReady) {
            reportReady(true)
            return StartupPollState.READY
        }
        return StartupPollState.LOADING
    }

    fun release() {
        if (released) return
        released = true
        unregisterObservers()
        currentUrl = null
        desiredPlaying = false
        hasFailed = false
        clearItems()
        attachedView?.setReadyForDisplay(false)
        attachedView?.playerLayer?.player = null
        attachedView = null
    }

    private fun registerObservers() {
        val center = NSNotificationCenter.defaultCenter
        val queue = NSOperationQueue.mainQueue
        backgroundObserver = center.addObserverForName(
            name = UIApplicationDidEnterBackgroundNotification,
            `object` = null,
            queue = queue,
        ) { _ ->
            if (released) return@addObserverForName
            appInBackground = true
            player.pause()
        }
        foregroundObserver = center.addObserverForName(
            name = UIApplicationWillEnterForegroundNotification,
            `object` = null,
            queue = queue,
        ) { _ ->
            if (released) return@addObserverForName
            appInBackground = false
            applyPlaybackState()
        }
        failedToPlayObserver = center.addObserverForName(
            name = AVPlayerItemFailedToPlayToEndTimeNotification,
            `object` = null,
            queue = queue,
        ) { notification ->
            if (released) return@addObserverForName
            val failedItem = notification?.`object` as? AVPlayerItem
            if (failedItem != null && failedItem === player.currentItem) {
                markFailed()
            }
        }
    }

    private fun unregisterObservers() {
        val center = NSNotificationCenter.defaultCenter
        backgroundObserver?.let { center.removeObserver(it) }
        backgroundObserver = null
        foregroundObserver?.let { center.removeObserver(it) }
        foregroundObserver = null
        failedToPlayObserver?.let { center.removeObserver(it) }
        failedToPlayObserver = null
    }

    private fun applyPlaybackState() {
        if (looper == null || hasFailed) {
            player.pause()
            return
        }
        if (desiredPlaying && !appInBackground) {
            player.play()
        } else {
            player.pause()
        }
    }

    private fun markFailed() {
        if (hasFailed) return
        hasFailed = true
        player.pause()
        reportReady(false)
    }

    private fun clearItems() {
        looper?.disableLooping()
        looper = null
        player.pause()
        player.removeAllItems()
        reportReady(false)
    }

    private fun reportReady(ready: Boolean) {
        attachedView?.setReadyForDisplay(ready)
        if (reportedReady != ready) {
            reportedReady = ready
            onReadyChanged(ready)
        }
    }
}

@Composable
actual fun WaveClipVideoSurface(
    videoUrl: String?,
    playing: Boolean,
    modifier: Modifier,
    onReadyChanged: (Boolean) -> Unit,
    blurProgress: Float,
): Boolean {
    if (videoUrl.isNullOrBlank()) {
        return false
    }
    val latestOnReady by rememberUpdatedState(onReadyChanged)
    val controller = remember {
        IosWaveClipController(onReadyChanged = { ready -> latestOnReady(ready) })
    }

    DisposableEffect(controller) {
        controller.startObservers()
        onDispose {
            controller.release()
        }
    }

    LaunchedEffect(videoUrl, playing, controller.appInBackground, controller) {
        controller.update(videoUrl, playing)
        if (!playing || controller.appInBackground || controller.isSettledFor(videoUrl)) {
            return@LaunchedEffect
        }
        var elapsedMs = 0L
        val stepMs = 50L
        val timeoutMs = 15_000L
        while (elapsedMs < timeoutMs) {
            when (controller.pollStartupState()) {
                StartupPollState.READY,
                StartupPollState.FAILED,
                -> return@LaunchedEffect
                StartupPollState.LOADING -> {
                    delay(stepMs)
                    elapsedMs += stepMs
                }
            }
        }
    }

    UIKitView(
        factory = {
            WaveClipPlayerView().also { view ->
                controller.attach(view)
                controller.update(videoUrl, playing)
                view.setBlurProgress(blurProgress)
            }
        },
        modifier = modifier,
        update = { view ->
            controller.update(videoUrl, playing)
            view.setBlurProgress(blurProgress)
        },
        onRelease = { view ->
            controller.detach(view)
        },
        properties = UIKitInteropProperties(
            interactionMode = null,
            isNativeAccessibilityEnabled = false,
        ),
    )
    return true
}
