package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.yawave.app.audio.DesktopMediaTools
import java.awt.Frame
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowStateListener
import java.io.BufferedInputStream
import java.io.EOFException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

/** AWT delivers visibility events even when the Compose frame clock is suspended. */
internal class WaveClipVisibility(private val start: () -> AutoCloseable) : AutoCloseable {
    private var decoder: AutoCloseable? = null

    fun update(showing: Boolean, windowState: Int) {
        if (!showing || windowState and Frame.ICONIFIED != 0) {
            close()
        } else if (decoder == null) {
            decoder = start()
        }
    }

    override fun close() {
        decoder?.close()
        decoder = null
    }
}

internal fun resolveDesktopClipDecodeMaxPx(windowWidthPx: Int, windowHeightPx: Int): Int {
    val maxDim = maxOf(windowWidthPx, windowHeightPx)
    return when {
        maxDim <= 0 -> 1280
        maxDim <= 720 -> 640
        maxDim <= 1120 -> 960
        maxDim <= 1600 -> 1280
        else -> 1920
    }
}

private fun windowPhysicalDecodeMaxPx(window: Window?): Int {
    if (window == null) return 1280
    val transform = runCatching { window.graphicsConfiguration?.defaultTransform }.getOrNull()
    val scaleX = (transform?.scaleX ?: 1.0).takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    val scaleY = (transform?.scaleY ?: 1.0).takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    val physW = (window.width * scaleX).roundToInt()
    val physH = (window.height * scaleY).roundToInt()
    return resolveDesktopClipDecodeMaxPx(physW, physH)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap? {
    var frame by remember(videoUrl) { mutableStateOf<ImageBitmap?>(null) }
    val playingRef = remember { AtomicBoolean(playing) }
    playingRef.set(playing)

    val window = LocalAwtWindow.current
    var pendingDecodeMaxPx by remember(window) { mutableIntStateOf(windowPhysicalDecodeMaxPx(window)) }
    var decodeMaxPx by remember(window) { mutableIntStateOf(pendingDecodeMaxPx) }

    LaunchedEffect(pendingDecodeMaxPx) {
        if (pendingDecodeMaxPx != decodeMaxPx) {
            delay(350L)
            decodeMaxPx = pendingDecodeMaxPx
        }
    }

    DisposableEffect(window) {
        if (window == null) return@DisposableEffect onDispose {}
        val resizeListener = object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                pendingDecodeMaxPx = windowPhysicalDecodeMaxPx(window)
            }
        }
        window.addComponentListener(resizeListener)
        pendingDecodeMaxPx = windowPhysicalDecodeMaxPx(window)
        onDispose {
            window.removeComponentListener(resizeListener)
        }
    }

    DisposableEffect(videoUrl, window, decodeMaxPx) {
        if (videoUrl.isNullOrBlank()) {
            frame = null
            return@DisposableEffect onDispose {}
        }

        val clip = WaveClipVisibility { startClipDecoder(videoUrl, decodeMaxPx, playingRef) { frame = it } }
        fun refresh() = clip.update(window?.isShowing ?: true, (window as? Frame)?.extendedState ?: Frame.NORMAL)
        val visibility = object : ComponentAdapter() {
            override fun componentShown(event: ComponentEvent) = refresh()
            override fun componentHidden(event: ComponentEvent) = refresh()
        }
        val placement = WindowStateListener { refresh() }
        window?.addComponentListener(visibility)
        window?.addWindowStateListener(placement)
        refresh()
        onDispose {
            window?.removeComponentListener(visibility)
            window?.removeWindowStateListener(placement)
            clip.close()
        }
    }
    return frame
}

