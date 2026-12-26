package com.yawave.app.sync

import com.yawave.app.sync.discovery.HotspotFallbackReason
import com.yawave.app.sync.discovery.HotspotJoinResult
import com.yawave.app.sync.discovery.MdnsServiceInfo
import com.yawave.app.sync.discovery.PlatformHotspotController
import com.yawave.app.sync.discovery.PlatformMdnsDiscovery
import com.yawave.app.sync.discovery.hostCapabilities
import com.yawave.app.sync.discovery.resolveActiveLanIpAddress
import com.yawave.app.sync.discovery.selectActiveLanInterface
import com.yawave.app.sync.discovery.selectActiveLanInterfaces
import com.yawave.app.sync.discovery.txtValue
import com.yawave.app.sync.protocol.SyncInvitePayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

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

    @Test
    fun lanInterfacesListMatchesBestSelectionAndIsDistinctByIp() {
        val all = selectActiveLanInterfaces()
        val best = selectActiveLanInterface()
        assertEquals(best?.second?.hostAddress, all.firstOrNull()?.second?.hostAddress)
        val ips = all.map { it.second.hostAddress }
        assertEquals(ips.distinct(), ips)
        all.forEach { (iface, addr) ->
            assertFalse(addr.isLoopbackAddress)
            assertFalse(addr.isLinkLocalAddress)
            assertFalse(iface.isLoopback)
            assertFalse(iface.isVirtual)
            assertFalse(iface.isPointToPoint)
            assertTrue(iface.isUp)
        }
    }

    @Test
    fun mdnsTxtValueAndCapabilitiesAreCaseInsensitive() {
        val info = MdnsServiceInfo(
            serviceName = "YaWave-room-1",
            host = "192.168.1.10",
            port = 12345,
            txtRecords = mapOf(
                "roomid" to "room-1",
                "TOKEN" to "abcdef",
                "Platform" to "android",
                "VER" to "1",
                "minver" to "1",
                "COMPAT" to "or1-compat1",
            ),
        )
        assertEquals("room-1", info.txtValue("roomId"))
        assertEquals("abcdef", info.txtValue("token"))
        assertEquals("android", info.txtValue("platform"))
        val caps = info.hostCapabilities()
        assertEquals(1, caps.roomVersion)
        assertEquals(1, caps.minCompatibleVersion)
        assertEquals("or1-compat1", caps.compatibilityTag)
    }

    @Test
    fun jvmMdnsDiscoversRegisteredServiceWithToken() = runBlocking {
        if (selectActiveLanInterfaces().isEmpty()) return@runBlocking
        val serviceName = "YaWave-test-${System.nanoTime().toString(36)}"
        val publisher = PlatformMdnsDiscovery()
        val browser = PlatformMdnsDiscovery()
        try {
            publisher.registerService(
                serviceName = serviceName,
                port = 45679,
                txtRecords = mapOf(
                    "roomId" to "room-test",
                    "token" to "deadbeef01234567",
                    "platform" to "desktop",
                    "ver" to "1",
                    "minVer" to "1",
                    "compat" to "or1-compat1",
                ),
            )
            val found = withTimeoutOrNull(8_000L) {
                browser.discoverServices()
                    .filter { list -> list.any { it.serviceName == serviceName } }
                    .first()
            }
            val service = found?.firstOrNull { it.serviceName == serviceName }
            assertTrue(service != null, "Expected mDNS browser to discover $serviceName")
            assertEquals(45679, service.port)
            assertEquals("deadbeef01234567", service.txtValue("token"))
            assertEquals("room-test", service.txtValue("roomId"))
        } finally {
            publisher.unregisterService()
        }
    }
}
