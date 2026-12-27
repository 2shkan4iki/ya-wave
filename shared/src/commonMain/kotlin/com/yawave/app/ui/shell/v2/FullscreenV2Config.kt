package com.yawave.app.ui.shell.v2

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.yawave.app.audio.TrackAudioProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Visual stage aesthetic for Fullscreen Player V2. */
enum class FullscreenV2StageStyle(val storageKey: String) {
    /** Floating artwork hero with ambient depth on a live GPU fluid mesh gradient. */
    FluidGlass("fluid_glass"),

    /** Edge-to-edge full-bleed cover/video clip canvas with vignette and auto-hiding desktop HUD. */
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

/** Audio-reactive visuals & seekbar intensity preset for Fullscreen Player V2. */
enum class FullscreenV2FxMode(val storageKey: String) {
    /** Serene mesh drift without beat pulse + sleek expanding capsule seekbar. */
    Calm("calm"),

    /** Beat-breathing GPU mesh + soft cover glow/spring + waveform seekbar from TrackAudioProfile. */
    Wave("wave"),

    /** Full audio-reactive stage: reactive cover halo ring, live BPM/DJ telemetry, kinetic active lyrics. */
    Stage("stage"),
    ;

    fun next(): FullscreenV2FxMode = when (this) {
        Calm -> Wave
        Wave -> Stage
        Stage -> Calm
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

/** Layout strategy for Lyrics & Queue panels in Fullscreen Player V2. */
enum class FullscreenV2PanelLayout(val storageKey: String) {
    /** Lyrics takes center stage with large typography; Queue slides out as a glass drawer/sheet. */
    CenterStage("center_stage"),

    /** Desktop smoothly splits cover left + lyrics/queue right; Mobile overlays lyrics + bottom queue sheet. */
    Split("split"),

    /** Cover/clip stays on stage; Lyrics, Queue, and Track Info live in one tabbed glass drawer/sheet. */
    Sheet("sheet"),
    ;

    fun next(): FullscreenV2PanelLayout = when (this) {
        CenterStage -> Split
        Split -> Sheet
        Sheet -> CenterStage
    }

    companion object {
        fun fromStorageKey(key: String?): FullscreenV2PanelLayout =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: CenterStage
    }
}

/** How the in-player mode switchers are surfaced in the V2 top HUD. */
enum class FullscreenV2SwitcherStyle(val storageKey: String) {
    /** Compact single Studio button opening a frosted glass popover. */
    Popover("popover"),

    /** Inline quick-cycle chips directly in the top bar. */
    TopChips("top_chips"),
    ;

    fun next(): FullscreenV2SwitcherStyle = when (this) {
        Popover -> TopChips
        TopChips -> Popover
    }

    companion object {
        fun fromStorageKey(key: String?): FullscreenV2SwitcherStyle =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: Popover
    }
}

/** Tab selection inside the unified V2 glass sheet/drawer. */
enum class FullscreenV2SheetTab {
    Queue,
    Lyrics,
    Info,
}

/** Bundled persisted customization state for Fullscreen Player V2. */
data class FullscreenV2Settings(
    val stageStyle: FullscreenV2StageStyle = FullscreenV2StageStyle.FluidGlass,
    val fxMode: FullscreenV2FxMode = FullscreenV2FxMode.Wave,
    val dockDensity: FullscreenV2DockDensity = FullscreenV2DockDensity.Balanced,
    val panelLayout: FullscreenV2PanelLayout = FullscreenV2PanelLayout.CenterStage,
    val switcherStyle: FullscreenV2SwitcherStyle = FullscreenV2SwitcherStyle.Popover,
)

/**
 * Samples [barCount] normalized heights in `[0.14f, 1.0f]` for the V2 waveform seekbar.
 * Uses [TrackAudioProfile.energyCurve] when available; otherwise generates a smooth,
 * deterministic acoustic contour seeded by [trackSeed] so the waveform looks natural
 * immediately before full-track analysis completes.
 */
fun sampleV2WaveformBars(
    profile: TrackAudioProfile?,
    barCount: Int,
    trackSeed: String,
): List<Float> {
    val count = barCount.coerceIn(12, 128)
    val curve = profile?.energyCurve
    if (curve != null && curve.size >= 4) {
        var maxVal = 0.001f
        for (v in curve) {
            if (v > maxVal) maxVal = v
        }
        val invMax = 1f / maxVal
        return List(count) { i ->
            val startF = i.toFloat() * curve.size / count
            val endF = ((i + 1).toFloat() * curve.size / count).coerceAtLeast(startF + 1f)
            val sIdx = startF.toInt().coerceIn(0, curve.lastIndex)
            val eIdx = endF.toInt().coerceIn(sIdx + 1, curve.size)
            var sum = 0f
            for (k in sIdx until eIdx) sum += curve[k]
            val avg = (sum / (eIdx - sIdx)) * invMax
            // Slight perceptual curve lift so quiet intros remain legible while drops punch
            val shaped = kotlin.math.sqrt(avg.coerceIn(0f, 1f).toDouble()).toFloat()
            (0.14f + shaped * 0.86f).coerceIn(0.14f, 1f)
        }
    }

    // Deterministic organic fallback contour seeded by track ID
    var h = 2166136261L
    for (ch in trackSeed) {
        h = (h xor ch.code.toLong()) * 16777619L
    }
    val phaseA = ((h and 0xFFL).toFloat() / 255f) * (2f * PI.toFloat())
    val phaseB = (((h ushr 8) and 0xFFL).toFloat() / 255f) * (2f * PI.toFloat())
    val phaseC = (((h ushr 16) and 0xFFL).toFloat() / 255f) * (2f * PI.toFloat())

    return List(count) { i ->
        val t = i.toFloat() / (count - 1).coerceAtLeast(1)
        // Intro/outro envelope taper
        val envelope = sin(t * PI.toFloat()).coerceIn(0.25f, 1f)
        val wave1 = 0.5f + 0.5f * sin(t * 9.5f + phaseA)
        val wave2 = 0.5f + 0.5f * sin(t * 21.0f + phaseB)
        val wave3 = 0.5f + 0.5f * sin(t * 37.0f + phaseC)
        val raw = (0.48f * wave1 + 0.34f * wave2 + 0.18f * wave3) * (0.45f + 0.55f * envelope)
        (0.16f + raw * 0.78f).coerceIn(0.16f, 0.96f)
    }
}

/**
 * Whether Desktop HUD chrome should auto-hide after idle timeout.
 * Only hides in Cinematic mode when playing and no interactive overlay is open.
 */
fun shouldAutoHideV2DesktopHud(
    stageStyle: FullscreenV2StageStyle,
    isPlaying: Boolean,
    isIdle: Boolean,
    hasOpenOverlay: Boolean,
    isPointerOverHud: Boolean,
    isLyricsCentered: Boolean,
): Boolean {
    if (stageStyle != FullscreenV2StageStyle.Cinematic) return false
    if (!isPlaying || !isIdle) return false
    if (hasOpenOverlay || isPointerOverHud || isLyricsCentered) return false
    return true
}

/**
 * Computes reactive cover halo scale & alpha for [FullscreenV2FxMode.Stage].
 */
fun computeV2StageHaloParams(
    fxMode: FullscreenV2FxMode,
    beatLevel: Float,
    beatPhase01: Float,
    isPlaying: Boolean,
    lightMode: Boolean,
): Pair<Float, Float> {
    if (lightMode || fxMode != FullscreenV2FxMode.Stage || !isPlaying) return 1f to 0f
    val b = beatLevel.coerceIn(0f, 1f)
    val pulse = (1f - abs(beatPhase01.coerceIn(0f, 1f) * 2f - 1f))
    val scale = 1.03f + b * 0.11f + pulse * 0.025f
    val alpha = (0.22f + b * 0.46f + pulse * 0.10f).coerceIn(0f, 0.78f)
    return scale to alpha
}

/**
 * Computes active lyric line subtle scale boost in [FullscreenV2FxMode.Stage].
 */
fun computeV2StageLyricScale(
    fxMode: FullscreenV2FxMode,
    beatLevel: Float,
    isPlaying: Boolean,
    lightMode: Boolean,
): Float {
    if (lightMode || fxMode != FullscreenV2FxMode.Stage || !isPlaying) return 1f
    return 1f + beatLevel.coerceIn(0f, 1f) * 0.032f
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
