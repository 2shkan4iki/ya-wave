package com.yawave.app.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.min
import androidx.compose.ui.zIndex
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Mirrors Yandex Music's `SplashScreenContext` (`{ isVisible }`) so child screens can query
 * whether the startup splash overlay is currently covering the viewport.
 */
val LocalSplashVisible = compositionLocalOf { false }

internal const val SPLASH_VIDEO_DURATION_MS = 3000
internal const val SPLASH_FADE_OUT_DURATION_MS = 200
internal const val SPLASH_MAX_FRAME_DELTA_MS = 50f

/**
 * Unified, continuous frame state for the 3.0-second Yandex Music startup animation.
 *
 * A single 12-ray Yandex Music logo morphs smoothly through every phase without switching shapes:
 * 1. `0.00..0.06`: brief dark/light lead-in before the spark ignites.
 * 2. `0.06..0.34`: blooms outward from a spark into a large volumetric golden-amber starburst.
 * 3. `0.34..0.58`: rays tighten into sharp golden needles and contract smoothly into the final 1x logo mark.
 * 4. `0.58..0.92`: crisp Yandex Music starburst mark holds steadily in the center.
 * 5. `0.92..1.00`: mark softly dissolves right before the 200ms overlay fade-out.
 */
internal data class SplashFrameState(
    /** Scale of the unified 12-ray logo relative to its settled 1.0x size. */
    val logoScale: Float,
    /** Overall opacity of the animated logo (0..1). */
    val logoAlpha: Float,
    /** Volumetric golden-amber glow & feathered ray extension intensity (0..1). */
    val glowIntensity: Float,
    /** How wide/soft vs needle-sharp the extended light rays are (0 = soft wide bloom, 1 = sharp needles). */
    val raySharpness: Float,
    /** Extra radial stretch of the glowing light streaks beyond the solid logo tips (0..1). */
    val rayStretch: Float,
    /** Continuous rotation in degrees, settling cleanly at 0° for the final logo mark. */
    val rotationDeg: Float,
)

internal fun evaluateSplashFrame(progress: Float): SplashFrameState {
    val t = progress.coerceIn(0f, 1f)

    if (t <= 0.04f || t >= 1f) {
        return SplashFrameState(
            logoScale = 0f,
            logoAlpha = 0f,
            glowIntensity = 0f,
            raySharpness = 1f,
            rayStretch = 0f,
            rotationDeg = 0f,
        )
    }

    return when {
        // Phase 1: Ignition & volumetric bloom (0.04 .. 0.34)
        t < 0.34f -> {
            val u = (t - 0.04f) / 0.30f
            val easeOut = 1f - (1f - u).pow(3)
            val alphaIn = (u / 0.14f).coerceIn(0f, 1f)
            SplashFrameState(
                logoScale = lerp(0.18f, 4.6f, easeOut),
                logoAlpha = alphaIn,
                glowIntensity = lerp(0.35f, 1.0f, easeOut) * alphaIn,
                raySharpness = lerp(0.28f, 0.12f, easeOut),
                rayStretch = lerp(0.35f, 1.0f, easeOut),
                rotationDeg = lerp(-24f, -6f, easeOut),
            )
        }

        // Phase 2: Continuous contraction & needle-sharp crystallization into the 1x mark (0.34 .. 0.58)
        t < 0.58f -> {
            val u = (t - 0.34f) / 0.24f
            val easeInOut = easeInOutCubic(u)
            val sharpCurve = easeInOutQuad(u)
            val glowFade = (1f - u).pow(1.75f)
            SplashFrameState(
                logoScale = lerp(4.6f, 1.0f, easeInOut),
                logoAlpha = 1f,
                glowIntensity = glowFade,
                raySharpness = lerp(0.12f, 1.0f, sharpCurve),
                rayStretch = (1f - easeInOut).pow(1.15f),
                rotationDeg = lerp(-6f, 0f, easeInOut),
            )
        }

        // Phase 3: Crisp Yandex Music logo mark hold (0.58 .. 0.92)
        t < 0.92f -> {
            val u = (t - 0.58f) / 0.34f
            // Gentle micro-settle as the logo lands
            val settle = 1f - 0.015f * sin(u * PI.toFloat())
            SplashFrameState(
                logoScale = settle,
                logoAlpha = 1f,
                glowIntensity = 0f,
                raySharpness = 1f,
                rayStretch = 0f,
                rotationDeg = 0f,
            )
        }

        // Phase 4: Soft dissolve before overlay fade-out (0.92 .. 1.00)
        else -> {
            val u = ((t - 0.92f) / 0.08f).coerceIn(0f, 1f)
            SplashFrameState(
                logoScale = lerp(1.0f, 0.92f, u),
                logoAlpha = (1f - u).coerceIn(0f, 1f),
                glowIntensity = 0f,
                raySharpness = 1f,
                rayStretch = 0f,
                rotationDeg = 0f,
            )
        }
    }
}

