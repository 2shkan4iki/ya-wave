package com.yawave.app.sync.engine

import kotlin.math.abs

data class DriftConfig(
    val deadbandMs: Long = 15L,
    val bleDeadbandMs: Long = 20L,
    val hysteresisReturnMs: Long = 8L,
    val hardSeekThresholdMs: Long = 150L,
    val fallbackHardSeekThresholdMs: Long = 80L,
    val maxRateAdjustment: Float = 0.02f,
    val rateUpdateCooldownMs: Long = 800L,
    val hardSeekCooldownMs: Long = 3_000L,
    val seekLeadMs: Long = 35L,
)

/**
 * Computes drift correction actions (`None`, `AdjustRate`, `HardSeek`) from expected vs actual
 * playback positions, applying hysteresis and update cooldown to avoid audible rate-change clicks.
 */
class DriftController(
    private val config: DriftConfig = DriftConfig(),
) {
    private var currentRate: Float = 1.0f
    private var lastRateUpdateMonoMs: Long? = null
    private var lastHardSeekMonoMs: Long? = null

    val activeRate: Float
        get() = currentRate

    fun reset() {
        currentRate = 1.0f
        lastRateUpdateMonoMs = null
        lastHardSeekMonoMs = null
    }

    fun evaluate(
        expectedPositionMs: Long,
        actualPositionMs: Long,
        supportsPlaybackRateControl: Boolean,
        isBleTransport: Boolean = false,
        nowMonoMs: Long,
    ): DriftCorrectionAction {
        val driftMs = expectedPositionMs - actualPositionMs
        val absDrift = abs(driftMs)
        val seekTargetMs = (expectedPositionMs + config.seekLeadMs).coerceAtLeast(0L)

        if (!supportsPlaybackRateControl) {
            return if (absDrift > config.fallbackHardSeekThresholdMs) {
                val lastHardSeek = lastHardSeekMonoMs
                if (lastHardSeek != null && (nowMonoMs - lastHardSeek) < config.hardSeekCooldownMs) {
                    DriftCorrectionAction.None
                } else {
                    currentRate = 1.0f
                    lastHardSeekMonoMs = nowMonoMs
                    DriftCorrectionAction.HardSeek(targetPositionMs = seekTargetMs)
                }
            } else {
                DriftCorrectionAction.None
            }
        }

        if (absDrift > config.hardSeekThresholdMs) {
            val lastHardSeek = lastHardSeekMonoMs
            if (lastHardSeek != null && (nowMonoMs - lastHardSeek) < config.hardSeekCooldownMs) {
                return DriftCorrectionAction.None
            }
            currentRate = 1.0f
            lastRateUpdateMonoMs = nowMonoMs
            lastHardSeekMonoMs = nowMonoMs
            return DriftCorrectionAction.HardSeek(targetPositionMs = seekTargetMs)
        }

        val deadband = if (isBleTransport) config.bleDeadbandMs else config.deadbandMs
        val lastUpdate = lastRateUpdateMonoMs
        val cooldownElapsed = lastUpdate == null || (nowMonoMs - lastUpdate) >= config.rateUpdateCooldownMs

        if (absDrift < deadband) {
            if (currentRate != 1.0f && absDrift <= config.hysteresisReturnMs && cooldownElapsed) {
                currentRate = 1.0f
                lastRateUpdateMonoMs = nowMonoMs
                return DriftCorrectionAction.AdjustRate(1.0f)
            }
            return DriftCorrectionAction.None
        }

        if (!cooldownElapsed) {
            return DriftCorrectionAction.None
        }

        val normalized = (driftMs.toFloat() / config.hardSeekThresholdMs.toFloat()).coerceIn(-1f, 1f)
        val targetRate = (1.0f + normalized * config.maxRateAdjustment)
            .coerceIn(1.0f - config.maxRateAdjustment, 1.0f + config.maxRateAdjustment)

        if (abs(targetRate - currentRate) < 0.004f && targetRate != 1.0f) {
            return DriftCorrectionAction.None
        }

        currentRate = targetRate
        lastRateUpdateMonoMs = nowMonoMs
        return DriftCorrectionAction.AdjustRate(targetRate)
    }
}
