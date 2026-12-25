package com.yawave.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.isActive

/**
 * Motion preferences propagated to seasonal winter effects across pre-auth, splash, and main UI.
 */
@Immutable
data class WinterMotionConfig(
    val animate: Boolean = true,
    val smoothMotion: Boolean = true,
)

val LocalWinterMotion = staticCompositionLocalOf { WinterMotionConfig() }

val LocalLightMode = staticCompositionLocalOf { false }

/**
 * Shared glacial winter palette tokens used across theme, shell, wave stage, search, and splash.
 */
object WinterPalette {
    val DarkBaseBg = Color(0xFF050B14)
    val LightBaseBg = Color(0xFFEEF6FC)
    val DarkPlayerBarBg = Color(0xFF0F2034)
    val PlayerFallbackBg = Color(0xFF0A1B2E)

    val DarkAccent = YaWaveAccent(
        primary = Color(0xFF5CC3FF),
        hover = Color(0xFF47B3F2),
        pressed = Color(0xFF8CD8FF),
        onPrimary = Color(0xFF041423),
    )

    val LightAccent = YaWaveAccent(
        primary = Color(0xFF1D74CE),
        hover = Color(0xFF1662B3),
        pressed = Color(0xFF368CE3),
        onPrimary = Color(0xFFFFFFFF),
    )

    val DarkWaveStops = listOf(
        Color(0xFF0F2C4C),
        Color(0xFF0B223B),
        Color(0xFF08192D),
        Color(0xFF061322),
        Color(0xFF040D19),
        Color(0xFF030811),
        Color(0xFF02060C),
        Color(0xFF010409),
    )

    val LightWaveStops = listOf(
        Color(0xFFD9EEFF),
        Color(0xFFE7F3FC),
        Color(0xFFEEF6FC),
        Color(0xFFF5FAFE),
    )

    val DarkShellStops = listOf(
        Color(0xFF0C223B),
        Color(0xFF081628),
        Color(0xFF050B14),
    )

    val LightShellStops = listOf(
        Color(0xFFDCEEFF),
        Color(0xFFEBF5FD),
        Color(0xFFF4F9FE),
    )

    val FallbackRgb = com.yawave.app.network.model.RgbColor(0x5C, 0xC3, 0xFF)
    val FallbackThemeRgb = RgbColor(0x5C, 0xC3, 0xFF)

    val CardWaveFallbackPalette = listOf(
        Color(0xFF285887),
        Color(0xFF1F6E8C),
        Color(0xFF386FA4),
        Color(0xFF2C4D75),
        Color(0xFF3D7EA6),
    )

    val SearchGlowColors = listOf(
        Color(0xFF2E86DE),
        Color(0xFF8CD8FF),
        Color(0xFF5CC3FF),
        Color(0xFFD6F1FF),
    )

    fun backdropBrush(isDark: Boolean, isWave: Boolean): Brush {
        val stops = when {
            isWave && isDark -> DarkWaveStops
            isWave -> LightWaveStops
            isDark -> DarkShellStops
            else -> LightShellStops
        }
        return Brush.verticalGradient(colors = stops)
    }

    fun ambientFrostGlowBrush(isDark: Boolean): Brush {
        val glow = if (isDark) {
            Color(0xFF8CD8FF).copy(alpha = 0.08f)
        } else {
            Color(0xFF2E86DE).copy(alpha = 0.06f)
        }
        return Brush.verticalGradient(
            colors = listOf(glow, Color.Transparent),
        )
    }
}

/**
 * Builds the glacial winter [YaWaveColors] token set.
 * When [customAccent] is false, applies [WinterPalette.DarkAccent] / [WinterPalette.LightAccent]
 * across all accent-derived tokens; otherwise preserves the supplied user or track [accent].
 */
