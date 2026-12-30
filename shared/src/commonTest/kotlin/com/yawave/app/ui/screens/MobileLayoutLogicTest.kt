package com.yawave.app.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yawave.app.Platform
import com.yawave.app.network.ClipsApi
import com.yawave.app.network.Fmt
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.LrclibApi
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.artistFull
import com.yawave.app.network.collection
import com.yawave.app.network.collectionLikes
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.TopArtist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.components.FullScreenWindowPopupPositionProvider
import com.yawave.app.ui.components.chunkIntoMobileColumns
import com.yawave.app.ui.components.extractQuickArtistFilters
import com.yawave.app.ui.components.matchesQuickArtistFilter
import com.yawave.app.ui.components.shouldDismissBottomSheetDrag
import com.yawave.app.ui.shell.MiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.MobileLyricsDisplayMode
import com.yawave.app.ui.shell.MobileTopBarController
import com.yawave.app.ui.shell.MobileTopBarSearchConfig
import com.yawave.app.ui.shell.SLEEP_TIMER_MAX_MINUTES
import com.yawave.app.ui.shell.SleepTimerSheetAction
import com.yawave.app.ui.shell.TrackSwipeDirection
import com.yawave.app.ui.shell.buildPlatformMediaMetadata
import com.yawave.app.ui.shell.computeSleepTimerDialGeometry
import com.yawave.app.ui.shell.computeSplashStageSize
import com.yawave.app.ui.shell.computeTrackRemainingSec
import com.yawave.app.ui.shell.evaluateMiniPlayerCoverSpin
import com.yawave.app.ui.shell.formatSleepTimerCountdown
import com.yawave.app.ui.shell.formatSleepTimerDialText
import com.yawave.app.ui.shell.formatSleepTimerEndOfTrack
import com.yawave.app.ui.shell.formatSpacedNumber
import com.yawave.app.ui.shell.isHorizontalRightSwipe
import com.yawave.app.ui.shell.isMobileSwipeBackEnabled
import com.yawave.app.ui.shell.isMobileTopLevelRoute
import com.yawave.app.ui.shell.isSwipeBackEdgeHit
import com.yawave.app.ui.shell.miniPlayerProgressAccentColor
import com.yawave.app.ui.shell.miniPlayerSwipeHintAlpha
import com.yawave.app.ui.shell.miniPlayerTintColor
import com.yawave.app.ui.shell.resolveMiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.resolveMobileLyricsDisplayMode
import com.yawave.app.ui.shell.resolveSleepTimerButtonAction
import com.yawave.app.ui.shell.resolveTrackSwipeDirection
import com.yawave.app.ui.shell.shouldDismissFullscreenPlayerDrag
import com.yawave.app.ui.shell.shouldTriggerSwipeBack
import com.yawave.app.ui.shell.sleepTimerAdvanceMinutes
import com.yawave.app.ui.shell.sleepTimerDragStartMinutes
import com.yawave.app.ui.shell.sleepTimerMinutesFromAngle
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppRouter
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.theme.RgbColor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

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
        assertEquals(182.dp, tall.wheelHeight)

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
    fun shouldShowMobileWaveBlobHidesPresetsAndControlItemsAndShowsEntityWaves() {
        val backToFamiliar = WheelItem(
            name = "Назад к привычному",
            controlAccent = true,
            seeds = listOf("user:onyourwave"),
        )
        val reshuffle = WheelItem(
            name = "Встряхнуть",
            seeds = listOf("diversity:reshuffle"),
        )
        val defaultWave = WheelItem(
            name = "Моя волна",
            seeds = emptyList(),
        )
        val artistWave = WheelItem(
            name = "Soltwine",
            description = "В стиле артиста",
            round = true,
            entityType = "artist",
            seeds = listOf("artist:12345"),
        )
        val favoriteWave = WheelItem(
            name = "Любимое",
            seeds = listOf("diversity:favorite"),
        )
        val genreWave = WheelItem(
            name = "Электроника",
            seeds = listOf("genre:electronics"),
        )

        assertFalse(shouldShowMobileWaveBlob(backToFamiliar))
        assertFalse(shouldShowMobileWaveBlob(reshuffle))
        assertFalse(shouldShowMobileWaveBlob(defaultWave))
        assertTrue(shouldShowMobileWaveBlob(artistWave))
        assertTrue(shouldShowMobileWaveBlob(favoriteWave))
        assertTrue(shouldShowMobileWaveBlob(genreWave))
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
    fun mobileSwipeBackDisabledOnTopLevelSectionsAndEnabledOnSubRoutes() {
        val topLevelRoutes = listOf(
            AppRoute.Wave,
            AppRoute.Trends,
            AppRoute.Concerts,
            AppRoute.NonMusic,
            AppRoute.Collection,
        )
        for (route in topLevelRoutes) {
            assertFalse(isMobileSwipeBackEnabled(route, noOverlayOpen = true), "Top-level route $route must not swipe back")
            assertFalse(isMobileSwipeBackEnabled(route, noOverlayOpen = false))
        }

        val subRoutes = listOf(
            AppRoute.Search,
            AppRoute.ListPage("likes", "Likes"),
            AppRoute.Artist("42"),
            AppRoute.Settings,
            AppRoute.CollectionSection("playlists", "Playlists"),
            AppRoute.History,
            AppRoute.Chart,
        )
        for (route in subRoutes) {
            assertTrue(isMobileSwipeBackEnabled(route, noOverlayOpen = true), "Sub-route $route should allow swipe back")
            assertFalse(isMobileSwipeBackEnabled(route, noOverlayOpen = false), "Overlay open should disable swipe back on $route")
        }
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
    fun fullScreenWindowPopupPositionProviderAlwaysAnchorsToWindowOrigin() {
        val posTopRight = FullScreenWindowPopupPositionProvider.calculatePosition(
            anchorBounds = IntRect(left = 320, top = 48, right = 368, bottom = 96),
            windowSize = IntSize(width = 390, height = 844),
            layoutDirection = LayoutDirection.Ltr,
            popupContentSize = IntSize(width = 390, height = 844),
        )
        val posMidList = FullScreenWindowPopupPositionProvider.calculatePosition(
            anchorBounds = IntRect(left = 340, top = 420, right = 380, bottom = 460),
            windowSize = IntSize(width = 390, height = 844),
            layoutDirection = LayoutDirection.Rtl,
            popupContentSize = IntSize(width = 390, height = 844),
        )
        assertEquals(IntOffset.Zero, posTopRight)
        assertEquals(IntOffset.Zero, posMidList)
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

    @Test
    fun resolveTrackSwipeDirectionHandlesDistanceVelocityAndGuards() {
        // Swipe left -> Next
        assertEquals(
            TrackSwipeDirection.Next,
            resolveTrackSwipeDirection(dragOffsetPx = -100f, velocityXPxPerSec = 0f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f),
        )
        // Swipe right -> Prev
        assertEquals(
            TrackSwipeDirection.Prev,
            resolveTrackSwipeDirection(dragOffsetPx = 100f, velocityXPxPerSec = 0f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f),
        )
        // Fast flick left with enough drag (>30% of threshold) -> Next
        assertEquals(
            TrackSwipeDirection.Next,
            resolveTrackSwipeDirection(dragOffsetPx = -30f, velocityXPxPerSec = -700f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f),
        )
        // Micro-jiggle with high velocity but <30% drag -> None
        assertEquals(
            TrackSwipeDirection.None,
            resolveTrackSwipeDirection(dragOffsetPx = -10f, velocityXPxPerSec = -900f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f),
        )
        // Slow small drag -> None
        assertEquals(
            TrackSwipeDirection.None,
            resolveTrackSwipeDirection(dragOffsetPx = 40f, velocityXPxPerSec = 100f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f),
        )
        // Respects canPrev / canNext guards
        assertEquals(
            TrackSwipeDirection.None,
            resolveTrackSwipeDirection(dragOffsetPx = -120f, velocityXPxPerSec = -900f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f, canNext = false),
        )
        assertEquals(
            TrackSwipeDirection.None,
            resolveTrackSwipeDirection(dragOffsetPx = 120f, velocityXPxPerSec = 900f, distanceThresholdPx = 80f, velocityThresholdPxPerSec = 500f, canPrev = false),
        )
    }

    @Test
    fun mobileLyricsDisplayModeDistinguishesHiddenInlineAndFullscreen() {
        assertEquals(MobileLyricsDisplayMode.Hidden, resolveMobileLyricsDisplayMode(PlayerSidePanel.None, lyricsFullscreen = false))
        assertEquals(MobileLyricsDisplayMode.Hidden, resolveMobileLyricsDisplayMode(PlayerSidePanel.None, lyricsFullscreen = true))
        assertEquals(MobileLyricsDisplayMode.Hidden, resolveMobileLyricsDisplayMode(PlayerSidePanel.Queue, lyricsFullscreen = true))
        assertEquals(MobileLyricsDisplayMode.InlineInCover, resolveMobileLyricsDisplayMode(PlayerSidePanel.Lyrics, lyricsFullscreen = false))
        assertEquals(MobileLyricsDisplayMode.Fullscreen, resolveMobileLyricsDisplayMode(PlayerSidePanel.Lyrics, lyricsFullscreen = true))
    }

    @Test
    fun miniPlayerTintColorIsTranslucentAndTintedByTrackColor() {
        val expectedAlpha = 219f / 255f // 86% opacity rounded to 8-bit sRGB alpha.
        val fallback = Color(0xFF1E1E20)
        val noColorDark = miniPlayerTintColor(null, fallback, isDark = true)
        assertEquals(expectedAlpha, noColorDark.alpha, 0.001f)
        val noColorLight = miniPlayerTintColor(null, fallback, isDark = false)
        assertEquals(expectedAlpha, noColorLight.alpha, 0.001f)

        val redTrackDark = miniPlayerTintColor(RgbColor(220, 40, 40), fallback, isDark = true)
        assertEquals(expectedAlpha, redTrackDark.alpha, 0.001f)
        assertTrue(redTrackDark.red > redTrackDark.blue && redTrackDark.red > redTrackDark.green)

        val blueTrackLight = miniPlayerTintColor(RgbColor(30, 80, 230), fallback, isDark = false)
        assertEquals(expectedAlpha, blueTrackLight.alpha, 0.001f)
        assertTrue(blueTrackLight.blue > blueTrackLight.red)
        assertTrue(blueTrackLight.red > 0.7f, "Light theme tint should stay bright for dark text contrast")

        // Achromatic / grayscale covers must remain neutral (no artificial red tint at h=0)
        val grayTrackDark = miniPlayerTintColor(RgbColor(30, 30, 30), fallback, isDark = true)
        assertEquals(expectedAlpha, grayTrackDark.alpha, 0.001f)
        assertTrue(abs(grayTrackDark.red - grayTrackDark.green) < 0.01f, "Expected neutral gray, got $grayTrackDark")
        assertTrue(abs(grayTrackDark.green - grayTrackDark.blue) < 0.01f, "Expected neutral gray, got $grayTrackDark")

        val whiteTrackLight = miniPlayerTintColor(RgbColor(245, 245, 245), fallback, isDark = false)
        assertTrue(abs(whiteTrackLight.red - whiteTrackLight.blue) < 0.01f, "Expected neutral light gray, got $whiteTrackLight")
    }

    @Test
    fun sleepTimerSupportsThreeRevolutionsAndEndOfTrackDisplay() {
        // Dial geometry across 3 revolutions
        val zero = computeSleepTimerDialGeometry(0)
        assertEquals(0, zero.completedInnerRings)
        assertEquals(0f, zero.activeSweepDeg, 0.001f)

        // End-of-track 1:28 (88 sec) -> 0 inner rings, ~8.8 deg
        val endOfTrack88 = computeSleepTimerDialGeometry(88)
        assertEquals(0, endOfTrack88.completedInnerRings)
        assertEquals(8.8f, endOfTrack88.activeSweepDeg, 0.01f)

        // Full 1st hour (60 min = 3600 sec) -> 0 inner rings, 360 deg
        val oneHour = computeSleepTimerDialGeometry(3600)
        assertEquals(0, oneHour.completedInnerRings)
        assertEquals(360f, oneHour.activeSweepDeg, 0.01f)

        // Into 2nd revolution (90 min = 5400 sec) -> 1 inner ring, 180 deg
        val ninetyMin = computeSleepTimerDialGeometry(5400)
        assertEquals(1, ninetyMin.completedInnerRings)
        assertEquals(180f, ninetyMin.activeSweepDeg, 0.01f)

        // Into 3rd revolution (180 min = 10800 sec) -> 2 inner rings, 360 deg
        val threeHours = computeSleepTimerDialGeometry(SLEEP_TIMER_MAX_MINUTES * 60)
        assertEquals(2, threeHours.completedInnerRings)
        assertEquals(360f, threeHours.activeSweepDeg, 0.01f)

        // Continuous multi-turn advance across 00 boundary
        val crossedToSecondTurn = sleepTimerAdvanceMinutes(currentMinutesFloat = 58f, prevAngleDeg = 348f, newAngleDeg = 12f)
        assertEquals(62f, crossedToSecondTurn, 0.01f)

        // Unwinding counter-clockwise across 00 boundary
        val unwoundToFirstTurn = sleepTimerAdvanceMinutes(currentMinutesFloat = 62f, prevAngleDeg = 12f, newAngleDeg = 348f)
        assertEquals(58f, unwoundToFirstTurn, 0.01f)

        // Clamps at 3 revolutions (180 min) and 1 min minimum
        val clampedHigh = sleepTimerAdvanceMinutes(currentMinutesFloat = 179f, prevAngleDeg = 354f, newAngleDeg = 30f)
        assertEquals(180f, clampedHigh, 0.01f)
        val clampedLow = sleepTimerAdvanceMinutes(currentMinutesFloat = 2f, prevAngleDeg = 12f, newAngleDeg = 340f)
        assertEquals(1f, clampedLow, 0.01f)

        // Formatting: countdown, end-of-track, and 3-turn max
        assertEquals("1:00:00", formatSleepTimerCountdown(3600))
        assertEquals("2:59:59", formatSleepTimerCountdown(10799))
        assertEquals("1:28", formatSleepTimerEndOfTrack(88))
        assertEquals("0:05", formatSleepTimerEndOfTrack(5))
        assertEquals("1:02:03", formatSleepTimerEndOfTrack(3723))
        assertEquals("2:59:59", formatSleepTimerDialText(minutes = 180, remainingSec = null, endOfTrack = false, trackRemainingSec = 88))
        assertEquals("1:28", formatSleepTimerDialText(minutes = 30, remainingSec = null, endOfTrack = true, trackRemainingSec = 88))
        assertEquals("1:30:00", formatSleepTimerDialText(minutes = 90, remainingSec = null, endOfTrack = false, trackRemainingSec = 88))
        assertEquals("30:00", formatSleepTimerDialText(minutes = 30, remainingSec = null, endOfTrack = false, trackRemainingSec = 88))

        // Drag start: grabbing near thumb keeps currentMinutes; grabbing far snaps to finger angle in same turn
        assertEquals(30f, sleepTimerDragStartMinutes(currentMinutes = 30, startAngleDeg = 195f), 0.01f)
        assertEquals(15f, sleepTimerDragStartMinutes(currentMinutes = 30, startAngleDeg = 90f), 0.01f)
        assertEquals(75f, sleepTimerDragStartMinutes(currentMinutes = 90, startAngleDeg = 90f), 0.01f)

        // Track remaining seconds falls back to track.durationMs when audio durationSec is not yet reported
        assertEquals(88, computeTrackRemainingSec(durationSec = 200f, positionSec = 112f, trackDurationMs = 200_000L))
        assertEquals(180, computeTrackRemainingSec(durationSec = 0f, positionSec = 0f, trackDurationMs = 180_000L))
        assertEquals(0, computeTrackRemainingSec(durationSec = 100f, positionSec = 120f, trackDurationMs = 100_000L))
    }

    @Test
    fun waveStageCoverHidesWhenBackgroundCoverEnabled() {
        assertTrue(shouldShowWaveStageCover(hasTrack = true, waveTrackCoverEnabled = false))
        assertFalse(shouldShowWaveStageCover(hasTrack = true, waveTrackCoverEnabled = true))
        assertFalse(shouldShowWaveStageCover(hasTrack = false, waveTrackCoverEnabled = false))
        assertFalse(shouldShowWaveStageCover(hasTrack = false, waveTrackCoverEnabled = true))
    }

    @Test
    fun fullscreenPlayerSwipeDismissRequiresDistanceOrFastFlick() {
        val threshold = 120f
        assertFalse(shouldDismissFullscreenPlayerDrag(dragOffsetPx = 0f, velocityYPxPerSec = 0f, dismissThresholdPx = threshold))
        assertFalse(shouldDismissFullscreenPlayerDrag(dragOffsetPx = 60f, velocityYPxPerSec = 200f, dismissThresholdPx = threshold))
        assertFalse(shouldDismissFullscreenPlayerDrag(dragOffsetPx = 20f, velocityYPxPerSec = 1500f, dismissThresholdPx = threshold))
        assertTrue(shouldDismissFullscreenPlayerDrag(dragOffsetPx = 120f, velocityYPxPerSec = 0f, dismissThresholdPx = threshold))
        assertTrue(shouldDismissFullscreenPlayerDrag(dragOffsetPx = 50f, velocityYPxPerSec = 1000f, dismissThresholdPx = threshold))
    }

    @Test
    fun desktopSettingsAreHiddenOnMobilePlatforms() {
        val desktop = object : Platform {
            override val name: String = "Java 21"
        }
        val android = object : Platform {
            override val name: String = "Android 34"
            override val isAndroid: Boolean = true
        }
        val ios = object : Platform {
            override val name: String = "iOS 26.0"
            override val isIos: Boolean = true
        }

        assertTrue(shouldShowDesktopSettings(desktop))
        assertFalse(shouldShowDesktopSettings(android))
        assertFalse(shouldShowDesktopSettings(ios))
    }

    @Test
    fun computeWaveApplyBurstMetricsExpandsSmoothlyAndFadesOut() {
        val start = computeWaveApplyBurstMetrics(progress = 0f, startRadiusPx = 40f, maxRadiusPx = 600f)
        assertEquals(40f, start.radiusPx, 0.01f)
        assertEquals(0f, start.fillAlpha, 0.001f)
        assertEquals(0f, start.ringAlpha, 0.001f)
        assertEquals(1f, start.orbScale, 0.001f)

        val mid = computeWaveApplyBurstMetrics(progress = 0.28f, startRadiusPx = 40f, maxRadiusPx = 600f)
        assertTrue(mid.radiusPx > start.radiusPx && mid.radiusPx < 600f)
        assertTrue(mid.fillAlpha > 0.4f)
        assertTrue(mid.ringAlpha > 0.4f)
        assertTrue(mid.orbScale > 1.2f)

        val end = computeWaveApplyBurstMetrics(progress = 1f, startRadiusPx = 40f, maxRadiusPx = 600f)
        assertEquals(600f, end.radiusPx, 0.01f)
        assertEquals(0f, end.fillAlpha, 0.001f)
        assertEquals(0f, end.ringAlpha, 0.001f)
        assertEquals(1f, end.orbScale, 0.001f)

        // Clamps out-of-range progress safely
        val clampedLow = computeWaveApplyBurstMetrics(progress = -0.5f, startRadiusPx = 40f, maxRadiusPx = 600f)
        val clampedHigh = computeWaveApplyBurstMetrics(progress = 2.0f, startRadiusPx = 40f, maxRadiusPx = 600f)
        assertEquals(start, clampedLow)
        assertEquals(end, clampedHigh)
    }

    @Test
    fun splitMobileMyArtistsShowsTopFiveAndDeduplicatesRemainingList() {
        val tops = (1..7).map { i ->
            TopArtist(
                artist = Artist(id = "a$i", name = "Artist $i"),
                seconds = i * 600L,
                position = i,
                progress = if (i == 1) "same" else "up",
            )
        }
        val liked = listOf(
            Artist(id = "a2", name = "Artist 2"),
            Artist(id = "a6", name = "Artist 6"),
            Artist(id = "a8", name = "Artist 8"),
            Artist(id = "a9", name = "Artist 9"),
        )

        val split = splitMobileMyArtists(topArtists = tops, likedArtists = liked)
        assertEquals(listOf("a1", "a2", "a3", "a4", "a5"), split.topFive.map { it.artist.id })
        assertEquals(listOf("a6", "a7", "a8", "a9"), split.remaining.map { it.id })

        val emptyTopSplit = splitMobileMyArtists(topArtists = emptyList(), likedArtists = liked)
        assertTrue(emptyTopSplit.topFive.isEmpty())
        assertEquals(listOf("a2", "a6", "a8", "a9"), emptyTopSplit.remaining.map { it.id })
    }

    @Test
    fun clipsApiRejectsMismatchedTrackIdAndNormalizesCacheKey() = runTest {
        var tracksCalls = 0
        val api = mockApi { path ->
            if (path.contains("/tracks")) {
                tracksCalls++
                // First track has a wrong ID; second matches normalized "100"
                """{"result":[
                    {"id":"999","title":"Wrong","backgroundVideoUri":"https://cdn.example/wrong.mp4"},
                    {"id":"100:555","title":"Right","backgroundVideoUri":"https://cdn.example/right.mp4"}
                ]}"""
            } else {
                """{"result":[]}"""
            }
        }
        val clipsApi = ClipsApi()
        val resolved = clipsApi.resolveVideoUrl(api, Track(id = "100:777", title = "Right", artists = "A"))
        assertEquals("https://cdn.example/right.mp4", resolved)
        // Normalized cache key "100" should hit cache without another /tracks request
        val cached = clipsApi.resolveVideoUrl(api, Track(id = "100", title = "Right", artists = "A"))
        assertEquals("https://cdn.example/right.mp4", cached)
        assertEquals(1, tracksCalls)

        // When /tracks only returns a different track ID, resolveVideoUrl must return null
        val mismatchApi = mockApi { _ ->
            """{"result":[{"id":"999","title":"Wrong","backgroundVideoUri":"https://cdn.example/wrong.mp4"}]}"""
        }
        val mismatched = ClipsApi().resolveVideoUrl(mismatchApi, Track(id = "200", title = "Target", artists = "B"))
        assertEquals(null, mismatched)
        api.close()
        mismatchApi.close()
    }

    @Test
    fun touchPointerMoveNeverSticksHoverStateWhileMouseHoverStillWorks() {
        assertFalse(
            com.yawave.app.ui.components.nextPointerHoverState(
                currentHovered = false,
                eventType = androidx.compose.ui.input.pointer.PointerEventType.Move,
                pointerTypes = listOf(androidx.compose.ui.input.pointer.PointerType.Touch),
            ),
        )
        assertFalse(
            com.yawave.app.ui.components.nextPointerHoverState(
                currentHovered = true,
                eventType = androidx.compose.ui.input.pointer.PointerEventType.Enter,
                pointerTypes = listOf(androidx.compose.ui.input.pointer.PointerType.Touch),
            ),
        )
        assertTrue(
            com.yawave.app.ui.components.nextPointerHoverState(
                currentHovered = false,
                eventType = androidx.compose.ui.input.pointer.PointerEventType.Move,
                pointerTypes = listOf(androidx.compose.ui.input.pointer.PointerType.Mouse),
            ),
        )
        assertFalse(
            com.yawave.app.ui.components.nextPointerHoverState(
                currentHovered = true,
                eventType = androidx.compose.ui.input.pointer.PointerEventType.Exit,
                pointerTypes = listOf(androidx.compose.ui.input.pointer.PointerType.Mouse),
            ),
        )
    }

    @Test
    fun mobileShareUsesDirectSystemShareAndDesktopFallsBackToClipboard() {
        assertTrue(com.yawave.app.ui.shell.shouldUseDirectSystemShare(isMobilePlatform = true, isMobileLayout = false))
        assertTrue(com.yawave.app.ui.shell.shouldUseDirectSystemShare(isMobilePlatform = false, isMobileLayout = true))
        assertFalse(com.yawave.app.ui.shell.shouldUseDirectSystemShare(isMobilePlatform = false, isMobileLayout = false))

        var sharedUrl: String? = null
        var copiedUrl: String? = null
        var toastCount = 0
        com.yawave.app.ui.shell.shareOrCopyLink(
            url = "https://music.yandex.ru/track/123",
            title = "Song",
            useSystemShare = true,
            platformShare = { url, _ ->
                sharedUrl = url
                true
            },
            copyToClipboard = { copiedUrl = it },
            showCopiedToast = { toastCount++ },
        )
        assertEquals("https://music.yandex.ru/track/123", sharedUrl)
        assertEquals(null, copiedUrl)
        assertEquals(0, toastCount)

        com.yawave.app.ui.shell.shareOrCopyLink(
            url = "https://music.yandex.ru/track/456",
            title = "Song 2",
            useSystemShare = false,
            platformShare = { _, _ -> true },
            copyToClipboard = { copiedUrl = it },
            showCopiedToast = { toastCount++ },
        )
        assertEquals("https://music.yandex.ru/track/456", copiedUrl)
        assertEquals(1, toastCount)
    }

    @Test
    fun miniPlayerHoldScrubProgressAndSwipeDisambiguationWorkCleanly() {
        assertEquals(0f, com.yawave.app.ui.shell.computeMiniPlayerScrubProgress(-20f, 300f), 0.0001f)
        assertEquals(0.5f, com.yawave.app.ui.shell.computeMiniPlayerScrubProgress(150f, 300f), 0.0001f)
        assertEquals(1f, com.yawave.app.ui.shell.computeMiniPlayerScrubProgress(350f, 300f), 0.0001f)
        assertEquals(0f, com.yawave.app.ui.shell.computeMiniPlayerScrubProgress(100f, 0f), 0.0001f)

        assertTrue(com.yawave.app.ui.shell.shouldStartMiniPlayerSwipe(totalDx = -24f, totalDy = 4f, touchSlop = 8f))
        assertTrue(com.yawave.app.ui.shell.shouldStartMiniPlayerSwipe(totalDx = 24f, totalDy = 4f, touchSlop = 8f))
        assertFalse(com.yawave.app.ui.shell.shouldStartMiniPlayerSwipe(totalDx = 5f, totalDy = 2f, touchSlop = 8f))
        assertFalse(com.yawave.app.ui.shell.shouldStartMiniPlayerSwipe(totalDx = 12f, totalDy = 20f, touchSlop = 8f))
    }

    @Test
    fun miniPlayerProgressAccentColorFallsBackAndMaintainsContrast() {
        val fallback = Color(0xFFFFDB4D)
        assertEquals(fallback, miniPlayerProgressAccentColor(null, fallback, isDark = true))
        assertEquals(fallback, miniPlayerProgressAccentColor(null, fallback, isDark = false))

        // Deep dark blue gets lifted for legibility on dark cards
        val darkBlue = miniPlayerProgressAccentColor(RgbColor(0, 0, 180), fallback, isDark = true)
        assertTrue(darkBlue.luminance() >= 0.20f, "Expected lifted dark-mode accent luminance, got ${darkBlue.luminance()}")
        assertTrue(darkBlue.blue > darkBlue.red && darkBlue.blue > darkBlue.green)

        // Very bright pale yellow gets darkened for contrast on light cards
        val brightYellow = miniPlayerProgressAccentColor(RgbColor(250, 245, 210), fallback, isDark = false)
        assertTrue(brightYellow.luminance() <= 0.72f, "Expected darkened light-mode accent luminance, got ${brightYellow.luminance()}")

        // Vivid mid-tone preserves dominant hue
        val vividRedDark = miniPlayerProgressAccentColor(RgbColor(220, 60, 80), fallback, isDark = true)
        val vividRedLight = miniPlayerProgressAccentColor(RgbColor(220, 60, 80), fallback, isDark = false)
        assertTrue(vividRedDark.red > vividRedDark.green && vividRedDark.red > vividRedDark.blue)
        assertTrue(vividRedLight.red > vividRedLight.green && vividRedLight.red > vividRedLight.blue)
    }

    @Test
    fun miniPlayerSwipeHintAlphaRampsSmoothlyAndGuardsZeroThreshold() {
        assertEquals(0f, miniPlayerSwipeHintAlpha(offsetXPx = 50f, thresholdPx = 0f), 0.0001f)
        assertEquals(0f, miniPlayerSwipeHintAlpha(offsetXPx = 50f, thresholdPx = -10f), 0.0001f)

        // Within 25% deadzone -> 0
        assertEquals(0f, miniPlayerSwipeHintAlpha(offsetXPx = 0f, thresholdPx = 100f), 0.0001f)
        assertEquals(0f, miniPlayerSwipeHintAlpha(offsetXPx = 25f, thresholdPx = 100f), 0.0001f)
        assertEquals(0f, miniPlayerSwipeHintAlpha(offsetXPx = -25f, thresholdPx = 100f), 0.0001f)

        // Mid-drag ramps symmetrically
        val midPos = miniPlayerSwipeHintAlpha(offsetXPx = 55f, thresholdPx = 100f)
        val midNeg = miniPlayerSwipeHintAlpha(offsetXPx = -55f, thresholdPx = 100f)
        assertEquals(0.4f, midPos, 0.001f)
        assertEquals(midPos, midNeg, 0.0001f)

        // Caps at 0.85 at and beyond threshold
        assertEquals(0.85f, miniPlayerSwipeHintAlpha(offsetXPx = 100f, thresholdPx = 100f), 0.0001f)
        assertEquals(0.85f, miniPlayerSwipeHintAlpha(offsetXPx = -160f, thresholdPx = 100f), 0.0001f)
    }

    @Test
    fun resolveMiniPlayerCoverSpinDirectionHandlesInitialWrapAndSwipeOverride() {
        val queue = listOf("t1", "t2", "t3")

        // Initial load or same track -> null
        assertNull(resolveMiniPlayerCoverSpinDirection(null, "t1", -1, 0, queue))
        assertNull(resolveMiniPlayerCoverSpinDirection("t1", null, 0, -1, queue))
        assertNull(resolveMiniPlayerCoverSpinDirection("t1", "t1", 0, 0, queue))

        // Forward and backward in queue
        assertEquals(
            MiniPlayerCoverSpinDirection.Left,
            resolveMiniPlayerCoverSpinDirection("t1", "t2", 0, 1, queue),
        )
        assertEquals(
            MiniPlayerCoverSpinDirection.Right,
            resolveMiniPlayerCoverSpinDirection("t2", "t1", 1, 0, queue),
        )

        // Wrap-around on queue with > 2 items
        assertEquals(
            MiniPlayerCoverSpinDirection.Left,
            resolveMiniPlayerCoverSpinDirection("t3", "t1", 2, 0, queue),
        )
        assertEquals(
            MiniPlayerCoverSpinDirection.Right,
            resolveMiniPlayerCoverSpinDirection("t1", "t3", 0, 2, queue),
        )

        // Explicit swipe direction takes precedence even when indices match
        assertEquals(
            MiniPlayerCoverSpinDirection.Right,
            resolveMiniPlayerCoverSpinDirection(
                prevTrackId = "a",
                nextTrackId = "b",
                prevIndex = 0,
                nextIndex = 0,
                queueIds = emptyList(),
                explicitSwipeDir = MiniPlayerCoverSpinDirection.Right,
            ),
        )
        assertEquals(
            MiniPlayerCoverSpinDirection.Left,
            resolveMiniPlayerCoverSpinDirection(
                prevTrackId = "t2",
                nextTrackId = "t1",
                prevIndex = 1,
                nextIndex = 0,
                queueIds = queue,
                explicitSwipeDir = MiniPlayerCoverSpinDirection.Left,
            ),
        )
    }

    @Test
    fun evaluateMiniPlayerCoverSpinRotatesSwapsAndSettlesWithScaleDip() {
        // Left (next): 0 -> -90 outgoing, +90 -> 0 incoming
        val leftStart = evaluateMiniPlayerCoverSpin(0f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftStart.rotationYDeg, 0.001f)
        assertFalse(leftStart.showIncoming)
        assertEquals(1f, leftStart.scale, 0.001f)

        val leftOutMid = evaluateMiniPlayerCoverSpin(0.25f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(-45f, leftOutMid.rotationYDeg, 0.001f)
        assertFalse(leftOutMid.showIncoming)
        assertEquals(0.925f, leftOutMid.scale, 0.001f)

        val leftOutEnd = evaluateMiniPlayerCoverSpin(0.499f, MiniPlayerCoverSpinDirection.Left)
        assertTrue(leftOutEnd.rotationYDeg < -89f)
        assertFalse(leftOutEnd.showIncoming)

        val leftMid = evaluateMiniPlayerCoverSpin(0.5f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(90f, leftMid.rotationYDeg, 0.001f)
        assertTrue(leftMid.showIncoming)
        assertEquals(0.85f, leftMid.scale, 0.001f)

        val leftInMid = evaluateMiniPlayerCoverSpin(0.75f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(45f, leftInMid.rotationYDeg, 0.001f)
        assertTrue(leftInMid.showIncoming)
        assertEquals(0.925f, leftInMid.scale, 0.001f)

        val leftEnd = evaluateMiniPlayerCoverSpin(1f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftEnd.rotationYDeg, 0.001f)
        assertTrue(leftEnd.showIncoming)
        assertEquals(1f, leftEnd.scale, 0.001f)

        // Slight spring overshoot > 1f settles past 0 and pops scale above 1f (clamped at 1.018f max)
        val leftOvershoot = evaluateMiniPlayerCoverSpin(1.02f, MiniPlayerCoverSpinDirection.Left)
        assertTrue(leftOvershoot.rotationYDeg < 0f)
        assertTrue(leftOvershoot.showIncoming)
        assertEquals(1.006f, leftOvershoot.scale, 0.001f)

        // Right (prev): 0 -> +90 outgoing, -90 -> 0 incoming
        val rightOutMid = evaluateMiniPlayerCoverSpin(0.25f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(45f, rightOutMid.rotationYDeg, 0.001f)
        assertFalse(rightOutMid.showIncoming)
        assertEquals(0.925f, rightOutMid.scale, 0.001f)

        val rightMid = evaluateMiniPlayerCoverSpin(0.5f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(-90f, rightMid.rotationYDeg, 0.001f)
        assertTrue(rightMid.showIncoming)
        assertEquals(0.85f, rightMid.scale, 0.001f)

        val rightInMid = evaluateMiniPlayerCoverSpin(0.75f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(-45f, rightInMid.rotationYDeg, 0.001f)
        assertTrue(rightInMid.showIncoming)
        assertEquals(0.925f, rightInMid.scale, 0.001f)

        val rightEnd = evaluateMiniPlayerCoverSpin(1f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(0f, rightEnd.rotationYDeg, 0.001f)
        assertTrue(rightEnd.showIncoming)
        assertEquals(1f, rightEnd.scale, 0.001f)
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
