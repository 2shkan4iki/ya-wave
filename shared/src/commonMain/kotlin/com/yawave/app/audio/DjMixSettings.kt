package com.yawave.app.audio

import kotlinx.serialization.Serializable

@Serializable
enum class DjEngineVersion {
    V1,
    V2,
}

@Serializable
enum class DjPreset {
    Club,
    DnB,
    Chill,
    Radio,
    Vinyl,
    Mashup,
    Custom,
}

@Serializable
enum class DjTransitionStyle {
    BassSwap,
    FilterSweep,
    HybridClub,
    DropSlam,
    EchoWash,
    VinylBrake,
    VocalDuck,
}

@Serializable
enum class DjVolumeCurve {
    EqualPower,
    Linear,
    Exponential,
    SCurve,
    ClubLog,
}

@Serializable
enum class DjColorFilterType {
    Off,
    HpfOut,
    LpfOut,
    DualOpposing,
    BandpassWash,
}

@Serializable
enum class DjTempoSyncMode {
    Off,
    RampBack,
    LockRange,
}

@Serializable
enum class DjLimiterMode {
    Off,
    SoftTanh,
    ClubHard,
}

@Serializable
enum class DjV2Mode {
    Auto,
    Manual,
}

@Serializable
enum class DjAutoScope {
    FullTrack,
    ClubSet,
    HighlightParty,
    CustomWindow,
}

@Serializable
enum class DjAutoIntensity {
    Smooth,
    Balanced,
    Club,
    Wild,
}

@Serializable
enum class DjMixOutMode {
    FromEnd,
    Percent,
    Timestamp,
    SmartPhrase,
}

@Serializable
enum class DjMixInMode {
    FromStart,
    Percent,
    Timestamp,
    SmartPhrase,
}

@Serializable
enum class DjPhraseZone {
    Early,
    Mid,
    Late,
    Outro,
}

@Serializable
enum class DjInPhraseTarget {
    FirstBeat,
    FirstDrop,
    PeakHook,
}

/**
 * Full configuration for the DJ Mix engine (V1 legacy crossover & V2 Pro DJ Studio).
 */
