package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.ImageBitmap
import com.yawave.app.audio.easeBeat
import com.yawave.app.network.model.RgbColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Create a platform [ImageBitmap] from a premultiplied RGBA buffer.
 */
expect fun createPremulRgbaBitmap(width: Int, height: Int, rgbaPremulBytes: ByteArray): ImageBitmap

/**
 * My Vibe animation engine implementing the procedural vibe shader.
 */
data class VibeHsl(val h: Double, val s: Double, val l: Double)

data class VibePalette(
    val top: VibeHsl,
    val middle: VibeHsl,
    val bottom: VibeHsl,
) {
    companion object {
        /** Default My Vibe colors while idle: yellow, pink, and purple. */
        val DEFAULT = VibePalette(
            top = VibeHsl(50.0, 1.0, 0.5),
            middle = VibeHsl(330.0, 1.0, 0.5),
            bottom = VibeHsl(300.0, 1.0, 0.5),
        )

        /** Seasonal winter palette: snow-white, frosted cyan, and glacial ice blue. */
        val WINTER = VibePalette(
            top = VibeHsl(200.0, 0.85, 0.90),
            middle = VibeHsl(196.0, 0.92, 0.62),
            bottom = VibeHsl(216.0, 0.88, 0.44),
        )

        /**
         * Seasonal winter palette tinted by the active track color while preserving
         * the icy, snowy winter character (frost-white top, aurora-tinted middle, glacial bottom).
         */
        fun winterFromRgb(rgb: RgbColor?): VibePalette {
            if (rgb == null) return WINTER
            val (trackH, trackS100, trackL100) = rgbToHsl(rgb.r, rgb.g, rgb.b)
            val trackS = (trackS100 / 100.0).coerceIn(0.0, 1.0)
            val trackL = (trackL100 / 100.0).coerceIn(0.0, 1.0)
            // If the track color is nearly neutral/achromatic, keep pure winter hues.
            val chromaScale = (trackS / 0.25).coerceIn(0.0, 1.0)

            fun blendWinter(
                base: VibeHsl,
                hueWeight: Double,
                satWeight: Double,
                lightWeight: Double,
                minS: Double,
                maxS: Double,
                minL: Double,
                maxL: Double,
            ): VibeHsl {
                val h = lerpHue(base.h, trackH, hueWeight * chromaScale)
                val s = (base.s + (trackS - base.s) * satWeight).coerceIn(minS, maxS)
                val l = (base.l + (trackL - base.l) * lightWeight).coerceIn(minL, maxL)
                return VibeHsl(h = h, s = s, l = l)
            }

            return VibePalette(
                top = blendWinter(
                    base = WINTER.top,
                    hueWeight = 0.22,
                    satWeight = 0.20,
                    lightWeight = 0.08,
                    minS = 0.55,
                    maxS = 0.88,
                    minL = 0.85,
                    maxL = 0.93,
                ),
                middle = blendWinter(
                    base = WINTER.middle,
                    hueWeight = 0.48,
                    satWeight = 0.30,
                    lightWeight = 0.18,
                    minS = 0.62,
                    maxS = 0.95,
                    minL = 0.54,
                    maxL = 0.68,
                ),
                bottom = blendWinter(
                    base = WINTER.bottom,
                    hueWeight = 0.36,
                    satWeight = 0.28,
                    lightWeight = 0.18,
                    minS = 0.58,
                    maxS = 0.92,
                    minL = 0.36,
                    maxL = 0.50,
                ),
            )
        }

        private fun lerpHue(fromDeg: Double, toDeg: Double, t: Double): Double {
            val delta = (((toDeg - fromDeg) % 360.0) + 540.0) % 360.0 - 180.0
            return ((fromDeg + delta * t) % 360.0 + 360.0) % 360.0
        }

        /** Derive palette colors from the active track or vibe accent color. */
        fun fromRgb(rgb: RgbColor): VibePalette {
            val (h, s, l) = rgbToHsl(rgb.r, rgb.g, rgb.b)
            fun hsl(ds: Double, dl: Double) = VibeHsl(
                h = h.coerceIn(0.0, 360.0),
                s = ((s + ds) / 100.0).coerceIn(0.0, 1.0),
                l = ((l + dl) / 100.0).coerceIn(0.0, 1.0),
            )
            return VibePalette(
                top = hsl(15.0, 10.0),
                middle = hsl(15.0, 5.0),
                bottom = hsl(0.0, 0.0),
            )
        }

        private fun rgbToHsl(rInt: Int, gInt: Int, bInt: Int): Triple<Double, Double, Double> {
            val r = rInt.coerceIn(0, 255) / 255.0
            val g = gInt.coerceIn(0, 255) / 255.0
            val b = bInt.coerceIn(0, 255) / 255.0
            val minC = min(r, min(g, b))
            val maxC = max(r, max(g, b))
            val d = maxC - minC
            val l = (minC + maxC) / 2.0
            var h = when {
                d == 0.0 -> 0.0
                maxC == r -> ((g - b) / d) % 6.0
                maxC == g -> (b - r) / d + 2.0
                else -> (r - g) / d + 4.0
            }
            h = round(h * 60.0)
            if (h < 0.0) h += 360.0
            val s = if (d == 0.0) 0.0 else d / (1.0 - abs(2.0 * l - 1.0))
            val tenth = { v: Double -> round(v * 1000.0) / 10.0 }
            return Triple(h, tenth(s), tenth(l))
        }
    }
}

