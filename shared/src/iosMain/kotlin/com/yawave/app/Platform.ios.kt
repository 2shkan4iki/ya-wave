package com.yawave.app

import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.head
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSThread
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationProtectedDataDidBecomeAvailable
import platform.UIKit.UIApplicationProtectedDataWillBecomeUnavailable
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIDevice
import platform.UIKit.UIKeyboardAppearanceDark
import platform.UIKit.UIKeyboardAppearanceDefault
import platform.UIKit.UIKeyboardAppearanceLight
import platform.UIKit.UITextField
import platform.UIKit.UITextView
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowDidBecomeKeyNotification
import platform.UIKit.UIWindowScene
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

class IOSPlatform : Platform {
    override val name: String = UIDevice.currentDevice.systemName() + " " + UIDevice.currentDevice.systemVersion
    override val isIos: Boolean = true
}

object IosPlatformThemeBridge {
    private var onThemeModeChanged: ((ThemeMode) -> Unit)? = null

    val currentThemeMode: ThemeMode
        get() = IosPlatformAppearance.resolvedThemeMode()

    fun setOnThemeModeChanged(callback: ((ThemeMode) -> Unit)?) {
        onThemeModeChanged = callback
    }

    internal fun notifyThemeChanged(mode: ThemeMode) {
        onThemeModeChanged?.invoke(mode)
    }
}

internal object IosPlatformAppearance {
    var rootController: UIViewController? = null
    private var currentThemeMode: ThemeMode = ThemeMode.System
    private var hasResolvedThemeMode = false
    private var lastAppliedAppearanceMode: ThemeMode? = null
    private var observersRegistered = false
    private val observers = mutableListOf<Any>()

    fun resolvedThemeMode(): ThemeMode {
        if (!hasResolvedThemeMode) {
            currentThemeMode = createAppSettingsStorage().load().parsedThemeMode()
            hasResolvedThemeMode = true
        }
        return currentThemeMode
    }

    fun applyTheme(mode: ThemeMode) {
        if (NSThread.isMainThread) {
            applyThemeOnMain(mode)
        } else {
            dispatch_async(dispatch_get_main_queue()) {
                applyThemeOnMain(mode)
            }
        }
    }

    private fun applyThemeOnMain(mode: ThemeMode) {
        currentThemeMode = mode
        hasResolvedThemeMode = true
        ensureObserversRegistered()
        applyCurrentStyleToWindows()
        if (lastAppliedAppearanceMode != mode) {
            lastAppliedAppearanceMode = mode
            val kbAppearance = when (mode) {
                ThemeMode.System -> UIKeyboardAppearanceDefault
                ThemeMode.Light -> UIKeyboardAppearanceLight
                ThemeMode.Dark -> UIKeyboardAppearanceDark
            }
            UITextField.appearance().keyboardAppearance = kbAppearance
            UITextView.appearance().keyboardAppearance = kbAppearance
        }
        IosPlatformThemeBridge.notifyThemeChanged(mode)
    }

    private fun ensureObserversRegistered() {
        if (observersRegistered) return
        observersRegistered = true
        val center = NSNotificationCenter.defaultCenter
        val queue = NSOperationQueue.mainQueue
        observers += center.addObserverForName(
            name = UIWindowDidBecomeKeyNotification,
            `object` = null,
            queue = queue,
        ) {
            applyCurrentStyleToWindows()
        }
        observers += center.addObserverForName(
            name = UIApplicationDidBecomeActiveNotification,
            `object` = null,
            queue = queue,
        ) {
            applyCurrentStyleToWindows()
        }
    }

    private fun applyCurrentStyleToWindows() {
        val style = when (currentThemeMode) {
            ThemeMode.System -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            ThemeMode.Light -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            ThemeMode.Dark -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
        }
        rootController?.overrideUserInterfaceStyle = style
        rootController?.parentViewController?.overrideUserInterfaceStyle = style
        rootController?.viewIfLoaded?.window?.overrideUserInterfaceStyle = style
        val scenes = UIApplication.sharedApplication.connectedScenes
        scenes.forEach { scene ->
            val windowScene = scene as? UIWindowScene ?: return@forEach
            windowScene.windows.forEach { window ->
                (window as? UIWindow)?.overrideUserInterfaceStyle = style
            }
        }
    }
}

actual fun getPlatform(): Platform = IOSPlatform()

@OptIn(ExperimentalForeignApi::class)
actual fun createPlatformConnectivityMonitor(): PlatformConnectivityMonitor = IosConnectivityMonitor()

@OptIn(ExperimentalForeignApi::class)
private class IosConnectivityMonitor : PlatformConnectivityMonitor {
    private companion object {
        const val INTERNET_PROBE_URL = "https://api.music.yandex.net/"
        const val INTERNET_PROBE_TIMEOUT_SECONDS = 4.0
        val RETRY_BACKOFF_MS = longArrayOf(10_000L, 20_000L, 40_000L, 60_000L)
        const val MAX_PROBE_ATTEMPTS = 5
    }

    private var monitorGeneration = 0
    private var monitor = createMonitor()
    private var probeClient: HttpClient? = null
    private val _networkAvailable = MutableStateFlow(true)
    override val networkAvailable = _networkAvailable.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var pathHasRoute = false
    private var probeJob: Job? = null
    private val observers = mutableListOf<Any>()

    override fun start() {
        if (started) return
        started = true
        probeClient = createProbeClient()
        registerLifecycleObservers()
        nw_path_monitor_start(monitor)
    }

    override fun stop() {
        if (!started) return
        started = false
        pathHasRoute = false
        probeJob?.cancel()
        probeJob = null
        unregisterLifecycleObservers()
        _networkAvailable.value = false
        nw_path_monitor_cancel(monitor)
        monitor = createMonitor()
        probeClient?.close()
        probeClient = null
    }

