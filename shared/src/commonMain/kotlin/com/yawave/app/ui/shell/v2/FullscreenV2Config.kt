package com.yawave.app.ui.shell.v2

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.state.PlayerSidePanel

/** Visual stage preset for Fullscreen Player V2. */
enum class FullscreenV2StageStyle(val storageKey: String) {
    /** Atmospheric liquid-glass backdrop with soft floating glass surfaces. */
    FluidGlass("fluid_glass"),

    /** High-contrast theatrical stage with deeper vignette and centered focus. */
    Cinematic("cinematic"),
    ;

    fun next(): FullscreenV2StageStyle = when (this) {
        FluidGlass -> Cinematic
        Cinematic -> FluidGlass
    }

    companion object {
        fun fromStorageKey(key: String?): FullscreenV2StageStyle =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: FluidGlass
    }
}

/** Tab selection inside the unified V2 glass sheet/drawer. */
enum class FullscreenV2SheetTab {
    Queue,
    Info,
}

const val V2_PLAYER_SCALE_MIN_PERCENT = 75
const val V2_PLAYER_SCALE_MAX_PERCENT = 130
const val V2_PLAYER_SCALE_DEFAULT_PERCENT = 100
const val V2_PLAYER_SCALE_STEP_PERCENT = 5

fun normalizeV2PlayerScalePercent(percent: Int): Int {
    val clamped = percent.coerceIn(V2_PLAYER_SCALE_MIN_PERCENT, V2_PLAYER_SCALE_MAX_PERCENT)
    val stepped = ((clamped - V2_PLAYER_SCALE_MIN_PERCENT + V2_PLAYER_SCALE_STEP_PERCENT / 2) / V2_PLAYER_SCALE_STEP_PERCENT) * V2_PLAYER_SCALE_STEP_PERCENT + V2_PLAYER_SCALE_MIN_PERCENT
    return stepped.coerceIn(V2_PLAYER_SCALE_MIN_PERCENT, V2_PLAYER_SCALE_MAX_PERCENT)
}

/** Bundled persisted customization state for Fullscreen Player V2. */
data class FullscreenV2Settings(
    val stageStyle: FullscreenV2StageStyle = FullscreenV2StageStyle.FluidGlass,
    val lyricsFullscreen: Boolean = false,
    val autoHideHud: Boolean = true,
    val hideControlsBackdrop: Boolean = false,
    val controlsProgressiveBlur: Boolean = false,
    val playerScalePercent: Int = V2_PLAYER_SCALE_DEFAULT_PERCENT,
)

/**
 * Whether Desktop HUD chrome should auto-hide after idle timeout when playing
 * and no interactive overlay is open.
 */
fun shouldAutoHideV2DesktopHud(
    autoHideEnabled: Boolean = true,
    isPlaying: Boolean,
    isIdle: Boolean,
    hasOpenOverlay: Boolean,
    isPointerOverHud: Boolean,
): Boolean = autoHideEnabled && isPlaying && isIdle && !hasOpenOverlay && !isPointerOverHud

/**
 * Resolves whether V2 lyrics should currently be shown on screen while preserving
 * [PlayerSidePanel.Lyrics] intent across tracks that lack lyrics so lyrics automatically
 * reappear when a subsequent track has meaningful lyrics.
 */
fun resolveV2LyricsVisible(
    sidePanel: PlayerSidePanel,
    hasLyrics: Boolean,
    lyricsLoading: Boolean,
    wasPreviouslyVisible: Boolean,
): Boolean = sidePanel == PlayerSidePanel.Lyrics && (hasLyrics || (lyricsLoading && wasPreviouslyVisible))

/**
 * Computes a cover-harmonized background color for the V2 bottom dock so it blends
 * naturally into the backdrop rather than floating as a flat dark slab.
 */
fun computeV2HarmonizedDockColor(
    dominantColor: Color,
    trackRgbColor: RgbColor?,
    isDarkStage: Boolean,
    fallbackBg: Color,
): Color {
    if (!isDarkStage) {
        return lerp(fallbackBg, dominantColor, 0.08f).copy(alpha = 0.84f)
    }
    val tinted = if (trackRgbColor != null) {
        Color(
            red = (trackRgbColor.r * 0.28f + 12f).toInt().coerceIn(12, 74),
            green = (trackRgbColor.g * 0.28f + 12f).toInt().coerceIn(12, 74),
            blue = (trackRgbColor.b * 0.28f + 12f).toInt().coerceIn(12, 74),
        )
    } else {
        lerp(Color(0xFF141414), dominantColor, 0.32f)
    }
    return tinted.copy(alpha = 0.62f)
}

/** Converts a target playback position in seconds into a clamped `[0f, 1f]` seek fraction for `AppStore.seekTo`. */
fun v2SecondsToSeekFraction(targetSec: Float, durationSec: Float): Float =
    if (durationSec > 0f) (targetSec / durationSec).coerceIn(0f, 1f) else 0f

/**
 * Ensures accent color has clear legibility on dark glass surfaces.
 */
fun ensureV2ReadableAccent(accent: Color, lightMode: Boolean): Color {
    if (lightMode) {
        return if (accent.luminance() > 0.58f) lerp(accent, Color(0xFF1A1A1A), 0.35f) else accent
    }
    return if (accent.luminance() < 0.38f) lerp(accent, Color.White, 0.55f) else accent
}

/**
 * Computes adaptive darkening alpha behind V2 lyrics so dark/moody backgrounds stay untouched
 * (`0f`) while bright covers/backdrops gently darken just enough to keep white lyrics legible.
 */
fun computeV2AdaptiveLyricsDimAlpha(
    backdropLuminance: Float,
    dominantLuminance: Float,
    cinematicWeight: Float,
    isDarkStage: Boolean,
    lyricsDimProgress: Float,
): Float {
    val progress = lyricsDimProgress.coerceIn(0f, 1f)
    if (progress <= 0.005f || !isDarkStage) return 0f
    val clampedCinematic = cinematicWeight.coerceIn(0f, 1f)
    val fluidLum = maxOf(dominantLuminance, backdropLuminance * 0.68f)
    val cinematicLum = maxOf(backdropLuminance, dominantLuminance)
    val effectiveLum = (fluidLum * (1f - clampedCinematic) + cinematicLum * clampedCinematic)
        .coerceIn(0f, 1f)
    val threshold = 0.26f
    val maxLum = 0.78f
    if (effectiveLum <= threshold) return 0f
    val t = ((effectiveLum - threshold) / (maxLum - threshold)).coerceIn(0f, 1f)
    return t * 0.44f * progress
}
