package com.yawave.app.network.ynison

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.ProtectionEventKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class YnisonV2TransportTest {

    @Test
    fun defaultLadderAndJitterAndStabilityReset() {
        var now = 10_000L
        val policy = YnisonReconnectPolicy(
            safeModeProvider = { false },
            clock = { now },
            jitterProvider = { 100L },
        )

        // Default ladder: [0, 1_000, 5_000, 30_000], jitter only added when base > 0
        val d0 = assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
        assertEquals(0L, d0.delayMs)

        val d1 = assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
        assertEquals(1_100L, d1.delayMs)

        val d2 = assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
        assertEquals(5_100L, d2.delayMs)

        val d3 = assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
        assertEquals(30_100L, d3.delayMs)

        // Connected for >= 30s resets ladder back to 0
        policy.onConnected(now)
        now += 30_000L
        val afterStable = assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
        assertEquals(0L, afterStable.delayMs)
    }

    @Test
    fun safeModeLadderAndServerBackoffOverride() {
        val now = 50_000L
        val policy = YnisonReconnectPolicy(
            safeModeProvider = { true },
            clock = { now },
            jitterProvider = { 0L },
        )

        assertEquals(1_000L, assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now)).delayMs)
        assertEquals(5_000L, assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now)).delayMs)
        assertEquals(15_000L, assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now)).delayMs)
        assertEquals(60_000L, assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now)).delayMs)

        // Server backoff override takes precedence over local ladder
        policy.reset()
        val serverOverride = assertIs<YnisonReconnectDecision.Retry>(
            policy.onServerError(
                YnisonServerError(message = "busy", backoffMillis = listOf(2_500L, 7_500L)),
                now,
            ),
        )
        assertEquals(2_500L, serverOverride.delayMs)
    }

    @Test
    fun rebalanceImmediateOnceThenBackoffWithin60Seconds() {
        var now = 100_000L
        val policy = YnisonReconnectPolicy(
            clock = { now },
            jitterProvider = { 0L },
        )

        val first = assertIs<YnisonReconnectDecision.Retry>(
            policy.onServerError(YnisonServerError(message = "rebalance", ynisonErrorCode = "300100001"), now),
        )
        assertEquals(0L, first.delayMs)
        assertEquals("rebalance", first.reason)

        // Repeated within 60s uses backoff ladder (attempt 0 -> 0, attempt 1 -> 1000)
        now += 10_000L
        val second = assertIs<YnisonReconnectDecision.Retry>(
            policy.onServerError(YnisonServerError(message = "rebalance", ynisonErrorCode = "300100002"), now),
        )
        assertEquals("rebalance_repeated", second.reason)

        now += 5_000L
        val third = assertIs<YnisonReconnectDecision.Retry>(
            policy.onServerError(YnisonServerError(message = "rebalance", ynisonErrorCode = "300100001"), now),
        )
        assertEquals("rebalance_repeated", third.reason)
        assertEquals(1_000L, third.delayMs)

        // After 60s window expires, immediate retry allowed again
        now += 61_000L
        val fourth = assertIs<YnisonReconnectDecision.Retry>(
            policy.onServerError(YnisonServerError(message = "rebalance", ynisonErrorCode = "300100001"), now),
        )
        assertEquals(0L, fourth.delayMs)
        assertEquals("rebalance", fourth.reason)
    }

    @Test
    fun terminalErrorsAndNonTerminalV1Fallback() {
        val now = 200_000L
        val policy = YnisonReconnectPolicy(clock = { now }, jitterProvider = { 0L })

        // Non-terminal V1 fallback continues without reconnect
        val v1 = YnisonServerError(
            message = "v1 active",
            grpcCode = 9,
            ynisonErrorCode = "400090004",
            contractCode = "CONTRACT_V1_FALLBACK_REQUIRED",
            reason = "ACTIVE_DEVICE_USES_V1",
            commandApplied = false,
        )
        assertIs<YnisonReconnectDecision.ContinueWithoutReconnect>(policy.onServerError(v1, now))

        // Device displaced -> Stop
        val displaced = assertIs<YnisonReconnectDecision.Stop>(
            policy.onServerError(YnisonServerError(message = "displaced", ynisonErrorCode = "400090001"), now),
        )
        assertEquals(YnisonStopReason.DEVICE_DISPLACED, displaced.reason)

        // Protocol unsupported -> Stop
        val unsupported = assertIs<YnisonReconnectDecision.Stop>(
            policy.onServerError(YnisonServerError(message = "unsupported", grpcCode = 9, ynisonErrorCode = "400090005"), now),
        )
        assertEquals(YnisonStopReason.PROTOCOL_UNSUPPORTED, unsupported.reason)

        // Unauthorized -> Stop and stays stopped until token changes
        val unauth = assertIs<YnisonReconnectDecision.Stop>(
            policy.onServerError(YnisonServerError(message = "unauth", httpCode = 401), now),
        )
        assertEquals(YnisonStopReason.UNAUTHORIZED, unauth.reason)
        assertTrue(policy.isUnauthorizedStopped)
        assertIs<YnisonReconnectDecision.Stop>(policy.onDisconnect(now))

        policy.onTokenChanged()
        assertFalse(policy.isUnauthorizedStopped)
        assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
    }

    @Test
    fun goAwayAndApiProtectionGuardEnforcedAsMinimumDelay() {
        var now = 500_000L
        val guard = ApiProtectionGuard(nowMs = { now })
        val policy = YnisonReconnectPolicy(
            protectionGuard = guard,
            clock = { now },
            jitterProvider = { 0L },
        )

        // Go-away 25s overrides 0ms immediate retry
        val goAway = assertIs<YnisonReconnectDecision.Retry>(
            policy.onServerError(YnisonServerError(message = "go away", goAwaySeconds = 25L), now),
        )
        assertEquals(25_000L, goAway.delayMs)

        // ApiProtectionGuard cooldown of 45s enforces >= 45s delay
        guard.restorePersistedCooldown(untilEpochMs = now + 45_000L, kind = ProtectionEventKind.RateLimited)
        val guarded = assertIs<YnisonReconnectDecision.Retry>(policy.onDisconnect(now))
        assertEquals(45_000L, guarded.delayMs)
    }

    @Test
    fun connectorPassesKeepAlivePingIntervalToStateClientFactory() = runTest {
        val observedPingIntervals = mutableListOf<Long>()
        val connector = KtorYnisonV2Connector(
            clientFactory = { pingMs ->
                observedPingIntervals.add(pingMs)
                throw IllegalStateException("stop-after-client-factory")
            },
            redirectFetcher = { _, _ ->
                YnisonRedirectResponse(
                    host = "ynison.music.yandex.ru",
                    redirectTicket = "tk-1",
                    sessionId = 42L,
                    keepAliveParams = YnisonKeepAliveParams(
                        keepAliveTimeSeconds = 15,
                        keepAliveTimeoutSeconds = 10,
                    ),
                )
            },
        )

        val profile = YnisonDeviceProfile(
            deviceId = "dev-ping",
            title = "Ping Test",
            type = YnisonDeviceType.WEB_DESKTOP,
        )
        assertFailsWith<IllegalStateException> {
            connector.connect("test-token", profile)
        }
        assertEquals(listOf(15_000L), observedPingIntervals)

        // Zero/negative keep_alive_time_seconds clamps to 1_000ms
        observedPingIntervals.clear()
        val clampedConnector = KtorYnisonV2Connector(
            clientFactory = { pingMs ->
                observedPingIntervals.add(pingMs)
                throw IllegalStateException("stop-after-client-factory")
            },
            redirectFetcher = { _, _ ->
                YnisonRedirectResponse(
                    host = "ynison.music.yandex.ru",
                    redirectTicket = "tk-2",
                    sessionId = 43L,
                    keepAliveParams = YnisonKeepAliveParams(
                        keepAliveTimeSeconds = 0,
                        keepAliveTimeoutSeconds = 5,
                    ),
                )
            },
        )
        assertFailsWith<IllegalStateException> {
            clampedConnector.connect("test-token", profile)
        }
        assertEquals(listOf(1_000L), observedPingIntervals)
    }
}
