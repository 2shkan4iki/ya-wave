package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflinePlaybackTest {
    private class RecordingPlayer : AudioPlayer {
        override val state = MutableStateFlow(AudioPlaybackState())
        val loadedUrls = mutableListOf<String>()
        var stopCount = 0
        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadedUrls += url
            state.value = AudioPlaybackState(status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused)
        }
        override fun play() = Unit
        override fun pause() = Unit
        override fun stop() {
            stopCount++
            state.value = AudioPlaybackState()
        }
        override fun seekTo(positionSec: Float) = Unit
        override fun setVolume(volume: Float) = Unit
        override fun setMuted(muted: Boolean) = Unit
        override fun release() = Unit
    }

    @Test
    fun downloadedQueueAdvancesWithoutWaitingForStreamRequests() = runTest {
        val first = Track(id = "offline-regression-${UUID.randomUUID()}", title = "First", artists = "Artist")
        val second = first.copy(id = "offline-regression-${UUID.randomUUID()}", title = "Second")
        val pending = CompletableDeferred<Unit>()
        val requestedPaths = mutableListOf<String>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requestedPaths += request.url.encodedPath
                pending.await()
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val player = RecordingPlayer()
        val store = AppStore(api, backgroundScope, audioPlayer = player)
        try {
            for (track in listOf(first, second)) {
                OfflineMusicStore.saveTrack(
                    OfflineTrackMeta.fromTrack(track, "${track.id}.mp3", "MP3", 3L, 1L),
                    byteArrayOf(0x49, 0x44, 0x33),
                ).getOrThrow()
            }
            store.playQueue(listOf(first, second))
            runCurrent()
            assertEquals(listOf(OfflineMusicStore.localFilePath(first.id)), player.loadedUrls)
            store.nextTrack()
            runCurrent()
            assertEquals(listOf(OfflineMusicStore.localFilePath(first.id), OfflineMusicStore.localFilePath(second.id)), player.loadedUrls)
            assertEquals("OFFLINE", store.state.value.player.formatLabel)
            assertTrue(requestedPaths.none { it.contains("get-file-info") || it.contains("download-info") })
        } finally {
            store.release()
            OfflineMusicStore.removeTrack(first.id)
            OfflineMusicStore.removeTrack(second.id)
            api.close()
        }
    }

    @Test
    fun enablingOfflineStopsCurrentStreamAndDoesNotRequestNextTrack() = runTest {
        val first = Track(id = "offline-toggle-first", title = "First", artists = "Artist")
        val second = first.copy(id = "offline-toggle-second", title = "Second")
        val pending = CompletableDeferred<Unit>()
        val requestedPaths = mutableListOf<String>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requestedPaths += request.url.encodedPath
                pending.await()
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val player = RecordingPlayer()
        val store = AppStore(api, backgroundScope, audioPlayer = player)
        try {
            store.playQueue(listOf(first, second))
            runCurrent()
            assertTrue(requestedPaths.isNotEmpty())

            val requestCountBeforeOffline = requestedPaths.size
            store.setOfflineMode(true)
            runCurrent()

            assertFalse(store.state.value.player.isPlaying)
            assertTrue(player.stopCount > 0)
            store.nextTrack()
            runCurrent()
            assertEquals(requestCountBeforeOffline, requestedPaths.size)
            assertFalse(store.state.value.player.isPlaying)
        } finally {
            pending.complete(Unit)
            store.release()
            api.close()
        }
    }

    @Test
    fun downloadedAlbumIsVisibleWhileRefreshIsPending() = runTest {
        val track = Track(id = "offline-page-${UUID.randomUUID()}", albumId = "offline-album", title = "Saved", artists = "Artist")
        val pending = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                pending.await()
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api, backgroundScope)
        try {
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta.fromTrack(track, "${track.id}.mp3", "MP3", 3L, 1L),
                byteArrayOf(0x49, 0x44, 0x33),
            ).getOrThrow()
            store.setOfflineMode(true)
            store.refreshOfflineDownloads()
            store.loadListPage("album:offline-album", "Downloaded album")
            runCurrent()
            assertEquals(listOf(track.id), store.state.value.listPage.tracks.map { it.id })
            assertFalse(store.state.value.listPage.loading)
        } finally {
            store.release()
            OfflineMusicStore.removeTrack(track.id)
            api.close()
        }
    }
}
