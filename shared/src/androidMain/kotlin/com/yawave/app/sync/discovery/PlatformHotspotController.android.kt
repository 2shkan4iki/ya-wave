package com.yawave.app.sync.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

actual class PlatformHotspotController actual constructor() {
    actual val canStartProgrammaticHotspot: Boolean = true
    actual val canJoinHotspotProgrammatically: Boolean = true

    @Volatile
    private var activeReservation: WifiManager.LocalOnlyHotspotReservation? = null

    private val activeNetworkCallback = AtomicReference<ConnectivityManager.NetworkCallback?>(null)

    actual suspend fun startLocalOnlyHotspot(): Result<LocalHotspotInfo> {
        when (ensureHotspotPermissions()) {
            SyncPermissionStatus.Granted -> Unit
            SyncPermissionStatus.Denied -> return Result.failure(
                SyncPermissionRequiredException(
                    "Нужен доступ к устройствам поблизости для запуска точки доступа.",
                    requiresSettings = false,
                ),
            )
            SyncPermissionStatus.PermanentlyDenied -> return Result.failure(
                SyncPermissionRequiredException(
                    "Доступ к устройствам поблизости запрещён. Разрешите его в настройках приложения.",
                    requiresSettings = true,
                ),
            )
        }
        val context = PlatformAssetStorage.contextOrNull()?.applicationContext
            ?: return Result.failure(IllegalStateException("Android application context is not initialized"))
        val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return Result.failure(IllegalStateException("WifiManager service unavailable"))

        stopLocalOnlyHotspot()

        val reservationResult = suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            val callback = object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                    activeReservation = reservation
                    if (finished.compareAndSet(false, true)) {
                        cont.resume(Result.success(reservation))
                    } else {
                        runCatching { reservation.close() }
                    }
                }

                override fun onStopped() {
                    activeReservation = null
                }

                override fun onFailed(reason: Int) {
                    activeReservation = null
                    if (finished.compareAndSet(false, true)) {
                        cont.resume(Result.failure(IllegalStateException("LocalOnlyHotspot failed with reason=$reason")))
                    }
                }
            }

            cont.invokeOnCancellation {
                if (finished.compareAndSet(false, true)) {
                    runCatching { activeReservation?.close() }
                    activeReservation = null
                }
            }

            try {
                wifiManager.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
            } catch (se: SecurityException) {
                if (finished.compareAndSet(false, true)) {
                    cont.resume(Result.failure(se))
                }
            } catch (t: Throwable) {
                if (finished.compareAndSet(false, true)) {
                    cont.resume(Result.failure(t))
                }
            }
        }

        val reservation = reservationResult.getOrElse { return Result.failure(it) }
        val (ssid, passphrase) = extractHotspotCredentials(reservation)
            ?: run {
                stopLocalOnlyHotspot()
                return Result.failure(IllegalStateException("LocalOnlyHotspot started without SSID or passphrase"))
            }

        var hostIp = resolveHotspotInterfaceIpAddress()
        if (hostIp == null) {
            repeat(8) {
                delay(50L)
                hostIp = resolveHotspotInterfaceIpAddress()
                if (hostIp != null) return@repeat
            }
        }
        val resolvedIp = hostIp ?: resolveActiveLanIpAddress() ?: DEFAULT_HOTSPOT_IP
        return Result.success(
            LocalHotspotInfo(
                ssid = ssid,
                passphrase = passphrase,
                hostIp = resolvedIp,
            )
        )
    }

    actual suspend fun stopLocalOnlyHotspot() {
        val reservation = activeReservation
        activeReservation = null
        if (reservation != null) {
            withContext(Dispatchers.IO) {
                runCatching { reservation.close() }
            }
        }
    }

    actual suspend fun joinHotspot(ssid: String, passphrase: String): HotspotJoinResult {
        val wifiQr = SyncInvitePayload.buildWifiQrString(ssid = ssid, passphrase = passphrase)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return HotspotJoinResult.FallbackRequired(
                reason = HotspotFallbackReason.PlatformUnsupported,
                wifiQrPayload = wifiQr,
            )
        }
        val context = PlatformAssetStorage.contextOrNull()?.applicationContext
            ?: return HotspotJoinResult.FallbackRequired(
                reason = HotspotFallbackReason.PermissionOrSystemError,
                wifiQrPayload = wifiQr,
            )
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return HotspotJoinResult.FallbackRequired(
                reason = HotspotFallbackReason.PermissionOrSystemError,
                wifiQrPayload = wifiQr,
            )

        releaseNetworkCallback(connectivityManager)
        return requestWifiNetworkQ(connectivityManager, ssid, passphrase, wifiQr)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun requestWifiNetworkQ(
        connectivityManager: ConnectivityManager,
        ssid: String,
        passphrase: String,
        wifiQr: String,
    ): HotspotJoinResult = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(passphrase)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching { connectivityManager.bindProcessToNetwork(network) }
                if (finished.compareAndSet(false, true)) {
                    cont.resume(HotspotJoinResult.Connected)
                }
            }

            override fun onUnavailable() {
                releaseNetworkCallback(connectivityManager, expectedCallback = this)
                if (finished.compareAndSet(false, true)) {
                    cont.resume(HotspotJoinResult.UserDenied)
                }
            }

            override fun onLost(network: Network) {
                releaseNetworkCallback(connectivityManager, expectedCallback = this)
            }
        }

        activeNetworkCallback.set(callback)
        cont.invokeOnCancellation {
            if (finished.compareAndSet(false, true)) {
                releaseNetworkCallback(connectivityManager, expectedCallback = callback)
            }
        }

        try {
            connectivityManager.requestNetwork(request, callback)
        } catch (_: SecurityException) {
            releaseNetworkCallback(connectivityManager, expectedCallback = callback)
            if (finished.compareAndSet(false, true)) {
                cont.resume(
                    HotspotJoinResult.FallbackRequired(
                        reason = HotspotFallbackReason.PermissionOrSystemError,
                        wifiQrPayload = wifiQr,
                    )
                )
            }
        } catch (_: Throwable) {
            releaseNetworkCallback(connectivityManager, expectedCallback = callback)
            if (finished.compareAndSet(false, true)) {
                cont.resume(
                    HotspotJoinResult.FallbackRequired(
                        reason = HotspotFallbackReason.PermissionOrSystemError,
                        wifiQrPayload = wifiQr,
                    )
                )
            }
        }
    }

    actual suspend fun leaveHotspot(ssid: String) {
        val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        withContext(Dispatchers.IO) {
            releaseNetworkCallback(connectivityManager)
        }
    }

    private fun releaseNetworkCallback(
        connectivityManager: ConnectivityManager,
        expectedCallback: ConnectivityManager.NetworkCallback? = null,
    ) {
        val callback = if (expectedCallback != null) {
            if (activeNetworkCallback.compareAndSet(expectedCallback, null)) expectedCallback else null
        } else {
            activeNetworkCallback.getAndSet(null)
        }
        if (callback != null) {
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
            runCatching { connectivityManager.bindProcessToNetwork(null) }
        } else if (expectedCallback == null) {
            runCatching { connectivityManager.bindProcessToNetwork(null) }
        }
    }

    private fun extractHotspotCredentials(
        reservation: WifiManager.LocalOnlyHotspotReservation,
    ): Pair<String, String>? {
        val rawSsid: String?
        val rawPassphrase: String?
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val softAp = reservation.softApConfiguration
            rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                softAp?.wifiSsid?.bytes?.decodeToString()?.takeIf { it.isNotEmpty() }
                    ?: @Suppress("DEPRECATION") softAp?.ssid
            } else {
                @Suppress("DEPRECATION")
                softAp?.ssid
            }
            rawPassphrase = softAp?.passphrase
        } else {
            @Suppress("DEPRECATION")
            val wifiConfig = reservation.wifiConfiguration
            @Suppress("DEPRECATION")
            rawSsid = wifiConfig?.SSID
            @Suppress("DEPRECATION")
            rawPassphrase = wifiConfig?.preSharedKey
        }
        val ssid = rawSsid?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() } ?: return null
        val passphrase = rawPassphrase?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() } ?: return null
        return ssid to passphrase
    }

    private companion object {
        const val DEFAULT_HOTSPOT_IP = "192.168.43.1"
    }
}