@Serializable
data class DjMixSettings(
    val engineVersion: DjEngineVersion = DjEngineVersion.V1,
    val preset: DjPreset = DjPreset.Club,
    // Timing & Cueing
    val durationSec: Float = 14f,
    val earlyOutroOffsetSec: Float = 2f,
    val cueInSkipSec: Float = 0f,
    val minTrackLengthSec: Int = 45,
    val smartOutroTrim: Boolean = true,
    val mixOnManualSkip: Boolean = false,
    val manualSkipDurationSec: Float = 3.5f,
    // Style & Volume Curves
    val transitionStyle: DjTransitionStyle = DjTransitionStyle.HybridClub,
    val volumeCurve: DjVolumeCurve = DjVolumeCurve.EqualPower,
    val curveTension: Float = 0f,
    val overlapRatio: Float = 0.85f,
    // 3-Band Isolator & Crossover
    val lowCrossHz: Int = 250,
    val highCrossHz: Int = 3200,
    val bassSwapPoint: Float = 0.50f,
    val bassSwapWidth: Float = 0.14f,
    val bassKillDb: Float = -48f,
    val midDuckDepth: Float = 0.25f,
    val highBlend: Float = 0.85f,
    val filterOrder24Db: Boolean = true,
    // Color FX & Tail
    val filterType: DjColorFilterType = DjColorFilterType.HpfOut,
    val filterResonanceQ: Float = 1.4f,
    val filterSweepDepth: Float = 0.65f,
    val echoTailEnabled: Boolean = false,
    val echoDelayMs: Int = 320,
    val echoFeedback: Float = 0.45f,
    val echoWetMix: Float = 0.40f,
    val vinylBrakeDepth: Float = 0.70f,
    // Tempo, Beat & Mastering
    val beatQuantizeSwap: Boolean = true,
    val tempoSyncMode: DjTempoSyncMode = DjTempoSyncMode.RampBack,
    val maxPitchShiftPct: Float = 6f,
    val keyLock: Boolean = true,
    val autoGainMatch: Boolean = true,
    val limiterMode: DjLimiterMode = DjLimiterMode.SoftTanh,
    val limiterCeilingDb: Float = -0.5f,
    // V2 Auto / Manual Mode & Cueing
    val v2Mode: DjV2Mode = DjV2Mode.Auto,
    val autoScope: DjAutoScope = DjAutoScope.ClubSet,
    val autoIntensity: DjAutoIntensity = DjAutoIntensity.Balanced,
    val autoAllowMidTrackOut: Boolean = true,
    val autoAllowMidTrackIn: Boolean = true,
    val autoMixOutMinPct: Float = 0.45f,
    val autoMixOutMaxPct: Float = 0.88f,
    val autoMixInMinPct: Float = 0.0f,
    val autoMixInMaxPct: Float = 0.40f,
    val autoAllowTempoSync: Boolean = true,
    val autoAllowColorFx: Boolean = true,
    val autoAllowVinylBrake: Boolean = true,
    val mixOutMode: DjMixOutMode = DjMixOutMode.FromEnd,
    val mixOutPercent: Float = 0.85f,
    val mixOutTimestampSec: Float = 90f,
    val mixOutPhraseZone: DjPhraseZone = DjPhraseZone.Late,
    val mixInMode: DjMixInMode = DjMixInMode.FromStart,
    val mixInPercent: Float = 0.0f,
    val mixInTimestampSec: Float = 0f,
    val mixInPhraseTarget: DjInPhraseTarget = DjInPhraseTarget.FirstBeat,
) {
    /**
     * Guards against NaN/Infinity, clamps every field to its valid bounds, and ensures
     * `highCrossHz >= lowCrossHz + 600` as well as valid Auto mix-out/in window gaps.
     */
    fun sanitized(): DjMixSettings {
        val cleanLowCross = lowCrossHz.coerceIn(120, 450)
        val cleanHighCross = highCrossHz.coerceIn(2000, 6000).coerceAtLeast(cleanLowCross + 600)
        val cleanAutoOutMin = autoMixOutMinPct.finiteOr(0.45f, 0.15f, 0.90f)
        val cleanAutoOutMax = autoMixOutMaxPct.finiteOr(0.88f, 0.23f, 0.98f)
            .coerceAtLeast(cleanAutoOutMin + 0.08f)
            .coerceAtMost(0.98f)
        val cleanAutoInMin = autoMixInMinPct.finiteOr(0.0f, 0.0f, 0.70f)
        val cleanAutoInMax = autoMixInMaxPct.finiteOr(0.40f, 0.05f, 0.75f)
            .coerceAtLeast(cleanAutoInMin + 0.05f)
            .coerceAtMost(0.75f)
        return copy(
            durationSec = durationSec.finiteOr(14f, 2f, 32f),
            earlyOutroOffsetSec = earlyOutroOffsetSec.finiteOr(2f, 0f, 90f),
            cueInSkipSec = cueInSkipSec.finiteOr(0f, 0f, 90f),
            minTrackLengthSec = minTrackLengthSec.coerceIn(15, 90),
            manualSkipDurationSec = manualSkipDurationSec.finiteOr(3.5f, 1f, 8f),
            curveTension = curveTension.finiteOr(0f, -1f, 1f),
            overlapRatio = overlapRatio.finiteOr(0.85f, 0.3f, 1.0f),
            lowCrossHz = cleanLowCross,
            highCrossHz = cleanHighCross,
            bassSwapPoint = bassSwapPoint.finiteOr(0.50f, 0.15f, 0.85f),
            bassSwapWidth = bassSwapWidth.finiteOr(0.14f, 0.02f, 0.40f),
            bassKillDb = bassKillDb.finiteOr(-48f, -60f, -6f),
            midDuckDepth = midDuckDepth.finiteOr(0.25f, 0f, 0.70f),
            highBlend = highBlend.finiteOr(0.85f, 0f, 1.0f),
            filterResonanceQ = filterResonanceQ.finiteOr(1.4f, 0.5f, 5.0f),
            filterSweepDepth = filterSweepDepth.finiteOr(0.65f, 0f, 1.0f),
            echoDelayMs = echoDelayMs.coerceIn(120, 600),
            echoFeedback = echoFeedback.finiteOr(0.45f, 0.10f, 0.75f),
            echoWetMix = echoWetMix.finiteOr(0.40f, 0.10f, 0.85f),
            vinylBrakeDepth = vinylBrakeDepth.finiteOr(0.70f, 0f, 1.0f),
            maxPitchShiftPct = maxPitchShiftPct.finiteOr(6f, 2f, 12f),
            limiterCeilingDb = limiterCeilingDb.finiteOr(-0.5f, -3.0f, 0.0f),
            autoMixOutMinPct = cleanAutoOutMin,
            autoMixOutMaxPct = cleanAutoOutMax,
            autoMixInMinPct = cleanAutoInMin,
            autoMixInMaxPct = cleanAutoInMax,
            mixOutPercent = mixOutPercent.finiteOr(0.85f, 0.15f, 0.95f),
            mixOutTimestampSec = mixOutTimestampSec.finiteOr(90f, 15f, 360f),
            mixInPercent = mixInPercent.finiteOr(0.0f, 0.0f, 0.75f),
            mixInTimestampSec = mixInTimestampSec.finiteOr(0f, 0f, 240f),
        )
    }

    fun requiresFullTrackAnalysis(): Boolean =
        engineVersion == DjEngineVersion.V2 &&
            (v2Mode == DjV2Mode.Auto ||
                mixOutMode == DjMixOutMode.SmartPhrase ||
                mixInMode == DjMixInMode.SmartPhrase)

    fun requiresAudioAnalysis(): Boolean =
        engineVersion == DjEngineVersion.V2 &&
            (v2Mode == DjV2Mode.Auto ||
                beatQuantizeSwap ||
                tempoSyncMode != DjTempoSyncMode.Off ||
                smartOutroTrim ||
                autoGainMatch)

    fun effectiveDurationSec(manualSkip: Boolean = false): Float {
        val clean = sanitized()
        return if (manualSkip) clean.manualSkipDurationSec else clean.durationSec
    }

    companion object {
        private fun Float.finiteOr(fallback: Float, min: Float, max: Float): Float =
            (if (isFinite()) this else fallback).coerceIn(min, max)

        fun forPreset(
            preset: DjPreset,
            version: DjEngineVersion = DjEngineVersion.V2,
            v2Mode: DjV2Mode = DjV2Mode.Manual,
        ): DjMixSettings {
            val base = when (preset) {
                DjPreset.Club -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.Club,
                    v2Mode = v2Mode,
                )
                DjPreset.DnB -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.DnB,
                    v2Mode = v2Mode,
                    durationSec = 8f,
                    earlyOutroOffsetSec = 4f,
                    cueInSkipSec = 4f,
                    transitionStyle = DjTransitionStyle.DropSlam,
                    volumeCurve = DjVolumeCurve.ClubLog,
                    curveTension = 0.25f,
                    overlapRatio = 0.70f,
                    lowCrossHz = 200,
                    highCrossHz = 3600,
                    bassSwapPoint = 0.55f,
                    bassSwapWidth = 0.06f,
                    bassKillDb = -60f,
                    midDuckDepth = 0.35f,
                    highBlend = 0.90f,
                    filterOrder24Db = true,
                    filterType = DjColorFilterType.DualOpposing,
                    filterResonanceQ = 1.8f,
                    filterSweepDepth = 0.75f,
                    echoTailEnabled = true,
                    echoDelayMs = 175,
                    echoFeedback = 0.40f,
                    echoWetMix = 0.30f,
                    beatQuantizeSwap = true,
                    tempoSyncMode = DjTempoSyncMode.LockRange,
                    maxPitchShiftPct = 8f,
                    limiterMode = DjLimiterMode.ClubHard,
                    limiterCeilingDb = -0.3f,
                )
                DjPreset.Chill -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.Chill,
                    v2Mode = v2Mode,
                    durationSec = 22f,
                    earlyOutroOffsetSec = 3f,
                    cueInSkipSec = 0f,
                    transitionStyle = DjTransitionStyle.EchoWash,
                    volumeCurve = DjVolumeCurve.SCurve,
                    curveTension = -0.2f,
                    overlapRatio = 1.0f,
                    lowCrossHz = 220,
                    highCrossHz = 2800,
                    bassSwapPoint = 0.50f,
                    bassSwapWidth = 0.30f,
                    bassKillDb = -24f,
                    midDuckDepth = 0.15f,
                    highBlend = 1.0f,
                    filterOrder24Db = false,
                    filterType = DjColorFilterType.LpfOut,
                    filterResonanceQ = 0.85f,
                    filterSweepDepth = 0.45f,
                    echoTailEnabled = true,
                    echoDelayMs = 450,
                    echoFeedback = 0.55f,
                    echoWetMix = 0.50f,
                    beatQuantizeSwap = false,
                    tempoSyncMode = DjTempoSyncMode.Off,
                    limiterMode = DjLimiterMode.SoftTanh,
                    limiterCeilingDb = -1.0f,
                )
                DjPreset.Radio -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.Radio,
                    v2Mode = v2Mode,
                    durationSec = 6f,
                    earlyOutroOffsetSec = 1f,
                    cueInSkipSec = 0f,
                    transitionStyle = DjTransitionStyle.VocalDuck,
                    volumeCurve = DjVolumeCurve.Linear,
                    overlapRatio = 0.60f,
                    lowCrossHz = 280,
                    highCrossHz = 3400,
                    bassSwapPoint = 0.45f,
                    bassSwapWidth = 0.16f,
                    bassKillDb = -36f,
                    midDuckDepth = 0.50f,
                    highBlend = 0.75f,
                    filterOrder24Db = true,
                    filterType = DjColorFilterType.Off,
                    filterResonanceQ = 1.0f,
                    filterSweepDepth = 0f,
                    echoTailEnabled = false,
                    beatQuantizeSwap = false,
                    tempoSyncMode = DjTempoSyncMode.Off,
                    autoGainMatch = true,
                    limiterMode = DjLimiterMode.ClubHard,
                    limiterCeilingDb = -0.5f,
                )
                DjPreset.Vinyl -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.Vinyl,
                    v2Mode = v2Mode,
                    durationSec = 10f,
                    earlyOutroOffsetSec = 2f,
                    cueInSkipSec = 0f,
                    transitionStyle = DjTransitionStyle.VinylBrake,
                    volumeCurve = DjVolumeCurve.Exponential,
                    curveTension = 0.15f,
                    overlapRatio = 0.65f,
                    lowCrossHz = 260,
                    highCrossHz = 3000,
                    bassSwapPoint = 0.60f,
                    bassSwapWidth = 0.10f,
                    bassKillDb = -42f,
                    midDuckDepth = 0.20f,
                    highBlend = 0.80f,
                    filterOrder24Db = false,
                    filterType = DjColorFilterType.LpfOut,
                    filterResonanceQ = 1.2f,
                    filterSweepDepth = 0.50f,
                    echoTailEnabled = false,
                    vinylBrakeDepth = 0.85f,
                    beatQuantizeSwap = true,
                    tempoSyncMode = DjTempoSyncMode.Off,
                    keyLock = false,
                    limiterMode = DjLimiterMode.SoftTanh,
                    limiterCeilingDb = -0.8f,
                )
                DjPreset.Mashup -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.Mashup,
                    v2Mode = v2Mode,
                    durationSec = 20f,
                    earlyOutroOffsetSec = 5f,
                    cueInSkipSec = 2f,
                    transitionStyle = DjTransitionStyle.BassSwap,
                    volumeCurve = DjVolumeCurve.EqualPower,
                    overlapRatio = 0.95f,
                    lowCrossHz = 240,
                    highCrossHz = 3500,
                    bassSwapPoint = 0.50f,
                    bassSwapWidth = 0.10f,
                    bassKillDb = -60f,
                    midDuckDepth = 0.40f,
                    highBlend = 0.95f,
                    filterOrder24Db = true,
                    filterType = DjColorFilterType.BandpassWash,
                    filterResonanceQ = 1.6f,
                    filterSweepDepth = 0.55f,
                    echoTailEnabled = true,
                    echoDelayMs = 280,
                    echoFeedback = 0.38f,
                    echoWetMix = 0.30f,
                    beatQuantizeSwap = true,
                    tempoSyncMode = DjTempoSyncMode.LockRange,
                    maxPitchShiftPct = 10f,
                    keyLock = true,
                    limiterMode = DjLimiterMode.SoftTanh,
                    limiterCeilingDb = -0.4f,
                )
                DjPreset.Custom -> DjMixSettings(
                    engineVersion = version,
                    preset = DjPreset.Custom,
                    v2Mode = v2Mode,
                )
            }
            return base.sanitized()
        }
    }
}
