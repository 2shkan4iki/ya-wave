package com.yawave.app.sync

import com.yawave.app.sync.clock.ClockSynchronizer
import com.yawave.app.sync.clock.NtpClockSynchronizer
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NtpClockSynchronizerTest {

    private class FakeSyncClock(var currentMs: Long = 1_000L) : SyncClock {
        override fun nowMs(): Long = currentMs
        override fun nowNanos(): Long = currentMs * 1_000_000L
    }

    private data class LatencyPlan(
        val clientToHostMs: Long,
        val hostProcessingMs: Long,
        val hostToClientMs: Long,
    )

    private class FakePingPongTransport(
        override val kind: TransportKind,
        private val guestClock: FakeSyncClock,
        private val trueHostOffsetMs: Long,
        private val plans: List<LatencyPlan>,
    ) : RoomTransport {
        private val _connectionState = MutableStateFlow<TransportConnectionState>(
            TransportConnectionState.Connected(peerCount = 1, transportKind = kind),
        )
        override val connectionState: StateFlow<TransportConnectionState> = _connectionState.asStateFlow()

        private val _incoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 32)
        override val incoming: Flow<IncomingSyncEnvelope> = _incoming.asSharedFlow()

        var sentPings = 0
        private var planIndex = 0

        override suspend fun start() = Unit

        override suspend fun send(message: SyncMessage, targetPeerId: String?) {
            if (message !is SyncMessage.Ping) return
            sentPings++
            val plan = plans[planIndex % plans.size]
            planIndex++

            val t1 = message.clientSendMonoMs
            val t2 = t1 + trueHostOffsetMs + plan.clientToHostMs
            val t3 = t2 + plan.hostProcessingMs
            val rtt = plan.clientToHostMs + plan.hostToClientMs
            val t4 = t1 + rtt + plan.hostProcessingMs
            guestClock.currentMs = t4

            _incoming.emit(
                IncomingSyncEnvelope(
                    senderPeerId = "host",
                    receivedLocalMonoMs = t4,
                    message = SyncMessage.Pong(
                        seq = message.seq,
                        clientSendMonoMs = t1,
                        hostRecvMonoMs = t2,
                        hostSendMonoMs = t3,
                    ),
                ),
            )
        }

        override suspend fun stop() = Unit
    }

    @Test
    fun fiveSampleBurstFiltersTwoHighRttOutliersAccurately() = runTest {
        val trueOffsetMs = 2_500L
        val clock = FakeSyncClock(currentMs = 1_000L)
        // 3 clean symmetric samples (RTT 10, 12, 14) + 2 asymmetric high-RTT outliers (RTT 120, 210)
        val plans = listOf(
            LatencyPlan(clientToHostMs = 5L, hostProcessingMs = 2L, hostToClientMs = 5L),
            LatencyPlan(clientToHostMs = 110L, hostProcessingMs = 2L, hostToClientMs = 10L),
            LatencyPlan(clientToHostMs = 6L, hostProcessingMs = 2L, hostToClientMs = 6L),
            LatencyPlan(clientToHostMs = 10L, hostProcessingMs = 2L, hostToClientMs = 200L),
            LatencyPlan(clientToHostMs = 7L, hostProcessingMs = 2L, hostToClientMs = 7L),
        )
        val transport = FakePingPongTransport(
            kind = TransportKind.LOCAL_WIFI_WEBSOCKET,
            guestClock = clock,
            trueHostOffsetMs = trueOffsetMs,
            plans = plans,
        )
        val synchronizer = NtpClockSynchronizer(
            transport = transport,
            clock = clock,
            interPingDelayMs = 0L,
        )

        val snapshot = synchronizer.runBurstSync(burstCount = 5)

        assertEquals(5, transport.sentPings)
        assertEquals(5, snapshot.sampleCount)
        assertEquals(3, snapshot.keptSampleCount)
        assertEquals(trueOffsetMs, snapshot.offsetMs)
        assertEquals(12L, snapshot.rttMs)
        assertEquals(0L, snapshot.jitterMs)
        assertTrue(snapshot.isSynced)
        assertEquals(3_500L, synchronizer.localToHostMs(1_000L))
        assertEquals(1_000L, synchronizer.hostToLocalMs(3_500L))
    }

    @Test
    fun bleRecommendedBurstCountIsSevenAndComputesJitter() = runTest {
        val clock = FakeSyncClock(currentMs = 500L)
        val plans = listOf(
            LatencyPlan(clientToHostMs = 10L, hostProcessingMs = 2L, hostToClientMs = 14L), // offset +1000 - 2 = 998, rtt = 24
            LatencyPlan(clientToHostMs = 14L, hostProcessingMs = 2L, hostToClientMs = 10L), // offset 1002, rtt = 24
            LatencyPlan(clientToHostMs = 12L, hostProcessingMs = 2L, hostToClientMs = 12L), // offset 1000, rtt = 24
            LatencyPlan(clientToHostMs = 150L, hostProcessingMs = 2L, hostToClientMs = 20L), // outlier
            LatencyPlan(clientToHostMs = 11L, hostProcessingMs = 2L, hostToClientMs = 11L), // offset 1000, rtt = 22
            LatencyPlan(clientToHostMs = 20L, hostProcessingMs = 2L, hostToClientMs = 160L), // outlier
            LatencyPlan(clientToHostMs = 13L, hostProcessingMs = 2L, hostToClientMs = 13L), // offset 1000, rtt = 26
        )
        val transport = FakePingPongTransport(
            kind = TransportKind.LOCAL_BLE,
            guestClock = clock,
            trueHostOffsetMs = 1_000L,
            plans = plans,
        )
        val synchronizer = NtpClockSynchronizer(
            transport = transport,
            clock = clock,
            interPingDelayMs = 0L,
        )

        assertEquals(ClockSynchronizer.DEFAULT_BLE_BURST_COUNT, synchronizer.recommendedBurstCount())
        val snapshot = synchronizer.runBurstSync(synchronizer.recommendedBurstCount())

        assertEquals(7, transport.sentPings)
        assertEquals(7, snapshot.sampleCount)
        assertEquals(5, snapshot.keptSampleCount)
        assertEquals(1_000L, snapshot.offsetMs)
        assertEquals(2L, snapshot.jitterMs)
    }
}
