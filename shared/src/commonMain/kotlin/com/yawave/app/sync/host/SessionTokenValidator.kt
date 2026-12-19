package com.yawave.app.sync.host

internal expect fun secureRandomBytes(count: Int): ByteArray

/**
 * Generates cryptographically strong hex tokens and performs constant-time validation
 * for WebSocket room sessions and per-track HTTP transfer URLs.
 */
object SessionTokenValidator {
    private const val HEX_DIGITS = "0123456789abcdef"

    fun generateToken(byteCount: Int = 16): String {
        require(byteCount > 0) { "Token byteCount must be positive" }
        val bytes = secureRandomBytes(byteCount)
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_DIGITS[v ushr 4]
            out[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
        }
        return out.concatToString()
    }

    fun constantTimeEquals(expected: String?, actual: String?): Boolean {
        if (expected.isNullOrEmpty() || actual.isNullOrEmpty()) return false
        val expectedBytes = expected.encodeToByteArray()
        val actualBytes = actual.encodeToByteArray()
        var diff = expectedBytes.size xor actualBytes.size
        val maxLen = maxOf(expectedBytes.size, actualBytes.size)
        for (i in 0 until maxLen) {
            val a = if (i < expectedBytes.size) expectedBytes[i].toInt() and 0xFF else 0
            val b = if (i < actualBytes.size) actualBytes[i].toInt() and 0xFF else 0
            diff = diff or (a xor b)
        }
        return diff == 0
    }
}
