package com.yawave.app.sync.util

import platform.Foundation.NSRecursiveLock

actual class SyncReLock actual constructor() {
    private val delegate = NSRecursiveLock()

    actual fun lock() {
        delegate.lock()
    }

    actual fun unlock() {
        delegate.unlock()
    }
}
