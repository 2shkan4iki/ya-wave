package com.yawave.app.ui.screens

import androidx.compose.ui.unit.dp
import com.yawave.app.network.Fmt
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.LrclibApi
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.artistFull
import com.yawave.app.network.collection
import com.yawave.app.network.collectionLikes
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.chunkIntoMobileColumns
import com.yawave.app.ui.components.extractQuickArtistFilters
import com.yawave.app.ui.components.matchesQuickArtistFilter
import com.yawave.app.ui.components.shouldDismissBottomSheetDrag
import com.yawave.app.ui.shell.MobileTopBarController
import com.yawave.app.ui.shell.MobileTopBarSearchConfig
import com.yawave.app.ui.shell.SleepTimerSheetAction
import com.yawave.app.ui.shell.buildPlatformMediaMetadata
import com.yawave.app.ui.shell.computeSplashStageSize
import com.yawave.app.ui.shell.formatSleepTimerCountdown
import com.yawave.app.ui.shell.formatSpacedNumber
import com.yawave.app.ui.shell.isHorizontalRightSwipe
import com.yawave.app.ui.shell.isMobileTopLevelRoute
import com.yawave.app.ui.shell.isSwipeBackEdgeHit
import com.yawave.app.ui.shell.resolveSleepTimerButtonAction
import com.yawave.app.ui.shell.shouldTriggerSwipeBack
import com.yawave.app.ui.shell.sleepTimerMinutesFromAngle
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppRouter
import com.yawave.app.ui.state.PlayerUiState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MobileLayoutLogicTest {

    // --- MobileHorizontalWaveArcWheel math ---

    @Test
    fun mobileWaveCyclicIndexWrapsPositiveAndNegativeOrdinals() {
        assertEquals(0, mobileWaveCyclicIndex(0, 5))
        assertEquals(4, mobileWaveCyclicIndex(-1, 5))
        assertEquals(0, mobileWaveCyclicIndex(-5, 5))
        assertEquals(3, mobileWaveCyclicIndex(-7, 5))
        assertEquals(2, mobileWaveCyclicIndex(7, 5))
        assertEquals(0, mobileWaveCyclicIndex(10, 0))
        assertEquals(0, mobileWaveCyclicIndex(-3, 0))
    }

    @Test
    fun mobileWaveArcIsSymmetricWithApexAtCenter() {
        val apex = mobileWaveArcYDp(0f)
        assertEquals(8f, apex, 0.001f)

        val offsets = listOf(0.5f, 1.0f, 1.5f, 2.2f, 3.0f)
        var prev = apex
        for (p in offsets) {
            val pos = mobileWaveArcYDp(p)
            val neg = mobileWaveArcYDp(-p)
            assertEquals(pos, neg, 0.001f, "Arc must be symmetric for p=$p")
            assertTrue(pos >= prev, "Arc should curve downward away from center (p=$p, prev=$prev, pos=$pos)")
            prev = pos
        }
    }

    @Test
    fun mobileWaveSlotAlphaFadesAtEdgesAndCenterIsOpaque() {
        assertEquals(1f, mobileWaveSlotAlpha(xcPx = 200f, areaWPx = 400f, p = 0f), 0.001f)
        assertEquals(0f, mobileWaveSlotAlpha(xcPx = 0f, areaWPx = 400f, p = 0f), 0.001f)
        assertEquals(0f, mobileWaveSlotAlpha(xcPx = 400f, areaWPx = 400f, p = 0f), 0.001f)
        assertEquals(0f, mobileWaveSlotAlpha(xcPx = 100f, areaWPx = 0f, p = 0f), 0.001f)

        val nearLeft = mobileWaveSlotAlpha(xcPx = 24f, areaWPx = 400f, p = 0f)
        assertTrue(nearLeft in 0.45f..0.55f, "Expected ~0.5 edge fade at 6% width, got $nearLeft")

        val farCenter = mobileWaveSlotAlpha(xcPx = 200f, areaWPx = 400f, p = 3.5f)
        assertTrue(farCenter < 1f && farCenter >= 0f, "Far slot should fade smoothly, got $farCenter")
    }

    @Test
    fun mobileWaveSnapTargetHandlesVelocityAndRounding() {
        // Zero velocity snaps to nearest integer
        assertEquals(2f, mobileWaveSnapTarget(currentOffset = 2.3f, velocityXPxPerSec = 0f, slideWPx = 120f))
        assertEquals(3f, mobileWaveSnapTarget(currentOffset = 2.6f, velocityXPxPerSec = 0f, slideWPx = 120f))
        assertEquals(-1f, mobileWaveSnapTarget(currentOffset = -1.2f, velocityXPxPerSec = 0f, slideWPx = 120f))

        // Swiping left (negative velocity) advances forward (higher index)
        val forwardSnap = mobileWaveSnapTarget(currentOffset = 2.1f, velocityXPxPerSec = -1200f, slideWPx = 120f)
        assertEquals(3f, forwardSnap)

        // Swiping right (positive velocity) moves backward (lower index)
        val backSnap = mobileWaveSnapTarget(currentOffset = 2.4f, velocityXPxPerSec = 1200f, slideWPx = 120f)
        assertEquals(1f, backSnap)

        // Small/zero slideWPx is guarded safely
        val guarded = mobileWaveSnapTarget(currentOffset = 1.0f, velocityXPxPerSec = 0f, slideWPx = 0f)
        assertEquals(1f, guarded)
    }

    // --- MobileTrackColumnsGrid chunking ---

    @Test
    fun chunkIntoMobileColumnsSplitsUpToThreeColumnsOfFour() {
        assertEquals(emptyList(), chunkIntoMobileColumns(emptyList<Int>()))
        assertEquals(listOf(listOf(0, 1, 2)), chunkIntoMobileColumns((0 until 3).toList()))
        assertEquals(listOf(listOf(0, 1, 2, 3)), chunkIntoMobileColumns((0 until 4).toList()))
        assertEquals(
            listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7)),
            chunkIntoMobileColumns((0 until 8).toList()),
        )
        assertEquals(
            listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7), listOf(8, 9, 10, 11)),
            chunkIntoMobileColumns((0 until 12).toList()),
        )
        // Truncates at 12 items (3 columns * 4 rows)
        assertEquals(
            listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7), listOf(8, 9, 10, 11)),
            chunkIntoMobileColumns((0 until 16).toList()),
        )
        assertEquals(emptyList(), chunkIntoMobileColumns(listOf(1, 2), rowsPerColumn = 0))
        assertEquals(emptyList(), chunkIntoMobileColumns(listOf(1, 2), maxColumns = 0))
        // 3 rows x 4 columns = 12 items (used on Collection and Artist mobile sections)
        assertEquals(
            listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8), listOf(9, 10, 11)),
            chunkIntoMobileColumns((0 until 15).toList(), rowsPerColumn = 3, maxColumns = 4),
        )
    }

    @Test
    fun extractQuickArtistFiltersRanksFrequentArtistsAndHandlesEdgeCases() {
        assertEquals(emptyList(), extractQuickArtistFilters(emptyList()))
        assertEquals(emptyList(), extractQuickArtistFilters(listOf(Track(id = "1", title = "A", artists = "Solo")), maxChips = 0))

        val tracks = listOf(
            Track(id = "1", title = "T1", artists = "5opka, MellSher", artistList = listOf(Named("1", "5opka"), Named("2", "MellSher"))),
            Track(id = "2", title = "T2", artists = "5opka, MellSher", artistList = listOf(Named("1", "5opka"), Named("2", "MellSher"))),
            Track(id = "3", title = "T3", artists = "5opka", artistList = listOf(Named("1", "5opka"), Named("1", "5opka"))), // duplicate in same track counts once
            Track(id = "4", title = "T4", artists = "faverman"), // only 1 track -> excluded by minOccurrences=2
            Track(id = "5", title = "T5", artists = "CsvArtist, OtherCsv"), // fallback to CSV string
            Track(id = "6", title = "T6", artists = "CsvArtist"),
        )
        assertEquals(listOf("5opka", "MellSher", "CsvArtist"), extractQuickArtistFilters(tracks))
        assertEquals(listOf("5opka", "MellSher"), extractQuickArtistFilters(tracks, maxChips = 2))
    }

    @Test
    fun matchesQuickArtistFilterUsesExactTokenMatchWithoutSubstringFalsePositives() {
        val alan = Track(id = "1", title = "Faded", artists = "Alan Walker", artistList = listOf(Named("1", "Alan Walker")))
        val al = Track(id = "2", title = "Song", artists = "Al, MellSher", artistList = listOf(Named("2", "Al"), Named("3", "MellSher")))
        val csvTrack = Track(id = "3", title = "CSV", artists = "Alice, Bob")
        val csvExact = Track(id = "4", title = "CSV2", artists = "al, Bob")

        assertFalse(matchesQuickArtistFilter(alan, "Al"))
        assertTrue(matchesQuickArtistFilter(al, "Al"))
        assertTrue(matchesQuickArtistFilter(al, "al"))
        assertFalse(matchesQuickArtistFilter(csvTrack, "Al"))
        assertTrue(matchesQuickArtistFilter(csvExact, "Al"))
        assertTrue(matchesQuickArtistFilter(alan, ""))
    }

    @Test
    fun computeWaveMobileStageMetricsCompactsOnShortViewports() {
        val tall = computeWaveMobileStageMetrics(availableHeight = 680.dp, hasTrack = true)
        assertFalse(tall.compactTitle)
        assertEquals(82.dp, tall.playButtonSize)
        assertEquals(176.dp, tall.wheelHeight)

        val tight = computeWaveMobileStageMetrics(availableHeight = 520.dp, hasTrack = true)
        assertTrue(tight.compactTitle)
        assertTrue(tight.playButtonSize < tall.playButtonSize)
        assertTrue(tight.wheelHeight < tall.wheelHeight)

        val veryTight = computeWaveMobileStageMetrics(availableHeight = 460.dp, hasTrack = true)
        assertTrue(veryTight.compactTitle)
        assertTrue(veryTight.playButtonSize < tight.playButtonSize)
        assertTrue(veryTight.wheelHeight < tight.wheelHeight)
    }

    @Test
    fun artistFamiliarTargetRoutesToListPage() {
        val route = AppRouter.routeForTarget("artist-familiar:99", "Star — Знакомое вам")
        assertEquals(AppRoute.ListPage("artist-familiar:99", "Star — Знакомое вам"), route)
    }

    @Test
    fun fmtAlbumsWordPluralizesCorrectly() {
        assertEquals("1 альбом", Fmt.albumsWord(1))
        assertEquals("2 альбома", Fmt.albumsWord(2))
        assertEquals("5 альбомов", Fmt.albumsWord(5))
        assertEquals("11 альбомов", Fmt.albumsWord(11))
        assertEquals("21 альбом", Fmt.albumsWord(21))
    }

    @Test
    fun mobileTopBarControllerTracksLightIconsOnTransparentPerRoute() {
        val artistRoute = AppRoute.Artist("10")
        val collectionRoute = AppRoute.Collection
        val controller = MobileTopBarController(initialRoute = artistRoute)
        val token = Any()

        controller.update(
            token = token,
            route = artistRoute,
            title = "",
            transparentBackground = true,
            lightIconsOnTransparent = true,
        )
        assertTrue(controller.lightIconsOnTransparent)

        controller.syncRoute(collectionRoute)
        assertFalse(controller.lightIconsOnTransparent)
    }

    // --- MobileSwipeBackContainer & MobileTopBar helpers ---

    @Test
    fun swipeBackEdgeAndGestureClassification() {
        assertTrue(isSwipeBackEdgeHit(downX = 0f, edgeWidthPx = 84f))
        assertTrue(isSwipeBackEdgeHit(downX = 84f, edgeWidthPx = 84f))
        assertFalse(isSwipeBackEdgeHit(downX = 85f, edgeWidthPx = 84f))
        assertFalse(isSwipeBackEdgeHit(downX = -1f, edgeWidthPx = 84f))

        assertTrue(isHorizontalRightSwipe(dx = 40f, dy = 10f))
        assertFalse(isHorizontalRightSwipe(dx = -40f, dy = 5f))
        assertFalse(isHorizontalRightSwipe(dx = 20f, dy = 25f))

        assertFalse(shouldTriggerSwipeBack(offsetPx = 0f, containerWidthPx = 400f, velocityXPxPerSec = 2000f, velocityThresholdPxPerSec = 900f))
        assertTrue(shouldTriggerSwipeBack(offsetPx = 120f, containerWidthPx = 400f, velocityXPxPerSec = 0f, velocityThresholdPxPerSec = 900f))
        assertFalse(shouldTriggerSwipeBack(offsetPx = 80f, containerWidthPx = 400f, velocityXPxPerSec = 400f, velocityThresholdPxPerSec = 900f))
        assertTrue(shouldTriggerSwipeBack(offsetPx = 30f, containerWidthPx = 400f, velocityXPxPerSec = 1000f, velocityThresholdPxPerSec = 900f))
    }

    @Test
    fun mobileTopLevelRoutesExcludeNestedPages() {
        assertTrue(isMobileTopLevelRoute(AppRoute.Wave))
        assertTrue(isMobileTopLevelRoute(AppRoute.Trends))
        assertTrue(isMobileTopLevelRoute(AppRoute.Concerts))
        assertTrue(isMobileTopLevelRoute(AppRoute.NonMusic))
        assertTrue(isMobileTopLevelRoute(AppRoute.Collection))

        assertFalse(isMobileTopLevelRoute(AppRoute.Search))
        assertFalse(isMobileTopLevelRoute(AppRoute.ListPage("likes", "Likes")))
        assertFalse(isMobileTopLevelRoute(AppRoute.Artist("42")))
        assertFalse(isMobileTopLevelRoute(AppRoute.Settings))
        assertFalse(isMobileTopLevelRoute(AppRoute.History))
        assertFalse(isMobileTopLevelRoute(AppRoute.Chart))
    }

    @Test
    fun mobileTopBarControllerIsolatesEnteringScreenFromExitingScreenDuringAnimatedContent() {
        val listRoute = AppRoute.ListPage("likes", "Likes")
        val searchRoute = AppRoute.Search
        val collectionRoute = AppRoute.Collection
        val controller = MobileTopBarController(initialRoute = listRoute)

        val tokenList = Any()
        val tokenSearch = Any()

        // 1. ListPage mounts and registers
        controller.update(
            token = tokenList,
            route = listRoute,
            title = "Likes",
            transparentBackground = true,
            searchConfig = MobileTopBarSearchConfig(query = "", placeholder = "Filter", onQueryChange = {}, clearOnCollapse = true),
        )
        assertEquals("Likes", controller.title)
        assertTrue(controller.transparentBackground)

        // 2. Navigate to SearchPage (both ListPage and SearchPage live simultaneously in AnimatedContent)
        controller.syncRoute(searchRoute)
        assertTrue(controller.searchExpanded)
        assertEquals(null, controller.title) // exiting ListPage immediately isolated

        controller.update(
            token = tokenSearch,
            route = searchRoute,
            title = "Search",
            transparentBackground = false,
            searchConfig = MobileTopBarSearchConfig(query = "rock", placeholder = "Search", onQueryChange = {}, searchGlow = true),
        )
        assertEquals("Search", controller.title)
        assertEquals("rock", controller.searchConfig?.query)

        // 3. Exiting ListPage recomposes on a player tick (with searchConfig = null) and then disposes
        controller.update(
            token = tokenList,
            route = listRoute,
            title = "Likes stale",
            transparentBackground = true,
            searchConfig = null,
        )
        controller.clear(tokenList)

        // SearchPage's top bar state must remain completely intact
        assertEquals("Search", controller.title)
        assertFalse(controller.transparentBackground)
        assertEquals("rock", controller.searchConfig?.query)
        assertTrue(controller.searchExpanded)

        // 4. Navigate to Collection (which does not register a custom top bar)
        controller.syncRoute(collectionRoute)
        assertEquals(null, controller.title)
        assertEquals(null, controller.searchConfig)
        assertFalse(controller.searchExpanded)
    }

    // --- API track limits (up to 12 tracks for 3x4 mobile grid) ---

    @Test
    fun collectionLikesReturnsUpTo12Tracks() = runTest {
        val tracksJson = (1..16).joinToString(",") { i ->
            """{"id":"$i","title":"Track $i","durationMs":180000,"artists":[{"id":"a$i","name":"Artist $i"}]}"""
        }
        val payload = """{"summary":{"count":42},"tracks":[$tracksJson]}"""
        val api = mockApi { payload }

        val result = api.collectionLikes(limit = 12).getOrThrow()
        assertEquals(42L, result.first)
        assertEquals(12, result.second.size)
        assertEquals("1", result.second.first().id)
        assertEquals("12", result.second.last().id)

        val col = api.collection("u1").getOrThrow()
        assertEquals(12, col.likesPreview.size)
    }

    @Test
    fun artistFullPopularReturnsUpTo12Tracks() = runTest {
        val tracksJson = (1..15).joinToString(",") { i ->
            """{"id":"t$i","title":"Hit $i","durationMs":200000,"artists":[{"id":"99","name":"Star"}]}"""
        }
        val api = mockApi { path ->
            when {
                path.endsWith("/artists/99/info") ->
                    """{"artist":{"id":"99","name":"Star"},"stats":{"lastMonthListeners":1000}}"""
                path.endsWith("/artists/99/tracks") ->
                    """{"tracks":[$tracksJson]}"""
                else -> "{}"
            }
        }

        val artist = api.artistFull("99").getOrThrow()
        assertEquals(12, artist.popular.size)
        assertEquals("t1", artist.popular.first().id)
        assertEquals("t12", artist.popular.last().id)
    }

    @Test
    fun computeSplashStageSizeScalesForPortraitAndLandscape() {
        // Desktop landscape: unchanged min(w * 0.65, h * 0.92)
        val desktop = computeSplashStageSize(maxWidth = 1200.dp, maxHeight = 800.dp)
        assertEquals(736.dp, desktop)

        // Mobile portrait: fills width proportionally min(w * 0.92, h * 0.65)
        val phone = computeSplashStageSize(maxWidth = 390.dp, maxHeight = 844.dp)
        assertEquals(390.dp * 0.92f, phone)
    }

    @Test
    fun sleepTimerHelpersSnapMinutesAndFormatCountdown() {
        assertEquals(15, sleepTimerMinutesFromAngle(90f))
        assertEquals(30, sleepTimerMinutesFromAngle(180f))
        assertEquals(45, sleepTimerMinutesFromAngle(270f))
        assertEquals(5, sleepTimerMinutesFromAngle(0f))
        assertEquals(60, sleepTimerMinutesFromAngle(359f))
        assertEquals(45, sleepTimerMinutesFromAngle(-90f))

        assertEquals("30:00", formatSleepTimerCountdown(1800))
        assertEquals("05:09", formatSleepTimerCountdown(309))
        assertEquals("00:00", formatSleepTimerCountdown(-10))

        assertEquals("999", formatSpacedNumber(999))
        assertEquals("379 929", formatSpacedNumber(379_929))
        assertEquals("1 234 567", formatSpacedNumber(1_234_567))
    }

    @Test
    fun sleepTimerButtonActionHandlesStopVsRestart() {
        assertEquals(SleepTimerSheetAction.Stop, resolveSleepTimerButtonAction(isActive = true, edited = false))
        assertEquals(SleepTimerSheetAction.Start, resolveSleepTimerButtonAction(isActive = true, edited = true))
        assertEquals(SleepTimerSheetAction.Start, resolveSleepTimerButtonAction(isActive = false, edited = false))
        assertEquals(SleepTimerSheetAction.Start, resolveSleepTimerButtonAction(isActive = false, edited = true))
    }

    @Test
    fun bottomSheetSwipeDismissThresholdWorks() {
        assertFalse(shouldDismissBottomSheetDrag(dragOffsetPx = 0f, dismissThresholdPx = 100f))
        assertFalse(shouldDismissBottomSheetDrag(dragOffsetPx = 99.9f, dismissThresholdPx = 100f))
        assertTrue(shouldDismissBottomSheetDrag(dragOffsetPx = 100f, dismissThresholdPx = 100f))
        assertTrue(shouldDismissBottomSheetDrag(dragOffsetPx = 180f, dismissThresholdPx = 100f))
    }

    @Test
    fun platformMediaMetadataPropagatesIsLikedForIosStarButton() {
        val track = Track(id = "t1", title = "Song", artists = "Artist", durationMs = 180_000)
        val player = PlayerUiState(queue = listOf(track), index = 0, isPlaying = true)
        assertTrue(buildPlatformMediaMetadata(player, isLiked = true)?.isLiked == true)
        assertFalse(buildPlatformMediaMetadata(player, isLiked = false)?.isLiked == true)
    }

    @Test
    fun waveMobileStageMetricsIncludesResponsiveCoverSize() {
        val tall = computeWaveMobileStageMetrics(availableHeight = 680.dp, hasTrack = true)
        val tight = computeWaveMobileStageMetrics(availableHeight = 520.dp, hasTrack = true)
        val veryTight = computeWaveMobileStageMetrics(availableHeight = 460.dp, hasTrack = true)
        assertTrue(tall.coverSize > tight.coverSize)
        assertTrue(tight.coverSize > veryTight.coverSize)
        assertTrue(veryTight.coverSize >= 80.dp)
    }

    private fun mockApi(responseForPath: (String) -> String): YaMusicApi {
        val engine = MockEngine { req ->
            val body = responseForPath(req.url.encodedPath)
            respond(
                content = body,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) {
                json(HttpClientFactory.json)
            }
        }
        return YaMusicApi(
            client = client,
            initialToken = "test_token",
            deviceIdProvider = { "0123456789abcdef0123456789abcdef" },
            isAndroid = false,
            lrclib = LrclibApi(client),
        )
    }
}
