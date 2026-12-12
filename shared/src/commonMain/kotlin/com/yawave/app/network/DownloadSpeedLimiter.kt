package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Shared coroutine-safe leaky-bucket pacer across concurrent download workers
 * so aggregate download bandwidth respects the configured KB/s limit.
 */
class DownloadSpeedLimiter(
    private val nowMs: () -> Long = ::currentEpochMillis,
) {
    private val mutex = Mutex()
    private var nextAvailableMs: Long = 0L

    suspend fun throttle(bytes: Int, limitKbpsProvider: () -> Int) {
        val limitKbps = limitKbpsProvider()
        if (limitKbps <= 0 || bytes <= 0) return
        val bytesPerSec = limitKbps.toLong() * 1024L
        val durationMs = ((bytes.toLong() * 1000L) / bytesPerSec).coerceAtLeast(1L)
        val waitMs = mutex.withLock {
            val now = nowMs()
            val scheduled = maxOf(now, nextAvailableMs)
            nextAvailableMs = scheduled + durationMs
            scheduled - now
        }
        if (waitMs > 0L) {
            delay(waitMs)
        }
    }

    suspend fun reset() {
        mutex.withLock {
            nextAvailableMs = 0L
        }
    }
}
