package com.yawave.app.auth

import java.security.MessageDigest
import java.security.SecureRandom

// TODO: replace with EncryptedSharedPreferences or DataStore when Android Context is wired
private class InMemoryAndroidTokenStorage : TokenStorage {
    private var cachedSession: AuthSession? = null
    private var cachedDeviceId: String? = null

    override fun getOrCreateDeviceId(): String {
        return cachedDeviceId ?: run {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            val md5 = MessageDigest.getInstance("MD5").digest(bytes)
            md5.joinToString("") { byte -> "%02x".format(byte) }.also { cachedDeviceId = it }
        }
    }

    override fun loadSession(): AuthSession? = cachedSession

    override fun saveSession(session: AuthSession) {
        cachedSession = session
    }

    override fun clearSession() {
        cachedSession = null
    }
}

actual fun createTokenStorage(): TokenStorage = InMemoryAndroidTokenStorage()

actual fun openBrowserUrl(url: String): Boolean = false

actual fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1_000L

actual fun currentEpochMillis(): Long = System.currentTimeMillis()
