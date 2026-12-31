package com.yawave.app.audio

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class DjCuePointKind {
    Start,
    IntroBeat,
    FirstDrop,
    PeakHook,
    Breakdown,
    PhraseEnd,
    Outro,
    CustomTime,
    CustomPercent,
}

@Immutable
data class AutoDjTransitionPlan(
    val currentTrackId: String,
    val nextTrackId: String,
    val currentProfile: TrackAudioProfile,
    val nextProfile: TrackAudioProfile,
    val mixOutSec: Float,
    val mixInSec: Float,
    val durationSec: Float,
    val resolvedSettings: DjMixSettings,
    val incomingGainTrim: Float,
    val outgoingBpm: Float?,
    val incomingBpm: Float?,
    val bpmDeltaPct: Float,
    val beatCount: Int,
    val mixOutKind: DjCuePointKind,
    val mixInKind: DjCuePointKind,
    val vocalClashScore: Float,
    val overallScore: Float,
    val fullTrackAnalyzed: Boolean,
    val outgoingKey: String? = null,
    val incomingKey: String? = null,
    val harmonicScore: Float? = null,
    val aiAnalyzed: Boolean = false,
)

data class ManualCuePoints(
    val mixOutSec: Float,
    val mixInSec: Float,
    val durationSec: Float,
    val mixOutKind: DjCuePointKind,
    val mixInKind: DjCuePointKind,
)

/**
 * Pure Kotlin planner for DJ Mix V2:
 * - [plan] performs multi-factor structural, vocal anti-clash, energy, and bar-grid scoring
 *   across the full track (or configured Auto scope) and synthesizes a complete transition plan.
 * - [resolveManualCuePoints] resolves all 4 [DjMixOutMode]s and 4 [DjMixInMode]s without
 *   artificial 20 s / 25% caps.
 */
object AutoDjPlanner {

    private data class CueCandidate(
        val timeSec: Float,
        val kind: DjCuePointKind,
    )

    /** Single source of truth for Auto DJ mix-out window percentages. */
    fun scopeOutWindowPct(settings: DjMixSettings): Pair<Float, Float> {
        val s = settings.sanitized()
        return when (s.autoScope) {
            DjAutoScope.FullTrack -> 0.72f to 0.94f
            DjAutoScope.ClubSet -> 0.50f to 0.88f
            DjAutoScope.HighlightParty -> 0.30f to 0.68f
            DjAutoScope.CustomWindow -> s.autoMixOutMinPct to s.autoMixOutMaxPct
        }
    }

    /** Single source of truth for Auto DJ mix-in window percentages. */
    fun scopeInWindowPct(settings: DjMixSettings): Pair<Float, Float> {
        val s = settings.sanitized()
        return when (s.autoScope) {
            DjAutoScope.FullTrack -> 0.00f to 0.18f
            DjAutoScope.ClubSet -> 0.00f to 0.35f
            DjAutoScope.HighlightParty -> 0.08f to 0.50f
            DjAutoScope.CustomWindow -> s.autoMixInMinPct to s.autoMixInMaxPct
        }
    }

