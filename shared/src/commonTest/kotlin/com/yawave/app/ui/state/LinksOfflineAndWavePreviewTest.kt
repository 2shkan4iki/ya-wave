package com.yawave.app.ui.state

import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.LandingParser
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineIndexCodec
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.buildDownloadedAlbums
import com.yawave.app.network.buildDownloadedArtists
import com.yawave.app.network.buildDownloadedPlaylists
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.i18n.EnStrings
import com.yawave.app.ui.i18n.RuStrings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

class LinksOfflineAndWavePreviewTest {

    @Test
    fun webTargetResolvesYandexMusicPlaylistsTracksAndDeepLinks() {
        assertEquals(
            "playlist-uuid:lk.c6c82d60-1234",
            LandingParser.webTarget("https://music.yandex.ru/playlists/lk.c6c82d60-1234?utm_source=web"),
        )
        assertEquals(
            "playlist-uuid:ar.9999",
            LandingParser.webTarget("yandexmusic://playlist/ar.9999"),
        )
        assertEquals(
            "playlist:42:1005",
            LandingParser.webTarget("https://music.yandex.ru/users/42/playlists/1005"),
        )
        assertEquals(
            "track:777",
            LandingParser.webTarget("https://music.yandex.ru/album/100/track/777"),
        )
        assertEquals(
            "track:888",
            LandingParser.webTarget("https://music.yandex.ru/track/888"),
        )
        assertEquals(
            "artist:55",
            LandingParser.webTarget("yandexmusic://artist/55"),
        )
        assertEquals(
            "artist-tracks:55",
            LandingParser.webTarget("https://music.yandex.ru/artist/55/tracks"),
        )
        assertEquals(
            "new-releases",
            LandingParser.webTarget("/webview?url=https%3A%2F%2Fmusic.yandex.ru%2Fnew-releases"),
        )
        assertEquals(
            "new-releases",
            LandingParser.webTarget("/entities?blockId=personal_new_releases"),
        )
        assertEquals(
            "block-entities:editorial_mixes",
            LandingParser.webTarget("/entities?blockId=editorial_mixes"),
        )
        assertEquals(
            "chart",
            LandingParser.webTarget("yandexmusic://chart"),
        )
    }

    @Test
    fun appRouterRoutesPlaylistUuidBlockEntitiesAndOffline() {
        assertEquals(
            AppRoute.ListPage("playlist-uuid:lk.abc", "My Playlist"),
            AppRouter.routeForTarget("playlist-uuid:lk.abc", "My Playlist"),
        )
        assertEquals(
            AppRoute.Offline(OfflineSection.Hub),
            AppRouter.routeForTarget("offline", "Скачанные треки"),
        )
        assertEquals(
            AppRoute.CollectionSection("block:editorial_mixes", "Миксы"),
            AppRouter.routeForTarget("block-entities:editorial_mixes", "Миксы"),
        )
    }

    @Test
    fun deepLinkBusQueuesAndConsumesPendingUrl() {
        DeepLinkBus.consume()
        DeepLinkBus.emit("https://music.yandex.ru/playlists/lk.test-123")
        assertEquals("https://music.yandex.ru/playlists/lk.test-123", DeepLinkBus.pendingUrl.value)
        assertEquals("https://music.yandex.ru/playlists/lk.test-123", DeepLinkBus.consume())
        assertNull(DeepLinkBus.pendingUrl.value)
    }

