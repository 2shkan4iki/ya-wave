package com.yawave.app.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private class AndroidTokenStorage : TokenStorage {
    private var cachedDeviceId: String? = null

    private fun prefs() = PlatformAssetStorage.contextOrNull()
        ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getOrCreateDeviceId(): String {
        cachedDeviceId?.let { return it }
        val stored = prefs()?.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        if (stored != null) {
            cachedDeviceId = stored
            return stored
        }
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val md5 = MessageDigest.getInstance("MD5").digest(bytes)
        val generated = md5.joinToString("") { byte -> "%02x".format(byte) }
        cachedDeviceId = generated
        runCatching { prefs()?.edit()?.putString(KEY_DEVICE_ID, generated)?.apply() }
        return generated
    }

    override fun loadSession(): AuthSession? {
        // A Worker and the UI use independent storage instances in the same process.
        // Read preferences each time so logout/account replacement is visible to both.
        val values = prefs()?.all ?: return null
        val accessToken = (values[KEY_ACCESS_TOKEN] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val refreshToken = (values[KEY_REFRESH_TOKEN] as? String)?.takeIf { it.isNotBlank() }
        val expiresAt = values[KEY_EXPIRES_AT] as? Long
        val accountStatus = (values[KEY_ACCOUNT_STATUS] as? String)?.let { raw ->
            runCatching { json.decodeFromString<AccountStatusResult>(raw) }.getOrNull()
        }
        return AuthSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochSec = expiresAt,
            accountStatus = accountStatus,
        )
    }

    override fun saveSession(session: AuthSession) {
        runCatching {
            val editor = prefs()?.edit() ?: return
            editor.putString(KEY_ACCESS_TOKEN, session.accessToken)
            if (session.refreshToken != null) {
                editor.putString(KEY_REFRESH_TOKEN, session.refreshToken)
            } else {
                editor.remove(KEY_REFRESH_TOKEN)
            }
            if (session.expiresAtEpochSec != null) {
                editor.putLong(KEY_EXPIRES_AT, session.expiresAtEpochSec)
            } else {
                editor.remove(KEY_EXPIRES_AT)
            }
            if (session.accountStatus != null) {
                editor.putString(KEY_ACCOUNT_STATUS, json.encodeToString(session.accountStatus))
            } else {
                editor.remove(KEY_ACCOUNT_STATUS)
            }
            editor.apply()
        }
    }

    override fun clearSession() {
        runCatching {
            prefs()?.edit()
                ?.remove(KEY_ACCESS_TOKEN)
                ?.remove(KEY_REFRESH_TOKEN)
                ?.remove(KEY_EXPIRES_AT)
                ?.remove(KEY_ACCOUNT_STATUS)
                ?.apply()
        }
    }

    private companion object {
        const val PREFS_NAME = "yawave_auth"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_EXPIRES_AT = "expires_at"
        const val KEY_ACCOUNT_STATUS = "account_status"
        val json = Json { ignoreUnknownKeys = true }
    }
}

actual fun createTokenStorage(): TokenStorage = AndroidTokenStorage()

actual fun openBrowserUrl(url: String): Boolean {
    val ctx = PlatformAssetStorage.contextOrNull() ?: return false
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "https://$trimmed"
    }
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        true
    }.getOrDefault(false)
}

actual fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1_000L

actual fun currentEpochMillis(): Long = System.currentTimeMillis()