private fun hslToRgb(h: Double, s: Double, l: Double): DoubleArray {
    fun f(n: Double): Double {
        val k = ((n + h / 30.0) % 12.0 + 12.0) % 12.0
        val a = s * min(l, 1.0 - l)
        return l - a * min(k - 3.0, 9.0 - k).coerceIn(-1.0, 1.0)
    }
    return doubleArrayOf(f(0.0), f(8.0), f(4.0))
}

private class VibeTween(initial: Double, private val durationMs: Double) {
    var cur: Double = initial
        private set
    private var start: Double = initial
    private var target: Double = initial
    private var elapsed: Double = 0.0
    private var activeDurationMs: Double = durationMs
    private var settled: Boolean = true

    val isSettled: Boolean
        get() = settled || abs(target - cur) <= 0.004

    fun update(newTarget: Double, newDurationMs: Double = durationMs) {
        if (abs(newTarget - target) <= 1e-6 && !settled) return
        start = cur
        target = newTarget
        activeDurationMs = newDurationMs.coerceAtLeast(1.0)
        elapsed = 0.0
        settled = abs(target - cur) <= 1e-6
        if (settled) cur = target
    }

    fun next(dtMs: Double) {
        if (settled) return
        elapsed += dtMs.coerceAtLeast(0.0)
        val t = (elapsed / activeDurationMs).coerceIn(0.0, 1.0)
        val inv = 1.0 - t
        val eased = 1.0 - inv * inv * inv
        cur = start + (target - start) * eased
        if (t >= 1.0) {
            cur = target
            settled = true
        }
    }
}

private class VibeTint(hue: Double) {
    private val channels = hslToRgb(hue, 1.0, 0.5).map { VibeTween(it, 3000.0) }

    fun update(hsl: VibeHsl) {
        val rgb = hslToRgb(hsl.h, hsl.s, hsl.l)
        for (i in 0..2) channels[i].update(rgb[i])
    }

    fun next(dtMs: Double) {
        for (i in 0..2) channels[i].next(dtMs)
    }

    fun fill(dst: FloatArray, offset: Int) {
        dst[offset] = channels[0].cur.toFloat()
        dst[offset + 1] = channels[1].cur.toFloat()
        dst[offset + 2] = channels[2].cur.toFloat()
    }
}

class VibeUniforms(
    var time: Float = 0f,
    /** Six RGB colors packed as 18 floats: start [bottom, middle, top] followed by end [bottom, middle, top]. */
    val colors: FloatArray = FloatArray(18),
    val audio: FloatArray = FloatArray(3),
    val react: FloatArray = FloatArray(3),
)

private const val STATIC_VIBE_TIME = 123.6f
private const val STATIC_WAVE_RES = 256

/**
 * Build settled [VibeUniforms] for a static (non-animated) Light Mode render of the real My Vibe shader.
 */
