package com.yawave.app.sync.discovery

import java.net.Inet4Address
import java.net.NetworkInterface

private val EXCLUDED_ANDROID_PREFIXES = listOf(
    "tun",
    "tap",
    "ppp",
    "rmnet",
    "ccmni",
    "pdp",
    "veth",
    "docker",
    "lo",
    "dummy",
    "sit",
    "ip6tnl",
    "wg",
    "tailscale",
    "zt",
)

private fun scoreAndroidInterface(nameLower: String, addr: Inet4Address): Int {
    val base = if (addr.isSiteLocalAddress) 100 else 10
    val ifaceBonus = when {
        nameLower.startsWith("ap") || nameLower.startsWith("swlan") -> 60
        nameLower.startsWith("wlan") -> 50
        nameLower.startsWith("eth") -> 30
        nameLower.startsWith("p2p") -> 20
        else -> 0
    }
    return base + ifaceBonus
}

internal fun resolveHotspotInterfaceIpAddress(): String? {
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
    while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        val isActive = runCatching {
            iface.isUp && !iface.isLoopback && !iface.isVirtual && !iface.isPointToPoint
        }.getOrDefault(false)
        if (!isActive) continue

        val nameLower = iface.name.orEmpty().lowercase()
        if (!nameLower.startsWith("ap") && !nameLower.startsWith("swlan")) continue

        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr is Inet4Address && addr.isSiteLocalAddress && !addr.isLoopbackAddress) {
                return addr.hostAddress
            }
        }
    }
    return null
}

actual fun resolveActiveLanIpAddress(): String? {
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
    var bestIp: String? = null
    var bestScore = Int.MIN_VALUE

    while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        val isActive = runCatching {
            iface.isUp && !iface.isLoopback && !iface.isVirtual && !iface.isPointToPoint
        }.getOrDefault(false)
        if (!isActive) continue

        val nameLower = iface.name.orEmpty().lowercase()
        if (EXCLUDED_ANDROID_PREFIXES.any { nameLower.startsWith(it) }) continue

        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr !is Inet4Address) continue
            if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) continue

            val score = scoreAndroidInterface(nameLower, addr)
            if (score > bestScore) {
                bestScore = score
                bestIp = addr.hostAddress
            }
        }
    }
    return bestIp
}
