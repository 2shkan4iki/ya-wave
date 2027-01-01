package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import com.yawave.app.ui.i18n.RuStrings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
class AccountProtectionStateTest {

    private class FakeAudioPlayer(
        private val failOnLoad: Boolean = false,
    ) : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
        val loadedUrls = mutableListOf<String>()
        val preloadedUrls = mutableListOf<String>()
        var activePreloadUrl: String? = null
        var stopCalls = 0
        private var nextInstanceId = 0L

        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            loadedUrls += url
            val id = ++nextInstanceId
            if (failOnLoad) {
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "corrupt file",
                    playbackInstanceId = id,
                )
            } else {
                _state.value = AudioPlaybackState(
                    status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                    durationSec = 180f,
                    positionSec = 0f,
                    playbackInstanceId = id,
                )
            }
        }

        override fun preloadNext(
            url: String,
            userAgent: String,
            expectFlac: Boolean,
            normalizationGainDb: Float,
        ) {
            preloadedUrls += url
            activePreloadUrl = url
        }

        override fun clearPreload() {
            activePreloadUrl = null
        }

        override fun play() {
            _state.update { it.copy(status = PlaybackStatus.Playing) }
        }

        override fun pause() {
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }

        override fun stop() {
            stopCalls++
            activePreloadUrl = null
            _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        }

        override fun seekTo(positionSec: Float) {
            _state.update { it.copy(positionSec = positionSec) }
        }

        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun release() {}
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
            else -> 0x00
        }
    }

    @Test
    fun freeAndUnknownSkipRemotePreloadButStillPreloadLocalFiles() = runTest {
        val uidNum = 710_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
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
        val freeAccount = AccountStatusResult(account = AccountInfo(uid = uidNum), plus = PlusInfo(hasPlus = false))
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = freeAccount,
            audioPlayer = fake,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        val localNext = sampleTrack("local-next-$uid")
        try {
            assertEquals(SubscriptionTier.Free, store.state.value.subscriptionTier)
            assertFalse(store.state.value.hasPlus)

            // Remote next track MUST NOT be preloaded on Free tier.
            store.playQueue(listOf(sampleTrack("r1"), sampleTrack("r2")), 0)
            runCurrent()
            advanceTimeBy(400L)
            runCurrent()
            assertEquals(listOf("r1"), streamInfoRequests)
            assertTrue(fake.preloadedUrls.isEmpty(), "Remote next track must not preload on Free tier")

            // Already-downloaded local file MUST still be preloaded on Free tier.
            val meta = OfflineTrackMeta.fromTrack(localNext, "${localNext.id}.mp3", "MP3", 20L, 1L)
                .copy(accountUid = uid)
            OfflineMusicStore.saveTrack(meta, fakeMp3Bytes()).getOrThrow()
            store.refreshOfflineDownloads()
            runCurrent()

            store.playQueue(listOf(sampleTrack("r3"), localNext), 0)
            runCurrent()
            advanceTimeBy(400L)
            runCurrent()
            assertEquals(listOf("r1", "r3"), streamInfoRequests)
            val expectedLocalPath = OfflineMusicStore.localFilePath(localNext.id, uid)
            assertNotNull(expectedLocalPath)
            assertEquals(listOf(expectedLocalPath), fake.preloadedUrls)
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun freeAccountCanOptInAutoDownloadsWithCautionToastAndPausedOnGlobalCooldown() = runTest {
        val uidNum = 720_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val guard = ApiProtectionGuard(sleepMs = {})
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = guard)
        val freeAccount = AccountStatusResult(account = AccountInfo(uid = uidNum), plus = PlusInfo(hasPlus = false))
        val waveStore = InMemoryOfflineWaveStore()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = freeAccount,
            offlineWaveStorage = waveStore,
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            // Free users CAN opt into auto-downloads and receive a non-blocking caution toast.
            store.setAutoDownloadListened(true)
            assertTrue(store.state.value.autoDownloadListened)
            assertEquals(RuStrings.autoDownloadsFreeAccountWarning, store.state.value.toast)

            store.setAutoWaveDownloads(true)
            assertEquals(RuStrings.autoDownloadsFreeAccountWarning, store.state.value.toast)
            store.setAutoLikedDownloads(true)
            assertEquals(RuStrings.autoDownloadsFreeAccountWarning, store.state.value.toast)

            // GlobalApi cooldown sets protectionBanner and persists cooldown; manual retry clears both.
            guard.classifyAndRecordHttpFailure(
                statusCode = 429,
                headers = headersOf("Retry-After", "60"),
                bodyText = "rate limited",
                contentType = "text/plain",
            )
            runCurrent()
            val banner = store.state.value.protectionBanner
            assertNotNull(banner)
            assertEquals(ProtectionEventKind.RateLimited, banner.kind)
            assertTrue(waveStore.load(uid).apiCooldownUntilMs > 0L)
            assertEquals(ProtectionEventKind.RateLimited.name, waveStore.load(uid).apiCooldownKind)

            // While blocked, liking a track must NOT enqueue an automatic download.
            store.onTrackLikedForAutoDownload(sampleTrack("blocked-like"))
            runCurrent()
            assertTrue(store.state.value.downloadingTrackIds.isEmpty())
            assertTrue(store.state.value.queuedDownloadTrackIds.isEmpty())

            store.retryAfterProtectionCooldown()
            runCurrent()
            assertNull(store.state.value.protectionBanner)
            assertEquals(0L, waveStore.load(uid).apiCooldownUntilMs)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun settingsControllerClampsLosslessQualityToOptimalWithoutPlus() = runTest {
        val api = YaMusicApi(
            HttpClient(MockEngine { respond("""{"result":{}}""", HttpStatusCode.OK) }),
            protectionGuard = ApiProtectionGuard(sleepMs = {}),
        )
        val freeAccount = AccountStatusResult(account = AccountInfo(uid = 55L), plus = PlusInfo(hasPlus = false))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = freeAccount)
        try {
            assertEquals(1, store.state.value.audioQuality)
            assertEquals(1, api.quality)

            store.setQuality(0)
            assertEquals(1, store.state.value.audioQuality)
            assertEquals(1, api.quality)
            assertEquals(RuStrings.qualityLosslessRequiresPlus, store.state.value.toast)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun updateAccountStatusDynamicallyTransitionsTiersAndClampsQuality() = runTest {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                val body = when {
                    path.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"] ?: "0"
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
        val cachedAccount = AccountStatusResult(account = AccountInfo(uid = 88L), plus = PlusInfo(hasPlus = true))
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = cachedAccount,
            audioPlayer = fake,
            initialStatusVerified = false,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            // Unverified cached session starts in Unknown safe mode.
            assertEquals(SubscriptionTier.Unknown, store.state.value.subscriptionTier)
            assertFalse(store.state.value.hasPlus)

            // Verified Plus unlocks FLAC & remote preload.
            store.updateAccountStatus(cachedAccount, verified = true)
            assertEquals(SubscriptionTier.Plus, store.state.value.subscriptionTier)
            assertTrue(store.state.value.hasPlus)
            store.setQuality(0)
            assertEquals(0, store.state.value.audioQuality)
            assertEquals(0, api.quality)

            store.playQueue(listOf(sampleTrack("p1"), sampleTrack("p2")), 0)
            runCurrent()
            advanceTimeBy(300L)
            runCurrent()
            assertNotNull(fake.activePreloadUrl)

            // Downgrading Plus -> Free clamps quality 0 -> 1 and clears remote preload.
            store.updateAccountStatus(
                AccountStatusResult(account = AccountInfo(uid = 88L), plus = PlusInfo(hasPlus = false)),
                verified = true,
            )
            assertEquals(SubscriptionTier.Free, store.state.value.subscriptionTier)
            assertFalse(store.state.value.hasPlus)
            assertEquals(1, store.state.value.audioQuality)
            assertEquals(1, api.quality)
            assertNull(fake.activePreloadUrl)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun waveControllerDoesNotSilentlySwitchToOfflineWaveOnShadowbanOrRateLimit() = runTest {
        val uidNum = 730_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val downloaded = sampleTrack("offline-candidate-$uid")
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/rotor/session/new") -> respond(
                        content = "Too Many Requests",
                        status = HttpStatusCode.TooManyRequests,
                        headers = headersOf("Retry-After", "45"),
                    )
                    else -> respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val fake = FakeAudioPlayer()
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum), plus = PlusInfo(hasPlus = false)),
            audioPlayer = fake,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
            offlineWaveCandidates = { listOf(downloaded) },
        )
        try {
            val meta = OfflineTrackMeta.fromTrack(downloaded, "${downloaded.id}.mp3", "MP3", 20L, 1L)
                .copy(accountUid = uid)
            OfflineMusicStore.saveTrack(meta, fakeMp3Bytes()).getOrThrow()

            store.playWave(listOf(WAVE))
            runCurrent()

            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertFalse(store.state.value.wave.loading)
            assertNotNull(store.state.value.wave.error)
            assertTrue(fake.loadedUrls.isEmpty(), "Must not silently switch to offline wave on 429")
            assertNotNull(store.state.value.protectionBanner)
            assertEquals(ProtectionEventKind.RateLimited, store.state.value.protectionBanner?.kind)
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }

    @Test
    fun offlineWaveControllerHaltsCleanlyAfterMaxConsecutiveFailuresWithManyFailingFiles() = runTest {
        val uidNum = 740_000L + (currentEpochMillis() % 100_000L)
        val uid = uidNum.toString()
        val candidates = List(150) { idx -> sampleTrack("corrupt-$uid-$idx") }
        val api = YaMusicApi(
            HttpClient(MockEngine { error("Offline wave must not call network") }),
            protectionGuard = ApiProtectionGuard(sleepMs = {}),
        )
        val failingPlayer = FakeAudioPlayer(failOnLoad = true)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            audioPlayer = failingPlayer,
            initialNetworkAvailable = false,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
            offlineWaveCandidates = { candidates },
            offlineWaveDispatcher = dispatcher,
        )
        try {
            candidates.forEach { t ->
                val meta = OfflineTrackMeta.fromTrack(t, "${t.id}.mp3", "MP3", 20L, 1L)
                    .copy(accountUid = uid)
                OfflineMusicStore.saveTrack(meta, fakeMp3Bytes()).getOrThrow()
            }

            store.playWave(listOf(WAVE))
            runCurrent()

            assertFalse(store.state.value.player.isPlaying, "Offline wave must stop after max consecutive failures")
            assertEquals(RuStrings.offlineWaveEmpty, store.state.value.wave.error)
            assertEquals(10, failingPlayer.loadedUrls.size, "Must halt cleanly after 10 consecutive failures")
        } finally {
            store.release()
            OfflineMusicStore.clearAccount(uid)
            api.close()
        }
    }
}