    fun plan(
        currentProfile: TrackAudioProfile,
        nextProfile: TrackAudioProfile,
        settings: DjMixSettings,
    ): AutoDjTransitionPlan {
        val s = settings.sanitized()
        val durA = currentProfile.durationSec.takeIf { it.isFinite() && it > 0f }?.coerceAtLeast(1f) ?: 180f
        val durB = nextProfile.durationSec.takeIf { it.isFinite() && it > 0f }?.coerceAtLeast(1f) ?: 180f
        val effectiveEndA = currentProfile.endOfAudioSec.takeIf { it.isFinite() && it > 1f }
            ?.coerceIn(1f, durA) ?: durA

        val outBpm = currentProfile.bpm?.takeIf { it.isFinite() && it > 20f && currentProfile.bpmConfidence >= 0.25f }
        val inBpm = nextProfile.bpm?.takeIf { it.isFinite() && it > 20f && nextProfile.bpmConfidence >= 0.25f }
        val refBpm = outBpm ?: inBpm

        // 1. Beat-quantized duration (8 / 16 / 32 beats within 4..28s, capped by track lengths)
        val targetDur = when (s.autoIntensity) {
            DjAutoIntensity.Smooth -> 20f
            DjAutoIntensity.Balanced -> 14f
            DjAutoIntensity.Club -> 10f
            DjAutoIntensity.Wild -> 6f
        }
        val maxAllowedDur = min(durA * 0.30f, durB * 0.35f).coerceAtLeast(2f)
        val minAllowedDur = min(4f, maxAllowedDur)
        val maxCapDur = min(28f, maxAllowedDur)

        val (rawDur, beatCount) = if (refBpm != null) {
            val beatSec = 60f / refBpm
            val beatChoices = listOf(8, 16, 32)
            val validChoices = beatChoices.filter { beats ->
                val d = beats * beatSec
                d in minAllowedDur..maxCapDur
            }
            val chosenBeats = (if (validChoices.isNotEmpty()) validChoices else beatChoices)
                .minByOrNull { beats -> abs(beats * beatSec - targetDur) }
                ?: 16
            (chosenBeats * beatSec) to chosenBeats
        } else {
            targetDur to 16
        }
        val durationSec = rawDur.coerceIn(minAllowedDur, maxCapDur)

        // 2. Scope + mid-track flags + hard safety clamps
        val (scopeOutMinPct, scopeOutMaxPct) = scopeOutWindowPct(s)
        val (scopeInMinPct, scopeInMaxPct) = scopeInWindowPct(s)

        val maxSafeOut = (effectiveEndA - durationSec - 0.25f).coerceAtLeast(0f)
        val minSafeOut = min(min(12f, durA * 0.18f), maxSafeOut)

        val outMinPctEffective = if (s.autoAllowMidTrackOut) {
            scopeOutMinPct
        } else {
            max(scopeOutMinPct, 0.72f)
        }
        val outMaxPctEffective = if (s.autoAllowMidTrackOut) {
            scopeOutMaxPct
        } else {
            max(scopeOutMaxPct, outMinPctEffective + 0.12f).coerceAtMost(0.96f)
        }

        val outMinSec = (durA * outMinPctEffective).coerceIn(minSafeOut, maxSafeOut)
        val outMaxSec = (durA * outMaxPctEffective).coerceIn(outMinSec, maxSafeOut)

        val maxSafeIn = (durB - durationSec - 8f).coerceAtLeast(0f)
        val inMinSec: Float
        val inMaxSec: Float
        if (s.autoAllowMidTrackIn) {
            inMinSec = (durB * scopeInMinPct).coerceIn(0f, maxSafeIn)
            inMaxSec = (durB * scopeInMaxPct).coerceIn(inMinSec, maxSafeIn)
        } else {
            inMinSec = 0f
            val introCap = min(durB * 0.20f, nextProfile.firstDropSec.coerceAtLeast(durB * 0.10f))
            inMaxSec = introCap.coerceIn(0f, maxSafeIn)
        }

        // 3. Generate structural + bar-grid candidates
        val outCandidates = buildOutgoingCandidates(currentProfile, outMinSec, outMaxSec, durationSec)
        val inCandidates = buildIncomingCandidates(nextProfile, inMinSec, inMaxSec, durationSec)

        // 4. Score all (out, in) pairs
        var bestOut = outCandidates.first()
        var bestIn = inCandidates.first()
        var bestScore = -1f
        var bestVocalClash = 0f

        for (outCand in outCandidates) {
            for (inCand in inCandidates) {
                val structScore = structuralAffinity(outCand.kind, inCand.kind, s.autoScope, s.autoIntensity)
                val vocalClash = computeVocalClash(
                    currentProfile = currentProfile,
                    nextProfile = nextProfile,
                    mixOutSec = outCand.timeSec,
                    mixInSec = inCand.timeSec,
                    durationSec = durationSec,
                )
                val energyScore = computeEnergyCompatibility(
                    currentProfile = currentProfile,
                    nextProfile = nextProfile,
                    mixOutSec = outCand.timeSec,
                    mixInSec = inCand.timeSec,
                    durationSec = durationSec,
                )
                val gridScore = computeGridAlignment(
                    currentProfile = currentProfile,
                    nextProfile = nextProfile,
                    mixOutSec = outCand.timeSec,
                    mixInSec = inCand.timeSec,
                    durationSec = durationSec,
                )

                val total = 0.30f * structScore +
                    0.30f * (1f - vocalClash) +
                    0.25f * energyScore +
                    0.15f * gridScore

                if (total > bestScore) {
                    bestScore = total
                    bestOut = outCand
                    bestIn = inCand
                    bestVocalClash = vocalClash
                }
            }
        }

        // 5. Window RMS gain match (0.5f..2.0f)
        val outRms = currentProfile.windowRms(bestOut.timeSec, bestOut.timeSec + durationSec)
        val inRms = nextProfile.windowRms(bestIn.timeSec, bestIn.timeSec + durationSec)
        val incomingGainTrim = if (s.autoGainMatch && outRms > 1e-4f && inRms > 1e-4f) {
            (outRms / inRms).coerceIn(0.5f, 2.0f)
        } else {
            1f
        }

        // 6. BPM delta (octave-normalized) + Camelot harmonic compatibility
        val bpmDeltaPct = computeOctaveNormalizedDeltaPct(outBpm, inBpm)
        val harmonicScore = com.yawave.app.ai.dj.CamelotWheel.compatibilityScore(
            currentProfile.camelotKey,
            nextProfile.camelotKey,
        )
        val finalOverallScore = if (harmonicScore != null) {
            (bestScore * 0.85f + harmonicScore * 0.15f).coerceIn(0f, 1f)
        } else {
            bestScore.coerceIn(0f, 1f)
        }

        // 7. Synthesize complete resolved DjMixSettings
        val resolvedSettings = synthesizeSettings(
            base = s,
            durationSec = durationSec,
            outKind = bestOut.kind,
            inKind = bestIn.kind,
            vocalClash = bestVocalClash,
            bpmDeltaPct = bpmDeltaPct,
            hasBothBpms = outBpm != null && inBpm != null,
        )

        return AutoDjTransitionPlan(
            currentTrackId = currentProfile.trackId,
            nextTrackId = nextProfile.trackId,
            currentProfile = currentProfile,
            nextProfile = nextProfile,
            mixOutSec = bestOut.timeSec,
            mixInSec = bestIn.timeSec,
            durationSec = durationSec,
            resolvedSettings = resolvedSettings,
            incomingGainTrim = incomingGainTrim,
            outgoingBpm = outBpm,
            incomingBpm = inBpm,
            bpmDeltaPct = bpmDeltaPct,
            beatCount = beatCount,
            mixOutKind = bestOut.kind,
            mixInKind = bestIn.kind,
            vocalClashScore = bestVocalClash.coerceIn(0f, 1f),
            overallScore = finalOverallScore,
            fullTrackAnalyzed = currentProfile.isFullAnalysis && nextProfile.isFullAnalysis,
            outgoingKey = currentProfile.camelotKey,
            incomingKey = nextProfile.camelotKey,
            harmonicScore = harmonicScore,
            aiAnalyzed = currentProfile.aiAnalyzed || nextProfile.aiAnalyzed,
        )
    }

