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
import kotlin.math.roundToInt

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
    blurTopEndFraction: Float,
    blurBottomStartFraction: Float,
    alpha: Float,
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

    val clampedBlur by rememberUpdatedState(blurProgress.coerceIn(0f, 1f))
    val currentTopEnd by rememberUpdatedState(blurTopEndFraction.coerceIn(0f, 1f))
    val currentBotStart by rememberUpdatedState(blurBottomStartFraction.coerceIn(0f, 1f))
    val currentAlpha by rememberUpdatedState(alpha.coerceIn(0f, 1f))
    val lastBlurState = remember { intArrayOf(-1, -1, -1, -1) }
    fun applyAlpha(view: TextureView) {
        // Keep TextureView always VISIBLE so onSurfaceTextureAvailable fires even when alpha starts at 0f.
        val clamped = currentAlpha
        if (view.alpha != clamped) {
            view.alpha = clamped
        }
        if (view.visibility != android.view.View.VISIBLE) {
            view.visibility = android.view.View.VISIBLE
        }
    }
    fun applyBlur(view: TextureView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blur = clampedBlur
            val topEnd = currentTopEnd
            val botStart = currentBotStart
            val height = view.height
            val blurQ = (blur * 100f).roundToInt()
            val topQ = (topEnd * 100f).roundToInt()
            val botQ = (botStart * 100f).roundToInt()
            if (
                lastBlurState[0] == blurQ &&
                lastBlurState[1] == topQ &&
                lastBlurState[2] == botQ &&
                lastBlurState[3] == height
            ) {
                return
            }
            lastBlurState[0] = blurQ
            lastBlurState[1] = topQ
            lastBlurState[2] = botQ
            lastBlurState[3] = height
            when {
                blur > 0.005f -> {
                    val radiusPx = (blur * 28f * density).coerceAtLeast(1f)
                    view.setRenderEffect(
                        RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP),
                    )
                }

                (topEnd > 0.005f || botStart < 0.995f) && height > 0 -> {
                    val radiusPx = (24f * density).coerceAtLeast(1f)
                    val blurEffect = RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                    val hasTop = topEnd > 0.005f
                    val hasBot = botStart < 0.995f
                    val topClear = if (hasTop) topEnd.coerceIn(0.02f, 0.45f) else 0f
                    val topPeak = if (hasTop) (topClear * 0.45f).coerceIn(0f, topClear - 0.01f) else 0f
                    val bStart = if (hasBot) botStart.coerceIn(topClear + 0.05f, 0.98f) else 1f
                    val bFull = if (hasBot) (bStart + (1f - bStart) * 0.35f).coerceIn(bStart + 0.01f, 1f) else 1f
                    val (gradColors, gradStops) = when {
                        hasTop && hasBot -> intArrayOf(
                            0xFFFFFFFF.toInt(),
                            0xFFFFFFFF.toInt(),
                            0x00000000,
                            0x00000000,
                            0xFFFFFFFF.toInt(),
                            0xFFFFFFFF.toInt(),
                        ) to floatArrayOf(0f, topPeak, topClear, bStart, bFull, 1f)

                        hasTop -> intArrayOf(
                            0xFFFFFFFF.toInt(),
                            0xFFFFFFFF.toInt(),
                            0x00000000,
                            0x00000000,
                        ) to floatArrayOf(0f, topPeak, topClear, 1f)

                        else -> intArrayOf(
                            0x00000000,
                            0x00000000,
                            0xFFFFFFFF.toInt(),
                            0xFFFFFFFF.toInt(),
                        ) to floatArrayOf(0f, bStart, bFull, 1f)
                    }
                    val maskShader = android.graphics.LinearGradient(
                        0f,
                        0f,
                        0f,
                        height.toFloat(),
                        gradColors,
                        gradStops,
                        Shader.TileMode.CLAMP,
                    )
                    val maskedBlur = RenderEffect.createBlendModeEffect(
                        RenderEffect.createShaderEffect(maskShader),
                        blurEffect,
                        android.graphics.BlendMode.SRC_IN,
                    )
                    val combined = RenderEffect.createBlendModeEffect(
                        RenderEffect.createOffsetEffect(0f, 0f),
                        maskedBlur,
                        android.graphics.BlendMode.SRC_OVER,
                    )
                    view.setRenderEffect(combined)
                }

                else -> {
                    view.setRenderEffect(null)
                }
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            lastBlurState.fill(-1)
            TextureView(ctx).apply {
                isOpaque = false
                controller.attach(this)
                controller.update(videoUrl, playing)
                addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
                    if ((bottom - top) != (oldBottom - oldTop) && v is TextureView) {
                        applyBlur(v)
                    }
                }
                applyBlur(this)
                applyAlpha(this)
            }
        },
        update = { view ->
            controller.update(videoUrl, playing)
            applyBlur(view)
            applyAlpha(view)
        },
    )
    return true
}
