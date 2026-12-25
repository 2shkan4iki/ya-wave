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
    fun beatEnvelopeSmootherReachesStrongResponseWithinTwoFramesOnKick() {
        val smoother = BeatEnvelopeSmoother()
        val f1 = smoother.step(rawTarget = 1.0f, dtSec = 1.0 / 60.0, sharpness = 0.35f)
        val f2 = smoother.step(rawTarget = 1.0f, dtSec = 1.0 / 60.0, sharpness = 0.35f)
        assertTrue(f1 >= 0.25f, "First frame after kick should already respond noticeably (got $f1)")
        assertTrue(f2 >= 0.55f, "Second frame (33ms) should reach strong beat response without lag (got $f2)")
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

    @Test
    fun bassMeterPcm16LeMatchesFloatAndHandlesMalformedBounds() {
        BassMeterBus.clearPcmTap()
        val sr = 48_000f
        BassMeterBus.setSharpnessRaw(0.35f)
        val meterPcm = BassMeter(sampleRate = sr, channels = 2, blockSize = 1024)
        val meterFloat = BassMeter(sampleRate = sr, channels = 2, blockSize = 1024)

        val amplitudes = listOf(0.05f, 0.05f, 0.65f, 0.10f)
        var sampleIdx = 0
        for (amp in amplitudes) {
            val ch0 = FloatArray(1024)
            val ch1 = FloatArray(1024)
            val pcm = ByteArray(1024 * 4)
            for (i in 0 until 1024) {
                val t = (sampleIdx++).toDouble() / sr.toDouble()
                val s16 = (amp * sin(2.0 * PI * 90.0 * t) * 32767.0).toInt().coerceIn(-32768, 32767)
                val flt = s16 / 32768f
                ch0[i] = flt
                ch1[i] = flt
                val off = i * 4
                val lo = (s16 and 0xFF).toByte()
                val hi = ((s16 shr 8) and 0xFF).toByte()
                pcm[off] = lo
                pcm[off + 1] = hi
                pcm[off + 2] = lo
                pcm[off + 3] = hi
            }
            val expected = meterFloat.processFloatBuffer(ch0, ch1, sharpness = 0.35f)
            meterPcm.processPcm16Le(pcm, pcm.size)
            assertTrue(
                abs(expected - meterPcm.lastTargetEnergy) < 1e-5f,
                "PCM16 path should match float path (expected=$expected, actual=${meterPcm.lastTargetEnergy})",
            )
        }

        // Defensive bounds: oversized length/frames and zero-channel meter must not throw
        meterPcm.processPcm16Le(ByteArray(4), length = 999)
        meterPcm.processPcm16Le(ByteArray(4), length = -5)
        meterFloat.processFloatBuffer(FloatArray(4), FloatArray(2), frames = 100)
        val zeroChMeter = BassMeter(sampleRate = sr, channels = 0, blockSize = 4)
        zeroChMeter.processPcm16Le(ByteArray(8), length = 8)

        // Sharpness percent mapping clamps into [0.15, 1.0]
        BassMeterBus.setSharpnessPercent(-20)
        assertEquals(0.15f, BassMeterBus.sharpness)
        BassMeterBus.setSharpnessPercent(200)
        assertEquals(1.0f, BassMeterBus.sharpness)
    }

    @Test
    fun bassMeterInterleavedFloatAndBandRmsMatchPlanarAndRejectBadInputs() {
        BassMeterBus.clearPcmTap()
        val sr = 48_000f
        BassMeterBus.setSharpnessRaw(0.45f)
        val meterPlanar = BassMeter(sampleRate = sr, channels = 2, blockSize = 1024)
        val meterInterleaved = BassMeter(sampleRate = sr, channels = 2, blockSize = 1024)

        val amplitudes = listOf(0.05f, 0.05f, 0.70f, 0.08f)
        var sampleIdx = 0
        for (amp in amplitudes) {
            val ch0 = FloatArray(1024)
            val ch1 = FloatArray(1024)
            val interleaved = FloatArray(1024 * 2)
            for (i in 0 until 1024) {
                val t = (sampleIdx++).toDouble() / sr.toDouble()
                val l = (amp * sin(2.0 * PI * 80.0 * t)).toFloat()
                val r = (amp * sin(2.0 * PI * 80.0 * t + 0.1)).toFloat()
                ch0[i] = l
                ch1[i] = r
                interleaved[i * 2] = l
                interleaved[i * 2 + 1] = r
            }
            val expected = meterPlanar.processFloatBuffer(ch0, ch1, sharpness = 0.45f)
            val actual = meterInterleaved.processInterleavedFloat(interleaved, frames = 1024, channelCount = 2, sharpness = 0.45f)
            assertTrue(abs(expected - actual) < 1e-5f, "Interleaved float must match planar (expected=$expected, actual=$actual)")
        }

        // Band RMS path handles silence, kick transient, and non-finite inputs safely
        val bandMeter = BassMeter(sampleRate = sr, channels = 1, blockSize = 1024)
        bandMeter.processBandRms(0.01f, 0.01f, dtSec = 0.0213f, sharpness = 0.45f)
        bandMeter.processBandRms(0.01f, 0.01f, dtSec = 0.0213f, sharpness = 0.45f)
        val kickTarget = bandMeter.processBandRms(0.55f, 0.12f, dtSec = 0.0213f, sharpness = 0.45f)
        assertTrue(kickTarget > 0.5f, "Kick band RMS should trigger high beat energy (got $kickTarget)")

        val badTarget = bandMeter.processBandRms(Float.NaN, Float.NEGATIVE_INFINITY, dtSec = Float.NaN, sharpness = 0.45f)
        assertEquals(0f, badTarget)

        // Reset clears live target energy immediately (no synthetic fallback)
        BassMeterBus.reset()
        assertEquals(0f, BassMeterBus.currentTargetEnergy())
    }

    @Test
    fun bassMeterBusPeakHoldPreservesShortKickAcrossQuietBlockAndResetsImmediately() {
        BassMeterBus.reset()
        val now = kotlin.time.TimeSource.Monotonic.markNow()
        BassMeterBus.publishTargetEnergy(0.92f, mark = now)
        // Immediate quiet block within the 35ms peak-hold window must not erase the short kick
        BassMeterBus.publishTargetEnergy(0.05f, mark = now)
        assertEquals(0.92f, BassMeterBus.currentTargetEnergy())

        // Stronger transient immediately replaces the held peak
        BassMeterBus.publishTargetEnergy(0.98f, mark = now)
        assertEquals(0.98f, BassMeterBus.currentTargetEnergy())

        // Explicit reset clears peak hold immediately (e.g. pause / track change)
        BassMeterBus.reset()
        assertEquals(0f, BassMeterBus.currentTargetEnergy())
    }

    @Test
    fun bassMeterBusCaptureActiveRequiresBothCaptureEnabledAndUiVisible() {
        val prevCapture = BassMeterBus.captureEnabled
        val prevVisible = BassMeterBus.uiVisible
        try {
            BassMeterBus.captureEnabled = false
            BassMeterBus.uiVisible = true
            assertEquals(false, BassMeterBus.isCaptureActive())

            BassMeterBus.captureEnabled = true
            BassMeterBus.uiVisible = false
            assertEquals(false, BassMeterBus.isCaptureActive())

            BassMeterBus.captureEnabled = true
            BassMeterBus.uiVisible = true
            assertEquals(true, BassMeterBus.isCaptureActive())
        } finally {
            BassMeterBus.captureEnabled = prevCapture
            BassMeterBus.uiVisible = prevVisible
        }
    }
}