    fun planManualSkip(
        currentProfile: TrackAudioProfile,
        nextProfile: TrackAudioProfile,
        currentPosSec: Float,
        settings: DjMixSettings,
    ): AutoDjTransitionPlan {
        val s = settings.sanitized()
        val durA = currentProfile.durationSec.takeIf { it.isFinite() && it > 0f }?.coerceAtLeast(1f) ?: 180f
        val durB = nextProfile.durationSec.takeIf { it.isFinite() && it > 0f }?.coerceAtLeast(1f) ?: 180f
        val fadeSec = if (durB < 8f) {
            min(s.manualSkipDurationSec, (durB * 0.85f).coerceAtLeast(1f))
        } else {
            s.manualSkipDurationSec
        }
        val mixOutSec = (if (currentPosSec.isFinite()) currentPosSec else 0f).coerceIn(0f, durA)
        val mixInSec = 0f

        val outBpm = currentProfile.bpm?.takeIf { it.isFinite() && it > 20f && currentProfile.bpmConfidence >= 0.25f }
        val inBpm = nextProfile.bpm?.takeIf { it.isFinite() && it > 20f && nextProfile.bpmConfidence >= 0.25f }
        val refBpm = outBpm ?: inBpm
        val bpmDeltaPct = computeOctaveNormalizedDeltaPct(outBpm, inBpm)
        val beatCount = if (refBpm != null) {
            (fadeSec / (60f / refBpm)).roundToInt().coerceAtLeast(1)
        } else {
            8
        }

        val vocalClash = computeVocalClash(
            currentProfile = currentProfile,
            nextProfile = nextProfile,
            mixOutSec = mixOutSec,
            mixInSec = mixInSec,
            durationSec = fadeSec,
        )

        val outRms = currentProfile.windowRms(mixOutSec, min(durA, mixOutSec + fadeSec))
        val inRms = nextProfile.windowRms(0f, min(durB, fadeSec))
        val incomingGainTrim = if (s.autoGainMatch && outRms > 1e-4f && inRms > 1e-4f) {
            (outRms / inRms).coerceIn(0.5f, 2.0f)
        } else {
            1f
        }

        val resolvedSettings = if (s.v2Mode == DjV2Mode.Auto) {
            synthesizeSettings(
                base = s,
                durationSec = fadeSec,
                outKind = DjCuePointKind.CustomTime,
                inKind = DjCuePointKind.Start,
                vocalClash = vocalClash,
                bpmDeltaPct = bpmDeltaPct,
                hasBothBpms = outBpm != null && inBpm != null,
            ).copy(durationSec = fadeSec)
        } else {
            s.copy(
                engineVersion = DjEngineVersion.V2,
                durationSec = fadeSec,
            )
        }

        return AutoDjTransitionPlan(
            currentTrackId = currentProfile.trackId,
            nextTrackId = nextProfile.trackId,
            currentProfile = currentProfile,
            nextProfile = nextProfile,
            mixOutSec = mixOutSec,
            mixInSec = mixInSec,
            durationSec = fadeSec,
            resolvedSettings = resolvedSettings,
            incomingGainTrim = incomingGainTrim,
            outgoingBpm = outBpm,
            incomingBpm = inBpm,
            bpmDeltaPct = bpmDeltaPct,
            beatCount = beatCount,
            mixOutKind = DjCuePointKind.CustomTime,
            mixInKind = DjCuePointKind.Start,
            vocalClashScore = vocalClash.coerceIn(0f, 1f),
            overallScore = 1f,
            fullTrackAnalyzed = currentProfile.isFullAnalysis && nextProfile.isFullAnalysis,
            outgoingKey = currentProfile.camelotKey,
            incomingKey = nextProfile.camelotKey,
            harmonicScore = com.yawave.app.ai.dj.CamelotWheel.compatibilityScore(
                currentProfile.camelotKey,
                nextProfile.camelotKey,
            ),
            aiAnalyzed = currentProfile.aiAnalyzed || nextProfile.aiAnalyzed,
        )
    }

