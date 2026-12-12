package com.yawave.app.offline.reactions

import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.HttpClientFactory
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.BeforeTest
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class OfflineReactionsTest {
    @BeforeTest
    fun enableNetworkForApiTests() {
        HttpClientFactory.offlineMode = false
    }

    @AfterTest
    fun resetNetworkPolicy() {
        HttpClientFactory.offlineMode = false
    }

    @Test
    fun desiredReactionSurvivesRestartAndIsIsolatedByAccount() = runTest {
        val storage = InMemoryOfflineReactionStorage()
        OfflineReactions(storage, "42").record("7", "7:9", true, false, emptySet(), emptySet())

        assertEquals(setOf("7"), OfflineReactions(storage, "42").snapshot().likedIds)
        assertTrue(OfflineReactions(storage, "43").snapshot().likedIds.isEmpty())
    }

    @Test
    fun repeatedChangesCoalesceAndOverrideBootstrapSnapshots() = runTest {
        val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
        reactions.record("7", "7:9", true, false, emptySet(), emptySet())
        reactions.record("7", "7:9", false, true, setOf("7"), emptySet())
        val merged = reactions.merge(setOf("7", "8"), emptySet())

        assertEquals(setOf("8"), merged.likedIds)
        assertEquals(setOf("7"), merged.dislikedIds)
        assertEquals(1, merged.pending.size)
    }

    @Test
    fun failedUploadRetainsDesiredStateAndPendingAction() = runTest {
        val api = YaMusicApi(HttpClient(MockEngine {
            respond("unavailable", HttpStatusCode.ServiceUnavailable)
        }))
        val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
        reactions.record("7", "7:9", true, false, emptySet(), emptySet())

        assertTrue(reactions.sync(api).isFailure)
        assertEquals(setOf("7"), reactions.snapshot().likedIds)
        assertEquals(1, reactions.snapshot().pending.size)
        api.close()
    }

    @Test
    fun successfulUploadRemovesOppositeReactionBeforeAddingDesiredReaction() = runTest {
        val paths = mutableListOf<String>()
        val api = YaMusicApi(HttpClient(MockEngine { request ->
            paths += request.url.encodedPath
            respond("{\"result\":{}}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }))
        val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
        reactions.record("7", "7:9", true, false, emptySet(), setOf("7"))

        assertTrue(reactions.sync(api).isSuccess)
        assertEquals(listOf("/users/42/dislikes/tracks/remove", "/users/42/likes/tracks/add-multiple"), paths)
        assertTrue(reactions.snapshot().pending.isEmpty())
        api.close()
    }

    @Test
    fun changeMadeDuringUploadRemainsPending() = runTest {
        val requestStarted = CompletableDeferred<Unit>()
        val releaseRequest = CompletableDeferred<Unit>()
        var requests = 0
        val api = YaMusicApi(HttpClient(MockEngine {
            if (++requests == 1) {
                requestStarted.complete(Unit)
                releaseRequest.await()
            }
            respond("{\"result\":{}}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }))
        val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
        reactions.record("7", "7:9", true, false, emptySet(), emptySet())
        val upload = async { reactions.sync(api) }
        requestStarted.await()
        reactions.record("7", "7:9", false, false, setOf("7"), emptySet())
        releaseRequest.complete(Unit)
        upload.await()

        assertFalse("7" in reactions.snapshot().likedIds)
        assertEquals(1, reactions.snapshot().pending.size)
        api.close()
    }

    @Test
    fun staleBootstrapAfterSuccessfulSyncCannotEraseAcknowledgedIntent() = runTest {
        val api = YaMusicApi(HttpClient(MockEngine {
            respond("{\"result\":{}}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }))
        val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
        reactions.record("7", "7:9", true, false, emptySet(), emptySet())
        reactions.sync(api).getOrThrow()

        assertEquals(setOf("7"), reactions.merge(emptySet(), emptySet()).likedIds)
        assertEquals(1, reactions.snapshot().acknowledged.size)
        assertEquals(setOf("7"), reactions.merge(setOf("7"), emptySet()).likedIds)
        assertTrue(reactions.snapshot().acknowledged.isEmpty())
        api.close()
    }
}