fun buildStaticVibeUniforms(palette: VibePalette): VibeUniforms {
    val bottomRgb = hslToRgb(palette.bottom.h, palette.bottom.s, palette.bottom.l)
    val middleRgb = hslToRgb(palette.middle.h, palette.middle.s, palette.middle.l)
    val topRgb = hslToRgb(palette.top.h, palette.top.s, palette.top.l)
    val colors = FloatArray(18)
    fun fill(rgb: DoubleArray, offset: Int) {
        colors[offset] = rgb[0].toFloat()
        colors[offset + 1] = rgb[1].toFloat()
        colors[offset + 2] = rgb[2].toFloat()
    }
    fill(bottomRgb, 0)
    fill(middleRgb, 3)
    fill(topRgb, 6)
    fill(bottomRgb, 9)
    fill(middleRgb, 12)
    fill(topRgb, 15)
    return VibeUniforms(
        time = STATIC_VIBE_TIME,
        colors = colors,
        audio = floatArrayOf(0.24f, 0.20f, 0.16f),
        react = floatArrayOf(0f, 0f, 0f),
    )
}

/**
 * Stateless, thread-safe render of a single static Wave frame for [palette].
 */
fun renderStaticWaveBitmap(palette: VibePalette): ImageBitmap {
    val renderer = OriginalVibeRenderer(res = STATIC_WAVE_RES, grid = 2)
    renderer.renderFrame(buildStaticVibeUniforms(palette))
    return createPremulRgbaBitmap(renderer.res, renderer.res, renderer.rgbaBuffer)
}

/**
 * Lightweight UI-thread LRU cache for static Light Mode Wave bitmaps keyed by [VibePalette].
 */
internal object StaticWaveBitmapCache {
    private const val MAX_ENTRIES = 8
    private val entries = LinkedHashMap<VibePalette, ImageBitmap>()

    fun get(palette: VibePalette): ImageBitmap? {
        val hit = entries.remove(palette) ?: return null
        entries[palette] = hit
        return hit
    }

    fun put(palette: VibePalette, bitmap: ImageBitmap) {
        entries.remove(palette)
        entries[palette] = bitmap
        while (entries.size > MAX_ENTRIES) {
            val oldestKey = entries.keys.firstOrNull() ?: break
            entries.remove(oldestKey)
        }
    }
}

class VibeWorkerState(initialTime: Double = 123.0) {
    private val energy = VibeTween(0.12, 1000.0)
    private val playPresence = VibeTween(0.0, 650.0)
    private var time: Double = initialTime
    private val top = arrayOf(VibeTint(50.0), VibeTint(50.0))
    private val middle = arrayOf(VibeTint(300.0), VibeTint(320.0))
    private val bottom = arrayOf(VibeTint(290.0), VibeTint(325.0))
    private val react = Array(3) { VibeTween(0.0, 600.0) }
    private val reactTimers = mutableListOf<Triple<Double, Int, Double>>()
    private var clockMs: Double = 0.0
    private var lastPalette: VibePalette? = null
    private var playing: Boolean = false
    private var smoothedPauseBeat: Float = 0f

    val pauseOpacityFactor: Float
        get() = (0.34 + 0.66 * playPresence.cur.coerceIn(0.0, 1.0)).toFloat()

    val pauseScaleFactor: Float
        get() = (0.86 + 0.14 * playPresence.cur.coerceIn(0.0, 1.0)).toFloat()

    val isTransitioning: Boolean
        get() = !playPresence.isSettled ||
            !energy.isSettled ||
            reactTimers.isNotEmpty() ||
            react.any { !it.isSettled } ||
            (!playing && smoothedPauseBeat > 0.002f)

    fun triggerLike() {
        react[0].update(0.7)
        reactTimers.add(Triple(clockMs + 100.0, 1, 0.7))
        reactTimers.add(Triple(clockMs + 150.0, 2, 0.7))
        reactTimers.add(Triple(clockMs + 850.0, 0, 0.0))
        reactTimers.add(Triple(clockMs + 950.0, 1, 0.0))
        reactTimers.add(Triple(clockMs + 1050.0, 2, 0.0))
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        if (isPlaying) {
            energy.update(0.4 * (0.6 + 1.0), 500.0)
            playPresence.update(1.0, 500.0)
        } else {
            energy.update(0.12, 750.0)
            playPresence.update(0.0, 750.0)
        }
    }

    fun setPalette(palette: VibePalette) {
        if (palette == lastPalette) return
        lastPalette = palette
        top.forEach { it.update(palette.top) }
        middle.forEach { it.update(palette.middle) }
        bottom.forEach { it.update(palette.bottom) }
    }

