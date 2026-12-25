package com.yawave.app.sync.util

import platform.Foundation.NSLock

actual class SyncReLock actual constructor() {
    private val delegate = NSLock()

    actual fun lock() {
        delegate.lock()
    }

    actual fun unlock() {
        delegate.unlock()
    }
}
