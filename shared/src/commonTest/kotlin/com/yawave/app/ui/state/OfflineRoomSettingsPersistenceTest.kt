package com.yawave.app.ui.state

import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OfflineRoomSettingsPersistenceTest {

    @Test
    fun persistedSettingsDefaultsAreSafe() {
        val defaults = PersistedSettings()
        assertFalse(defaults.offlineRoomEnabled)
        assertEquals(OfflineRoomTransportMode.WIFI.name, defaults.offlineRoomTransportMode)
        assertEquals(GuestPlaybackPermissions(), defaults.offlineRoomGuestPermissions)
        assertEquals(0L, defaults.offlineRoomBluetoothOffsetMs)
        assertEquals(OfflineRoomTransportMode.WIFI, defaults.parsedOfflineRoomTransportMode(isMobile = true))
        assertEquals(OfflineRoomTransportMode.WIFI, defaults.parsedOfflineRoomTransportMode(isMobile = false))
    }

    @Test
    fun jsonRoundTripPreservesOfflineRoomSettings() {
        val permissions = GuestPlaybackPermissions(
            pausePlay = GuestPermissionMode.ALLOW,
            seek = GuestPermissionMode.DENY,
            skip = GuestPermissionMode.ASK,
            queue = GuestPermissionMode.ALLOW,
        )
        val original = PersistedSettings(
            offlineRoomEnabled = true,
            offlineRoomTransportMode = OfflineRoomTransportMode.BLE.name,
            offlineRoomGuestPermissions = permissions,
            offlineRoomBluetoothOffsetMs = 140L,
        )

        val encoded = PersistedSettings.encode(original)
        val decoded = PersistedSettings.decodeOrDefault(encoded)

        assertEquals(true, decoded.offlineRoomEnabled)
        assertEquals(OfflineRoomTransportMode.BLE.name, decoded.offlineRoomTransportMode)
        assertEquals(permissions, decoded.offlineRoomGuestPermissions)
        assertEquals(140L, decoded.offlineRoomBluetoothOffsetMs)
        assertEquals(OfflineRoomTransportMode.BLE, decoded.parsedOfflineRoomTransportMode(isMobile = true))
        assertEquals(OfflineRoomTransportMode.WIFI, decoded.parsedOfflineRoomTransportMode(isMobile = false))
    }

    @Test
    fun normalizedClampsBluetoothOffsetAndFallsBackInvalidTransportMode() {
        val tooLow = PersistedSettings(
            offlineRoomTransportMode = "INVALID_MODE",
            offlineRoomBluetoothOffsetMs = -999L,
        ).normalized()
        assertEquals(OfflineRoomTransportMode.WIFI.name, tooLow.offlineRoomTransportMode)
        assertEquals(-300L, tooLow.offlineRoomBluetoothOffsetMs)

        val tooHigh = PersistedSettings(
            offlineRoomTransportMode = "",
            offlineRoomBluetoothOffsetMs = 750L,
        ).normalized()
        assertEquals(OfflineRoomTransportMode.WIFI.name, tooHigh.offlineRoomTransportMode)
        assertEquals(300L, tooHigh.offlineRoomBluetoothOffsetMs)
    }

    @Test
    fun effectiveTransportForcesWifiOnDesktopForBleAndPreservesRemoteOnBoth() {
        assertEquals(
            OfflineRoomTransportMode.WIFI,
            effectiveOfflineRoomTransport(OfflineRoomTransportMode.WIFI, isMobile = true),
        )
        assertEquals(
            OfflineRoomTransportMode.BLE,
            effectiveOfflineRoomTransport(OfflineRoomTransportMode.BLE, isMobile = true),
        )
        assertEquals(
            OfflineRoomTransportMode.REMOTE,
            effectiveOfflineRoomTransport(OfflineRoomTransportMode.REMOTE, isMobile = true),
        )
        assertEquals(
            OfflineRoomTransportMode.WIFI,
            effectiveOfflineRoomTransport(OfflineRoomTransportMode.WIFI, isMobile = false),
        )
        assertEquals(
            OfflineRoomTransportMode.WIFI,
            effectiveOfflineRoomTransport(OfflineRoomTransportMode.BLE, isMobile = false),
        )
        assertEquals(
            OfflineRoomTransportMode.REMOTE,
            effectiveOfflineRoomTransport(OfflineRoomTransportMode.REMOTE, isMobile = false),
        )
    }

    @Test
    fun devSyncRelaySettingsRoundTripAndTrim() {
        val original = PersistedSettings(
            offlineRoomTransportMode = OfflineRoomTransportMode.REMOTE.name,
            devSyncRelayUrl = "  https://relay.example.org/sync  ",
            devSyncRelayApiKey = "  key-123  ",
        )
        val decoded = PersistedSettings.decodeOrDefault(PersistedSettings.encode(original))
        assertEquals(OfflineRoomTransportMode.REMOTE.name, decoded.offlineRoomTransportMode)
        assertEquals(OfflineRoomTransportMode.REMOTE, decoded.parsedOfflineRoomTransportMode(isMobile = false))
        assertEquals("https://relay.example.org/sync", decoded.devSyncRelayUrl)
        assertEquals("key-123", decoded.devSyncRelayApiKey)
    }

    @Test
    fun guestPlaybackPermissionsMapsEveryActionKind() {
        val perms = GuestPlaybackPermissions(
            pausePlay = GuestPermissionMode.ALLOW,
            seek = GuestPermissionMode.DENY,
            skip = GuestPermissionMode.ASK,
            queue = GuestPermissionMode.DENY,
        )
        assertEquals(GuestPermissionMode.ALLOW, perms.modeFor(GuestActionKind.PLAY))
        assertEquals(GuestPermissionMode.ALLOW, perms.modeFor(GuestActionKind.PAUSE))
        assertEquals(GuestPermissionMode.DENY, perms.modeFor(GuestActionKind.SEEK))
        assertEquals(GuestPermissionMode.ASK, perms.modeFor(GuestActionKind.SKIP_NEXT))
        assertEquals(GuestPermissionMode.ASK, perms.modeFor(GuestActionKind.SKIP_PREV))
        assertEquals(GuestPermissionMode.DENY, perms.modeFor(GuestActionKind.PLAY_TRACK))
        assertEquals(GuestPermissionMode.DENY, perms.modeFor(GuestActionKind.PLAY_NEXT))
        assertEquals(GuestPermissionMode.DENY, perms.modeFor(GuestActionKind.APPEND_QUEUE))
        assertEquals(GuestPermissionMode.DENY, perms.modeFor(GuestActionKind.SELECT_QUEUE_INDEX))
    }
}
