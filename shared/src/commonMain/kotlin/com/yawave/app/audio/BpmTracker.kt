package com.yawave.app.audio

import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight real-time BPM & beat-phase tracker driven by dual-band energy and spectral flux.
 */
class BpmTracker {
    var detectedBpm: Float = 0f
        private set

    var bpmConfidence: Float = 0f
        private set

    var beatPhase01: Float = 0f
        private set

    var recentRms: Float = 0f
        private set

    var lowEnergySec: Float = 0f
        private set

    private var firstTimestampMs: Long = -1L
    private var lastTimestampMs: Long = -1L
    private var lastOnsetMs: Long = -1L
    private var fluxEma: Float = 0f
    private var prevEnergy: Float = 0f
    private var prevEffectiveFlux: Float = 0f
    private var trackAvgRms: Float = 0f

    private val ioiBpms = FloatArray(IOI_CAPACITY)
    private var ioiWriteIdx = 0
    private var ioiCount = 0

    fun reset() {
        detectedBpm = 0f
        bpmConfidence = 0f
        beatPhase01 = 0f
        recentRms = 0f
        lowEnergySec = 0f
        firstTimestampMs = -1L
        lastTimestampMs = -1L
        lastOnsetMs = -1L
        fluxEma = 0f
        prevEnergy = 0f
        prevEffectiveFlux = 0f
        trackAvgRms = 0f
        ioiBpms.fill(0f)
        ioiWriteIdx = 0
        ioiCount = 0
    }

    fun onBandEnergy(rmsLow: Float, rmsMid: Float, flux: Float, timestampMs: Long) {
        val safeLow = if (rmsLow.isFinite() && rmsLow > 0f) rmsLow else 0f
        val safeMid = if (rmsMid.isFinite() && rmsMid > 0f) rmsMid else 0f
        val safeFlux = if (flux.isFinite() && flux > 0f) flux else 0f

        val dtSec = if (lastTimestampMs >= 0L && timestampMs > lastTimestampMs) {
            ((timestampMs - lastTimestampMs).coerceAtMost(250L)) / 1000f
        } else {
            0f
        }
        val firstSample = lastTimestampMs < 0L
        if (firstTimestampMs < 0L) {
            firstTimestampMs = timestampMs
        }
        val elapsedMs = (timestampMs - firstTimestampMs).coerceAtLeast(0L)
        lastTimestampMs = timestampMs

        val energy = 0.72f * safeLow + 0.28f * safeMid
        val alphaRms = if (firstSample || dtSec <= 0f) 1f else (1f - exp(-dtSec / 0.15f))
        recentRms += alphaRms * (energy - recentRms)

        if (recentRms > 0.01f) {
            trackAvgRms = if (trackAvgRms <= 0f) {
                recentRms
            } else {
                trackAvgRms + TRACK_AVG_ALPHA * (recentRms - trackAvgRms)
            }
        }

        val quietThreshold = minOf(
            QUIET_RMS_THRESHOLD,
            if (trackAvgRms > 0.02f) trackAvgRms * 0.35f else QUIET_RMS_THRESHOLD,
        )
        if ((trackAvgRms > 0.015f || elapsedMs > 5000L) && recentRms < quietThreshold) {
            lowEnergySec += dtSec
        } else {
            lowEnergySec = 0f
        }

        // Advance phase continuously based on current tempo estimate
        if (detectedBpm > 0f && dtSec > 0f) {
            val phaseDelta = (detectedBpm / 60f) * dtSec
            beatPhase01 = (beatPhase01 + phaseDelta) % 1f
            if (beatPhase01 < 0f) beatPhase01 += 1f
        }

        // Fallback energy-rise flux in case caller provides flux = 0 on pure RMS impulses
        val energyRiseFlux = max(0f, energy - prevEnergy) * 4.0f
        prevEnergy = energy
        val effectiveFlux = max(safeFlux, energyRiseFlux)

        val alphaFlux = if (firstSample || dtSec <= 0f) 0.2f else (1f - exp(-dtSec / 0.50f))
        val threshold = max(MIN_FLUX_THRESHOLD, fluxEma * 1.40f)
        fluxEma += alphaFlux * (effectiveFlux - fluxEma)

        val canTrigger = lastOnsetMs < 0L || (timestampMs - lastOnsetMs) >= REFRACTORY_MS
        val isOnset = effectiveFlux > threshold && effectiveFlux >= prevEffectiveFlux * 0.9f && canTrigger
        prevEffectiveFlux = effectiveFlux

        if (isOnset) {
            if (lastOnsetMs >= 0L) {
                val ioiMs = timestampMs - lastOnsetMs
                if (ioiMs in MIN_IOI_MS..MAX_IOI_MS) {
                    var bpm = 60_000f / ioiMs.toFloat()
                    while (bpm < MIN_BPM) bpm *= 2f
                    while (bpm > MAX_BPM) bpm *= 0.5f

                    ioiBpms[ioiWriteIdx] = bpm
                    ioiWriteIdx = (ioiWriteIdx + 1) % IOI_CAPACITY
                    ioiCount = min(IOI_CAPACITY, ioiCount + 1)
                    recomputeTempoCluster()
                }
            }
            lastOnsetMs = timestampMs
            beatPhase01 = 0f
        }
    }