    fun resolveManualCuePoints(
        currentDurSec: Float,
        nextDurSec: Float,
        currentProfile: TrackAudioProfile?,
        nextProfile: TrackAudioProfile?,
        settings: DjMixSettings,
    ): ManualCuePoints {
        val s = settings.sanitized()
        val curDur = (if (currentDurSec.isFinite() && currentDurSec > 0f) currentDurSec else (currentProfile?.durationSec ?: 180f))
            .coerceAtLeast(1f)
        val nxtDur = (if (nextDurSec.isFinite() && nextDurSec > 0f) nextDurSec else (nextProfile?.durationSec ?: 180f))
            .coerceAtLeast(1f)

        val maxDur = min(curDur * 0.85f, nxtDur * 0.85f).coerceAtLeast(1f)
        val dur = s.durationSec.coerceIn(min(1f, maxDur), maxDur)
        val maxOut = (curDur - dur).coerceAtLeast(0f)
        val maxIn = (nxtDur - dur - 1f).coerceAtLeast(0f)

        val (rawOut, outKind) = when (s.mixOutMode) {
            DjMixOutMode.FromEnd -> {
                val endAnchor = currentProfile?.let {
                    if (s.smartOutroTrim) it.endOfAudioSec.coerceIn(1f, curDur) else curDur
                } ?: curDur
                (endAnchor - dur - s.earlyOutroOffsetSec) to DjCuePointKind.Outro
            }
            DjMixOutMode.Percent -> {
                (curDur * s.mixOutPercent) to DjCuePointKind.CustomPercent
            }
            DjMixOutMode.Timestamp -> {
                s.mixOutTimestampSec to DjCuePointKind.CustomTime
            }
            DjMixOutMode.SmartPhrase -> {
                resolveSmartOutCue(curDur, dur, currentProfile, s.mixOutPhraseZone, s.beatQuantizeSwap)
            }
        }
        val minOut = min(12f, curDur * 0.25f).coerceAtMost(maxOut)
        val mixOutSec = rawOut.coerceIn(minOut, maxOut)

        val (rawIn, inKind) = when (s.mixInMode) {
            DjMixInMode.FromStart -> {
                s.cueInSkipSec to DjCuePointKind.Start
            }
            DjMixInMode.Percent -> {
                (nxtDur * s.mixInPercent) to DjCuePointKind.CustomPercent
            }
            DjMixInMode.Timestamp -> {
                s.mixInTimestampSec to DjCuePointKind.CustomTime
            }
            DjMixInMode.SmartPhrase -> {
                resolveSmartInCue(nxtDur, nextProfile, s.mixInPhraseTarget, s.beatQuantizeSwap)
            }
        }
        val mixInSec = rawIn.coerceIn(0f, maxIn)

        return ManualCuePoints(
            mixOutSec = mixOutSec,
            mixInSec = mixInSec,
            durationSec = dur,
            mixOutKind = outKind,
            mixInKind = inKind,
        )
    }

