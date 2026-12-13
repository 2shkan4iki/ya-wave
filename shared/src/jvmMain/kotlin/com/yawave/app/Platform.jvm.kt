package com.yawave.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class JVMPlatform: Platform {
    override val name: String = "Java ${System.getProperty("java.version")}"
}

actual fun getPlatform(): Platform = JVMPlatform()

actual fun createPlatformConnectivityMonitor(): PlatformConnectivityMonitor = object : PlatformConnectivityMonitor {
    override val networkAvailable = MutableStateFlow(true).asStateFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

actual fun createPlatformScreenLockMonitor(): PlatformScreenLockMonitor = JvmScreenLockMonitor()

private class JvmScreenLockMonitor : PlatformScreenLockMonitor {
    override val isScreenLocked: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

actual fun applyPlatformTheme(mode: com.yawave.app.ui.state.ThemeMode) = Unit