private fun easeInOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
}

private fun easeInOutQuad(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) 2f * t * t else 1f - (-2f * t + 2f).pow(2) / 2f
}

private fun lerp(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction

/**
 * Exact 12-ray asymmetric Yandex Music starburst mark from `sprite.svg#musicLogo` (48x48 viewBox).
 * 36 vertices = 12 rays x (tipEdge1, tipEdge2, innerValley).
 */
private val MusicLogoMarkPoints: FloatArray = floatArrayOf(
    42.3995f, 19.3967f,
    42.2975f, 18.6445f,
    36.1353f, 17.2059f,
    39.3184f, 12.4823f,
    38.9423f, 11.9702f,
    33.9785f, 14.3989f,
    34.5267f, 7.7926f,
    33.9785f, 7.52062f,
    30.8974f, 12.8244f,
    27.2702f, 4.84961f,
    26.586f, 4.84961f,
    27.4742f, 12.6544f,
    18.403f, 5.43183f,
    17.6167f, 5.63795f,
    24.5992f, 14.3989f,
    10.7363f, 9.77939f,
    10.0861f, 10.4976f,
    22.4764f, 17.514f,
    5.4304f, 18.9526f,
    5.25829f, 19.9789f,
    22.9906f, 21.8956f,
    8.16941f, 34.0139f,
    8.85363f, 34.9383f,
    26.4139f, 25.3528f,
    22.9566f, 42.1608f,
    24.017f, 42.1608f,
    30.7954f, 26.3473f,
    34.9028f, 38.7036f,
    35.6211f, 38.1554f,
    34.0805f, 25.7651f,
    40.3447f, 32.8495f,
    40.723f, 32.1313f,
    36.0673f, 23.3682f,
    42.6736f, 25.6971f,
    42.7416f, 24.9767f,
    37.2317f, 20.5612f,
)

private data class LogoRayPolar(
    val angleRad: Float,
    val baseLength48: Float,
    val warmth: Float,
)

/** Hub center of `MusicLogoMarkPoints` (mean of the 12 inner valley points) in 48x48 coordinates. */
private const val LOGO_HUB_X = 30.26f
private const val LOGO_HUB_Y = 19.36f

/**
 * Polar descriptors derived directly from the 12 exact tips of `MusicLogoMarkPoints`.
 * Because the glowing light streaks share the exact 12 ray angles of the logo, the bloom
 * contracts seamlessly into the final mark with zero shape-switching.
 */
private val LogoRays: List<LogoRayPolar> = List(12) { idx ->
    val i = idx * 6
    val tipX = (MusicLogoMarkPoints[i] + MusicLogoMarkPoints[i + 2]) * 0.5f
    val tipY = (MusicLogoMarkPoints[i + 1] + MusicLogoMarkPoints[i + 3]) * 0.5f
    val dx = tipX - LOGO_HUB_X
    val dy = tipY - LOGO_HUB_Y
    LogoRayPolar(
        angleRad = atan2(dy.toDouble(), dx.toDouble()).toFloat(),
        baseLength48 = hypot(dx.toDouble(), dy.toDouble()).toFloat(),
        warmth = if (idx % 2 == 0) 0.55f else 0.72f,
    )
}

/**
 * Full-screen startup splash screen mirroring the original Yandex Music desktop app:
 * - Renders `content` immediately underneath so session restore, asset loading, and bootstrap run in parallel.
 * - Overlays a `#000000` (dark) or `#FFFFFF` (light) layer with the 3.0s starburst-to-logo animation.
 * - Fades out over `200ms` (`0ms` when `smoothMotion` is disabled) and unmounts cleanly.
 */
@Composable
fun SplashScreenHost(
    dark: Boolean,
    smoothMotion: Boolean = true,
    enabled: Boolean = true,
    onFinished: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    var finished by remember(enabled) { mutableStateOf(!enabled) }
    var progress by remember(enabled) { mutableFloatStateOf(0f) }
    var overlayAlpha by remember(enabled) { mutableFloatStateOf(1f) }

    LaunchedEffect(enabled, smoothMotion) {
        if (!enabled) {
            finished = true
            return@LaunchedEffect
        }
        progress = 0f
        overlayAlpha = 1f

        // Wait for two painted frames so the native window is mapped and visible
        // before the 3-second startup timeline begins ticking.
        withFrameNanos { }
        var lastFrameNanos = withFrameNanos { it }

        var elapsedMs = 0f
        val videoDurationMs = SPLASH_VIDEO_DURATION_MS.toFloat()
        while (elapsedMs < videoDurationMs) {
            val nowNanos = withFrameNanos { it }
            // Clamp per-frame delta so cold-start stalls never skip past the splash animation.
            val dtMs = ((nowNanos - lastFrameNanos) / 1_000_000f)
                .coerceIn(0f, SPLASH_MAX_FRAME_DELTA_MS)
            lastFrameNanos = nowNanos
            elapsedMs = (elapsedMs + dtMs).coerceAtMost(videoDurationMs)
            progress = (elapsedMs / videoDurationMs).coerceIn(0f, 1f)
        }

        if (smoothMotion) {
            var fadeElapsedMs = 0f
            val fadeDurationMs = SPLASH_FADE_OUT_DURATION_MS.toFloat()
            while (fadeElapsedMs < fadeDurationMs) {
                val nowNanos = withFrameNanos { it }
                val dtMs = ((nowNanos - lastFrameNanos) / 1_000_000f)
                    .coerceIn(0f, SPLASH_MAX_FRAME_DELTA_MS)
                lastFrameNanos = nowNanos
                fadeElapsedMs = (fadeElapsedMs + dtMs).coerceAtMost(fadeDurationMs)
                overlayAlpha = (1f - fadeElapsedMs / fadeDurationMs).coerceIn(0f, 1f)
            }
        } else {
            overlayAlpha = 0f
        }

        finished = true
        onFinished()
    }

    CompositionLocalProvider(LocalSplashVisible provides !finished) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()

            if (!finished) {
                SplashScreenVisual(
                    dark = dark,
                    progressProvider = { progress },
                    overlayAlphaProvider = { overlayAlpha },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(1002f),
                )
            }
        }
    }
}