    fun step(
        dtMs: Double,
        out: VibeUniforms,
        beatLevel: Float = 0f,
        beatReactive: Boolean = false,
    ) {
        clockMs += dtMs
        if (reactTimers.isNotEmpty()) {
            val iter = reactTimers.iterator()
            while (iter.hasNext()) {
                val (atMs, circle, value) = iter.next()
                if (atMs <= clockMs) {
                    react[circle].update(value)
                    iter.remove()
                }
            }
        }
        energy.next(dtMs)
        playPresence.next(dtMs)
        top.forEach { it.next(dtMs) }
        middle.forEach { it.next(dtMs) }
        bottom.forEach { it.next(dtMs) }
        react.forEach { it.next(dtMs) }

        val presence = playPresence.cur.coerceIn(0.0, 1.0)
        val rawBeat = if (playing && beatReactive) easeBeat(beatLevel) else 0f
        if (playing && beatReactive) {
            smoothedPauseBeat = rawBeat
        } else if (presence <= 0.001) {
            smoothedPauseBeat = 0f
        } else if (smoothedPauseBeat > 0f) {
            smoothedPauseBeat = (smoothedPauseBeat * exp(-dtMs.coerceAtLeast(0.0) / 280.0)).toFloat()
            if (smoothedPauseBeat < 0.002f) smoothedPauseBeat = 0f
        }
        val effectiveBeat = if (beatReactive) {
            if (playing) rawBeat else smoothedPauseBeat
        } else {
            0f
        }
        val speedBoost = 1.0 + effectiveBeat * 0.65 * presence
        time = (time + energy.cur * speedBoost * dtMs / 1000.0) % 86400.0

        out.time = time.toFloat()
        bottom[0].fill(out.colors, 0)
        middle[0].fill(out.colors, 3)
        top[0].fill(out.colors, 6)
        bottom[1].fill(out.colors, 9)
        middle[1].fill(out.colors, 12)
        top[1].fill(out.colors, 15)
        val presenceF = presence.toFloat()
        for (i in 0..2) {
            val waveAudio = if (beatReactive) {
                (0.06f + effectiveBeat * (0.94f - i * 0.14f)).coerceIn(0f, 1f)
            } else {
                (0.18f + 0.14f * sin((time * (1.7 + i * 0.55) + i * 1.3)).toFloat()).coerceIn(0f, 1f)
            }
            out.audio[i] = if (presenceF <= 0.001f) 0f else (waveAudio * presenceF).coerceIn(0f, 1f)
            out.react[i] = react[i].cur.toFloat()
        }
    }
}

private class VibeLayer {
    var radius = 0f
    var width = 0f
    var sparkK = 0f
    var like = 0f
    var reactK = 0f
    var strengthBase = 0f
    var offset = 0f
    var scale = 1f
    var shiftX = 0f
    var shiftY = 0f
    var sinT = 0f
    var c1r = 0f
    var c1g = 0f
    var c1b = 0f
    var dcr = 0f
    var dcg = 0f
    var dcb = 0f
}

/**
 * CPU renderer for the My Vibe procedural shader using a bilinear simplex-noise grid and angular spark LUT.
 */
