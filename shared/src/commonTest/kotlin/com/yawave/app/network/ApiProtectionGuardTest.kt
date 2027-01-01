package com.yawave.app.network

import com.yawave.app.auth.AuthSession
import com.yawave.app.auth.CURRENT_SESSION_SCHEMA_VERSION
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountPermissions
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.resolveSubscriptionTier
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class ApiProtectionGuardTest {

    private class FakeClock(var now: Long = 1_700_000_000_000L) {
        val sleeps = mutableListOf<Long>()

        fun guard(
            jitter: Long = 0L,
            onCooldownChanged: ((Long, ProtectionEventKind) -> Unit)? = null,
        ): ApiProtectionGuard = ApiProtectionGuard(
            nowMs = { now },
            sleepMs = { ms ->
                sleeps += ms
                now += ms
            },
            onCooldownChanged = onCooldownChanged,
            jitterMs = { jitter },
        )
    }

    @Test
    fun pacingBurstAndRefillForPlusFreeAndUnknown() = runTest {
        // Plus: burst 8, refill 166ms
        val plusClock = FakeClock()
        val plusGuard = plusClock.guard().apply { setSubscriptionTier(SubscriptionTier.Plus) }
        repeat(8) { plusGuard.acquire(RequestClass.Catalog) }
        assertTrue(plusClock.sleeps.isEmpty(), "Plus should allow burst of 8 without sleep")
        plusGuard.acquire(RequestClass.Catalog)
        assertEquals(listOf(166L), plusClock.sleeps)

        // Plus StreamResolve min spacing 200ms
        val plusStreamClock = FakeClock()
        val plusStreamGuard = plusStreamClock.guard().apply { setSubscriptionTier(SubscriptionTier.Plus) }
        plusStreamGuard.acquire(RequestClass.StreamResolve)
        plusStreamGuard.acquire(RequestClass.StreamResolve)
        assertEquals(listOf(200L), plusStreamClock.sleeps)

        // Plus Wave min spacing 500ms, ManualDownload min spacing 300ms
        val plusWaveClock = FakeClock()
        val plusWaveGuard = plusWaveClock.guard().apply { setSubscriptionTier(SubscriptionTier.Plus) }
        plusWaveGuard.acquire(RequestClass.Wave)
        plusWaveGuard.acquire(RequestClass.Wave)
        assertEquals(listOf(500L), plusWaveClock.sleeps)

        val plusDlClock = FakeClock()
        val plusDlGuard = plusDlClock.guard().apply { setSubscriptionTier(SubscriptionTier.Plus) }
        plusDlGuard.acquire(RequestClass.ManualDownload)
        plusDlGuard.acquire(RequestClass.ManualDownload)
        assertEquals(listOf(300L), plusDlClock.sleeps)

        // Free: burst 3, refill 650ms
        val freeClock = FakeClock()
        val freeGuard = freeClock.guard().apply { setSubscriptionTier(SubscriptionTier.Free) }
        repeat(3) { freeGuard.acquire(RequestClass.Catalog) }
        assertTrue(freeClock.sleeps.isEmpty(), "Free should allow burst of 3 without sleep")
        freeGuard.acquire(RequestClass.Catalog)
        assertEquals(listOf(650L), freeClock.sleeps)

        // Unknown: restricted same as Free
        val unknownClock = FakeClock()
        val unknownGuard = unknownClock.guard()
        assertEquals(SubscriptionTier.Unknown, unknownGuard.state.value.tier)
        repeat(3) { unknownGuard.acquire(RequestClass.Catalog) }
        assertTrue(unknownClock.sleeps.isEmpty())
        unknownGuard.acquire(RequestClass.Catalog)
        assertEquals(listOf(650L), unknownClock.sleeps)

        // Free Wave min spacing 2000ms, StreamResolve 1200ms, ManualDownload 1500ms
        val freeSpacingClock = FakeClock()
        val freeSpacingGuard = freeSpacingClock.guard().apply { setSubscriptionTier(SubscriptionTier.Free) }
        freeSpacingGuard.acquire(RequestClass.Wave)
        freeSpacingGuard.acquire(RequestClass.Wave)
        assertEquals(listOf(2_000L), freeSpacingClock.sleeps)

        freeSpacingClock.sleeps.clear()
        freeSpacingGuard.acquire(RequestClass.StreamResolve)
        freeSpacingGuard.acquire(RequestClass.StreamResolve)
        assertEquals(listOf(1_200L), freeSpacingClock.sleeps)

        freeSpacingClock.sleeps.clear()
        freeSpacingGuard.acquire(RequestClass.ManualDownload)
        freeSpacingGuard.acquire(RequestClass.ManualDownload)
        assertEquals(listOf(1_500L), freeSpacingClock.sleeps)
    }

    @Test
    fun backgroundAutoPacedForFreeAndUnknownAndBlockedOnCooldown() = runTest {
        val unknownClock = FakeClock()
        val unknownGuard = unknownClock.guard()
        unknownGuard.acquire(RequestClass.BackgroundAuto)
        unknownGuard.acquire(RequestClass.BackgroundAuto)
        assertEquals(listOf(2_500L), unknownClock.sleeps)

        val freeClock = FakeClock()
        val freeGuard = freeClock.guard()
        freeGuard.setSubscriptionTier(SubscriptionTier.Free)
        freeGuard.acquire(RequestClass.BackgroundAuto)
        freeGuard.acquire(RequestClass.BackgroundAuto)
        assertEquals(listOf(2_500L), freeClock.sleeps)

        // GlobalApi breaker still blocks BackgroundAuto immediately
        freeGuard.classifyAndRecordHttpFailure(429, headersOf(HttpHeaders.RetryAfter, "60"), "", null)
        assertTrue(freeGuard.isBlocked(RequestClass.BackgroundAuto))
        assertFailsWith<ApiProtectionException.CooldownActive> {
            freeGuard.acquire(RequestClass.BackgroundAuto)
        }

        val plusClock = FakeClock()
        val plusGuard = plusClock.guard()
        plusGuard.setSubscriptionTier(SubscriptionTier.Plus)
        plusGuard.acquire(RequestClass.BackgroundAuto)
        plusGuard.acquire(RequestClass.BackgroundAuto)
        assertEquals(listOf(300L), plusClock.sleeps)
    }

    @Test
    fun parseRetryAfterHandlesDeltaSecondsHttpDateClampingAndInvalid() {
        val guard = FakeClock().guard()
        // Base epoch: Wed, 21 Oct 2026 07:28:00 GMT
        val baseEpochSec = 1_792_567_680L
        val baseEpochMs = baseEpochSec * 1_000L

        assertEquals(120_000L, guard.parseRetryAfterMs("120", baseEpochMs))
        assertEquals(1_000L, guard.parseRetryAfterMs("1", baseEpochMs))
        assertEquals(3_600_000L, guard.parseRetryAfterMs("99999", baseEpochMs))
        assertEquals(3_600_000L, guard.parseRetryAfterMs("999999999999999999", baseEpochMs))
        assertNull(guard.parseRetryAfterMs("0", baseEpochMs))
        assertNull(guard.parseRetryAfterMs("-10", baseEpochMs))

        // HTTP-date: +90s
        assertEquals(
            90_000L,
            guard.parseRetryAfterMs("Wed, 21 Oct 2026 07:29:30 GMT", baseEpochMs),
        )
        // HTTP-date clamped max 1h
        assertEquals(
            3_600_000L,
            guard.parseRetryAfterMs("Wed, 21 Oct 2026 10:28:00 GMT", baseEpochMs),
        )
        // HTTP-date clamped min 1s when slightly in the future
        assertEquals(
            1_000L,
            guard.parseRetryAfterMs("Wed, 21 Oct 2026 07:28:01 GMT", baseEpochMs + 500L),
        )
        // Past date and invalid formats
        assertNull(guard.parseRetryAfterMs("Wed, 21 Oct 2026 07:27:59 GMT", baseEpochMs))
        assertNull(guard.parseRetryAfterMs("not-a-date", baseEpochMs))
        assertNull(guard.parseRetryAfterMs("31 Feb 2026 00:00:00 GMT", baseEpochMs))
        assertNull(guard.parseRetryAfterMs("", baseEpochMs))
        assertNull(guard.parseRetryAfterMs(null, baseEpochMs))
    }

    @Test
    fun rateLimitExponentialBackoffHonorsRetryAfterAndResetsOnSuccess() {
        val clock = FakeClock()
        val persisted = mutableListOf<Pair<Long, ProtectionEventKind>>()
        val guard = clock.guard(jitter = 0L) { until, kind ->
            persisted += until to kind
        }

        val first = guard.classifyAndRecordHttpFailure(429, Headers.Empty, "", null)
        assertIs<ApiProtectionException.RateLimited>(first)
        assertEquals(30_000L, first.retryAfterMs)
        assertEquals(1, guard.state.value.consecutiveRateLimits)

        val second = guard.classifyAndRecordHttpFailure(429, Headers.Empty, "", null)
        assertIs<ApiProtectionException.RateLimited>(second)
        assertEquals(60_000L, second.retryAfterMs)
        assertEquals(2, guard.state.value.consecutiveRateLimits)

        val third = guard.classifyAndRecordHttpFailure(429, Headers.Empty, "", null)
        assertIs<ApiProtectionException.RateLimited>(third)
        assertEquals(120_000L, third.retryAfterMs)
        assertEquals(3, guard.state.value.consecutiveRateLimits)

        // Larger Retry-After header wins over expBackoff (240s)
        val withHeader = guard.classifyAndRecordHttpFailure(
            429,
            headersOf(HttpHeaders.RetryAfter, "600"),
            "",
            null,
        )
        assertIs<ApiProtectionException.RateLimited>(withHeader)
        assertEquals(600_000L, withHeader.retryAfterMs)
        assertEquals(4, guard.state.value.consecutiveRateLimits)

        // Subsequent 429 stays capped <= 15m
        val fifth = guard.classifyAndRecordHttpFailure(429, Headers.Empty, "", null)
        assertIs<ApiProtectionException.RateLimited>(fifth)
        assertTrue(fifth.retryAfterMs <= 15 * 60_000L)
        assertEquals(480_000L, fifth.retryAfterMs)

        // Advance past cooldown and call recordSuccess -> resets consecutiveRateLimits & clears event
        clock.now = fifth.retryAtEpochMs!! + 1L
        guard.recordSuccess()
        assertEquals(0, guard.state.value.consecutiveRateLimits)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        val afterReset = guard.classifyAndRecordHttpFailure(429, Headers.Empty, "", null)
        assertIs<ApiProtectionException.RateLimited>(afterReset)
        assertEquals(30_000L, afterReset.retryAfterMs)
        assertTrue(persisted.all { it.second == ProtectionEventKind.RateLimited })
    }

    @Test
    fun httpFailureClassificationCoversAllCases() {
        val clock = FakeClock()
        val guard = clock.guard(jitter = 0L)

        // 401 -> Unauthorized (no breaker trip)
        val unauth = guard.classifyAndRecordHttpFailure(401, Headers.Empty, "", null)
        assertIs<ApiProtectionException.Unauthorized>(unauth)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        // 451 -> UnavailableForLegalReasons (no breaker trip)
        val legal = guard.classifyAndRecordHttpFailure(451, Headers.Empty, "", null)
        assertIs<ApiProtectionException.UnavailableForLegalReasons>(legal)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        // 403 no-plus / subscription -> SubscriptionRequired (no breaker trip)
        val noPlus = guard.classifyAndRecordHttpFailure(
            403,
            Headers.Empty,
            """{"error":{"name":"no-plus","message":"Subscription required"}}""",
            "application/json",
        )
        assertIs<ApiProtectionException.SubscriptionRequired>(noPlus)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        val sub = guard.classifyAndRecordHttpFailure(
            403,
            Headers.Empty,
            """{"error":{"name":"subscription-error","message":"Need plus"}}""",
            "application/json",
        )
        assertIs<ApiProtectionException.SubscriptionRequired>(sub)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        // 403 SmartCaptcha JSON -> CaptchaRequired + captchaUrl
        val captchaJson = guard.classifyAndRecordHttpFailure(
            403,
            Headers.Empty,
            """{"captcha":{"url":"https://passport.yandex.ru/showcaptcha?foo=bar"}}""",
            "application/json",
        )
        assertIs<ApiProtectionException.CaptchaRequired>(captchaJson)
        assertEquals("https://passport.yandex.ru/showcaptcha?foo=bar", captchaJson.captchaUrl)
        assertEquals(clock.now + 5 * 60_000L, captchaJson.retryAtEpochMs)

        // Second CaptchaRequired escalates to 15m
        val captchaHtml = guard.classifyAndRecordHttpFailure(
            200,
            headersOf("x-captcha-url", "https://yandex.ru/showcaptcha"),
            "<html><body><form>SmartCaptcha</form></body></html>",
            "text/html; charset=utf-8",
        )
        assertIs<ApiProtectionException.CaptchaRequired>(captchaHtml)
        assertEquals("https://yandex.ru/showcaptcha", captchaHtml.captchaUrl)
        assertEquals(clock.now + 15 * 60_000L, captchaHtml.retryAtEpochMs)

        guard.clearCooldownManually()
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        // 403 "API access restricted" -> AccessRestricted 15m
        val restricted = guard.classifyAndRecordHttpFailure(
            403,
            Headers.Empty,
            """{"error":{"name":"forbidden","message":"API access restricted"}}""",
            "application/json",
        )
        assertIs<ApiProtectionException.AccessRestricted>(restricted)
        assertEquals(clock.now + 15 * 60_000L, restricted.retryAtEpochMs)

        guard.clearCooldownManually()

        // Ambiguous 403 -> AccessRestricted 2m (NOT Unauthorized)
        val ambiguous = guard.classifyAndRecordHttpFailure(
            403,
            Headers.Empty,
            """{"error":{"name":"mystery","message":"something went wrong"}}""",
            "application/json",
        )
        assertIs<ApiProtectionException.AccessRestricted>(ambiguous)
        assertEquals(clock.now + 2 * 60_000L, ambiguous.retryAtEpochMs)
    }

    @Test
    fun waveShadowbanOnlyBlocksWaveAndBackgroundAuto() = runTest {
        val clock = FakeClock()
        val guard = clock.guard().apply { setSubscriptionTier(SubscriptionTier.Plus) }

        val err = guard.recordWaveShadowban()
        assertEquals(ProtectionBlockScope.WaveOnly, guard.state.value.blockScope)
        assertEquals(clock.now + 10 * 60_000L, err.retryAtEpochMs)

        assertTrue(guard.isBlocked(RequestClass.Wave))
        assertTrue(guard.isBlocked(RequestClass.BackgroundAuto))
        assertFalse(guard.isBlocked(RequestClass.Catalog))
        assertFalse(guard.isBlocked(RequestClass.Interactive))
        assertFalse(guard.isBlocked(RequestClass.StreamResolve))

        // Allowed classes proceed normally
        guard.acquire(RequestClass.Catalog)
        guard.acquire(RequestClass.Interactive)
        guard.acquire(RequestClass.StreamResolve)

        // Wave & BackgroundAuto fail fast with CooldownActive
        assertFailsWith<ApiProtectionException.CooldownActive> {
            guard.acquire(RequestClass.Wave)
        }
        assertFailsWith<ApiProtectionException.CooldownActive> {
            guard.acquire(RequestClass.BackgroundAuto)
        }
        assertTrue(clock.sleeps.isEmpty())

        // Escalation on repeated shadowban -> 30m
        val escalated = guard.recordWaveShadowban()
        assertEquals(clock.now + 30 * 60_000L, escalated.retryAtEpochMs)
    }

    @Test
    fun cooldownActiveFailsFastWithoutSleeping() = runTest {
        val clock = FakeClock()
        val guard = clock.guard(jitter = 0L)
        guard.classifyAndRecordHttpFailure(429, Headers.Empty, "", null)

        val ex = assertFailsWith<ApiProtectionException.CooldownActive> {
            guard.acquire(RequestClass.Interactive)
        }
        assertEquals(ProtectionEventKind.RateLimited, ex.kind)
        assertTrue(clock.sleeps.isEmpty(), "Fast-fail must not sleep")
    }

    @Test
    fun restorePersistedCooldownClampsClockSkewAndIgnoresExpired() {
        val clock = FakeClock()
        val guard = clock.guard()

        // Expired -> ignored
        guard.restorePersistedCooldown(clock.now - 1_000L, ProtectionEventKind.RateLimited)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        // None -> ignored
        guard.restorePersistedCooldown(clock.now + 60_000L, ProtectionEventKind.None)
        assertEquals(ProtectionEventKind.None, guard.state.value.activeEvent)

        // Clock skew > 30m -> clamped to 30m
        guard.restorePersistedCooldown(clock.now + 24 * 60 * 60_000L, ProtectionEventKind.RateLimited)
        assertEquals(ProtectionEventKind.RateLimited, guard.state.value.activeEvent)
        assertEquals(ProtectionBlockScope.GlobalApi, guard.state.value.blockScope)
        assertEquals(clock.now + 30 * 60_000L, guard.state.value.blockedUntilEpochMs)

        // WaveShadowbanned uses WaveOnly scope
        guard.resetForAccountChange()
        guard.restorePersistedCooldown(clock.now + 5 * 60_000L, ProtectionEventKind.WaveShadowbanned)
        assertEquals(ProtectionBlockScope.WaveOnly, guard.state.value.blockScope)
        assertEquals(clock.now + 5 * 60_000L, guard.state.value.blockedUntilEpochMs)
    }

    @Test
    fun concurrencyLimitsMatchTier() {
        val guard = FakeClock().guard()

        // Unknown
        assertEquals(1, guard.maxConcurrentRequests())
        assertEquals(2, guard.maxConcurrentDownloads(0))
        assertEquals(1, guard.maxConcurrentDownloads(1))
        assertEquals(2, guard.maxConcurrentDownloads(2))
        assertEquals(2, guard.maxConcurrentDownloads(9))

        // Free
        guard.setSubscriptionTier(SubscriptionTier.Free)
        assertEquals(1, guard.maxConcurrentRequests())
        assertEquals(2, guard.maxConcurrentDownloads(0))
        assertEquals(1, guard.maxConcurrentDownloads(1))
        assertEquals(2, guard.maxConcurrentDownloads(2))
        assertEquals(2, guard.maxConcurrentDownloads(9))

        // Plus
        guard.setSubscriptionTier(SubscriptionTier.Plus)
        assertEquals(2, guard.maxConcurrentRequests())
        assertEquals(2, guard.maxConcurrentDownloads(0))
        assertEquals(1, guard.maxConcurrentDownloads(1))
        assertEquals(2, guard.maxConcurrentDownloads(2))
        assertEquals(4, guard.maxConcurrentDownloads(9))
    }

    @Test
    fun sessionSchemaAndResolveSubscriptionTierBehaveCorrectly() {
        val plusStatus = AccountStatusResult(
            account = AccountInfo(uid = 1L),
            plus = PlusInfo(hasPlus = true, isTutorialCompleted = true),
            permissions = AccountPermissions(until = "2027-01-01", values = listOf("landing-play")),
        )
        val freeStatus = AccountStatusResult(plus = PlusInfo(hasPlus = false))

        assertEquals(SubscriptionTier.Unknown, plusStatus.resolveSubscriptionTier(verified = false))
        assertEquals(SubscriptionTier.Unknown, (null as AccountStatusResult?).resolveSubscriptionTier(verified = true))
        assertEquals(SubscriptionTier.Plus, plusStatus.resolveSubscriptionTier(verified = true))
        assertEquals(SubscriptionTier.Free, freeStatus.resolveSubscriptionTier(verified = true))

        val legacySession = AuthSession(accessToken = "tok", accountStatus = plusStatus)
        assertEquals(0, legacySession.sessionSchemaVersion)
        assertFalse(legacySession.hasVerifiedTruthfulPlus)

        val currentSession = AuthSession(
            accessToken = "tok",
            accountStatus = plusStatus,
            sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
            statusVerifiedAtEpochSec = 1_700_000_000L,
        )
        assertTrue(currentSession.hasVerifiedTruthfulPlus)
    }

    @Test
    fun extractCaptchaUrlHandlesNonPrimitiveJsonWithoutCrashing() {
        val clock = FakeClock()
        val guard = clock.guard()

        val ex = guard.classifyAndRecordHttpFailure(
            statusCode = 403,
            headers = Headers.Empty,
            bodyText = """{"captcha":{"url":{"nested":1}},"redirect_url":["bad"],"x_captcha_url":{"obj":true},"smartcaptcha":true}""",
            contentType = "application/json",
        )
        assertIs<ApiProtectionException.CaptchaRequired>(ex)
        assertNull(ex.captchaUrl)
        assertEquals(ProtectionEventKind.CaptchaRequired, guard.state.value.activeEvent)
        assertEquals(ProtectionBlockScope.GlobalApi, guard.state.value.blockScope)
        assertTrue(guard.isBlocked(RequestClass.Catalog))
    }

    @Test
    fun recordWaveShadowbanDoesNotDowngradeActiveGlobalCooldown() {
        val clock = FakeClock()
        val events = mutableListOf<Pair<Long, ProtectionEventKind>>()
        val guard = clock.guard(onCooldownChanged = { until, kind -> events += until to kind })

        val captchaEx = guard.classifyAndRecordHttpFailure(
            statusCode = 403,
            headers = headersOf("x-captcha-url", "https://music.yandex.ru/captcha"),
            bodyText = "",
            contentType = "text/html",
        )
        assertIs<ApiProtectionException.CaptchaRequired>(captchaEx)
        val globalUntil = guard.state.value.blockedUntilEpochMs
        assertEquals(1, events.size)

        val shadowbanEx = guard.recordWaveShadowban()
        assertEquals(globalUntil, shadowbanEx.retryAtEpochMs)
        assertEquals(ProtectionBlockScope.GlobalApi, guard.state.value.blockScope)
        assertEquals(ProtectionEventKind.CaptchaRequired, guard.state.value.activeEvent)
        assertEquals(globalUntil, guard.state.value.blockedUntilEpochMs)
        assertEquals("https://music.yandex.ru/captcha", guard.state.value.captchaUrl)
        assertEquals(1, events.size, "onCooldownChanged must not fire for WaveShadowbanned while GlobalApi is active")
    }

    @Test
    fun acquireRollsBackTokensAndClassSlotOnCancellation() = runTest {
        var now = 1_700_000_000_000L
        var cancelNextSleep = false
        val sleeps = mutableListOf<Long>()
        val guard = ApiProtectionGuard(
            nowMs = { now },
            sleepMs = { ms ->
                if (cancelNextSleep) {
                    throw CancellationException("skip cancelled")
                }
                sleeps += ms
                now += ms
            },
            jitterMs = { 0L },
        )
        guard.setSubscriptionTier(SubscriptionTier.Free) // burst=3, refill=650ms, StreamResolve spacing=1200ms

        // First StreamResolve uses 1 of 3 burst tokens and sets lastClassSlotMs = now.
        guard.acquire(RequestClass.StreamResolve)
        assertTrue(sleeps.isEmpty())

        // Simulate 5 rapid skips that get cancelled while waiting in sleepMs.
        cancelNextSleep = true
        repeat(5) {
            assertFailsWith<CancellationException> {
                guard.acquire(RequestClass.StreamResolve)
            }
        }
        cancelNextSleep = false

        // Burst tokens must not have been leaked: 2 Catalog calls should still succeed without sleeping.
        guard.acquire(RequestClass.Catalog)
        guard.acquire(RequestClass.Catalog)
        assertTrue(sleeps.isEmpty(), "Cancelled acquires leaked burst tokens: $sleeps")

        // Advance past the original 1200ms spacing window: next StreamResolve must not sleep
        // (proving lastClassSlotMs was rolled back rather than pushed forward by cancelled acquires).
        now += 1_200L
        guard.acquire(RequestClass.StreamResolve)
        assertTrue(sleeps.isEmpty(), "Cancelled acquires left lastClassSlotMs pushed forward: $sleeps")
    }
}