/**
 * Stateless visual renderer for deterministic tests and previews.
 */
@Composable
fun SplashScreenVisual(
    dark: Boolean,
    progress: Float,
    overlayAlpha: Float = 1f,
    modifier: Modifier = Modifier,
) {
    SplashScreenVisual(
        dark = dark,
        progressProvider = { progress },
        overlayAlphaProvider = { overlayAlpha },
        modifier = modifier,
    )
}

/**
 * Draw-only renderer (zero recompositions per frame, zero `Modifier.blur` overhead) for locked 60/120fps playback.
 */
@Composable
private fun SplashScreenVisual(
    dark: Boolean,
    progressProvider: () -> Float,
    overlayAlphaProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (dark) Color.Black else Color.White
    val logoPath = remember { Path() }
    val rayPath = remember { Path() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlphaProvider().coerceIn(0f, 1f) }
            .background(bgColor)
            .pointerInput(Unit) {
                // Consume pointer input while the splash overlay is active so clicks don't leak through.
                detectTapGestures { }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Matches original CSS: `.SplashScreen_video { aspect-ratio: 1; width: 65% }`
        val stageSize = min(maxWidth * 0.65f, maxHeight * 0.92f)

        Canvas(modifier = Modifier.size(stageSize)) {
            val frame = evaluateSplashFrame(progressProvider())
            if (frame.logoAlpha <= 0.001f || frame.logoScale <= 0.001f) return@Canvas

            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val stageMin = min(size.width, size.height)
            // Settled 1x logo spans ~11.5% of the stage, matching the 2436x2436 original video.
            val baseMarkSizePx = stageMin * 0.115f
            val currentMarkSizePx = baseMarkSizePx * frame.logoScale
            val scale48 = currentMarkSizePx / 48f

            // Hub offset relative to visual center so the starburst rays radiate from the exact logo hub
            val hubOffset = Offset(
                x = center.x + (LOGO_HUB_X - 24f) * scale48,
                y = center.y + (LOGO_HUB_Y - 24f) * scale48,
            )

            withTransform({
                rotate(degrees = frame.rotationDeg, pivot = center)
            }) {
                // 1. Soft volumetric golden-amber halo & feathered ray extensions (no expensive blur pass)
                if (frame.glowIntensity > 0.004f || frame.rayStretch > 0.004f) {
                    drawUnifiedStarburstGlow(
                        hub = hubOffset,
                        scale48 = scale48,
                        stageMaxRadius = stageMin * 0.48f,
                        frame = frame,
                        dark = dark,
                        rayPath = rayPath,
                    )
                }

                // 2. Unified exact 12-ray Yandex Music logo polygon (continuously morphs from bloom to settled 1x mark)
                drawUnifiedLogoPolygon(
                    center = center,
                    scale48 = scale48,
                    frame = frame,
                    dark = dark,
                    path = logoPath,
                )
            }
        }
    }
}

