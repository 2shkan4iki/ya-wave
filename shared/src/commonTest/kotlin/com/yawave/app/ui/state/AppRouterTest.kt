package com.yawave.app.ui.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppRouterTest {

    @Test
    fun backForwardHistoryAndBranchingWork() {
        val router = AppRouter(AppRoute.Wave)
        assertFalse(router.canBack)
        assertFalse(router.canForward)
        assertNull(router.back())

        router.navigate(AppRoute.Search)
        router.navigate(AppRoute.Collection)
        assertEquals(AppRoute.Collection, router.current)
        assertTrue(router.canBack)
        assertFalse(router.canForward)

        assertEquals(AppRoute.Search, router.back())
        assertTrue(router.canBack)
        assertTrue(router.canForward)

        // Navigating from middle of history truncates forward stack
        router.navigate(AppRoute.Artist("42"))
        assertEquals(AppRoute.Artist("42"), router.current)
        assertFalse(router.canForward)
        assertEquals(AppRoute.Search, router.back())
        assertEquals(AppRoute.Artist("42"), router.forward())
    }

    @Test
    fun routeForTargetMapsAllTargetTypes() {
        assertEquals(AppRoute.Wave, AppRouter.routeForTarget(""))
        assertEquals(AppRoute.Wave, AppRouter.routeForTarget("wave:user:onyourwave"))
        assertEquals(AppRoute.Artist("123"), AppRouter.routeForTarget("artist:123"))
        assertEquals(AppRoute.ListPage("album:999", "Альбом"), AppRouter.routeForTarget("album:999", "Альбом"))
        assertEquals(AppRoute.ListPage("playlist:1:3", "Плейлист"), AppRouter.routeForTarget("playlist:1:3", "Плейлист"))
        assertEquals(AppRoute.ListPage("likes", ""), AppRouter.routeForTarget("likes"))
        assertEquals(AppRoute.Chart, AppRouter.routeForTarget("chart"))
        assertEquals(AppRoute.History, AppRouter.routeForTarget("history"))
        assertEquals(AppRoute.Artists, AppRouter.routeForTarget("artists"))
        assertEquals(AppRoute.Landing("trends", "Тренды"), AppRouter.routeForTarget("landing:trends", "Тренды"))
    }
}
