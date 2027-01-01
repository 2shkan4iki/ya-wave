package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.OfflineWaveSnapshot
import com.yawave.app.offline.OfflineWaveStore
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import com.yawave.app.offline.reactions.OfflineReactionSnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineWavePlaybackTest {
    @BeforeTest
    fun resetNetworkPolicyBeforeTest() {
        HttpClientFactory.offlineMode = false
    }

    @AfterTest
    fun resetNetworkPolicyAfterTest() {
        HttpClientFactory.offlineMode = false
    }

    private class Player(private val loadStatus: PlaybackStatus = PlaybackStatus.Playing) : AudioPlayer {
        override val state = MutableStateFlow(AudioPlaybackState())
        val urls = mutableListOf<String>()
        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            urls += url
            state.value = AudioPlaybackState(
                status = if (autoPlay) loadStatus else PlaybackStatus.Paused,
                buffering = loadStatus == PlaybackStatus.Loading,
            )
        }
        override fun play() {}
        override fun pause() { state.value = state.value.copy(status = PlaybackStatus.Paused) }
        override fun stop() { state.value = AudioPlaybackState() }
        override fun seekTo(positionSec: Float) {}
        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun release() {}
    }

    private class GatedOfflineWaveStore : OfflineWaveStore {
        class UpdateGate {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
        }

        private val delegate = InMemoryOfflineWaveStore()
        private var nextUpdateGate: UpdateGate? = null

        fun blockNextUpdate(): UpdateGate = UpdateGate().also { nextUpdateGate = it }

        override suspend fun load(uid: String): OfflineWaveSnapshot = delegate.load(uid)
        override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = delegate.save(uid, snapshot)
        override suspend fun update(
            uid: String,
            transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot,
        ): OfflineWaveSnapshot {
            val gate = nextUpdateGate
            nextUpdateGate = null
            if (gate != null) {
                gate.entered.complete(Unit)
                gate.release.await()
            }
            return delegate.update(uid, transform)
        }
    }

    private fun track(title: String): Track = Track(
        id = "offline-wave-${UUID.randomUUID()}", title = title, durationMs = 180_000L,
    )

    private fun saveDownloads(tracks: List<Track>) {
        val payload = ByteArray(550_000) { idx ->
            when (idx) {
                0 -> 73
                1 -> 68
                2 -> 51
                else -> 0
            }
        }
        tracks.forEach { track ->
            val meta = OfflineTrackMeta.fromTrack(track, "${track.id}.mp3", "MP3", payload.size.toLong(), 1L)
                .copy(accountUid = "4141")
            OfflineMusicStore.saveTrack(meta, payload).getOrThrow()
        }
    }

    private fun batch(tracks: List<Track>): String = """
        {"radioSessionId":"online-session","batchId":"batch","sequence":[
        ${tracks.joinToString(",") { """{"track":{"id":"${it.id}","title":"${it.title}","durationMs":180000}}""" }}
        ]}
    """.trimIndent()

    @Test
    fun hangingOnlineStreamFallsBackLocallyAfterTenSeconds() = runTest {
        val online = (1..4).map { track("Online $it") }
        val downloaded = track("Downloaded")
        val streamResponse = CompletableDeferred<Unit>()
        val paths = mutableListOf<String>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val path = request.url.encodedPath
                paths += path
                val body = when {
                    path.endsWith("/rotor/session/new") -> batch(online)
                    path.endsWith("/download-info") -> {
                        streamResponse.await()
                        "{\"result\":[]}"
                    }
                    else -> "{\"result\":{}}"
                }
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { listOf(downloaded) },
        )
        try {
            saveDownloads(listOf(downloaded))
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            assertEquals(online.first().id, store.state.value.player.currentTrack?.id)
            assertTrue(paths.any { it.endsWith("/download-info") })
            assertTrue(player.urls.isEmpty())

            advanceTimeBy(9_999L)
            runCurrent()
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            // 1st transient timeout skips to next online track instead of immediately degrading to Offline
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(online[1].id, store.state.value.player.currentTrack?.id)

            // 2nd consecutive timeout skips to 3rd online track
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(online[2].id, store.state.value.player.currentTrack?.id)

            // 3rd consecutive timeout degrades to Offline Wave
            advanceTimeBy(10_000L)
            runCurrent()

            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            assertEquals(downloaded.id, store.state.value.player.currentTrack?.id)
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(listOf(OfflineMusicStore.localFilePath(downloaded.id, "4141")), player.urls)
            assertFalse(store.state.value.offlineMode)
            assertFalse(api.offlineMode)
        } finally {
            store.release()
            streamResponse.complete(Unit)
            OfflineMusicStore.removeTrack(downloaded.id, "4141")
            api.close()
        }
    }

    @Test
    fun pauseDuringStreamResolutionKeepsCurrentTrackAfterTimeout() = runTest {
        val online = (1..4).map { track("Online $it") }
        val downloaded = track("Downloaded")
        val streamResponse = CompletableDeferred<Unit>()
        var resolvingStream = false
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val body = when {
                    request.url.encodedPath.endsWith("/rotor/session/new") -> batch(online)
                    request.url.encodedPath.endsWith("/download-info") -> {
                        resolvingStream = true
                        streamResponse.await()
                        "{\"result\":[]}"
                    }
                    else -> "{\"result\":{}}"
                }
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { listOf(downloaded) },
        )
        try {
            saveDownloads(listOf(downloaded))
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            assertTrue(resolvingStream)
            assertTrue(player.urls.isEmpty())
            advanceTimeBy(5_000L)
            store.pause()
            runCurrent()
            advanceTimeBy(10_000L)
            runCurrent()

            assertEquals(online.first().id, store.state.value.player.currentTrack?.id)
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertFalse(store.state.value.player.isPlaying)
            assertTrue(player.urls.isEmpty())
        } finally {
            store.release()
            streamResponse.complete(Unit)
            OfflineMusicStore.removeTrack(downloaded.id, "4141")
            api.close()
        }
    }

    @Test
    fun pauseDuringOfflineRefillKeepsPendingAdvanceFromResumingPlayback() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        val storage = GatedOfflineWaveStore()
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = storage,
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        var gate: GatedOfflineWaveStore.UpdateGate? = null
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            val before = store.state.value.player
            val loadCount = player.urls.size
            assertTrue(before.isPlaying)
            assertEquals(before.index, before.queue.lastIndex)

            gate = storage.blockNextUpdate()
            store.maybeFetchMoreWaveTracks()
            runCurrent()
            assertTrue(gate.entered.isCompleted)
            store.nextTrack()
            assertTrue(store.pendingWaveAdvance)
            store.pause()
            runCurrent()
            assertFalse(store.state.value.player.isPlaying)

            gate.release.complete(Unit)
            runCurrent()

            val after = store.state.value.player
            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            assertTrue(after.queue.size > before.queue.size)
            assertEquals(before.currentTrack, after.currentTrack)
            assertEquals(before.index, after.index)
            assertFalse(after.isPlaying)
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            assertEquals(loadCount, player.urls.size)
        } finally {
            gate?.release?.complete(Unit)
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun pauseDuringOfflineFallbackKeepsUnavailableOnlineTrackCurrent() = runTest {
        val online = (1..4).map { track("Online $it") }
        val downloaded = track("Downloaded")
        val storage = GatedOfflineWaveStore()
        var failOnlineStreams = false
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                if (failOnlineStreams && (request.url.encodedPath == "/get-file-info" || request.url.encodedPath.endsWith("/download-info"))) {
                    respond("{\"result\":{}}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                } else {
                    val body = when {
                        request.url.encodedPath.endsWith("/rotor/session/new") -> batch(online)
                        request.url.encodedPath.endsWith("/download-info") -> "{\"result\":[]}"
                        request.url.encodedPath == "/get-file-info" -> """
                            {"result":{"downloadInfo":{"trackId":"${request.url.parameters["trackId"]}","codec":"mp3","url":"https://audio.example/online.mp3"}}}
                        """.trimIndent()
                        else -> "{\"result\":{}}"
                    }
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            offlineWaveStorage = storage, offlineReactionStorage = InMemoryOfflineReactionStorage(),
            offlineWaveCandidates = { listOf(downloaded) },
        )
        var gate: GatedOfflineWaveStore.UpdateGate? = null
        try {
            saveDownloads(listOf(downloaded))
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            assertEquals(online.first().id, store.state.value.player.currentTrack?.id)
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(1, player.urls.size)

            failOnlineStreams = true
            gate = storage.blockNextUpdate()
            player.state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = "Unavailable online audio")
            runCurrent()
            assertTrue(gate.entered.isCompleted)
            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            val before = store.state.value.player
            val loadCount = player.urls.size
            store.pause()
            runCurrent()
            assertFalse(store.state.value.player.isPlaying)

            gate.release.complete(Unit)
            runCurrent()

            val after = store.state.value.player
            assertEquals(before.currentTrack, after.currentTrack)
            assertEquals(before.index, after.index)
            assertEquals(downloaded.id, after.queue[after.index + 1].id)
            assertFalse(after.isPlaying)
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            assertEquals(loadCount, player.urls.size)
        } finally {
            gate?.release?.complete(Unit)
            store.release()
            OfflineMusicStore.removeTrack(downloaded.id, "4141")
            api.close()
        }
    }

    @Test
    fun trackDislikedDuringOfflineRefillIsRevalidatedBeforePendingAdvance() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        val storage = GatedOfflineWaveStore()
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = storage,
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        var gate: GatedOfflineWaveStore.UpdateGate? = null
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            val before = store.state.value.player
            val loadCount = player.urls.size
            val blockedTrack = downloaded.single { it.id != before.currentTrack?.id }

            gate = storage.blockNextUpdate()
            store.maybeFetchMoreWaveTracks()
            runCurrent()
            assertTrue(gate.entered.isCompleted)
            store.toggleDislike(blockedTrack)
            runCurrent()
            store.nextTrack()
            assertTrue(store.pendingWaveAdvance)
            gate.release.complete(Unit)
            runCurrent()

            val after = store.state.value.player
            assertTrue(blockedTrack.id in store.state.value.dislikedTrackIds)
            assertEquals(before.currentTrack, after.currentTrack)
            assertEquals(before.index + 1, after.index)
            assertTrue(after.isPlaying)
            assertFalse(store.pendingWaveAdvance)
            assertEquals(loadCount + 1, player.urls.size)
            assertTrue(player.urls.none { it == OfflineMusicStore.localFilePath(blockedTrack.id, "4141") })
            assertTrue(after.queue.drop(after.index).none { it.id == blockedTrack.id })
        } finally {
            gate?.release?.complete(Unit)
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun nextFromPausedDuringPendingPrefetchStillStartsNextTrack() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        val storage = GatedOfflineWaveStore()
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = storage,
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        var gate: GatedOfflineWaveStore.UpdateGate? = null
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            val before = store.state.value.player
            val loadCount = player.urls.size

            gate = storage.blockNextUpdate()
            store.maybeFetchMoreWaveTracks()
            runCurrent()
            assertTrue(gate.entered.isCompleted)
            store.pause()
            runCurrent()
            assertFalse(store.state.value.player.isPlaying)
            store.nextTrack()
            assertTrue(store.pendingWaveAdvance)
            gate.release.complete(Unit)
            runCurrent()

            val after = store.state.value.player
            assertNotEquals(before.currentTrack?.id, after.currentTrack?.id)
            assertEquals(before.index + 1, after.index)
            assertTrue(after.isPlaying)
            assertFalse(store.pendingWaveAdvance)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertEquals(loadCount + 1, player.urls.size)
        } finally {
            gate?.release?.complete(Unit)
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun reconnectReplacesOnlyFutureQueueWithoutReloadingCurrentAudio() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        val online = listOf(track("Online one"), track("Online two"))
        val reconnectResponse = CompletableDeferred<Unit>()
        var sessionRequests = 0
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val body = if (request.url.encodedPath.endsWith("/rotor/session/new")) {
                    sessionRequests++
                    reconnectResponse.await()
                    batch(online)
                } else "{\"result\":{}}"
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            store.nextTrack()
            runCurrent()
            store.maybeFetchMoreWaveTracks()
            runCurrent()
            player.state.value = player.state.value.copy(positionSec = 37f)
            runCurrent()
            val before = store.state.value.player
            val loadCount = player.urls.size
            assertTrue(before.queue.lastIndex > before.index)

            store.updateNetworkAvailability(true)
            runCurrent()
            assertEquals(1, sessionRequests)
            assertEquals(before.queue, store.state.value.player.queue)
            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            reconnectResponse.complete(Unit)
            runCurrent()

            val after = store.state.value.player
            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(before.queue.take(before.index + 1).map { it.id } + online.map { it.id }, after.queue.map { it.id })
            assertEquals(before.currentTrack, after.currentTrack)
            assertEquals(before.index, after.index)
            assertEquals(37f, store.playbackPositionSec.value)
            assertTrue(after.isPlaying)
            assertEquals(loadCount, player.urls.size)
        } finally {
            store.release()
            reconnectResponse.complete(Unit)
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun emptyReconnectBatchKeepsOfflineQueueAndCurrentAudio() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        var sessionRequests = 0
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val body = if (request.url.encodedPath.endsWith("/rotor/session/new")) {
                    sessionRequests++
                    batch(emptyList())
                } else "{\"result\":{}}"
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            store.nextTrack()
            runCurrent()
            player.state.value = player.state.value.copy(positionSec = 21f)
            runCurrent()
            val before = store.state.value.player
            val loadCount = player.urls.size

            store.updateNetworkAvailability(true)
            runCurrent()

            val after = store.state.value.player
            assertEquals(1, sessionRequests)
            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            assertEquals(before.queue, after.queue)
            assertEquals(before.index, after.index)
            assertEquals(21f, store.playbackPositionSec.value)
            assertTrue(after.isPlaying)
            assertEquals(loadCount, player.urls.size)
        } finally {
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun pauseWhileBufferingCancelsOfflineFallbackTimeout() = runTest {
        val online = (1..4).map { track("Online $it") }
        val downloaded = track("Downloaded")
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val body = when {
                    request.url.encodedPath.endsWith("/rotor/session/new") -> batch(online)
                    request.url.encodedPath.endsWith("/download-info") -> "{\"result\":[]}"
                    request.url.encodedPath == "/get-file-info" -> """
                        {"result":{"downloadInfo":{"trackId":"${request.url.parameters["trackId"]}","codec":"mp3","url":"https://audio.example/online.mp3"}}}
                    """.trimIndent()
                    else -> "{\"result\":{}}"
                }
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player(PlaybackStatus.Loading)
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { listOf(downloaded) },
        )
        try {
            saveDownloads(listOf(downloaded))
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            assertEquals(PlaybackStatus.Loading, player.state.value.status)
            assertEquals(1, player.urls.size)
            advanceTimeBy(5_000L)
            store.pause()
            runCurrent()
            advanceTimeBy(10_000L)
            runCurrent()

            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(online.first().id, store.state.value.player.currentTrack?.id)
            assertFalse(store.state.value.player.isPlaying)
            assertEquals(PlaybackStatus.Paused, player.state.value.status)
            assertEquals(1, player.urls.size)
        } finally {
            store.release()
            OfflineMusicStore.removeTrack(downloaded.id, "4141")
            api.close()
        }
    }

    @Test
    fun offlineWaveExcludesDislikedTracksArtistsAndNonMusic() = runTest {
        val allowed = track("Allowed")
        val disliked = track("Disliked")
        val blockedArtist = track("Blocked artist").copy(artistList = listOf(Named("blocked", "Blocked")))
        val nonMusic = listOf("podcast-episode", "audiobook", "fairy-tale").map { kind -> track(kind).copy(kind = kind) }
        val downloaded = listOf(allowed, disliked, blockedArtist) + nonMusic
        val reactions = InMemoryOfflineReactionStorage().apply {
            save("4141", OfflineReactionSnapshot(
                dislikedIds = setOf(disliked.id), dislikedArtistIds = setOf("blocked"), hasTrackSnapshot = true,
            ))
        }
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = reactions, offlineWaveCandidates = { downloaded },
        )
        try {
            saveDownloads(downloaded)
            store.bootstrap()
            runCurrent()
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            repeat(5) {
                assertEquals(allowed.id, store.state.value.player.currentTrack?.id)
                store.nextTrack()
                runCurrent()
            }
            assertEquals(1, store.state.value.wave.offlineCandidateCount)
            assertTrue(store.state.value.player.queue.all { it.id == allowed.id })
        } finally {
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun localAudioErrorsAdvanceAndStopWhenEveryCandidateFails() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            val failedId = store.state.value.player.currentTrack!!.id
            player.state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = "Unreadable audio")
            runCurrent()

            val survivingId = store.state.value.player.currentTrack!!.id
            assertNotEquals(failedId, survivingId)
            assertTrue(survivingId in downloaded.map { it.id })
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(2, player.urls.size)
            assertTrue(store.state.value.player.queue.drop(store.state.value.player.index).none { it.id == failedId })

            player.state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = "Unreadable audio")
            runCurrent()
            advanceTimeBy(20_000L)
            runCurrent()

            assertFalse(store.state.value.player.isPlaying)
            assertEquals(0, store.state.value.wave.offlineCandidateCount)
            assertNotNull(store.state.value.wave.error)
            assertEquals(2, player.urls.size)
        } finally {
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun personalWavePlaysAndRefillsDownloadsWithoutRotorRequests() = runTest {
        val tracks = (1..2).map { track("Saved $it") }
        val requests = mutableListOf<String>()
        val api = YaMusicApi(HttpClient(MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requests += request.url.toString()
                respond("{}", HttpStatusCode.OK)
            }
        }))
        val player = Player()
        val store = AppStore(api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { tracks })
        try {
            saveDownloads(tracks)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            val played = mutableListOf(store.state.value.player.currentTrack!!.id)
            repeat(8) { store.nextTrack(); runCurrent(); played += store.state.value.player.currentTrack!!.id }
            assertTrue(played.all { id -> tracks.any { it.id == id } })
            assertTrue(played.zipWithNext().all { (a,b) -> a != b }, "Adjacent tracks repeated: $played")
            assertTrue(requests.none { it.contains("/rotor/") || it.contains("/download-info") || it.contains("/get-file-info") }, "Offline playback requested wave or audio URLs: $requests")
            assertTrue(requests.isEmpty(), "Offline playback requested network metadata: $requests")
            assertEquals(9, player.urls.size)
        } finally { store.release(); tracks.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }; api.close() }
    }

    @Test
    fun trackDislikedAfterPrefetchIsRemovedBeforeOfflineQueueAdvances() = runTest {
        val downloaded = listOf(track("Saved one"), track("Saved two"))
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { downloaded },
        )
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            store.maybeFetchMoreWaveTracks()
            runCurrent()
            val current = store.state.value.player.currentTrack!!
            val queued = store.state.value.player.queue[store.state.value.player.index + 1]
            assertNotEquals(current.id, queued.id)
            store.toggleDislike(queued)
            runCurrent()

            store.nextTrack()
            runCurrent()

            assertTrue(queued.id in store.state.value.dislikedTrackIds)
            assertEquals(current.id, store.state.value.player.currentTrack?.id)
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(1, store.state.value.wave.offlineCandidateCount)
            assertEquals(2, player.urls.size)
            assertTrue(player.urls.none { it == OfflineMusicStore.localFilePath(queued.id, "4141") })
            assertTrue(store.state.value.player.queue.drop(store.state.value.player.index).none { it.id == queued.id })
        } finally {
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, "4141") }
            api.close()
        }
    }

    @Test
    fun emptyOfflineWaveStopsAudioFromPreviouslyPlayingPlaylist() = runTest {
        val downloaded = track("Existing playlist track")
        val api = YaMusicApi(HttpClient(MockEngine { error("Unexpected offline request") }))
        val player = Player()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = 4141)), player,
            initialNetworkAvailable = false, offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(), offlineWaveCandidates = { emptyList() },
        )
        try {
            saveDownloads(listOf(downloaded))
            store.playQueue(listOf(downloaded))
            runCurrent()
            assertTrue(store.state.value.player.isPlaying)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)

            store.playWave(listOf("user:onyourwave"))
            runCurrent()

            assertFalse(store.state.value.player.isPlaying)
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
            assertEquals(0, store.state.value.wave.offlineCandidateCount)
            assertNotNull(store.state.value.wave.error)
            assertEquals(1, player.urls.size)
        } finally {
            store.release()
            OfflineMusicStore.removeTrack(downloaded.id, "4141")
            api.close()
        }
    }

    @Test
    fun unsupportedOfflineSeedDoesNotStartPersonalWave() = runTest {
        val api = YaMusicApi(HttpClient(MockEngine { error("Offline request") }))
        val store = AppStore(api, backgroundScope, initialNetworkAvailable = false)
        store.playWave(listOf("artist:123"))
        runCurrent()
        assertFalse(store.state.value.player.isPlaying)
        assertNotNull(store.state.value.wave.error)
        store.release(); api.close()
    }
}
