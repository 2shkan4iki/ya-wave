package com.yawave.app.sync.engine

import kotlin.math.abs

data class DriftConfig(
    val deadbandMs: Long = 25L,
    val bleDeadbandMs: Long = 35L,
    val hysteresisReturnMs: Long = 8L,
    val hardSeekThresholdMs: Long = 250L,
    val fallbackHardSeekThresholdMs: Long = 80L,
    val maxRateAdjustment: Float = 0.02f,
    val rateUpdateCooldownMs: Long = 800L,
    val hardSeekCooldownMs: Long = 3_000L,
    val seekLeadMs: Long = 35L,
)

/**
 * Computes drift correction actions (`None`, `AdjustRate`, `HardSeek`) from expected vs actual
 * playback positions, applying EMA smoothing, consecutive-sample confirmation, hysteresis, and
 * update cooldown to avoid audible jitter-induced rate changes or false seeks.
 */
class DriftController(
    private val config: DriftConfig = DriftConfig(),
) {
    private val immediateHardSeekThresholdMs: Long = 1200L
    private var currentRate: Float = 1.0f
    private var lastRateUpdateMonoMs: Long? = null
    private var lastHardSeekMonoMs: Long? = null
    private var smoothedDriftMs: Double? = null
    private var consecutiveRateSamples: Int = 0
    private var consecutiveHardSeekSamples: Int = 0
    private var lastDriftSign: Int = 0

    val activeRate: Float
        get() = currentRate

    fun reset(preserveHardSeekCooldown: Boolean = false) {
        currentRate = 1.0f
        lastRateUpdateMonoMs = null
        if (!preserveHardSeekCooldown) {
            lastHardSeekMonoMs = null
        }
        smoothedDriftMs = null
        consecutiveRateSamples = 0
        consecutiveHardSeekSamples = 0
        lastDriftSign = 0
    }

    fun evaluate(
        expectedPositionMs: Long,
        actualPositionMs: Long,
        supportsPlaybackRateControl: Boolean,
        isBleTransport: Boolean = false,
        nowMonoMs: Long,
        fallbackHardSeekThresholdMs: Long? = null,
    ): DriftCorrectionAction {
        val driftMs = expectedPositionMs - actualPositionMs
        val absDrift = abs(driftMs)
        val seekTargetMs = (expectedPositionMs + config.seekLeadMs).coerceAtLeast(0L)

        val driftSign = when {
            driftMs > 0L -> 1
            driftMs < 0L -> -1
            else -> 0
        }
        if (driftSign != 0 && lastDriftSign != 0 && driftSign != lastDriftSign) {
            smoothedDriftMs = null
            consecutiveRateSamples = 0
            consecutiveHardSeekSamples = 0
        }
        if (driftSign != 0) {
            lastDriftSign = driftSign
        }
        val effectiveDriftMs = smoothedDriftMs?.let { 0.45 * driftMs.toDouble() + 0.55 * it } ?: driftMs.toDouble()
        smoothedDriftMs = effectiveDriftMs

        if (!supportsPlaybackRateControl) {
            val activeFallbackThresholdMs = (fallbackHardSeekThresholdMs ?: config.fallbackHardSeekThresholdMs)
                .coerceAtLeast(1L)
            if (absDrift >= immediateHardSeekThresholdMs) {
                val lastHardSeek = lastHardSeekMonoMs
                if (lastHardSeek != null && (nowMonoMs - lastHardSeek) < config.hardSeekCooldownMs) {
                    return DriftCorrectionAction.None
                }
                currentRate = 1.0f
                smoothedDriftMs = null
                consecutiveRateSamples = 0
                consecutiveHardSeekSamples = 0
                lastHardSeekMonoMs = nowMonoMs
                return DriftCorrectionAction.HardSeek(targetPositionMs = seekTargetMs)
            }
            if (absDrift > activeFallbackThresholdMs) {
                consecutiveHardSeekSamples++
                if (consecutiveHardSeekSamples < 2) {
                    return DriftCorrectionAction.None
                }
                val lastHardSeek = lastHardSeekMonoMs
                if (lastHardSeek != null && (nowMonoMs - lastHardSeek) < config.hardSeekCooldownMs) {
                    return DriftCorrectionAction.None
                }
                currentRate = 1.0f
                smoothedDriftMs = null
                consecutiveRateSamples = 0
                consecutiveHardSeekSamples = 0
                lastHardSeekMonoMs = nowMonoMs
                return DriftCorrectionAction.HardSeek(targetPositionMs = seekTargetMs)
            }
            consecutiveHardSeekSamples = 0
            consecutiveRateSamples = 0
            return DriftCorrectionAction.None
        }

        if (absDrift >= immediateHardSeekThresholdMs) {
            val lastHardSeek = lastHardSeekMonoMs
            if (lastHardSeek != null && (nowMonoMs - lastHardSeek) < config.hardSeekCooldownMs) {
                return DriftCorrectionAction.None
            }
            currentRate = 1.0f
            smoothedDriftMs = null
            consecutiveRateSamples = 0
            consecutiveHardSeekSamples = 0
            lastRateUpdateMonoMs = nowMonoMs
            lastHardSeekMonoMs = nowMonoMs
            return DriftCorrectionAction.HardSeek(targetPositionMs = seekTargetMs)
        }

        if (absDrift >= config.hardSeekThresholdMs) {
            consecutiveHardSeekSamples++
            consecutiveRateSamples = 0
            if (consecutiveHardSeekSamples < 2) {
                return DriftCorrectionAction.None
            }
            val lastHardSeek = lastHardSeekMonoMs
            if (lastHardSeek != null && (nowMonoMs - lastHardSeek) < config.hardSeekCooldownMs) {
                return DriftCorrectionAction.None
            }
            currentRate = 1.0f
            smoothedDriftMs = null
            consecutiveRateSamples = 0
            consecutiveHardSeekSamples = 0
            lastRateUpdateMonoMs = nowMonoMs
            lastHardSeekMonoMs = nowMonoMs
            return DriftCorrectionAction.HardSeek(targetPositionMs = seekTargetMs)
        }

        consecutiveHardSeekSamples = 0
        val activeDeadband = if (isBleTransport) config.bleDeadbandMs else config.deadbandMs
        val lastUpdate = lastRateUpdateMonoMs
        val cooldownElapsed = lastUpdate == null || (nowMonoMs - lastUpdate) >= config.rateUpdateCooldownMs

        if (absDrift > activeDeadband && abs(effectiveDriftMs) > activeDeadband) {
            consecutiveRateSamples++
            if (consecutiveRateSamples < 2 || !cooldownElapsed) {
                return DriftCorrectionAction.None
            }
            val normalized = (effectiveDriftMs.toFloat() / config.hardSeekThresholdMs.toFloat()).coerceIn(-1f, 1f)
            val targetRate = (1.0f + normalized * config.maxRateAdjustment)
                .coerceIn(1.0f - config.maxRateAdjustment, 1.0f + config.maxRateAdjustment)

            if (abs(targetRate - currentRate) < 0.0025f && targetRate != 1.0f) {
                return DriftCorrectionAction.None
            }

            currentRate = targetRate
            lastRateUpdateMonoMs = nowMonoMs
            return DriftCorrectionAction.AdjustRate(targetRate)
        }

        consecutiveRateSamples = 0
        if (currentRate != 1.0f) {
            val settled = absDrift <= config.hysteresisReturnMs ||
                (currentRate > 1.0f && driftMs <= config.hysteresisReturnMs) ||
                (currentRate < 1.0f && driftMs >= -config.hysteresisReturnMs)
            if (settled && cooldownElapsed) {
                currentRate = 1.0f
                lastRateUpdateMonoMs = nowMonoMs
                smoothedDriftMs = driftMs.toDouble()
                return DriftCorrectionAction.AdjustRate(1.0f)
            }
        }
        return DriftCorrectionAction.None
    }
}
