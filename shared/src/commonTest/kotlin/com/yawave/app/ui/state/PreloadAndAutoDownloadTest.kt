package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.getPlatform
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.FckCensorService
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.OfflineWaveSettings
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PreloadAndAutoDownloadTest {

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        private var nextInstanceId = 1L
        val loadedUrls = mutableListOf<String>()
        val preloadedUrls = mutableListOf<String>()
        var activePreloadUrl: String? = null
        var clearPreloadCalls = 0
        val seeks = mutableListOf<Float>()
        var failOnUrl: ((String) -> Boolean)? = null

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadedUrls += url
            val instanceId = nextInstanceId++
            if (failOnUrl?.invoke(url) == true) {
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "Playback failed for $url",
                    playbackInstanceId = instanceId,
                )
                return
            }
            if (activePreloadUrl == url) {
                activePreloadUrl = null
            } else {
                clearPreload()
            }
            _state.value = AudioPlaybackState(
                status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                positionSec = 0f,
                durationSec = 180f,
                audioCodec = if (expectFlac) "flac" else "mp3",
                playbackInstanceId = instanceId,
            )
        }

        override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean) {
            if (url.isBlank() || url == activePreloadUrl) return
            activePreloadUrl = url
            preloadedUrls += url
        }

        override fun clearPreload() {
            clearPreloadCalls++
            activePreloadUrl = null
        }

        override fun play() {
            _state.update { it.copy(status = PlaybackStatus.Playing) }
        }

        override fun pause() {
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }

        override fun stop() {
            clearPreload()
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = nextInstanceId++)
        }

        override fun seekTo(positionSec: Float) {
            seeks += positionSec
            _state.update { it.copy(positionSec = positionSec) }
        }

        override fun setVolume(volume: Float) = Unit
        override fun setMuted(muted: Boolean) = Unit
        override fun release() {
            clearPreload()
        }

        fun emitPosition(sec: Float) {
            _state.update { it.copy(positionSec = sec) }
        }

        fun emitBuffering(buffering: Boolean, status: PlaybackStatus = _state.value.status) {
            _state.update { it.copy(status = status, buffering = buffering) }
        }
    }

    private fun sampleTrack(id: String): Track = Track(
        id = id,
        title = "Track $id",
        artists = "Artist $id",
        durationMs = 180_000L,
    )

    private fun fakeMp3Bytes(size: Int = 550_000): ByteArray = ByteArray(size) { idx ->
        when (idx) {
            0 -> 0x49
            1 -> 0x44
            2 -> 0x33
            3 -> 0x03
            else -> (idx and 0x7F).toByte()
        }
    }

    @AfterTest
    fun tearDown() {
        FckCensorService.enabled = false
        FckCensorService.resetCacheForTest()
    }

    @Test
    fun nextTrackPreloadReusesResolvedStreamOnSkipAndEvictsOnStop() = runTest {
        val streamInfoRequests = mutableListOf<String>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                val body = when {
                    path.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        streamInfoRequests += trackId
                        """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}"""
                    }
                    path.contains("/download-info") -> """{"result":[]}"""
                    else -> """{"result":{}}"""
                }
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val fake = FakeAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = 1L), plus = PlusInfo(hasPlus = true)),
            audioPlayer = fake,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        store.setQuality(1)
        try {
            val queue = listOf(sampleTrack("101"), sampleTrack("102"), sampleTrack("103"))
            store.playQueue(queue, 0)
            runCurrent()

            assertEquals(listOf("101"), streamInfoRequests)
            assertEquals(listOf("https://cdn.example/track-101.mp3"), fake.loadedUrls)

            // Wait past preload debounce (250ms) so track 102 is preloaded.
            advanceTimeBy(300L)
            runCurrent()

            assertEquals(listOf("101", "102"), streamInfoRequests)
            assertEquals(listOf("https://cdn.example/track-102.mp3"), fake.preloadedUrls)
            assertEquals("https://cdn.example/track-102.mp3", fake.activePreloadUrl)

            // Skipping to 102 must reuse the preloaded URL without calling get-file-info again.
            store.nextTrack()
            runCurrent()
            assertEquals(
                listOf("https://cdn.example/track-101.mp3", "https://cdn.example/track-102.mp3"),
                fake.loadedUrls,
            )
            assertEquals(1, streamInfoRequests.count { it == "102" })

            // Playing 102 triggers preload of 103.
            advanceTimeBy(300L)
            runCurrent()
            assertEquals("https://cdn.example/track-103.mp3", fake.activePreloadUrl)

            // Stopping playback must evict the stale preload immediately.
            val clearsBeforeStop = fake.clearPreloadCalls
            store.stopPlayback()
            runCurrent()
            assertEquals(null, fake.activePreloadUrl)
            assertTrue(fake.clearPreloadCalls > clearsBeforeStop)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun likedTrackPlaybackAutoDownloadsWithoutInterruptingSmoothPlayback() = runTest {
        val uidNum = 900_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val downloadGate = CompletableDeferred<Unit>()
        val audioPayload = fakeMp3Bytes()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url == "https://cdn.example/track-201.mp3" -> {
                        downloadGate.await()
                        respond(
                            content = audioPayload,
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("audio/mpeg"),
                                HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                            ),
                        )
                    }
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val fake = FakeAudioPlayer()
        val waveStore = InMemoryOfflineWaveStore()
        waveStore.update(uid) { it.copy(settings = OfflineWaveSettings(autoLikesEnabled = true)) }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            audioPlayer = fake,
            offlineWaveStorage = waveStore,
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            val likedTrack = sampleTrack("201")
            store.setAutoLikedDownloads(true)
            runCurrent()
            store._state.update { it.copy(likedTrackIds = setOf("201")) }

            store.playQueue(listOf(likedTrack), 0)
            runCurrent()

            // Remote playback started and immediate auto-download is already in flight.
            assertEquals(listOf("https://cdn.example/track-201.mp3"), fake.loadedUrls)
            assertTrue("201" in store.state.value.downloadingTrackIds)

            fake.emitPosition(42.5f)
            runCurrent()
            assertEquals(42.5f, store.playbackPositionSec.value)

            // Finish download while smoothly playing; must NOT reload/interrupt active playback (zero hiccup).
            downloadGate.complete(Unit)
            runCurrent()

            if (!getPlatform().isAndroid) {
                assertTrue(OfflineMusicStore.isDownloaded("201", uid))
                val meta = OfflineMusicStore.loadIndex(uid).first { it.id == "201" }
                assertEquals(setOf(OfflineTrackOwner.AutoLikes), meta.owners)
                assertEquals(1, fake.loadedUrls.size)
                assertTrue(store.state.value.player.isPlaying)
                assertEquals(42.5f, store.playbackPositionSec.value)

                // Replaying/selecting the track afterwards uses the local OFFLINE file directly.
                store.playQueue(listOf(likedTrack), 0)
                runCurrent()
                assertEquals("OFFLINE", store.state.value.player.formatLabel)
                assertEquals(2, fake.loadedUrls.size)
                assertFalse(fake.loadedUrls.last().startsWith("http"))
            }
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun stalledPlaybackSwitchesToOfflineOnceDownloadCompletes() = runTest {
        val uidNum = 850_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val downloadGate = CompletableDeferred<Unit>()
        val audioPayload = fakeMp3Bytes()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url == "https://cdn.example/track-302.mp3" -> {
                        downloadGate.await()
                        respond(
                            content = audioPayload,
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("audio/mpeg"),
                                HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                            ),
                        )
                    }
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val fake = FakeAudioPlayer()
        val waveStore = InMemoryOfflineWaveStore()
        waveStore.update(uid) { it.copy(settings = OfflineWaveSettings(autoLikesEnabled = true)) }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            audioPlayer = fake,
            offlineWaveStorage = waveStore,
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            val likedTrack = sampleTrack("302")
            store.setAutoLikedDownloads(true)
            runCurrent()
            store._state.update { it.copy(likedTrackIds = setOf("302")) }

            store.playQueue(listOf(likedTrack), 0)
            runCurrent()
            assertEquals(listOf("https://cdn.example/track-302.mp3"), fake.loadedUrls)
            assertTrue("302" in store.state.value.downloadingTrackIds)

            fake.emitPosition(21f)
            fake.emitBuffering(buffering = true, status = PlaybackStatus.Loading)
            runCurrent()

            downloadGate.complete(Unit)
            runCurrent()

            if (!getPlatform().isAndroid) {
                assertTrue(OfflineMusicStore.isDownloaded("302", uid))
                assertEquals("OFFLINE", store.state.value.player.formatLabel)
                assertTrue(store.state.value.player.isPlaying)
                assertEquals(21f, store.state.value.player.positionSec)
                assertEquals(2, fake.loadedUrls.size)
                assertFalse(fake.loadedUrls.last().startsWith("http"))
                assertEquals(21f, fake.seeks.last())
            }
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun preloadingUpcomingLikedTrackStartsAutoDownload() = runTest {
        val uidNum = 860_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val downloadGate = CompletableDeferred<Unit>()
        val audioPayload = fakeMp3Bytes()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url == "https://cdn.example/track-502.mp3" -> {
                        downloadGate.await()
                        respond(
                            content = audioPayload,
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("audio/mpeg"),
                                HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                            ),
                        )
                    }
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val fake = FakeAudioPlayer()
        val waveStore = InMemoryOfflineWaveStore()
        waveStore.update(uid) { it.copy(settings = OfflineWaveSettings(autoLikesEnabled = true)) }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            audioPlayer = fake,
            offlineWaveStorage = waveStore,
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            store.setAutoLikedDownloads(true)
            runCurrent()
            store._state.update { it.copy(likedTrackIds = setOf("502")) }

            val queue = listOf(sampleTrack("501"), sampleTrack("502"))
            store.playQueue(queue, 0)
            runCurrent()

            // Preload scheduling for upcoming liked track 502 must enqueue its auto-download immediately.
            assertTrue("502" in store.state.value.downloadingTrackIds)

            downloadGate.complete(Unit)
            runCurrent()

            if (!getPlatform().isAndroid) {
                assertTrue(OfflineMusicStore.isDownloaded("502", uid))
                val meta = OfflineMusicStore.loadIndex(uid).first { it.id == "502" }
                assertEquals(setOf(OfflineTrackOwner.AutoLikes), meta.owners)

                store.nextTrack()
                runCurrent()
                assertEquals("OFFLINE", store.state.value.player.formatLabel)
                assertFalse(fake.loadedUrls.last().startsWith("http"))
            }
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun likingCurrentlyPlayingTrackWithAutoDownloadEnabledDownloadsAndSwitchesToOffline() = runTest {
        val uidNum = 800_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val downloadGate = CompletableDeferred<Unit>()
        val audioPayload = fakeMp3Bytes()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url == "https://cdn.example/track-301.mp3" -> {
                        downloadGate.await()
                        respond(
                            content = audioPayload,
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf("audio/mpeg"),
                                HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                            ),
                        )
                    }
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val fake = FakeAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            audioPlayer = fake,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            store.setAutoDownloadListened(true)
            val track = sampleTrack("301")
            store.playQueue(listOf(track), 0)
            runCurrent()

            // Not liked yet -> should not start downloading while playing.
            assertFalse("301" in store.state.value.downloadingTrackIds)
            fake.emitPosition(17f)
            runCurrent()

            // Pause playback and like the track -> must start downloading immediately.
            store.pause()
            runCurrent()
            assertFalse(store.state.value.player.isPlaying)

            store.toggleLike(track)
            runCurrent()
            assertTrue("301" in store.state.value.downloadingTrackIds)

            downloadGate.complete(Unit)
            runCurrent()

            if (!getPlatform().isAndroid) {
                assertTrue(OfflineMusicStore.isDownloaded("301", uid))
                assertEquals("OFFLINE", store.state.value.player.formatLabel)
                // Must preserve paused state and position across hot-switch.
                assertFalse(store.state.value.player.isPlaying)
                assertEquals(17f, store.state.value.player.positionSec)
                assertEquals(17f, fake.seeks.last())
            }
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun uncensoredTracksUseFckCensorServiceMirrorFallbackForDownloadsAndPlayback() = runTest {
        val uidNum = 700_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val audioPayload = fakeMp3Bytes()
        val requestedUrls = mutableListOf<String>()

        FckCensorService.enabled = true
        FckCensorService.setCatalogForTest(
            FckCensorService.Catalog(
                remoteAudio = mapOf(
                    "401" to "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/401.mp3",
                ),
            ),
            useMirror = true,
        )

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                requestedUrls += url
                when (url) {
                    "https://censor.kajitsy.xyz/tracks/401.mp3" -> respond(
                        content = "mirror unavailable",
                        status = HttpStatusCode.BadGateway,
                    )
                    "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/401.mp3" -> respond(
                        content = audioPayload,
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("audio/mpeg"),
                            HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                        ),
                    )
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val fake = FakeAudioPlayer().apply {
            failOnUrl = { it.startsWith(FckCensorService.KAJITSY_MIRROR_ORIGIN) }
        }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            audioPlayer = fake,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            store.setUncensoredTracks(true)
            val track = sampleTrack("401")

            // 1. Playback tries primary mirror, fails, reports mirror failure, and falls back to jsdelivr.
            store.playQueue(listOf(track), 0)
            runCurrent()
            assertEquals(
                listOf(
                    "https://censor.kajitsy.xyz/tracks/401.mp3",
                    "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/401.mp3",
                ),
                fake.loadedUrls,
            )
            assertTrue(store.state.value.player.isPlaying)
            assertEquals("UNCENSORED", store.state.value.player.formatLabel)
            assertFalse(FckCensorService.isMirrorPreferred())

            // 2. Download uses FckCensorService URLs (now preferring jsdelivr, or failing over if mirror first).
            FckCensorService.setCatalogForTest(
                FckCensorService.Catalog(
                    remoteAudio = mapOf(
                        "401" to "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/401.mp3",
                    ),
                ),
                useMirror = true,
            )
            requestedUrls.clear()
            store.downloadTrack(track)
            advanceTimeBy(2_000L)
            runCurrent()

            assertTrue("https://censor.kajitsy.xyz/tracks/401.mp3" in requestedUrls)
            assertTrue("https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/401.mp3" in requestedUrls)
            assertFalse(FckCensorService.isMirrorPreferred())
            if (!getPlatform().isAndroid) {
                assertTrue(OfflineMusicStore.isDownloaded("401", uid))
                val meta = OfflineMusicStore.loadIndex(uid).first { it.id == "401" }
                assertEquals("UNCENSORED", meta.formatLabel)
            }
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun addOwnerShortCircuitsAndAddOwnerBatchPromotesWithoutDroppingExistingOwners() {
        if (getPlatform().isAndroid) return
        val uid = "batch-owner-${currentEpochMillis()}"
        val audio = fakeMp3Bytes()
        try {
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta(
                    id = "b1",
                    title = "B1",
                    fileName = "b1.mp3",
                    accountUid = uid,
                    owners = setOf(OfflineTrackOwner.AutoWave),
                    isAutoDownloaded = true,
                ),
                audio,
            ).getOrThrow()
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta(
                    id = "b2",
                    title = "B2",
                    fileName = "b2.mp3",
                    accountUid = uid,
                    owners = setOf(OfflineTrackOwner.AutoLikes),
                    isAutoDownloaded = true,
                ),
                audio,
            ).getOrThrow()
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta(
                    id = "b3",
                    title = "B3",
                    fileName = "b3.mp3",
                    accountUid = uid,
                    owners = setOf(OfflineTrackOwner.Manual),
                    isAutoDownloaded = false,
                ),
                audio,
            ).getOrThrow()

            // Already-present owner short-circuits cleanly and returns true.
            assertTrue(OfflineMusicStore.addOwner("b3", OfflineTrackOwner.Manual, uid))
            assertTrue(OfflineMusicStore.addOwner("b1", OfflineTrackOwner.AutoWave, uid))

            // Batch promotion adds Manual without dropping AutoWave / AutoLikes and ignores missing IDs.
            assertTrue(
                OfflineMusicStore.addOwnerBatch(
                    setOf("b1", "b2", "b3", "missing-track"),
                    OfflineTrackOwner.Manual,
                    uid,
                ),
            )
            val byId = OfflineMusicStore.loadIndex(uid).associateBy { it.id }
            assertEquals(setOf(OfflineTrackOwner.AutoWave, OfflineTrackOwner.Manual), byId.getValue("b1").owners)
            assertFalse(byId.getValue("b1").isAutoDownloaded)
            assertEquals(setOf(OfflineTrackOwner.AutoLikes, OfflineTrackOwner.Manual), byId.getValue("b2").owners)
            assertFalse(byId.getValue("b2").isAutoDownloaded)
            assertEquals(setOf(OfflineTrackOwner.Manual), byId.getValue("b3").owners)

            // Idempotent re-run with no changes returns true.
            assertTrue(OfflineMusicStore.addOwnerBatch(setOf("b1", "b2", "b3"), OfflineTrackOwner.Manual, uid))
        } finally {
            OfflineMusicStore.clearAccount(uid)
        }
    }

    @Test
    fun downloadTracksPromotesAlreadyDownloadedTracksAndDownloadsRemaining() = runTest {
        val uidNum = 600_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val audioPayload = fakeMp3Bytes()
        val requestedTrackIds = mutableListOf<String>()

        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val url = req.url.toString()
                when {
                    req.url.encodedPath.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
                        requestedTrackIds += trackId
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/track-$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url == "https://cdn.example/track-603.mp3" -> respond(
                        content = audioPayload,
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("audio/mpeg"),
                            HttpHeaders.ContentLength to listOf(audioPayload.size.toString()),
                        ),
                    )
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 1 }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            if (!getPlatform().isAndroid) {
                OfflineMusicStore.saveTrack(
                    OfflineTrackMeta(
                        id = "601",
                        title = "Track 601",
                        fileName = "601.mp3",
                        accountUid = uid,
                        owners = setOf(OfflineTrackOwner.AutoLikes),
                        isAutoDownloaded = true,
                    ),
                    audioPayload,
                ).getOrThrow()
                OfflineMusicStore.saveTrack(
                    OfflineTrackMeta(
                        id = "602",
                        title = "Track 602",
                        fileName = "602.mp3",
                        accountUid = uid,
                        owners = setOf(OfflineTrackOwner.AutoWave),
                        isAutoDownloaded = true,
                    ),
                    audioPayload,
                ).getOrThrow()
                store.refreshOfflineDownloads()
            }

            store.downloadTracks(listOf(sampleTrack("601"), sampleTrack("602"), sampleTrack("603")))
            runCurrent()

            if (!getPlatform().isAndroid) {
                assertEquals(listOf("603"), requestedTrackIds)
                assertTrue(OfflineMusicStore.isDownloaded("603", uid))
                val byId = OfflineMusicStore.loadIndex(uid).associateBy { it.id }
                assertEquals(setOf(OfflineTrackOwner.AutoLikes, OfflineTrackOwner.Manual), byId.getValue("601").owners)
                assertEquals(setOf(OfflineTrackOwner.AutoWave, OfflineTrackOwner.Manual), byId.getValue("602").owners)
                assertEquals(setOf(OfflineTrackOwner.Manual), byId.getValue("603").owners)
            }
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }
}
