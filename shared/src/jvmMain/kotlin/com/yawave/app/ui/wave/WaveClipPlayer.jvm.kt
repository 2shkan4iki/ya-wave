package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.yawave.app.audio.DesktopMediaTools
import java.io.BufferedInputStream
import java.io.EOFException
import java.util.concurrent.atomic.AtomicBoolean
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

/**
 * JVM FFmpeg PPM (`P6`) 24 FPS video clip decoder ported from FckYMusic `crates/core/src/clips.rs`.
 */
@Composable
actual fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap? {
    var frame by remember(videoUrl) { mutableStateOf<ImageBitmap?>(null) }
    val playingRef = remember { AtomicBoolean(playing) }
    playingRef.set(playing)

    DisposableEffect(videoUrl) {
        if (videoUrl.isNullOrBlank()) {
            frame = null
            return@DisposableEffect onDispose {}
        }

        val stopped = AtomicBoolean(false)
        var process: Process? = null

        val thread = Thread({
            try {
                val cmd = listOf(
                    DesktopMediaTools().ffmpeg() ?: return@Thread,
                    "-nostdin",
                    "-loglevel", "error",
                    "-stream_loop", "-1",
                    "-i", videoUrl,
                    "-an", "-sn", "-dn",
                    "-vf", "scale='min(640,iw)':'min(640,ih)':force_original_aspect_ratio=decrease:flags=lanczos,fps=20",
                    "-f", "image2pipe",
                    "-vcodec", "ppm",
                    "pipe:1",
                )
                val proc = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                process = proc
                val input = BufferedInputStream(proc.inputStream, 1 shl 16)

                var rgbBuf = ByteArray(0)
                var rgbaBuf = ByteArray(0)
                val frameIntervalMs = 50L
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
                        frame = bitmap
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
                runCatching { process?.destroyForcibly() }
            }
        }, "yawave-clip-decoder").apply {
            isDaemon = true
        }
        thread.start()

        onDispose {
            stopped.set(true)
            runCatching { process?.destroyForcibly() }
            runCatching { thread.interrupt() }
            frame = null
        }
    }

    return frame
}

@Composable
actual fun WaveClipVideoSurface(
    videoUrl: String?,
    playing: Boolean,
    modifier: Modifier,
    onReadyChanged: (Boolean) -> Unit,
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