internal fun createWinterYaWaveColors(
    dark: Boolean,
    customAccent: Boolean,
    accent: YaWaveAccent,
): YaWaveColors {
    val effectiveAccent = if (customAccent) {
        accent
    } else if (dark) {
        WinterPalette.DarkAccent
    } else {
        WinterPalette.LightAccent
    }
    val base = createYaWaveColors(
        dark = dark,
        customAccent = true,
        accent = effectiveAccent,
        isNewYearTheme = false,
    )
    return if (dark) {
        base.copy(
            backgroundColorPrimaryEnabledBasic = Color(0xFF050B14),
            backgroundColorPrimaryEnabledContent = Color(0xFF0B1624),
            backgroundColorPrimaryEnabledHeader = Color(0x8A050B14),
            backgroundColorPrimaryEnabledMenu = Color(0xCC0D1B2C),
            backgroundColorPrimaryEnabledOverlay = Color(0x8C030811),
            backgroundColorPrimaryEnabledPlayer = Color(0xFF0F2034),
            backgroundColorPrimaryEnabledPopover = Color(0xFF102236),
            backgroundColorPrimaryEnabledShimmer = angledLinearGradient(
                90f,
                0.4f to Color(0x801A314A),
                0.5f to Color(0x553A668F),
                0.6f to Color(0x801A314A),
            ),
            backgroundColorPrimaryEnabledVibe = angledLinearGradient(
                180f,
                0f to Color(0xFF050B14),
                1f to Color(0xFF0E2238),
            ),
            backgroundColorSecondaryEnabledBlur = Color(0xFF1C3550),
            outlineColorPrimaryDisabled = Color(0x1AC8E8FF),
            controlsColorPrimaryTextEnabledVariant = Color(0xFFEFF7FF),
            controlsColorPrimaryTextEnabled = Color(0x99CCE4FA),
            controlsColorPrimaryDefaultDisabled = Color(0xFF1D3147),
            controlsColorPrimaryOnDefaultDisabled = Color(0xFF5A7591),
            controlsColorPrimaryOutlineEnabled = Color(0xFF1E354D),
            controlsColorPrimaryOutlineHovered = Color(0xFF2B4866),
            controlsColorSecondaryCardEnabled = Color(0xE60F2034),
            controlsColorSecondaryCardHovered = Color(0xE619324E),
            controlsColorSecondaryDefaultEnabled = Color(0x18B8E2FF),
            controlsColorSecondaryDefaultHovered = Color(0x26C4E8FF),
            controlsColorSecondaryOutlineEnabledStroke = Color(0xFF2F4E6E),
            controlsColorSecondaryOutlineHoveredStroke = Color(0xFF5A84AD),
            controlsColorSecondaryOutlineSelected = Color(0xFF172D45),
            controlsColorSecondaryOutlineSelectedStroke = Color(0xFFBCE6FF),
            surfaceColorPrimaryEnabledEntity = Color(0xA8050B14),
            surfaceColorPrimaryEnabledList = Color(0x18B8E2FF),
            sliderColorPrimaryDisabled = Color(0x1AC4E8FF),
            sliderColorPrimaryEnabled = Color(0xFFEAF7FF),
            sliderColorPrimaryProgress = Color(0x33B8E2FF),
        )
    } else {
        base.copy(
            backgroundColorPrimaryEnabledBasic = Color(0xFFEAF4FC),
            backgroundColorPrimaryEnabledContent = Color(0xFFF7FBFF),
            backgroundColorPrimaryEnabledHeader = Color(0x66F2F8FE),
            backgroundColorPrimaryEnabledMenu = Color(0xCCEAF4FC),
            backgroundColorPrimaryEnabledOverlay = Color(0xB8081829),
            backgroundColorPrimaryEnabledPlayer = Color(0xFFD5E9FA),
            backgroundColorPrimaryEnabledPopover = Color(0xFFF0F7FE),
            backgroundColorPrimaryEnabledShimmer = angledLinearGradient(
                90f,
                0.4f to Color(0x80BDD7EE),
                0.5f to Color(0x80E3F1FC),
                0.6f to Color(0x80BDD7EE),
            ),
            backgroundColorPrimaryEnabledVibe = angledLinearGradient(
                180f,
                0f to Color(0xFFD9EEFF),
                1f to Color(0xFFF5FAFE),
            ),
            backgroundColorSecondaryEnabledBlur = Color(0xFFCAE0F2),
            outlineColorPrimaryDisabled = Color(0x241B4D7A),
            controlsColorPrimaryTextEnabledVariant = Color(0xFF0D2238),
            controlsColorPrimaryTextEnabled = Color(0xFF476480),
            controlsColorPrimaryDefaultDisabled = Color(0xFFBDD4E7),
            controlsColorPrimaryOnDefaultDisabled = Color(0xFF7B9AB5),
            controlsColorPrimaryOutlineEnabled = Color(0xFFD3E6F6),
            controlsColorPrimaryOutlineHovered = Color(0xFFBAD6EE),
            controlsColorSecondaryCardEnabled = Color(0xE60F2034),
            controlsColorSecondaryCardHovered = Color(0xE619324E),
            controlsColorSecondaryDefaultEnabled = Color(0x1413406E),
            controlsColorSecondaryDefaultHovered = Color(0x2113406E),
            controlsColorSecondaryOutlineEnabledStroke = Color(0x4C13406E),
            controlsColorSecondaryOutlineHoveredStroke = Color(0xFF3E6A94),
            controlsColorSecondaryOutlineSelected = Color(0xFFD5E9FA),
            controlsColorSecondaryOutlineSelectedStroke = Color(0xFF0D2238),
            surfaceColorPrimaryEnabledEntity = Color(0x80254463),
            surfaceColorPrimaryEnabledList = Color(0x1413406E),
            sliderColorPrimaryDisabled = Color(0x1A13406E),
            sliderColorPrimaryEnabled = Color(0xFFE6E6E6),
            sliderColorPrimaryProgress = Color(0x2E13406E),
        )
    }
}

