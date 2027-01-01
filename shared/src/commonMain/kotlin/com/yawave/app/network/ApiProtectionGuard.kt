package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.model.WAVE_SHADOWBAN_ERR
import io.ktor.http.Headers
import kotlin.concurrent.Volatile
import kotlin.math.ceil
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ApiProtectionGuard(
    private val nowMs: () -> Long = ::currentEpochMillis,
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
    @Volatile var onCooldownChanged: ((untilEpochMs: Long, kind: ProtectionEventKind) -> Unit)? = null,
    private val jitterMs: () -> Long = { Random.nextLong(0L, 5_001L) },
) {
    private val _state = MutableStateFlow(AccountProtectionState())
    val state: StateFlow<AccountProtectionState> = _state.asStateFlow()

    private val pacerMutex = Mutex()
    private val resetSignal = MutableStateFlow(0L)
    private var observedResetSignal = 0L

    private var tokens = 0.0
    private var lastRefillMs = Long.MIN_VALUE
    private var pacerTier: SubscriptionTier? = null
    private val lastClassSlotMs = mutableMapOf<RequestClass, Long>()

    fun setSubscriptionTier(tier: SubscriptionTier) {
        _state.update { current ->
            if (current.tier == tier) current else current.copy(tier = tier)
        }
    }

    fun resetForAccountChange() {
        _state.value = AccountProtectionState()
        resetSignal.update { it + 1L }
    }

    fun restorePersistedCooldown(untilEpochMs: Long, kind: ProtectionEventKind) {
        if (kind == ProtectionEventKind.None) return
        val now = nowMs()
        if (untilEpochMs <= now) return
        val clamped = minOf(untilEpochMs, now + MAX_PERSISTED_COOLDOWN_MS)
        val scope = if (kind == ProtectionEventKind.WaveShadowbanned) {
            ProtectionBlockScope.WaveOnly
        } else {
            ProtectionBlockScope.GlobalApi
        }
        _state.update { current ->
            if (clamped > current.blockedUntilEpochMs) {
                current.copy(
                    activeEvent = kind,
                    blockScope = scope,
                    blockedUntilEpochMs = clamped,
                    captchaUrl = if (kind == ProtectionEventKind.CaptchaRequired) current.captchaUrl else null,
                )
            } else {
                current
            }
        }
    }

    fun isBlocked(requestClass: RequestClass): Boolean =
        _state.value.isBlockedAt(nowMs(), requestClass)

    suspend fun acquire(requestClass: RequestClass) {
        val currentState = _state.value
        val now = nowMs()
        if (currentState.isBlockedAt(now, requestClass)) {
            throw ApiProtectionException.CooldownActive(
                kind = currentState.activeEvent,
                retryAtEpochMs = currentState.blockedUntilEpochMs,
                message = cooldownMessage(currentState, now),
            )
        }

        var waitMs = 0L
        var spacingMs = 0L
        var reservedMs = 0L
        var prevSlotMs: Long? = null
        var reservationResetSignal = 0L

        pacerMutex.withLock {
            val currentReset = resetSignal.value
            if (currentReset != observedResetSignal) {
                observedResetSignal = currentReset
                tokens = 0.0
                lastRefillMs = Long.MIN_VALUE
                pacerTier = null
                lastClassSlotMs.clear()
            }
            reservationResetSignal = observedResetSignal

            val reserveNow = nowMs()
            val tier = _state.value.tier
            val profile = pacingProfile(tier)
            if (lastRefillMs == Long.MIN_VALUE) {
                tokens = profile.burst
                lastRefillMs = reserveNow
            } else if (reserveNow < lastRefillMs) {
                lastRefillMs = reserveNow
                tokens = minOf(tokens, profile.burst)
                lastClassSlotMs.clear()
            } else {
                val elapsed = reserveNow - lastRefillMs
                if (elapsed > 0L) {
                    tokens = minOf(profile.burst, tokens + elapsed.toDouble() / profile.refillIntervalMs)
                    lastRefillMs = reserveNow
                }
                if (pacerTier != tier) {
                    tokens = minOf(tokens, profile.burst)
                }
            }
            pacerTier = tier

            val tokenReadyMs = if (tokens >= 1.0) {
                reserveNow
            } else {
                reserveNow + ceil((1.0 - tokens) * profile.refillIntervalMs).toLong()
            }
            spacingMs = profile.minSpacingMs(requestClass)
            val classReadyMs = if (spacingMs > 0L) {
                val prev = lastClassSlotMs[requestClass]
                prevSlotMs = prev
                if (prev != null) prev + spacingMs else reserveNow
            } else {
                reserveNow
            }

            reservedMs = maxOf(reserveNow, tokenReadyMs, classReadyMs)
            tokens -= 1.0
            if (spacingMs > 0L) {
                lastClassSlotMs[requestClass] = reservedMs
            }
            waitMs = (reservedMs - reserveNow).coerceAtLeast(0L)
        }

        if (waitMs > 0L) {
            try {
                sleepMs(waitMs)
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    pacerMutex.withLock {
                        if (resetSignal.value == observedResetSignal && reservationResetSignal == observedResetSignal) {
                            val profile = pacingProfile(_state.value.tier)
                            tokens = minOf(profile.burst, tokens + 1.0)
                            if (spacingMs > 0L && lastClassSlotMs[requestClass] == reservedMs) {
                                if (prevSlotMs != null) {
                                    lastClassSlotMs[requestClass] = prevSlotMs
                                } else {
                                    lastClassSlotMs.remove(requestClass)
                                }
                            }
                        }
                    }
                }
                throw ce
            }
            val afterNow = nowMs()
            val afterState = _state.value
            if (afterState.isBlockedAt(afterNow, requestClass)) {
                throw ApiProtectionException.CooldownActive(
                    kind = afterState.activeEvent,
                    retryAtEpochMs = afterState.blockedUntilEpochMs,
                    message = cooldownMessage(afterState, afterNow),
                )
            }
        }
    }

    fun recordSuccess() {
        val now = nowMs()
        _state.update { current ->
            val expired = current.activeEvent != ProtectionEventKind.None && now >= current.blockedUntilEpochMs
            when {
                !expired && current.consecutiveRateLimits == 0 -> current
                expired -> current.copy(
                    activeEvent = ProtectionEventKind.None,
                    blockScope = null,
                    blockedUntilEpochMs = 0L,
                    consecutiveRateLimits = 0,
                    captchaUrl = null,
                    detailMessage = null,
                )
                else -> current.copy(consecutiveRateLimits = 0)
            }
        }
    }

    fun isCaptchaResponse(
        statusCode: Int,
        headers: Headers,
        bodyText: String,
        contentType: String?,
    ): Boolean {
        val hasCaptchaHeader = headers.names().any { name ->
            name.equals("x-yandex-captcha", ignoreCase = true) ||
                name.equals("x-captcha-url", ignoreCase = true) ||
                name.contains("captcha", ignoreCase = true)
        }
        if (hasCaptchaHeader) return true

        val isHtml200 = statusCode == 200 && contentType?.contains("text/html", ignoreCase = true) == true
        if (statusCode != 403 && !isHtml200) return false

        val lower = bodyText.lowercase()
        return lower.contains("smartcaptcha") ||
            lower.contains("showcaptcha") ||
            lower.contains("checkboxcaptcha") ||
            lower.contains("captcha.required") ||
            lower.contains("\"captcha\"") ||
            (lower.contains("<form") && lower.contains("captcha"))
    }

    fun classifyAndRecordHttpFailure(
        statusCode: Int,
        headers: Headers,
        bodyText: String,
        contentType: String?,
    ): ApiProtectionException {
        if (statusCode == 401) {
            return ApiProtectionException.Unauthorized(
                message = "Требуется повторная авторизация (HTTP 401)",
                httpStatus = 401,
            )
        }
        if (statusCode == 451) {
            return ApiProtectionException.UnavailableForLegalReasons(
                message = "Контент недоступен по правовым причинам (HTTP 451)",
            )
        }

        val now = nowMs()
        if (statusCode == 429) {
            val retryAfterMs = parseRetryAfterMs(headers["Retry-After"], now)
            val jitter = jitterMs().coerceIn(0L, MAX_JITTER_MS)
            var delayMs = 0L
            var until = 0L
            val message = "Слишком много запросов к Яндекс Музыке (HTTP 429)"
            _state.update { current ->
                val expBackoff = minOf(
                    RATE_LIMIT_BASE_MS * (1L shl current.consecutiveRateLimits.coerceIn(0, 4)),
                    RATE_LIMIT_MAX_MS,
                )
                delayMs = maxOf(retryAfterMs ?: 0L, expBackoff) + jitter
                until = now + delayMs
                current.copy(
                    activeEvent = ProtectionEventKind.RateLimited,
                    blockScope = ProtectionBlockScope.GlobalApi,
                    blockedUntilEpochMs = until,
                    consecutiveRateLimits = current.consecutiveRateLimits + 1,
                    captchaUrl = null,
                    detailMessage = message,
                )
            }
            onCooldownChanged?.invoke(until, ProtectionEventKind.RateLimited)
            return ApiProtectionException.RateLimited(
                message = message,
                retryAfterMs = delayMs,
                retryAtEpochMs = until,
            )
        }

        if (isCaptchaResponse(statusCode, headers, bodyText, contentType)) {
            val captchaUrl = extractCaptchaUrl(headers, bodyText)
            var until = 0L
            val message = "Яндекс запросил подтверждение (капчу)"
            _state.update { current ->
                val duration = if (current.activeEvent == ProtectionEventKind.CaptchaRequired) {
                    CAPTCHA_ESCALATED_COOLDOWN_MS
                } else {
                    CAPTCHA_COOLDOWN_MS
                }
                until = now + duration
                current.copy(
                    activeEvent = ProtectionEventKind.CaptchaRequired,
                    blockScope = ProtectionBlockScope.GlobalApi,
                    blockedUntilEpochMs = until,
                    captchaUrl = captchaUrl,
                    detailMessage = message,
                )
            }
            onCooldownChanged?.invoke(until, ProtectionEventKind.CaptchaRequired)
            return ApiProtectionException.CaptchaRequired(
                message = message,
                captchaUrl = captchaUrl,
                retryAtEpochMs = until,
                httpStatus = statusCode,
            )
        }

        if (statusCode == 403) {
            val parsedError = extractErrorText(bodyText)
            val combinedLower = buildString {
                if (parsedError.name != null) append(parsedError.name).append(' ')
                if (parsedError.message != null) append(parsedError.message).append(' ')
                append(bodyText)
            }.lowercase()

            if (SUBSCRIPTION_KEYWORDS.any { combinedLower.contains(it) }) {
                return ApiProtectionException.SubscriptionRequired(
                    message = parsedError.message?.takeIf { it.isNotBlank() }
                        ?: "Действие доступно только с подпиской Яндекс Плюс",
                    httpStatus = 403,
                )
            }

            val isRestricted = ACCESS_RESTRICTED_KEYWORDS.any { combinedLower.contains(it) }
            val duration = if (isRestricted) ACCESS_RESTRICTED_COOLDOWN_MS else AMBIGUOUS_403_COOLDOWN_MS
            val message = parsedError.message?.takeIf { it.isNotBlank() }
                ?: if (isRestricted) {
                    "Доступ к API Яндекс Музыки временно ограничен (HTTP 403)"
                } else {
                    "Запрос отклонён сервером (HTTP 403). Включена защитная пауза"
                }
            val until = now + duration
            _state.update { current ->
                current.copy(
                    activeEvent = ProtectionEventKind.AccessRestricted,
                    blockScope = ProtectionBlockScope.GlobalApi,
                    blockedUntilEpochMs = until,
                    captchaUrl = null,
                    detailMessage = message,
                )
            }
            onCooldownChanged?.invoke(until, ProtectionEventKind.AccessRestricted)
            return ApiProtectionException.AccessRestricted(
                message = message,
                retryAtEpochMs = until,
                httpStatus = 403,
            )
        }

        val fallbackMessage = "Запрос отклонён сервером (HTTP $statusCode)"
        val until = now + FALLBACK_COOLDOWN_MS
        _state.update { current ->
            current.copy(
                activeEvent = ProtectionEventKind.AccessRestricted,
                blockScope = ProtectionBlockScope.GlobalApi,
                blockedUntilEpochMs = until,
                captchaUrl = null,
                detailMessage = fallbackMessage,
            )
        }
        onCooldownChanged?.invoke(until, ProtectionEventKind.AccessRestricted)
        return ApiProtectionException.AccessRestricted(
            message = fallbackMessage,
            retryAtEpochMs = until,
            httpStatus = statusCode,
        )
    }

    fun recordWaveShadowban(
        message: String = WAVE_SHADOWBAN_ERR,
    ): ApiProtectionException.WaveShadowbanned {
        val now = nowMs()
        var until = 0L
        var preservedGlobal = false
        _state.update { current ->
            if (current.blockScope == ProtectionBlockScope.GlobalApi && current.blockedUntilEpochMs > now) {
                preservedGlobal = true
                until = current.blockedUntilEpochMs
                current
            } else {
                preservedGlobal = false
                val duration = if (current.activeEvent == ProtectionEventKind.WaveShadowbanned) {
                    WAVE_SHADOWBAN_ESCALATED_COOLDOWN_MS
                } else {
                    WAVE_SHADOWBAN_COOLDOWN_MS
                }
                until = now + duration
                current.copy(
                    activeEvent = ProtectionEventKind.WaveShadowbanned,
                    blockScope = ProtectionBlockScope.WaveOnly,
                    blockedUntilEpochMs = until,
                    captchaUrl = null,
                    detailMessage = message,
                )
            }
        }
        if (!preservedGlobal) {
            onCooldownChanged?.invoke(until, ProtectionEventKind.WaveShadowbanned)
        }
        return ApiProtectionException.WaveShadowbanned(
            message = message,
            retryAtEpochMs = until,
        )
    }

    fun clearCooldownManually() {
        _state.update { current ->
            current.copy(
                activeEvent = ProtectionEventKind.None,
                blockScope = null,
                blockedUntilEpochMs = 0L,
                captchaUrl = null,
                detailMessage = null,
            )
        }
        onCooldownChanged?.invoke(0L, ProtectionEventKind.None)
    }

    internal fun parseRetryAfterMs(headerValue: String?, nowEpochMs: Long): Long? {
        val raw = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds ->
            if (seconds <= 0L) return null
            val ms = if (seconds > MAX_RETRY_AFTER_MS / 1_000L) {
                MAX_RETRY_AFTER_MS
            } else {
                seconds * 1_000L
            }
            return ms.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
        }

        val match = HTTP_DATE_REGEX.matchEntire(raw) ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = MONTH_MAP[match.groupValues[2].lowercase()] ?: return null
        val year = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].toIntOrNull() ?: return null
        val minute = match.groupValues[5].toIntOrNull() ?: return null
        val second = match.groupValues[6].toIntOrNull() ?: return null

        if (day !in 1..daysInMonth(year, month)) return null
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..60) return null

        val days = daysFromCivil(year, month, day)
        val targetEpochSec = days * 86_400L + hour * 3_600L + minute * 60L + second
        val deltaMs = targetEpochSec * 1_000L - nowEpochMs
        if (deltaMs <= 0L) return null
        return deltaMs.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
    }

    fun maxConcurrentRequests(): Int =
        if (_state.value.tier == SubscriptionTier.Plus) 2 else 1

    fun maxConcurrentDownloads(configured: Int): Int {
        val normalized = (if (configured <= 0) 2 else configured).coerceIn(1, 4)
        return if (_state.value.tier != SubscriptionTier.Plus) {
            normalized.coerceAtMost(2)
        } else {
            normalized
        }
    }

    private data class PacingProfile(
        val burst: Double,
        val refillIntervalMs: Long,
        val streamResolveSpacingMs: Long,
        val waveSpacingMs: Long,
        val manualDownloadSpacingMs: Long,
        val backgroundAutoSpacingMs: Long,
    ) {
        fun minSpacingMs(requestClass: RequestClass): Long = when (requestClass) {
            RequestClass.StreamResolve -> streamResolveSpacingMs
            RequestClass.Wave -> waveSpacingMs
            RequestClass.ManualDownload -> manualDownloadSpacingMs
            RequestClass.BackgroundAuto -> backgroundAutoSpacingMs
            RequestClass.Interactive,
            RequestClass.Catalog,
            -> 0L
        }
    }

    private data class ParsedErrorText(
        val name: String? = null,
        val message: String? = null,
    )

    private fun pacingProfile(tier: SubscriptionTier): PacingProfile =
        if (tier == SubscriptionTier.Plus) PLUS_PROFILE else RESTRICTED_PROFILE

    private fun extractCaptchaUrl(headers: Headers, bodyText: String): String? {
        headers["x-captcha-url"]?.takeIf { it.isNotBlank() }?.let { return it }
        headers["x-yandex-captcha"]
            ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            ?.let { return it }
        headers["location"]?.takeIf { it.isNotBlank() }?.let { return it }

        val obj = parseJsonObject(bodyText) ?: return null
        val captchaObj = obj["captcha"] as? JsonObject
        (captchaObj?.get("url") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        (obj["redirect_url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        (obj["x_captcha_url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private fun extractErrorText(bodyText: String): ParsedErrorText {
        val obj = parseJsonObject(bodyText) ?: return ParsedErrorText()
        val errorObj = obj["error"] as? JsonObject ?: return ParsedErrorText()
        val name = runCatching { errorObj["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        val message = runCatching { errorObj["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        return ParsedErrorText(name = name, message = message)
    }

    private fun parseJsonObject(bodyText: String): JsonObject? {
        val trimmed = bodyText.trim()
        if (!trimmed.startsWith('{')) return null
        return runCatching { LENIENT_JSON.parseToJsonElement(trimmed).jsonObject }.getOrNull()
    }

    private fun cooldownMessage(state: AccountProtectionState, nowMs: Long): String {
        val remaining = state.remainingSecondsAt(nowMs)
        return when (state.activeEvent) {
            ProtectionEventKind.RateLimited ->
                "Слишком много запросов к Яндекс Музыке. Повторите через $remaining сек."
            ProtectionEventKind.CaptchaRequired ->
                "Яндекс запросил подтверждение (капчу). Повторите через $remaining сек."
            ProtectionEventKind.AccessRestricted ->
                "Доступ к API временно ограничен. Повторите через $remaining сек."
            ProtectionEventKind.WaveShadowbanned ->
                state.detailMessage ?: WAVE_SHADOWBAN_ERR
            ProtectionEventKind.None ->
                "Запрос временно приостановлен. Повторите через $remaining сек."
        }
    }

    companion object {
        internal const val MAX_PERSISTED_COOLDOWN_MS = 30 * 60_000L

        private const val RATE_LIMIT_BASE_MS = 30_000L
        private const val RATE_LIMIT_MAX_MS = 15 * 60_000L
        private const val MAX_JITTER_MS = 5_000L
        private const val CAPTCHA_COOLDOWN_MS = 5 * 60_000L
        private const val CAPTCHA_ESCALATED_COOLDOWN_MS = 15 * 60_000L
        private const val ACCESS_RESTRICTED_COOLDOWN_MS = 15 * 60_000L
        private const val AMBIGUOUS_403_COOLDOWN_MS = 2 * 60_000L
        private const val FALLBACK_COOLDOWN_MS = 60_000L
        private const val WAVE_SHADOWBAN_COOLDOWN_MS = 10 * 60_000L
        private const val WAVE_SHADOWBAN_ESCALATED_COOLDOWN_MS = 30 * 60_000L
        private const val MIN_RETRY_AFTER_MS = 1_000L
        private const val MAX_RETRY_AFTER_MS = 3_600_000L

        private val PLUS_PROFILE = PacingProfile(
            burst = 8.0,
            refillIntervalMs = 166L,
            streamResolveSpacingMs = 200L,
            waveSpacingMs = 500L,
            manualDownloadSpacingMs = 300L,
            backgroundAutoSpacingMs = 300L,
        )

        private val RESTRICTED_PROFILE = PacingProfile(
            burst = 3.0,
            refillIntervalMs = 650L,
            streamResolveSpacingMs = 1_200L,
            waveSpacingMs = 2_000L,
            manualDownloadSpacingMs = 1_500L,
            backgroundAutoSpacingMs = 2_500L,
        )

        private val SUBSCRIPTION_KEYWORDS = listOf(
            "no-plus",
            "no_plus",
            "no-subscription",
            "subscription",
            "plus-required",
            "plus_required",
            "not-available-for-user",
            "license",
        )

        private val ACCESS_RESTRICTED_KEYWORDS = listOf(
            "access restricted",
            "api access",
            "blocked",
            "banned",
            "forbidden",
            "denied",
        )

        private val LENIENT_JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        private val HTTP_DATE_REGEX = Regex(
            """^(?:[A-Za-z]{3},\s+)?(\d{1,2})\s+([A-Za-z]{3})\s+(\d{4})\s+(\d{2}):(\d{2}):(\d{2})\s+(?:GMT|UTC)$""",
        )

        private val MONTH_MAP = mapOf(
            "jan" to 1,
            "feb" to 2,
            "mar" to 3,
            "apr" to 4,
            "may" to 5,
            "jun" to 6,
            "jul" to 7,
            "aug" to 8,
            "sep" to 9,
            "oct" to 10,
            "nov" to 11,
            "dec" to 12,
        )

        private fun isLeapYear(year: Int): Boolean =
            (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

        private fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeapYear(year)) 29 else 28
            else -> 0
        }

        // Howard Hinnant's civil-from-days inverse: days since 1970-01-01.
        private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
            val y = (if (month <= 2) year - 1 else year).toLong()
            val era = (if (y >= 0L) y else y - 399L) / 400L
            val yoe = y - era * 400L
            val m = month.toLong()
            val doy = (153L * (if (m > 2L) m - 3L else m + 9L) + 2L) / 5L + day.toLong() - 1L
            val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
            return era * 146_097L + doe - 719_468L
        }
    }
}
