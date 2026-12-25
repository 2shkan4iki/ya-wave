package com.yawave.app.network.model

import com.yawave.app.network.SubscriptionTier
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AccountStatusResponse(
    val result: AccountStatusResult? = null,
)

@Serializable
data class AccountStatusResult(
    val account: AccountInfo? = null,
    val plus: PlusInfo? = null,
    val permissions: AccountPermissions? = null,
)

@Serializable
data class AccountPermissions(
    val until: String? = null,
    val values: List<String> = emptyList(),
    val default: List<String> = emptyList(),
)

@Serializable
data class AccountInfo(
    val uid: Long? = null,
    val login: String? = null,
    val fullName: String? = null,
    val displayName: String? = null,
    val firstName: String? = null,
    val secondName: String? = null,
) {
    val bestName: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: fullName?.takeIf { it.isNotBlank() }
            ?: login?.takeIf { it.isNotBlank() }
            ?: "Пользователь"
}

@Serializable
data class PlusInfo(
    val hasPlus: Boolean = false,
    val isTutorialCompleted: Boolean = false,
)

fun AccountStatusResult?.resolveSubscriptionTier(verified: Boolean): SubscriptionTier {
    if (!verified || this == null) return SubscriptionTier.Unknown
    return if (plus?.hasPlus == true) SubscriptionTier.Plus else SubscriptionTier.Free
}

@Serializable
data class DeviceCodeResponse(
    @SerialName("device_code")
    val deviceCode: String,
    @SerialName("user_code")
    val userCode: String,
    @SerialName("verification_url")
    val verificationUrl: String? = null,
    @SerialName("verification_uri")
    val verificationUri: String? = null,
    val interval: Int = 5,
    @SerialName("expires_in")
    val expiresIn: Int = 300,
) {
    val url: String
        get() = verificationUrl ?: verificationUri ?: "https://ya.ru/device"
}

@Serializable
data class OAuthTokenResponse(
    @SerialName("access_token")
    val accessToken: String? = null,
    @SerialName("refresh_token")
    val refreshToken: String? = null,
    @SerialName("token_type")
    val tokenType: String? = null,
    @SerialName("expires_in")
    val expiresIn: Long? = null,
    val error: String? = null,
    @SerialName("error_description")
    val errorDescription: String? = null,
)
