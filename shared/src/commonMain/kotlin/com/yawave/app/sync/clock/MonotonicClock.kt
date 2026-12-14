package com.yawave.app.sync.clock

/**
 * Abstraction over a monotonic clock source so production code uses [SystemMonotonicSyncClock]
 * while unit tests can inject a deterministic fake clock.
 */
interface SyncClock {
    fun nowMs(): Long
    fun nowNanos(): Long
}

expect object MonotonicClock {
    fun nowMs(): Long
    fun nowNanos(): Long
}

object SystemMonotonicSyncClock : SyncClock {
    override fun nowMs(): Long = MonotonicClock.nowMs()
    override fun nowNanos(): Long = MonotonicClock.nowNanos()
}
