package com.yawave.app.ui.screens

import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppRouter
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.ArtistFamiliarUiState
import com.yawave.app.ui.state.ArtistPageUiState
import com.yawave.app.ui.state.ListPageUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MobileAdaptationTest {

    @Test
    fun appRouterPreviousRouteTracksHistoryAcrossNavigateBackForwardAndReset() {
        val router = AppRouter(AppRoute.Wave)
        assertNull(router.previousRoute)

        router.navigate(AppRoute.Collection)
        assertEquals(AppRoute.Wave, router.previousRoute)

        router.navigate(AppRoute.Artist("42"))
        assertEquals(AppRoute.Collection, router.previousRoute)

        router.back()
        assertEquals(AppRoute.Collection, router.current)
        assertEquals(AppRoute.Wave, router.previousRoute)

        router.forward()
        assertEquals(AppRoute.Artist("42"), router.current)
        assertEquals(AppRoute.Collection, router.previousRoute)

        router.back()
        router.back()
        assertEquals(AppRoute.Wave, router.current)
        assertNull(router.previousRoute)

        router.navigate(AppRoute.Settings)
        assertEquals(AppRoute.Wave, router.previousRoute)
        router.reset(AppRoute.Search)
        assertEquals(AppRoute.Search, router.current)
        assertNull(router.previousRoute)
    }

    @Test
    fun sortArtistTracksHandlesRatingTitleAndAlbumWithDiskAndPositionTieBreakers() {
        val t1 = Track(id = "1", title = "Zeta", albumTitle = "Beta", disk = 1, position = 2)
        val t2 = Track(id = "2", title = "alpha", albumTitle = "Beta", disk = 1, position = 1)
        val t3 = Track(id = "3", title = "Middle", albumTitle = "Alpha", disk = 2, position = 1)
        val t4 = Track(id = "4", title = "Intro", albumTitle = "Alpha", disk = 1, position = 3)
        val t5 = Track(id = "5", title = "Bonus", albumTitle = "Beta", disk = null, position = null)
        val tracks = listOf(t1, t2, t3, t4, t5)

        // Rating preserves original order
        assertEquals(listOf("1", "2", "3", "4", "5"), sortArtistTracks(tracks, ArtistTracksSort.Rating).map { it.id })

        // Title sorts case-insensitively
        assertEquals(listOf("2", "5", "4", "3", "1"), sortArtistTracks(tracks, ArtistTracksSort.Title).map { it.id })

        // Album sorts by albumTitle -> disk (null last) -> position (null last) -> title
        assertEquals(listOf("4", "3", "2", "1", "5"), sortArtistTracks(tracks, ArtistTracksSort.Album).map { it.id })
    }

    @Test
    fun stateForRouteReturnsCachedSnapshotsForListPageArtistAndArtistFamiliar() {
        val cachedLikes = ListPageUiState(target = "likes", title = "Cached Likes")
        val currentList = ListPageUiState(target = "album:99", title = "Current Album")

        val cachedArtist = ArtistPageUiState(id = "10", data = ArtistFull(id = "10", name = "Cached Artist"))
        val currentArtist = ArtistPageUiState(id = "20", data = ArtistFull(id = "20", name = "Current Artist"))

        val cachedFamiliar = ArtistFamiliarUiState(artistId = "10", artistName = "Cached Artist")
        val currentFamiliar = ArtistFamiliarUiState(artistId = "20", artistName = "Current Artist")

        val state = AppUiState(
            route = AppRoute.Artist("20"),
            listPage = currentList,
            artistPage = currentArtist,
            artistFamiliar = currentFamiliar,
            cachedListPages = mapOf("likes" to cachedLikes),
            cachedArtistPages = mapOf("10" to cachedArtist),
            cachedArtistFamiliar = mapOf("10" to cachedFamiliar),
        )

        val listSnapshot = state.stateForRoute(AppRoute.ListPage("likes", "Likes"))
        assertEquals(AppRoute.ListPage("likes", "Likes"), listSnapshot.route)
        assertEquals(cachedLikes, listSnapshot.listPage)

        val uncachedListSnapshot = state.stateForRoute(AppRoute.ListPage("album:99", "Current Album"))
        assertEquals(currentList, uncachedListSnapshot.listPage)

        val artistSnapshot = state.stateForRoute(AppRoute.Artist("10"))
        assertEquals(AppRoute.Artist("10"), artistSnapshot.route)
        assertEquals(cachedArtist, artistSnapshot.artistPage)

        val familiarSnapshot = state.stateForRoute(AppRoute.ArtistFamiliar("10", "Cached Artist"))
        assertEquals(AppRoute.ArtistFamiliar("10", "Cached Artist"), familiarSnapshot.route)
        assertEquals(cachedFamiliar, familiarSnapshot.artistFamiliar)
    }
}