    private fun isAppActive(): Boolean =
        UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive

    private fun registerLifecycleObservers() {
        if (observers.isNotEmpty()) return
        val center = NSNotificationCenter.defaultCenter
        val queue = NSOperationQueue.mainQueue
        observers += center.addObserverForName(
            name = UIApplicationDidEnterBackgroundNotification,
            `object` = null,
            queue = queue,
        ) {
            probeJob?.cancel()
            probeJob = null
        }
        observers += center.addObserverForName(
            name = UIApplicationWillEnterForegroundNotification,
            `object` = null,
            queue = queue,
        ) {
            if (started && pathHasRoute && !_networkAvailable.value) {
                scheduleProbe()
            }
        }
        observers += center.addObserverForName(
            name = UIApplicationDidBecomeActiveNotification,
            `object` = null,
            queue = queue,
        ) {
            if (started && pathHasRoute && !_networkAvailable.value) {
                scheduleProbe()
            }
        }
    }

    private fun unregisterLifecycleObservers() {
        if (observers.isEmpty()) return
        val center = NSNotificationCenter.defaultCenter
        observers.forEach(center::removeObserver)
        observers.clear()
    }

    private fun updateNetworkPath(hasRoute: Boolean) {
        if (!started) return
        pathHasRoute = hasRoute
        if (!hasRoute) {
            probeJob?.cancel()
            probeJob = null
            _networkAvailable.value = false
            return
        }
        scheduleProbe()
    }

    private fun scheduleProbe() {
        if (!started || !pathHasRoute) return
        if (probeJob?.isActive == true) return

        probeJob = scope.launch {
            var attempt = 0
            while (started && pathHasRoute && attempt < MAX_PROBE_ATTEMPTS) {
                val reachable = canReachInternet()
                if (!started || !pathHasRoute) return@launch
                _networkAvailable.value = reachable
                if (reachable) return@launch
                attempt++
                if (attempt >= MAX_PROBE_ATTEMPTS || !isAppActive()) return@launch
                val backoffMs = RETRY_BACKOFF_MS[(attempt - 1).coerceAtMost(RETRY_BACKOFF_MS.lastIndex)]
                delay(backoffMs)
                if (!isAppActive()) return@launch
            }
        }.also { job ->
            job.invokeOnCompletion {
                if (probeJob === job) {
                    probeJob = null
                }
            }
        }
    }

    private fun createMonitor() = nw_path_monitor_create().also { newMonitor ->
        val generation = ++monitorGeneration
        nw_path_monitor_set_update_handler(newMonitor) { path ->
            if (generation == monitorGeneration) {
                updateNetworkPath(nw_path_get_status(path) == nw_path_status_satisfied)
            }
        }
        nw_path_monitor_set_queue(newMonitor, dispatch_get_main_queue())
    }

    private fun createProbeClient() = HttpClient(Darwin) {
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = (INTERNET_PROBE_TIMEOUT_SECONDS * 1_000).toLong()
            connectTimeoutMillis = (INTERNET_PROBE_TIMEOUT_SECONDS * 1_000).toLong()
            socketTimeoutMillis = (INTERNET_PROBE_TIMEOUT_SECONDS * 1_000).toLong()
        }
    }

    private suspend fun canReachInternet(): Boolean {
        val client = probeClient ?: return false
        return try {
            client.head(INTERNET_PROBE_URL)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
}

actual fun applyPlatformTheme(mode: ThemeMode) {
    IosPlatformAppearance.applyTheme(mode)
}

actual fun createPlatformScreenLockMonitor(): PlatformScreenLockMonitor = IosScreenLockMonitor()

private class IosScreenLockMonitor : PlatformScreenLockMonitor {
    private var protectedDataUnavailable = false
    private val _isScreenLocked = MutableStateFlow(evaluateScreenLocked())
    override val isScreenLocked: StateFlow<Boolean> = _isScreenLocked.asStateFlow()
    private val observers = mutableListOf<Any>()

    override fun isCurrentlyScreenLocked(): Boolean {
        val locked = evaluateScreenLocked()
        _isScreenLocked.value = locked
        return locked
    }

    override fun start() {
        if (observers.isNotEmpty()) return
        _isScreenLocked.value = evaluateScreenLocked()
        val center = NSNotificationCenter.defaultCenter
        val queue = NSOperationQueue.mainQueue
        observers += center.addObserverForName(
            name = UIApplicationProtectedDataWillBecomeUnavailable,
            `object` = null,
            queue = queue,
        ) {
            protectedDataUnavailable = true
            _isScreenLocked.value = evaluateScreenLocked()
        }
        observers += center.addObserverForName(
            name = UIApplicationProtectedDataDidBecomeAvailable,
            `object` = null,
            queue = queue,
        ) {
            protectedDataUnavailable = false
            _isScreenLocked.value = evaluateScreenLocked()
        }
        listOf(
            UIApplicationDidEnterBackgroundNotification,
            UIApplicationWillEnterForegroundNotification,
            UIApplicationDidBecomeActiveNotification,
        ).forEach { name ->
            observers += center.addObserverForName(
                name = name,
                `object` = null,
                queue = queue,
            ) {
                _isScreenLocked.value = evaluateScreenLocked()
            }
        }
    }

    override fun stop() {
        if (observers.isEmpty()) return
        val center = NSNotificationCenter.defaultCenter
        observers.forEach(center::removeObserver)
        observers.clear()
    }

    private fun evaluateScreenLocked(): Boolean =
        protectedDataUnavailable ||
            UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground
}
