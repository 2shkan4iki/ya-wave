package com.yawave.app.offline.reactions

import com.yawave.app.network.FckCensorService
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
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

    @Test
    fun permanentlyRejectedAndVirtualLikesPersistLocallyWithoutBlockingOutbox() = runTest {
        val prevEnabled = FckCensorService.enabled
        try {
            FckCensorService.enabled = true
            FckCensorService.setCatalogForTest(
                FckCensorService.Catalog(
                    tracks = mapOf("70001" to FckCensorService.TrackOverride(title = "Virt", virtual = true)),
                ),
            )
            val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
            val virtualTrack = Track(id = "70001", title = "Virt", artists = "Artist")
            val deletedTrack = Track(id = "902", albumId = "20", title = "Deleted", artists = "Artist")
            val normalTrack = Track(id = "901", albumId = "10", title = "Normal", artists = "Artist")

            reactions.record("70001", "70001", true, false, emptySet(), emptySet(), track = virtualTrack)
            assertTrue("70001" in reactions.snapshot().likedIds)
            assertTrue(reactions.snapshot().pending.isEmpty())

            reactions.record("902", "902:20", true, false, reactions.snapshot().likedIds, emptySet(), track = deletedTrack)
            reactions.record("901", "901:10", true, false, reactions.snapshot().likedIds, emptySet(), track = normalTrack)

            val api = YaMusicApi(HttpClient(MockEngine { request ->
                val trackIds = (request.body as? FormDataContent)?.formData?.get("track-ids").orEmpty()
                if (request.url.encodedPath == "/users/42/likes/tracks/add-multiple" && "902" in trackIds) {
                    respond("""{"error":{"name":"validate","message":"track not found"}}""", HttpStatusCode.BadRequest)
                } else {
                    respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }))
            try {
                assertTrue(reactions.sync(api).isSuccess)
                val merged = reactions.merge(setOf("901"), emptySet())
                assertEquals(setOf("70001", "902", "901"), merged.likedIds)
                assertEquals(setOf("70001", "902"), reactions.localLikedTracks().map { it.id }.toSet())
                assertTrue(reactions.snapshot().pending.isEmpty())
            } finally {
                api.close()
            }
        } finally {
            FckCensorService.enabled = prevEnabled
            FckCensorService.resetCacheForTest()
        }
    }

    @Test
    fun localPlaylistTracksAddDeduplicateAndRemove() = runTest {
        val reactions = OfflineReactions(InMemoryOfflineReactionStorage(), "42")
        val t1 = Track(id = "1", title = "First")
        val t2 = Track(id = "2", title = "Second")
        reactions.addLocalPlaylistTracks("42:100", listOf(t1, t2), addToEnd = true)
        reactions.addLocalPlaylistTracks("42:100", listOf(t2), addToEnd = true)
        assertEquals(listOf("1", "2"), reactions.localPlaylistTracks("42:100").map { it.id })

        reactions.removeLocalPlaylistTrack("42:100", "1")
        assertEquals(listOf("2"), reactions.localPlaylistTracks("42:100").map { it.id })
    }
}
