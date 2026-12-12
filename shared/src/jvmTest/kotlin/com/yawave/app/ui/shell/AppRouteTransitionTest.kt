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
