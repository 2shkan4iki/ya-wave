package com.yawave.app.ui.state

import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineArtistSummary
import com.yawave.app.network.OfflineCollectionsStore
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.screens.OfflineTrackFilter
import com.yawave.app.ui.screens.filterOfflineMetas
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.HistoryDay
import com.yawave.app.network.model.Skeleton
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflinePagesTest {
    private class MemorySettings(var settings: PersistedSettings) : AppSettingsStorage {
        override fun load(): PersistedSettings = settings
        override fun save(settings: PersistedSettings) { this.settings = settings }
    }

    @Test
    fun offlineModeIsRestoredInUiAndPreservedWhenSettingsAreSaved() = runTest {
        val settings = MemorySettings(PersistedSettings(offlineMode = true))
        val api = YaMusicApi(HttpClient(MockEngine.create { addHandler { respond("{}", HttpStatusCode.OK) } }))
        val store = AppStore(api, backgroundScope, settingsStorage = settings)

        try {
            assertTrue(store.state.value.offlineMode)
            assertTrue(api.offlineMode)

            store.setOfflineMode(false)
            assertFalse(store.state.value.offlineMode)
            assertFalse(settings.settings.offlineMode)

            store.setOfflineMode(true)
            assertTrue(settings.settings.offlineMode)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun offlineModeOpensSavedLikesPlaylistsAndAlbumsWithoutWaitingForNetwork() = runTest {
        val suffix = UUID.randomUUID().toString()
        val albumId = "offline-album-$suffix"
        val likesTarget = "likes"
        val playlistTarget = "playlist:offline-user-$suffix:1"
        val albumTrack = Track(
            id = "offline-album-track-$suffix",
            albumId = albumId,
            title = "Saved album track",
            artists = "Artist",
            albumTitle = "Saved album",
        )
        val likesTrack = Track(id = "offline-likes-track-$suffix", title = "Saved like", artists = "Artist")
        val playlistTrack = Track(id = "offline-playlist-track-$suffix", title = "Saved playlist track", artists = "Artist")
        val tracks = listOf(albumTrack, likesTrack, playlistTrack)
        val requestedPaths = mutableListOf<String>()
        val engine = MockEngine.create {
            addHandler { request ->
                requestedPaths += request.url.encodedPath
                respond("unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api, backgroundScope)
        val previousCollections = OfflineCollectionsStore.load()

        try {
            tracks.forEach { track ->
                OfflineMusicStore.saveTrack(
                    OfflineTrackMeta.fromTrack(track, "${track.id}.mp3", "MP3", 3L, 1L).copy(fileName = "${track.id}.mp3"),
                    byteArrayOf(0x49, 0x44, 0x33),
                ).getOrThrow()
            }
            OfflineCollectionsStore.save(
                previousCollections.copy(
                    playlists = previousCollections.playlists + listOf(
                        OfflinePlaylistMeta(
                            target = likesTarget,
                            title = "Saved likes",
                            isLikes = true,
                            trackIds = listOf(likesTrack.id),
                        ),
                        OfflinePlaylistMeta(
                            target = playlistTarget,
                            title = "Saved playlist",
                            uid = "offline-user-$suffix",
                            kind = "1",
                            trackIds = listOf(playlistTrack.id),
                        ),
                    ),
                    albums = previousCollections.albums + OfflineAlbumMeta(
                        id = albumId,
                        title = "Saved album",
                        trackIds = listOf(albumTrack.id),
                    ),
                ),
            )
            store.setOfflineMode(true)
            store.refreshOfflineDownloads()

            for ((target, expectedTrack) in listOf(
                "likes" to likesTrack,
                playlistTarget to playlistTrack,
                "album:$albumId" to albumTrack,
            )) {
                store.loadListPage(target, "Saved page")
                runCurrent()
                assertEquals(target, store.state.value.listPage.target)
                assertEquals(listOf(expectedTrack.id), store.state.value.listPage.tracks.map { it.id })
                assertFalse(store.state.value.listPage.loading)
            }

            assertEquals(emptyList(), requestedPaths)
        } finally {
            store.release()
            api.close()
            tracks.forEach { OfflineMusicStore.removeTrack(it.id) }
            val currentCollections = OfflineCollectionsStore.load()
            OfflineCollectionsStore.save(
                currentCollections.copy(
                    playlists = currentCollections.playlists.filterNot { it.target == playlistTarget || it.target == likesTarget } +
                        previousCollections.playlists.filter { it.target == likesTarget },
                    albums = currentCollections.albums.filterNot { it.id == albumId } +
                        previousCollections.albums.filter { it.id == albumId },
                ),
            )
        }
    }

    @Test
    fun offlineModeShowsCachedPagesAndFinishesTheirLoadingWithoutNetwork() = runTest {
        val requestedPaths = mutableListOf<String>()
        val api = YaMusicApi(
            HttpClient(
                MockEngine.create {
                    addHandler { request ->
                        requestedPaths += request.url.encodedPath
                        respond("unavailable", HttpStatusCode.ServiceUnavailable)
                    }
                },
            ),
        )
        val store = AppStore(api, backgroundScope)
        val artistId = "cached-artist"
        val track = Track(id = "cached-track", title = "Cached track", artists = "Cached artist")
        val artistPage = ArtistPageUiState(
            id = artistId,
            data = ArtistFull(id = artistId, name = "Cached artist"),
            loading = true,
        )
        val familiarPage = ArtistFamiliarUiState(
            artistId = artistId,
            artistName = "Cached artist",
            loading = true,
            collectionTracks = listOf(track),
        )
        val section = CollectionSectionUiState(
            block = "albums",
            title = "Albums",
            tabs = listOf("Saved" to listOf(Card(title = "Saved album"))),
            loading = true,
        )
        val historyDay = HistoryDay(
            date = "2026-12-12",
            groups = listOf(
                com.yawave.app.network.model.HistoryGroup(
                    title = "Recent",
                    tracks = listOf(track),
                ),
            ),
        )
        val downloadedArtistId = "downloaded-artist"
        val downloadedTrack = track.copy(id = "downloaded-artist-track")

        try {
            store._state.update { st ->
                st.copy(
                    offlineMode = true,
                    uid = "cached-user",
                    downloadedTracks = listOf(downloadedTrack),
                    downloadedArtists = listOf(
                        OfflineArtistSummary(
                            id = downloadedArtistId,
                            name = "Downloaded artist",
                            fallbackCover = "",
                            trackIds = listOf(downloadedTrack.id),
                            totalDurationMs = 0L,
                            latestSavedAtMs = 1L,
                        ),
                    ),
                    cachedArtistPages = mapOf(artistId to artistPage),
                    cachedArtistFamiliar = mapOf(artistId to familiarPage),
                    myArtists = MyArtistsUiState(artists = listOf(Artist(id = artistId, name = "Cached artist")), loading = true),
                    landings = mapOf("cached-landing" to LandingPageUiState(
                        skeletonId = "cached-landing",
                        skeleton = Skeleton(title = "Cached landing"),
                        loading = true,
                    )),
                    cachedCollectionSections = mapOf("albums" to section),
                    collectionSection = section,
                    chart = ChartUiState(tracks = listOf(ChartTrack(track = track, position = 1, progress = "1")), loading = true),
                    history = HistoryUiState(days = listOf(historyDay), loading = true),
                )
            }

            store.loadArtist(artistId)
            store.loadArtistFamiliar(artistId)
            assertFalse(store.state.value.artistPage.loading)
            assertEquals("Cached artist", store.state.value.artistPage.data?.name)
            assertFalse(store.state.value.artistFamiliar.loading)
            assertEquals(emptyList(), store.state.value.artistFamiliar.collectionTracks)

            store.loadArtist(downloadedArtistId)
            store.loadArtistFamiliar(downloadedArtistId)
            store.loadMyArtists()
            store.loadLanding("cached-landing")
            store.loadCollectionSection("albums", "Albums")
            store.loadChart()
            store.loadHistory()
            runCurrent()

            val state = store.state.value
            assertFalse(state.artistPage.loading)
            assertEquals("Downloaded artist", state.artistPage.data?.name)
            assertEquals(listOf(downloadedTrack.id), state.artistPage.data?.popular?.map { it.id })
            assertFalse(state.artistFamiliar.loading)
            assertEquals(listOf(downloadedTrack.id), state.artistFamiliar.collectionTracks.map { it.id })
            assertFalse(state.myArtists.loading)
            assertEquals(listOf(downloadedArtistId), state.myArtists.artists.map { it.id })
            assertFalse(state.landings.getValue("cached-landing").loading)
            assertEquals("Cached landing", state.landings.getValue("cached-landing").skeleton?.title)
            assertFalse(state.collectionSection.loading)
            assertEquals("Saved album", state.collectionSection.tabs.single().second.single().title)
            assertFalse(state.chart.loading)
            assertEquals(emptyList(), state.chart.tracks)
            assertFalse(state.history.loading)
            assertEquals(emptyList(), state.history.days.single().groups.single().tracks)
            assertTrue(requestedPaths.isEmpty())
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun offlineListPageFiltersCachedTracksToDownloadedFiles() = runTest {
        val available = Track(id = "saved-" + UUID.randomUUID(), title = "Available", artists = "Artist")
        val unavailable = Track(id = "removed-" + UUID.randomUUID(), title = "Unavailable", artists = "Artist")
        val target = "artist-tracks:cached-artist"
        val api = YaMusicApi(HttpClient(MockEngine.create { addHandler { respond("{}", HttpStatusCode.OK) } }))
        val store = AppStore(api, backgroundScope)

        try {
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta.fromTrack(available, available.id + ".mp3", "MP3", 3L, 1L),
                byteArrayOf(0x49, 0x44, 0x33),
            ).getOrThrow()
            store._state.update { st ->
                st.copy(
                    offlineMode = true,
                    cachedListPages = mapOf(
                        target to ListPageUiState(target = target, title = "Artist tracks", tracks = listOf(available, unavailable)),
                    ),
                )
            }

            store.loadListPage(target, "Artist tracks")
            runCurrent()

            assertEquals(listOf(available.id), store.state.value.listPage.tracks.map { it.id })
            assertFalse(store.state.value.listPage.loading)
            assertEquals(listOf(available.id), store.state.value.cachedListPages.getValue(target).tracks.map { it.id })
        } finally {
            store.release()
            api.close()
            OfflineMusicStore.removeTrack(available.id)
        }
    }

    @Test
    fun offlineFilterSeparatesLikedAutoDownloadsIntoMineAndKeepsNonLikedInAuto() {
        val manual = OfflineTrackMeta(
            id = "manual-1",
            title = "Manual",
            owners = setOf(OfflineTrackOwner.Manual),
        )
        val autoLiked = OfflineTrackMeta(
            id = "auto-liked-1",
            title = "Auto Liked",
            isAutoDownloaded = true,
            owners = setOf(OfflineTrackOwner.AutoLikes),
        )
        val autoWaveLiked = OfflineTrackMeta(
            id = "auto-wave-liked-1",
            title = "Auto Wave Liked",
            isAutoDownloaded = true,
            owners = setOf(OfflineTrackOwner.AutoWave),
        )
        val autoOnly = OfflineTrackMeta(
            id = "auto-only-1",
            title = "Auto Non-Liked",
            isAutoDownloaded = true,
            owners = setOf(OfflineTrackOwner.AutoWave),
        )
        val metas = listOf(manual, autoLiked, autoWaveLiked, autoOnly)
        val likedIds = setOf(autoLiked.id, autoWaveLiked.id)

        assertEquals(
            listOf(manual.id, autoLiked.id, autoWaveLiked.id),
            filterOfflineMetas(metas, OfflineTrackFilter.Mine, likedIds).map { it.id },
        )
        assertEquals(
            listOf(autoOnly.id),
            filterOfflineMetas(metas, OfflineTrackFilter.Auto, likedIds).map { it.id },
        )
        assertEquals(
            listOf(manual.id, autoLiked.id, autoWaveLiked.id, autoOnly.id),
            filterOfflineMetas(metas, OfflineTrackFilter.All, likedIds).map { it.id },
        )
    }
}
