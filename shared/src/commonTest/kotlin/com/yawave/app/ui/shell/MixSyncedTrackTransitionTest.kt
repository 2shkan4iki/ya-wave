package com.yawave.app.ui.shell

import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.state.ActiveMixVisual
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MixSyncedTrackTransitionTest {

    private fun sampleMix(
        id: Long = 1L,
        startedAtMs: Long = 0L,
        durationMs: Long = 10_000L,
        crossfadeStartedAtMs: Long = 2_000L,
        crossfadeDurationMs: Long = 4_000L,
        isDjMix: Boolean = true,
        outgoingTrackId: String = "out-1",
        incomingTrackId: String = "in-2",
        isLeadIn: Boolean = false,
        djStyle: DjTransitionStyle? = DjTransitionStyle.HybridClub,
    ): ActiveMixVisual = ActiveMixVisual(
        id = id,
        outgoingColor = RgbColor(200, 50, 50),
        incomingColor = RgbColor(50, 120, 240),
        startedAtMs = startedAtMs,
        durationMs = durationMs,
        isDjMix = isDjMix,
        outgoingTrackId = outgoingTrackId,
        incomingTrackId = incomingTrackId,
        isLeadIn = isLeadIn,
        djStyle = djStyle,
        crossfadeStartedAtMs = crossfadeStartedAtMs,
        crossfadeDurationMs = crossfadeDurationMs,
    )

    @Test
    fun shapeBoundariesAndClamping() {
        val styles: List<DjTransitionStyle?> = DjTransitionStyle.entries + null
        for (style in styles) {
            assertEquals(0f, shapeMixCoverTransitionProgress(Float.NaN, true, style), "NaN for $style")
            assertEquals(0f, shapeMixCoverTransitionProgress(Float.NEGATIVE_INFINITY, true, style), "-Inf for $style")
            assertEquals(0f, shapeMixCoverTransitionProgress(-0.5f, true, style), "negative for $style")
            assertEquals(0f, shapeMixCoverTransitionProgress(0f, true, style), "0 for $style")
            assertEquals(1f, shapeMixCoverTransitionProgress(1f, true, style), "1 for $style")
            assertEquals(1f, shapeMixCoverTransitionProgress(1.5f, true, style), ">1 for $style")
            assertEquals(1f, shapeMixCoverTransitionProgress(Float.POSITIVE_INFINITY, true, style), "+Inf for $style")
        }
        assertEquals(0f, shapeMixCoverTransitionProgress(Float.NaN, false, null))
        assertEquals(0f, shapeMixCoverTransitionProgress(0f, false, null))
        assertEquals(1f, shapeMixCoverTransitionProgress(1f, false, null))
        assertEquals(1f, shapeMixCoverTransitionProgress(2f, false, null))
    }

    @Test
    fun shapeIsMonotonicForAllStylesAndCrossfade() {
        val steps = 200
        val styles: List<DjTransitionStyle?> = DjTransitionStyle.entries + null
        for (style in styles) {
            var prev = -1f
            for (i in 0..steps) {
                val t = i.toFloat() / steps.toFloat()
                val v = shapeMixCoverTransitionProgress(t, isDjMix = true, djStyle = style)
                assertTrue(v in 0f..1f, "out of range $v for $style at $t")
                assertTrue(v >= prev, "non-monotonic $prev -> $v for $style at $t")
                prev = v
            }
        }
        var prevCrossfade = -1f
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val v = shapeMixCoverTransitionProgress(t, isDjMix = false, djStyle = null)
            assertTrue(v in 0f..1f)
            assertTrue(v >= prevCrossfade, "non-monotonic crossfade $prevCrossfade -> $v at $t")
            prevCrossfade = v
        }
    }

    @Test
    fun dropSlamHoldsDuringBuildupThenSurgesAcrossDrop() {
        val early = shapeMixCoverTransitionProgress(0.35f, isDjMix = true, djStyle = DjTransitionStyle.DropSlam)
        val postDrop = shapeMixCoverTransitionProgress(0.70f, isDjMix = true, djStyle = DjTransitionStyle.DropSlam)
        assertTrue(early < 0.35f, "DropSlam should hold lower than linear at 0.35f, got $early")
        assertTrue(postDrop > 0.70f, "DropSlam should surge past 0.70f by 0.70f, got $postDrop")
    }

    @Test
    fun computeReturnsNullWhenDisabledMissingLeadInOrMismatched() {
        val active = sampleMix()
        assertNull(
            computeMixSyncedTransitionProgress(
                activeMix = active,
                currentTrackId = "in-2",
                nowMs = 4_000L,
                dspActive = false,
                dspProgress = 0f,
                enabled = false,
            ),
        )
        assertNull(
            computeMixSyncedTransitionProgress(
                activeMix = null,
                currentTrackId = "in-2",
                nowMs = 4_000L,
                dspActive = false,
                dspProgress = 0f,
                enabled = true,
            ),
        )
        assertNull(
            computeMixSyncedTransitionProgress(
                activeMix = sampleMix(isLeadIn = true),
                currentTrackId = "in-2",
                nowMs = 4_000L,
                dspActive = true,
                dspProgress = 0.5f,
                enabled = true,
            ),
        )
        assertNull(
            computeMixSyncedTransitionProgress(
                activeMix = active,
                currentTrackId = "different-track",
                nowMs = 4_000L,
                dspActive = true,
                dspProgress = 0.5f,
                enabled = true,
            ),
        )
        assertNull(
            computeMixSyncedTransitionProgress(
                activeMix = active,
                currentTrackId = "in-2",
                nowMs = 4_000L,
                dspActive = true,
                dspProgress = 0.5f,
                enabled = true,
                isPlaying = false,
            ),
        )
    }

    @Test
    fun computePrefersDspProgressWhenActiveAndFallsBackToCrossfadeWallClock() {
        val mix = sampleMix(
            startedAtMs = 0L,
            durationMs = 10_000L,
            crossfadeStartedAtMs = 6_000L,
            crossfadeDurationMs = 4_000L,
            isDjMix = false,
            djStyle = null,
        )
        // Wall clock at nowMs=7000 is (7000-6000)/4000 = 0.25 (NOT (7000-0)/10000 = 0.70)
        val wallOnly = computeMixSyncedTransitionProgress(
            activeMix = mix,
            currentTrackId = "in-2",
            nowMs = 7_000L,
            dspActive = false,
            dspProgress = 0.9f,
            enabled = true,
        )
        assertNotNull(wallOnly)
        assertEquals(
            shapeMixCoverTransitionProgress(0.25f, isDjMix = false, djStyle = null),
            wallOnly,
            1e-5f,
        )

        // With DSP active, DSP progress (0.75) overrides wall clock (0.25)
        val dspDriven = computeMixSyncedTransitionProgress(
            activeMix = mix,
            currentTrackId = "in-2",
            nowMs = 7_000L,
            dspActive = true,
            dspProgress = 0.75f,
            enabled = true,
        )
        assertNotNull(dspDriven)
        assertEquals(
            shapeMixCoverTransitionProgress(0.75f, isDjMix = false, djStyle = null),
            dspDriven,
            1e-5f,
        )

        // Non-finite DSP progress falls back safely to wall clock
        val nanFallback = computeMixSyncedTransitionProgress(
            activeMix = mix,
            currentTrackId = "in-2",
            nowMs = 7_000L,
            dspActive = true,
            dspProgress = Float.NaN,
            enabled = true,
        )
        assertNotNull(nanFallback)
        assertEquals(wallOnly, nanFallback, 1e-5f)
    }
}
