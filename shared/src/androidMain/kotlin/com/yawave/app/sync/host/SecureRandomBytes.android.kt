package com.yawave.app.sync.host

import java.security.SecureRandom

private val androidSecureRandom = SecureRandom()

internal actual fun secureRandomBytes(count: Int): ByteArray {
    val bytes = ByteArray(count)
    androidSecureRandom.nextBytes(bytes)
    return bytes
}
