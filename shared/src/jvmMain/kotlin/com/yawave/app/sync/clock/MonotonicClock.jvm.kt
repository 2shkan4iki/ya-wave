package com.yawave.app.sync.clock

actual object MonotonicClock {
    actual fun nowMs(): Long = nowNanos() / 1_000_000L
    actual fun nowNanos(): Long = System.nanoTime()
}
