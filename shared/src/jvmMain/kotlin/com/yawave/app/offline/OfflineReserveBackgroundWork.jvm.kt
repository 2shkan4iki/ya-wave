package com.yawave.app.offline

// Desktop's process runtime already owns automatic downloads.
actual fun refreshOfflineReserveBackgroundWork() = Unit
actual fun cancelOfflineReserveBackgroundWork() = Unit