    private fun resolveSmartOutCue(
        curDur: Float,
        dur: Float,
        profile: TrackAudioProfile?,
        zone: DjPhraseZone,
        beatQuantize: Boolean,
    ): Pair<Float, DjCuePointKind> {
        val maxOut = (curDur - dur).coerceAtLeast(0f)
        if (profile == null) {
            val fallbackFrac = when (zone) {
                DjPhraseZone.Early -> 0.30f
                DjPhraseZone.Mid -> 0.55f
                DjPhraseZone.Late -> 0.78f
                DjPhraseZone.Outro -> 0.85f
            }
            val kind = if (zone == DjPhraseZone.Outro) DjCuePointKind.Outro else DjCuePointKind.PhraseEnd
            return (curDur * fallbackFrac).coerceIn(0f, maxOut) to kind
        }

        val (targetSec, kind) = when (zone) {
            DjPhraseZone.Early -> {
                val target = curDur * 0.30f
                val cue = pickClosestCue(profile.phraseCuesSec, target, minSec = curDur * 0.15f, maxSec = curDur * 0.45f)
                (cue ?: target) to DjCuePointKind.PhraseEnd
            }
            DjPhraseZone.Mid -> {
                val target = curDur * 0.55f
                val bd = pickClosestCue(profile.breakdownPointsSec, target, minSec = curDur * 0.35f, maxSec = curDur * 0.72f)
                if (bd != null) {
                    bd to DjCuePointKind.Breakdown
                } else {
                    val cue = pickClosestCue(profile.phraseCuesSec, target, minSec = curDur * 0.35f, maxSec = curDur * 0.72f)
                    (cue ?: target) to DjCuePointKind.PhraseEnd
                }
            }
            DjPhraseZone.Late -> {
                val target = curDur * 0.78f
                val cue = pickClosestCue(profile.phraseCuesSec, target, minSec = curDur * 0.62f, maxSec = maxOut)
                (cue ?: target) to DjCuePointKind.PhraseEnd
            }
            DjPhraseZone.Outro -> {
                val outroAnchor = profile.outroStartSec.coerceIn(0f, maxOut)
                outroAnchor to DjCuePointKind.Outro
            }
        }
        val snapped = if (beatQuantize) profile.snapToBar(targetSec, 0f, maxOut) else targetSec.coerceIn(0f, maxOut)
        return snapped to kind
    }

    private fun resolveSmartInCue(
        nxtDur: Float,
        profile: TrackAudioProfile?,
        target: DjInPhraseTarget,
        beatQuantize: Boolean,
    ): Pair<Float, DjCuePointKind> {
        if (profile == null) {
            return when (target) {
                DjInPhraseTarget.FirstBeat -> 0f to DjCuePointKind.IntroBeat
                DjInPhraseTarget.FirstDrop -> (nxtDur * 0.18f) to DjCuePointKind.FirstDrop
                DjInPhraseTarget.PeakHook -> (nxtDur * 0.45f) to DjCuePointKind.PeakHook
            }
        }
        val (raw, kind) = when (target) {
            DjInPhraseTarget.FirstBeat -> profile.firstBeatSec to DjCuePointKind.IntroBeat
            DjInPhraseTarget.FirstDrop -> profile.firstDropSec to DjCuePointKind.FirstDrop
            DjInPhraseTarget.PeakHook -> profile.peakHookSec to DjCuePointKind.PeakHook
        }
        val snapped = if (beatQuantize) profile.snapToBar(raw, 0f, nxtDur) else raw.coerceIn(0f, nxtDur)
        return snapped to kind
    }

    private fun pickClosestCue(
        cues: List<Float>,
        target: Float,
        minSec: Float,
        maxSec: Float,
    ): Float? = cues
        .filter { it.isFinite() && it in minSec..maxSec }
        .minByOrNull { abs(it - target) }

    private fun buildOutgoingCandidates(
        profile: TrackAudioProfile,
        minSec: Float,
        maxSec: Float,
        durationSec: Float,
    ): List<CueCandidate> {
        val list = mutableListOf<CueCandidate>()
        fun add(rawTime: Float, kind: DjCuePointKind, requireInWindow: Boolean = true) {
            if (!rawTime.isFinite()) return
            if (requireInWindow && (rawTime < minSec - 2f || rawTime > maxSec + 2f)) return
            val clamped = rawTime.coerceIn(minSec, maxSec)
            val snapped = profile.snapToBar(clamped, minSec, maxSec)
            if (list.none { abs(it.timeSec - snapped) < 1.0f }) {
                list += CueCandidate(snapped, kind)
            }
        }

        add(profile.outroStartSec, DjCuePointKind.Outro)
        add(profile.outroStartSec - durationSec * 0.5f, DjCuePointKind.Outro)
        for (bd in profile.breakdownPointsSec) {
            add(bd, DjCuePointKind.Breakdown)
        }
        for (cue in profile.phraseCuesSec) {
            val kind = if (abs(cue - profile.outroStartSec) <= 4f) DjCuePointKind.Outro else DjCuePointKind.PhraseEnd
            add(cue, kind)
        }
        add(profile.peakHookSec + durationSec * 0.25f, DjCuePointKind.PeakHook)

        val steps = 9
        for (i in 0 until steps) {
            val frac = i.toFloat() / (steps - 1).toFloat()
            val t = minSec + (maxSec - minSec) * frac
            val kind = if (abs(t - profile.outroStartSec) <= 6f) DjCuePointKind.Outro else DjCuePointKind.PhraseEnd
            add(t, kind, requireInWindow = false)
        }
        if (list.isEmpty()) {
            list += CueCandidate(minSec, DjCuePointKind.Outro)
        }
        return list
    }