    private fun recomputeTempoCluster() {
        if (ioiCount < 3) {
            bpmConfidence = 0f
            return
        }

        var bestScore = -1f
        var bestCenter = 0f

        for (i in 0 until ioiCount) {
            val candidate = ioiBpms[i]
            var score = 0f
            for (j in 0 until ioiCount) {
                val dist = abs(ioiBpms[j] - candidate)
                if (dist <= CLUSTER_TOLERANCE_BPM) {
                    val kernel = 1f - dist / CLUSTER_TOLERANCE_BPM
                    score += kernel * recencyWeight(j)
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestCenter = candidate
            }
        }

        var sumWeightedBpm = 0f
        var inClusterWeight = 0f
        var totalWeight = 0f
        for (j in 0 until ioiCount) {
            val w = recencyWeight(j)
            totalWeight += w
            val b = ioiBpms[j]
            if (abs(b - bestCenter) <= CLUSTER_TOLERANCE_BPM) {
                sumWeightedBpm += b * w
                inClusterWeight += w
            }
        }

        if (inClusterWeight > 0f && totalWeight > 0f) {
            detectedBpm = (sumWeightedBpm / inClusterWeight).coerceIn(MIN_BPM, MAX_BPM)
            val clusterRatio = (inClusterWeight / totalWeight).coerceIn(0f, 1f)
            val countFactor = (ioiCount / 8f).coerceIn(0f, 1f)
            bpmConfidence = (clusterRatio * countFactor).coerceIn(0f, 1f)
        }
    }

    private fun recencyWeight(slotIdx: Int): Float {
        if (ioiCount < IOI_CAPACITY) {
            // Circular buffer not wrapped yet: higher index = newer
            val ageNorm = (slotIdx + 1).toFloat() / ioiCount.toFloat()
            return 0.5f + 0.5f * ageNorm
        }
        // Wrapped: ioiWriteIdx is the oldest slot
        val ageOffset = (slotIdx - ioiWriteIdx + IOI_CAPACITY) % IOI_CAPACITY
        val ageNorm = (ageOffset + 1).toFloat() / IOI_CAPACITY.toFloat()
        return 0.5f + 0.5f * ageNorm
    }

    companion object {
        private const val IOI_CAPACITY = 24
        private const val REFRACTORY_MS = 220L
        private const val MIN_IOI_MS = 220L
        private const val MAX_IOI_MS = 2500L
        private const val MIN_BPM = 70f
        private const val MAX_BPM = 180f
        private const val CLUSTER_TOLERANCE_BPM = 7.0f
        private const val MIN_FLUX_THRESHOLD = 0.15f
        private const val QUIET_RMS_THRESHOLD = 0.035f
        private const val TRACK_AVG_ALPHA = 0.015f
    }
}

/**
 * Lock-free shared telemetry bus bridging audio-thread analysis and DJ mix UI/evaluators.
 */
object DjTelemetryBus {
    @Volatile
    var detectedBpm: Float = 0f
        private set

    @Volatile
    var bpmConfidence: Float = 0f
        private set

    @Volatile
    var beatPhase01: Float = 0f
        private set

    @Volatile
    var recentRms: Float = 0f
        private set

    @Volatile
    var lowEnergySec: Float = 0f
        private set

    @Volatile
    var isTransitionActive: Boolean = false
        private set

    @Volatile
    var transitionProgress: Float = 0f
        private set

    @Volatile
    var activeStyle: DjTransitionStyle? = null
        private set

    @Volatile
    var lastOutgoingBpm: Float? = null
        private set

    @Volatile
    var lastOutgoingRms: Float? = null
        private set

    fun updateFromTracker(tracker: BpmTracker) {
        detectedBpm = tracker.detectedBpm
        bpmConfidence = tracker.bpmConfidence
        beatPhase01 = tracker.beatPhase01
        recentRms = tracker.recentRms
        lowEnergySec = tracker.lowEnergySec
    }

    fun onTransitionState(active: Boolean, progress: Float, style: DjTransitionStyle?) {
        isTransitionActive = active
        transitionProgress = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        activeStyle = style
    }

    fun snapshotOutgoingTelemetry() {
        lastOutgoingBpm = if (detectedBpm > 0f && bpmConfidence >= 0.30f) detectedBpm else null
        lastOutgoingRms = if (recentRms > 1e-4f) recentRms else null
    }

    fun resetTrack() {
        detectedBpm = 0f
        bpmConfidence = 0f
        beatPhase01 = 0f
        recentRms = 0f
        lowEnergySec = 0f
    }
}