    @Test
    fun offlineIndexCodecRoundTripsTrackMetadata() {
        val track = Track(
            id = "12345",
            albumId = "987",
            title = "Night Drive",
            artists = "Artist One, Artist Two",
            artistList = listOf(Named("1", "Artist One"), Named("2", "Artist Two")),
            durationMs = 215_000L,
            cover = "avatars.yandex.net/get-music-content/1/2/%%",
            explicit = true,
            albumTitle = "Midnight",
        )
        val meta = OfflineTrackMeta.fromTrack(
            track = track,
            fileName = "12345.mp3",
            formatLabel = "MP3 320",
            sizeBytes = 8_500_000L,
            savedAtMs = 1_700_000_000_000L,
        )
        val encoded = OfflineIndexCodec.encode(listOf(meta))
        val decoded = OfflineIndexCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(meta, decoded.first())
        val restored = decoded.first().toTrack()
        assertEquals(track.id, restored.id)
        assertEquals(track.title, restored.title)
        assertEquals(track.artists, restored.artists)
        assertEquals(track.artistList, restored.artistList)
        assertEquals(track.albumId, restored.albumId)
        assertEquals(track.explicit, restored.explicit)
    }

    @Test
    fun legacyOfflineTrackMetaJsonDecodesWithDefaults() {
        val legacyJson = """
            [
              {
                "id": "555",
                "title": "Legacy Song",
                "artists": "Old Artist",
                "albumId": "44",
                "albumTitle": "Old Album",
                "durationMs": 180000,
                "fileName": "555.mp3",
                "sizeBytes": 4096,
                "savedAtMs": 1000
              }
            ]
        """.trimIndent()
        val decoded = OfflineIndexCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        val meta = decoded.first()
        assertEquals("555", meta.id)
        assertNull(meta.year)
        assertFalse(meta.isAutoDownloaded)

        val trackWithYear = Track(id = "777", title = "With Year", year = 2024)
        val newMeta = OfflineTrackMeta.fromTrack(
            track = trackWithYear,
            fileName = "777.mp3",
            formatLabel = "MP3",
            sizeBytes = 100L,
            savedAtMs = 2000L,
            isAutoDownloaded = true,
        )
        assertEquals(2024, newMeta.year)
        assertTrue(newMeta.isAutoDownloaded)
        assertEquals(2024, newMeta.toTrack().year)
    }

    @Test
    fun offlineCollectionSynthesisBuildsAlbumsPlaylistsAndArtists() {
        val t1 = OfflineTrackMeta(
            id = "t1",
            title = "Song 1",
            artists = "Artist A, Artist B",
            artistIds = listOf("a1", "a2"),
            artistNames = listOf("Artist A", "Artist B"),
            albumId = "alb1",
            albumTitle = "Album One",
            cover = "cover1",
            durationMs = 120_000L,
            savedAtMs = 100L,
            year = 2021,
        )
        val t2 = OfflineTrackMeta(
            id = "t2",
            title = "Song 2",
            artists = "Artist A",
            artistIds = listOf("a1"),
            artistNames = listOf("Artist A"),
            albumId = "alb2",
            albumTitle = "Album Two",
            cover = "cover2",
            durationMs = 180_000L,
            savedAtMs = 300L,
            year = 2023,
        )
        val t3FallbackArtist = OfflineTrackMeta(
            id = "t3",
            title = "Song 3",
            artists = "Solo Artist",
            cover = "cover3",
            durationMs = 60_000L,
            savedAtMs = 200L,
        )
        val metas = listOf(t1, t2, t3FallbackArtist)

        val albums = buildDownloadedAlbums(
            metas = metas,
            savedAlbums = listOf(
                OfflineAlbumMeta(
                    id = "alb1",
                    title = "Saved Album One",
                    trackIds = listOf("t1", "missing_track"),
                    savedAtMs = 50L,
                ),
                OfflineAlbumMeta(
                    id = "alb_empty",
                    title = "Empty Album",
                    trackIds = listOf("missing_1"),
                    savedAtMs = 999L,
                ),
            ),
        )
        assertEquals(listOf("alb2", "alb1"), albums.map { it.id })
        assertEquals(listOf("t1"), albums[1].trackIds)
        assertEquals(100L, albums[1].savedAtMs)
        assertEquals("Saved Album One", albums[1].title)
        assertEquals("Album Two", albums[0].title)
        assertEquals(2023, albums[0].year)

        val playlists = buildDownloadedPlaylists(
            metas = metas,
            savedPlaylists = listOf(
                OfflinePlaylistMeta(
                    target = "playlist:1:10",
                    title = "My Mix",
                    trackIds = listOf("t1", "missing"),
                    savedAtMs = 10L,
                ),
                OfflinePlaylistMeta(
                    target = "playlist:1:99",
                    title = "Empty Mix",
                    trackIds = listOf("missing"),
                    savedAtMs = 999L,
                ),
            ),
            likedTrackIds = setOf("t2"),
            likesTitle = "Мне нравится",
        )
        assertEquals(listOf("likes", "playlist:1:10"), playlists.map { it.target })
        assertTrue(playlists[0].isLikes)
        assertTrue(playlists[0].isCreatedByUser)
        assertEquals(listOf("t2"), playlists[0].trackIds)
        assertEquals(300L, playlists[0].savedAtMs)
        assertEquals(listOf("t1"), playlists[1].trackIds)
        assertEquals(100L, playlists[1].savedAtMs)

        val artists = buildDownloadedArtists(metas)
        assertEquals(3, artists.size)
        assertEquals("a1", artists[0].id)
        assertEquals(listOf("t1", "t2"), artists[0].trackIds)
        assertEquals(300_000L, artists[0].totalDurationMs)
        assertEquals("cover1", artists[0].fallbackCover)
        assertEquals(300L, artists[0].latestSavedAtMs)
        assertEquals("Solo Artist", artists[1].name)
        assertEquals("", artists[1].id)
        assertEquals(200L, artists[1].latestSavedAtMs)
        assertEquals("a2", artists[2].id)
    }

