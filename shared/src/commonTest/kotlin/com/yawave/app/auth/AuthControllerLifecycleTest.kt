package com.yawave.app.auth

import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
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
            val controller = AuthController(api, storage, "test", backgroundScope, openVerificationUrl = { true })
            runCurrent()
            requested.await()
            controller.startDeviceFlow()
            runCurrent()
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
}
