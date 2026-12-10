package com.yawave.app.auth

import com.yawave.app.network.HttpClientFactory
import platform.Foundation.NSDate
import platform.Foundation.NSUserDefaults
import platform.Foundation.timeIntervalSince1970
import kotlin.random.Random

// TODO: migrate session storage to iOS Keychain before release
private class IosTokenStorage : TokenStorage {
    private val sessionKey = "yawave_oauth_session"
    private val deviceIdKey = "yawave_device_id"

    override fun getOrCreateDeviceId(): String {
        val existing = NSUserDefaults.standardUserDefaults.stringForKey(deviceIdKey)
        if (!existing.isNullOrBlank() && existing.length == 32) return existing
        val hexChars = "0123456789abcdef"
        val generated = buildString(32) {
            repeat(32) { append(hexChars[Random.nextInt(16)]) }
        }
        NSUserDefaults.standardUserDefaults.setObject(generated, forKey = deviceIdKey)
        return generated
    }

    override fun loadSession(): AuthSession? {
        val raw = NSUserDefaults.standardUserDefaults.stringForKey(sessionKey) ?: return null
        return runCatching {
            HttpClientFactory.json.decodeFromString<AuthSession>(raw)
        }.getOrNull()
    }

    override fun saveSession(session: AuthSession) {
        val raw = HttpClientFactory.json.encodeToString(AuthSession.serializer(), session)
        NSUserDefaults.standardUserDefaults.setObject(raw, forKey = sessionKey)
    }

    override fun clearSession() {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(sessionKey)
    }
}

actual fun createTokenStorage(): TokenStorage = IosTokenStorage()

actual fun openBrowserUrl(url: String): Boolean = false

actual fun currentEpochSeconds(): Long = NSDate().timeIntervalSince1970.toLong()

actual fun currentEpochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
