package com.yawave.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.shell.LocalRouteScrollReadOnly
import com.yawave.app.ui.shell.LocalRouteScrollRegistry
import com.yawave.app.ui.shell.LocalRouteScrollScopeId
import com.yawave.app.ui.shell.RouteScrollRegistry
import com.yawave.app.ui.shell.rememberRestorableLazyGridState
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.shell.rememberRestorableScrollState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
class RouteScrollRestorationTest {

    @Test
    fun lazyListScrollPositionRestoresAfterNavigatingAwayAndBack() {
        val registry = RouteScrollRegistry()
        var currentRoute by mutableStateOf("list:a")
        var activeListState: LazyListState? = null
        var activeScope: CoroutineScope? = null

        val scene = ImageComposeScene(width = 400, height = 300, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalRouteScrollRegistry provides registry) {
                    activeScope = rememberCoroutineScope()
                    when (currentRoute) {
                        "list:a" -> {
                            val listState = rememberRestorableLazyListState("list:a")
                            activeListState = listState
                            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                                items(60) { idx ->
                                    Box(Modifier.fillMaxWidth().height(48.dp)) {
                                        Text("Item $idx")
                                    }
                                }
                            }
                        }
                        "list:b" -> {
                            val listState = rememberRestorableLazyListState("list:b")
                            activeListState = listState
                            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                                items(60) { idx ->
                                    Box(Modifier.fillMaxWidth().height(48.dp)) {
                                        Text("Other $idx")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        try {
            scene.render(0L).close()
            val initialState = assertNotNull(activeListState)
            assertEquals(0, initialState.firstVisibleItemIndex)

            // Scroll list:a to item 14, offset 22
            val scope = assertNotNull(activeScope)
            scope.launch {
                initialState.scrollToItem(14, 22)
            }
            scene.render(16_000_000L).close()
            scene.render(32_000_000L).close()
            assertEquals(14, initialState.firstVisibleItemIndex)
            assertEquals(22, initialState.firstVisibleItemScrollOffset)

            // Navigate away to list:b (disposes list:a)
            currentRoute = "list:b"
            scene.render(48_000_000L).close()
            scene.render(64_000_000L).close()
            val bState = assertNotNull(activeListState)
            assertEquals(0, bState.firstVisibleItemIndex)
            assertEquals(14 to 22, registry.getLazyList("list:a"))

            // Scroll list:b to item 5, offset 10
            scope.launch {
                bState.scrollToItem(5, 10)
            }
            scene.render(80_000_000L).close()
            scene.render(96_000_000L).close()
            assertEquals(5 to 10, registry.getLazyList("list:b"))

            // Navigate back to list:a -> position (14, 22) must be restored
            currentRoute = "list:a"
            scene.render(112_000_000L).close()
            scene.render(128_000_000L).close()
            val restoredState = assertNotNull(activeListState)
            assertEquals(14, restoredState.firstVisibleItemIndex)
            assertEquals(22, restoredState.firstVisibleItemScrollOffset)
        } finally {
            scene.close()
        }
    }

    @Test
    fun readOnlyModeReadsSavedPositionWithoutOverwritingRegistry() {
        val registry = RouteScrollRegistry().apply {
            saveLazyList("artist:42", index = 9, offset = 18)
            saveLazyGrid("grid:albums", index = 6, offset = 12)
            saveScroll("settings:Appearance", value = 160)
        }

        var showUnderlay by mutableStateOf(true)
        var underlayListState: LazyListState? = null
        var underlayGridState: LazyGridState? = null
        var underlayScope: CoroutineScope? = null

        val scene = ImageComposeScene(width = 400, height = 300, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalRouteScrollRegistry provides registry,
                    LocalRouteScrollReadOnly provides true,
                ) {
                    underlayScope = rememberCoroutineScope()
                    if (showUnderlay) {
                        Column(Modifier.fillMaxSize()) {
                            val listState = rememberRestorableLazyListState("artist:42")
                            underlayListState = listState
                            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                                items(40) { idx ->
                                    Box(Modifier.fillMaxWidth().height(48.dp)) {
                                        Text("Row $idx")
                                    }
                                }
                            }

                            val gridState = rememberRestorableLazyGridState("grid:albums")
                            underlayGridState = gridState
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Fixed(2),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) {
                                items(30) { idx ->
                                    Box(Modifier.height(48.dp)) {
                                        Text("Grid $idx")
                                    }
                                }
                            }

                            val scrollState = rememberRestorableScrollState("settings:Appearance")
                            Column(Modifier.height(100.dp).verticalScroll(scrollState)) {
                                repeat(20) { idx ->
                                    Box(Modifier.height(30.dp)) { Text("Setting $idx") }
                                }
                            }
                            assertEquals(160, scrollState.value)
                        }
                    }
                }
            }
        }

        try {
            scene.render(0L).close()
            val listState = assertNotNull(underlayListState)
            val gridState = assertNotNull(underlayGridState)
            assertEquals(9, listState.firstVisibleItemIndex)
            assertEquals(18, listState.firstVisibleItemScrollOffset)
            assertEquals(6, gridState.firstVisibleItemIndex)
            assertEquals(12, gridState.firstVisibleItemScrollOffset)

            // Mutate underlay states and dispose underlay — registry must NOT be overwritten
            val scope = assertNotNull(underlayScope)
            scope.launch {
                listState.scrollToItem(0, 0)
                gridState.scrollToItem(0, 0)
            }
            scene.render(16_000_000L).close()
            showUnderlay = false
            scene.render(32_000_000L).close()

            assertEquals(9 to 18, registry.getLazyList("artist:42"))
            assertEquals(6 to 12, registry.getLazyGrid("grid:albums"))
            assertEquals(160, registry.getScroll("settings:Appearance"))

            registry.clear()
            assertEquals(0 to 0, registry.getLazyList("artist:42"))
            assertEquals(0 to 0, registry.getLazyGrid("grid:albums"))
            assertEquals(0, registry.getScroll("settings:Appearance"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun scopedScrollRestoresOnBackResetsOnFreshReopenAndIsolatesUnderlay() {
        val registry = RouteScrollRegistry()
        var currentRoute by mutableStateOf("list:a")
        var currentScopeId by mutableStateOf(2L)
        var underlayScopeId by mutableStateOf<Long?>(null)
        var activeListState: LazyListState? = null
        var underlayListState: LazyListState? = null
        var activeScope: CoroutineScope? = null

        val scene = ImageComposeScene(width = 400, height = 300, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalRouteScrollRegistry provides registry) {
                    activeScope = rememberCoroutineScope()
                    Column(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalRouteScrollScopeId provides currentScopeId) {
                            val listState = rememberRestorableLazyListState(currentRoute)
                            activeListState = listState
                            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                                items(60) { idx ->
                                    Box(Modifier.fillMaxWidth().height(48.dp)) {
                                        Text("Active $idx")
                                    }
                                }
                            }
                        }

                        val prevId = underlayScopeId
                        if (prevId != null) {
                            CompositionLocalProvider(
                                LocalRouteScrollScopeId provides prevId,
                                LocalRouteScrollReadOnly provides true,
                            ) {
                                val prevState = rememberRestorableLazyListState("list:a")
                                underlayListState = prevState
                                LazyColumn(state = prevState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    items(60) { idx ->
                                        Box(Modifier.fillMaxWidth().height(48.dp)) {
                                            Text("Underlay $idx")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        try {
            scene.render(0L).close()
            val scope = assertNotNull(activeScope)
            val listAInitial = assertNotNull(activeListState)
            scope.launch { listAInitial.scrollToItem(12, 16) }
            scene.render(16_000_000L).close()
            scene.render(32_000_000L).close()
            assertEquals(12, listAInitial.firstVisibleItemIndex)
            assertEquals(16, listAInitial.firstVisibleItemScrollOffset)

            // Push B (scope 3) while underlay peeks at A (scope 2)
            currentRoute = "list:b"
            currentScopeId = 3L
            underlayScopeId = 2L
            scene.render(48_000_000L).close()
            scene.render(64_000_000L).close()
            val listBState = assertNotNull(activeListState)
            val peekAState = assertNotNull(underlayListState)
            assertEquals(0, listBState.firstVisibleItemIndex)
            assertEquals(12, peekAState.firstVisibleItemIndex)
            assertEquals(16, peekAState.firstVisibleItemScrollOffset)

            // Back to A (same scope 2) -> restores (12, 16)
            underlayScopeId = null
            currentRoute = "list:a"
            currentScopeId = 2L
            scene.render(80_000_000L).close()
            scene.render(96_000_000L).close()
            val listARestored = assertNotNull(activeListState)
            assertEquals(12, listARestored.firstVisibleItemIndex)
            assertEquals(16, listARestored.firstVisibleItemScrollOffset)

            // Back to root (scope 1), then reopen A fresh with new scope 4 -> starts at (0, 0)
            currentRoute = "root"
            currentScopeId = 1L
            scene.render(112_000_000L).close()

            registry.evictScope(2L)
            currentRoute = "list:a"
            currentScopeId = 4L
            scene.render(128_000_000L).close()
            scene.render(144_000_000L).close()
            val listAFresh = assertNotNull(activeListState)
            assertEquals(0, listAFresh.firstVisibleItemIndex)
            assertEquals(0, listAFresh.firstVisibleItemScrollOffset)
            assertEquals(0 to 0, registry.getLazyList("2:list:a"))
        } finally {
            scene.close()
        }
    }
}
