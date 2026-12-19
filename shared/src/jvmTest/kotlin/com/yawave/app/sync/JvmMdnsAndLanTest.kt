package com.yawave.app.sync

import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.HotspotJoinResult
import com.yawave.app.sync.discovery.PlatformHotspotController
import com.yawave.app.sync.discovery.PlatformMdnsDiscovery
import com.yawave.app.sync.discovery.resolveActiveLanIpAddress
import com.yawave.app.sync.discovery.selectActiveLanInterface
import com.yawave.app.sync.protocol.SyncInvitePayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class JvmMdnsAndLanTest {

    @Test
    fun lanResolverNeverReturnsLoopbackAndMatchesSelectedInterface() {
        val selected = selectActiveLanInterface()
        val ip = resolveActiveLanIpAddress()

        assertEquals(selected?.second?.hostAddress, ip)
        if (selected != null && ip != null) {
            assertNotEquals("127.0.0.1", ip)
            assertFalse(ip.startsWith("127."))
            assertFalse(selected.first.isLoopback)
            assertFalse(selected.first.isVirtual)
            assertFalse(selected.first.isPointToPoint)
            assertTrue(selected.first.isUp)
        }
    }

    @Test
    fun jvmHotspotControllerReportsUnsupportedAndReturnsWifiQrFallback() = runTest {
        val controller = PlatformHotspotController()
        assertFalse(controller.canStartProgrammaticHotspot)
        assertFalse(controller.canJoinHotspotProgrammatically)

        val hostResult = controller.startLocalOnlyHotspot()
        assertTrue(hostResult.isFailure)

        val joinResult = controller.joinHotspot(
            ssid = "YaWave;Test",
            passphrase = "pass,word",
        )
        assertEquals(
            HotspotJoinResult.FallbackRequired(
                reason = HotspotFallbackReason.PlatformUnsupported,
                wifiQrPayload = SyncInvitePayload.buildWifiQrString(
                    ssid = "YaWave;Test",
                    passphrase = "pass,word",
                ),
            ),
            joinResult,
        )
    }

    @Test
    fun jvmMdnsDiscoveryReportsSupported() {
        val discovery = PlatformMdnsDiscovery()
        assertTrue(discovery.isSupported)
    }
}
