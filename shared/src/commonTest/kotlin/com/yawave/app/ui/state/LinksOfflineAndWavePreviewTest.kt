package com.yawave.app.ui.state

import com.yawave.app.network.LandingParser
import com.yawave.app.network.OfflineIndexCodec
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
            AppRoute.ListPage("offline", "Скачанные треки"),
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
}
