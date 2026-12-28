package com.yawave.app.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private class AndroidTokenStorage : TokenStorage {
    @Volatile
    private var cachedDeviceId: String? = null
    private val deviceIdLock = Any()

    private fun prefs() = PlatformAssetStorage.contextOrNull()
        ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getOrCreateDeviceId(): String {
        cachedDeviceId?.let { return it }
        synchronized(deviceIdLock) {
            cachedDeviceId?.let { return it }
            val stored = prefs()?.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
            if (stored != null) {
                cachedDeviceId = stored
                return stored
            }
            val generated = SessionTokenValidator.generateToken(16)
            cachedDeviceId = generated
            runCatching { prefs()?.edit()?.putString(KEY_DEVICE_ID, generated)?.apply() }
            return generated
        }
    }

    override fun loadSession(): AuthSession? {
        // A Worker and the UI use independent storage instances in the same process.
        // Read preferences each time so logout/account replacement is visible to both.
        val values = prefs()?.all ?: return null
        val rawAccess = (values[KEY_ACCESS_TOKEN] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val rawRefresh = (values[KEY_REFRESH_TOKEN] as? String)?.takeIf { it.isNotBlank() }

        var needsMigration = false
        val accessToken = if (rawAccess.startsWith(ENC_PREFIX)) {
            decryptToken(rawAccess) ?: return null
        } else {
            needsMigration = true
            rawAccess
        }
        val refreshToken = when {
            rawRefresh == null -> null
            rawRefresh.startsWith(ENC_PREFIX) -> decryptToken(rawRefresh)
            else -> {
                needsMigration = true
                rawRefresh
            }
        }
        val expiresAt = values[KEY_EXPIRES_AT] as? Long
        val accountStatus = (values[KEY_ACCOUNT_STATUS] as? String)?.let { raw ->
            runCatching { json.decodeFromString<AccountStatusResult>(raw) }.getOrNull()
        }
        val clientHeader = (values[KEY_CLIENT_HEADER] as? String)?.takeIf { it.isNotBlank() }
        val session = AuthSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochSec = expiresAt,
            accountStatus = accountStatus,
            clientHeader = clientHeader,
        )
        if (needsMigration) {
            saveSession(session)
        }
        return session
    }

    override fun saveSession(session: AuthSession) {
        runCatching {
            val editor = prefs()?.edit() ?: return
            val encryptedAccess = encryptToken(session.accessToken)
            editor.putString(KEY_ACCESS_TOKEN, encryptedAccess)
            if (session.refreshToken != null) {
                editor.putString(KEY_REFRESH_TOKEN, encryptToken(session.refreshToken))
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
            if (!session.clientHeader.isNullOrBlank()) {
                editor.putString(KEY_CLIENT_HEADER, session.clientHeader)
            } else {
                editor.remove(KEY_CLIENT_HEADER)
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
                ?.remove(KEY_CLIENT_HEADER)
                ?.apply()
        }
    }

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        return synchronized(keyLock) {
            cachedKey?.let { return@synchronized it }
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) {
                cachedKey = existing
                return@synchronized existing
            }
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            val created = keyGen.generateKey()
            cachedKey = created
            created
        }
    }

    private fun clearCachedKey() {
        synchronized(keyLock) {
            cachedKey = null
        }
    }

    private fun encryptToken(plaintext: String): String {
        val cipher = try {
            Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            }
        } catch (e: KeyStoreException) {
            clearCachedKey()
            Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            }
        } catch (e: InvalidKeyException) {
            clearCachedKey()
            Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            }
        }
        val iv = cipher.iv
        require(iv.size == GCM_IV_LENGTH) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptToken(stored: String): String? = runCatching {
        val encoded = stored.removePrefix(ENC_PREFIX)
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= GCM_IV_LENGTH) return null
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        val cipher = try {
            Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            }
        } catch (e: KeyStoreException) {
            clearCachedKey()
            Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            }
        } catch (e: InvalidKeyException) {
            clearCachedKey()
            Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            }
        }
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val PREFS_NAME = "yawave_auth"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_EXPIRES_AT = "expires_at"
        const val KEY_ACCOUNT_STATUS = "account_status"
        const val KEY_CLIENT_HEADER = "client_header"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "yawave_oauth_token_key_v1"
        const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        const val ENC_PREFIX = "enc:v1:"
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_LENGTH_BITS = 128
        @Volatile
        private var cachedKey: SecretKey? = null
        val keyLock = Any()
        val json = Json { ignoreUnknownKeys = true }
    }
}

actual fun createTokenStorage(): TokenStorage = AndroidTokenStorage()

actual fun openBrowserUrl(url: String): Boolean {
    val ctx = PlatformAssetStorage.contextOrNull() ?: return false
    val safeUrl = ApiCrypto.browserUrl(url) ?: return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        true
    }.getOrDefault(false)
}

actual fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1_000L

actual fun currentEpochMillis(): Long = System.currentTimeMillis()
