package com.yawave.app.network.reporting

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.RequestClass
import com.yawave.app.network.model.Track
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Queued delivery item stored in [DeliveryOutbox]. */
sealed interface ReportDelivery {
    val createdAtMs: Long

    data class PlayDelivery(
        val payload: PlayEventPayload,
        override val createdAtMs: Long,
    ) : ReportDelivery

    data class ProgressDelivery(
        val trackId: String,
        val positionSec: Long,
        val trackLengthSec: Long,
        val finished: Boolean,
        val timestampIso: String,
        override val createdAtMs: Long,
    ) : ReportDelivery
}

/**
 * Bounded FIFO outbox for play events and stream progress updates.
 * Deduplicates [ReportDelivery.ProgressDelivery] by `trackId`, evicts oldest entries when full,
 * and drops entries older than [retryTtlMs].
 */
class DeliveryOutbox(
    private val maxSize: Int = DEFAULT_MAX_SIZE,
    private val retryTtlMs: Long = DEFAULT_RETRY_TTL_MS,
) {
    private val entries = ArrayDeque<ReportDelivery>()

    val size: Int
        get() = entries.size

    fun enqueue(delivery: ReportDelivery, nowMs: Long) {
        pruneExpired(nowMs)
        if (delivery is ReportDelivery.ProgressDelivery) {
            entries.removeAll { it is ReportDelivery.ProgressDelivery && it.trackId == delivery.trackId }
        }
        entries.addLast(delivery)
        while (entries.size > maxSize && entries.isNotEmpty()) {
            entries.removeFirst()
        }
    }

    fun pruneExpired(nowMs: Long): Int {
        val before = entries.size
        entries.removeAll { nowMs - it.createdAtMs > retryTtlMs }
        return before - entries.size
    }

    fun peek(): ReportDelivery? = entries.firstOrNull()

    fun removeIfMatches(delivery: ReportDelivery): Boolean {
        val index = entries.indexOfFirst { it === delivery }
        if (index < 0) return false
        entries.removeAt(index)
        return true
    }

    fun clear() {
        entries.clear()
    }

    fun snapshot(): List<ReportDelivery> = entries.toList()

    companion object {
        const val DEFAULT_MAX_SIZE: Int = 100
        const val DEFAULT_RETRY_TTL_MS: Long = 300_000L
    }
}

/**
 * Coordinates [PlayTracker] and [DeliveryOutbox] with background retry, offline pausing,
 * [ApiProtectionGuard] backoff awareness, and suppression for remote/trailer/guest playback modes.
 */
