package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LrclibOfflineTest {
    @Test
    fun disabledFetchMakesNoRequestsAndDoesNotCacheAMiss() = runTest {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond(
                """{"syncedLyrics":"[00:01.00] Saved line"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        try {
            val api = LrclibApi(client)
            api.enabled = false
            assertNull(api.fetch("1", "Song", "Artist", "", 180_000L))
            assertEquals(0, requests)
            api.enabled = true
            assertNotNull(api.fetch("1", "Song", "Artist", "", 180_000L))
            assertEquals(1, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun disabledFetchReturnsCachedLyricsWithoutRequests() = runTest {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond(
                """{"syncedLyrics":"[00:01.00] Saved line"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        try {
            val api = LrclibApi(client)
            val online = assertNotNull(api.fetch("1", "Song", "Artist", "", 180_000L))
            api.enabled = false
            assertEquals(online, api.fetch("1", "Song", "Artist", "", 180_000L))
            assertEquals(1, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun disablingDuringRequestDoesNotCacheAnIncompleteMiss() = runTest {
        val requestStarted = CompletableDeferred<Unit>()
        val releaseResponse = CompletableDeferred<Unit>()
        val paths = mutableListOf<String>()
        val client = HttpClient(MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                paths += request.url.encodedPath
                if (paths.size == 1) {
                    requestStarted.complete(Unit)
                    releaseResponse.await()
                    respond("{}", HttpStatusCode.NotFound)
                } else {
                    respond(
                        """{"syncedLyrics":"[00:01.00] Saved line"}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
        })
        try {
            val api = LrclibApi(client)
            val interruptedFetch = async { api.fetch("1", "Song", "Artist", "", 180_000L) }
            runCurrent()
            assertTrue(requestStarted.isCompleted)
            api.enabled = false
            releaseResponse.complete(Unit)
            runCurrent()
            assertNull(interruptedFetch.await())
            assertEquals(listOf("/lrclib/get"), paths)

            api.enabled = true
            val retried = assertNotNull(api.fetch("1", "Song", "Artist", "", 180_000L))
            assertEquals("Saved line", retried.synced.single().text)
            assertEquals(listOf("/lrclib/get", "/lrclib/get"), paths)
            api.enabled = false
            assertEquals(retried, api.fetch("1", "Song", "Artist", "", 180_000L))
            assertEquals(2, paths.size)
        } finally {
            releaseResponse.complete(Unit)
            client.close()
        }
    }
}
