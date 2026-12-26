package com.yawave.app.ui.shell

import com.yawave.app.ui.state.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MobileTopBarInputTest {
    @Test
    fun typingUpdatesVisibleQueryBeforeCallingTheScreen() {
        val controller = MobileTopBarController(initialRoute = AppRoute.Search)
        val visibleQueriesDuringCallback = mutableListOf<String?>()
        controller.update(
            token = Any(),
            searchConfig = MobileTopBarSearchConfig(
                query = "",
                placeholder = "Search",
                onQueryChange = { visibleQueriesDuringCallback += controller.searchConfig?.query },
            ),
        )

        // Screen registration is refreshed in a composition side effect. Input
        // must be echoed immediately, including multiple edits before that frame.
        val onQueryChange = controller.searchConfig!!.onQueryChange
        onQueryChange("r")
        onQueryChange("ro")
        onQueryChange("rock")

        assertEquals(listOf<String?>("r", "ro", "rock"), visibleQueriesDuringCallback)
        assertEquals("rock", controller.searchConfig?.query)

        onQueryChange("")
        assertEquals("", controller.searchConfig?.query)
    }

    @Test
    fun updatedScreenQueryAndCallbackReplacePreviousInput() {
        val controller = MobileTopBarController(initialRoute = AppRoute.Search)
        val token = Any()
        var firstCallbackCalls = 0
        var latestQuery = ""
        controller.update(
            token = token,
            searchConfig = MobileTopBarSearchConfig(
                query = "rock",
                placeholder = "Search",
                onQueryChange = { firstCallbackCalls++ },
            ),
        )
        controller.searchConfig!!.onQueryChange("rocks")
        controller.update(
            token = token,
            searchConfig = MobileTopBarSearchConfig(
                query = "jazz",
                placeholder = "Search",
                onQueryChange = { latestQuery = it },
            ),
        )

        assertEquals("jazz", controller.searchConfig?.query)
        controller.searchConfig!!.onQueryChange("jazz piano")
        assertEquals("jazz piano", controller.searchConfig?.query)
        assertEquals("jazz piano", latestQuery)
        assertEquals(1, firstCallbackCalls)
    }

    @Test
    fun seedFromPreservesUnderlaySnapshotAcrossSyncRouteUntilLiveUpdate() {
        val listA = AppRoute.ListPage(target = "likes", title = "Likes")
        val listB = AppRoute.ListPage(target = "playlist", title = "Playlist")
        val foreground = MobileTopBarController(initialRoute = listB)
        val underlay = MobileTopBarController(initialRoute = listA)
        var resetCalls = 0
        val underlayToken = Any()
        underlay.update(
            token = underlayToken,
            route = listA,
            title = "",
            transparentBackground = true,
            lightIconsOnTransparent = true,
            onWaveContextReset = { resetCalls++ },
        )

        foreground.seedFrom(underlay)
        // Outgoing route still sees nothing from listA until syncRoute switches.
        assertNull(foreground.title)
        assertFalse(foreground.transparentBackground)

        foreground.syncRoute(listA)
        // Underlay disposal must not clear the foreground seed copy.
        underlay.clear(underlayToken)
        assertEquals("", foreground.title)
        assertTrue(foreground.transparentBackground)
        assertTrue(foreground.lightIconsOnTransparent)
        foreground.onWaveContextReset?.invoke()
        assertEquals(1, resetCalls)

        val liveToken = Any()
        foreground.update(
            token = liveToken,
            route = listA,
            title = "Likes",
            transparentBackground = false,
            lightIconsOnTransparent = false,
        )
        assertEquals("Likes", foreground.title)
        assertFalse(foreground.transparentBackground)
        assertNull(foreground.onWaveContextReset)
    }

    @Test
    fun seedFromIsDiscardedWhenNavigatingToDifferentRoute() {
        val listA = AppRoute.ListPage(target = "likes", title = "Likes")
        val listB = AppRoute.ListPage(target = "playlist", title = "Playlist")
        val foreground = MobileTopBarController(initialRoute = listB)
        val underlay = MobileTopBarController(initialRoute = listA)
        underlay.update(
            token = Any(),
            route = listA,
            title = "Likes",
            transparentBackground = true,
        )

        foreground.seedFrom(underlay)
        foreground.syncRoute(AppRoute.Collection)
        assertNull(foreground.title)
        assertFalse(foreground.transparentBackground)
    }
}
