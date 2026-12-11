package com.yawave.app.audio

import com.yawave.app.ui.wave.VibeUniforms
import com.yawave.app.ui.wave.VibeWorkerState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BassMeterAndWaveBeatTest {

    @Test
    fun bassMeterMatchesIosTweakReferenceMathExactly() {
        BassMeterBus.clearPcmTap()
        val sr = 44_100f
        val sharpness = 0.35f
        BassMeterBus.setSharpnessRaw(sharpness)
        val meter = BassMeter(sampleRate = sr, channels = 1, blockSize = 1024)

        // Independent reference implementation copied 1:1 from FckYMusic/ios-tweak YMCustomizationHooks.xm
        val alphaLow = (1.0 - exp(-2.0 * PI * 160.0 / sr.toDouble())).toFloat()
        val alphaMid = (1.0 - exp(-2.0 * PI * 1800.0 / sr.toDouble())).toFloat()
        var refLpLow = 0f
        var refLpMid = 0f
        var refPrimed = false
        var refSilentSec = 0f
        var refMeanLog = 0f
        var refVarLog = 0.09f
        var refPrevLog = 0f

        fun refStep(buf: FloatArray): Float {
            var sumSqLow = 0.0
            var sumSqMid = 0.0
            for (x in buf) {
                refLpLow += alphaLow * (x - refLpLow)
                refLpMid += alphaMid * (x - refLpMid)
                val mid = refLpMid - refLpLow
                sumSqLow += (refLpLow * refLpLow).toDouble()
                sumSqMid += (mid * mid).toDouble()
            }
            val rmsLow = sqrt((sumSqLow / buf.size.toDouble()).toFloat())
            val rmsMid = sqrt((sumSqMid / buf.size.toDouble()).toFloat())
            val energy = 0.72f * rmsLow + 0.28f * rmsMid
            val dt = (buf.size.toDouble() / sr.toDouble()).toFloat().coerceIn(0.004f, 0.08f)
            var target = 0f
            if (energy < 1.5e-4f) {
                refSilentSec += dt
                if (refSilentSec > 0.40f) refPrimed = false
            } else {
                refSilentSec = 0f
                val x = ln(energy * 64.0f + 1.0f)
                if (!refPrimed) {
                    refPrimed = true
                    refMeanLog = x
                    refVarLog = 0.09f
                    refPrevLog = x
                } else {
                    val alphaStats = (1.0 - exp((-dt / 1.8f).toDouble())).toFloat()
                    val delta = x - refMeanLog
                    refMeanLog += alphaStats * delta
                    refVarLog += alphaStats * (delta * delta - refVarLog)
                    val sigma = sqrt(max(0f, refVarLog)).coerceAtLeast(0.055f)
                    val z = (x - refMeanLog) / sigma
                    val flux = max(0f, x - refPrevLog) / sigma
                    refPrevLog = x
                    val normZ = ((z + 0.40f) / 1.95f).coerceIn(0f, 1f)
                    val normFlux = (flux / 1.35f).coerceIn(0f, 1f)
                    val wZ = 0.92f - 0.32f * sharpness
                    val wFlux = 0.25f + 0.45f * sharpness
                    val raw = (normZ * wZ + normFlux * wFlux).coerceIn(0f, 1f)
                    target = raw.toDouble().pow((0.85f + 0.95f * sharpness).toDouble()).toFloat()
                }
            }
            return target
        }

        // Feed quiet bed -> strong 80Hz kick -> decay -> silence (>0.40s) -> re-prime
        val blocks = listOf(0.05f, 0.05f, 0.05f, 0.75f, 0.10f, 0.0f) + List(20) { 0.0f } + listOf(0.50f, 0.80f)
        var maxPeak = 0f
        var sampleIdx = 0
        for (amp in blocks) {
            val block = FloatArray(1024) {
                val t = (sampleIdx++).toDouble() / sr.toDouble()
                (amp * sin(2.0 * PI * 80.0 * t)).toFloat()
            }
            val expected = refStep(block)
            val actual = meter.processFloatBuffer(block, sharpness = sharpness)
            assertTrue(abs(expected - actual) < 1e-5f, "Expected $expected, got $actual")
            if (actual > maxPeak) maxPeak = actual
        }
        assertTrue(maxPeak > 0.5f, "Kick transient should produce strong beat target (got $maxPeak)")
    }

    @Test
    fun beatEnvelopeSmootherHasFastAttackSlowerReleaseAndSnapsBelowThreshold() {
        val smoother = BeatEnvelopeSmoother()
        // Attack on impulse
        val afterAttack = smoother.step(rawTarget = 1.0f, dtSec = 1.0 / 60.0, sharpness = 0.35f)
        assertTrue(afterAttack > 0.05f)
        repeat(6) { smoother.step(1.0f, 1.0 / 60.0, 0.35f) }
        val peak = smoother.visualBeat
        assertTrue(peak > 0.65f, "Should reach high visual beat quickly on sustained hit (got $peak)")

        // Release should be slower than attack (two-stage C1 smoother decays gently)
        repeat(6) { smoother.step(0.0f, 1.0 / 60.0, 0.35f) }
        val afterRelease = smoother.visualBeat
        assertTrue(
            afterRelease < peak && afterRelease > peak * 0.45f,
            "Release after 6 frames should decay smoothly and slower than attack (peak=$peak, afterRelease=$afterRelease)",
        )

        // Long silence snaps to exact 0f (< 0.003f threshold)
        repeat(200) { smoother.step(0.0f, 1.0 / 60.0, 0.35f) }
        assertEquals(0.0f, smoother.visualBeat)
    }

    @Test
    fun waveVibeWorkerStateReactsToBeatWhenEnabled() {
        val uniformsCalm = VibeUniforms()
        val uniformsBeat = VibeUniforms()
        val workerCalm = VibeWorkerState(initialTime = 10.0).apply { setPlaying(true) }
        val workerBeat = VibeWorkerState(initialTime = 10.0).apply { setPlaying(true) }

        workerCalm.step(40.0, uniformsCalm, beatLevel = 0.9f, beatReactive = false)
        workerBeat.step(40.0, uniformsBeat, beatLevel = 0.9f, beatReactive = true)

        assertTrue(
            uniformsBeat.audio[0] > uniformsCalm.audio[0] + 0.4f,
            "Beat-reactive wave should strongly drive layer audio (beat=${uniformsBeat.audio[0]}, calm=${uniformsCalm.audio[0]})",
        )
        assertTrue(uniformsBeat.time > uniformsCalm.time, "Beat-reactive wave should accelerate time on strong beat")

        // When paused, audio is 0 even if beatReactive = true
        workerBeat.setPlaying(false)
        workerBeat.step(40.0, uniformsBeat, beatLevel = 1.0f, beatReactive = true)
        assertEquals(0f, uniformsBeat.audio[0])
        assertEquals(0f, uniformsBeat.audio[1])
        assertEquals(0f, uniformsBeat.audio[2])
    }
}
