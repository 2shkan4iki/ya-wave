package com.yawave.app.audio

import com.yawave.app.network.JsonParsers
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class FullTrackAnalyzerAndPlannerTest {

    /**
     * Synthesizes a 128 BPM track (128 s @ 8 kHz):
     * - 0..16 s: intro pad/hi-hat
     * - 16..64 s: drop (128 BPM kick + bass + mid synth)
     * - 64..80 s: quiet breakdown
     * - 80..112 s: chorus/hook (128 BPM kick + loud mid vocal/lead)
     * - 112..128 s: fading outro
     */
    private fun synthesizeDanceTrackPcm16(sampleRate: Int = 8000): ShortArray {
        val durationSec = 128
        val totalSamples = durationSec * sampleRate
        val beatPeriodSec = 60.0 / 128.0
        val out = ShortArray(totalSamples)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val beatIdx = (t / beatPeriodSec).toInt()
            val tInBeat = t - beatIdx * beatPeriodSec

            val hasKick = t in 16.0..64.0 || t in 80.0..112.0
            val kickEnv = if (hasKick) exp(-tInBeat * 18.0) else 0.0
            val kickFreq = 58.0 + 70.0 * exp(-tInBeat * 35.0)
            val kick = kickEnv * sin(2.0 * PI * kickFreq * tInBeat) * 0.65

            val bass = when {
                t in 16.0..64.0 || t in 80.0..112.0 -> 0.22 * sin(2.0 * PI * 90.0 * t)
                t in 112.0..124.0 -> 0.12 * (1.0 - (t - 112.0) / 12.0) * sin(2.0 * PI * 90.0 * t)
                else -> 0.0
            }

            val midVocal = when {
                t in 80.0..112.0 -> 0.35 * sin(2.0 * PI * 680.0 * t)
                t in 64.0..80.0 -> 0.10 * sin(2.0 * PI * 520.0 * t)
                t < 16.0 -> 0.12 * sin(2.0 * PI * 440.0 * t)
                else -> 0.06 * sin(2.0 * PI * 520.0 * t)
            }

            val hiHatEnv = if (t < 120.0) exp(-((t % (beatPeriodSec * 0.5)) * 40.0)) else 0.0
            val hiHat = 0.08 * hiHatEnv * sin(2.0 * PI * 2800.0 * t)

            val outroFade = if (t >= 112.0) ((126.0 - t) / 14.0).coerceIn(0.0, 1.0) else 1.0
            val sample = ((kick + bass + midVocal + hiHat) * outroFade).coerceIn(-0.98, 0.98)
            out[i] = (sample * 32767.0).roundToInt().toShort()
        }
        return out
    }

    @Test
    fun streamingAnalyzerDetectsBpmCurvesStructureAndHandlesOddByteChunks() {
        val sr = 8000
        val pcm = synthesizeDanceTrackPcm16(sr)

        val directAnalyzer = StreamingTrackAnalyzer(sr)
        directAnalyzer.feedPcm16(pcm)
        val profile = directAnalyzer.finish("track-128")

        assertTrue(profile.isFullAnalysis)
        assertEquals(128f, profile.durationSec, 0.2f)
        assertNotNull(profile.bpm)
        assertTrue(
            abs(profile.bpm - 128f) <= 3.0f,
            "Expected ~128 BPM, got ${profile.bpm}",
        )
        assertTrue(profile.bpmConfidence > 0.35f, "Expected confidence > 0.35, got ${profile.bpmConfidence}")
        assertNotNull(profile.beatPeriodSec)

        assertEquals(128, profile.energyCurve.size)
        assertEquals(128, profile.bassCurve.size)
        assertEquals(128, profile.vocalCurve.size)
        assertEquals(128, profile.highCurve.size)
        for (c in listOf(profile.energyCurve, profile.bassCurve, profile.vocalCurve, profile.highCurve)) {
            assertTrue(c.all { it.isFinite() && it in 0f..1f })
        }

        assertTrue(profile.firstDropSec in 10f..30f, "firstDropSec=${profile.firstDropSec}")
        assertTrue(profile.outroStartSec in 100f..124f, "outroStartSec=${profile.outroStartSec}")
        assertTrue(profile.endOfAudioSec in 118f..128f, "endOfAudioSec=${profile.endOfAudioSec}")
        assertTrue(profile.peakHookSec in 70f..114f, "peakHookSec=${profile.peakHookSec}")

        // Odd-byte chunk equivalence for feedPcm16LeBytes
        val leBytes = ByteArray(pcm.size * 2)
        for (i in pcm.indices) {
            val s = pcm[i].toInt()
            leBytes[i * 2] = (s and 0xFF).toByte()
            leBytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        val chunkedAnalyzer = StreamingTrackAnalyzer(sr)
        val chunkSizes = intArrayOf(333, 501, 777, 1025)
        var offset = 0
        var chunkIdx = 0
        while (offset < leBytes.size) {
            val len = minOf(chunkSizes[chunkIdx % chunkSizes.size], leBytes.size - offset)
            val slice = leBytes.copyOfRange(offset, offset + len)
            chunkedAnalyzer.feedPcm16LeBytes(slice, len)
            offset += len
            chunkIdx++
        }
        val chunkedProfile = chunkedAnalyzer.finish("track-128")
        assertEquals(profile.durationSec, chunkedProfile.durationSec, 1e-4f)
        assertNotNull(chunkedProfile.bpm)
        assertEquals(profile.bpm, chunkedProfile.bpm, 1e-3f)
        assertEquals(profile.integratedRms, chunkedProfile.integratedRms, 1e-4f)
        assertEquals(profile.energyCurve, chunkedProfile.energyCurve)
        assertEquals(profile.vocalCurve, chunkedProfile.vocalCurve)

        // Short/silent track safety
        val shortAnalyzer = StreamingTrackAnalyzer(sr)
        shortAnalyzer.feedFloat(FloatArray(1600) { 0f })
        val shortProfile = shortAnalyzer.finish("short-silent")
        assertTrue(shortProfile.integratedRms.isFinite())
        assertTrue(shortProfile.integratedDb.isFinite())
        assertEquals(128, shortProfile.energyCurve.size)
        assertTrue(shortProfile.energyCurve.all { it.isFinite() })
    }

    @Test
    fun autoDjPlannerRespectsScopesMidTrackFlagsVocalClashGainTrimAndPermissions() {
        val outDemo = TrackAudioProfile.demoProfile(outgoing = true)
        val inDemo = TrackAudioProfile.demoProfile(outgoing = false)

        // 1. Scope windows (FullTrack, ClubSet, HighlightParty, CustomWindow)
        val fullTrackSettings = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Auto,
            autoScope = DjAutoScope.FullTrack,
            autoIntensity = DjAutoIntensity.Wild,
            autoAllowMidTrackOut = true,
            autoAllowMidTrackIn = true,
        )
        val fullPlan = AutoDjPlanner.plan(outDemo, inDemo, fullTrackSettings)
        val (fullOutMin, fullOutMax) = AutoDjPlanner.scopeOutWindowPct(fullTrackSettings)
        val (fullInMin, fullInMax) = AutoDjPlanner.scopeInWindowPct(fullTrackSettings)
        assertTrue(
            fullPlan.mixOutSec in (outDemo.durationSec * fullOutMin - 0.5f)..(outDemo.durationSec * fullOutMax + 0.5f),
            "FullTrack mixOutSec=${fullPlan.mixOutSec} must stay inside ${fullOutMin * 100}%..${fullOutMax * 100}%",
        )
        assertTrue(
            fullPlan.mixInSec in (inDemo.durationSec * fullInMin - 0.5f)..(inDemo.durationSec * fullInMax + 0.5f),
            "FullTrack mixInSec=${fullPlan.mixInSec} must stay inside ${fullInMin * 100}%..${fullInMax * 100}%",
        )

        val clubPlan = AutoDjPlanner.plan(
            outDemo,
            inDemo,
            DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto, autoScope = DjAutoScope.ClubSet),
        )
        assertTrue(clubPlan.fullTrackAnalyzed)
        assertTrue(clubPlan.mixOutSec >= outDemo.durationSec * 0.50f - 0.5f)
        assertTrue(clubPlan.mixInSec <= inDemo.durationSec * 0.35f + 0.5f)

        val highlightPlan = AutoDjPlanner.plan(
            outDemo,
            inDemo,
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Auto,
                autoScope = DjAutoScope.HighlightParty,
            ),
        )
        assertTrue(highlightPlan.mixOutSec in (outDemo.durationSec * 0.30f - 1f)..(outDemo.durationSec * 0.75f + 1f))
        assertTrue(highlightPlan.mixInSec in (inDemo.durationSec * 0.08f - 1f)..(inDemo.durationSec * 0.55f + 1f))

        val customPlan = AutoDjPlanner.plan(
            outDemo,
            inDemo,
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Auto,
                autoScope = DjAutoScope.CustomWindow,
                autoMixOutMinPct = 0.50f,
                autoMixOutMaxPct = 0.65f,
                autoMixInMinPct = 0.15f,
                autoMixInMaxPct = 0.30f,
            ),
        )
        assertTrue(customPlan.mixOutSec in (outDemo.durationSec * 0.50f - 1f)..(outDemo.durationSec * 0.65f + 1f))
        assertTrue(customPlan.mixInSec in (inDemo.durationSec * 0.15f - 1f)..(inDemo.durationSec * 0.30f + 1f))

        // 2. autoAllowMidTrackOut = false & autoAllowMidTrackIn = false
        val endOnlyPlan = AutoDjPlanner.plan(
            outDemo,
            inDemo,
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Auto,
                autoScope = DjAutoScope.FullTrack,
                autoAllowMidTrackOut = false,
                autoAllowMidTrackIn = false,
            ),
        )
        assertTrue(
            endOnlyPlan.mixOutSec >= outDemo.durationSec * 0.70f,
            "Expected late mixOutSec when autoAllowMidTrackOut=false, got ${endOnlyPlan.mixOutSec}",
        )
        assertTrue(
            endOnlyPlan.mixInSec <= inDemo.durationSec * 0.20f + 1f,
            "Expected intro mixInSec when autoAllowMidTrackIn=false, got ${endOnlyPlan.mixInSec}",
        )

        // 3. Vocal anti-clash avoids overlapping high-vocal regions
        // Track A has heavy vocals in 40..130s and zero vocals after 135s.
        // Track B has heavy vocals in 40..100s and zero vocals in 0..35s.
        val vocalA = outDemo.copy(
            vocalCurve = List(128) { idx ->
                val t = outDemo.durationSec * idx / 127f
                if (t in 40f..135f) 0.95f else 0.02f
            },
            energyCurve = List(128) { 0.8f },
        )
        val vocalB = inDemo.copy(
            vocalCurve = List(128) { idx ->
                val t = inDemo.durationSec * idx / 127f
                if (t in 40f..110f) 0.95f else 0.02f
            },
            energyCurve = List(128) { 0.8f },
        )
        val antiClashPlan = AutoDjPlanner.plan(
            vocalA,
            vocalB,
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Auto,
                autoScope = DjAutoScope.FullTrack,
            ),
        )
        assertTrue(
            antiClashPlan.vocalClashScore < 0.25f,
            "Planner should pick low vocal clash window, got ${antiClashPlan.vocalClashScore}",
        )

        // 4. Gain trim when Track B is much quieter or louder
        val quietB = inDemo.copy(energyScaleRms = outDemo.energyScaleRms * 0.55f)
        val boostPlan = AutoDjPlanner.plan(
            outDemo,
            quietB,
            DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto, autoGainMatch = true),
        )
        assertTrue(boostPlan.incomingGainTrim in 1.25f..2.0f, "Expected boost trim, got ${boostPlan.incomingGainTrim}")

        val loudB = inDemo.copy(energyScaleRms = outDemo.energyScaleRms * 2.2f)
        val cutPlan = AutoDjPlanner.plan(
            outDemo,
            loudB,
            DjMixSettings(engineVersion = DjEngineVersion.V2, v2Mode = DjV2Mode.Auto, autoGainMatch = true),
        )
        assertTrue(cutPlan.incomingGainTrim in 0.5f..0.85f, "Expected cut trim, got ${cutPlan.incomingGainTrim}")

        // 5. Permission toggles: autoAllowColorFx=false, autoAllowTempoSync=false, autoAllowVinylBrake=false
        val bpmFarOut = outDemo.copy(bpm = 110f, beatPeriodSec = 60f / 110f)
        val bpmFarIn = inDemo.copy(bpm = 132f, beatPeriodSec = 60f / 132f)
        val restrictedPlan = AutoDjPlanner.plan(
            bpmFarOut,
            bpmFarIn,
            DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Auto,
                autoIntensity = DjAutoIntensity.Wild,
                autoAllowColorFx = false,
                autoAllowTempoSync = false,
                autoAllowVinylBrake = false,
            ),
        )
        assertEquals(DjColorFilterType.Off, restrictedPlan.resolvedSettings.filterType)
        assertEquals(DjTempoSyncMode.Off, restrictedPlan.resolvedSettings.tempoSyncMode)
        assertFalse(restrictedPlan.resolvedSettings.echoTailEnabled)
        assertTrue(restrictedPlan.resolvedSettings.transitionStyle != DjTransitionStyle.VinylBrake)
    }

    @Test
    fun manualCuePointsSupportAllOutAndInModesWithoutLegacyCaps() {
        val outDemo = TrackAudioProfile.demoProfile(outgoing = true) // 200s
        val inDemo = TrackAudioProfile.demoProfile(outgoing = false) // 190s

        // Percent mode: 40% out -> 50% in (beyond old 25% cap!)
        val pctCues = AutoDjPlanner.resolveManualCuePoints(
            currentDurSec = 200f,
            nextDurSec = 190f,
            currentProfile = outDemo,
            nextProfile = inDemo,
            settings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Manual,
                durationSec = 12f,
                mixOutMode = DjMixOutMode.Percent,
                mixOutPercent = 0.40f,
                mixInMode = DjMixInMode.Percent,
                mixInPercent = 0.50f,
            ),
        )
        assertEquals(80f, pctCues.mixOutSec, 0.1f)
        assertEquals(95f, pctCues.mixInSec, 0.1f)
        assertEquals(DjCuePointKind.CustomPercent, pctCues.mixOutKind)
        assertEquals(DjCuePointKind.CustomPercent, pctCues.mixInKind)

        // FromEnd & FromStart with 45s offsets (beyond old 20s cap!)
        val fromEndStartCues = AutoDjPlanner.resolveManualCuePoints(
            currentDurSec = 200f,
            nextDurSec = 190f,
            currentProfile = outDemo,
            nextProfile = inDemo,
            settings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Manual,
                durationSec = 10f,
                smartOutroTrim = true,
                mixOutMode = DjMixOutMode.FromEnd,
                earlyOutroOffsetSec = 45f,
                mixInMode = DjMixInMode.FromStart,
                cueInSkipSec = 45f,
            ),
        )
        // endOfAudioSec = 196, 196 - 10 - 45 = 141
        assertEquals(141f, fromEndStartCues.mixOutSec, 0.1f)
        assertEquals(45f, fromEndStartCues.mixInSec, 0.1f)
        assertEquals(DjCuePointKind.Outro, fromEndStartCues.mixOutKind)
        assertEquals(DjCuePointKind.Start, fromEndStartCues.mixInKind)

        // Timestamp mode
        val tsCues = AutoDjPlanner.resolveManualCuePoints(
            currentDurSec = 200f,
            nextDurSec = 190f,
            currentProfile = null,
            nextProfile = null,
            settings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Manual,
                durationSec = 14f,
                mixOutMode = DjMixOutMode.Timestamp,
                mixOutTimestampSec = 110f,
                mixInMode = DjMixInMode.Timestamp,
                mixInTimestampSec = 32f,
            ),
        )
        assertEquals(110f, tsCues.mixOutSec, 0.1f)
        assertEquals(32f, tsCues.mixInSec, 0.1f)
        assertEquals(DjCuePointKind.CustomTime, tsCues.mixOutKind)
        assertEquals(DjCuePointKind.CustomTime, tsCues.mixInKind)

        // SmartPhrase mode (Mid breakdown -> FirstDrop, Early -> PeakHook)
        val smartMidDrop = AutoDjPlanner.resolveManualCuePoints(
            currentDurSec = 200f,
            nextDurSec = 190f,
            currentProfile = outDemo,
            nextProfile = inDemo,
            settings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Manual,
                durationSec = 12f,
                mixOutMode = DjMixOutMode.SmartPhrase,
                mixOutPhraseZone = DjPhraseZone.Mid,
                mixInMode = DjMixInMode.SmartPhrase,
                mixInPhraseTarget = DjInPhraseTarget.FirstDrop,
            ),
        )
        assertTrue(abs(smartMidDrop.mixOutSec - outDemo.breakdownPointsSec.first()) <= 2.5f)
        assertTrue(abs(smartMidDrop.mixInSec - inDemo.firstDropSec) <= 2.5f)
        assertEquals(DjCuePointKind.Breakdown, smartMidDrop.mixOutKind)
        assertEquals(DjCuePointKind.FirstDrop, smartMidDrop.mixInKind)

        val smartOutroFirstBeat = AutoDjPlanner.resolveManualCuePoints(
            currentDurSec = 200f,
            nextDurSec = 190f,
            currentProfile = outDemo,
            nextProfile = inDemo,
            settings = DjMixSettings(
                engineVersion = DjEngineVersion.V2,
                v2Mode = DjV2Mode.Manual,
                durationSec = 12f,
                mixOutMode = DjMixOutMode.SmartPhrase,
                mixOutPhraseZone = DjPhraseZone.Outro,
                mixInMode = DjMixInMode.SmartPhrase,
                mixInPhraseTarget = DjInPhraseTarget.FirstBeat,
            ),
        )
        assertEquals(DjCuePointKind.Outro, smartOutroFirstBeat.mixOutKind)
        assertEquals(DjCuePointKind.IntroBeat, smartOutroFirstBeat.mixInKind)
    }

    @Test
    fun jsonParsersReadsTrackR128AndFadeMetadataAndBuildsMetadataProfile() {
        val raw = """
            {
              "id": "999",
              "title": "Test Track",
              "durationMs": 210000,
              "r128": { "i": -9.4, "tp": -0.3 },
              "fade": { "inStart": 1.2, "inStop": 18.5, "outStart": 185.0, "outStop": 207.5 }
            }
        """.trimIndent()
        val track = JsonParsers.parseTrack(Json.parseToJsonElement(raw))
        assertNotNull(track)
        assertEquals(-9.4f, track.r128I)
        assertEquals(1.2f, track.fadeInStartSec)
        assertEquals(18.5f, track.fadeInStopSec)
        assertEquals(185.0f, track.fadeOutStartSec)
        assertEquals(207.5f, track.fadeOutStopSec)

        val metaProfile = TrackAudioProfile.fromMetadata(
            trackId = track.id,
            durationSec = track.durationMs / 1000f,
            energyHint = 0.7f,
            r128I = track.r128I,
            fadeInStartSec = track.fadeInStartSec,
            fadeInStopSec = track.fadeInStopSec,
            fadeOutStartSec = track.fadeOutStartSec,
            fadeOutStopSec = track.fadeOutStopSec,
        )
        assertFalse(metaProfile.isFullAnalysis)
        assertEquals(1.2f, metaProfile.firstBeatSec, 0.01f)
        assertEquals(18.5f, metaProfile.firstDropSec, 0.01f)
        assertEquals(185.0f, metaProfile.outroStartSec, 0.01f)
        assertEquals(207.5f, metaProfile.endOfAudioSec, 0.01f)
        assertEquals(-9.4f, metaProfile.integratedDb, 0.01f)
    }

    @Test
    fun planManualSkipUsesExactSkipMomentStartOfNextTrackAndLiveGainWindow() {
        val sr = 8000
        val pcm = synthesizeDanceTrackPcm16(sr)
        val analyzerA = StreamingTrackAnalyzer(sr)
        analyzerA.feedPcm16(pcm)
        val profileA = analyzerA.finish("track-a")

        val analyzerB = StreamingTrackAnalyzer(sr)
        analyzerB.feedPcm16(pcm)
        val profileB = analyzerB.finish("track-b")

        val settings = DjMixSettings(
            engineVersion = DjEngineVersion.V2,
            v2Mode = DjV2Mode.Auto,
            autoScope = DjAutoScope.HighlightParty,
            autoAllowMidTrackOut = true,
            autoAllowMidTrackIn = true,
            autoGainMatch = true,
            mixOnManualSkip = true,
            manualSkipDurationSec = 4.5f,
        )

        val autoPlan = AutoDjPlanner.plan(profileA, profileB, settings)
        assertTrue(autoPlan.mixOutSec > 35f, "Expected auto plan mixOutSec > 35s, got ${autoPlan.mixOutSec}")

        // Skip in loud chorus/drop section (30s) vs quiet breakdown section (68s)
        val loudSkipPlan = AutoDjPlanner.planManualSkip(
            currentProfile = profileA,
            nextProfile = profileB,
            currentPosSec = 30f,
            settings = settings,
        )
        val quietSkipPlan = AutoDjPlanner.planManualSkip(
            currentProfile = profileA,
            nextProfile = profileB,
            currentPosSec = 68f,
            settings = settings,
        )

        assertEquals(30f, loudSkipPlan.mixOutSec, 0.001f)
        assertEquals(0f, loudSkipPlan.mixInSec, 0.001f)
        assertEquals(4.5f, loudSkipPlan.durationSec, 0.001f)
        assertEquals(4.5f, loudSkipPlan.resolvedSettings.durationSec, 0.001f)
        assertEquals(DjCuePointKind.Start, loudSkipPlan.mixInKind)
        assertTrue(abs(loudSkipPlan.mixOutSec - autoPlan.mixOutSec) > 5f)

        assertEquals(68f, quietSkipPlan.mixOutSec, 0.001f)
        assertEquals(0f, quietSkipPlan.mixInSec, 0.001f)
        assertEquals(4.5f, quietSkipPlan.durationSec, 0.001f)
        assertEquals(4.5f, quietSkipPlan.resolvedSettings.durationSec, 0.001f)

        // Gain trim reflects the live outgoing RMS at the skip moment (drop is louder than breakdown)
        assertTrue(
            loudSkipPlan.incomingGainTrim > quietSkipPlan.incomingGainTrim,
            "Expected loud section gain trim (${loudSkipPlan.incomingGainTrim}) > quiet section (${quietSkipPlan.incomingGainTrim})",
        )
    }
}
