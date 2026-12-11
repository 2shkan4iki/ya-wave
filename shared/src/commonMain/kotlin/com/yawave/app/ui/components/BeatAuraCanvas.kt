package com.yawave.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.easeBeat
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.ui.theme.ColorExtractor.toComposeColor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Polls [BassMeterBus.bassLevel] at display refresh rate while [active] is true.
 * When the active audio backend doesn't provide a raw PCM tap (e.g. external mpv),
 * produces a smooth sharpness-responsive organic pulse while [isPlaying] is true.
 */
@Composable
fun rememberBeatLevel(
    active: Boolean,
    isPlaying: Boolean,
    sharpnessPercent: Int,
): Float {
    var level by remember { mutableFloatStateOf(0f) }
    val smoother = remember { BeatEnvelopeSmoother() }

    LaunchedEffect(sharpnessPercent) {
        BassMeterBus.setSharpnessPercent(sharpnessPercent)
    }

    LaunchedEffect(active, isPlaying) {
        if (!active || !isPlaying) {
            smoother.reset()
            level = 0f
            return@LaunchedEffect
        }
        var startNanos = 0L
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                val dtSec = if (lastNanos == 0L) {
                    1.0 / 60.0
                } else {
                    (frameNanos - lastNanos) / 1_000_000_000.0
                }
                lastNanos = frameNanos
                val rawTarget = if (BassMeterBus.hasLivePcmTap) {
                    BassMeterBus.currentTargetEnergy()
                } else {
                    val t = (frameNanos - startNanos) / 1_000_000_000.0
                    val s = BassMeterBus.sharpness.toDouble()
                    val phase = (t * 2.0) % 1.0
                    val kick = (1.0 - phase).coerceIn(0.0, 1.0).pow(1.6 + 2.2 * s)
                    val sway = 0.22 + 0.14 * sin(t * 1.35)
                    (kick * 0.78 + sway * 0.35).toFloat().coerceIn(0f, 1f)
                }
                level = smoother.step(rawTarget, dtSec, BassMeterBus.sharpness)
            }
        }
    }

    return level
}

/**
 * Continuous time in seconds driven by display frames for smooth aura motion.
 */
@Composable
fun rememberAuraClock(active: Boolean): Float {
    var timeSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        var startNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                timeSec = ((frameNanos - startNanos) / 1_000_000_000.0).toFloat()
            }
        }
    }
    return timeSec
}

/**
 * Computes cover scale pulse using FckYMusic's Hermite smoothstep formula:
 * `1.0 + beat_eased * (0.012 + 0.022 * sharpness)`.
 */
fun computeBeatCoverScale(
    enabled: Boolean,
    isPlaying: Boolean,
    bassLevel: Float,
    sharpnessPercent: Int,
): Float {
    if (!enabled || !isPlaying) return 1f
    val b = bassLevel.coerceIn(0f, 1f)
    val eased = b * b * (3f - 2f * b)
    val s = (0.15f + 0.85f * (sharpnessPercent.coerceIn(0, 100) / 100f)).coerceIn(0.15f, 1f)
    return 1f + eased * (0.012f + 0.022f * s)
}

/**
 * 3-cloud beat-reactive radial gradient aura ported from FckYMusic (`fullscreen.slint` / `wave.slint`).
 */
