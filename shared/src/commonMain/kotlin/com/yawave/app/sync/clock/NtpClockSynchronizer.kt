package com.yawave.app.sync.clock

import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportKind
import kotlin.math.ceil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class ClockSyncSample(
    val seq: Long,
    val t1LocalSendMs: Long,
    val t2HostRecvMs: Long,
    val t3HostSendMs: Long,
    val t4LocalRecvMs: Long,
    val rttMs: Long,
    val offsetMs: Long,
)

data class ClockSyncSnapshot(
    val offsetMs: Long = 0L,
    val rttMs: Long = 0L,
    val jitterMs: Long = 0L,
    val sampleCount: Int = 0,
    val keptSampleCount: Int = 0,
    val syncedAtLocalMonoMs: Long? = null,
) {
    val isSynced: Boolean get() = syncedAtLocalMonoMs != null && keptSampleCount > 0
}

interface ClockSynchronizer {
    val snapshot: StateFlow<ClockSyncSnapshot>
    suspend fun runBurstSync(burstCount: Int = DEFAULT_WIFI_BURST_COUNT): ClockSyncSnapshot
    suspend fun runBurstSync(
        burstCount: Int = DEFAULT_WIFI_BURST_COUNT,
        localCapabilities: OfflineRoomCapabilities?,
        offlineMode: Boolean? = null,
        networkAvailable: Boolean? = null,
    ): ClockSyncSnapshot = runBurstSync(burstCount)
    fun localToHostMs(localMonoMs: Long): Long
    fun hostToLocalMs(hostMonoMs: Long): Long

    companion object {
        const val DEFAULT_WIFI_BURST_COUNT: Int = 5
        const val DEFAULT_BLE_BURST_COUNT: Int = 7
        const val DEFAULT_REMOTE_BURST_COUNT: Int = 7
    }
}

/**
 * NTP-style monotonic clock synchronizer.
 *
 * Computes per-ping RTT and offset:
 * - `rtt = (t4 - t1) - (t3 - t2)` (clamped `>= 0`)
 * - `offset = ((t2 - t1) + (t3 - t4)) / 2`
 *
 * Filters high-RTT outliers by keeping the lowest `ceil(n * 0.6)` samples (min 1),
 * then takes the median offset, median RTT, and half-range jitter of the kept samples.
 */
