package com.yawave.app.auth

import kotlinx.serialization.Serializable

@Serializable
data class AuthSession(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtEpochSec: Long? = null,
    val accountStatus: com.yawave.app.network.model.AccountStatusResult? = null,
)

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
