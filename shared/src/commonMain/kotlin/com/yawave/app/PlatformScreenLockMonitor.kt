package com.yawave.app

import kotlinx.coroutines.flow.StateFlow

interface PlatformScreenLockMonitor {
    val isScreenLocked: StateFlow<Boolean>
    fun isCurrentlyScreenLocked(): Boolean = isScreenLocked.value
    fun start()
    fun stop()
}

expect fun createPlatformScreenLockMonitor(): PlatformScreenLockMonitor