class NtpClockSynchronizer(
    private val transport: RoomTransport,
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val pingTimeoutMs: Long = 1_500L,
    private val interPingDelayMs: Long = 20L,
) : ClockSynchronizer {
    private val _snapshot = MutableStateFlow(ClockSyncSnapshot())
    override val snapshot: StateFlow<ClockSyncSnapshot> = _snapshot.asStateFlow()

    private val syncMutex = Mutex()
    private var nextSeq = 1L

    fun recommendedBurstCount(): Int = recommendedBurstCount(transport.kind)

    override suspend fun runBurstSync(burstCount: Int): ClockSyncSnapshot =
        runBurstSync(
            burstCount = burstCount,
            localCapabilities = null,
            offlineMode = null,
            networkAvailable = null,
        )

    override suspend fun runBurstSync(
        burstCount: Int,
        localCapabilities: OfflineRoomCapabilities?,
        offlineMode: Boolean?,
        networkAvailable: Boolean?,
    ): ClockSyncSnapshot = syncMutex.withLock {
        val count = burstCount.coerceAtLeast(1)
        val samples = ArrayList<ClockSyncSample>(count)

        coroutineScope {
            var activeSeq: Long? = null
            var activeSendMonoMs: Long? = null
            var activeDeferred: CompletableDeferred<IncomingSyncEnvelope>? = null

            val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
                transport.incoming.collect { envelope ->
                    val msg = envelope.message
                    if (msg is SyncMessage.Pong) {
                        val deferred = activeDeferred ?: return@collect
                        if (msg.seq == activeSeq || msg.clientSendMonoMs == activeSendMonoMs) {
                            deferred.complete(envelope)
                        }
                    }
                }
            }

            try {
                for (i in 0 until count) {
                    val seq = nextSeq++
                    val t1 = clock.nowMs()
                    val deferred = CompletableDeferred<IncomingSyncEnvelope>()
                    activeSeq = seq
                    activeSendMonoMs = t1
                    activeDeferred = deferred

                    val envelope = try {
                        transport.send(
                            SyncMessage.Ping(
                                protocolVersion = localCapabilities?.roomVersion ?: SyncMessage.CURRENT_PROTOCOL_VERSION,
                                seq = seq,
                                clientSendMonoMs = t1,
                                minCompatibleVersion = localCapabilities?.minCompatibleVersion,
                                compatibilityTag = localCapabilities?.compatibilityTag,
                                supportedFeatures = localCapabilities?.wireFeatureCodes(),
                                offlineMode = offlineMode,
                                networkAvailable = networkAvailable,
                            ),
                        )
                        withTimeoutOrNull(pingTimeoutMs) { deferred.await() }
                    } finally {
                        activeSeq = null
                        activeSendMonoMs = null
                        activeDeferred = null
                    }

                    if (envelope != null) {
                        val pong = envelope.message as SyncMessage.Pong
                        val t2 = pong.hostRecvMonoMs
                        val t3 = pong.hostSendMonoMs
                        val t4 = envelope.receivedLocalMonoMs
                        val rtt = ((t4 - t1) - (t3 - t2)).coerceAtLeast(0L)
                        val offset = ((t2 - t1) + (t3 - t4)) / 2L
                        samples += ClockSyncSample(
                            seq = seq,
                            t1LocalSendMs = t1,
                            t2HostRecvMs = t2,
                            t3HostSendMs = t3,
                            t4LocalRecvMs = t4,
                            rttMs = rtt,
                            offsetMs = offset,
                        )
                        if (pong.incompatibleReason != null) {
                            break
                        }
                    }

                    if (i < count - 1 && interPingDelayMs > 0L) {
                        delay(interPingDelayMs)
                    }
                }
            } finally {
                collectorJob.cancel()
            }
        }

        if (samples.isEmpty()) {
            return@withLock _snapshot.value
        }

        val keepCount = ceil(samples.size * 0.6).toInt().coerceIn(1, samples.size)
        val kept = samples.sortedBy { it.rttMs }.take(keepCount)
        val sortedOffsets = kept.map { it.offsetMs }.sorted()
        val sortedRtts = kept.map { it.rttMs }.sorted()

        val medianOffset = medianOfSorted(sortedOffsets)
        val medianRtt = medianOfSorted(sortedRtts)
        val jitter = if (sortedOffsets.size <= 1) {
            0L
        } else {
            (sortedOffsets.last() - sortedOffsets.first()) / 2L
        }

        val updated = ClockSyncSnapshot(
            offsetMs = medianOffset,
            rttMs = medianRtt,
            jitterMs = jitter,
            sampleCount = samples.size,
            keptSampleCount = kept.size,
            syncedAtLocalMonoMs = clock.nowMs(),
        )
        _snapshot.value = updated
        updated
    }

    override fun localToHostMs(localMonoMs: Long): Long =
        localMonoMs + _snapshot.value.offsetMs

    override fun hostToLocalMs(hostMonoMs: Long): Long =
        hostMonoMs - _snapshot.value.offsetMs

    companion object {
        fun recommendedBurstCount(kind: TransportKind): Int = when (kind) {
            TransportKind.LOCAL_BLE -> ClockSynchronizer.DEFAULT_BLE_BURST_COUNT
            TransportKind.LOCAL_WIFI_WEBSOCKET -> ClockSynchronizer.DEFAULT_WIFI_BURST_COUNT
            TransportKind.REMOTE_RELAY_WEBSOCKET -> ClockSynchronizer.DEFAULT_REMOTE_BURST_COUNT
        }

        private fun medianOfSorted(sorted: List<Long>): Long {
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[mid]
            } else {
                (sorted[mid - 1] + sorted[mid]) / 2L
            }
        }
    }
}
