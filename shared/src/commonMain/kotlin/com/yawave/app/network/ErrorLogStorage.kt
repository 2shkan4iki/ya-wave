package com.yawave.app.network

/**
 * Cross-platform sanitized error log storage (never persists OAuth tokens).
 */
expect object ErrorLogStorage {
    fun hasErrors(): Boolean
    fun appendError(message: String)
    fun openErrorLog(): Result<String>
}
