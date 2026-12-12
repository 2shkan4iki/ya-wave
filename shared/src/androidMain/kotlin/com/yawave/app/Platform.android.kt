package com.yawave.app

import android.app.UiModeManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.state.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidPlatform : Platform {
    override val name: String = "Android ${Build.VERSION.SDK_INT}"
    override val isAndroid: Boolean = true
}

actual fun getPlatform(): Platform = AndroidPlatform()

actual fun createPlatformConnectivityMonitor(): PlatformConnectivityMonitor {
    val context = PlatformAssetStorage.contextOrNull()
        ?: return FixedConnectivityMonitor(networkAvailable = false)
    return AndroidConnectivityMonitor(context.getSystemService(ConnectivityManager::class.java))
}

private class AndroidConnectivityMonitor(
    private val connectivityManager: ConnectivityManager,
) : PlatformConnectivityMonitor {
    private val _networkAvailable = MutableStateFlow(hasValidatedNetwork())
    override val networkAvailable = _networkAvailable.asStateFlow()
    private var callback: ConnectivityManager.NetworkCallback? = null

    override fun start() {
        if (callback != null) return
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
        }
        callback = networkCallback
        _networkAvailable.value = hasValidatedNetwork()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        } else {
            connectivityManager.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                networkCallback,
            )
        }
    }

    override fun stop() {
        val registered = callback ?: return
        callback = null
        runCatching { connectivityManager.unregisterNetworkCallback(registered) }
    }

    private fun refresh() {
        _networkAvailable.value = hasValidatedNetwork()
    }

    private fun hasValidatedNetwork(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
    }
}

private class FixedConnectivityMonitor(networkAvailable: Boolean) : PlatformConnectivityMonitor {
    override val networkAvailable = MutableStateFlow(networkAvailable).asStateFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

actual fun applyPlatformTheme(mode: ThemeMode) {
    val appCompatMode = when (mode) {
        ThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        ThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
        ThemeMode.Dark -> AppCompatDelegate.MODE_NIGHT_YES
    }
    AppCompatDelegate.setDefaultNightMode(appCompatMode)

    // Android 12+ also exposes the app theme to the system splash screen and IME.
    // Leave System mode to AppCompat's FOLLOW_SYSTEM handling so it tracks manual
    // system theme changes instead of pinning the current mode in UiModeManager.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && mode != ThemeMode.System) {
        val uiModeManager = PlatformAssetStorage.contextOrNull()
            ?.getSystemService(UiModeManager::class.java)
            ?: return
        uiModeManager.setApplicationNightMode(
            if (mode == ThemeMode.Dark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO,
        )
    }
}