    private fun buildIncomingCandidates(
        profile: TrackAudioProfile,
        minSec: Float,
        maxSec: Float,
        durationSec: Float,
    ): List<CueCandidate> {
        val list = mutableListOf<CueCandidate>()
        fun add(rawTime: Float, kind: DjCuePointKind, requireInWindow: Boolean = true) {
            if (!rawTime.isFinite()) return
            if (requireInWindow && (rawTime < minSec - 2f || rawTime > maxSec + 2f)) return
            val clamped = rawTime.coerceIn(minSec, maxSec)
            val snapped = if (rawTime == 0f && minSec == 0f) 0f else profile.snapToBar(clamped, minSec, maxSec)
            if (list.none { abs(it.timeSec - snapped) < 1.0f }) {
                list += CueCandidate(snapped, kind)
            }
        }

        if (minSec <= 0.5f) {
            add(0f, DjCuePointKind.Start, requireInWindow = false)
        }
        add(profile.firstBeatSec, DjCuePointKind.IntroBeat)
        add((profile.firstDropSec - durationSec).coerceAtLeast(0f), DjCuePointKind.FirstDrop)
        add(profile.firstDropSec, DjCuePointKind.FirstDrop)
        add(profile.peakHookSec, DjCuePointKind.PeakHook)
        for (bd in profile.breakdownPointsSec) {
            add(bd, DjCuePointKind.Breakdown)
        }
        for (cue in profile.phraseCuesSec) {
            add(cue, DjCuePointKind.PhraseEnd)
        }

        val steps = 7
        for (i in 0 until steps) {
            val frac = i.toFloat() / (steps - 1).toFloat()
            val t = minSec + (maxSec - minSec) * frac
            val kind = when {
                t <= 1f -> DjCuePointKind.Start
                abs(t - profile.firstDropSec) <= 5f -> DjCuePointKind.FirstDrop
                abs(t - profile.peakHookSec) <= 6f -> DjCuePointKind.PeakHook
                else -> DjCuePointKind.IntroBeat
            }
            add(t, kind, requireInWindow = false)
        }
        if (list.isEmpty()) {
            list += CueCandidate(minSec, DjCuePointKind.Start)
        }
        return list
    }

    private fun structuralAffinity(
        outKind: DjCuePointKind,
        inKind: DjCuePointKind,
        scope: DjAutoScope,
        intensity: DjAutoIntensity,
    ): Float {
        var score = when (outKind) {
            DjCuePointKind.Outro -> when (inKind) {
                DjCuePointKind.IntroBeat, DjCuePointKind.Start -> 0.94f
                DjCuePointKind.FirstDrop -> 0.90f
                DjCuePointKind.PhraseEnd -> 0.80f
                DjCuePointKind.PeakHook -> 0.72f
                else -> 0.68f
            }
            DjCuePointKind.Breakdown -> when (inKind) {
                DjCuePointKind.FirstDrop -> 0.96f
                DjCuePointKind.IntroBeat -> 0.88f
                DjCuePointKind.PeakHook -> 0.86f
                else -> 0.72f
            }
            DjCuePointKind.PhraseEnd -> when (inKind) {
                DjCuePointKind.FirstDrop -> 0.90f
                DjCuePointKind.IntroBeat -> 0.84f
                DjCuePointKind.PhraseEnd -> 0.80f
                DjCuePointKind.PeakHook -> 0.76f
                else -> 0.68f
            }
            DjCuePointKind.PeakHook -> when (inKind) {
                DjCuePointKind.PeakHook, DjCuePointKind.FirstDrop -> 0.86f
                DjCuePointKind.IntroBeat -> 0.68f
                else -> 0.62f
            }
            else -> 0.65f
        }

        if (scope == DjAutoScope.HighlightParty && (inKind == DjCuePointKind.PeakHook || inKind == DjCuePointKind.FirstDrop)) {
            score += 0.06f
        }
        if (intensity == DjAutoIntensity.Smooth && outKind == DjCuePointKind.Outro && inKind == DjCuePointKind.IntroBeat) {
            score += 0.04f
        }
        return score.coerceIn(0f, 1f)
    }

