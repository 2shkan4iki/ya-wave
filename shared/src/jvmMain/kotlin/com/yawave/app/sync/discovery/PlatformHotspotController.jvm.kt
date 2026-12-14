package com.yawave.app.sync.discovery

import com.yawave.app.sync.protocol.SyncInvitePayload

actual class PlatformHotspotController actual constructor() {
    actual val canStartProgrammaticHotspot: Boolean = false
    actual val canJoinHotspotProgrammatically: Boolean = false

    actual suspend fun startLocalOnlyHotspot(): Result<LocalHotspotInfo> =
        Result.failure(UnsupportedOperationException("Desktop uses existing LAN / Wi-Fi network"))

    actual suspend fun stopLocalOnlyHotspot() {
        // No-op on desktop
    }

    actual suspend fun joinHotspot(ssid: String, passphrase: String): HotspotJoinResult =
        HotspotJoinResult.FallbackRequired(
            reason = HotspotFallbackReason.PlatformUnsupported,
            wifiQrPayload = SyncInvitePayload.buildWifiQrString(ssid = ssid, passphrase = passphrase),
        )

    actual suspend fun leaveHotspot(ssid: String) {
        // No-op on desktop
    }
}