internal data class SnowflakeParticle(
    val xFrac: Float,
    val yOffset: Float,
    val radiusDp: Float,
    val speedPerSec: Float,
    val swayAmpDp: Float,
    val swayFreq: Float,
    val phase: Float,
    val alpha: Float,
    val depth: Float,
)

internal fun buildSnowflakes(count: Int): List<SnowflakeParticle> {
    if (count <= 0) return emptyList()
    var seed = 0x5EED_2025L
    fun nextFloat(): Float {
        seed = (seed * 6364136223846793005L + 1442695040888963407L)
        return ((seed ushr 33) and 0x7FFFFFFFL).toFloat() / 0x7FFFFFFFL.toFloat()
    }
    return List(count) {
        val depth = nextFloat() // 0 = distant small/slow, 1 = closer larger/faster
        SnowflakeParticle(
            xFrac = nextFloat(),
            yOffset = nextFloat(),
            radiusDp = 1.0f + depth * 2.1f,
            speedPerSec = 0.022f + depth * 0.056f,
            swayAmpDp = 5f + depth * 15f,
            swayFreq = 0.45f + nextFloat() * 0.8f,
            phase = nextFloat() * (2f * PI.toFloat()),
            alpha = 0.18f + depth * 0.46f,
            depth = depth,
        )
    }
}

/**
 * Non-interactive falling snow overlay shared across Wave, Settings preview, Splash, and Shell.
 */