    private fun computeVocalClash(
        currentProfile: TrackAudioProfile,
        nextProfile: TrackAudioProfile,
        mixOutSec: Float,
        mixInSec: Float,
        durationSec: Float,
    ): Float {
        val steps = 8
        var weightedSum = 0f
        var weightTotal = 0f
        for (i in 0 until steps) {
            val u = (i + 0.5f) / steps.toFloat()
            val w = sin(u * PI.toFloat()).coerceAtLeast(0.15f)
            val vA = currentProfile.sampleCurve(currentProfile.vocalCurve, mixOutSec + u * durationSec)
            val vB = nextProfile.sampleCurve(nextProfile.vocalCurve, mixInSec + u * durationSec)
            weightedSum += w * (vA * vB)
            weightTotal += w
        }
        return if (weightTotal > 0f) (weightedSum / weightTotal).coerceIn(0f, 1f) else 0f
    }

    private fun computeEnergyCompatibility(
        currentProfile: TrackAudioProfile,
        nextProfile: TrackAudioProfile,
        mixOutSec: Float,
        mixInSec: Float,
        durationSec: Float,
    ): Float {
        val eAStart = currentProfile.meanCurve(currentProfile.energyCurve, mixOutSec, mixOutSec + durationSec * 0.4f)
        val eAEnd = currentProfile.meanCurve(currentProfile.energyCurve, mixOutSec + durationSec * 0.6f, mixOutSec + durationSec)
        val eBStart = nextProfile.meanCurve(nextProfile.energyCurve, mixInSec, mixInSec + durationSec * 0.4f)
        val eBEnd = nextProfile.meanCurve(nextProfile.energyCurve, mixInSec + durationSec * 0.6f, mixInSec + durationSec)

        val continuity = (1f - abs(eAStart - eBEnd)).coerceIn(0f, 1f)
        val buildBonus = if (eBEnd >= eAEnd * 0.85f) 0.15f else 0f
        val silencePenalty = if (min(eAStart, eBEnd) < 0.12f) 0.25f else 0f
        val mudPenalty = if (eAEnd > 0.8f && eBStart > 0.8f) 0.08f else 0f
        return (continuity * 0.85f + buildBonus - silencePenalty - mudPenalty).coerceIn(0f, 1f)
    }

    private fun computeGridAlignment(
        currentProfile: TrackAudioProfile,
        nextProfile: TrackAudioProfile,
        mixOutSec: Float,
        mixInSec: Float,
        durationSec: Float,
    ): Float {
        val scoreA = singleBarAlignmentScore(currentProfile, mixOutSec)
        val scoreB = singleBarAlignmentScore(nextProfile, mixInSec)
        val dropHitBonus = if (abs((mixInSec + durationSec) - nextProfile.firstDropSec) <= 1.5f) 0.20f else 0f
        return (0.45f * scoreA + 0.45f * scoreB + dropHitBonus).coerceIn(0f, 1f)
    }

    private fun singleBarAlignmentScore(profile: TrackAudioProfile, t: Float): Float {
        val beat = profile.beatPeriodSec?.takeIf { it.isFinite() && it > 0.1f } ?: return 0.5f
        if (profile.bpmConfidence < 0.25f) return 0.5f
        val bar = beat * 4f
        val anchor = if (profile.firstBeatSec.isFinite() && profile.firstBeatSec >= 0f) profile.firstBeatSec else 0f
        val offset = abs((t - anchor) - ((t - anchor) / bar).roundToInt() * bar)
        return (1f - (offset / (bar * 0.5f))).coerceIn(0f, 1f)
    }

    private fun computeOctaveNormalizedDeltaPct(outgoingBpm: Float?, incomingBpm: Float?): Float {
        if (outgoingBpm == null || incomingBpm == null || outgoingBpm <= 20f || incomingBpm <= 20f) {
            return 0f
        }
        var target = outgoingBpm
        while (target < incomingBpm * 0.7071f) target *= 2f
        while (target > incomingBpm * 1.4142f) target *= 0.5f
        return ((abs(target - incomingBpm) / incomingBpm) * 100f).coerceIn(0f, 100f)
    }