private fun DrawScope.drawUnifiedStarburstGlow(
    hub: Offset,
    scale48: Float,
    stageMaxRadius: Float,
    frame: SplashFrameState,
    dark: Boolean,
    rayPath: Path,
) {
    val alpha = frame.logoAlpha.coerceIn(0f, 1f)
    val glow = frame.glowIntensity.coerceIn(0f, 1f)
    val stretch = frame.rayStretch.coerceIn(0f, 1f)
    val sharpness = frame.raySharpness.coerceIn(0f, 1f)

    val coreYellow = Color(0xFFFFE135)
    val warmGold = if (dark) Color(0xFFFFA600) else Color(0xFFFF9B00)
    val deepAmber = if (dark) Color(0xFFD65E00) else Color(0xFFDF6A00)
    val rayBlend = if (dark) BlendMode.Screen else BlendMode.SrcOver

    // Ambient radial halo around the hub (3 layered radial stops emulate soft Gaussian falloff at 0ms cost)
    if (glow > 0.005f) {
        val haloRadius = (stageMaxRadius * (0.28f + 0.56f * stretch)).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to coreYellow.copy(alpha = (0.62f * glow * alpha).coerceIn(0f, 1f)),
                0.26f to warmGold.copy(alpha = (0.36f * glow * alpha).coerceIn(0f, 1f)),
                0.56f to deepAmber.copy(alpha = (0.14f * glow * alpha).coerceIn(0f, 1f)),
                0.82f to deepAmber.copy(alpha = (0.04f * glow * alpha).coerceIn(0f, 1f)),
                1.00f to Color.Transparent,
                center = hub,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = hub,
            blendMode = rayBlend,
        )
    }

    // Feathered light streaks extending directly along the exact 12 rays of the Yandex Music logo.
    // Drawing 3 nested widths with decreasing alpha produces silky soft glow edges without Modifier.blur.
    val baseHalfAngleRad = lerp(0.185f, 0.042f, sharpness)
    for (ray in LogoRays) {
        val solidTipLen = ray.baseLength48 * scale48
        val extraStreak = stageMaxRadius * (0.38f + 0.28f * (ray.baseLength48 / 26.5f)) * stretch
        val totalLen = (solidTipLen + extraStreak).coerceAtMost(stageMaxRadius)
        if (totalLen <= 2f) continue

        val midColor = lerpColor(warmGold, deepAmber, ray.warmth)

        // Wide soft outer feather
        if (glow > 0.01f) {
            drawFeatheredRay(
                hub = hub,
                length = totalLen * 1.12f,
                angleRad = ray.angleRad,
                halfAngleRad = baseHalfAngleRad * 2.25f,
                innerColor = warmGold.copy(alpha = (0.30f * glow * alpha).coerceIn(0f, 1f)),
                midColor = deepAmber.copy(alpha = (0.16f * glow * alpha).coerceIn(0f, 1f)),
                blendMode = rayBlend,
                path = rayPath,
            )

            // Medium warm amber sheath
            drawFeatheredRay(
                hub = hub,
                length = totalLen * 1.04f,
                angleRad = ray.angleRad,
                halfAngleRad = baseHalfAngleRad * 1.40f,
                innerColor = coreYellow.copy(alpha = (0.54f * glow * alpha).coerceIn(0f, 1f)),
                midColor = midColor.copy(alpha = (0.32f * glow * alpha).coerceIn(0f, 1f)),
                blendMode = rayBlend,
                path = rayPath,
            )
        }

        // Bright sharp inner light needle (persists through collapse until the rays settle into the 1x logo)
        val needleAlpha = ((0.55f * glow + 0.40f * stretch) * alpha).coerceIn(0f, 1f)
        if (needleAlpha > 0.01f) {
            drawFeatheredRay(
                hub = hub,
                length = totalLen * 0.94f,
                angleRad = ray.angleRad,
                halfAngleRad = baseHalfAngleRad * 0.58f,
                innerColor = coreYellow.copy(alpha = needleAlpha),
                midColor = warmGold.copy(alpha = (needleAlpha * 0.58f).coerceIn(0f, 1f)),
                blendMode = rayBlend,
                path = rayPath,
            )
        }
    }

    // Soft bright sun-core over the hub during peak bloom (fades out cleanly as the logo sharpens)
    if (glow > 0.01f) {
        val coreRadius = (16.5f * scale48 * lerp(0.85f, 1.35f, glow)).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFFFEE55).copy(alpha = (0.95f * glow * alpha).coerceIn(0f, 1f)),
                0.55f to coreYellow.copy(alpha = (0.78f * glow * alpha).coerceIn(0f, 1f)),
                1.0f to Color.Transparent,
                center = hub,
                radius = coreRadius,
            ),
            radius = coreRadius,
            center = hub,
        )
    }
}

