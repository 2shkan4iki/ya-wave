package com.yawave.app

import android.app.KeyguardManager
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PowerManager
import androidx.appcompat.app.AppCompatDelegate
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.state.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connectivityManager.registerDefaultNetworkCallback(networkCallback)
            } else {
                connectivityManager.registerNetworkCallback(
                    NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                    networkCallback,
                )
            }
        }
        if (registered.isFailure) {
            callback = null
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

actual fun createPlatformScreenLockMonitor(): PlatformScreenLockMonitor {
    val context = PlatformAssetStorage.contextOrNull()?.applicationContext
        ?: return FixedScreenLockMonitor(locked = false)
    return AndroidScreenLockMonitor(context)
}

private class AndroidScreenLockMonitor(
    private val context: Context,
) : PlatformScreenLockMonitor {
    private val keyguardManager = context.getSystemService(KeyguardManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val _isScreenLocked = MutableStateFlow(evaluateScreenLocked())
    override val isScreenLocked: StateFlow<Boolean> = _isScreenLocked.asStateFlow()
    private var receiver: BroadcastReceiver? = null

    override fun isCurrentlyScreenLocked(): Boolean {
        val locked = evaluateScreenLocked()
        _isScreenLocked.value = locked
        return locked
    }

    override fun start() {
        if (receiver != null) return
        _isScreenLocked.value = evaluateScreenLocked()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> _isScreenLocked.value = true
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        _isScreenLocked.value = evaluateScreenLocked()
                    }
                }
            }
        }
        receiver = screenReceiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(screenReceiver, filter)
        }
    }

    override fun stop() {
        val registered = receiver ?: return
        receiver = null
        runCatching { context.unregisterReceiver(registered) }
    }

    private fun evaluateScreenLocked(): Boolean {
        val notInteractive = powerManager?.let { !it.isInteractive } ?: false
        val keyguardLocked = keyguardManager?.isKeyguardLocked ?: false
        return notInteractive || keyguardLocked
    }
}

private class FixedScreenLockMonitor(locked: Boolean) : PlatformScreenLockMonitor {
    override val isScreenLocked: StateFlow<Boolean> = MutableStateFlow(locked).asStateFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

@Volatile
private var lastAppliedThemeMode: ThemeMode? = null

actual fun applyPlatformTheme(mode: ThemeMode) {
    if (lastAppliedThemeMode == mode) return
    lastAppliedThemeMode = mode

    val appCompatMode = when (mode) {
        ThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        ThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
        ThemeMode.Dark -> AppCompatDelegate.MODE_NIGHT_YES
    }
    AppCompatDelegate.setDefaultNightMode(appCompatMode)

    // Android 12+ also exposes the app theme to the system splash screen and IME.
    // Reset to MODE_NIGHT_AUTO for System mode so returning from Light/Dark
    // stops pinning UiModeManager and tracks system theme changes again.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val uiModeManager = PlatformAssetStorage.contextOrNull()
            ?.getSystemService(UiModeManager::class.java)
            ?: return
        runCatching {
            uiModeManager.setApplicationNightMode(
                when (mode) {
                    ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
                    ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                    ThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
                },
            )
        }
    }
}