    private fun synthesizeSettings(
        base: DjMixSettings,
        durationSec: Float,
        outKind: DjCuePointKind,
        inKind: DjCuePointKind,
        vocalClash: Float,
        bpmDeltaPct: Float,
        hasBothBpms: Boolean,
    ): DjMixSettings {
        val style = when {
            base.autoAllowVinylBrake && base.autoIntensity == DjAutoIntensity.Wild && bpmDeltaPct > 12f ->
                DjTransitionStyle.VinylBrake
            vocalClash > 0.40f ->
                DjTransitionStyle.VocalDuck
            inKind == DjCuePointKind.FirstDrop &&
                (base.autoIntensity == DjAutoIntensity.Club || base.autoIntensity == DjAutoIntensity.Wild) ->
                DjTransitionStyle.DropSlam
            base.autoIntensity == DjAutoIntensity.Smooth ->
                if (base.autoAllowColorFx) DjTransitionStyle.EchoWash else DjTransitionStyle.BassSwap
            base.autoIntensity == DjAutoIntensity.Balanced ->
                DjTransitionStyle.HybridClub
            bpmDeltaPct <= 5f ->
                DjTransitionStyle.BassSwap
            base.autoAllowColorFx ->
                DjTransitionStyle.FilterSweep
            else ->
                DjTransitionStyle.HybridClub
        }

        val volumeCurve = when (base.autoIntensity) {
            DjAutoIntensity.Smooth -> DjVolumeCurve.SCurve
            DjAutoIntensity.Balanced -> DjVolumeCurve.EqualPower
            DjAutoIntensity.Club -> DjVolumeCurve.ClubLog
            DjAutoIntensity.Wild -> DjVolumeCurve.Exponential
        }

        val (filterType, filterDepth, filterQ) = if (!base.autoAllowColorFx) {
            Triple(DjColorFilterType.Off, 0f, 1.0f)
        } else {
            when (style) {
                DjTransitionStyle.FilterSweep -> Triple(DjColorFilterType.DualOpposing, 0.75f, 1.8f)
                DjTransitionStyle.EchoWash -> Triple(DjColorFilterType.LpfOut, 0.45f, 1.0f)
                DjTransitionStyle.DropSlam -> Triple(DjColorFilterType.DualOpposing, 0.70f, 1.7f)
                DjTransitionStyle.VinylBrake -> Triple(DjColorFilterType.LpfOut, 0.55f, 1.2f)
                DjTransitionStyle.VocalDuck -> Triple(DjColorFilterType.Off, 0f, 1.0f)
                DjTransitionStyle.BassSwap -> Triple(DjColorFilterType.HpfOut, 0.45f, 1.2f)
                DjTransitionStyle.HybridClub -> Triple(DjColorFilterType.HpfOut, 0.65f, 1.4f)
            }
        }

        val tempoSyncMode = if (!base.autoAllowTempoSync || !hasBothBpms) {
            DjTempoSyncMode.Off
        } else if (bpmDeltaPct <= base.maxPitchShiftPct) {
            if (base.autoIntensity == DjAutoIntensity.Club || base.autoIntensity == DjAutoIntensity.Wild) {
                DjTempoSyncMode.LockRange
            } else {
                DjTempoSyncMode.RampBack
            }
        } else if (bpmDeltaPct <= 10f) {
            DjTempoSyncMode.RampBack
        } else {
            DjTempoSyncMode.Off
        }

        val echoEnabled = style == DjTransitionStyle.EchoWash ||
            (base.autoIntensity == DjAutoIntensity.Smooth && base.autoAllowColorFx)

        val limiterMode = if (base.autoIntensity == DjAutoIntensity.Club || base.autoIntensity == DjAutoIntensity.Wild) {
            DjLimiterMode.ClubHard
        } else {
            DjLimiterMode.SoftTanh
        }

        val bassSwapPoint = if (inKind == DjCuePointKind.FirstDrop || outKind == DjCuePointKind.Breakdown) {
            0.55f
        } else {
            0.50f
        }

        return base.copy(
            engineVersion = DjEngineVersion.V2,
            durationSec = durationSec,
            transitionStyle = style,
            volumeCurve = volumeCurve,
            overlapRatio = if (base.autoIntensity == DjAutoIntensity.Smooth) 1.0f else 0.85f,
            bassSwapPoint = bassSwapPoint,
            bassSwapWidth = if (style == DjTransitionStyle.DropSlam) 0.08f else 0.14f,
            bassKillDb = if (base.autoIntensity == DjAutoIntensity.Smooth) -36f else -54f,
            midDuckDepth = if (style == DjTransitionStyle.VocalDuck) 0.50f else 0.25f,
            filterType = filterType,
            filterSweepDepth = filterDepth,
            filterResonanceQ = filterQ,
            echoTailEnabled = echoEnabled,
            tempoSyncMode = tempoSyncMode,
            limiterMode = limiterMode,
        ).sanitized()
    }
}
