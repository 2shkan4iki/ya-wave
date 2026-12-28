package com.yawave.app.sync.host

import java.security.SecureRandom

private val secureRandom = SecureRandom()

internal actual fun secureRandomBytes(count: Int): ByteArray {
    val bytes = ByteArray(count)
    secureRandom.nextBytes(bytes)
    return bytes
}