@Composable
fun BeatAuraCanvas(
    baseColor: RgbColor?,
    bassLevel: Float,
    timeSec: Float,
    centerXFraction: Float = 0.5f,
    centerYFraction: Float = 0.46f,
    modifier: Modifier = Modifier,
) {
    val palette = remember(baseColor) {
        ColorExtractor.paletteFromColor(baseColor ?: RgbColor(255, 200, 60))
    }
    val c1 = palette[0].toComposeColor()
    val c2 = palette[1].toComposeColor()
    val c3 = palette[2].toComposeColor()

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val t = timeSec
        val e = easeBeat(bassLevel)

        val f1 = lerp(c1, c2, 0.5f + 0.5f * sin(0.65f * t))
        val f2 = lerp(c2, c3, 0.5f + 0.5f * sin(0.52f * t + 2.094f))
        val f3 = lerp(c3, c1, 0.5f + 0.5f * sin(0.58f * t + 4.188f))

        val base = min(w, h) * 0.98f
        val cx = w * centerXFraction
        val cy = h * centerYFraction

        // Cloud 1
        run {
            val sz = base * (1.22f + 0.16f * e + 0.04f * sin(0.45f * t))
            val dx = base * (0.08f + 0.07f * e) * cos(0.35f * t)
            val dy = base * (0.06f + 0.06f * e) * sin(0.28f * t)
            val sx = 1f + 0.14f * sin(0.72f * t) + (0.26f + 0.16f * cos(1.30f * t)) * e
            val sy = 1f - 0.12f * sin(0.72f * t) + (0.12f - 0.14f * cos(1.30f * t)) * e
            val rot = 14f * t + 18f * sin(0.85f * t) * e
            val center = Offset(cx + dx, cy + dy)
            val r = sz * 0.5f
            withTransform({
                rotate(degrees = rot, pivot = center)
                scale(scaleX = sx, scaleY = sy, pivot = center)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0.00f to f1.copy(alpha = (0.46f + 0.22f * e).coerceIn(0f, 1f)),
                        0.34f to f2.copy(alpha = (0.24f + 0.14f * e).coerceIn(0f, 1f)),
                        0.52f to f3.copy(alpha = (0.08f + 0.06f * e).coerceIn(0f, 1f)),
                        0.68f to Color.Transparent,
                        center = center,
                        radius = r,
                    ),
                    radius = r,
                    center = center,
                )
            }
        }

        // Cloud 2
        run {
            val sz = base * (0.94f + 0.22f * e + 0.05f * cos(0.62f * t))
            val dx = -base * (0.10f + 0.08f * e) * sin(0.52f * t)
            val dy = -base * (0.08f + 0.07f * e) * cos(0.41f * t)
            val sx = 1f - 0.15f * cos(0.88f * t) + (0.14f + 0.24f * sin(1.50f * t + 1.1f)) * e
            val sy = 1f + 0.15f * cos(0.88f * t) + (0.24f - 0.16f * sin(1.50f * t + 1.1f)) * e
            val rot = -19f * t - 22f * cos(1.05f * t) * e
            val center = Offset(cx + dx, cy + dy)
            val r = sz * 0.5f
            withTransform({
                rotate(degrees = rot, pivot = center)
                scale(scaleX = sx, scaleY = sy, pivot = center)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0.00f to f2.copy(alpha = (0.52f + 0.24f * e).coerceIn(0f, 1f)),
                        0.32f to f3.copy(alpha = (0.26f + 0.16f * e).coerceIn(0f, 1f)),
                        0.50f to f1.copy(alpha = (0.10f + 0.06f * e).coerceIn(0f, 1f)),
                        0.66f to Color.Transparent,
                        center = center,
                        radius = r,
                    ),
                    radius = r,
                    center = center,
                )
            }
        }

        // Cloud 3
        run {
            val sz = base * (0.78f + 0.20f * e + 0.04f * sin(0.78f * t))
            val dx = base * (0.12f + 0.10f * e) * sin(0.44f * t + 1.8f)
            val dy = base * (0.10f + 0.08f * e) * cos(0.37f * t + 1.1f)
            val sx = 1.14f + 0.16f * sin(1.10f * t + 2.1f) + 0.32f * e
            val sy = 0.84f - 0.10f * sin(1.10f * t + 2.1f) + 0.08f * e
            val rot = 26f * t + 28f * e
            val center = Offset(cx + dx, cy + dy)
            val r = sz * 0.5f
            withTransform({
                rotate(degrees = rot, pivot = center)
                scale(scaleX = sx, scaleY = sy, pivot = center)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0.00f to f3.copy(alpha = (0.40f + 0.24f * e).coerceIn(0f, 1f)),
                        0.34f to f1.copy(alpha = (0.18f + 0.12f * e).coerceIn(0f, 1f)),
                        0.64f to Color.Transparent,
                        center = center,
                        radius = r,
                    ),
                    radius = r,
                    center = center,
                )
            }
        }
    }
}