@Composable
fun WinterSnowOverlay(
    animate: Boolean = LocalWinterMotion.current.animate,
    smoothMotion: Boolean = LocalWinterMotion.current.smoothMotion,
    active: Boolean = true,
    darkTheme: Boolean = YaWaveTheme.isDark,
    flakeCount: Int = 44,
    alphaScale: Float = 1f,
    speedScale: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val flakes = remember(flakeCount) { buildSnowflakes(flakeCount) }
    var elapsedSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(animate, smoothMotion, active) {
        if (!animate || !active) return@LaunchedEffect
        var lastNanos = 0L
        val minStepMs = if (smoothMotion) 0.0 else 50.0
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                    return@withFrameNanos
                }
                val dtMs = (frameNanos - lastNanos) / 1_000_000.0
                if (dtMs < minStepMs) return@withFrameNanos
                lastNanos = frameNanos
                elapsedSec += (dtMs.coerceAtMost(100.0) / 1000.0).toFloat()
            }
        }
    }

    Canvas(modifier = modifier.clipToBounds()) {
        val t = elapsedSec
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val darkCoreColor = Color(0xFFEAF7FF)
        val darkHaloColor = Color(0xFF8CD8FF)
        val lightOuterColor = Color(0xFF4A90C4)
        val lightHaloColor = Color(0xFF7BBCE8)
        val lightCoreColor = Color(0xFFFFFFFF)
        val sparkleStrokePx = (0.75f * density).coerceAtLeast(1f)

        for (flake in flakes) {
            val yFrac = ((flake.yOffset + t * flake.speedPerSec * speedScale) % 1f + 1f) % 1f
            val edgeFade = when {
                yFrac < 0.08f -> yFrac / 0.08f
                yFrac > 0.90f -> (1f - yFrac) / 0.10f
                else -> 1f
            }.coerceIn(0f, 1f)
            val twinkle = 0.80f + 0.20f * sin(t * (1.2f + flake.swayFreq) + flake.phase * 1.7f)
            val alpha = (flake.alpha * edgeFade * twinkle * alphaScale).coerceIn(0f, 1f)
            if (alpha <= 0.01f) continue

            val radiusPx = flake.radiusDp * density
            val swayPx = sin(t * flake.swayFreq + flake.phase) * flake.swayAmpDp * density
            val cx = ((flake.xFrac * w + swayPx) % w + w) % w
            val cy = yFrac * h
            val center = Offset(cx, cy)

            if (darkTheme) {
                if (flake.radiusDp >= 2.0f) {
                    drawCircle(
                        color = darkHaloColor.copy(alpha = (alpha * 0.28f).coerceIn(0f, 1f)),
                        radius = radiusPx * 2.1f,
                        center = center,
                    )
                }
                drawCircle(
                    color = darkCoreColor.copy(alpha = alpha),
                    radius = radiusPx,
                    center = center,
                )
                if (flake.depth > 0.78f) {
                    val arm = radiusPx * 1.9f
                    val sparkleColor = darkCoreColor.copy(alpha = (alpha * 0.42f).coerceIn(0f, 1f))
                    drawLine(
                        color = sparkleColor,
                        start = Offset(cx - arm, cy),
                        end = Offset(cx + arm, cy),
                        strokeWidth = sparkleStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = sparkleColor,
                        start = Offset(cx, cy - arm),
                        end = Offset(cx, cy + arm),
                        strokeWidth = sparkleStrokePx,
                        cap = StrokeCap.Round,
                    )
                }
            } else {
                if (flake.radiusDp >= 2.0f) {
                    drawCircle(
                        color = lightHaloColor.copy(alpha = (alpha * 0.22f).coerceIn(0f, 1f)),
                        radius = radiusPx * 2.1f,
                        center = center,
                    )
                }
                drawCircle(
                    color = lightOuterColor.copy(alpha = (alpha * 1.15f).coerceAtMost(0.85f)),
                    radius = radiusPx,
                    center = center,
                )
                drawCircle(
                    color = lightCoreColor.copy(alpha = (alpha * 0.75f).coerceIn(0f, 1f)),
                    radius = radiusPx * 0.55f,
                    center = center,
                )
                if (flake.depth > 0.78f) {
                    val arm = radiusPx * 1.9f
                    val sparkleColor = lightOuterColor.copy(alpha = (alpha * 0.32f).coerceIn(0f, 1f))
                    drawLine(
                        color = sparkleColor,
                        start = Offset(cx - arm, cy),
                        end = Offset(cx + arm, cy),
                        strokeWidth = sparkleStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = sparkleColor,
                        start = Offset(cx, cy - arm),
                        end = Offset(cx, cy + arm),
                        strokeWidth = sparkleStrokePx,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}
