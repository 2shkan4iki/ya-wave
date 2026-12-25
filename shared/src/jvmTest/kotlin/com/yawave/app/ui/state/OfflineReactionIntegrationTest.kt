package com.yawave.app.ui.state

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import com.yawave.app.offline.reactions.OfflineReactionSnapshot
import com.yawave.app.offline.reactions.OfflineReactionStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineReactionIntegrationTest {
    private class GatedReactionStorage(
        private val snapshot: OfflineReactionSnapshot = OfflineReactionSnapshot(),
    ) : OfflineReactionStorage {
        val loadStarted = CompletableDeferred<Unit>()
        val releaseLoad = CompletableDeferred<Unit>()
        var saved: OfflineReactionSnapshot? = null
        override suspend fun load(uid: String): OfflineReactionSnapshot {
            loadStarted.complete(Unit)
            releaseLoad.await()
            return snapshot
        }
        override suspend fun save(uid: String, snapshot: OfflineReactionSnapshot) { saved = snapshot }
    }

    @Test
    fun offlineReactionsPersistAcrossStoreRestartWithoutHttpRequests() = runTest {
        var requests = 0
        val api = YaMusicApi(HttpClient(MockEngine {
            requests++
            respond("{}", HttpStatusCode.OK)
        }))
        val storage = InMemoryOfflineReactionStorage()
        val waveStorage = InMemoryOfflineWaveStore()
        val account = AccountStatusResult(AccountInfo(uid = 4141))
        val track = Track(id = "offline-reaction-track", albumId = "42", title = "Saved")
        val first = AppStore(
            api, backgroundScope, account, initialNetworkAvailable = false,
            offlineWaveStorage = waveStorage, offlineReactionStorage = storage,
        )
        try {
            first.bootstrap()
            runCurrent()
            first.toggleLike(track)
            runCurrent()
            assertTrue(track.id in first.state.value.likedTrackIds)
            first.toggleDislike(track)
            runCurrent()
            assertFalse(track.id in first.state.value.likedTrackIds)
            assertTrue(track.id in first.state.value.dislikedTrackIds)
            assertEquals(1, storage.load("4141").pending.size)
        } finally {
            first.release()
        }

        val restarted = AppStore(
            api, backgroundScope, account, initialNetworkAvailable = false,
            offlineWaveStorage = waveStorage, offlineReactionStorage = storage,
        )
        try {
            restarted.bootstrap()
            runCurrent()
            assertFalse(track.id in restarted.state.value.likedTrackIds)
            assertTrue(track.id in restarted.state.value.dislikedTrackIds)
            assertEquals(0, requests)
        } finally {
            restarted.release()
            api.offlineMode = false
            api.close()
        }
    }

    @Test
    fun reconnectMergesPendingLikeOverServerSnapshotBeforeUploading() = runTest {
        val paths = mutableListOf<String>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                paths += request.url.encodedPath
                val response = when (request.url.encodedPath) {
                    "/users/4141/likes/tracks" -> "{\"result\":{\"library\":{\"tracks\":[]}}}"
                    "/users/4141/dislikes/tracks" -> "{\"result\":{\"library\":{\"tracks\":[{\"id\":\"offline-reaction-track\"}]}}}"
                    else -> "{\"result\":{}}"
                }
                respond(response, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val storage = InMemoryOfflineReactionStorage()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)),
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = storage,
        )
        val track = Track(id = "offline-reaction-track", albumId = "42", title = "Saved")
        try {
            store.bootstrap()
            runCurrent()
            store.toggleLike(track)
            runCurrent()
            assertTrue(paths.isEmpty())
            store.updateNetworkAvailability(true)
            runCurrent()

            assertTrue(track.id in store.state.value.likedTrackIds)
            assertFalse(track.id in store.state.value.dislikedTrackIds)
            assertTrue("/users/4141/likes/tracks/add-multiple" in paths)
            assertTrue(storage.load("4141").pending.isEmpty())
        } finally {
            store.release()
            api.offlineMode = false
            api.close()
        }
    }

    @Test
    fun optimisticToggleSurvivesDiskLoadAndQueuedServerMerge() = runTest {
        val storage = GatedReactionStorage()
        val api = YaMusicApi(HttpClient(MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("{\"result\":{}}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }))
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)),
            offlineWaveStorage = InMemoryOfflineWaveStore(), offlineReactionStorage = storage,
        )
        val track = Track(id = "gated-reaction-track", title = "Saved")
        try {
            store.bootstrap()
            runCurrent()
            assertTrue(storage.loadStarted.isCompleted)
            store.toggleLike(track)
            assertTrue(track.id in store.state.value.likedTrackIds)
            storage.releaseLoad.complete(Unit)
            runCurrent()

            assertTrue(track.id in store.state.value.likedTrackIds)
            assertTrue(track.id in storage.saved!!.likedIds)
        } finally {
            storage.releaseLoad.complete(Unit)
            store.release()
            api.offlineMode = false
            api.close()
        }
    }

    @Test
    fun rapidTogglesWhileDiskLoadsKeepOnlyLatestIntent() = runTest {
        val storage = GatedReactionStorage(OfflineReactionSnapshot(likedIds = setOf("previously-liked")))
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)),
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = storage,
        )
        val track = Track(id = "gated-reaction-track", title = "Saved")
        try {
            store.bootstrap()
            runCurrent()
            store.toggleLike(track)
            store.toggleDislike(track)
            storage.releaseLoad.complete(Unit)
            runCurrent()

            assertFalse(track.id in store.state.value.likedTrackIds)
            assertTrue("previously-liked" in store.state.value.likedTrackIds)
            assertTrue(track.id in store.state.value.dislikedTrackIds)
            assertEquals(1, storage.saved!!.pending.size)
            assertTrue(storage.saved!!.pending.getValue(track.id).disliked)
        } finally {
            storage.releaseLoad.complete(Unit)
            store.release()
            api.offlineMode = false
            api.close()
        }
    }

    @Test
    fun reactionFinishesDurableWriteAfterReleaseWithoutPublishingOrSendingHttp() = runTest {
        val storage = GatedReactionStorage(OfflineReactionSnapshot(
            likedIds = setOf("previously-liked"), hasTrackSnapshot = true,
        ))
        var requests = 0
        val api = YaMusicApi(HttpClient(MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                requests++
                respond("{\"result\":{}}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }))
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)),
            offlineWaveStorage = InMemoryOfflineWaveStore(), offlineReactionStorage = storage,
        )
        val track = Track(id = "release-reaction-track", albumId = "42", title = "Saved")
        try {
            store.toggleLike(track)
            assertTrue(storage.loadStarted.isCompleted)
            assertEquals(setOf(track.id), store.state.value.likedTrackIds)
            store.release()
            runCurrent()
            storage.releaseLoad.complete(Unit)
            runCurrent()

            val saved = storage.saved!!
            assertEquals(setOf("previously-liked", track.id), saved.likedIds)
            assertEquals(track.fullId(), saved.pending.getValue(track.id).trackFullId)
            assertTrue(saved.pending.getValue(track.id).liked)
            assertEquals(setOf(track.id), store.state.value.likedTrackIds)
            assertEquals(0, requests)
        } finally {
            store.release()
            storage.releaseLoad.complete(Unit)
            runCurrent()
            api.offlineMode = false
            api.close()
        }
    }

    @Test
    fun dislikedArtistsRestoreOfflineAndOfflineArtistToggleKeepsBan() = runTest {
        val storage = InMemoryOfflineReactionStorage()
        storage.save("4141", OfflineReactionSnapshot(dislikedArtistIds = setOf("blocked-artist")))
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)),
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = storage,
        )
        try {
            store.bootstrap()
            runCurrent()
            assertEquals(setOf("blocked-artist"), store.state.value.dislikedArtistIds)
            store.toggleDislikeArtist("blocked-artist")
            runCurrent()
            assertEquals(setOf("blocked-artist"), store.state.value.dislikedArtistIds)
            assertEquals(setOf("blocked-artist"), storage.load("4141").dislikedArtistIds)
        } finally {
            store.release()
            api.offlineMode = false
            api.close()
        }
    }
}
