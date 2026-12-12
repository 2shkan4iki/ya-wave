package com.yawave.app.ui.state

import com.yawave.app.network.LandingParser
import com.yawave.app.network.OfflineIndexCodec
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
