@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.sync.discovery

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationAllowedAlways
import platform.CoreBluetooth.CBManagerAuthorizationDenied
import platform.CoreBluetooth.CBManagerAuthorizationRestricted
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_POINTOPOINT
import platform.posix.IFF_UP
import platform.posix.INET_ADDRSTRLEN
import platform.posix.sockaddr_in

private fun isPrivateIpv4(ip: String): Boolean {
    if (ip.startsWith("192.168.") || ip.startsWith("10.")) return true
    if (ip.startsWith("172.")) {
        val second = ip.substringAfter("172.").substringBefore('.').toIntOrNull() ?: return false
        return second in 16..31
    }
    return false
}

private fun isExcludedIosInterface(name: String): Boolean =
    name.startsWith("lo") ||
        name.startsWith("utun") ||
        name.startsWith("ipsec") ||
        name.startsWith("tun") ||
        name.startsWith("tap") ||
        name.startsWith("ppp") ||
        name.startsWith("pdp_ip")

private fun scoreIosInterface(name: String, ip: String): Int {
    val ifaceScore = when {
        name == "en0" -> 100
        name == "bridge100" -> 95
        name.startsWith("en") -> 80
        name.startsWith("bridge") -> 70
        else -> 10
    }
    val privateBonus = if (isPrivateIpv4(ip)) 50 else 0
    return ifaceScore + privateBonus
}

actual fun resolveActiveLanIpAddress(): String? = memScoped {
    val ifap = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(ifap.ptr) != 0) return@memScoped null

    var bestIp: String? = null
    var bestScore = Int.MIN_VALUE

    try {
        var cursor = ifap.value
        val addrBuf = allocArray<ByteVar>(INET_ADDRSTRLEN)
        while (cursor != null) {
            val ifa = cursor.pointed
            cursor = ifa.ifa_next

            val flags = ifa.ifa_flags
            val isUp = (flags and IFF_UP.toUInt()) != 0u
            val isLoopback = (flags and IFF_LOOPBACK.toUInt()) != 0u
            val isP2p = (flags and IFF_POINTOPOINT.toUInt()) != 0u
            if (!isUp || isLoopback || isP2p) continue

            val name = ifa.ifa_name?.toKString().orEmpty()
            if (name.isEmpty() || isExcludedIosInterface(name)) continue

            val addr = ifa.ifa_addr ?: continue
            if (addr.pointed.sa_family.toInt() != AF_INET) continue

            val sin = addr.reinterpret<sockaddr_in>()
            val ip = inet_ntop(
                AF_INET,
                sin.pointed.sin_addr.ptr,
                addrBuf,
                INET_ADDRSTRLEN.toUInt(),
            )?.toKString() ?: continue

            if (ip.startsWith("127.") || ip.startsWith("169.254.")) continue

            val score = scoreIosInterface(name, ip)
            if (score > bestScore) {
                bestScore = score
                bestIp = ip
            }
        }
    } finally {
        ifap.value?.let(::freeifaddrs)
    }

    bestIp
}

actual suspend fun ensureLocalNetworkPermission(): Boolean = true

actual suspend fun ensureBlePermissions(forHost: Boolean): SyncPermissionStatus =
    when (CBManager.authorization) {
        CBManagerAuthorizationDenied,
        CBManagerAuthorizationRestricted,
        -> SyncPermissionStatus.PermanentlyDenied
        else -> SyncPermissionStatus.Granted
    }

actual fun isBlePermissionGranted(): Boolean =
    CBManager.authorization == CBManagerAuthorizationAllowedAlways

actual suspend fun ensureHotspotPermissions(): SyncPermissionStatus = SyncPermissionStatus.Granted

actual fun openAppSystemSettings(): Boolean {
    val nsUrl = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return false
    val openAction = {
        UIApplication.sharedApplication.openURL(
            nsUrl,
            options = emptyMap<Any?, Any?>(),
            completionHandler = null,
        )
    }
    if (NSThread.isMainThread) {
        openAction()
    } else {
        dispatch_async(dispatch_get_main_queue(), openAction)
    }
    return true
}
