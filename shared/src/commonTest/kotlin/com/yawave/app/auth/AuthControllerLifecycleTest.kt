package com.yawave.app.auth

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.network.model.PlusInfo
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class AuthControllerLifecycleTest {
    private class Storage(var session: AuthSession? = null) : TokenStorage {
        override fun getOrCreateDeviceId(): String = "test-device"
        override fun loadSession(): AuthSession? = session
        override fun saveSession(session: AuthSession) { this.session = session }
        override fun clearSession() { session = null }
    }

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private fun status(uid: Long) = """{"result":{"account":{"uid":$uid},"plus":{"hasPlus":true}}}"""
    private val deviceCode = """{"device_code":"test-code","user_code":"test-user-code","verification_url":"https://example.test/device","interval":3}"""

    @Test
    fun logoutCannotBeUndoneByAnInFlightRestore() = runTest {
        val release = CompletableDeferred<Unit>()
        val requested = CompletableDeferred<Unit>()
        val storage = Storage(AuthSession("old-token", accountStatus = AccountStatusResult(AccountInfo(uid = 42))))
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                if (request.url.encodedPath == "/account/status") {
                    requested.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    respond(status(42), headers = jsonHeaders)
                } else respond("{}", headers = jsonHeaders)
            }
        }
        val api = YaMusicApi(HttpClientFactory.create(engine))
        api.offlineMode = false
        try {
            val controller = AuthController(api, storage, "test", backgroundScope)
            runCurrent()
            requested.await()
            controller.logout()
            release.complete(Unit)
            runCurrent()
            assertNull(storage.session)
            assertIs<AuthUiState.LoggedOut>(controller.state.value)
            assertEquals("", api.token)
        } finally {
            release.complete(Unit)
            api.close()
        }
    }

    @Test
    fun oldRestoreFailureCannotClearANewerDeviceLogin() = runTest {
        val release = CompletableDeferred<Unit>()
        val requested = CompletableDeferred<Unit>()
        val storage = Storage(AuthSession("old-token"))
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when (request.url.encodedPath) {
                    "/device/code" -> respond(deviceCode, headers = jsonHeaders)
                    "/token" -> respond("""{"access_token":"new-token"}""", headers = jsonHeaders)
                    "/account/status" -> if (request.headers[HttpHeaders.Authorization] == "OAuth old-token") {
                        requested.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                        respond("{}", status = HttpStatusCode.Unauthorized, headers = jsonHeaders)
                    } else respond(status(43), headers = jsonHeaders)
                    else -> error("Unexpected request ${request.url.encodedPath}")
                }
            }
        }
        val api = YaMusicApi(HttpClientFactory.create(engine))
        api.offlineMode = false
        try {
            val openedUrls = mutableListOf<String>()
            val controller = AuthController(
                api,
                storage,
                "test",
                backgroundScope,
                openVerificationUrl = { url -> openedUrls.add(url); true },
            )
            runCurrent()
            requested.await()
            controller.startDeviceFlow()
            runCurrent()
            assertEquals(listOf("https://example.test/device?user_code=test-user-code"), openedUrls)
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(43L, storage.session?.accountStatus?.account?.uid)
            release.complete(Unit)
            runCurrent()
            assertEquals("new-token", storage.session?.accessToken)
            assertEquals(43L, assertIs<AuthUiState.Authenticated>(controller.state.value).accountStatus.account?.uid)
            assertEquals("new-token", api.token)
        } finally {
            release.complete(Unit)
            api.close()
        }
    }

    @Test
    fun cancelledDeviceVerificationCannotSaveItsSession() = runTest {
        val release = CompletableDeferred<Unit>()
        val requested = CompletableDeferred<Unit>()
        val storage = Storage()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when (request.url.encodedPath) {
                    "/device/code" -> respond(deviceCode, headers = jsonHeaders)
                    "/token" -> respond("""{"access_token":"new-token"}""", headers = jsonHeaders)
                    "/account/status" -> {
                        requested.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                        respond(status(43), headers = jsonHeaders)
                    }
                    else -> error("Unexpected request ${request.url.encodedPath}")
                }
            }
        }
        val api = YaMusicApi(HttpClientFactory.create(engine))
        api.offlineMode = false
        try {
            val controller = AuthController(api, storage, "test", backgroundScope, openVerificationUrl = { true })
            runCurrent()
            controller.startDeviceFlow()
            runCurrent()
            advanceTimeBy(3_000)
            runCurrent()
            requested.await()
            controller.cancelDeviceFlow()
            release.complete(Unit)
            runCurrent()
            assertNull(storage.session)
            assertIs<AuthUiState.LoggedOut>(controller.state.value)
            assertEquals("", api.token)
        } finally {
            release.complete(Unit)
            api.close()
        }
    }

    @Test
    fun protectionFailures403Captcha403RestrictedAnd429PreserveSessionAndSkipRefresh() = runTest {
        val cases = listOf(
            Triple(
                "403-captcha",
                HttpStatusCode.Forbidden,
                """{"type":"captcha","captcha":{"captcha-url":"https://ya.ru/showcaptcha"}}""",
            ),
            Triple(
                "403-restricted",
                HttpStatusCode.Forbidden,
                """{"error":{"name":"access-denied","message":"API access restricted"}}""",
            ),
            Triple(
                "429-rate-limit",
                HttpStatusCode.TooManyRequests,
                """{"error":{"name":"too-many-requests"}}""",
            ),
        )
        for ((name, statusCode, body) in cases) {
            var refreshCalls = 0
            val savedSession = AuthSession(
                accessToken = "valid-token",
                refreshToken = "refresh-token",
                accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = true)),
                sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
            )
            val storage = Storage(savedSession)
            val engine = MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    when (request.url.encodedPath) {
                        "/token" -> {
                            refreshCalls++
                            respond("""{"access_token":"refreshed-token"}""", headers = jsonHeaders)
                        }
                        "/account/status" -> respond(
                            body,
                            status = statusCode,
                            headers = if (statusCode == HttpStatusCode.TooManyRequests) {
                                headersOf(
                                    HttpHeaders.ContentType to listOf("application/json"),
                                    HttpHeaders.RetryAfter to listOf("60"),
                                )
                            } else jsonHeaders,
                        )
                        else -> error("Unexpected request ${request.url.encodedPath}")
                    }
                }
            }
            val api = YaMusicApi(HttpClientFactory.create(engine)).apply { offlineMode = false }
            try {
                val controller = AuthController(api, storage, "test", backgroundScope)
                runCurrent()
                assertEquals(0, refreshCalls, "$name must not trigger token refresh")
                assertEquals("valid-token", storage.session?.accessToken, "$name must preserve stored session")
                assertEquals("valid-token", api.token, "$name must keep token")
                val auth = assertIs<AuthUiState.Authenticated>(controller.state.value, "$name must stay authenticated")
                assertTrue(auth.statusVerified, "$name should keep verified status for current schema session")
            } finally {
                api.close()
            }
        }
    }

    @Test
    fun unauthorized401RefreshesOrLogsOutCleanly() = runTest {
        // With refresh token: refreshes and saves CURRENT_SESSION_SCHEMA_VERSION
        var refreshCalls = 0
        val storageWithRefresh = Storage(
            AuthSession(
                accessToken = "expired-token",
                refreshToken = "refresh-token",
                accountStatus = AccountStatusResult(AccountInfo(uid = 42)),
                sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
            ),
        )
        val refreshEngine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when (request.url.encodedPath) {
                    "/account/status" -> if (request.headers[HttpHeaders.Authorization] == "OAuth expired-token") {
                        respond("{}", status = HttpStatusCode.Unauthorized, headers = jsonHeaders)
                    } else {
                        respond(status(42), headers = jsonHeaders)
                    }
                    "/token" -> {
                        refreshCalls++
                        respond("""{"access_token":"new-token","refresh_token":"new-refresh"}""", headers = jsonHeaders)
                    }
                    else -> error("Unexpected request ${request.url.encodedPath}")
                }
            }
        }
        val refreshApi = YaMusicApi(HttpClientFactory.create(refreshEngine)).apply { offlineMode = false }
        try {
            val controller = AuthController(refreshApi, storageWithRefresh, "test", backgroundScope)
            runCurrent()
            assertEquals(1, refreshCalls)
            assertEquals("new-token", storageWithRefresh.session?.accessToken)
            assertEquals(CURRENT_SESSION_SCHEMA_VERSION, storageWithRefresh.session?.sessionSchemaVersion)
            assertNotNull(storageWithRefresh.session?.statusVerifiedAtEpochSec)
            val auth = assertIs<AuthUiState.Authenticated>(controller.state.value)
            assertTrue(auth.statusVerified)
            assertEquals(SubscriptionTier.Plus, refreshApi.subscriptionTier)
        } finally {
            refreshApi.close()
        }

        // Without refresh token: clears session and logs out
        val storageNoRefresh = Storage(
            AuthSession(
                accessToken = "expired-token",
                accountStatus = AccountStatusResult(AccountInfo(uid = 42)),
                sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
            ),
        )
        val logoutEngine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { respond("{}", status = HttpStatusCode.Unauthorized, headers = jsonHeaders) }
        }
        val logoutApi = YaMusicApi(HttpClientFactory.create(logoutEngine)).apply { offlineMode = false }
        try {
            val controller = AuthController(logoutApi, storageNoRefresh, "test", backgroundScope)
            runCurrent()
            assertNull(storageNoRefresh.session)
            assertIs<AuthUiState.LoggedOut>(controller.state.value)
            assertEquals("", logoutApi.token)
        } finally {
            logoutApi.close()
        }
    }

    @Test
    fun legacySessionStripsCachedPlusUntilVerifiedAndMigratesOnSuccess() = runTest {
        var failWithCaptcha = true
        val legacySession = AuthSession(
            accessToken = "legacy-token",
            accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = true)),
            sessionSchemaVersion = 0,
        )
        val storage = Storage(legacySession)
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                if (failWithCaptcha) {
                    respond(
                        """{"type":"captcha","captcha":{"captcha-url":"https://ya.ru/showcaptcha"}}""",
                        status = HttpStatusCode.Forbidden,
                        headers = jsonHeaders,
                    )
                } else {
                    respond(status(42), headers = jsonHeaders)
                }
            }
        }
        val api = YaMusicApi(HttpClientFactory.create(engine)).apply { offlineMode = false }
        try {
            val controller = AuthController(api, storage, "test", backgroundScope)
            runCurrent()
            val unverified = assertIs<AuthUiState.Authenticated>(controller.state.value)
            assertFalse(unverified.statusVerified)
            assertNull(unverified.accountStatus.plus)
            assertEquals(SubscriptionTier.Unknown, api.subscriptionTier)
            assertNotNull(storage.session)

            failWithCaptcha = false
            api.protectionGuard.clearCooldownManually()
            controller.restoreSession()
            runCurrent()
            val verified = assertIs<AuthUiState.Authenticated>(controller.state.value)
            assertTrue(verified.statusVerified)
            assertEquals(true, verified.accountStatus.plus?.hasPlus)
            assertEquals(SubscriptionTier.Plus, api.subscriptionTier)
            assertEquals(CURRENT_SESSION_SCHEMA_VERSION, storage.session?.sessionSchemaVersion)
            assertNotNull(storage.session?.statusVerifiedAtEpochSec)

            // updateCachedAccountStatus updates matching UID and ignores mismatched UID
            val updatedStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = false))
            controller.updateCachedAccountStatus(updatedStatus)
            runCurrent()
            assertEquals(false, assertIs<AuthUiState.Authenticated>(controller.state.value).accountStatus.plus?.hasPlus)
            assertEquals(SubscriptionTier.Free, api.subscriptionTier)
            assertEquals(false, storage.session?.accountStatus?.plus?.hasPlus)

            controller.updateCachedAccountStatus(AccountStatusResult(AccountInfo(uid = 99), PlusInfo(hasPlus = true)))
            runCurrent()
            assertEquals(42L, storage.session?.accountStatus?.account?.uid)
            assertEquals(SubscriptionTier.Free, api.subscriptionTier)
        } finally {
            api.close()
        }
    }

    @Test
    fun deviceCodeUrlWithCodePrefillsAndHandlesEdgeCases() {
        assertEquals(
            "https://ya.ru/device?user_code=h5nbcr6c",
            DeviceCodeResponse(
                deviceCode = "dev",
                userCode = "h5nbcr6c",
                verificationUrl = "https://ya.ru/device/",
            ).urlWithCode,
        )
        assertEquals(
            "https://oauth.yandex.ru/device?lang=ru&user_code=AB%20CD",
            DeviceCodeResponse(
                deviceCode = "dev",
                userCode = "AB CD",
                verificationUrl = "https://oauth.yandex.ru/device?lang=ru",
            ).urlWithCode,
        )
        assertEquals(
            "https://ya.ru/device?user_code=already",
            DeviceCodeResponse(
                deviceCode = "dev",
                userCode = "other",
                verificationUrl = "https://ya.ru/device?user_code=already",
            ).urlWithCode,
        )
        assertEquals(
            "https://ya.ru/device?custom=1",
            DeviceCodeResponse(
                deviceCode = "dev",
                userCode = "h5nbcr6c",
                verificationUrl = "https://ya.ru/device",
                verificationUriComplete = "https://ya.ru/device?custom=1",
            ).urlWithCode,
        )
    }

    @Test
    fun deviceLoginPicksAndPersistsClientHeaderAcrossRestoreAndRefresh() = runTest {
        val seenStatusClients = mutableListOf<String?>()
        var refreshCalls = 0
        var failOldWith401 = false
        val storage = Storage()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when (request.url.encodedPath) {
                    "/device/code" -> respond(deviceCode, headers = jsonHeaders)
                    "/token" -> {
                        val tokenName = if (refreshCalls++ == 0) "token-1" else "token-2"
                        respond("""{"access_token":"$tokenName","refresh_token":"refresh-$refreshCalls"}""", headers = jsonHeaders)
                    }
                    "/account/status" -> {
                        seenStatusClients.add(request.headers["X-Yandex-Music-Client"])
                        if (failOldWith401 && request.headers[HttpHeaders.Authorization] == "OAuth token-1") {
                            respond("{}", status = HttpStatusCode.Unauthorized, headers = jsonHeaders)
                        } else {
                            respond(status(42), headers = jsonHeaders)
                        }
                    }
                    else -> error("Unexpected request ${request.url.encodedPath}")
                }
            }
        }
        val api = YaMusicApi(
            HttpClientFactory.create(engine),
            protectionGuard = ApiProtectionGuard(sleepMs = {}),
        ).apply { offlineMode = false }
        try {
            val controller = AuthController(api, storage, "test", backgroundScope, openVerificationUrl = { true })
            runCurrent()
            controller.startDeviceFlow()
            runCurrent()
            advanceTimeBy(3_000)
            runCurrent()

            val chosenClient = assertNotNull(storage.session?.clientHeader)
            assertTrue(chosenClient in YaMusicApi.CLIENTS)
            assertEquals(chosenClient, api.clientHeader)
            assertEquals(listOf<String?>(chosenClient), seenStatusClients)

            // Restore keeps the saved clientHeader instead of picking a new one
            api.setClientHeader(YaMusicApi.CLIENTS.first { it != chosenClient })
            controller.restoreSession()
            runCurrent()
            assertEquals(chosenClient, api.clientHeader)
            assertEquals(chosenClient, storage.session?.clientHeader)
            assertEquals(chosenClient, seenStatusClients.last())

            // Token refresh on 401 preserves the same clientHeader
            failOldWith401 = true
            controller.restoreSession()
            runCurrent()
            assertEquals("token-2", storage.session?.accessToken)
            assertEquals(chosenClient, api.clientHeader)
            assertEquals(chosenClient, storage.session?.clientHeader)
            assertEquals(chosenClient, seenStatusClients.last())

            // Logout resets clientHeader to default
            controller.logout()
            runCurrent()
            assertNull(storage.session)
            assertEquals(YaMusicApi.CLIENT, api.clientHeader)
        } finally {
            api.close()
        }
    }
}
