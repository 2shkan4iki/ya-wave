package com.yawave.app.ui.shell

import androidx.compose.ui.graphics.Color
import com.yawave.app.audio.AutoDjPlanner
import com.yawave.app.audio.DjCrossover
import com.yawave.app.audio.DjEngineVersion
import com.yawave.app.audio.DjMixOutMode
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.DjV2Mode
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.model.RgbColor as NetworkRgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.ui.screens.djTrackAccentColor
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.RgbColor as ThemeRgbColor
import com.yawave.app.ui.theme.WavePalette
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitionMarkerTest {

    private fun track(
        id: String,
        durationMs: Long = 200_000L,
        kind: String = "",
        color: NetworkRgbColor? = null,
    ): Track = Track(
        id = id,
        title = "Track $id",
        durationMs = durationMs,
        kind = kind,
        color = color,
    )

    @Test
    fun returnsNullWhenTransitionsDisabledOrBlockedByPlaybackMode() {
        val q = listOf(track("1"), track("2"))
        // Both crossfade and djMix disabled
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    crossfade = false,
                    djMix = false,
                    player = PlayerUiState(queue = q, index = 0),
                ),
            ),
        )
        // RepeatMode.One blocks transitions
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    crossfade = true,
                    crossfadeSecs = 6,
                    player = PlayerUiState(queue = q, index = 0, repeatMode = RepeatMode.One),
                ),
            ),
        )
        // trailerMode blocks transitions
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    djMix = true,
                    djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
                    player = PlayerUiState(queue = q, index = 0, trailerMode = true),
                ),
            ),
        )
        // Single track in non-wave queue has no next track
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    crossfade = true,
                    crossfadeSecs = 5,
                    player = PlayerUiState(queue = listOf(track("1")), index = 0, isWaveQueue = false),
                ),
            ),
        )
        // Last track in non-wave queue with RepeatMode.Off and shuffle=false has no next track
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    crossfade = true,
                    crossfadeSecs = 5,
                    player = PlayerUiState(queue = q, index = 1, repeatMode = RepeatMode.Off, shuffle = false, isWaveQueue = false),
                ),
            ),
        )
    }

    @Test
    fun computesFractionForRegularCrossfadeAndWaveQueueAndDjV1() {
        val q = listOf(track("1", durationMs = 180_000L), track("2", durationMs = 200_000L))
        // Regular crossfade: (180 - 6) / 180
        val cf = computeTransitionStartFraction(
            AppUiState(
                crossfade = true,
                crossfadeSecs = 6,
                player = PlayerUiState(queue = q, index = 0),
            ),
        )
        assertNotNull(cf)
        assertTrue(abs(cf - (174f / 180f)) < 0.001f, "Expected ~0.9667, got $cf")

        // Short track <= 3 * fadeSec returns null
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    crossfade = true,
                    crossfadeSecs = 6,
                    player = PlayerUiState(
                        queue = listOf(track("short", durationMs = 18_000L), track("2")),
                        index = 0,
                    ),
                ),
            ),
        )

        // Single track in wave queue still shows marker
        val waveCf = computeTransitionStartFraction(
            AppUiState(
                crossfade = true,
                crossfadeSecs = 5,
                player = PlayerUiState(
                    queue = listOf(track("w1", durationMs = 200_000L)),
                    index = 0,
                    isWaveQueue = true,
                ),
            ),
        )
        assertNotNull(waveCf)
        assertTrue(abs(waveCf - (195f / 200f)) < 0.001f)

        // DJ v1 uses DjCrossover.DJ_DURATION_SECS (8s)
        val djV1 = computeTransitionStartFraction(
            AppUiState(
                djMix = true,
                djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
                player = PlayerUiState(queue = q, index = 0),
            ),
        )
        assertNotNull(djV1)
        val expectedV1 = (180f - DjCrossover.DJ_DURATION_SECS) / 180f
        assertTrue(abs(djV1 - expectedV1) < 0.001f, "Expected $expectedV1, got $djV1")
    }

    @Test
    fun computesFractionForDjV2AutoUsingActivePlan() {
        val t1 = track("a", durationMs = 200_000L)
        val t2 = track("b", durationMs = 200_000L)
        val djAuto = DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto, minTrackLengthSec = 45)
        val plan = AutoDjPlanner.plan(
            currentProfile = TrackAudioProfile.demoProfile(outgoing = true).copy(trackId = "a", durationSec = 200f),
            nextProfile = TrackAudioProfile.demoProfile(outgoing = false).copy(trackId = "b", durationSec = 200f),
            settings = djAuto,
        ).copy(mixOutSec = 160f)

        // Missing plan -> null
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    djMix = true,
                    djSettings = djAuto,
                    activeDjPlan = null,
                    player = PlayerUiState(queue = listOf(t1, t2), index = 0),
                ),
            ),
        )

        // Matching active plan -> mixOutSec / dur
        val frac = computeTransitionStartFraction(
            AppUiState(
                djMix = true,
                djSettings = djAuto,
                activeDjPlan = plan,
                player = PlayerUiState(queue = listOf(t1, t2), index = 0),
            ),
        )
        assertNotNull(frac)
        assertTrue(abs(frac - 0.8f) < 0.001f, "Expected 0.8, got $frac")

        // Non-music track -> null even with plan
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    djMix = true,
                    djSettings = djAuto,
                    activeDjPlan = plan,
                    player = PlayerUiState(
                        queue = listOf(track("a", durationMs = 200_000L, kind = "podcast-episode"), t2),
                        index = 0,
                    ),
                ),
            ),
        )
    }

    @Test
    fun computesFractionForDjV2ManualAcrossCueModes() {
        val t1 = track("m1", durationMs = 200_000L)
        val t2 = track("m2", durationMs = 200_000L)
        val player = PlayerUiState(queue = listOf(t1, t2), index = 0)

        // FromEnd without smartOutroTrim
        val fromEnd = computeTransitionStartFraction(
            AppUiState(
                djMix = true,
                djSettings = DjMixSettings(
                    engineVersion = DjEngineVersion.V2,
                    v2Mode = DjV2Mode.Manual,
                    mixOutMode = DjMixOutMode.FromEnd,
                    durationSec = 12f,
                    earlyOutroOffsetSec = 8f,
                    smartOutroTrim = false,
                ),
                player = player,
            ),
        )
        assertNotNull(fromEnd)
        assertTrue(abs(fromEnd - ((200f - 12f - 8f) / 200f)) < 0.002f, "Got $fromEnd")

        // Percent
        val pct = computeTransitionStartFraction(
            AppUiState(
                djMix = true,
                djSettings = DjMixSettings(
                    engineVersion = DjEngineVersion.V2,
                    v2Mode = DjV2Mode.Manual,
                    mixOutMode = DjMixOutMode.Percent,
                    mixOutPercent = 0.65f,
                    durationSec = 12f,
                ),
                player = player,
            ),
        )
        assertNotNull(pct)
        assertTrue(abs(pct - 0.65f) < 0.002f, "Got $pct")

        // Timestamp
        val ts = computeTransitionStartFraction(
            AppUiState(
                djMix = true,
                djSettings = DjMixSettings(
                    engineVersion = DjEngineVersion.V2,
                    v2Mode = DjV2Mode.Manual,
                    mixOutMode = DjMixOutMode.Timestamp,
                    mixOutTimestampSec = 100f,
                    durationSec = 12f,
                ),
                player = player,
            ),
        )
        assertNotNull(ts)
        assertTrue(abs(ts - 0.50f) < 0.002f, "Got $ts")

        // Too short track returns null
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    djMix = true,
                    djSettings = DjMixSettings(
                        engineVersion = DjEngineVersion.V2,
                        v2Mode = DjV2Mode.Manual,
                        durationSec = 16f,
                        minTrackLengthSec = 30,
                    ),
                    player = PlayerUiState(queue = listOf(track("short", durationMs = 20_000L), t2), index = 0),
                ),
            ),
        )
    }

    @Test
    fun djTrackAccentColorPreservesHueAndContrastBounds() {
        val fallback = Color(0xFFFF6B4A)
        assertEquals(fallback, djTrackAccentColor(null, fallback, isDark = true))
        assertEquals(fallback, djTrackAccentColor(null, fallback, isDark = false))

        val samples = listOf(
            NetworkRgbColor(12, 60, 220),   // deep blue
            NetworkRgbColor(30, 180, 75),   // green
            NetworkRgbColor(240, 60, 40),   // coral red
            NetworkRgbColor(180, 40, 220),  // purple
        )
        for (rgb in samples) {
            val (origH, _, _) = WavePalette.rgbToHsl(ThemeRgbColor(rgb.r, rgb.g, rgb.b))
            val darkColor = djTrackAccentColor(rgb, fallback, isDark = true)
            val darkHsl = WavePalette.rgbToHsl(
                ThemeRgbColor(
                    (darkColor.red * 255f).roundToInt(),
                    (darkColor.green * 255f).roundToInt(),
                    (darkColor.blue * 255f).roundToInt(),
                ),
            )
            val darkHueDiff = minOf(abs(darkHsl.first - origH), 360f - abs(darkHsl.first - origH))
            assertTrue(darkHueDiff <= 5f, "Dark hue drift too large: orig=$origH, actual=${darkHsl.first}")
            assertTrue(darkHsl.third in 54f..74f, "Dark lightness out of range: ${darkHsl.third}")
            assertTrue(darkHsl.second >= 55f, "Dark saturation too low: ${darkHsl.second}")

            val lightColor = djTrackAccentColor(rgb, fallback, isDark = false)
            val lightHsl = WavePalette.rgbToHsl(
                ThemeRgbColor(
                    (lightColor.red * 255f).roundToInt(),
                    (lightColor.green * 255f).roundToInt(),
                    (lightColor.blue * 255f).roundToInt(),
                ),
            )
            val lightHueDiff = minOf(abs(lightHsl.first - origH), 360f - abs(lightHsl.first - origH))
            assertTrue(lightHueDiff <= 5f, "Light hue drift too large: orig=$origH, actual=${lightHsl.first}")
            assertTrue(lightHsl.third in 32f..50f, "Light lightness out of range: ${lightHsl.third}")
        }

        // Grayscale track produces neutral silver/slate with low saturation
        val grayDark = djTrackAccentColor(NetworkRgbColor(40, 40, 40), fallback, isDark = true)
        val grayDarkHsl = WavePalette.rgbToHsl(
            ThemeRgbColor(
                (grayDark.red * 255f).roundToInt(),
                (grayDark.green * 255f).roundToInt(),
                (grayDark.blue * 255f).roundToInt(),
            ),
        )
        assertTrue(grayDarkHsl.second < 10f, "Grayscale dark saturation should stay neutral: ${grayDarkHsl.second}")
        assertTrue(grayDarkHsl.third in 68f..76f, "Grayscale dark lightness: ${grayDarkHsl.third}")
    }

    @Test
    fun updatesFractionWhenPlayerDurationSecUpdates() {
        val next = track("2", durationMs = 200_000L)
        assertNull(
            computeTransitionStartFraction(
                AppUiState(
                    crossfade = true,
                    crossfadeSecs = 6,
                    player = PlayerUiState(queue = listOf(track("1", durationMs = 0L), next), index = 0),
                ),
            ),
        )

        val resolved = computeTransitionStartFraction(
            AppUiState(
                crossfade = true,
                crossfadeSecs = 6,
                player = PlayerUiState(queue = listOf(track("1", durationMs = 200_000L), next), index = 0),
            ),
        )
        assertNotNull(resolved)
        assertTrue(abs(resolved - (194f / 200f)) < 0.001f, "Expected ~0.97, got $resolved")

        val updated = computeTransitionStartFraction(
            AppUiState(
                crossfade = true,
                crossfadeSecs = 6,
                player = PlayerUiState(queue = listOf(track("1", durationMs = 240_000L), next), index = 0),
            ),
        )
        assertNotNull(updated)
        assertTrue(abs(updated - (234f / 240f)) < 0.001f, "Expected ~0.975, got $updated")
    }

    @Test
    fun guestUsesSyncedTransitionStartSecAndFallsBackGracefullyInDjV2Auto() {
        val t1 = track("g1", durationMs = 200_000L)
        val t2 = track("g2", durationMs = 200_000L)
        val djAuto = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Auto,
            durationSec = 10f,
            minTrackLengthSec = 45,
        )

        // Uses host's synced transitionStartSec even with single-track guest queue or no activeDjPlan
        val synced = computeTransitionStartSec(
            AppUiState(
                djMix = true,
                djSettings = djAuto,
                isSyncRoomGuest = true,
                syncRoomTransitionStartSec = 140f,
                activeDjPlan = null,
                player = PlayerUiState(queue = listOf(t1), index = 0, isWaveQueue = false),
            ),
        )
        assertEquals(140f, synced)
        val syncedFrac = computeTransitionStartFraction(
            AppUiState(
                djMix = true,
                djSettings = djAuto,
                isSyncRoomGuest = true,
                syncRoomTransitionStartSec = 140f,
                activeDjPlan = null,
                player = PlayerUiState(queue = listOf(t1), index = 0, isWaveQueue = false),
            ),
        )
        assertNotNull(syncedFrac)
        assertTrue(abs(syncedFrac - 0.70f) < 0.001f)

        // Out-of-bounds synced transitionStartSec returns null
        assertNull(
            computeTransitionStartSec(
                AppUiState(
                    crossfade = true,
                    crossfadeSecs = 5,
                    isSyncRoomGuest = true,
                    syncRoomTransitionStartSec = 250f,
                    player = PlayerUiState(queue = listOf(t1, t2), index = 0),
                ),
            ),
        )

        // Older host (syncRoomTransitionStartSec == null) in DJ V2 Auto falls back to dur - fadeSec
        val fallbackSec = computeTransitionStartSec(
            AppUiState(
                djMix = true,
                djSettings = djAuto,
                isSyncRoomGuest = true,
                syncRoomTransitionStartSec = null,
                activeDjPlan = null,
                player = PlayerUiState(queue = listOf(t1, t2), index = 0),
            ),
        )
        assertEquals(190f, fallbackSec)
    }

    @Test
    fun guestDoesNotFabricateFallbackMarkerWhenHostTransitionStartIsAuthoritativeNull() {
        val t1 = track("g1", durationMs = 200_000L)
        val t2 = track("g2", durationMs = 200_000L)
        val djAuto = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Auto,
            durationSec = 10f,
            minTrackLengthSec = 45,
        )

        val crossfadeState = AppUiState(
            crossfade = true,
            crossfadeSecs = 5,
            isSyncRoomGuest = true,
            syncRoomTransitionStartAuthoritative = true,
            syncRoomTransitionStartSec = null,
            player = PlayerUiState(queue = listOf(t1, t2), index = 0),
        )
        assertNull(computeTransitionStartSec(crossfadeState))
        assertNull(computeTransitionStartFraction(crossfadeState))

        val djAutoState = AppUiState(
            djMix = true,
            djSettings = djAuto,
            isSyncRoomGuest = true,
            syncRoomTransitionStartAuthoritative = true,
            syncRoomTransitionStartSec = null,
            activeDjPlan = null,
            player = PlayerUiState(queue = listOf(t1, t2), index = 0),
        )
        assertNull(computeTransitionStartSec(djAutoState))
        assertNull(computeTransitionStartFraction(djAutoState))
    }
}
