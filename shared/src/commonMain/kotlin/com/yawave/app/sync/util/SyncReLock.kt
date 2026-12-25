package com.yawave.app.sync.util

/**
 * Lightweight cross-platform reentrant blocking lock used for short non-suspending critical sections
 * instead of busy-wait spinlocks.
 */
expect class SyncReLock() {
    fun lock()
    fun unlock()
}

inline fun <T> SyncReLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
