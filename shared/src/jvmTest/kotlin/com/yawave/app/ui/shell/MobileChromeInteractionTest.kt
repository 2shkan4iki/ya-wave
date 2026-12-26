package com.yawave.app.ui.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
class MobileChromeInteractionTest {
    @Test
    fun transparentTopBarBlocksPageTapsAndKeepsButtonsWorking() {
        var pageTaps = 0
        var profileTaps = 0
        val controller = MobileTopBarController(initialRoute = AppRoute.Wave)
        val scene = ImageComposeScene(width = 400, height = 120, density = Density(1f)) {
            YaWaveTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().clickable { pageTaps++ })
                    MobileTopBar(
                        state = AppUiState(route = AppRoute.Wave),
                        controller = controller,
                        onBack = {},
                        onOpenSearch = {},
                        onOpenProfile = { profileTaps++ },
                    )
                }
            }
        }
        try {
            scene.render()
            scene.tap(200f, 28f)
            assertEquals(0, pageTaps, "Transparent bar background must intercept page taps")
            scene.tap(28f, 28f)
            assertEquals(1, profileTaps, "Child controls must still receive taps")
            scene.tap(200f, 100f)
            assertEquals(1, pageTaps, "Page content outside the bar must remain interactive")
        } finally {
            scene.close()
        }
    }

    @Test
    fun bottomBarPaddingBlocksPageTapsAndKeepsNavigationWorking() {
        var pageTaps = 0
        var selected: AppRoute? = null
        val scene = ImageComposeScene(width = 400, height = 100, density = Density(1f)) {
            YaWaveTheme {
                CompositionLocalProvider(LocalIsMobileLayout provides true) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().clickable { pageTaps++ })
                        MobileNavbar(
                            currentRoute = AppRoute.Wave,
                            onSelectRoute = { selected = it },
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            }
        }
        try {
            scene.render()
            scene.tap(2f, 40f)
            assertEquals(0, pageTaps, "Bar side padding must intercept page taps")
            scene.tap(42f, 40f)
            assertEquals(AppRoute.Wave, selected)
            scene.tap(200f, 90f)
            assertEquals(1, pageTaps)
        } finally {
            scene.close()
        }
    }

    @Test
    fun topBarTitleTapInvokesScrollToTopWithoutTriggeringOnBackButton() {
        var titleTaps = 0
        var backTaps = 0
        val route = AppRoute.ListPage(target = "likes", title = "Мне нравится")
        val controller = MobileTopBarController(initialRoute = route)
        controller.update(
            token = "playlist",
            route = route,
            title = "Мне нравится",
            transparentBackground = false,
            onTitleClick = { titleTaps++ },
        )
        val scene = ImageComposeScene(width = 400, height = 80, density = Density(1f)) {
            YaWaveTheme {
                MobileTopBar(
                    state = AppUiState(route = route),
                    controller = controller,
                    onBack = { backTaps++ },
                    onOpenSearch = {},
                )
            }
        }
        try {
            scene.render()
            scene.tap(200f, 26f)
            assertEquals(1, titleTaps, "Tapping the playlist title bar should invoke onTitleClick")
            assertEquals(0, backTaps)
            scene.tap(28f, 26f)
            assertEquals(1, backTaps, "Back button should still handle its own click")
            assertEquals(1, titleTaps, "Back button tap must not trigger onTitleClick")
        } finally {
            scene.close()
        }
    }

    @Test
    fun nonInteractiveUnderlayTopBarIgnoresTapsAndUsesExplicitRoute() {
        var backTaps = 0
        var searchTaps = 0
        var titleTaps = 0
        val currentRoute = AppRoute.ListPage(target = "likes", title = "Мне нравится")
        val prevRoute = AppRoute.Collection
        val controller = MobileTopBarController(initialRoute = prevRoute)
        controller.update(
            token = "prev",
            route = prevRoute,
            title = "Коллекция",
            onTitleClick = { titleTaps++ },
        )
        val scene = ImageComposeScene(width = 400, height = 80, density = Density(1f)) {
            YaWaveTheme {
                MobileTopBar(
                    state = AppUiState(route = currentRoute),
                    route = prevRoute,
                    controller = controller,
                    onBack = { backTaps++ },
                    onOpenSearch = { searchTaps++ },
                    interactive = false,
                    animateBackground = false,
                )
            }
        }
        try {
            scene.render()
            scene.tap(28f, 26f)
            scene.tap(200f, 26f)
            scene.tap(372f, 26f)
            assertEquals(0, backTaps)
            assertEquals(0, titleTaps)
            assertEquals(0, searchTaps)
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.tap(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Press, Offset(x, y))
        sendPointerEvent(PointerEventType.Release, Offset(x, y))
        render()
    }
}