/** 24 FPS adaptive PPM decoder based on FckYMusic crates/core/src/clips.rs. */
private fun startClipDecoder(
    videoUrl: String,
    maxDimPx: Int,
    playingRef: AtomicBoolean,
    onFrame: (ImageBitmap) -> Unit,
): AutoCloseable {
    val stopped = AtomicBoolean(false)
    val process = AtomicReference<Process?>()

    val thread = Thread({
        try {
            val safeMaxDim = maxDimPx.coerceIn(640, 1920)
            val cmd = listOf(
                DesktopMediaTools().ffmpeg() ?: return@Thread,
                "-nostdin",
                "-loglevel", "error",
                "-stream_loop", "-1",
                "-i", videoUrl,
                "-an", "-sn", "-dn",
                "-vf", "scale='min($safeMaxDim,iw)':'min($safeMaxDim,ih)':force_original_aspect_ratio=decrease:flags=lanczos,fps=24",
                "-f", "image2pipe",
                "-vcodec", "ppm",
                "pipe:1",
            )
            val proc = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process.set(proc)
            if (stopped.get()) return@Thread
            val input = BufferedInputStream(proc.inputStream, 1 shl 16)

            var rgbBuf = ByteArray(0)
            var rgbaBuf = ByteArray(0)
            val frameIntervalMs = 42L
            var nextFrameAt = System.currentTimeMillis()

            while (!stopped.get()) {
                if (!playingRef.get()) {
                    Thread.sleep(60L)
                    nextFrameAt = System.currentTimeMillis()
                    continue
                }

                val header = readPpmHeader(input) ?: break
                val (w, h) = header
                val rgbLen = w * h * 3
                if (rgbLen <= 0 || w > 1920 || h > 1920) break
                if (rgbBuf.size < rgbLen) rgbBuf = ByteArray(rgbLen)
                val rgbaLen = w * h * 4
                if (rgbaBuf.size != rgbaLen) rgbaBuf = ByteArray(rgbaLen)

                readFully(input, rgbBuf, rgbLen)

                var si = 0
                var di = 0
                while (si < rgbLen) {
                    rgbaBuf[di] = rgbBuf[si]
                    rgbaBuf[di + 1] = rgbBuf[si + 1]
                    rgbaBuf[di + 2] = rgbBuf[si + 2]
                    rgbaBuf[di + 3] = 0xFF.toByte()
                    si += 3
                    di += 4
                }

                val info = ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.OPAQUE)
                val skiaImage = Image.makeRaster(info, rgbaBuf, w * 4)
                val bitmap = skiaImage.toComposeImageBitmap()
                if (!stopped.get()) {
                    onFrame(bitmap)
                }

                nextFrameAt += frameIntervalMs
                val waitMs = nextFrameAt - System.currentTimeMillis()
                if (waitMs > 2L) {
                    Thread.sleep(waitMs.coerceAtMost(80L))
                } else if (waitMs < -200L) {
                    nextFrameAt = System.currentTimeMillis()
                }
            }
        } catch (_: Throwable) {
            // Clean exit when ffmpeg is unavailable or stream closes
        } finally {
            runCatching { process.getAndSet(null)?.destroyForcibly() }
        }
    }, "yawave-clip-decoder").apply {
        isDaemon = true
    }
    thread.start()

    return AutoCloseable {
        stopped.set(true)
        runCatching { process.getAndSet(null)?.destroyForcibly() }
        thread.interrupt()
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
): Boolean = false

private fun readPpmHeader(input: BufferedInputStream): Pair<Int, Int>? {
    val tokens = ArrayList<String>(4)
    val sb = StringBuilder()
    while (tokens.size < 4) {
        val b = input.read()
        if (b == -1) return null
        val c = b.toChar()
        if (c == '#') {
            while (true) {
                val cc = input.read()
                if (cc == -1 || cc == '\n'.code) break
            }
            continue
        }
        if (c.isWhitespace()) {
            if (sb.isNotEmpty()) {
                tokens.add(sb.toString())
                sb.setLength(0)
            }
        } else {
            sb.append(c)
        }
    }
    if (tokens[0] != "P6") return null
    val w = tokens[1].toIntOrNull() ?: return null
    val h = tokens[2].toIntOrNull() ?: return null
    return w to h
}

private fun readFully(input: BufferedInputStream, dst: ByteArray, len: Int) {
    var offset = 0
    while (offset < len) {
        val n = input.read(dst, offset, len - offset)
        if (n < 0) throw EOFException()
        offset += n
    }
}
