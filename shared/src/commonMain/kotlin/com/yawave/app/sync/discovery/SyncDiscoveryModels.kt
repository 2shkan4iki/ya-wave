package com.yawave.app.sync.discovery

import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomVersion

data class LocalHotspotInfo(
    val ssid: String,
    val passphrase: String,
    val hostIp: String,
)

enum class HotspotFallbackReason {
    EntitlementUnavailable,
    PermissionOrSystemError,
    PlatformUnsupported,
}

sealed interface HotspotJoinResult {
    data object Connected : HotspotJoinResult
    data object UserDenied : HotspotJoinResult
    data class FallbackRequired(
        val reason: HotspotFallbackReason,
        val wifiQrPayload: String,
    ) : HotspotJoinResult
}

data class MdnsServiceInfo(
    val serviceName: String,
    val host: String,
    val port: Int,
    val txtRecords: Map<String, String> = emptyMap(),
)

fun MdnsServiceInfo.txtValue(key: String): String? =
    txtRecords[key] ?: txtRecords.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

fun MdnsServiceInfo.hostCapabilities(): OfflineRoomCapabilities =
    OfflineRoomVersion.resolvePeerCapabilities(
        roomVersion = txtValue("ver")?.toIntOrNull(),
        minCompatibleVersion = txtValue("minVer")?.toIntOrNull(),
        compatibilityTag = txtValue("compat"),
    )

expect fun resolveActiveLanIpAddress(): String?

expect suspend fun ensureLocalNetworkPermission(): Boolean

enum class SyncPermissionStatus {
    Granted,
    Denied,
    PermanentlyDenied,
}

class SyncPermissionRequiredException(
    message: String,
    val requiresSettings: Boolean = false,
) : IllegalStateException(message)

expect suspend fun ensureBlePermissions(forHost: Boolean): SyncPermissionStatus

expect fun isBlePermissionGranted(): Boolean

expect suspend fun ensureHotspotPermissions(): SyncPermissionStatus

expect fun openAppSystemSettings(): Boolean
