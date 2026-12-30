package com.yawave.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.NavDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image

@OptIn(ExperimentalComposeUiApi::class)
class AppRouteTransitionTest {
    @Test
    fun instantBackDoesNotRedrawOutgoingPageOnFirstFrame() {
        val routeScene = RouteScene()
        try {
            routeScene.navigate(AppRoute.Search)
            routeScene.settle()
            assertEquals(Color.Red.toArgb(), routeScene.frame().pixel(16, 16))

            routeScene.navigate(AppRoute.Wave, direction = NavDirection.Back, skipAnimation = true)

            // The destination leaves its edges transparent, as real pages do for shell chrome.
            // No outgoing red pixels may reappear when the swipe layer returns to the origin.
            repeat(4) { frame ->
                val image = routeScene.frame()
                assertEquals(shellColor.toArgb(), image.pixel(16, 16), "Outgoing page flashed on frame $frame")
                assertEquals(Color.Green.toArgb(), image.pixel(128, 128), "Destination missing on frame $frame")
            }
        } finally {
            routeScene.close()
        }
    }

    @Test
    fun ordinaryBackStillAnimatesOutgoingPage() {
        val routeScene = RouteScene()
        try {
            routeScene.navigate(AppRoute.Search)
            routeScene.settle()

            routeScene.navigate(AppRoute.Wave, direction = NavDirection.Back)
            assertEquals(Color.Red.toArgb(), routeScene.frame().pixel(16, 16))

            routeScene.settle()
            assertEquals(shellColor.toArgb(), routeScene.frame().pixel(16, 16))
            assertEquals(Color.Green.toArgb(), routeScene.frame().pixel(128, 128))
        } finally {
            routeScene.close()
        }
    }

    @Test
    fun forwardNavigationAfterInstantBackStillAnimates() {
        val routeScene = RouteScene()
        try {
            routeScene.navigate(AppRoute.Search)
            routeScene.settle()
            routeScene.navigate(AppRoute.Wave, direction = NavDirection.Back, skipAnimation = true)
            routeScene.settle()

            routeScene.navigate(AppRoute.Collection)
            val firstPixel = routeScene.frame().pixel(128, 128)
            assertEquals(Color.Green.toArgb(), firstPixel, "Forward animation must start from the current page")

            routeScene.frame() // Start the animation clock after the target was composed.
            val intermediatePixel = routeScene.frame(deltaMillis = 80).pixel(128, 128)
            assertNotEquals(Color.Green.toArgb(), intermediatePixel)
            assertNotEquals(Color.Yellow.toArgb(), intermediatePixel, "Forward navigation must not jump to its final frame")

            routeScene.settle()
            assertEquals(Color.Yellow.toArgb(), routeScene.frame().pixel(128, 128))
        } finally {
            routeScene.close()
        }
    }

    @Test
    fun desktopTabSlideDirectionFollowsSidebarOrder() {
        assertEquals(1, resolveDesktopTabSlideDirection(AppRoute.Search, AppRoute.Wave))
        assertEquals(1, resolveDesktopTabSlideDirection(AppRoute.Wave, AppRoute.Trends))
        assertEquals(1, resolveDesktopTabSlideDirection(AppRoute.Wave, AppRoute.Collection))
        assertEquals(-1, resolveDesktopTabSlideDirection(AppRoute.Trends, AppRoute.Wave))
        assertEquals(-1, resolveDesktopTabSlideDirection(AppRoute.Collection, AppRoute.Wave))
        assertEquals(-1, resolveDesktopTabSlideDirection(AppRoute.Wave, AppRoute.Search))
        assertEquals(0, resolveDesktopTabSlideDirection(AppRoute.Wave, AppRoute.Wave))
        assertEquals(0, resolveDesktopTabSlideDirection(AppRoute.Wave, AppRoute.Settings))
        assertEquals(0, resolveDesktopTabSlideDirection(AppRoute.Settings, AppRoute.Wave))
        assertEquals(0, resolveDesktopTabSlideDirection(AppRoute.Artist("1"), AppRoute.History))
    }

