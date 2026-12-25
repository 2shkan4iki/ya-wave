package com.yawave.app.sync.util

import java.util.concurrent.locks.ReentrantLock

actual class SyncReLock actual constructor() {
    private val delegate = ReentrantLock()

    actual fun lock() {
        delegate.lock()
    }

    actual fun unlock() {
        delegate.unlock()
    }
}