class PlayReporter(
    private val transport: PlayReportingTransport,
    private val scope: CoroutineScope,
    private val protectionGuard: ApiProtectionGuard? = null,
    private val clockMs: () -> Long = ::currentEpochMillis,
    private val isOffline: () -> Boolean = { false },
    private val isEnabled: () -> Boolean = { true },
    private val isSafeMode: () -> Boolean = { false },
    private val idGenerator: () -> String = ::generatePlayId,
    val outbox: DeliveryOutbox = DeliveryOutbox(),
) {
    private val tracker = PlayTracker(clockMs = clockMs, idGenerator = idGenerator)
    private val pending = Channel<ReportDelivery>(Channel.UNLIMITED)
    private val outboxLock = SyncReLock()
    private val flushMutex = Mutex()
    private val flushLoopMutex = Mutex()

    @Volatile
    private var flushRequested: Boolean = false

    @Volatile
    var isSuppressed: Boolean = false
        private set

    fun setSuppressed(suppressed: Boolean) {
        if (isSuppressed == suppressed) return
        isSuppressed = suppressed
        if (suppressed) {
            tracker.reset()
        }
    }

    fun resetAndClear() {
        tracker.reset()
        flushRequested = false
        outboxLock.withLock {
            while (pending.tryReceive().isSuccess) {
                // drain queued deliveries
            }
            outbox.clear()
        }
    }

    fun snapshot(): TrackedPlaySnapshot? = tracker.snapshot()

    fun onTrackStarted(
        track: Track,
        positionMs: Long = 0L,
        paused: Boolean = false,
        speed: Double = 1.0,
        context: PlayContext = PlayContext(),
        isRepeated: Boolean = false,
        fromCache: Boolean = false,
        navigationId: String? = null,
        playbackActionId: String? = null,
    ) {
        if (!canTrack()) return
        enqueueEmissions(
            tracker.onTrackStarted(
                track = track,
                positionMs = positionMs,
                paused = paused,
                speed = speed,
                context = context,
                isRepeated = isRepeated,
                fromCache = fromCache,
                navigationId = navigationId,
                playbackActionId = playbackActionId,
            ),
        )
    }

    fun onProgress(
        positionMs: Long,
        durationMs: Long = -1L,
        paused: Boolean = false,
        speed: Double = 1.0,
    ) {
        if (!canTrack()) return
        enqueueEmissions(
            tracker.onProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                paused = paused,
                speed = speed,
            ),
        )
    }

    fun onPausedChanged(paused: Boolean, positionMs: Long) {
        if (!canTrack()) return
        enqueueEmissions(tracker.onPausedChanged(paused = paused, positionMs = positionMs))
    }

    fun onTrackEnded(reason: PlayChangeReason, positionMs: Long) {
        if (!canTrack()) return
        enqueueEmissions(tracker.onTrackEnded(reason = reason, positionMs = positionMs))
    }

    fun onInterrupted(positionMs: Long) {
        if (!canTrack()) return
        enqueueEmissions(tracker.onInterrupted(positionMs = positionMs))
    }

    /** Immediately drain pending events and attempt delivery (e.g. on shutdown or handover). */
    suspend fun flushNow() {
        drainPendingToOutbox()
        if (!canTrack()) return
        flushOutboxOnce()
    }

    private fun canTrack(): Boolean = isEnabled() && !isSuppressed

    private fun enqueueEmissions(emissions: List<TrackedPlayEmission>) {
        if (emissions.isEmpty()) return
        val nowMs = clockMs()
        for (emission in emissions) {
            val delivery = when (emission) {
                is TrackedPlayEmission.PlayStarted -> ReportDelivery.PlayDelivery(emission.payload, nowMs)
                is TrackedPlayEmission.PlayEnded -> ReportDelivery.PlayDelivery(emission.payload, nowMs)
                is TrackedPlayEmission.StreamProgress -> ReportDelivery.ProgressDelivery(
                    trackId = emission.trackId,
                    positionSec = emission.positionSec,
                    trackLengthSec = emission.trackLengthSec,
                    finished = emission.finished,
                    timestampIso = emission.timestampIso,
                    createdAtMs = nowMs,
                )
            }
            pending.trySend(delivery)
        }
        requestFlush()
    }

    private fun requestFlush() {
        flushRequested = true
        scope.launch {
            runFlushLoop()
        }
    }

    private suspend fun runFlushLoop() {
        if (!flushLoopMutex.tryLock()) return
        try {
            while (currentCoroutineContext().isActive && flushRequested) {
                flushRequested = false
                drainPendingToOutbox()
                if (!canTrack()) {
                    outboxLock.withLock { outbox.pruneExpired(clockMs()) }
                    break
                }
                flushOutboxOnce()
                drainPendingToOutbox()
                val hasWork = outboxLock.withLock {
                    outbox.pruneExpired(clockMs())
                    outbox.size > 0
                }
                if (!hasWork) {
                    if (!flushRequested) break
                    continue
                }
                delay(currentRetryDelayMs())
                flushRequested = true
            }
        } finally {
            flushLoopMutex.unlock()
        }
        if (flushRequested && scope.isActive) {
            scope.launch { runFlushLoop() }
        }
    }

    private fun drainPendingToOutbox() {
        outboxLock.withLock {
            val nowMs = clockMs()
            while (true) {
                val item = pending.tryReceive().getOrNull() ?: break
                outbox.enqueue(item, nowMs)
            }
        }
    }

    private suspend fun flushOutboxOnce() {
        flushMutex.withLock {
            while (true) {
                val nowMs = clockMs()
                val next = outboxLock.withLock {
                    outbox.pruneExpired(nowMs)
                    outbox.peek()
                } ?: return

                if (!canTrack() || isOffline() || protectionGuard?.isBlocked(RequestClass.BackgroundAuto) == true) {
                    return
                }

                val result = try {
                    sendDelivery(next)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }

                if (result.isSuccess) {
                    outboxLock.withLock { outbox.removeIfMatches(next) }
                    continue
                }

                val error = result.exceptionOrNull()
                if (error != null && isPermanentReportingError(error)) {
                    outboxLock.withLock { outbox.removeIfMatches(next) }
                    continue
                }

                // Transient error or protection block: keep entry in outbox and wait for retry.
                return
            }
        }
    }

    private suspend fun sendDelivery(delivery: ReportDelivery): Result<Unit> = when (delivery) {
        is ReportDelivery.PlayDelivery -> transport.reportPlays(
            plays = listOf(delivery.payload),
            clientNowIso = com.yawave.app.network.ApiCrypto.isoNow(clockMs()),
        )
        is ReportDelivery.ProgressDelivery -> transport.saveStreamProgress(
            trackId = delivery.trackId,
            positionSec = delivery.positionSec,
            trackLengthSec = delivery.trackLengthSec,
            finished = delivery.finished,
            timestampIso = delivery.timestampIso,
        )
    }

    private fun currentRetryDelayMs(): Long =
        if (isSafeMode()) SAFE_MODE_RETRY_INTERVAL_MS else RETRY_INTERVAL_MS

    companion object {
        const val RETRY_INTERVAL_MS: Long = 5_000L
        const val SAFE_MODE_RETRY_INTERVAL_MS: Long = 15_000L
    }
}

private val HTTP_STATUS_REGEX = Regex("""\bHTTP\s+(\d{3})\b""")

internal fun extractHttpStatus(error: Throwable): Int? {
    if (error is ApiProtectionException && error.httpStatus != null) {
        return error.httpStatus
    }
    val msg = error.message ?: return null
    return HTTP_STATUS_REGEX.find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()
}

internal fun isPermanentReportingError(error: Throwable): Boolean {
    val status = extractHttpStatus(error)
    return status == 400 || status == 404
}
