package com.yawave.app.ui.shell.v2

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.state.PersistedSettings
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
        assertEnumBehavior(
            entries = FullscreenV2FxMode.entries,
            defaultValue = FullscreenV2FxMode.Wave,
            storageKey = { it.storageKey },
            fromStorageKey = FullscreenV2FxMode::fromStorageKey,
            next = { it.next() },
        )
        assertEquals(FullscreenV2FxMode.Wave, FullscreenV2FxMode.fromStorageKey("stage"))
        assertEquals(FullscreenV2FxMode.Wave, FullscreenV2FxMode.fromStorageKey("STAGE"))
        assertEnumBehavior(
            entries = FullscreenV2DockDensity.entries,
            defaultValue = FullscreenV2DockDensity.Balanced,
            storageKey = { it.storageKey },
            fromStorageKey = FullscreenV2DockDensity::fromStorageKey,
            next = { it.next() },
        )
        assertEquals(listOf(FullscreenV2SheetTab.Queue, FullscreenV2SheetTab.Info), FullscreenV2SheetTab.entries)
    }

    @Test
    fun persistedSettingsNormalizedPreservesValidV2KeysResetsInvalidAndKeepsDevFlag() {
        val valid = PersistedSettings(
            devNewFullscreenPlayer = true,
            fullscreenV2StageStyle = FullscreenV2StageStyle.Cinematic.storageKey,
            fullscreenV2FxMode = FullscreenV2FxMode.Calm.storageKey,
            fullscreenV2DockDensity = FullscreenV2DockDensity.Rich.storageKey,
            fullscreenV2LyricsFullscreen = true,
        ).normalized()

        assertTrue(valid.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, valid.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Calm.storageKey, valid.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Rich.storageKey, valid.fullscreenV2DockDensity)
        assertTrue(valid.fullscreenV2LyricsFullscreen)

        val invalid = PersistedSettings(
            devNewFullscreenPlayer = true,
            fullscreenV2StageStyle = "retro",
            fullscreenV2FxMode = "stage",
            fullscreenV2DockDensity = "ultra",
            fullscreenV2LyricsFullscreen = false,
        ).normalized()

        assertTrue(invalid.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.FluidGlass.storageKey, invalid.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Wave.storageKey, invalid.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Balanced.storageKey, invalid.fullscreenV2DockDensity)
        assertFalse(invalid.fullscreenV2LyricsFullscreen)

        val mixedCase = PersistedSettings(
            devNewFullscreenPlayer = false,
            fullscreenV2StageStyle = "CiNeMaTiC",
            fullscreenV2FxMode = "CaLm",
            fullscreenV2DockDensity = "MINIMAL",
            fullscreenV2LyricsFullscreen = true,
        ).normalized()

        assertFalse(mixedCase.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, mixedCase.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Calm.storageKey, mixedCase.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Minimal.storageKey, mixedCase.fullscreenV2DockDensity)
        assertTrue(mixedCase.fullscreenV2LyricsFullscreen)

        val roundTripped = PersistedSettings.decodeOrDefault(PersistedSettings.encode(mixedCase))
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, roundTripped.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Calm.storageKey, roundTripped.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Minimal.storageKey, roundTripped.fullscreenV2DockDensity)
        assertTrue(roundTripped.fullscreenV2LyricsFullscreen)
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
    }

    @Test
    fun shouldAutoHideV2DesktopHudWhenPlayingAndIdleWithoutBlockers() {
        assertTrue(
            shouldAutoHideV2DesktopHud(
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
    fun visibleV2FormatLabelHidesOfflineAndUncensoredAndKeepsCodecs() {
        assertNull(visibleV2FormatLabel(""))
        assertNull(visibleV2FormatLabel("   "))
        assertNull(visibleV2FormatLabel("OFFLINE"))
        assertNull(visibleV2FormatLabel("offline"))
        assertNull(visibleV2FormatLabel("  Offline  "))
        assertNull(visibleV2FormatLabel("UNCENSORED"))
        assertNull(visibleV2FormatLabel("uncensored"))
        assertNull(visibleV2FormatLabel("  Uncensored "))

        assertEquals("FLAC", visibleV2FormatLabel("FLAC"))
        assertEquals("FLAC", visibleV2FormatLabel("  FLAC  "))
        assertEquals("MP3", visibleV2FormatLabel("MP3"))
        assertEquals("AAC", visibleV2FormatLabel("AAC"))
        assertEquals("FLAC 24/96", visibleV2FormatLabel("FLAC 24/96"))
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
