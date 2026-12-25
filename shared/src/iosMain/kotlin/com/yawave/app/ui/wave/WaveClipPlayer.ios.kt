@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.readValue
import kotlinx.coroutines.delay
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVPlayerActionAtItemEndAdvance
import platform.AVFoundation.AVPlayerItem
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
import platform.Foundation.NSURL
import platform.QuartzCore.CATransaction
import platform.UIKit.UIColor
import platform.UIKit.UIView

@Composable
actual fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap? = null

private class WaveClipPlayerView : UIView(frame = CGRectZero.readValue()) {
    val playerLayer: AVPlayerLayer = AVPlayerLayer()

    init {
        userInteractionEnabled = false
        clipsToBounds = true
        backgroundColor = UIColor.clearColor
        opaque = false
        playerLayer.videoGravity = AVLayerVideoGravityResizeAspectFill
        playerLayer.backgroundColor = null
        layer.addSublayer(playerLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        playerLayer.frame = bounds
        CATransaction.commit()
    }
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
    private var shouldPlay: Boolean = false
    private var reportedReady: Boolean = false
    private var released: Boolean = false

    fun attach(view: WaveClipPlayerView) {
        if (released) return
        attachedView = view
        view.playerLayer.player = player
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        view.playerLayer.frame = view.bounds
        CATransaction.commit()
    }

    fun detach(view: WaveClipPlayerView) {
        view.playerLayer.player = null
        if (attachedView === view) {
            attachedView = null
        }
    }

    fun update(url: String?, playing: Boolean) {
        if (released) return
        shouldPlay = playing
        if (url != currentUrl) {
            currentUrl = url
            clearItems()
            if (!url.isNullOrBlank()) {
                val nsUrl = NSURL.URLWithString(url)
                if (nsUrl != null) {
                    val item = AVPlayerItem(uRL = nsUrl)
                    looper = AVPlayerLooper.playerLooperWithPlayer(
                        player = player,
                        templateItem = item,
                    )
                    applyPlaybackState()
                }
            }
            return
        }
        applyPlaybackState()
    }

    fun checkReadyState(): Boolean {
        if (released) return false
        val item = player.currentItem
        if (item != null && item.status == AVPlayerItemStatusFailed) {
            reportReady(false)
            return false
        }
        val layerReady = attachedView?.playerLayer?.isReadyForDisplay() == true
        val itemReady = item?.status == AVPlayerItemStatusReadyToPlay
        val ready = layerReady && itemReady
        if (ready) {
            reportReady(true)
        }
        return ready
    }

    fun release() {
        released = true
        currentUrl = null
        shouldPlay = false
        clearItems()
        attachedView?.playerLayer?.player = null
        attachedView = null
    }

    private fun applyPlaybackState() {
        if (looper == null) return
        if (shouldPlay) {
            player.play()
        } else {
            player.pause()
        }
    }

    private fun clearItems() {
        looper?.disableLooping()
        looper = null
        player.pause()
        player.removeAllItems()
        reportReady(false)
    }

    private fun reportReady(ready: Boolean) {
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
): Boolean {
    if (videoUrl.isNullOrBlank()) {
        return false
    }
    val latestOnReady by rememberUpdatedState(onReadyChanged)
    val controller = remember {
        IosWaveClipController(onReadyChanged = { ready -> latestOnReady(ready) })
    }

    DisposableEffect(controller) {
        onDispose {
            controller.release()
        }
    }

    LaunchedEffect(videoUrl, controller) {
        while (true) {
            val isReady = controller.checkReadyState()
            delay(if (isReady) 250L else 50L)
        }
    }

    UIKitView(
        factory = {
            WaveClipPlayerView().also { view ->
                controller.attach(view)
                controller.update(videoUrl, playing)
            }
        },
        modifier = modifier,
        update = {
            controller.update(videoUrl, playing)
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