    @Test
    fun offlineStringsFormatTrackCountsAndDurationsInRuAndEn() {
        assertEquals("1 трек", RuStrings.tracksCountFormatted(1))
        assertEquals("1 642 трека", RuStrings.tracksCountFormatted(1642))
        assertEquals("1 559 треков", RuStrings.tracksCountFormatted(1559))
        assertEquals("11 треков", RuStrings.tracksCountFormatted(11))
        assertEquals("1 track", EnStrings.tracksCountFormatted(1))
        assertEquals("1,642 tracks", EnStrings.tracksCountFormatted(1642))

        assertEquals("1 минута", RuStrings.offlineDurationFormatted(60_000L))
        assertEquals("24 минуты", RuStrings.offlineDurationFormatted(24 * 60_000L))
        assertEquals("2 часа", RuStrings.offlineDurationFormatted(2 * 3_600_000L))
        assertEquals("63,5 часа", RuStrings.offlineDurationFormatted((63.5 * 3_600_000L).toLong()))

        assertEquals("1 min", EnStrings.offlineDurationFormatted(60_000L))
        assertEquals("24 min", EnStrings.offlineDurationFormatted(24 * 60_000L))
        assertEquals("2 hours", EnStrings.offlineDurationFormatted(2 * 3_600_000L))
        assertEquals("63.5 hours", EnStrings.offlineDurationFormatted((63.5 * 3_600_000L).toLong()))
    }

