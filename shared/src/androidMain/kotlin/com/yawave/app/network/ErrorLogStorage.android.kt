package com.yawave.app.network

actual object ErrorLogStorage {
    actual fun hasErrors(): Boolean = false
    actual fun appendError(message: String) {}
    actual fun openErrorLog(): Result<String> =
        Result.failure(UnsupportedOperationException("Not supported on Android yet"))
}
