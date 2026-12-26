package com.yawave.app.sync.clock

import android.os.SystemClock

actual object MonotonicClock {
    actual fun nowMs(): Long = SystemClock.elapsedRealtimeNanos() / 1_000_000L
    actual fun nowNanos(): Long = SystemClock.elapsedRealtimeNanos()
}