class OriginalVibeRenderer(
    val res: Int = DEFAULT_RES,
    private val grid: Int = 4,
) {
    companion object {
        const val DEFAULT_RES = 208
        private const val SCALE = 0.35f
        private const val OPACITY = 0.8f
        private const val MIN_ALPHA = 3
        private const val LUT = 1024
        private const val LUT_SUB = 32
        private const val CIRCLE_WIDTH_BASE = 0.8f
        private const val CIRCLE_WIDTH_STEP = 0.2f
        private const val SPARK_STRENGTH_BASE = 1.0f
        private const val SPARK_STRENGTH_STEP = 0.3f
        private const val CIRCLE_RADIUS_BASE = 0.95f
        private const val CIRCLE_RADIUS_STEP = 0.15f
        private const val CIRCLE_OFFSET_BASE = 0.0f
        private const val CIRCLE_OFFSET_STEP = 1.57f
        private const val PI_GL = 3.1415f
        private val ROTATION = arrayOf(
            floatArrayOf(-0.3f, 0.3f, 0.2f),
            floatArrayOf(-0.3f, -0.3f, -0.2f),
            floatArrayOf(-0.3f, -0.3f, 0.2f),
        )
    }

    private val axis = FloatArray(res) { i -> ((i + 0.5f) / res * 2f - 1f) / SCALE }
    private val angleIdx = IntArray(res * res)
    private val lut = FloatArray(LUT + 1)
    private val gridN = (res - 1) / grid + 2
    private val grids = Array(4) { FloatArray(gridN * gridN) { Float.NaN } }
    private val layers = Array(3) { VibeLayer() }
    val rgbaBuffer = ByteArray(res * res * 4)

    init {
        val span = (LUT * LUT_SUB).toDouble()
        val twoPi = 2.0 * PI
        for (row in 0 until res) {
            val y = axis[res - 1 - row].toDouble()
            val rowOff = row * res
            for (col in 0 until res) {
                val a = atan2(y, axis[col].toDouble())
                val pos = round((a + PI) / twoPi * span).toInt()
                angleIdx[rowOff + col] = ((pos % (LUT * LUT_SUB)) + (LUT * LUT_SUB)) % (LUT * LUT_SUB)
            }
        }
    }

    fun renderFrame(u: VibeUniforms, opacity: Float = OPACITY): Int {
        rgbaBuffer.fill(0)
        val time = u.time
        val twoPi = (2.0 * PI).toFloat()
        for (k in 0 until LUT) {
            val a = (-PI).toFloat() + twoPi * k / LUT
            lut[k] = spark(a, time)
        }
        lut[LUT] = lut[0]
        for (g in grids) g.fill(Float.NaN)

        for (i in 0..2) {
            val l = layers[i]
            val fi = i.toFloat()
            val like = u.react[i]
            val audio = u.audio[i]
            val offset = CIRCLE_OFFSET_BASE + CIRCLE_OFFSET_STEP * fi
            val rot = ROTATION[i]
            val ang = time * rot[2]
            val s = sin(ang)
            val c = cos(ang)
            val strength = max(like, audio)
            l.radius = CIRCLE_RADIUS_BASE - CIRCLE_RADIUS_STEP * fi
            l.width = CIRCLE_WIDTH_BASE - CIRCLE_WIDTH_STEP * fi
            l.sparkK = SPARK_STRENGTH_BASE - SPARK_STRENGTH_STEP * fi
            l.like = like
            l.reactK = max(like, audio * 0.6f) * 50f
            l.strengthBase = 0.15f * (1f + 1.5f * (-sin(time * 2f + offset * 0.5f) * 0.5f)) + 0.3f * strength
            l.offset = offset
            l.scale = 1f - like * 0.5f
            l.shiftX = rot[0] * c - rot[1] * s
            l.shiftY = rot[0] * s + rot[1] * c
            l.sinT = sin(time + offset)
            val c1Off = i * 3
            val c2Off = (i + 3) * 3
            l.c1r = u.colors[c1Off]
            l.c1g = u.colors[c1Off + 1]
            l.c1b = u.colors[c1Off + 2]
            l.dcr = u.colors[c2Off] - l.c1r
            l.dcg = u.colors[c2Off + 1] - l.c1g
            l.dcb = u.colors[c2Off + 2] - l.c1b
        }

        val edge = FloatArray(3)
        var nonEmptyPixels = 0

        for (row in 0 until res) {
            val uy = axis[res - 1 - row]
            val rowOff = row * res
            for (col in 0 until res) {
                val ux = axis[col]
                val len = sqrt(ux * ux + uy * uy)
                val pos = angleIdx[rowOff + col]
                val k = pos / LUT_SUB
                val frac = (pos % LUT_SUB).toFloat() / LUT_SUB
                val sp = lut[k] + (lut[k + 1] - lut[k]) * frac

                var reach = 0f
                for (i in 0..2) {
                    val l = layers[i]
                    val base = l.sparkK * sp
                    val e = l.radius + l.width * 0.5f + base * (1f + l.reactK * base)
                    edge[i] = e
                    if (e > reach) reach = e
                }
                if (len >= reach + 0.3f) continue

                val n0 = sampleNoise(0, col, row, layers[0], time)
                var rr = 0f
                var gg = 0f
                var bb = 0f
                var alpha = 0f

                for (i in 0..2) {
                    val l = layers[i]
                    val outer = edge[i] + 0.3f * n0
                    if (len >= outer) continue

                    val lx = ux * l.scale + l.shiftX
                    val ly = uy * l.scale + l.shiftY
                    val llen = sqrt(lx * lx + ly * ly)
                    val r0 = sampleNoise(i + 1, col, row, l, time)
                    val v0 = smoothstep(r0 + 0.1f + (l.sinT + 1f), r0, llen)
                    val a = v0 * smoothstep(outer, 0.5f, len)
                    if (a <= 0f) continue

                    val d0 = abs(llen - r0)
                    val glow = l.strengthBase / (1f + d0 + d0 * 10f)
                    val flash = 0.6f * l.like * (1f - smoothstep(0.2f, outer * 0.8f, len))
                    val m = ly * 2f

                    val colR = (l.c1r + l.dcr * m + glow).coerceIn(0f, 1f) + flash
                    val colG = (l.c1g + l.dcg * m + glow).coerceIn(0f, 1f) + flash
                    val colB = (l.c1b + l.dcb * m + glow).coerceIn(0f, 1f) + flash
                    rr += (colR - rr) * a
                    gg += (colG - gg) * a
                    bb += (colB - bb) * a
                    if (a > alpha) alpha = a
                }
                if (alpha <= 0f) continue

                val a = min(alpha, 1f) * opacity
                val alpha8 = (a * 255f + 0.5f).toInt().coerceIn(0, 255)
                if (alpha8 < MIN_ALPHA) continue

                val p = (rowOff + col) * 4
                rgbaBuffer[p] = (rr.coerceIn(0f, 1f) * a * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                rgbaBuffer[p + 1] = (gg.coerceIn(0f, 1f) * a * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                rgbaBuffer[p + 2] = (bb.coerceIn(0f, 1f) * a * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                rgbaBuffer[p + 3] = alpha8.toByte()
                nonEmptyPixels++
            }
        }
        return nonEmptyPixels
    }

    private fun sampleNoise(which: Int, col: Int, row: Int, layer: VibeLayer, time: Float): Float {
        val gx = col / grid
        val gy = row / grid
        val tx = (col % grid).toFloat() / grid
        val ty = (row % grid).toFloat() / grid
        val gArr = grids[which]

        fun getNode(dx: Int, dy: Int): Float {
            val at = (gy + dy) * gridN + (gx + dx)
            var n = gArr[at]
            if (n.isNaN()) {
                val ux = (((gx + dx) * grid + 0.5f) / res * 2f - 1f) / SCALE
                val uy = -((((gy + dy) * grid + 0.5f) / res * 2f - 1f) / SCALE)
                n = if (which == 0) {
                    snoise3(ux * 1.2f, uy * 1.2f, time * 0.5f)
                } else {
                    val lx = ux * layer.scale + layer.shiftX
                    val ly = uy * layer.scale + layer.shiftY
                    snoise3(lx * 1.2f + layer.offset, ly * 1.2f + layer.offset, time * 0.5f + layer.offset) * 0.5f + 0.5f
                }
                gArr[at] = n
            }
            return n
        }

        val v00 = getNode(0, 0)
        val v10 = getNode(1, 0)
        val v01 = getNode(0, 1)
        val v11 = getNode(1, 1)
        val top = v00 + (v10 - v00) * tx
        val bottom = v01 + (v11 - v01) * tx
        return top + (bottom - top) * ty
    }

    private fun fract(x: Float): Float = x - floor(x)

    private fun mod289(x: Float): Float = x - 289f * floor(x / 289f)

    private fun permute(x: Float): Float = mod289((x * 34f + 1f) * x)

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun snoise3(vx: Float, vy: Float, vz: Float): Float {
        val cx = 0.1666667f
        val cy = 0.3333333f
        val s = (vx + vy + vz) * cy
        var ix = floor(vx + s)
        var iy = floor(vy + s)
        var iz = floor(vz + s)
        val t = (ix + iy + iz) * cx
        val x0x = vx - ix + t
        val x0y = vy - iy + t
        val x0z = vz - iz + t

        val g0 = if (x0x < x0y) 0f else 1f
        val g1 = if (x0y < x0z) 0f else 1f
        val g2 = if (x0z < x0x) 0f else 1f
        val l0 = 1f - g0
        val l1 = 1f - g1
        val l2 = 1f - g2

        val i1x = min(g0, l2)
        val i1y = min(g1, l0)
        val i1z = min(g2, l1)
        val i2x = max(g0, l2)
        val i2y = max(g1, l0)
        val i2z = max(g2, l1)

        val x1x = x0x - i1x + cx
        val x1y = x0y - i1y + cx
        val x1z = x0z - i1z + cx
        val x2x = x0x - i2x + 2f * cx
        val x2y = x0y - i2y + 2f * cx
        val x2z = x0z - i2z + 2f * cx
        val x3x = x0x - 1f + 3f * cx
        val x3y = x0y - 1f + 3f * cx
        val x3z = x0z - 1f + 3f * cx

        ix = mod289(ix)
        iy = mod289(iy)
        iz = mod289(iz)

        val n = 0.14285715f
        val ns0 = 2f * n
        val ns1 = 0.5f * n - 1f

        fun corner(ox: Float, oy: Float, oz: Float, kx: Float, ky: Float, kz: Float): Float {
            val p = permute(permute(permute(iz + oz) + iy + oy) + ix + ox)
            val j = p - 49f * floor(p * n * n)
            val xUnder = floor(j * n)
            val yUnder = floor(j - 7f * xUnder)
            val x = xUnder * ns0 + ns1
            val y = yUnder * ns0 + ns1
            val h = 1f - abs(x) - abs(y)
            val sh = if (h > 0f) 0f else -1f
            var gx = x + (floor(x) * 2f + 1f) * sh
            var gy = y + (floor(y) * 2f + 1f) * sh
            var gz = h
            val norm = 1.7928429f - 0.85373473f * (gx * gx + gy * gy + gz * gz)
            gx *= norm
            gy *= norm
            gz *= norm
            val m0 = max(0.6f - (kx * kx + ky * ky + kz * kz), 0f)
            val m2 = m0 * m0
            return m2 * m2 * (gx * kx + gy * ky + gz * kz)
        }

        val sum = corner(0f, 0f, 0f, x0x, x0y, x0z) +
            corner(i1x, i1y, i1z, x1x, x1y, x1z) +
            corner(i2x, i2y, i2z, x2x, x2y, x2z) +
            corner(1f, 1f, 1f, x3x, x3y, x3z)
        return 42f * sum
    }

    private fun tri(x: Float): Float = abs(fract(x) - 0.5f)

    private fun triNoise(px0: Float, py0: Float, pz0: Float, time: Float): Float {
        var px = px0
        var py = py0
        var pz = pz0
        var bpx = px0
        var bpy = py0
        var bpz = pz0
        var z = 0.4f
        var rz = 0.1f
        val shift = time * 0.1f * 0.1f
        for (iter in 0 until 5) {
            val qx = bpx * 0.01f
            val qy = bpy * 0.01f
            val qz = bpz * 0.01f
            val dg0 = tri(qz + tri(qy * 20f))
            val dg1 = tri(qz + tri(qx))
            val dg2 = tri(qy + tri(qx))
            px = (px + dg0 + shift) * 1.6f
            py = (py + dg1 + shift) * 1.6f
            pz = (pz + dg2 + shift) * 1.6f
            bpx *= 4f
            bpy *= 4f
            bpz *= 4f
            z *= 0.9f
            rz += tri(pz + tri(0.6f * px + 0.1f * tri(py))) / z
        }
        return smoothstep(0f, 8f, rz + sin(rz + sin(z) * 2.8f) * 2.2f)
    }

    private fun spark(angle: Float, time: Float): Float {
        val idx = (angle / PI_GL) / 2f
        val s = sin(PI_GL)
        val c = cos(PI_GL)
        val x = cos(angle)
        val y = sin(angle)
        val pa1 = atan2(x * s + y * c, x * c - y * s)
        val idx1 = (pa1 / PI_GL) / 2f
        val idx21 = (pa1 / PI_GL + 1f) / 2f * PI_GL
        var v = triNoise(idx, 0f, 0f, time)
        val seam = smoothstep(0.9f, 1f, sin(idx21))
        if (seam > 0f) {
            v += (triNoise(idx1, 0f, idx1, time) - v) * seam
        }
        v = v * 0.2f + v.pow(10)
        return smoothstep(0f, max(v, 1e-5f), 0.3f) * v
    }
}
