package com.yawave.app.ui.shell.v2

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.PlayerSidePanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FullscreenPlayerV2LogicTest {

    @Test
    fun allV2EnumsRoundTripCaseInsensitiveFallbackAndCycle() {
        assertEnumBehavior(
            entries = FullscreenV2StageStyle.entries,
            defaultValue = FullscreenV2StageStyle.FluidGlass,
            storageKey = { it.storageKey },
            fromStorageKey = FullscreenV2StageStyle::fromStorageKey,
            next = { it.next() },
        )
        assertEquals(listOf(FullscreenV2SheetTab.Queue, FullscreenV2SheetTab.Info), FullscreenV2SheetTab.entries)
    }

    @Test
    fun persistedSettingsNormalizedPreservesValidV2KeysResetsInvalidAndKeepsDevFlag() {
        val valid = PersistedSettings(
            devNewFullscreenPlayer = true,
            fullscreenV2StageStyle = FullscreenV2StageStyle.Cinematic.storageKey,
            fullscreenV2LyricsFullscreen = true,
            fullscreenV2AutoHideHud = false,
            fullscreenV2HideControlsBackdrop = true,
            fullscreenV2ControlsProgressiveBlur = true,
        ).normalized()

        assertTrue(valid.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, valid.fullscreenV2StageStyle)
        assertTrue(valid.fullscreenV2LyricsFullscreen)
        assertFalse(valid.fullscreenV2AutoHideHud)
        assertTrue(valid.fullscreenV2HideControlsBackdrop)
        assertFalse(valid.fullscreenV2ControlsProgressiveBlur)

        val invalid = PersistedSettings(
            devNewFullscreenPlayer = true,
            fullscreenV2StageStyle = "retro",
            fullscreenV2LyricsFullscreen = false,
            fullscreenV2HideControlsBackdrop = false,
            fullscreenV2ControlsProgressiveBlur = true,
        ).normalized()

        assertTrue(invalid.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.FluidGlass.storageKey, invalid.fullscreenV2StageStyle)
        assertFalse(invalid.fullscreenV2LyricsFullscreen)
        assertTrue(invalid.fullscreenV2AutoHideHud)
        assertTrue(invalid.fullscreenV2HideControlsBackdrop)
        assertFalse(invalid.fullscreenV2ControlsProgressiveBlur)

        val mixedCase = PersistedSettings(
            devNewFullscreenPlayer = false,
            fullscreenV2StageStyle = "CiNeMaTiC",
            fullscreenV2LyricsFullscreen = true,
            fullscreenV2AutoHideHud = false,
            fullscreenV2HideControlsBackdrop = false,
            fullscreenV2ControlsProgressiveBlur = true,
        ).normalized()

        assertFalse(mixedCase.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, mixedCase.fullscreenV2StageStyle)
        assertTrue(mixedCase.fullscreenV2LyricsFullscreen)
        assertFalse(mixedCase.fullscreenV2AutoHideHud)
        assertTrue(mixedCase.fullscreenV2HideControlsBackdrop)
        assertFalse(mixedCase.fullscreenV2ControlsProgressiveBlur)

        val roundTripped = PersistedSettings.decodeOrDefault(PersistedSettings.encode(mixedCase))
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, roundTripped.fullscreenV2StageStyle)
        assertTrue(roundTripped.fullscreenV2LyricsFullscreen)
        assertFalse(roundTripped.fullscreenV2AutoHideHud)
        assertTrue(roundTripped.fullscreenV2HideControlsBackdrop)
        assertFalse(roundTripped.fullscreenV2ControlsProgressiveBlur)
    }

    @Test
    fun persistedSettingsPreservesAllDevFieldsThroughNormalizedAndJsonRoundTrip() {
        val allEnabled = PersistedSettings(
            devForceNewYearTheme = true,
            devForceHasPlus = false,
            devShowPerfOverlay = true,
            devDisableProgressiveBlur = true,
            devFullscreenCoverSpin = true,
            devFullscreenCoverSpinAttachedControls = true,
            devNewFullscreenPlayer = true,
        )
        val normalizedEnabled = allEnabled.normalized()
        val roundTrippedEnabled = PersistedSettings.decodeOrDefault(PersistedSettings.encode(allEnabled))
        for (s in listOf(normalizedEnabled, roundTrippedEnabled)) {
            assertEquals(true, s.devForceNewYearTheme)
            assertEquals(false, s.devForceHasPlus)
            assertTrue(s.devShowPerfOverlay)
            assertTrue(s.devDisableProgressiveBlur)
            assertTrue(s.devFullscreenCoverSpin)
            assertTrue(s.devFullscreenCoverSpinAttachedControls)
            assertTrue(s.devNewFullscreenPlayer)
        }

        val flipped = PersistedSettings(
            devForceNewYearTheme = false,
            devForceHasPlus = true,
            devShowPerfOverlay = false,
            devDisableProgressiveBlur = false,
            devFullscreenCoverSpin = false,
            devFullscreenCoverSpinAttachedControls = false,
            devNewFullscreenPlayer = false,
        )
        val roundTrippedFlipped = PersistedSettings.decodeOrDefault(PersistedSettings.encode(flipped))
        assertEquals(false, roundTrippedFlipped.devForceNewYearTheme)
        assertEquals(true, roundTrippedFlipped.devForceHasPlus)
        assertFalse(roundTrippedFlipped.devShowPerfOverlay)
        assertFalse(roundTrippedFlipped.devDisableProgressiveBlur)
        assertFalse(roundTrippedFlipped.devFullscreenCoverSpin)
        assertFalse(roundTrippedFlipped.devFullscreenCoverSpinAttachedControls)
        assertFalse(roundTrippedFlipped.devNewFullscreenPlayer)

        val autoNull = PersistedSettings(
            devForceNewYearTheme = null,
            devForceHasPlus = null,
        )
        val roundTrippedNull = PersistedSettings.decodeOrDefault(PersistedSettings.encode(autoNull))
        assertNull(roundTrippedNull.devForceNewYearTheme)
        assertNull(roundTrippedNull.devForceHasPlus)

        val legacyDefaults = PersistedSettings.decodeOrDefault("{}")
        assertNull(legacyDefaults.devForceNewYearTheme)
        assertNull(legacyDefaults.devForceHasPlus)
        assertFalse(legacyDefaults.devShowPerfOverlay)
        assertFalse(legacyDefaults.devDisableProgressiveBlur)
        assertFalse(legacyDefaults.devFullscreenCoverSpin)
        assertFalse(legacyDefaults.devFullscreenCoverSpinAttachedControls)
        assertFalse(legacyDefaults.devNewFullscreenPlayer)
        assertTrue(legacyDefaults.fullscreenV2HideControlsBackdrop)
        assertFalse(legacyDefaults.fullscreenV2ControlsProgressiveBlur)
        assertEquals(125, legacyDefaults.fullscreenV2PlayerScalePercent)
    }

    @Test
    fun shouldAutoHideV2DesktopHudWhenPlayingAndIdleWithoutBlockers() {
        assertTrue(
            shouldAutoHideV2DesktopHud(
                autoHideEnabled = true,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                autoHideEnabled = false,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                isPlaying = false,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                isPlaying = true,
                isIdle = false,
                hasOpenOverlay = false,
                isPointerOverHud = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = true,
                isPointerOverHud = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = true,
            ),
        )
    }

    @Test
    fun resolveV2LyricsVisiblePreservesIntentAcrossTracksWithoutLyrics() {
        // Track A has lyrics and Lyrics panel is selected
        assertTrue(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.Lyrics,
                hasLyrics = true,
                lyricsLoading = false,
                wasPreviouslyVisible = false,
            ),
        )
        // Switching to Track B: stays visible during loading if previously visible
        assertTrue(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.Lyrics,
                hasLyrics = false,
                lyricsLoading = true,
                wasPreviouslyVisible = true,
            ),
        )
        // Track B finishes loading with no lyrics: hides while sidePanel remains Lyrics
        assertFalse(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.Lyrics,
                hasLyrics = false,
                lyricsLoading = false,
                wasPreviouslyVisible = true,
            ),
        )
        // Switching to Track C: stays hidden while loading if previously hidden
        assertFalse(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.Lyrics,
                hasLyrics = false,
                lyricsLoading = true,
                wasPreviouslyVisible = false,
            ),
        )
        // Track C finishes loading with meaningful lyrics: automatically becomes visible again
        assertTrue(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.Lyrics,
                hasLyrics = true,
                lyricsLoading = false,
                wasPreviouslyVisible = false,
            ),
        )
        // Non-Lyrics side panels never show lyrics
        assertFalse(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.None,
                hasLyrics = true,
                lyricsLoading = false,
                wasPreviouslyVisible = true,
            ),
        )
        assertFalse(
            resolveV2LyricsVisible(
                sidePanel = PlayerSidePanel.Queue,
                hasLyrics = true,
                lyricsLoading = true,
                wasPreviouslyVisible = true,
            ),
        )
    }

    @Test
    fun shouldShowV2DesktopCoverHeroMatchesStageAndLyricsModes() {
        for (isCinematic in listOf(false, true)) {
            for (isSplitLyrics in listOf(false, true)) {
                for (isFullscreenLyrics in listOf(false, true)) {
                    val expected = !isFullscreenLyrics && (!isCinematic || isSplitLyrics)
                    assertEquals(
                        expected,
                        shouldShowV2DesktopCoverHero(
                            isCinematic = isCinematic,
                            isSplitLyrics = isSplitLyrics,
                            isFullscreenLyrics = isFullscreenLyrics,
                        ),
                        "isCinematic=$isCinematic, isSplitLyrics=$isSplitLyrics, isFullscreenLyrics=$isFullscreenLyrics",
                    )
                }
            }
        }
    }

    @Test
    fun computeV2AdaptiveLyricsDimAlphaOnlyDimsBrightBackdrops() {
        // Dark cover -> zero darkening in both FluidGlass and Cinematic
        assertEquals(
            0f,
            computeV2AdaptiveLyricsDimAlpha(
                backdropLuminance = 0.12f,
                dominantLuminance = 0.08f,
                cinematicWeight = 0f,
                isDarkStage = true,
                lyricsDimProgress = 1f,
            ),
        )
        assertEquals(
            0f,
            computeV2AdaptiveLyricsDimAlpha(
                backdropLuminance = 0.22f,
                dominantLuminance = 0.18f,
                cinematicWeight = 1f,
                isDarkStage = true,
                lyricsDimProgress = 1f,
            ),
        )
        // Bright cover -> gently darkens so white lyrics remain readable
        val brightCinematic = computeV2AdaptiveLyricsDimAlpha(
            backdropLuminance = 0.72f,
            dominantLuminance = 0.50f,
            cinematicWeight = 1f,
            isDarkStage = true,
            lyricsDimProgress = 1f,
        )
        assertTrue(brightCinematic in 0.25f..0.44f, "Expected gentle bright dim, got $brightCinematic")
        // Dark cover with bright high-contrast neon centerpiece (e.g. neon illustration on black)
        val darkWithNeonArt = computeV2AdaptiveLyricsDimAlpha(
            backdropLuminance = 0.18f,
            dominantLuminance = 0.08f,
            cinematicWeight = 1f,
            isDarkStage = true,
            lyricsDimProgress = 1f,
            backdropPeakLuminance = 0.66f,
            backdropContrast = 0.52f,
        )
        assertTrue(darkWithNeonArt in 0.28f..0.48f, "Expected high-contrast neon art dim, got $darkWithNeonArt")
        // Lyrics closed -> always zero
        assertEquals(
            0f,
            computeV2AdaptiveLyricsDimAlpha(
                backdropLuminance = 0.90f,
                dominantLuminance = 0.85f,
                cinematicWeight = 1f,
                isDarkStage = true,
                lyricsDimProgress = 0f,
            ),
        )
    }

    @Test
    fun computeV2HarmonizedDockColorBlendsLightAndDarkStages() {
        val dominant = Color(0xFF4080C0)
        val fallbackLight = Color(0xFFFFFFFF)

        val lightDock = computeV2HarmonizedDockColor(
            dominantColor = dominant,
            trackRgbColor = RgbColor(200, 100, 50),
            isDarkStage = false,
            fallbackBg = fallbackLight,
        )
        assertEquals(0.84f, lightDock.alpha, 0.001f)
        assertTrue(lightDock.red < fallbackLight.red && lightDock.green < fallbackLight.green)

        val darkWithRgb = computeV2HarmonizedDockColor(
            dominantColor = dominant,
            trackRgbColor = RgbColor(255, 0, 100),
            isDarkStage = true,
            fallbackBg = Color.Black,
        )
        assertEquals(0.62f, darkWithRgb.alpha, 0.001f)
        assertEquals(74f / 255f, darkWithRgb.red, 0.005f)
        assertEquals(12f / 255f, darkWithRgb.green, 0.005f)
        assertEquals(40f / 255f, darkWithRgb.blue, 0.005f)

        val darkFallback = computeV2HarmonizedDockColor(
            dominantColor = dominant,
            trackRgbColor = null,
            isDarkStage = true,
            fallbackBg = Color.Black,
        )
        assertEquals(0.62f, darkFallback.alpha, 0.001f)
        assertTrue(darkFallback.blue > darkFallback.red)
    }

    @Test
    fun v2SecondsToSeekFractionHandlesNormalBoundsAndInvalidDuration() {
        assertEquals(0.5f, v2SecondsToSeekFraction(90f, 180f), 0.0001f)
        assertEquals(0.25f, v2SecondsToSeekFraction(45f, 180f), 0.0001f)
        assertEquals(0f, v2SecondsToSeekFraction(-10f, 180f), 0.0001f)
        assertEquals(1f, v2SecondsToSeekFraction(240f, 180f), 0.0001f)
        assertEquals(0f, v2SecondsToSeekFraction(45f, 0f), 0.0001f)
        assertEquals(0f, v2SecondsToSeekFraction(45f, -30f), 0.0001f)
    }

    @Test
    fun ensureV2ReadableAccentLiftsDarkInDarkModeAndDarkensBrightInLightMode() {
        val darkAccent = Color(0xFF141B29)
        val lifted = ensureV2ReadableAccent(darkAccent, lightMode = false)
        assertTrue(
            lifted.luminance() > darkAccent.luminance(),
            "Expected dark accent luminance to increase in dark mode",
        )
        val readableDarkModeAccent = Color(0xFFFFDC4E)
        assertEquals(readableDarkModeAccent, ensureV2ReadableAccent(readableDarkModeAccent, lightMode = false))

        val brightAccent = Color(0xFFF5F7FA)
        val darkened = ensureV2ReadableAccent(brightAccent, lightMode = true)
        assertTrue(
            darkened.luminance() < brightAccent.luminance(),
            "Expected bright accent luminance to decrease in light mode",
        )
        val readableLightModeAccent = Color(0xFF223344)
        assertEquals(readableLightModeAccent, ensureV2ReadableAccent(readableLightModeAccent, lightMode = true))
    }

    @Test
    fun normalizeV2PlayerScalePercentClampsAndRoundsToStep() {
        assertEquals(V2_PLAYER_SCALE_DEFAULT_PERCENT, FullscreenV2Settings().playerScalePercent)
        assertEquals(125, V2_PLAYER_SCALE_DEFAULT_PERCENT)
        assertTrue(FullscreenV2Settings().hideControlsBackdrop)
        assertFalse(FullscreenV2Settings().controlsProgressiveBlur)
        assertEquals(75, normalizeV2PlayerScalePercent(Int.MIN_VALUE))
        assertEquals(75, normalizeV2PlayerScalePercent(50))
        assertEquals(75, normalizeV2PlayerScalePercent(75))
        assertEquals(75, normalizeV2PlayerScalePercent(77))
        assertEquals(80, normalizeV2PlayerScalePercent(78))
        assertEquals(95, normalizeV2PlayerScalePercent(97))
        assertEquals(100, normalizeV2PlayerScalePercent(98))
        assertEquals(100, normalizeV2PlayerScalePercent(100))
        assertEquals(100, normalizeV2PlayerScalePercent(102))
        assertEquals(105, normalizeV2PlayerScalePercent(103))
        assertEquals(125, normalizeV2PlayerScalePercent(127))
        assertEquals(130, normalizeV2PlayerScalePercent(128))
        assertEquals(130, normalizeV2PlayerScalePercent(130))
        assertEquals(130, normalizeV2PlayerScalePercent(200))
        assertEquals(130, normalizeV2PlayerScalePercent(Int.MAX_VALUE))
    }

    @Test
    fun persistedSettingsNormalizesV2PlayerScaleToDefault125() {
        val defaultDecoded = PersistedSettings.decodeOrDefault("{}")
        assertEquals(125, defaultDecoded.fullscreenV2PlayerScalePercent)

        val legacy100 = PersistedSettings(fullscreenV2PlayerScalePercent = 100)
        assertEquals(125, legacy100.normalized().fullscreenV2PlayerScalePercent)
        val roundTripped = PersistedSettings.decodeOrDefault(PersistedSettings.encode(legacy100))
        assertEquals(125, roundTripped.fullscreenV2PlayerScalePercent)

        assertEquals(125, PersistedSettings(fullscreenV2PlayerScalePercent = 40).normalized().fullscreenV2PlayerScalePercent)
        assertEquals(125, PersistedSettings(fullscreenV2PlayerScalePercent = 180).normalized().fullscreenV2PlayerScalePercent)
    }

    @Test
    fun persistedSettingsNormalizesAndRoundTripsCoverTransitionStyle() {
        val defaultDecoded = PersistedSettings.decodeOrDefault("{}")
        assertEquals(CoverTransitionStyle.DepthDissolve.storageKey, defaultDecoded.coverTransitionStyle)
        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey(defaultDecoded.coverTransitionStyle))

        for (style in CoverTransitionStyle.entries) {
            val settings = PersistedSettings(
                coverTransitionStyle = style.storageKey,
                devFullscreenCoverSpin = (style == CoverTransitionStyle.Spin),
            )
            assertEquals(style.storageKey, settings.normalized().coverTransitionStyle)
            val roundTripped = PersistedSettings.decodeOrDefault(PersistedSettings.encode(settings))
            assertEquals(style.storageKey, roundTripped.coverTransitionStyle)
            assertEquals(style, CoverTransitionStyle.fromStorageKey(roundTripped.coverTransitionStyle))
        }

        assertEquals(
            CoverTransitionStyle.DepthDissolve.storageKey,
            PersistedSettings(
                coverTransitionStyle = CoverTransitionStyle.Spin.storageKey,
                devFullscreenCoverSpin = false,
            ).normalized().coverTransitionStyle,
        )

        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey(null))
        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey(""))
        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey("unknown_style"))
        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey("prism"))
        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey("aperture"))
        assertEquals(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.fromStorageKey("deck_peel"))
        assertEquals(
            CoverTransitionStyle.DepthDissolve.storageKey,
            PersistedSettings(coverTransitionStyle = "prism").normalized().coverTransitionStyle,
        )
        assertEquals(
            CoverTransitionStyle.DepthDissolve.storageKey,
            PersistedSettings(coverTransitionStyle = "aperture").normalized().coverTransitionStyle,
        )
        assertEquals(
            CoverTransitionStyle.DepthDissolve.storageKey,
            PersistedSettings(coverTransitionStyle = "deck_peel").normalized().coverTransitionStyle,
        )
        assertEquals(
            CoverTransitionStyle.DepthDissolve.storageKey,
            PersistedSettings(coverTransitionStyle = "unknown_style").normalized().coverTransitionStyle,
        )
    }

    private fun <T : Enum<T>> assertEnumBehavior(
        entries: List<T>,
        defaultValue: T,
        storageKey: (T) -> String,
        fromStorageKey: (String?) -> T,
        next: (T) -> T,
    ) {
        // Round-trip and case-insensitivity for every entry
        for (entry in entries) {
            val key = storageKey(entry)
            assertEquals(entry, fromStorageKey(key))
            assertEquals(entry, fromStorageKey(key.uppercase()))
            assertEquals(entry, fromStorageKey(key.lowercase()))
        }

        // Fallback to default for unknown, blank, or null keys
        assertEquals(defaultValue, fromStorageKey(null))
        assertEquals(defaultValue, fromStorageKey(""))
        assertEquals(defaultValue, fromStorageKey("   "))
        assertEquals(defaultValue, fromStorageKey("definitely_unknown_key"))

        // .next() visits every entry exactly once before returning to start
        val start = entries.first()
        var current = start
        val visited = mutableSetOf<T>()
        repeat(entries.size) {
            assertTrue(visited.add(current), "next() repeated $current before completing full cycle")
            current = next(current)
        }
        assertEquals(entries.toSet(), visited)
        assertEquals(start, current)
    }
}
