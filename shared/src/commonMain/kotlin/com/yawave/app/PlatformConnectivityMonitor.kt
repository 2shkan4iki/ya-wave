package com.yawave.app

import kotlinx.coroutines.flow.StateFlow

/** Reports whether the platform currently has a usable network path. */
interface PlatformConnectivityMonitor {
    val networkAvailable: StateFlow<Boolean>

    fun start()
    fun stop()
}

expect fun createPlatformConnectivityMonitor(): PlatformConnectivityMonitor
