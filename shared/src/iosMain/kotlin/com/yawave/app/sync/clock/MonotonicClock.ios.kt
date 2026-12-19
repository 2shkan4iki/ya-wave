package com.yawave.app.sync.clock

import platform.QuartzCore.CACurrentMediaTime

actual object MonotonicClock {
    actual fun nowMs(): Long = nowNanos() / 1_000_000L
    actual fun nowNanos(): Long = (CACurrentMediaTime() * 1_000_000_000.0).toLong()
}
