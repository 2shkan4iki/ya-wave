package com.yawave.app.auth

import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.DevicePollResult
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.TokenPair
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.network.model.resolveSubscriptionTier
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.notifications.PlatformLocalNotifications
import com.yawave.app.offline.cancelOfflineReserveBackgroundWork
import com.yawave.app.offline.refreshOfflineReserveBackgroundWork
import kotlin.concurrent.Volatile
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface AuthUiState {
    data object CheckingSession : AuthUiState
    data class LoggedOut(
        val isLoading: Boolean = false,
        val error: String? = null,
        val deviceCode: DeviceCodeResponse? = null,
    ) : AuthUiState

    data class Authenticated(
        val accountStatus: AccountStatusResult,
        val statusVerified: Boolean = true,
    ) : AuthUiState
}

class AuthController(
    private val api: YaMusicApi,
    private val storage: TokenStorage,
    private val platformName: String,
    private val scope: CoroutineScope,
    private val openVerificationUrl: (String) -> Boolean = ::openBrowserUrl,
) {
    private val _state = MutableStateFlow<AuthUiState>(AuthUiState.CheckingSession)
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    private val ioDispatcher: CoroutineDispatcher =
        (scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher)
            ?.takeIf { it.toString().contains("TestDispatcher") }
            ?: offlineIoDispatcher
    private val storageMutex = Mutex()

    private var currentSession: AuthSession? = null
    @Volatile
    private var sessionGeneration = 0L
    private var savedSessionGeneration = 0L
    private var restoreJob: Job? = null
    private var pollJob: Job? = null

    init {
        restoreSession()
    }

    internal fun restoreSession() {
        val generation = cancelAuthenticationWork()
        restoreJob = scope.launch {
            if (!isCurrent(generation)) return@launch
            val saved = withContext(ioDispatcher) {
                storageMutex.withLock { storage.loadSession() }
            }
            if (!isCurrent(generation)) return@launch
            if (saved == null || saved.accessToken.isBlank()) {
                _state.value = AuthUiState.LoggedOut()
                cancelOfflineReserveBackgroundWork()
                return@launch
            }

            api.setToken(saved.accessToken)
            val effectiveClient = saved.clientHeader?.takeIf { it.isNotBlank() } ?: YaMusicApi.CLIENT
            api.setClientHeader(effectiveClient)
            val isLegacySession = saved.sessionSchemaVersion < CURRENT_SESSION_SCHEMA_VERSION
            val initialStatus = if (isLegacySession) {
                saved.accountStatus?.copy(plus = null) ?: AccountStatusResult()
            } else {
                saved.accountStatus ?: AccountStatusResult()
            }
            val initialSession = if (isLegacySession) {
                saved.copy(accountStatus = initialStatus, clientHeader = effectiveClient)
            } else if (saved.clientHeader.isNullOrBlank()) {
                saved.copy(clientHeader = effectiveClient)
            } else {
                saved
            }
            api.setSubscriptionTier(initialStatus.resolveSubscriptionTier(verified = !isLegacySession))
            currentSession = initialSession
            _state.value = AuthUiState.Authenticated(initialStatus, statusVerified = !isLegacySession)
            refreshOfflineReserveBackgroundWork()
            if (api.offlineMode) return@launch

            val now = currentEpochSeconds()
            val needsRefresh = saved.expiresAtEpochSec != null && now >= saved.expiresAtEpochSec - 60

            if (needsRefresh && !saved.refreshToken.isNullOrBlank()) {
                val refreshed = tryRefresh(saved.refreshToken, effectiveClient)
                if (!isCurrent(generation)) return@launch
                if (refreshed != null) {
                    verifyAndApplySession(refreshed, saveOnSuccess = true, generation = generation)
                    return@launch
                }
            }

            val statusResult = api.getAccountStatus(saved.accessToken)
            if (!isCurrent(generation)) return@launch
            statusResult.fold(
                onSuccess = { status ->
                    val updatedSession = saved.copy(
                        accountStatus = status,
                        sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
                        statusVerifiedAtEpochSec = currentEpochSeconds(),
                        clientHeader = effectiveClient,
                    )
                    withContext(ioDispatcher) {
                        storageMutex.withLock {
                            if (generation == sessionGeneration) {
                                storage.saveSession(updatedSession)
                                savedSessionGeneration = maxOf(savedSessionGeneration, generation)
                            }
                        }
                    }
                    if (!isCurrent(generation)) return@launch
                    currentSession = updatedSession
                    api.setSubscriptionTier(status.resolveSubscriptionTier(verified = true))
                    _state.value = AuthUiState.Authenticated(status, statusVerified = true)
                    refreshOfflineReserveBackgroundWork()
                },
                onFailure = { err ->
                    val isAuthFailure = isAuthenticationFailure(err)
                    val refresh = saved.refreshToken
                    if (isAuthFailure && !refresh.isNullOrBlank()) {
                        val refreshed = tryRefresh(refresh, effectiveClient)
                        if (!isCurrent(generation)) return@launch
                        if (refreshed != null) {
                            verifyAndApplySession(refreshed, saveOnSuccess = true, generation = generation)
                            return@launch
                        }
                    }
                    if (isAuthFailure) {
                        withContext(ioDispatcher) {
                            storageMutex.withLock {
                                if (generation == sessionGeneration) {
                                    storage.clearSession()
                                }
                            }
                        }
                        if (!isCurrent(generation)) return@launch
                        currentSession = null
                        api.clearToken()
                        cancelOfflineReserveBackgroundWork()
                        _state.value = AuthUiState.LoggedOut(
                            error = "Сессия истекла, войдите снова",
                        )
                    } else {
                        currentSession = initialSession
                        api.setToken(saved.accessToken)
                        api.setSubscriptionTier(initialStatus.resolveSubscriptionTier(verified = !isLegacySession))
                        _state.value = AuthUiState.Authenticated(initialStatus, statusVerified = !isLegacySession)
                        refreshOfflineReserveBackgroundWork()
                    }
                },
            )
        }
    }

    fun startDeviceFlow() {
        val generation = cancelAuthenticationWork()
        cancelOfflineReserveBackgroundWork()
        pollJob = scope.launch {
            if (!isCurrent(generation)) return@launch
            _state.value = AuthUiState.LoggedOut(isLoading = true)
            val deviceId = withContext(ioDispatcher) {
                storageMutex.withLock { storage.getOrCreateDeviceId() }
            }
            if (!isCurrent(generation)) return@launch
            val codeResult = api.requestDeviceCode(
                deviceId = deviceId,
                deviceName = "YaWave ($platformName)",
            )
            if (!isCurrent(generation)) return@launch
            val code = codeResult.getOrElse { err ->
                _state.value = AuthUiState.LoggedOut(error = err.message ?: "Ошибка запроса кода")
                return@launch
            }

            openVerificationUrl(code.urlWithCode)
            _state.value = AuthUiState.LoggedOut(deviceCode = code)

            var intervalSec = code.interval.coerceAtLeast(3).toLong()
            val maxValidSec = minOf(code.expiresIn.toLong().coerceAtLeast(1L), 300L)
            var elapsedSec = 0L

            while (elapsedSec < maxValidSec) {
                delay(intervalSec * 1_000L)
                if (!isCurrent(generation)) return@launch
                elapsedSec += intervalSec
                val poll = api.pollDeviceToken(code.deviceCode)
                if (!isCurrent(generation)) return@launch
                when (poll) {
                    is DevicePollResult.Authorized -> {
                        val session = poll.tokens.toAuthSession(clientHeader = YaMusicApi.pickRandomClient())
                        verifyAndApplySession(session, saveOnSuccess = true, generation = generation)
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
        cancelAuthenticationWork()
        restoreCurrentToken()
        cancelOfflineReserveBackgroundWork()
        _state.value = AuthUiState.LoggedOut()
    }

    fun openVerificationPage(url: String) {
        openVerificationUrl(url)
    }

    fun logout() {
        val logoutGen = cancelAuthenticationWork()
        val cachedToken = currentSession?.accessToken
        currentSession = null
        api.clearToken()
        cancelOfflineReserveBackgroundWork()
        PlatformLocalNotifications.cancelBackgroundSchedule()
        _state.value = AuthUiState.LoggedOut()

        scope.launch {
            val tokenToRevoke = withContext(NonCancellable + ioDispatcher) {
                storageMutex.withLock {
                    if (savedSessionGeneration < logoutGen) {
                        val token = cachedToken ?: runCatching { storage.loadSession()?.accessToken }.getOrNull()
                        runCatching { storage.clearSession() }
                        token
                    } else {
                        cachedToken
                    }
                }
            }
            if (!tokenToRevoke.isNullOrBlank()) {
                api.revokeToken(tokenToRevoke)
            }
        }
    }

    fun updateCachedAccountStatus(status: AccountStatusResult) {
        val existing = currentSession ?: return
        val existingUid = existing.accountStatus?.account?.uid
        val newUid = status.account?.uid
        if (existingUid != null && existingUid != newUid) return
        val generation = sessionGeneration
        val updated = existing.copy(
            accountStatus = status,
            sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
            statusVerifiedAtEpochSec = currentEpochSeconds(),
        )
        currentSession = updated
        api.setSubscriptionTier(status.resolveSubscriptionTier(verified = true))
        if (_state.value is AuthUiState.Authenticated) {
            _state.value = AuthUiState.Authenticated(status, statusVerified = true)
        }
        scope.launch(ioDispatcher) {
            storageMutex.withLock {
                if (generation == sessionGeneration && currentSession?.accessToken == updated.accessToken) {
                    storage.saveSession(updated)
                    savedSessionGeneration = maxOf(savedSessionGeneration, generation)
                }
            }
        }
    }

    private fun isAuthenticationFailure(error: Throwable): Boolean = when (error) {
        is ApiProtectionException.Unauthorized -> true
        is ApiProtectionException -> false
        else -> {
            val msg = error.message.orEmpty()
            msg.contains("401") ||
                msg.contains("invalid_grant", ignoreCase = true) ||
                msg.contains("invalid_token", ignoreCase = true)
        }
    }

    private suspend fun tryRefresh(refreshToken: String, clientHeader: String): AuthSession? {
        return api.refreshToken(refreshToken).getOrNull()?.toAuthSession(clientHeader = clientHeader)
    }

    private suspend fun verifyAndApplySession(session: AuthSession, saveOnSuccess: Boolean, generation: Long) {
        if (!isCurrent(generation)) return
        val effectiveClient = session.clientHeader?.takeIf { it.isNotBlank() } ?: YaMusicApi.CLIENT
        api.setClientHeader(effectiveClient)
        val result = api.getAccountStatus(session.accessToken)
        if (!isCurrent(generation)) return
        result.fold(
            onSuccess = { status ->
                val updatedSession = session.copy(
                    accountStatus = status,
                    sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
                    statusVerifiedAtEpochSec = currentEpochSeconds(),
                    clientHeader = effectiveClient,
                )
                if (saveOnSuccess) {
                    withContext(ioDispatcher) {
                        storageMutex.withLock {
                            if (generation == sessionGeneration) {
                                storage.saveSession(updatedSession)
                                savedSessionGeneration = maxOf(savedSessionGeneration, generation)
                            }
                        }
                    }
                    if (!isCurrent(generation)) return
                }
                currentSession = updatedSession
                api.setToken(updatedSession.accessToken)
                api.setClientHeader(effectiveClient)
                api.setSubscriptionTier(status.resolveSubscriptionTier(verified = true))
                _state.value = AuthUiState.Authenticated(status, statusVerified = true)
                refreshOfflineReserveBackgroundWork()
            },
            onFailure = { err ->
                val previous = currentSession
                if (previous != null && !isAuthenticationFailure(err)) {
                    val verified = previous.sessionSchemaVersion >= CURRENT_SESSION_SCHEMA_VERSION
                    val prevStatus = if (verified) {
                        previous.accountStatus ?: AccountStatusResult()
                    } else {
                        previous.accountStatus?.copy(plus = null) ?: AccountStatusResult()
                    }
                    api.setToken(previous.accessToken)
                    api.setClientHeader(previous.clientHeader)
                    api.setSubscriptionTier(prevStatus.resolveSubscriptionTier(verified = verified))
                    _state.value = AuthUiState.Authenticated(prevStatus, statusVerified = verified)
                    refreshOfflineReserveBackgroundWork()
                } else {
                    if (previous != null || !saveOnSuccess) {
                        withContext(ioDispatcher) {
                            storageMutex.withLock {
                                if (generation == sessionGeneration) {
                                    storage.clearSession()
                                }
                            }
                        }
                        if (!isCurrent(generation)) return
                    }
                    currentSession = null
                    api.clearToken()
                    cancelOfflineReserveBackgroundWork()
                    _state.value = AuthUiState.LoggedOut(
                        error = err.message ?: "Не удалось выполнить вход",
                    )
                }
            },
        )
    }

    private fun TokenPair.toAuthSession(clientHeader: String): AuthSession {
        val expiresAt = expiresIn?.let { currentEpochSeconds() + it }
        return AuthSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochSec = expiresAt,
            clientHeader = clientHeader,
        )
    }

    private fun cancelAuthenticationWork(): Long {
        sessionGeneration++
        restoreJob?.cancel()
        restoreJob = null
        pollJob?.cancel()
        pollJob = null
        return sessionGeneration
    }

    private suspend fun isCurrent(generation: Long): Boolean {
        if (generation == sessionGeneration && currentCoroutineContext().isActive) return true
        // getAccountStatus also applies its token internally, even when its caller was superseded.
        restoreCurrentToken()
        return false
    }

    private fun restoreCurrentToken() {
        val session = currentSession
        api.clearToken()
        if (session != null) {
            api.setToken(session.accessToken)
            api.setClientHeader(session.clientHeader)
            val verified = session.sessionSchemaVersion >= CURRENT_SESSION_SCHEMA_VERSION
            api.setSubscriptionTier(session.accountStatus.resolveSubscriptionTier(verified = verified))
        }
    }
}
