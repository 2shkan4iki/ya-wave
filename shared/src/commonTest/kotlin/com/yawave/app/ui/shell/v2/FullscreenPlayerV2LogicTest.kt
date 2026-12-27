package com.yawave.app.ui.shell.v2

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.ui.state.PersistedSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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
        assertEnumBehavior(
            entries = FullscreenV2DockDensity.entries,
            defaultValue = FullscreenV2DockDensity.Balanced,
            storageKey = { it.storageKey },
            fromStorageKey = FullscreenV2DockDensity::fromStorageKey,
            next = { it.next() },
        )
        assertEnumBehavior(
            entries = FullscreenV2PanelLayout.entries,
            defaultValue = FullscreenV2PanelLayout.CenterStage,
            storageKey = { it.storageKey },
            fromStorageKey = FullscreenV2PanelLayout::fromStorageKey,
            next = { it.next() },
        )
        assertEnumBehavior(
            entries = FullscreenV2SwitcherStyle.entries,
            defaultValue = FullscreenV2SwitcherStyle.Popover,
            storageKey = { it.storageKey },
            fromStorageKey = FullscreenV2SwitcherStyle::fromStorageKey,
            next = { it.next() },
        )
    }

    @Test
    fun persistedSettingsNormalizedPreservesValidV2KeysResetsInvalidAndKeepsDevFlag() {
        val valid = PersistedSettings(
            devNewFullscreenPlayer = true,
            fullscreenV2StageStyle = FullscreenV2StageStyle.Cinematic.storageKey,
            fullscreenV2FxMode = FullscreenV2FxMode.Stage.storageKey,
            fullscreenV2DockDensity = FullscreenV2DockDensity.Rich.storageKey,
            fullscreenV2PanelLayout = FullscreenV2PanelLayout.Split.storageKey,
            fullscreenV2SwitcherStyle = FullscreenV2SwitcherStyle.TopChips.storageKey,
        ).normalized()

        assertTrue(valid.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, valid.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Stage.storageKey, valid.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Rich.storageKey, valid.fullscreenV2DockDensity)
        assertEquals(FullscreenV2PanelLayout.Split.storageKey, valid.fullscreenV2PanelLayout)
        assertEquals(FullscreenV2SwitcherStyle.TopChips.storageKey, valid.fullscreenV2SwitcherStyle)

        val invalid = PersistedSettings(
            devNewFullscreenPlayer = true,
            fullscreenV2StageStyle = "neon_stage",
            fullscreenV2FxMode = "",
            fullscreenV2DockDensity = "ultra",
            fullscreenV2PanelLayout = "floating_grid",
            fullscreenV2SwitcherStyle = "hidden",
        ).normalized()

        assertTrue(invalid.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.FluidGlass.storageKey, invalid.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Wave.storageKey, invalid.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Balanced.storageKey, invalid.fullscreenV2DockDensity)
        assertEquals(FullscreenV2PanelLayout.CenterStage.storageKey, invalid.fullscreenV2PanelLayout)
        assertEquals(FullscreenV2SwitcherStyle.Popover.storageKey, invalid.fullscreenV2SwitcherStyle)

        val mixedCase = PersistedSettings(
            devNewFullscreenPlayer = false,
            fullscreenV2StageStyle = "CINEMATIC",
            fullscreenV2FxMode = "CaLm",
            fullscreenV2DockDensity = "MINIMAL",
            fullscreenV2PanelLayout = "ShEeT",
            fullscreenV2SwitcherStyle = "TOP_CHIPS",
        ).normalized()

        assertFalse(mixedCase.devNewFullscreenPlayer)
        assertEquals(FullscreenV2StageStyle.Cinematic.storageKey, mixedCase.fullscreenV2StageStyle)
        assertEquals(FullscreenV2FxMode.Calm.storageKey, mixedCase.fullscreenV2FxMode)
        assertEquals(FullscreenV2DockDensity.Minimal.storageKey, mixedCase.fullscreenV2DockDensity)
        assertEquals(FullscreenV2PanelLayout.Sheet.storageKey, mixedCase.fullscreenV2PanelLayout)
        assertEquals(FullscreenV2SwitcherStyle.TopChips.storageKey, mixedCase.fullscreenV2SwitcherStyle)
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
    fun sampleV2WaveformBarsDownsamplesEnergyCurveAndReflectsHigherEnergy() {
        val curve = List(200) { idx ->
            when {
                idx < 70 -> 0.08f
                idx < 140 -> 0.92f
                else -> 0.25f
            }
        }
        val profile = fakeTrackAudioProfile(energyCurve = curve)

        for (targetBars in listOf(56, 72)) {
            val bars = sampleV2WaveformBars(profile = profile, barCount = targetBars, trackSeed = "track-1")
            assertEquals(targetBars, bars.size)
            assertTrue(bars.all { it in 0.14f..1.0f }, "Expected all bars in [0.14f, 1.0f] for size=$targetBars")

            val lowEnd = (targetBars * 0.3f).toInt()
            val highStart = (targetBars * 0.4f).toInt()
            val highEnd = (targetBars * 0.65f).toInt()
            val quietAvg = bars.subList(0, lowEnd).average()
            val loudAvg = bars.subList(highStart, highEnd).average()
            assertTrue(
                loudAvg > quietAvg + 0.35,
                "Expected loud section ($loudAvg) noticeably taller than quiet section ($quietAvg) for size=$targetBars",
            )
        }
    }

    @Test
    fun sampleV2WaveformBarsNullProfileIsDeterministicAndSeedSensitive() {
        val first = sampleV2WaveformBars(profile = null, barCount = 56, trackSeed = "track-alpha")
        val repeat = sampleV2WaveformBars(profile = null, barCount = 56, trackSeed = "track-alpha")
        val other = sampleV2WaveformBars(profile = null, barCount = 56, trackSeed = "track-beta")

        assertEquals(56, first.size)
        assertEquals(first, repeat)
        assertNotEquals(first, other)
        assertTrue(first.all { it in 0.16f..0.96f })
        assertTrue(other.all { it in 0.16f..0.96f })
    }

    @Test
    fun sampleV2WaveformBarsClampsBarCountBounds() {
        val profile = fakeTrackAudioProfile(energyCurve = List(40) { (it % 10) / 10f })

        assertEquals(12, sampleV2WaveformBars(profile = profile, barCount = 1, trackSeed = "s").size)
        assertEquals(12, sampleV2WaveformBars(profile = null, barCount = -5, trackSeed = "s").size)
        assertEquals(128, sampleV2WaveformBars(profile = profile, barCount = 500, trackSeed = "s").size)
        assertEquals(128, sampleV2WaveformBars(profile = null, barCount = 1000, trackSeed = "s").size)
    }

    @Test
    fun shouldAutoHideV2DesktopHudOnlyInCinematicIdlePlayingWithoutBlockers() {
        assertTrue(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
                isLyricsCentered = false,
            ),
        )

        assertFalse(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.FluidGlass,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
                isLyricsCentered = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                isPlaying = false,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
                isLyricsCentered = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                isPlaying = true,
                isIdle = false,
                hasOpenOverlay = false,
                isPointerOverHud = false,
                isLyricsCentered = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = true,
                isPointerOverHud = false,
                isLyricsCentered = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = true,
                isLyricsCentered = false,
            ),
        )
        assertFalse(
            shouldAutoHideV2DesktopHud(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                isPlaying = true,
                isIdle = true,
                hasOpenOverlay = false,
                isPointerOverHud = false,
                isLyricsCentered = true,
            ),
        )
    }

    @Test
    fun stageHaloParamsAndLyricScaleInactiveOutsideActiveStageMode() {
        val neutralHalo = 1f to 0f

        assertEquals(neutralHalo, computeV2StageHaloParams(FullscreenV2FxMode.Calm, 0.8f, 0.5f, isPlaying = true, lightMode = false))
        assertEquals(neutralHalo, computeV2StageHaloParams(FullscreenV2FxMode.Wave, 0.8f, 0.5f, isPlaying = true, lightMode = false))
        assertEquals(neutralHalo, computeV2StageHaloParams(FullscreenV2FxMode.Stage, 0.8f, 0.5f, isPlaying = false, lightMode = false))
        assertEquals(neutralHalo, computeV2StageHaloParams(FullscreenV2FxMode.Stage, 0.8f, 0.5f, isPlaying = true, lightMode = true))

        assertEquals(1f, computeV2StageLyricScale(FullscreenV2FxMode.Calm, 0.8f, isPlaying = true, lightMode = false))
        assertEquals(1f, computeV2StageLyricScale(FullscreenV2FxMode.Wave, 0.8f, isPlaying = true, lightMode = false))
        assertEquals(1f, computeV2StageLyricScale(FullscreenV2FxMode.Stage, 0.8f, isPlaying = false, lightMode = false))
        assertEquals(1f, computeV2StageLyricScale(FullscreenV2FxMode.Stage, 0.8f, isPlaying = true, lightMode = true))
    }

    @Test
    fun stageHaloParamsAndLyricScaleIncreaseMonotonicallyWithBeatLevel() {
        val beatLevels = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        val halos = beatLevels.map { beat ->
            computeV2StageHaloParams(
                fxMode = FullscreenV2FxMode.Stage,
                beatLevel = beat,
                beatPhase01 = 0.5f,
                isPlaying = true,
                lightMode = false,
            )
        }
        val lyricScales = beatLevels.map { beat ->
            computeV2StageLyricScale(
                fxMode = FullscreenV2FxMode.Stage,
                beatLevel = beat,
                isPlaying = true,
                lightMode = false,
            )
        }

        for (i in 0 until beatLevels.lastIndex) {
            assertTrue(halos[i + 1].first > halos[i].first, "Halo scale must increase with beatLevel")
            assertTrue(halos[i + 1].second > halos[i].second, "Halo alpha must increase with beatLevel")
            assertTrue(lyricScales[i + 1] > lyricScales[i], "Lyric scale must increase with beatLevel")
        }

        val clampedHighHalo = computeV2StageHaloParams(FullscreenV2FxMode.Stage, 2.5f, 0.5f, isPlaying = true, lightMode = false)
        assertEquals(halos.last(), clampedHighHalo)
        assertTrue(clampedHighHalo.second <= 0.78f)
        assertEquals(
            lyricScales.last(),
            computeV2StageLyricScale(FullscreenV2FxMode.Stage, 2.5f, isPlaying = true, lightMode = false),
        )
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

    private fun fakeTrackAudioProfile(energyCurve: List<Float>): TrackAudioProfile = TrackAudioProfile(
        trackId = "test-track",
        durationSec = 180f,
        isFullAnalysis = true,
        energyCurve = energyCurve,
        bassCurve = energyCurve,
        vocalCurve = emptyList(),
        highCurve = emptyList(),
        energyScaleRms = 0.2f,
        bpm = 120f,
        bpmConfidence = 0.9f,
        beatPeriodSec = 0.5f,
        integratedRms = 0.15f,
        integratedDb = -16f,
        peakDb = -1f,
        dynamicRangeDb = 10f,
        firstBeatSec = 0f,
        firstDropSec = 30f,
        peakHookSec = 60f,
        breakdownPointsSec = emptyList(),
        phraseCuesSec = emptyList(),
        outroStartSec = 150f,
        endOfAudioSec = 180f,
    )
}
