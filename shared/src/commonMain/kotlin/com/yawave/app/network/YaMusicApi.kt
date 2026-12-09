package com.yawave.app.network

import com.yawave.app.network.model.AccountStatusResponse
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.network.model.OAuthTokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.parameters

data class OAuthConfig(
    val clientId: String = DEFAULT_CLIENT_ID,
    val clientSecret: String = DEFAULT_CLIENT_SECRET,
    val scope: String = DEFAULT_SCOPE,
) {
    companion object {
        const val DEFAULT_CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
        const val DEFAULT_CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300"
        const val DEFAULT_SCOPE = "music:content music:read music:write"
    }
}

data class TokenPair(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long?,
)

sealed interface DevicePollResult {
    data class Authorized(val tokens: TokenPair) : DevicePollResult
    data object Pending : DevicePollResult
    data object SlowDown : DevicePollResult
    data class Failed(val message: String) : DevicePollResult
}

class YaMusicApi(
    private val client: HttpClient = HttpClientFactory.create(),
    val oauthConfig: OAuthConfig = OAuthConfig(),
    private val apiProxyUrl: String? = null,
) {
    companion object {
        private const val API_BASE = "https://api.music.yandex.net"
        private const val OAUTH_BASE = "https://oauth.yandex.ru"
        private const val CLIENT_HEADER = "YandexMusicAndroid/24023621"
    }

    private val effectiveApiBase: String
        get() = apiProxyUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: API_BASE

    /**
     * Проверяет, разрешено ли отправлять OAuth-токен на указанный URL:
     * только HTTPS-домены yandex.ru / yandex.net (и их поддомены) или явно заданный apiProxyUrl.
     */
    fun tokenAllowed(rawUrl: String): Boolean {
        val url = runCatching { Url(rawUrl) }.getOrNull() ?: return false
        val host = url.host.lowercase()
        val isHttpsYandex = url.protocol == URLProtocol.HTTPS && (
            host == "yandex.ru" ||
                host.endsWith(".yandex.ru") ||
                host == "yandex.net" ||
                host.endsWith(".yandex.net")
            )
        if (isHttpsYandex) return true

        val proxy = apiProxyUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { Url(it) }.getOrNull() }
            ?: return false

        return url.protocol == proxy.protocol &&
            host == proxy.host.lowercase() &&
            url.port == proxy.port
    }

    private fun HttpRequestBuilder.applyAuthHeaderIfAllowed(url: String, token: String) {
        require(tokenAllowed(url)) {
            "Отправка OAuth-токена на недоверенный URL заблокирована: $url"
        }
        header(HttpHeaders.Authorization, "OAuth $token")
    }

    suspend fun getAccountStatus(token: String): Result<AccountStatusResult> = runCatching {
        val cleanToken = token.trim().removePrefix("OAuth ").trim()
        require(cleanToken.isNotEmpty()) { "Токен не может быть пустым" }

        val targetUrl = "$effectiveApiBase/account/status"
        val response = client.get(targetUrl) {
            applyAuthHeaderIfAllowed(targetUrl, cleanToken)
            header("X-Yandex-Music-Client", CLIENT_HEADER)
            header(HttpHeaders.AcceptLanguage, "ru")
        }

        if (!response.status.isSuccess()) {
            error("Ошибка API (${response.status.value}): токен недействителен или истёк")
        }

        val parsed = response.body<AccountStatusResponse>()
        val result = parsed.result ?: error("Пустой ответ от /account/status")
        if (result.account?.uid == null) {
            error("Токен недействителен или аккаунт не авторизован")
        }
        result
    }

    /**
     * Авторизация на oauth.yandex.ru всегда идёт напрямую, мимо apiProxyUrl.
     */
    suspend fun requestDeviceCode(
        deviceId: String,
        deviceName: String = "YaWave",
    ): Result<DeviceCodeResponse> = runCatching {
        val response = client.submitForm(
            url = "$OAUTH_BASE/device/code",
            formParameters = parameters {
                append("client_id", oauthConfig.clientId)
                append("device_id", deviceId)
                append("device_name", deviceName)
                append("scope", oauthConfig.scope)
            },
        )

        if (!response.status.isSuccess()) {
            error("Не удалось запросить код устройства (HTTP ${response.status.value})")
        }

        response.body<DeviceCodeResponse>()
    }

    suspend fun pollDeviceToken(deviceCode: String): DevicePollResult {
        return try {
            val response = client.submitForm(
                url = "$OAUTH_BASE/token",
                formParameters = parameters {
                    append("grant_type", "device_code")
                    append("code", deviceCode)
                    append("client_id", oauthConfig.clientId)
                    append("client_secret", oauthConfig.clientSecret)
                },
            )
            val body = response.body<OAuthTokenResponse>()
            when {
                !body.accessToken.isNullOrBlank() -> DevicePollResult.Authorized(
                    TokenPair(
                        accessToken = body.accessToken,
                        refreshToken = body.refreshToken,
                        expiresIn = body.expiresIn,
                    ),
                )
                body.error == "authorization_pending" -> DevicePollResult.Pending
                body.error == "slow_down" -> DevicePollResult.SlowDown
                else -> DevicePollResult.Failed(
                    body.errorDescription ?: body.error ?: "Неизвестная ошибка OAuth",
                )
            }
        } catch (e: Exception) {
            DevicePollResult.Failed(e.message ?: "Сетевая ошибка при проверке авторизации")
        }
    }

    suspend fun refreshToken(refreshToken: String): Result<TokenPair> = runCatching {
        val response = client.submitForm(
            url = "$OAUTH_BASE/token",
            formParameters = parameters {
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
                append("client_id", oauthConfig.clientId)
                append("client_secret", oauthConfig.clientSecret)
            },
        )
        val body = response.body<OAuthTokenResponse>()
        val accessToken = body.accessToken?.takeIf { it.isNotBlank() }
            ?: error(body.errorDescription ?: body.error ?: "Не удалось обновить токен")
        TokenPair(
            accessToken = accessToken,
            refreshToken = body.refreshToken ?: refreshToken,
            expiresIn = body.expiresIn,
        )
    }

    suspend fun revokeToken(accessToken: String): Result<Unit> = runCatching {
        client.submitForm(
            url = "$OAUTH_BASE/revoke_token",
            formParameters = parameters {
                append("access_token", accessToken)
                append("client_id", oauthConfig.clientId)
                append("client_secret", oauthConfig.clientSecret)
            },
        )
        Unit
    }

    fun close() {
        client.close()
    }
}