private fun DrawScope.drawFeatheredRay(
    hub: Offset,
    length: Float,
    angleRad: Float,
    halfAngleRad: Float,
    innerColor: Color,
    midColor: Color,
    blendMode: BlendMode,
    path: Path,
) {
    val tipX = hub.x + cos(angleRad) * length
    val tipY = hub.y + sin(angleRad) * length
    val baseRadius = length * 0.22f
    val leftBaseX = hub.x + cos(angleRad - halfAngleRad) * baseRadius
    val leftBaseY = hub.y + sin(angleRad - halfAngleRad) * baseRadius
    val rightBaseX = hub.x + cos(angleRad + halfAngleRad) * baseRadius
    val rightBaseY = hub.y + sin(angleRad + halfAngleRad) * baseRadius

    val ctrlRadius = length * 0.48f
    val leftCtrlX = hub.x + cos(angleRad - halfAngleRad * 0.32f) * ctrlRadius
    val leftCtrlY = hub.y + sin(angleRad - halfAngleRad * 0.32f) * ctrlRadius
    val rightCtrlX = hub.x + cos(angleRad + halfAngleRad * 0.32f) * ctrlRadius
    val rightCtrlY = hub.y + sin(angleRad + halfAngleRad * 0.32f) * ctrlRadius

    path.reset()
    path.moveTo(hub.x, hub.y)
    path.lineTo(leftBaseX, leftBaseY)
    path.quadraticTo(leftCtrlX, leftCtrlY, tipX, tipY)
    path.quadraticTo(rightCtrlX, rightCtrlY, rightBaseX, rightBaseY)
    path.close()

    drawPath(
        path = path,
        brush = Brush.linearGradient(
            0.0f to innerColor,
            0.42f to midColor,
            1.0f to Color.Transparent,
            start = hub,
            end = Offset(tipX, tipY),
        ),
        blendMode = blendMode,
    )
}

