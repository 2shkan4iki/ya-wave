package com.yawave.app.auth

import kotlinx.serialization.Serializable

const val CURRENT_SESSION_SCHEMA_VERSION: Int = 2

@Serializable
data class AuthSession(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtEpochSec: Long? = null,
    val accountStatus: com.yawave.app.network.model.AccountStatusResult? = null,
    val sessionSchemaVersion: Int = 0,
    val statusVerifiedAtEpochSec: Long? = null,
    val clientHeader: String? = null,
) {
    val hasVerifiedTruthfulPlus: Boolean
        get() = sessionSchemaVersion >= CURRENT_SESSION_SCHEMA_VERSION &&
            accountStatus?.plus?.hasPlus == true

    fun resolveTruthfulSubscriptionTier(): com.yawave.app.network.SubscriptionTier = when {
        hasVerifiedTruthfulPlus -> com.yawave.app.network.SubscriptionTier.Plus
        sessionSchemaVersion >= CURRENT_SESSION_SCHEMA_VERSION -> com.yawave.app.network.SubscriptionTier.Free
        else -> com.yawave.app.network.SubscriptionTier.Unknown
    }
}

interface TokenStorage {
    fun getOrCreateDeviceId(): String
    fun loadSession(): AuthSession?
    fun saveSession(session: AuthSession)
    fun clearSession()
}

expect fun createTokenStorage(): TokenStorage

expect fun openBrowserUrl(url: String): Boolean

expect fun currentEpochSeconds(): Long

expect fun currentEpochMillis(): Long
