package com.yawave.app.ui.state

import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineArtistMeta
import com.yawave.app.network.OfflineArtistSummary
import com.yawave.app.network.OfflineCollectionsStore
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.HistoryDay
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import com.yawave.app.ui.screens.OfflineTrackFilter
import com.yawave.app.ui.screens.filterOfflineMetas
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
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
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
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

    @Test
    fun downloadArtistPersistsMetadataAlbumsTracksReconstructsOfflineAndRemovesCleanly() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val suffix = UUID.randomUUID().toString()
        val uidNum = 777_421L
        val uid = uidNum.toString()
        val artistId = "artist-offline-$suffix"
        val studioAlbumId = "studio-alb-$suffix"
        val compAlbumId = "comp-alb-$suffix"
        val popTrackId = "pop-track-$suffix"
        val studioTrackId = "studio-track-$suffix"
        val compTrackId = "comp-track-$suffix"
        val allTrackIds = listOf(popTrackId, studioTrackId, compTrackId)
        val audioPayload = byteArrayOf(
            0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x0A,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        )
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                val url = req.url.toString()
                when {
                    path.endsWith("/artists/$artistId/tracks") -> respond(
                        """{"tracks":[{"id":"$popTrackId","title":"Popular Hit","artists":[{"id":"$artistId","name":"Test Artist"}],"albums":[{"id":"$studioAlbumId","title":"Studio LP"}]}],"pager":{"total":1}}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.endsWith("/albums/$studioAlbumId/with-tracks") -> respond(
                        """{"result":{"id":"$studioAlbumId","title":"Studio LP","year":2024,"artists":[{"id":"$artistId","name":"Test Artist"}],"volumes":[[{"id":"$studioTrackId","title":"Studio Track","artists":[{"id":"$artistId","name":"Test Artist"}],"albums":[{"id":"$studioAlbumId","title":"Studio LP"}]}]]}}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.endsWith("/albums/$compAlbumId/with-tracks") -> respond(
                        """{"result":{"id":"$compAlbumId","title":"Best Of","year":2025,"artists":[{"id":"$artistId","name":"Test Artist"}],"volumes":[[{"id":"$compTrackId","title":"Comp Track","artists":[{"id":"$artistId","name":"Test Artist"}],"albums":[{"id":"$compAlbumId","title":"Best Of"}]}]]}}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    path.endsWith("/get-file-info") -> {
                        val trackId = req.url.parameters["trackId"].orEmpty()
                        respond(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"mp3","url":"https://cdn.example/$trackId.mp3"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    url.startsWith("https://cdn.example/") && url.endsWith(".mp3") -> respond(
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
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {})).apply { quality = 0 }
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            store.setQuality(0)
            val artistFull = ArtistFull(
                id = artistId,
                name = "Test Artist",
                listeners = 123456L,
                description = "Artist bio",
                popular = listOf(
                    Track(id = popTrackId, title = "Popular Hit", artists = "Test Artist"),
                ),
                studio = listOf(
                    Card(title = "Studio LP", year = "2024", target = "album:$studioAlbumId"),
                ),
                compilations = listOf(
                    Card(title = "Best Of", year = "2025", target = "album:$compAlbumId"),
                ),
            )

            store.downloadArtist(artistFull)
            runCurrent()

            assertFalse(artistId in store.state.value.downloadingArtistIds)
            val savedCollections = OfflineCollectionsStore.load(uid)
            val savedArtistMeta = assertNotNull(savedCollections.artists.firstOrNull { it.id == artistId })
            assertEquals("Test Artist", savedArtistMeta.name)
            assertEquals("123456", savedArtistMeta.listeners)
            assertEquals("Artist bio", savedArtistMeta.description)
            assertEquals(listOf(popTrackId), savedArtistMeta.popularTrackIds)
            assertEquals(allTrackIds, savedArtistMeta.trackIds)
            assertEquals(listOf(studioAlbumId), savedArtistMeta.studioAlbumIds)
            assertEquals(listOf(compAlbumId), savedArtistMeta.compilationAlbumIds)
            assertTrue(savedCollections.albums.any { it.id == studioAlbumId })
            assertTrue(savedCollections.albums.any { it.id == compAlbumId })
            allTrackIds.forEach { tId ->
                assertTrue(OfflineMusicStore.isDownloaded(tId, uid), "Expected track $tId to be downloaded")
            }

            val summary = assertNotNull(store.state.value.downloadedArtists.firstOrNull { it.id == artistId })
            assertTrue(summary.isExplicitlySaved)
            assertEquals(2, summary.albumCount)
            assertEquals(allTrackIds.toSet(), summary.trackIds.toSet())

            // Offline Artist page reconstruction
            store.setOfflineMode(true)
            store.loadArtist(artistId)
            runCurrent()
            val offlineArtist = assertNotNull(store.state.value.artistPage.data)
            assertFalse(store.state.value.artistPage.loading)
            assertEquals("Test Artist", offlineArtist.name)
            assertEquals(123456L, offlineArtist.listeners)
            assertEquals("Artist bio", offlineArtist.description)
            assertEquals(listOf(popTrackId), offlineArtist.popular.map { it.id })
            assertEquals(listOf("album:$studioAlbumId"), offlineArtist.studio.map { it.target })
            assertEquals(listOf("album:$compAlbumId"), offlineArtist.compilations.map { it.target })

            // Offline artist-tracks:<id> list page
            store.loadListPage("artist-tracks:$artistId", "Test Artist")
            runCurrent()
            assertFalse(store.state.value.listPage.loading)
            assertEquals(allTrackIds, store.state.value.listPage.tracks.map { it.id })

            // Remove downloaded artist
            store.removeDownloadedArtist(artistId)
            runCurrent()
            assertTrue(OfflineCollectionsStore.load(uid).artists.none { it.id == artistId })
            assertTrue(store.state.value.downloadedArtistMetas.none { it.id == artistId })
            allTrackIds.forEach { tId ->
                assertFalse(OfflineMusicStore.isDownloaded(tId, uid), "Expected track $tId to be removed")
            }
        } finally {
            store.release()
            runCurrent()
            allTrackIds.forEach { OfflineMusicStore.removeTrack(it, uid) }
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }

    @Test
    fun cancelArtistDownloadAbortsPreparingJobCleanly() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val suffix = UUID.randomUUID().toString()
        val artistId = "artist-cancel-$suffix"
        val gate = CompletableDeferred<Unit>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                gate.await()
                respond("""{"tracks":[]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            val artistFull = ArtistFull(id = artistId, name = "Cancel Artist")
            store.downloadArtist(artistFull)
            runCurrent()
            assertTrue(artistId in store.state.value.downloadingArtistIds)

            store.cancelArtistDownload(artistId)
            runCurrent()
            assertFalse(artistId in store.state.value.downloadingArtistIds)
            assertTrue(store.state.value.downloadedArtistMetas.none { it.id == artistId })
        } finally {
            gate.complete(Unit)
            store.release()
            runCurrent()
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }

    @Test
    fun downloadArtistPreservesExistingMetadataOfflineAndOnApiFailure() = runTest {
        val originalCollections = OfflineCollectionsStore.load()
        val suffix = UUID.randomUUID().toString()
        val uidNum = 888_888L
        val uid = uidNum.toString()
        val artistId = "artist-preserve-$suffix"
        val popTrackId = "pop-preserve-$suffix"
        val albumTrackId = "alb-preserve-$suffix"
        val studioAlbumId = "studio-preserve-$suffix"
        val compAlbumId = "comp-preserve-$suffix"
        val existingMeta = OfflineArtistMeta(
            id = artistId,
            name = "Preserved Artist",
            cover = "https://example.test/artist.jpg",
            listeners = "999",
            description = "Saved bio",
            popularTrackIds = listOf(popTrackId),
            trackIds = listOf(popTrackId, albumTrackId),
            studioAlbumIds = listOf(studioAlbumId),
            compilationAlbumIds = listOf(compAlbumId),
            savedAtMs = 100L,
            accountUid = uid,
        )
        var requestedWhileOffline = 0
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                if (path.endsWith("/artists/$artistId/tracks") || path.contains("/albums/")) {
                    requestedWhileOffline++
                    respond("error", HttpStatusCode.ServiceUnavailable)
                } else {
                    respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val api = YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            initialAccount = AccountStatusResult(account = AccountInfo(uid = uidNum)),
            offlineWaveStorage = InMemoryOfflineWaveStore(),
            offlineReactionStorage = InMemoryOfflineReactionStorage(),
        )
        try {
            OfflineCollectionsStore.upsertArtist(existingMeta, uid)
            store.refreshOfflineDownloads()

            // Offline: must return early without API calls and without clobbering existing metadata
            store.setOfflineMode(true)
            val partialOfflineArtist = ArtistFull(
                id = artistId,
                name = "Preserved Artist",
                popular = listOf(Track(id = popTrackId, title = "Pop", artists = "Preserved Artist")),
            )
            store.downloadArtist(partialOfflineArtist)
            runCurrent()
            assertEquals(0, requestedWhileOffline)
            assertEquals(store.strings.offlineSavedToast, store.state.value.toast)
            val afterOffline = assertNotNull(OfflineCollectionsStore.load(uid).artists.firstOrNull { it.id == artistId })
            assertEquals(existingMeta.trackIds, afterOffline.trackIds)
            assertEquals(existingMeta.studioAlbumIds, afterOffline.studioAlbumIds)
            assertEquals(existingMeta.compilationAlbumIds, afterOffline.compilationAlbumIds)

            // Online with API failure: must merge and preserve existing tracks, albums, listeners, description, cover
            store.setOfflineMode(false)
            store.downloadArtist(partialOfflineArtist)
            runCurrent()
            assertTrue(requestedWhileOffline > 0)
            val afterFailure = assertNotNull(OfflineCollectionsStore.load(uid).artists.firstOrNull { it.id == artistId })
            assertEquals(setOf(popTrackId, albumTrackId), afterFailure.trackIds.toSet())
            assertEquals(listOf(popTrackId), afterFailure.popularTrackIds)
            assertEquals(listOf(studioAlbumId), afterFailure.studioAlbumIds)
            assertEquals(listOf(compAlbumId), afterFailure.compilationAlbumIds)
            assertEquals("999", afterFailure.listeners)
            assertEquals("Saved bio", afterFailure.description)
            assertEquals("https://example.test/artist.jpg", afterFailure.cover)
        } finally {
            store.release()
            runCurrent()
            OfflineCollectionsStore.save(originalCollections)
            api.close()
        }
    }
}
