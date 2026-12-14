package com.yawave.app.sync.host

import java.security.SecureRandom

private val jvmSecureRandom = SecureRandom()

internal actual fun secureRandomBytes(count: Int): ByteArray {
    val bytes = ByteArray(count)
    jvmSecureRandom.nextBytes(bytes)
    return bytes
}