    @Test
    fun onboardingShowsOnlyOnFirstLoginAndPersistsCompletion() {
        var saved = PersistedSettings(onboardingCompleted = false)
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = saved
            override fun save(settings: PersistedSettings) {
                saved = settings
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi()
        try {
            val firstStore = AppStore(api = api, scope = scope, settingsStorage = storage)
            assertTrue(firstStore.state.value.showOnboarding)

            firstStore.completeOnboarding()
            assertFalse(firstStore.state.value.showOnboarding)
            assertTrue(saved.onboardingCompleted)
            firstStore.release()

            // Subsequent launch with the same persisted settings must NOT show onboarding again
            val secondStore = AppStore(api = api, scope = scope, settingsStorage = storage)
            assertFalse(secondStore.state.value.showOnboarding)
            secondStore.release()

            // Launching with forceShowOnboarding=true shows onboarding even when already completed
            OnboardingLaunchConfig.forceShowOnboarding = true
            try {
                val forcedStore = AppStore(api = api, scope = scope, settingsStorage = storage)
                assertTrue(forcedStore.state.value.showOnboarding)
                forcedStore.release()
            } finally {
                OnboardingLaunchConfig.forceShowOnboarding = false
            }
        } finally {
            api.close()
        }
    }

    @Test
    fun shortTextExtractsCleanTitleFromHtml502() {
        val html = """
            <html>
            <head><title>502 Bad Gateway</title></head>
            <body>
            <center><h1>502 Bad Gateway</h1></center>
            <hr><center>nginx/1.28.3</center>
            </body>
            </html>
        """.trimIndent()
        assertEquals("502 Bad Gateway", YaMusicApi.shortText(html))
    }

    @Test
    fun proxiedRequestRetriesOn502AndFallsBackToDirectIfProxyKeepsFailing() = runBlocking {
        // 1. Proxy returns 502 once, then 200 on retry
        var proxyHits = 0
        val retryClient = HttpClient(MockEngine { request ->
            proxyHits++
            if (proxyHits == 1) {
                respond(
                    content = "<html><head><title>502 Bad Gateway</title></head><body>502</body></html>",
                    status = HttpStatusCode.BadGateway,
                    headers = headersOf(HttpHeaders.ContentType, "text/html"),
                )
            } else {
                respond(
                    content = """{"result":{"ok":true}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        })
        val retryApi = YaMusicApi(client = retryClient, apiProxyUrl = "https://proxy.example.com")
        val (retryStatus, _) = retryApi.executeText(HttpMethod.Get, "/concerts/feed")
        assertEquals(HttpStatusCode.OK, retryStatus)
        assertEquals(2, proxyHits)
        retryApi.close()

        // 2. Proxy always returns 502 -> falls back to direct api.music.yandex.net
        var directCalled = false
        val fallbackClient = HttpClient(MockEngine { request ->
            if (request.url.host == "proxy.example.com") {
                respond(
                    content = "<html><head><title>502 Bad Gateway</title></head></html>",
                    status = HttpStatusCode.BadGateway,
                    headers = headersOf(HttpHeaders.ContentType, "text/html"),
                )
            } else {
                directCalled = true
                respond(
                    content = """{"result":{"concerts":[]}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        })
        val fallbackApi = YaMusicApi(client = fallbackClient, apiProxyUrl = "https://proxy.example.com")
        val (fbStatus, _) = fallbackApi.executeText(HttpMethod.Get, "/concerts/feed")
        assertEquals(HttpStatusCode.OK, fbStatus)
        assertTrue(directCalled)
        fallbackApi.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun downloadSpeedLimiterPacesLimitedTrafficAndSkipsUnlimited() = runTest {
        val limiter = DownloadSpeedLimiter(nowMs = { currentTime })

        // Unlimited (<= 0) returns immediately without advancing virtual time
        limiter.throttle(64 * 1024) { 0 }
        assertEquals(0L, currentTime)
        limiter.throttle(64 * 1024) { -50 }
        assertEquals(0L, currentTime)

        // At 100 KB/s, 50 KB takes 500ms.
        // 1st chunk schedules [0..500) -> no wait.
        limiter.throttle(50 * 1024) { 100 }
        assertEquals(0L, currentTime)

        // 2nd chunk schedules [500..1000) -> waits 500ms.
        limiter.throttle(50 * 1024) { 100 }
        assertEquals(500L, currentTime)

        // 3rd chunk (100 KB = 1000ms) schedules [1000..2000) -> waits 500ms.
        limiter.throttle(100 * 1024) { 100 }
        assertEquals(1000L, currentTime)

        // After reset(), pacing starts fresh from current time without waiting for 2000ms.
        limiter.reset()
        limiter.throttle(50 * 1024) { 100 }
        assertEquals(1000L, currentTime)
    }

    @Test
    fun persistedSettingsRoundTripsDownloadSpeedLimitKbps() {
        val encoded = PersistedSettings.encode(PersistedSettings(downloadSpeedLimitKbps = 512))
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        assertEquals(512, decoded.downloadSpeedLimitKbps)

        val negativeDecoded = PersistedSettings.decodeOrDefault("""{"downloadSpeedLimitKbps":-10}""")
        assertEquals(0, negativeDecoded.downloadSpeedLimitKbps)
    }

    @Test
    fun formatDownloadSpeedLimitFormatsRuAndEnStrings() {
        assertEquals("Без ограничений", RuStrings.formatDownloadSpeedLimit(0))
        assertEquals("Без ограничений", RuStrings.formatDownloadSpeedLimit(-10))
        assertEquals("512 КБ/с", RuStrings.formatDownloadSpeedLimit(512))
        assertEquals("1 МБ/с", RuStrings.formatDownloadSpeedLimit(1024))
        assertEquals("1536 КБ/с", RuStrings.formatDownloadSpeedLimit(1536))
        assertEquals("2 МБ/с", RuStrings.formatDownloadSpeedLimit(2048))

        assertEquals("Unlimited", EnStrings.formatDownloadSpeedLimit(0))
        assertEquals("Unlimited", EnStrings.formatDownloadSpeedLimit(-1))
        assertEquals("512 KB/s", EnStrings.formatDownloadSpeedLimit(512))
        assertEquals("1 MB/s", EnStrings.formatDownloadSpeedLimit(1024))
        assertEquals("1536 KB/s", EnStrings.formatDownloadSpeedLimit(1536))
        assertEquals("2 MB/s", EnStrings.formatDownloadSpeedLimit(2048))
    }

    @Test
    fun persistedSettingsRoundTripsAndClampsMaxParallelDownloads() {
        val encoded = PersistedSettings.encode(PersistedSettings(maxParallelDownloads = 3))
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        assertEquals(3, decoded.maxParallelDownloads)

        val migratedZero = PersistedSettings.decodeOrDefault("""{"maxParallelDownloads":0}""")
        assertEquals(2, migratedZero.maxParallelDownloads)

        val negative = PersistedSettings.decodeOrDefault("""{"maxParallelDownloads":-4}""")
        assertEquals(2, negative.maxParallelDownloads)

        val tooHigh = PersistedSettings.decodeOrDefault("""{"maxParallelDownloads":42}""")
        assertEquals(4, tooHigh.maxParallelDownloads)
    }

    @Test
    fun formatParallelDownloadsFormatsRuAndEnStrings() {
        assertEquals("Без ограничений", RuStrings.formatParallelDownloads(0))
        assertEquals("Без ограничений", RuStrings.formatParallelDownloads(-1))
        assertEquals("1", RuStrings.formatParallelDownloads(1))
        assertEquals("9", RuStrings.formatParallelDownloads(9))

        assertEquals("Unlimited", EnStrings.formatParallelDownloads(0))
        assertEquals("Unlimited", EnStrings.formatParallelDownloads(-2))
        assertEquals("2", EnStrings.formatParallelDownloads(2))
        assertEquals("7", EnStrings.formatParallelDownloads(7))
    }

    @Test
    fun fetchBytesStreamingReportsChunksAndAssemblesPayload() = runBlocking {
        val payload = ByteArray(40 * 1024) { (it % 251).toByte() }
        val mockClient = HttpClient(MockEngine {
            respond(
                content = payload,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()),
            )
        })
        val api = YaMusicApi(client = mockClient)
        try {
            val reportedTotals = mutableListOf<Long>()
            var reportedLength = -1L
            val bytes = api.fetchBytesStreaming("https://cdn.example.com/track.mp3") { chunkBytes, totalRead, contentLength ->
                assertTrue(chunkBytes > 0)
                reportedTotals += totalRead
                reportedLength = contentLength
            }.getOrThrow()

            assertTrue(bytes.contentEquals(payload))
            assertEquals(payload.size.toLong(), reportedLength)
            assertEquals(payload.size.toLong(), reportedTotals.last())
        } finally {
            api.close()
        }
    }
}
