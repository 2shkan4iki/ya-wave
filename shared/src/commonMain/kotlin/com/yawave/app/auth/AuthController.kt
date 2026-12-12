package com.yawave.app.auth

import com.yawave.app.network.DevicePollResult
import com.yawave.app.network.TokenPair
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AuthUiState {
    data object CheckingSession : AuthUiState
    data class LoggedOut(
        val isLoading: Boolean = false,
        val error: String? = null,
        val deviceCode: DeviceCodeResponse? = null,
    ) : AuthUiState

    data class Authenticated(
        val accountStatus: AccountStatusResult,
    ) : AuthUiState
}

class AuthController(
    private val api: YaMusicApi,
    private val storage: TokenStorage,
    private val platformName: String,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<AuthUiState>(AuthUiState.CheckingSession)
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    private var currentSession: AuthSession? = null
    private var pollJob: Job? = null

    init {
        restoreSession()
    }

    private fun restoreSession() {
        scope.launch {
            val saved = storage.loadSession()
            if (saved == null || saved.accessToken.isBlank()) {
                _state.value = AuthUiState.LoggedOut()
                return@launch
            }

            val now = currentEpochSeconds()
            val needsRefresh = saved.expiresAtEpochSec != null && now >= saved.expiresAtEpochSec - 60

            if (needsRefresh && !saved.refreshToken.isNullOrBlank()) {
                val refreshed = tryRefresh(saved.refreshToken)
                if (refreshed != null) {
                    verifyAndApplySession(refreshed, saveOnSuccess = true)
                    return@launch
                }
            }

            val statusResult = api.getAccountStatus(saved.accessToken)
            statusResult.fold(
                onSuccess = { status ->
                    currentSession = saved
                    _state.value = AuthUiState.Authenticated(status)
                },
                onFailure = { err ->
                    val refresh = saved.refreshToken
                    if (!refresh.isNullOrBlank()) {
                        val refreshed = tryRefresh(refresh)
                        if (refreshed != null) {
                            verifyAndApplySession(refreshed, saveOnSuccess = true)
                            return@launch
                        }
                    }
                    val msg = err.message.orEmpty()
                    val isAuthInvalid = msg.contains("401") ||
                        msg.contains("403") ||
                        msg.contains("недействителен", ignoreCase = true) ||
                        msg.contains("не авторизован", ignoreCase = true)
                    if (isAuthInvalid) {
                        storage.clearSession()
                        currentSession = null
                        _state.value = AuthUiState.LoggedOut(
                            error = "Сессия истекла, войдите снова",
                        )
                    } else if (com.yawave.app.network.OfflineMusicStore.loadIndex().isNotEmpty()) {
                        currentSession = saved
                        api.setToken(saved.accessToken)
                        _state.value = AuthUiState.Authenticated(AccountStatusResult())
                    } else {
                        currentSession = saved
                        _state.value = AuthUiState.LoggedOut(
                            error = msg.ifBlank { "Нет связи с сервером, попробуйте снова" },
                        )
                    }
                },
            )
        }
    }

    fun startDeviceFlow() {
        cancelDevicePolling()
        pollJob = scope.launch {
            _state.value = AuthUiState.LoggedOut(isLoading = true)
            val deviceId = storage.getOrCreateDeviceId()
            val codeResult = api.requestDeviceCode(
                deviceId = deviceId,
                deviceName = "YaWave ($platformName)",
            )
            val code = codeResult.getOrElse { err ->
                _state.value = AuthUiState.LoggedOut(error = err.message ?: "Ошибка запроса кода")
                return@launch
            }

            openBrowserUrl(code.url)
            _state.value = AuthUiState.LoggedOut(deviceCode = code)

            var intervalSec = code.interval.coerceAtLeast(3).toLong()
            val maxValidSec = minOf(code.expiresIn.toLong().coerceAtLeast(1L), 300L)
            var elapsedSec = 0L

            while (elapsedSec < maxValidSec) {
                delay(intervalSec * 1_000L)
                elapsedSec += intervalSec
                when (val poll = api.pollDeviceToken(code.deviceCode)) {
                    is DevicePollResult.Authorized -> {
                        val session = poll.tokens.toAuthSession()
                        verifyAndApplySession(session, saveOnSuccess = true)
                        return@launch
                    }
                    DevicePollResult.Pending -> continue
                    DevicePollResult.SlowDown -> intervalSec += 3
                    is DevicePollResult.Failed -> {
                        _state.value = AuthUiState.LoggedOut(error = poll.message)
                        return@launch
                    }
                }
            }

            _state.value = AuthUiState.LoggedOut(error = "Время ожидания кода истекло, попробуйте снова")
        }
    }

    fun cancelDeviceFlow() {
        cancelDevicePolling()
        _state.value = AuthUiState.LoggedOut()
    }

    fun openVerificationPage(url: String) {
        openBrowserUrl(url)
    }

    fun logout() {
        cancelDevicePolling()
        val tokenToRevoke = currentSession?.accessToken ?: storage.loadSession()?.accessToken
        storage.clearSession()
        currentSession = null
        api.clearToken()
        _state.value = AuthUiState.LoggedOut()

        if (!tokenToRevoke.isNullOrBlank()) {
            scope.launch {
                api.revokeToken(tokenToRevoke)
            }
        }
    }

    private suspend fun tryRefresh(refreshToken: String): AuthSession? {
        return api.refreshToken(refreshToken).getOrNull()?.toAuthSession()
    }

    private suspend fun verifyAndApplySession(session: AuthSession, saveOnSuccess: Boolean) {
        val result = api.getAccountStatus(session.accessToken)
        result.fold(
            onSuccess = { status ->
                if (saveOnSuccess) {
                    storage.saveSession(session)
                }
                currentSession = session
                _state.value = AuthUiState.Authenticated(status)
            },
            onFailure = { err ->
                if (!saveOnSuccess) {
                    storage.clearSession()
                }
                _state.value = AuthUiState.LoggedOut(
                    error = err.message ?: "Не удалось выполнить вход",
                )
            },
        )
    }

    private fun TokenPair.toAuthSession(): AuthSession {
        val expiresAt = expiresIn?.let { currentEpochSeconds() + it }
        return AuthSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochSec = expiresAt,
        )
    }

    private fun cancelDevicePolling() {
        pollJob?.cancel()
        pollJob = null
    }
}
