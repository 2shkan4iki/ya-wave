package com.yawave.app.network

enum class SubscriptionTier {
    Unknown,
    Free,
    Plus,
    ;

    val isConfirmedPlus: Boolean get() = this == Plus
    val isRestrictedSafeMode: Boolean get() = this != Plus
}

enum class RequestClass {
    Interactive,
    Catalog,
    StreamResolve,
    Wave,
    ManualDownload,
    BackgroundAuto,
}

enum class ProtectionBlockScope {
    GlobalApi,
    WaveOnly,
}

enum class ProtectionEventKind {
    None,
    RateLimited,
    CaptchaRequired,
    AccessRestricted,
    WaveShadowbanned,
}

data class AccountProtectionState(
    val tier: SubscriptionTier = SubscriptionTier.Unknown,
    val activeEvent: ProtectionEventKind = ProtectionEventKind.None,
    val blockScope: ProtectionBlockScope? = null,
    val blockedUntilEpochMs: Long = 0L,
    val consecutiveRateLimits: Int = 0,
    val captchaUrl: String? = null,
    val detailMessage: String? = null,
) {
    fun isBlockedAt(nowMs: Long, requestClass: RequestClass): Boolean {
        if (activeEvent == ProtectionEventKind.None || blockedUntilEpochMs <= nowMs) return false
        return when (blockScope) {
            ProtectionBlockScope.GlobalApi -> true
            ProtectionBlockScope.WaveOnly ->
                requestClass == RequestClass.Wave || requestClass == RequestClass.BackgroundAuto
            null -> false
        }
    }

    fun remainingSecondsAt(nowMs: Long): Long =
        ((blockedUntilEpochMs - nowMs).coerceAtLeast(0L) + 999L) / 1_000L
}

sealed class ApiProtectionException(
    message: String,
    val httpStatus: Int? = null,
    val retryAtEpochMs: Long? = null,
) : IllegalStateException(message) {
    class Unauthorized(
        message: String,
        httpStatus: Int = 401,
    ) : ApiProtectionException(message = message, httpStatus = httpStatus)

    class CaptchaRequired(
        message: String,
        val captchaUrl: String? = null,
        retryAtEpochMs: Long,
        httpStatus: Int = 403,
    ) : ApiProtectionException(message = message, httpStatus = httpStatus, retryAtEpochMs = retryAtEpochMs)

    class AccessRestricted(
        message: String,
        retryAtEpochMs: Long,
        httpStatus: Int = 403,
    ) : ApiProtectionException(message = message, httpStatus = httpStatus, retryAtEpochMs = retryAtEpochMs)

    class SubscriptionRequired(
        message: String,
        httpStatus: Int = 403,
    ) : ApiProtectionException(message = message, httpStatus = httpStatus)

    class RateLimited(
        message: String,
        val retryAfterMs: Long,
        retryAtEpochMs: Long,
    ) : ApiProtectionException(message = message, httpStatus = 429, retryAtEpochMs = retryAtEpochMs)

    class UnavailableForLegalReasons(
        message: String,
    ) : ApiProtectionException(message = message, httpStatus = 451)

    class WaveShadowbanned(
        message: String,
        retryAtEpochMs: Long,
    ) : ApiProtectionException(message = message, httpStatus = 200, retryAtEpochMs = retryAtEpochMs)

    class AdSubstituted(
        val requestedTrackId: String,
        val returnedTrackId: String,
        message: String = "Аудиопоток недоступен без подписки Яндекс Плюс",
    ) : ApiProtectionException(message = message, httpStatus = 200)

    class CooldownActive(
        val kind: ProtectionEventKind,
        retryAtEpochMs: Long,
        message: String,
    ) : ApiProtectionException(message = message, retryAtEpochMs = retryAtEpochMs)
}
