package com.yawave.app.offline

import com.yawave.app.auth.AuthSession
import com.yawave.app.auth.CURRENT_SESSION_SCHEMA_VERSION
import com.yawave.app.auth.TokenStorage
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.FckCensorService
import com.yawave.app.network.LocalAudioReplacements
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.SubscriptionTier
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.PersistedSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class OfflineReserveTransferTest {
    @AfterTest
    fun resetFckCensor() {
        FckCensorService.enabled = false
        FckCensorService.resetCacheForTest()
    }
    private class Staging(private val cancelWrite: Boolean = false) : OfflineReserveStagingFile {
        private val file = Files.createTempFile("reserve-test-", ".part")
        private val output = Files.newOutputStream(file)
        override val path: String = file.toString()
        var largestWrite = 0
        var deleted = false
        var closed = false
        override suspend fun append(bytes: ByteArray, length: Int) {
            if (cancelWrite) throw CancellationException("stop")
            largestWrite = maxOf(largestWrite, length)
            output.write(bytes, 0, length)
        }
        override suspend fun close() { if (!closed) { output.close(); closed = true } }
        override suspend fun delete() { Files.deleteIfExists(file); deleted = true }
    }

    private fun api(audio: ByteArray, declaredSize: Int = audio.size): YaMusicApi {
        val client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/get-file-info" -> respond(
                    """{"result":{"downloadInfo":{"trackId":"one","codec":"flac-mp4","url":"https://audio.example/one.flac"}}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "/one.flac" -> {
                    assertEquals("identity", request.headers[HttpHeaders.AcceptEncoding])
                    assertEquals(null, request.headers[HttpHeaders.Authorization])
                    respond(audio, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, declaredSize.toString()))
                }
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        })
        return YaMusicApi(client = client).apply {
            quality = 0
            offlineMode = false
            setSubscriptionTier(SubscriptionTier.Plus)
        }
    }

    @Test
    fun streamsBoundedChunksIntoCompleteAccountScopedStaging() = runTest {
        val audio = ByteArray(200_000) { (it % 127).toByte() }.also { "fLaC".encodeToByteArray().copyInto(it) }
        val api = api(audio)
        val staging = Staging()
        try {
            val result = downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging })
            assertContentEquals(audio, Files.readAllBytes(Path.of(result.stagedFilePath)))
            assertEquals(audio.size.toLong(), result.meta.sizeBytes)
            assertEquals("42", result.meta.accountUid)
            assertEquals(setOf(OfflineTrackOwner.AutoWave), result.meta.owners)
            assertTrue(result.meta.fileName.endsWith(".flac"))
            assertTrue(staging.largestWrite <= 32 * 1024)
            assertTrue(staging.closed)
            assertTrue(!staging.deleted, "Coordinator owns completed staging publication and disposal")
        } finally { staging.delete(); api.client.close() }
    }

    @Test
    fun rejectsIncompleteBodyAndDeletesItsStaging() = runTest {
        val api = api(ByteArray(10), declaredSize = 30)
        val staging = Staging()
        try {
            assertFailsWith<IllegalStateException> {
                downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging })
            }
            assertTrue(staging.deleted)
            assertTrue(staging.closed)
        } finally { staging.delete(); api.client.close() }
    }

    @Test
    fun cancellationDeletesPartialStaging() = runTest {
        val api = api(ByteArray(10))
        val staging = Staging(cancelWrite = true)
        try {
            assertFailsWith<CancellationException> {
                downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging })
            }
            assertTrue(staging.deleted)
            assertTrue(staging.closed)
        } finally { staging.delete(); api.client.close() }
    }

    @Test
    fun uncensoredColdTransferDownloadsFromFckCensorWhenEnabledAndYandexWhenDisabled() = runTest {
        val uncensoredAudio = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x01, 0x02)
        val yandexAudio = ByteArray(16) { 0x11 }.also { "fLaC".encodeToByteArray().copyInto(it) }
        val catalogJson = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%.mp3",
                      "trackIds": ["one"]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val client = HttpClient(MockEngine { request ->
            when (request.url.toString()) {
                "https://censor.kajitsy.xyz/list_v2.json" -> respond(catalogJson, HttpStatusCode.OK)
                "https://censor.kajitsy.xyz/tracks/one.mp3" -> respond(
                    uncensoredAudio,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentLength, uncensoredAudio.size.toString()),
                )
                "https://audio.example/one.flac" -> respond(
                    yandexAudio,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentLength, yandexAudio.size.toString()),
                )
                else -> if (request.url.encodedPath == "/get-file-info") {
                    respond(
                        """{"result":{"downloadInfo":{"trackId":"one","codec":"flac-mp4","url":"https://audio.example/one.flac"}}}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                } else {
                    respond("{}", HttpStatusCode.NotFound)
                }
            }
        })
        val api = YaMusicApi(client = client).apply {
            quality = 0
            offlineMode = false
            setSubscriptionTier(SubscriptionTier.Plus)
        }
        val stagingUncensored = Staging()
        val stagingYandex = Staging()
        try {
            FckCensorService.enabled = false
            FckCensorService.resetCacheForTest()

            val uncensored = downloadOfflineReserveTrack(
                api,
                "42",
                Track(id = "one", title = "One"),
                OfflineTrackOwner.AutoWave,
                { 0 },
                DownloadSpeedLimiter(),
                {},
                { stagingUncensored },
                uncensoredTracks = true,
            )
            assertFalse(FckCensorService.enabled)
            assertEquals("UNCENSORED", uncensored.meta.formatLabel)
            assertTrue(uncensored.meta.fileName.endsWith(".mp3"))
            assertContentEquals(uncensoredAudio, Files.readAllBytes(Path.of(uncensored.stagedFilePath)))

            val yandex = downloadOfflineReserveTrack(
                api,
                "42",
                Track(id = "one", title = "One"),
                OfflineTrackOwner.AutoWave,
                { 0 },
                DownloadSpeedLimiter(),
                {},
                { stagingYandex },
                uncensoredTracks = false,
            )
            assertEquals("FLAC", yandex.meta.formatLabel)
            assertTrue(yandex.meta.fileName.endsWith(".flac"))
            assertContentEquals(yandexAudio, Files.readAllBytes(Path.of(yandex.stagedFilePath)))
        } finally {
            stagingUncensored.delete()
            stagingYandex.delete()
            api.client.close()
        }
    }

    @Test
    fun coldBackgroundWorkerRespectsSettingsUncensoredTracksWithoutMutatingGlobalFlag() = runTest {
        val uncensoredAudio = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x05)
        val catalogJson = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%.mp3",
                      "trackIds": ["worker-one"]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val tokens = object : TokenStorage {
            var session: AuthSession? = AuthSession(
                "tok",
                accountStatus = AccountStatusResult(AccountInfo(uid = 42), PlusInfo(hasPlus = true)),
                sessionSchemaVersion = CURRENT_SESSION_SCHEMA_VERSION,
            )
            override fun getOrCreateDeviceId() = "dev"
            override fun loadSession() = session
            override fun saveSession(session: AuthSession) { this.session = session }
            override fun clearSession() { session = null }
        }
        val settings = object : AppSettingsStorage {
            var value = PersistedSettings(audioQuality = 2, lang = "en", uncensoredTracks = true)
            override fun load() = value
            override fun save(settings: PersistedSettings) { value = settings }
        }
        val store = InMemoryOfflineWaveStore()
        store.save(
            "42",
            OfflineWaveSnapshot(
                settings = OfflineWaveSettings(autoWaveEnabled = true),
                downloadJobs = listOf(
                    OfflineWaveDownloadJob(
                        "worker-one",
                        OfflineTrackOwner.AutoWave,
                        track = OfflineTrackMeta(id = "worker-one", title = "Worker One"),
                    ),
                ),
            ),
        )
        var importedMeta: OfflineTrackMeta? = null
        var importedBytes: ByteArray? = null
        val catalog = object : OfflineReserveCatalog {
            override fun loadIndex() = emptyList<OfflineTrackMeta>()
            override fun isDownloaded(trackId: String) = false
            override fun addOwner(trackId: String, owner: OfflineTrackOwner) = false
            override fun removeAutomaticOwners(trackId: String) = true
            override fun importDownload(download: OfflineReserveDownload): Result<Unit> = runCatching {
                importedMeta = download.meta
                importedBytes = Files.readAllBytes(Path.of(download.stagedFilePath))
                Files.deleteIfExists(Path.of(download.stagedFilePath))
            }
            override fun discardStaged(path: String) {
                Files.deleteIfExists(Path.of(path))
            }
        }
        FckCensorService.enabled = false
        FckCensorService.resetCacheForTest()

        val result = runOfflineReserveBackgroundWork(
            expectedUid = "42",
            tokens = tokens,
            settingsStorage = settings,
            store = store,
            catalog = { catalog },
            createApi = { tok, _ ->
                YaMusicApi(
                    HttpClient(MockEngine { req ->
                        when (req.url.toString()) {
                            "https://censor.kajitsy.xyz/list_v2.json" -> respond(catalogJson, HttpStatusCode.OK)
                            "https://censor.kajitsy.xyz/tracks/worker-one.mp3" -> respond(
                                uncensoredAudio,
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentLength, uncensoredAudio.size.toString()),
                            )
                            else -> error("Unexpected network call: ${req.url}")
                        }
                    }),
                    initialToken = tok,
                ).apply { offlineMode = false }
            },
        )
        assertEquals(1, result.completed)
        assertFalse(result.cancelled)
        assertFalse(FckCensorService.enabled)
        assertEquals("UNCENSORED", importedMeta?.formatLabel)
        assertContentEquals(uncensoredAudio, importedBytes)
    }

    @Test
    fun localReplacementBypassesNetworkAndPublishesLocalFormat() = runTest {
        val trackId = "local-reserve-${UUID.randomUUID()}"
        val localAudio = ByteArray(128) { (it % 97).toByte() }.also { "fLaC".encodeToByteArray().copyInto(it) }
        val srcFile = Files.createTempFile("local-src-", ".flac")
        Files.write(srcFile, localAudio)
        val staging = Staging()
        val api = YaMusicApi(HttpClient(MockEngine { req -> error("Network must not be called for local replacement: ${req.url}") })).apply {
            offlineMode = false
        }
        var lastProgress = 0f
        try {
            LocalAudioReplacements.replaceTrackAudio(trackId, srcFile.toString()).getOrThrow()
            val result = downloadOfflineReserveTrack(
                api,
                "42",
                Track(id = trackId, title = "Local"),
                OfflineTrackOwner.AutoWave,
                { 0 },
                DownloadSpeedLimiter(),
                { lastProgress = it },
                { staging },
                uncensoredTracks = false,
            )
            assertEquals("LOCAL", result.meta.formatLabel)
            assertEquals(1f, lastProgress)
            assertTrue(result.meta.fileName.endsWith(".flac"))
            assertContentEquals(localAudio, Files.readAllBytes(Path.of(result.stagedFilePath)))
        } finally {
            LocalAudioReplacements.removeLocalAudio(trackId)
            Files.deleteIfExists(srcFile)
            staging.delete()
            api.client.close()
        }
    }

    @Test
    fun detectsExtensionFromSucceededFallbackUrlRatherThanFailedFirstCandidate() = runTest {
        // Unrecognized magic bytes so extension detection falls back to the succeeded URL path.
        val unknownHeaderAudio = ByteArray(64) { 0x22 }
        val catalogJson = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%.m4a",
                      "trackIds": ["fallback-ext"]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val client = HttpClient(MockEngine { request ->
            when (request.url.toString()) {
                "https://censor.kajitsy.xyz/list_v2.json" -> respond(catalogJson, HttpStatusCode.OK)
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/fallback-ext.m4a",
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/fallback-ext.m4a",
                -> respond(
                    unknownHeaderAudio,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentLength, unknownHeaderAudio.size.toString()),
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        })
        val api = YaMusicApi(client = client).apply {
            quality = 0
            offlineMode = false
            setSubscriptionTier(SubscriptionTier.Plus)
        }
        val staging = Staging()
        try {
            val result = downloadOfflineReserveTrack(
                api,
                "42",
                Track(id = "fallback-ext", title = "Fallback"),
                OfflineTrackOwner.AutoWave,
                { 0 },
                DownloadSpeedLimiter(),
                {},
                { staging },
                uncensoredTracks = true,
            )
            assertTrue(result.meta.fileName.endsWith(".m4a"), "Expected .m4a from succeeded URL, got ${result.meta.fileName}")
        } finally {
            staging.delete()
            api.client.close()
        }
    }

    @Test
    fun doesNotRetry429Or403AndPropagatesApiProtectionException() = runTest {
        for (statusCode in listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.Forbidden)) {
            var audioHits = 0
            val client = HttpClient(MockEngine { request ->
                when (request.url.encodedPath) {
                    "/get-file-info" -> respond(
                        """{"result":{"downloadInfo":{"trackId":"one","codec":"flac-mp4","url":"https://audio.example/one.flac"}}}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    "/one.flac" -> {
                        audioHits++
                        respond(
                            "",
                            status = statusCode,
                            headers = if (statusCode == HttpStatusCode.TooManyRequests) {
                                headersOf(HttpHeaders.RetryAfter, "60")
                            } else headersOf(),
                        )
                    }
                    else -> respond("{}", HttpStatusCode.NotFound)
                }
            })
            val api = YaMusicApi(client = client).apply {
                quality = 0
                offlineMode = false
                setSubscriptionTier(SubscriptionTier.Plus)
            }
            val staging = Staging()
            try {
                if (statusCode == HttpStatusCode.TooManyRequests) {
                    assertFailsWith<ApiProtectionException.RateLimited> {
                        downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging }, uncensoredTracks = false)
                    }
                } else {
                    assertFailsWith<ApiProtectionException.AccessRestricted> {
                        downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging }, uncensoredTracks = false)
                    }
                }
                assertEquals(1, audioHits, "Must not retry HTTP ${statusCode.value}")
                assertTrue(staging.deleted)
            } finally {
                staging.delete()
                api.client.close()
            }
        }
    }

    @Test
    fun freeAccountTransferRunsWithSafePacingAndDoesNotRequestLossless() = runTest {
        val mp3Audio = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x01, 0x02, 0x03, 0x04)
        val requestedCodecs = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/tracks/one/download-info" -> respond(
                    """{"result":[{"codec":"mp3","bitrateInKbps":192,"direct":true,"downloadInfoUrl":"https://audio.example/info"}]}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "/info" -> respond(
                    """<download-info><host>audio.example</host><path>/one.mp3</path><ts>1</ts><region>0</region><s>abc</s></download-info>""",
                    headers = headersOf(HttpHeaders.ContentType, "application/xml"),
                )
                "/get-file-info" -> {
                    requestedCodecs += request.url.parameters["codecs"].orEmpty()
                    respond(
                        """{"result":{"downloadInfo":{"trackId":"one","codec":"mp3","url":"https://audio.example/one.mp3"}}}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
                else -> if (request.url.encodedPath.endsWith("/one.mp3")) {
                    respond(
                        mp3Audio,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, mp3Audio.size.toString()),
                    )
                } else {
                    respond("{}", HttpStatusCode.NotFound)
                }
            }
        })
        val api = YaMusicApi(client).apply {
            quality = 0 // Lossless requested, must fall back to non-lossless for Free/Unknown
            offlineMode = false
            setSubscriptionTier(SubscriptionTier.Free)
        }
        val staging = Staging()
        try {
            val result = downloadOfflineReserveTrack(
                api,
                "42",
                Track(id = "one", title = "One"),
                OfflineTrackOwner.AutoWave,
                { 0 },
                DownloadSpeedLimiter(),
                {},
                { staging },
                uncensoredTracks = false,
            )
            assertTrue(result.meta.fileName.endsWith(".mp3"))
            assertTrue(requestedCodecs.none { "flac" in it.lowercase() }, "Must not request FLAC on Free tier: $requestedCodecs")
        } finally {
            staging.delete()
            api.client.close()
        }
    }

    @Test
    fun rejectsImplausiblySmallAudioForTrackDurationAndDeletesStaging() = runTest {
        assertFalse(OfflineMusicStore.isPlausibleAudioFileSize(0L, 0L))
        assertTrue(OfflineMusicStore.isPlausibleAudioFileSize(1_024L, 0L))
        assertTrue(OfflineMusicStore.isPlausibleAudioFileSize(1_024L, 10_000L))
        assertFalse(OfflineMusicStore.isPlausibleAudioFileSize(10_000L, 30_000L))
        assertTrue(OfflineMusicStore.isPlausibleAudioFileSize(32_768L, 30_000L))
        assertFalse(OfflineMusicStore.isPlausibleAudioFileSize(300_000L, 180_000L))
        assertTrue(OfflineMusicStore.isPlausibleAudioFileSize(540_000L, 180_000L))

        val jingleBytes = ByteArray(300_000) { (it % 127).toByte() }.also { "fLaC".encodeToByteArray().copyInto(it) }
        val api = api(jingleBytes)
        val staging = Staging()
        try {
            assertFailsWith<IllegalStateException> {
                downloadOfflineReserveTrack(
                    api,
                    "42",
                    Track(id = "one", title = "Full Song", durationMs = 180_000L),
                    OfflineTrackOwner.AutoWave,
                    { 0 },
                    DownloadSpeedLimiter(),
                    {},
                    { staging },
                    uncensoredTracks = false,
                )
            }
            assertTrue(staging.deleted)
            assertTrue(staging.closed)
        } finally {
            staging.delete()
            api.client.close()
        }
    }
}
