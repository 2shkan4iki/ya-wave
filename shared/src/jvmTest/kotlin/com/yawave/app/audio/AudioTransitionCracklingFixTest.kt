package com.yawave.app.audio

import kotlin.test.Test
import kotlin.test.assertTrue

class AudioTransitionCracklingFixTest {

    @Test
    fun crossfadePairHeadroomPreservesEqualPowerUnityAndCapsRmsAboveUnity() {
        val equalPowerMid = crossfadePairHeadroom(0.7071f, 0.7071f)
        assertTrue(
            equalPowerMid >= 0.999f && equalPowerMid <= 1.0001f,
            "Equal-power midpoint (0.7071, 0.7071) must preserve unity loudness without -3 dB dip, got $equalPowerMid",
        )
        val pairs = listOf(
            0.7071f to 0.7071f,
            0.81f to 0.81f,
            0.85f to 1.45f,
            0.0f to 1.58f,
            0.3f to 0.4f,
        )
        for ((outG, inG) in pairs) {
            val h = crossfadePairHeadroom(outG, inG)
            val combinedRms = kotlin.math.hypot((outG * h).toDouble(), (inG * h).toDouble()).toFloat()
            assertTrue(combinedRms <= 1.0001f, "Combined RMS hypot($outG, $inG) * $h = $combinedRms exceeded 1.0")
            assertTrue(inG * h <= 1.0001f)
            assertTrue(outG * h <= 1.0001f)
        }
        assertTrue(crossfadePairHeadroom(0.85f, 1.45f) < 1f, "Boosted pair must be attenuated")
        assertTrue(crossfadePairHeadroom(0.0f, 1.58f) < 1f, "Single deck > 1.0 must be attenuated")
    }
}