    @Test
    fun desktopTabTransitionsMovePurelyVerticallyInSidebarDirection() {
        val routeScene = DesktopTabScene()
        try {
            val initialWave = assertNotNull(routeScene.frame().boundsOf(::isGreenish))
            assertEquals(88, initialWave.minX)
            assertEquals(167, initialWave.maxX)
            assertEquals(88, initialWave.minY)
            assertEquals(167, initialWave.maxY)

            // Moving down the sidebar: Wave -> Trends (outgoing exits upward, incoming enters from bottom).
            routeScene.navigate(AppRoute.Trends)
            routeScene.frame()
            routeScene.frame() // Start the animation clock after the target was composed.
            val downFrame = routeScene.frame(deltaMillis = 64)
            val exitingWave = assertNotNull(downFrame.boundsOf(::isGreenish), "Outgoing Wave should still be visible mid-transition")
            val enteringTrends = assertNotNull(downFrame.boundsOf(::isReddish), "Incoming Trends should be visible mid-transition")
            assertEquals(88, exitingWave.minX, "Outgoing Wave must not shift horizontally")
            assertEquals(167, exitingWave.maxX, "Outgoing Wave must not shift horizontally")
            assertEquals(88, enteringTrends.minX, "Incoming Trends must not shift horizontally")
            assertEquals(167, enteringTrends.maxX, "Incoming Trends must not shift horizontally")
            assertTrue(exitingWave.minY < 88, "Outgoing Wave should slide upward, got minY=${exitingWave.minY}")
            assertTrue(enteringTrends.maxY > 167, "Incoming Trends should enter from bottom, got maxY=${enteringTrends.maxY}")

            routeScene.settle()
            val settledTrends = assertNotNull(routeScene.frame().boundsOf(::isReddish))
            assertEquals(88, settledTrends.minY)
            assertEquals(167, settledTrends.maxY)

            // Moving up the sidebar: Trends -> Wave (outgoing exits downward, incoming enters from top).
            routeScene.navigate(AppRoute.Wave)
            routeScene.frame()
            routeScene.frame() // Start the animation clock after the target was composed.
            val upFrame = routeScene.frame(deltaMillis = 64)
            val exitingTrends = assertNotNull(upFrame.boundsOf(::isReddish), "Outgoing Trends should still be visible mid-transition")
            val enteringWave = assertNotNull(upFrame.boundsOf(::isGreenish), "Incoming Wave should be visible mid-transition")
            assertEquals(88, exitingTrends.minX, "Outgoing Trends must not shift horizontally")
            assertEquals(167, exitingTrends.maxX, "Outgoing Trends must not shift horizontally")
            assertEquals(88, enteringWave.minX, "Incoming Wave must not shift horizontally")
            assertEquals(167, enteringWave.maxX, "Incoming Wave must not shift horizontally")
            assertTrue(exitingTrends.maxY > 167, "Outgoing Trends should slide downward, got maxY=${exitingTrends.maxY}")
            assertTrue(enteringWave.minY < 88, "Incoming Wave should enter from top, got minY=${enteringWave.minY}")

            routeScene.settle()
            val settledWave = assertNotNull(routeScene.frame().boundsOf(::isGreenish))
            assertEquals(88, settledWave.minY)
            assertEquals(167, settledWave.maxY)
        } finally {
            routeScene.close()
        }
    }

    private data class PixelBounds(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int)

    private fun isGreenish(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        return g - r > 28
    }

    private fun isReddish(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        return r - g > 20
    }

    private fun Image.boundsOf(predicate: (Int) -> Boolean): PixelBounds? {
        val bitmap = Bitmap.makeFromImage(this)
        return try {
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    if (predicate(bitmap.getColor(x, y))) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (minX == Int.MAX_VALUE) null else PixelBounds(minX, maxX, minY, maxY)
        } finally {
            bitmap.close()
        }
    }

    private class DesktopTabScene {
        private var route by mutableStateOf<AppRoute>(AppRoute.Wave)
        private var nowNanos = 0L
        private val scene = ImageComposeScene(width = 256, height = 256, density = Density(1f)) {
            Box(Modifier.fillMaxSize().background(shellColor)) {
                AppRouteTransition(
                    targetRoute = route,
                    direction = NavDirection.Tab,
                    skipAnimation = false,
                    narrow = false,
                ) { renderedRoute ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val color = when (renderedRoute) {
                            AppRoute.Wave -> Color.Green
                            AppRoute.Trends -> Color.Red
                            else -> Color.Yellow
                        }
                        Box(Modifier.size(80.dp).background(color))
                    }
                }
            }
        }

        init {
            frame()
            frame()
        }

        fun navigate(route: AppRoute) {
            this.route = route
        }

        fun frame(deltaMillis: Long = 16): Image {
            nowNanos += deltaMillis * 1_000_000L
            return scene.render(nowNanos)
        }

        fun settle() {
            repeat(24) { frame() }
        }

        fun close() = scene.close()
    }

    private class RouteScene {
        private var route by mutableStateOf<AppRoute>(AppRoute.Wave)
        private var direction by mutableStateOf(NavDirection.Forward)
        private var skipAnimation by mutableStateOf(false)
        private var nowNanos = 0L
        private val scene = ImageComposeScene(width = 256, height = 256, density = Density(1f)) {
            Box(Modifier.fillMaxSize().background(shellColor)) {
                AppRouteTransition(targetRoute = route, direction = direction, skipAnimation = skipAnimation) { renderedRoute ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        when (renderedRoute) {
                            AppRoute.Wave -> Box(Modifier.size(128.dp).background(Color.Green))
                            AppRoute.Search -> Box(Modifier.fillMaxSize().background(Color.Red))
                            else -> Box(Modifier.fillMaxSize().background(Color.Yellow))
                        }
                    }
                }
            }
        }

        init {
            frame()
            frame()
        }

        fun navigate(route: AppRoute, direction: NavDirection = NavDirection.Forward, skipAnimation: Boolean = false) {
            this.direction = direction
            this.skipAnimation = skipAnimation
            this.route = route
        }

        fun frame(deltaMillis: Long = 16): Image {
            nowNanos += deltaMillis * 1_000_000L
            return scene.render(nowNanos)
        }

        fun settle() {
            repeat(20) { frame() }
        }

        fun close() = scene.close()
    }

    private fun Image.pixel(x: Int, y: Int): Int {
        val bitmap = Bitmap.makeFromImage(this)
        return try {
            bitmap.getColor(x, y)
        } finally {
            bitmap.close()
        }
    }

    private companion object {
        val shellColor = Color(0xFF203040)
    }
}
