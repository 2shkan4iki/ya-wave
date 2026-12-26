package com.yawave.app.audio

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DjMixEngineTest {

    @Test
    fun settingsSanitizedClampsNanInfinityAndEnforcesCrossoverGap() {
        val dirty = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            durationSec = Float.NaN,
            earlyOutroOffsetSec = Float.POSITIVE_INFINITY,
            cueInSkipSec = -10f,
            minTrackLengthSec = 5,
            manualSkipDurationSec = 99f,
            curveTension = Float.NEGATIVE_INFINITY,
            overlapRatio = 5f,
            lowCrossHz = 900, // clamps to 450
            highCrossHz = 500, // clamps to 2000 (>= 450 + 600)
            bassSwapPoint = 0.01f,
            bassSwapWidth = 0.99f,
            bassKillDb = -100f,
            midDuckDepth = 2f,
            highBlend = -1f,
            filterResonanceQ = 100f,
            filterSweepDepth = Float.NaN,
            echoDelayMs = 5,
            echoFeedback = 0.99f,
            echoWetMix = 0.01f,
            vinylBrakeDepth = 1.5f,
            maxPitchShiftPct = 50f,
            limiterCeilingDb = 3f,
        )

        val clean = dirty.sanitized()
        assertEquals(14f, clean.durationSec)
        assertEquals(2f, clean.earlyOutroOffsetSec)
        assertEquals(0f, clean.cueInSkipSec)
        assertEquals(15, clean.minTrackLengthSec)
        assertEquals(8f, clean.manualSkipDurationSec)
        assertEquals(0f, clean.curveTension)
        assertEquals(1.0f, clean.overlapRatio)
        assertEquals(450, clean.lowCrossHz)
        assertEquals(2000, clean.highCrossHz)
        assertTrue(clean.highCrossHz >= clean.lowCrossHz + 600)
        assertEquals(0.15f, clean.bassSwapPoint)
        assertEquals(0.40f, clean.bassSwapWidth)
        assertEquals(-60f, clean.bassKillDb)
        assertEquals(0.70f, clean.midDuckDepth)
        assertEquals(0f, clean.highBlend)
        assertEquals(5.0f, clean.filterResonanceQ)
        assertEquals(0.65f, clean.filterSweepDepth)
        assertEquals(120, clean.echoDelayMs)
        assertEquals(0.75f, clean.echoFeedback)
        assertEquals(0.10f, clean.echoWetMix)
        assertEquals(1.0f, clean.vinylBrakeDepth)
        assertEquals(12f, clean.maxPitchShiftPct)
        assertEquals(0.0f, clean.limiterCeilingDb)

        assertTrue(clean.requiresAudioAnalysis())
        assertEquals(clean.durationSec, clean.effectiveDurationSec(manualSkip = false))
        assertEquals(clean.manualSkipDurationSec, clean.effectiveDurationSec(manualSkip = true))

        val v1 = clean.copy(engineVersion = DjEngineVersion.V1)
        assertFalse(v1.requiresAudioAnalysis())
        assertFalse(v1.requiresFullTrackAnalysis())
    }

    @Test
    fun expandedBoundsAutoManualSanitizationAndAnalysisFlagsWorkCorrectly() {
        val expanded = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Manual,
            earlyOutroOffsetSec = 45f,
            cueInSkipSec = 60f,
            mixOutMode = DjMixOutMode.Percent,
            mixOutPercent = 0.40f,
            mixInMode = DjMixInMode.Percent,
            mixInPercent = 0.50f,
        ).sanitized()
        assertEquals(45f, expanded.earlyOutroOffsetSec)
        assertEquals(60f, expanded.cueInSkipSec)
        assertEquals(0.40f, expanded.mixOutPercent)
        assertEquals(0.50f, expanded.mixInPercent)

        val clampedMax = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            earlyOutroOffsetSec = 150f,
            cueInSkipSec = 140f,
            autoMixOutMinPct = 0.85f,
            autoMixOutMaxPct = 0.50f, // enforced >= 0.85 + 0.08 = 0.93
            autoMixInMinPct = 0.60f,
            autoMixInMaxPct = 0.10f, // enforced >= 0.60 + 0.05 = 0.65
            mixOutPercent = 0.99f,
            mixOutTimestampSec = 500f,
            mixInPercent = 0.95f,
            mixInTimestampSec = 300f,
        ).sanitized()
        assertEquals(90f, clampedMax.earlyOutroOffsetSec)
        assertEquals(90f, clampedMax.cueInSkipSec)
        assertEquals(0.85f, clampedMax.autoMixOutMinPct, 1e-5f)
        assertEquals(0.93f, clampedMax.autoMixOutMaxPct, 1e-5f)
        assertEquals(0.60f, clampedMax.autoMixInMinPct, 1e-5f)
        assertEquals(0.65f, clampedMax.autoMixInMaxPct, 1e-5f)
        assertEquals(0.95f, clampedMax.mixOutPercent)
        assertEquals(360f, clampedMax.mixOutTimestampSec)
        assertEquals(0.75f, clampedMax.mixInPercent)
        assertEquals(240f, clampedMax.mixInTimestampSec)

        // NaN defaults for new Auto/Manual fields
        val nanClean = DjMixSettings(
            autoMixOutMinPct = Float.NaN,
            autoMixOutMaxPct = Float.POSITIVE_INFINITY,
            autoMixInMinPct = Float.NEGATIVE_INFINITY,
            autoMixInMaxPct = Float.NaN,
            mixOutPercent = Float.NaN,
            mixOutTimestampSec = Float.NaN,
            mixInPercent = Float.NaN,
            mixInTimestampSec = Float.NaN,
        ).sanitized()
        assertEquals(0.50f, nanClean.autoMixOutMinPct)
        assertEquals(0.88f, nanClean.autoMixOutMaxPct)
        assertEquals(0.0f, nanClean.autoMixInMinPct)
        assertEquals(0.35f, nanClean.autoMixInMaxPct)
        assertEquals(0.85f, nanClean.mixOutPercent)
        assertEquals(90f, nanClean.mixOutTimestampSec)
        assertEquals(0.0f, nanClean.mixInPercent)
        assertEquals(0f, nanClean.mixInTimestampSec)

        // requiresFullTrackAnalysis & requiresAudioAnalysis
        val manualNoAnalysis = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Manual,
            mixOutMode = DjMixOutMode.FromEnd,
            mixInMode = DjMixInMode.FromStart,
            beatQuantizeSwap = false,
            tempoSyncMode = DjTempoSyncMode.Off,
            smartOutroTrim = false,
            autoGainMatch = false,
        )
        assertFalse(manualNoAnalysis.requiresFullTrackAnalysis())
        assertFalse(manualNoAnalysis.requiresAudioAnalysis())

        val manualSmartOut = manualNoAnalysis.copy(mixOutMode = DjMixOutMode.SmartPhrase)
        assertTrue(manualSmartOut.requiresFullTrackAnalysis())

        val manualSmartIn = manualNoAnalysis.copy(mixInMode = DjMixInMode.SmartPhrase)
        assertTrue(manualSmartIn.requiresFullTrackAnalysis())

        val autoV2 = manualNoAnalysis.copy(v2Mode = DjV2Mode.Auto)
        assertTrue(autoV2.requiresFullTrackAnalysis())
        assertTrue(autoV2.requiresAudioAnalysis())

        // forPreset defaults to Manual mode unless explicitly overridden
        val presetDefault = DjMixSettings.forPreset(DjPreset.Club)
        assertEquals(DjV2Mode.Manual, presetDefault.v2Mode)
        val presetAuto = DjMixSettings.forPreset(DjPreset.Club, v2Mode = DjV2Mode.Auto)
        assertEquals(DjV2Mode.Auto, presetAuto.v2Mode)

        // evaluateV2 supports ±6 dB (0.5..2.0) incomingGainTrim while computeAutoGainTrim stays ±4 dB
        val trimCfg = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            autoGainMatch = true,
            volumeCurve = DjVolumeCurve.Linear,
            overlapRatio = 1.0f,
        )
        val boosted = DjMixEvaluator.evaluate(trimCfg, progress = 0.5f, incomingGainTrim = 2.0f)
        // At p=0.5, smoothstep(0.5)=0.5 -> effectiveTrim = lerp(2.0, 1.0, 0.5) = 1.5; inVol = 0.5 * 1.5 = 0.75
        assertEquals(0.75f, boosted.incoming.volume, 1e-3f)
        val nearEndBoosted = DjMixEvaluator.evaluate(trimCfg, progress = 0.9f, incomingGainTrim = 2.5f)
        assertTrue(nearEndBoosted.incoming.volume <= 2.0f)
    }

    @Test
    fun allSevenPresetsProduceValidDistinctProfiles() {
        val profiles = DjPreset.entries.map { preset ->
            val cfg = DjMixSettings.forPreset(preset, DjEngineVersion.V2)
            assertEquals(cfg, cfg.sanitized(), "Preset $preset must already be sanitized")
            assertEquals(preset, cfg.preset)
            assertEquals(DjEngineVersion.V2, cfg.engineVersion)
            cfg
        }
        // Club, DnB, Chill, Radio, Vinyl, Mashup must all have distinct parameter tuples
        val nonCustom = profiles.filter { it.preset != DjPreset.Custom }
        val signatures = nonCustom.map {
            listOf(
                it.durationSec,
                it.transitionStyle,
                it.volumeCurve,
                it.filterType,
                it.bassSwapWidth,
                it.tempoSyncMode,
            )
        }.toSet()
        assertEquals(6, signatures.size, "Non-custom presets should be distinct")

        val club = DjMixSettings.forPreset(DjPreset.Club)
        val custom = DjMixSettings.forPreset(DjPreset.Custom)
        assertEquals(club.copy(preset = DjPreset.Custom), custom)
    }

    @Test
    fun v1EvaluatorMatchesLegacyDjCrossoverBitForBit() {
        val v1 = DjMixSettings(engineVersion = DjEngineVersion.V1)
        val steps = listOf(0f, 0.1f, 0.25f, 0.44f, 0.50f, 0.58f, 0.75f, 0.9f, 1.0f)
        for (p in steps) {
            val expectedOut = DjCrossover.outgoingGains(p)
            val expectedIn = DjCrossover.incomingGains(p)
            val pair = DjMixEvaluator.evaluate(v1, p)

            assertEquals(0.51f, pair.effectiveSwapPoint)
            assertEquals(1f, pair.outgoing.volume)
            assertEquals(1f, pair.incoming.volume)
            assertEquals(expectedOut.first, pair.outgoing.lowGain)
            assertEquals(expectedOut.second, pair.outgoing.midGain)
            assertEquals(expectedOut.third, pair.outgoing.highGain)
            assertEquals(expectedIn.first, pair.incoming.lowGain)
            assertEquals(expectedIn.second, pair.incoming.midGain)
            assertEquals(expectedIn.third, pair.incoming.highGain)
            assertEquals(DjDeckFilterMode.Bypass, pair.outgoing.filterMode)
            assertEquals(DjLimiterMode.Off, pair.outgoing.limiterMode)
            assertFalse(pair.outgoing.filterOrder24Db)
        }
    }

    @Test
    fun v2VolumeCurvesAndStylesProduceDistinctExpressiveBehavior() {
        // Compare volume curves at midpoint p = 0.5 with full overlap
        val midpointInVols = DjVolumeCurve.entries.associateWith { curve ->
            val settings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                volumeCurve = curve,
                overlapRatio = 1.0f,
                autoGainMatch = false,
                transitionStyle = DjTransitionStyle.HybridClub,
            )
            DjMixEvaluator.evaluate(settings, 0.5f).incoming.volume
        }
        // EqualPower (~0.707) > Linear (0.5) > Exponential (0.25); ClubLog (~0.81) > EqualPower
        assertTrue(midpointInVols[DjVolumeCurve.ClubLog]!! > midpointInVols[DjVolumeCurve.EqualPower]!!)
        assertTrue(midpointInVols[DjVolumeCurve.EqualPower]!! > midpointInVols[DjVolumeCurve.Linear]!!)
        assertTrue(midpointInVols[DjVolumeCurve.Linear]!! > midpointInVols[DjVolumeCurve.Exponential]!!)
        assertEquals(0.5f, midpointInVols[DjVolumeCurve.SCurve]!!, 1e-4f)

        // All 7 transition styles evaluate cleanly across p = 0..1 with finite values
        for (style in DjTransitionStyle.entries) {
            val s = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                transitionStyle = style,
                bassKillDb = -60f,
                autoGainMatch = false,
            )
            val start = DjMixEvaluator.evaluate(s, 0f)
            val mid = DjMixEvaluator.evaluate(s, 0.5f)
            val end = DjMixEvaluator.evaluate(s, 1f)

            assertEquals(1f, start.outgoing.volume, 1e-4f)
            assertEquals(0f, start.incoming.volume, 1e-4f)
            assertEquals(0f, end.outgoing.volume, 1e-4f)
            assertEquals(1f, end.incoming.volume, 1e-4f)
            assertTrue(mid.outgoing.weightedScalarGain().isFinite())
            assertTrue(mid.incoming.weightedScalarGain().isFinite())
        }

        // EchoWash activates echo wet on outgoing deck
        val echoEval = DjMixEvaluator.evaluate(
            DjMixSettings(engineVersion = DjEngineVersion.V2, transitionStyle = DjTransitionStyle.EchoWash),
            progress = 0.75f,
        )
        assertTrue(echoEval.outgoing.echoWet >= 0.30f)
        assertEquals(0f, echoEval.incoming.echoWet)

        // VinylBrake decelerates outgoing playbackRate and forces preservePitch = false
        val vinylCfg = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            transitionStyle = DjTransitionStyle.VinylBrake,
            vinylBrakeDepth = 0.8f,
            keyLock = true,
        )
        val vinylMid = DjMixEvaluator.evaluate(vinylCfg, 0.75f)
        val vinylEnd = DjMixEvaluator.evaluate(vinylCfg, 1.0f)
        assertFalse(vinylMid.outgoing.preservePitch)
        assertTrue(vinylMid.outgoing.playbackRate < 0.9f)
        assertEquals(0.32f, vinylEnd.outgoing.playbackRate, 0.02f)

        // VocalDuck attenuates mid band stronger than BassSwap
        val vocalMid = DjMixEvaluator.evaluate(
            DjMixSettings(engineVersion = DjEngineVersion.V2, transitionStyle = DjTransitionStyle.VocalDuck),
            0.5f,
        )
        val bassSwapMid = DjMixEvaluator.evaluate(
            DjMixSettings(engineVersion = DjEngineVersion.V2, transitionStyle = DjTransitionStyle.BassSwap),
            0.5f,
        )
        assertTrue(vocalMid.outgoing.midGain < bassSwapMid.outgoing.midGain)

        // Full digital bass kill at -60 dB
        val afterSwap = DjMixEvaluator.evaluate(
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                transitionStyle = DjTransitionStyle.BassSwap,
                bassKillDb = -60f,
                bassSwapPoint = 0.50f,
                bassSwapWidth = 0.10f,
            ),
            progress = 0.70f,
        )
        assertEquals(0f, afterSwap.outgoing.lowGain, 1e-6f)
        assertEquals(1f, afterSwap.incoming.lowGain, 1e-6f)
    }

    @Test
    fun colorFxTempoSyncQuantizedSwapAndAutoGainWorkAsSpecified() {
        // Color FX sweeps
        for (filterType in DjColorFilterType.entries) {
            val s = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                filterType = filterType,
                filterSweepDepth = 0.8f,
                filterResonanceQ = 2.0f,
            )
            val early = DjMixEvaluator.evaluate(s, 0.2f)
            val late = DjMixEvaluator.evaluate(s, 0.9f)
            when (filterType) {
                DjColorFilterType.Off -> {
                    assertEquals(DjDeckFilterMode.Bypass, late.outgoing.filterMode)
                    assertEquals(DjDeckFilterMode.Bypass, late.incoming.filterMode)
                }
                DjColorFilterType.HpfOut -> {
                    assertEquals(DjDeckFilterMode.HighPass, late.outgoing.filterMode)
                    assertTrue(late.outgoing.filterCutoffHz > early.outgoing.filterCutoffHz)
                    assertEquals(DjDeckFilterMode.Bypass, late.incoming.filterMode)
                }
                DjColorFilterType.LpfOut -> {
                    assertEquals(DjDeckFilterMode.LowPass, late.outgoing.filterMode)
                    assertTrue(late.outgoing.filterCutoffHz < early.outgoing.filterCutoffHz)
                }
                DjColorFilterType.DualOpposing -> {
                    assertEquals(DjDeckFilterMode.HighPass, late.outgoing.filterMode)
                    assertEquals(DjDeckFilterMode.LowPass, late.incoming.filterMode)
                    assertTrue(late.incoming.filterCutoffHz > early.incoming.filterCutoffHz)
                }
                DjColorFilterType.BandpassWash -> {
                    assertEquals(DjDeckFilterMode.BandPass, late.outgoing.filterMode)
                    assertTrue(late.outgoing.filterCutoffHz > early.outgoing.filterCutoffHz)
                }
            }
        }

        // Tempo sync octave normalization: 75 BPM outgoing vs 150 BPM incoming -> ~1.0x rate!
        val octaveSynced = DjMixEvaluator.evaluate(
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                tempoSyncMode = DjTempoSyncMode.LockRange,
                maxPitchShiftPct = 6f,
            ),
            progress = 0.25f,
            outgoingBpm = 75f,
            incomingBpm = 150f,
        )
        assertEquals(1.0f, octaveSynced.incoming.playbackRate, 1e-4f)

        // Clamping within ±maxPitchShiftPct and RampBack returning to 1.0
        val rampCfg = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            tempoSyncMode = DjTempoSyncMode.RampBack,
            maxPitchShiftPct = 6f,
        )
        val rampStart = DjMixEvaluator.evaluate(rampCfg, 0f, outgoingBpm = 140f, incomingBpm = 120f)
        val rampEnd = DjMixEvaluator.evaluate(rampCfg, 1f, outgoingBpm = 140f, incomingBpm = 120f)
        assertEquals(1.06f, rampStart.incoming.playbackRate, 1e-4f)
        assertEquals(1.0f, rampEnd.incoming.playbackRate, 1e-4f)

        // Beat-quantized swap point latching
        val qCfg = DjMixSettings(engineVersion = DjEngineVersion.V2, bassSwapPoint = 0.50f, beatQuantizeSwap = true)
        val lowConf = DjMixEvaluator.resolveQuantizedSwapPoint(qCfg, beatPhase01 = 0.35f, beatConfidence = 0.20f)
        assertEquals(0.50f, lowConf, 1e-5f)
        val highConf = DjMixEvaluator.resolveQuantizedSwapPoint(qCfg, beatPhase01 = 0.25f, beatConfidence = 0.85f)
        assertNotEquals(0.50f, highConf)
        assertTrue(abs(highConf - 0.50f) <= 0.0601f)

        // Auto-gain trim
        assertEquals(1.0f, DjMixEvaluator.computeAutoGainTrim(0f, 0.2f))
        assertEquals(1.58f, DjMixEvaluator.computeAutoGainTrim(0.8f, 0.1f))
        assertEquals(0.63f, DjMixEvaluator.computeAutoGainTrim(0.1f, 0.8f))
        val trimCfg = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            autoGainMatch = true,
            volumeCurve = DjVolumeCurve.Linear,
            overlapRatio = 1.0f,
        )
        val trimmedMid = DjMixEvaluator.evaluate(trimCfg, progress = 0.5f, incomingGainTrim = 1.4f)
        assertTrue(trimmedMid.incoming.volume > 0.5f)
        val trimmedEnd = DjMixEvaluator.evaluate(trimCfg, progress = 1.0f, incomingGainTrim = 1.4f)
        assertEquals(1.0f, trimmedEnd.incoming.volume, 1e-4f)
    }

    @Test
    fun bpmTrackerDetects128BpmImpulseTrainAndTracksQuietOutro() {
        val tracker = BpmTracker()
        val beatPeriodMs = 60_000.0 / 128.0 // 468.75 ms
        var tMs = 0L
        var beatIdx = 0

        // Simulate 16 seconds of 128 BPM kicks sampled every 20 ms
        while (tMs <= 16_000L) {
            val nextBeatMs = (beatIdx * beatPeriodMs).toLong()
            val isKick = abs(tMs - nextBeatMs) <= 10L
            if (tMs >= nextBeatMs) beatIdx++

            val rmsLow = if (isKick) 0.72f else 0.04f
            val rmsMid = if (isKick) 0.25f else 0.03f
            val flux = if (isKick) 1.6f else 0.02f
            tracker.onBandEnergy(rmsLow, rmsMid, flux, tMs)
            tMs += 20L
        }

        assertTrue(
            abs(tracker.detectedBpm - 128f) <= 3.0f,
            "Expected ~128 BPM, got ${tracker.detectedBpm}",
        )
        assertTrue(tracker.bpmConfidence > 0.6f, "Expected high confidence, got ${tracker.bpmConfidence}")
        assertTrue(tracker.beatPhase01 in 0f..1f)

        // Quiet outro accumulates lowEnergySec
        repeat(60) {
            tracker.onBandEnergy(rmsLow = 0.01f, rmsMid = 0.01f, flux = 0f, timestampMs = tMs)
            tMs += 25L
        }
        assertTrue(tracker.lowEnergySec >= 1.0f, "Expected lowEnergySec >= 1.0s, got ${tracker.lowEnergySec}")

        // Loud section resets lowEnergySec
        repeat(10) {
            tracker.onBandEnergy(rmsLow = 0.35f, rmsMid = 0.20f, flux = 0.5f, timestampMs = tMs)
            tMs += 25L
        }
        assertEquals(0f, tracker.lowEnergySec)

        // Telemetry bus integration
        DjTelemetryBus.updateFromTracker(tracker)
        assertEquals(tracker.detectedBpm, DjTelemetryBus.detectedBpm)
        DjTelemetryBus.snapshotOutgoingTelemetry()
        assertNotNull(DjTelemetryBus.lastOutgoingBpm)
        assertNotNull(DjTelemetryBus.lastOutgoingRms)
        DjTelemetryBus.onTransitionState(active = true, progress = 0.5f, style = DjTransitionStyle.HybridClub)
        assertTrue(DjTelemetryBus.isTransitionActive)
        assertEquals(0.5f, DjTelemetryBus.transitionProgress)
        assertEquals(DjTransitionStyle.HybridClub, DjTelemetryBus.activeStyle)
        DjTelemetryBus.resetTrack()
        assertEquals(0f, DjTelemetryBus.detectedBpm)
        // Outgoing snapshot remains available after current track telemetry resets
        assertNotNull(DjTelemetryBus.lastOutgoingBpm)
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        assertFalse(DjTelemetryBus.isTransitionActive)
        assertNull(DjTelemetryBus.activeStyle)
    }
}
