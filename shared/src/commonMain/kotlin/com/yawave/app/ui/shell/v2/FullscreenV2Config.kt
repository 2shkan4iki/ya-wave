package com.yawave.app.ui.shell.v2

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.yawave.app.network.model.RgbColor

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

/** Audio-reactive visuals intensity preset for Fullscreen Player V2. */
enum class FullscreenV2FxMode(val storageKey: String) {
    /** Serene mesh drift without beat pulse. */
    Calm("calm"),

    /** Beat-breathing GPU mesh + soft cover glow/spring. */
    Wave("wave"),
    ;

    fun next(): FullscreenV2FxMode = when (this) {
        Calm -> Wave
        Wave -> Calm
    }

    companion object {
        fun fromStorageKey(key: String?): FullscreenV2FxMode =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: Wave
    }
}

/** Control density for the floating glass dock in Fullscreen Player V2. */
enum class FullscreenV2DockDensity(val storageKey: String) {
    /** Ultra-clean dock: seekbar + Prev/Play/Next + Like. */
    Minimal("minimal"),

    /** Balanced dock: transport + Shuffle/Repeat/Like + desktop volume & quality pill. */
    Balanced("balanced"),

    /** Full media deck: adds EQ, Sleep Timer, Track Wave, Dislike, Share, BPM/quality directly. */
    Rich("rich"),
    ;

    fun next(): FullscreenV2DockDensity = when (this) {
        Minimal -> Balanced
        Balanced -> Rich
        Rich -> Minimal
    }

    companion object {
        fun fromStorageKey(key: String?): FullscreenV2DockDensity =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: Balanced
    }
}

/** Tab selection inside the unified V2 glass sheet/drawer. */
enum class FullscreenV2SheetTab {
    Queue,
    Info,
}

/** Bundled persisted customization state for Fullscreen Player V2. */
data class FullscreenV2Settings(
    val stageStyle: FullscreenV2StageStyle = FullscreenV2StageStyle.FluidGlass,
    val fxMode: FullscreenV2FxMode = FullscreenV2FxMode.Wave,
    val dockDensity: FullscreenV2DockDensity = FullscreenV2DockDensity.Balanced,
    val lyricsFullscreen: Boolean = false,
)

/**
 * Whether Desktop HUD chrome should auto-hide after idle timeout when playing
 * and no interactive overlay is open.
 */
fun shouldAutoHideV2DesktopHud(
    isPlaying: Boolean,
    isIdle: Boolean,
    hasOpenOverlay: Boolean,
    isPointerOverHud: Boolean,
): Boolean = isPlaying && isIdle && !hasOpenOverlay && !isPointerOverHud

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
 * Filters internal playback source labels (`OFFLINE`, `UNCENSORED`) out of visible UI badges,
 * keeping real codec/format badges (e.g. `FLAC`, `MP3`, `AAC`) intact.
 */
fun visibleV2FormatLabel(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.equals("OFFLINE", ignoreCase = true) ||
        trimmed.equals("UNCENSORED", ignoreCase = true)
    ) {
        return null
    }
    return trimmed
}

/**
 * Ensures accent color has clear legibility on dark glass surfaces.
 */
fun ensureV2ReadableAccent(accent: Color, lightMode: Boolean): Color {
    if (lightMode) {
        return if (accent.luminance() > 0.58f) lerp(accent, Color(0xFF1A1A1A), 0.35f) else accent
    }
    return if (accent.luminance() < 0.38f) lerp(accent, Color.White, 0.55f) else accent
}
