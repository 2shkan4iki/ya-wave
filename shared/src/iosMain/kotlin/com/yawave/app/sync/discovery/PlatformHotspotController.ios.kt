@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.sync.discovery

import com.yawave.app.sync.protocol.SyncInvitePayload
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSBundle
import platform.NetworkExtension.NEHotspotConfiguration
import platform.NetworkExtension.NEHotspotConfigurationErrorAlreadyAssociated
import platform.NetworkExtension.NEHotspotConfigurationErrorUserDenied
import platform.NetworkExtension.NEHotspotConfigurationManager

actual class PlatformHotspotController actual constructor() {
    actual val canStartProgrammaticHotspot: Boolean = false

    actual val canJoinHotspotProgrammatically: Boolean
        get() = (NSBundle.mainBundle.objectForInfoDictionaryKey("YaWaveHotspotCapabilityEnabled") as? String) == "YES"

    actual suspend fun startLocalOnlyHotspot(): Result<LocalHotspotInfo> =
        Result.failure(UnsupportedOperationException("iOS does not support programmatic hotspot creation"))

    actual suspend fun stopLocalOnlyHotspot() {
        // No-op on iOS
    }

    actual suspend fun joinHotspot(ssid: String, passphrase: String): HotspotJoinResult {
        val wifiQr = SyncInvitePayload.buildWifiQrString(ssid = ssid, passphrase = passphrase)
        if (!canJoinHotspotProgrammatically) {
            return HotspotJoinResult.FallbackRequired(
                reason = HotspotFallbackReason.EntitlementUnavailable,
                wifiQrPayload = wifiQr,
            )
        }

        val config = NEHotspotConfiguration(
            sSID = ssid,
            passphrase = passphrase,
            isWEP = false,
        ).apply {
            joinOnce = false
        }

        return suspendCancellableCoroutine { cont ->
            var resumed = false
            NEHotspotConfigurationManager.sharedManager.applyConfiguration(config) { error ->
                if (resumed || !cont.isActive) return@applyConfiguration
                resumed = true
                val result = when {
                    error == null -> HotspotJoinResult.Connected
                    error.code == NEHotspotConfigurationErrorAlreadyAssociated || error.code == 13L ->
                        HotspotJoinResult.Connected
                    error.code == NEHotspotConfigurationErrorUserDenied || error.code == 7L ->
                        HotspotJoinResult.UserDenied
                    else -> HotspotJoinResult.FallbackRequired(
                        reason = HotspotFallbackReason.PermissionOrSystemError,
                        wifiQrPayload = wifiQr,
                    )
                }
                cont.resume(result)
            }
        }
    }

    actual suspend fun leaveHotspot(ssid: String) {
        if (canJoinHotspotProgrammatically) {
            NEHotspotConfigurationManager.sharedManager.removeConfigurationForSSID(ssid)
        }
    }
}
