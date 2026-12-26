package com.yawave.app.ui.wave

import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView

@Composable
actual fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap? = null

private class AndroidClipVideoController(
    private val onReadyChanged: (Boolean) -> Unit,
) : TextureView.SurfaceTextureListener {
    private var textureView: TextureView? = null
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var prepared: Boolean = false
    private var currentUrl: String? = null
    private var shouldPlay: Boolean = false
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0
    private var released: Boolean = false

    fun attach(view: TextureView) {
        textureView = view
        view.surfaceTextureListener = this
        if (view.isAvailable && view.surfaceTexture != null) {
            onSurfaceTextureAvailable(view.surfaceTexture!!, view.width, view.height)
        }
    }

    fun update(url: String?, playing: Boolean) {
        shouldPlay = playing
        if (url != currentUrl) {
            currentUrl = url
            resetPlayer()
            if (!url.isNullOrBlank() && surface != null) {
                prepareForSurface(url, surface!!)
            }
            return
        }
        val mp = player ?: return
        if (!prepared) return
        runCatching {
            if (playing && !mp.isPlaying) {
                mp.start()
            } else if (!playing && mp.isPlaying) {
                mp.pause()
            }
        }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        surface?.release()
        val s = Surface(st)
        surface = s
        val url = currentUrl
        if (!url.isNullOrBlank()) {
            prepareForSurface(url, s)
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        applyCenterCrop(width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        resetPlayer()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private fun prepareForSurface(url: String, targetSurface: Surface) {
        resetPlayer()
        val mp = MediaPlayer()
        player = mp
        prepared = false
        videoWidth = 0
        videoHeight = 0
        runCatching {
            mp.setSurface(targetSurface)
            mp.setDataSource(url)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (player !== mp) return@setOnVideoSizeChangedListener
                videoWidth = w
                videoHeight = h
                val view = textureView
                if (view != null && view.width > 0 && view.height > 0) {
                    applyCenterCrop(view.width, view.height)
                }
            }
            mp.setOnPreparedListener { readyMp ->
                if (released || player !== readyMp) return@setOnPreparedListener
                prepared = true
                videoWidth = readyMp.videoWidth
                videoHeight = readyMp.videoHeight
                val view = textureView
                if (view != null && view.width > 0 && view.height > 0) {
                    applyCenterCrop(view.width, view.height)
                }
                onReadyChanged(true)
                runCatching {
                    if (shouldPlay) {
                        readyMp.start()
                    } else {
                        readyMp.seekTo(1)
                    }
                }
            }
            mp.setOnErrorListener { failedMp, _, _ ->
                if (player === failedMp) {
                    prepared = false
                    onReadyChanged(false)
                }
                true
            }
            mp.prepareAsync()
        }.onFailure {
            resetPlayer()
        }
    }

    private fun applyCenterCrop(viewWidth: Int, viewHeight: Int) {
        val view = textureView ?: return
        if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) return
        val vw = viewWidth.toFloat()
        val vh = viewHeight.toFloat()
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = vw / vh
        val scaleX: Float
        val scaleY: Float
        if (videoAspect > viewAspect) {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, vw / 2f, vh / 2f)
        view.setTransform(matrix)
    }

    private fun resetPlayer() {
        val wasPrepared = prepared
        prepared = false
        val mp = player
        player = null
        if (mp != null) {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.setOnVideoSizeChangedListener(null) }
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        if (wasPrepared) {
            onReadyChanged(false)
        }
    }

    fun release() {
        released = true
        resetPlayer()
        textureView?.surfaceTextureListener = null
        textureView = null
        surface?.release()
        surface = null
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
    val density = LocalDensity.current.density
    val latestOnReady by rememberUpdatedState(onReadyChanged)
    val controller = remember {
        AndroidClipVideoController(onReadyChanged = { ready -> latestOnReady(ready) })
    }

    DisposableEffect(controller) {
        onDispose {
            controller.release()
        }
    }

    val clampedBlur = blurProgress.coerceIn(0f, 1f)
    fun applyBlur(view: TextureView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (clampedBlur > 0.005f) {
                val radiusPx = (clampedBlur * 28f * density).coerceAtLeast(1f)
                view.setRenderEffect(
                    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP),
                )
            } else {
                view.setRenderEffect(null)
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                controller.attach(this)
                controller.update(videoUrl, playing)
                applyBlur(this)
            }
        },
        update = { view ->
            controller.update(videoUrl, playing)
            applyBlur(view)
        },
    )
    return true
}
