package com.yawave.app.network

import io.ktor.client.request.get
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class YaMusicApiOfflineModeTest {
    @Test
    fun offlineModeBlocksApiAndOAuthRequestsBeforeHttpEngine() = runTest {
        var requests = 0
        val engine = MockEngine.create {
            addHandler {
                requests++
                respond("{}", HttpStatusCode.OK)
            }
        }
        val api = YaMusicApi(HttpClientFactory.create(engine))
        api.offlineMode = true
        try {
            assertTrue(api.accountSettings().isFailure)
            assertTrue(api.refreshToken("refresh-token").isFailure)
            assertTrue(api.fetchBytes("https://example.test/audio.mp3").isFailure)
            assertFailsWith<IllegalStateException> {
                api.client.get("https://example.test/direct")
            }
            assertEquals(0, requests)
        } finally {
            api.offlineMode = false
            api.close()
        }
    }
}
