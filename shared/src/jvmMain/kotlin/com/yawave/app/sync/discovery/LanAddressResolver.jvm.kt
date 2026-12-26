package com.yawave.app.sync.discovery

import java.net.Inet4Address
import java.net.NetworkInterface

private val EXCLUDED_NAME_PREFIXES = listOf(
    "docker",
    "veth",
    "br-",
    "virbr",
    "tun",
    "tap",
    "utun",
    "wg",
    "tailscale",
    "zt",
    "vmnet",
    "vboxnet",
    "ham",
    "cni",
    "flannel",
    "podman",
    "lo",
)

private val EXCLUDED_DISPLAY_KEYWORDS = listOf(
    "loopback",
    "virtual",
    "vmware",
    "virtualbox",
    "vbox",
    "hyper-v",
    "tailscale",
    "wireguard",
    "zerotier",
    "wintun",
    "tap-windows",
    "vethernet",
    "wsl",
    "radmin",
    "hamachi",
    "npcap",
    "bluetooth",
    "teredo",
    "isatap",
)

private val PREFERRED_LAN_PREFIXES = listOf(
    "wlan",
    "wlp",
    "en",
    "eth",
    "enp",
)

private data class LanCandidate(
    val networkInterface: NetworkInterface,
    val address: Inet4Address,
    val score: Int,
)

fun selectActiveLanInterfaces(): List<Pair<NetworkInterface, Inet4Address>> {
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
    val candidates = ArrayList<LanCandidate>()

    while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        val isActivePhysical = runCatching {
            iface.isUp && !iface.isLoopback && !iface.isVirtual && !iface.isPointToPoint
        }.getOrDefault(false)
        if (!isActivePhysical) continue

        val nameLower = iface.name.orEmpty().lowercase()
        val displayLower = iface.displayName.orEmpty().lowercase()
        if (EXCLUDED_NAME_PREFIXES.any { nameLower.startsWith(it) }) continue
        if (EXCLUDED_DISPLAY_KEYWORDS.any { displayLower.contains(it) }) continue

        val isPreferredName = PREFERRED_LAN_PREFIXES.any { nameLower.startsWith(it) }
        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr !is Inet4Address) continue
            if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) continue

            val score = (if (addr.isSiteLocalAddress) 100 else 10) +
                (if (isPreferredName) 20 else 0) +
                (if (nameLower.startsWith("wlan") || nameLower.startsWith("wlp")) 5 else 0)
            candidates += LanCandidate(iface, addr, score)
        }
    }

    return candidates
        .sortedByDescending { it.score }
        .distinctBy { it.address.hostAddress }
        .map { it.networkInterface to it.address }
}

fun selectActiveLanInterface(): Pair<NetworkInterface, Inet4Address>? = selectActiveLanInterfaces().firstOrNull()

actual fun resolveActiveLanIpAddress(): String? = selectActiveLanInterface()?.second?.hostAddress

actual suspend fun ensureLocalNetworkPermission(): Boolean = true

actual suspend fun ensureBlePermissions(forHost: Boolean): SyncPermissionStatus = SyncPermissionStatus.Granted

actual fun isBlePermissionGranted(): Boolean = false

actual suspend fun ensureHotspotPermissions(): SyncPermissionStatus = SyncPermissionStatus.Granted

actual fun openAppSystemSettings(): Boolean = false
