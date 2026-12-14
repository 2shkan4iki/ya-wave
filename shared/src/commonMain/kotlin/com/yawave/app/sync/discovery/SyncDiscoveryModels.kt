package com.yawave.app.sync.discovery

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

expect fun resolveActiveLanIpAddress(): String?
