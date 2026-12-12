package com.yawave.app.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DjCrossoverTest {
    @Test
    fun crossoverHandsBassFromOutgoingToIncomingTrack() {
        val outgoingAtStart = DjCrossover.outgoingGains(0f)
        val outgoingAfterBassSwap = DjCrossover.outgoingGains(0.58f)
        val incomingBeforeBassSwap = DjCrossover.incomingGains(0.44f)
        val incomingAfterBassSwap = DjCrossover.incomingGains(0.58f)

        assertEquals(1f, outgoingAtStart.first)
        assertEquals(0f, outgoingAfterBassSwap.first)
        assertEquals(0f, incomingBeforeBassSwap.first)
        assertEquals(1f, incomingAfterBassSwap.first)
    }

    @Test
    fun crossoverMutesInputWhenEveryBandIsMuted() {
        val muted = ThreeBandCrossover(sampleRate = 48_000.0, channels = 1)

        repeat(2_000) { sampleIndex ->
            val sample = kotlin.math.sin(sampleIndex * 0.17).toFloat()
            assertEquals(
                0f,
                muted.process(0, sample, lowGain = 0f, midGain = 0f, highGain = 0f),
                absoluteTolerance = 0.00001f,
            )
        }
    }

    @Test
    fun unityBandGainsReconstructTheInputSignal() {
        val crossover = ThreeBandCrossover(sampleRate = 48_000.0, channels = 1)
        var inputOutputProduct = 0.0
        var inputEnergy = 0.0
        var outputEnergy = 0.0
        var comparedSamples = 0

        repeat(48_000) { sampleIndex ->
            val input = kotlin.math.sin(2.0 * kotlin.math.PI * 1_000.0 * sampleIndex / 48_000.0).toFloat()
            val output = crossover.process(0, input, lowGain = 1f, midGain = 1f, highGain = 1f)
            if (sampleIndex >= 4_800) {
                inputOutputProduct += input * output
                inputEnergy += input * input
                outputEnergy += output * output
                comparedSamples++
            }
        }

        val correlation = inputOutputProduct / kotlin.math.sqrt(inputEnergy * outputEnergy)
        assertTrue(correlation > 0.5, "Unity crossover should preserve source polarity; correlation was $correlation")
    }

    @Test
    fun weightedGainFallbackFadesBothEndsWithoutDroppingTheHandoff() {
        assertEquals(1f, DjCrossover.outgoingWeightedGain(0f))
        assertEquals(0f, DjCrossover.outgoingWeightedGain(1f))
        assertEquals(0f, DjCrossover.incomingWeightedGain(0f))
        assertEquals(1f, DjCrossover.incomingWeightedGain(1f))
        assertTrue(DjCrossover.outgoingWeightedGain(0.5f) > 0f)
        assertTrue(DjCrossover.incomingWeightedGain(0.5f) > 0f)
    }
}