private fun DrawScope.drawUnifiedLogoPolygon(
    center: Offset,
    scale48: Float,
    frame: SplashFrameState,
    dark: Boolean,
    path: Path,
) {
    val originX = center.x - 24f * scale48
    val originY = center.y - 24f * scale48

    path.reset()
    val pts = MusicLogoMarkPoints
    path.moveTo(originX + pts[0] * scale48, originY + pts[1] * scale48)
    var i = 2
    while (i + 1 < pts.size) {
        path.lineTo(originX + pts[i] * scale48, originY + pts[i + 1] * scale48)
        i += 2
    }
    path.close()

    val alpha = frame.logoAlpha.coerceIn(0f, 1f)
    val glow = frame.glowIntensity.coerceIn(0f, 1f)

    // Subtle warm halo behind the settled mark on dark theme
    if (dark && glow < 0.2f) {
        val settleGlow = (1f - glow / 0.2f) * alpha
        val glowRadius = (34f * scale48).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFFFDC00).copy(alpha = (0.18f * settleGlow).coerceIn(0f, 1f)),
                1.0f to Color.Transparent,
                center = center,
                radius = glowRadius,
            ),
            radius = glowRadius,
            center = center,
        )
    }

    val settledColor = if (dark) Color(0xFFFFEC00) else Color(0xFFFED42B)
    val bloomCore = Color(0xFFFFE53B)
    val bloomTip = if (dark) Color(0xFFFFAA00) else Color(0xFFFFA000)

    if (glow > 0.02f) {
        val hub = Offset(
            x = center.x + (LOGO_HUB_X - 24f) * scale48,
            y = center.y + (LOGO_HUB_Y - 24f) * scale48,
        )
        val gradientRadius = (26.5f * scale48).coerceAtLeast(1f)
        val innerCol = lerpColor(settledColor, bloomCore, glow)
        val outerCol = lerpColor(settledColor, bloomTip, glow)
        val tipAlpha = lerp(alpha, alpha * 0.55f, glow)
        drawPath(
            path = path,
            brush = Brush.radialGradient(
                0.0f to innerCol.copy(alpha = alpha),
                0.55f to innerCol.copy(alpha = lerp(alpha, alpha * 0.92f, glow)),
                1.0f to outerCol.copy(alpha = tipAlpha),
                center = hub,
                radius = gradientRadius,
            ),
        )
    } else {
        drawPath(
            path = path,
            color = settledColor.copy(alpha = alpha),
        )
    }
}

private fun lerpColor(start: Color, end: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = lerp(start.red, end.red, t),
        green = lerp(start.green, end.green, t),
        blue = lerp(start.blue, end.blue, t),
        alpha = lerp(start.alpha, end.alpha, t),
    )
}
