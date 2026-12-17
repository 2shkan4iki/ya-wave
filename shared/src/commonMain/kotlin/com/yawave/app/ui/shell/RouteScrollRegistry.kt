package com.yawave.app.ui.shell

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow

/**
 * In-memory registry preserving scroll offsets per route key across navigation transitions.
 */
class RouteScrollRegistry {
    private val lazyListPositions = mutableMapOf<String, Pair<Int, Int>>()
    private val lazyGridPositions = mutableMapOf<String, Pair<Int, Int>>()
    private val scrollPositions = mutableMapOf<String, Int>()

    fun getLazyList(key: String): Pair<Int, Int> = lazyListPositions[key] ?: (0 to 0)

    fun saveLazyList(key: String, index: Int, offset: Int) {
        lazyListPositions[key] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
    }

    fun getLazyGrid(key: String): Pair<Int, Int> = lazyGridPositions[key] ?: (0 to 0)

    fun saveLazyGrid(key: String, index: Int, offset: Int) {
        lazyGridPositions[key] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
    }

    fun getScroll(key: String): Int = scrollPositions[key] ?: 0

    fun saveScroll(key: String, value: Int) {
        scrollPositions[key] = value.coerceAtLeast(0)
    }

    fun clear() {
        lazyListPositions.clear()
        lazyGridPositions.clear()
        scrollPositions.clear()
    }
}

val LocalRouteScrollRegistry = compositionLocalOf { RouteScrollRegistry() }

/**
 * When true (e.g. swipe-back underlay), restorable scroll states read the saved position
 * without overwriting the registry.
 */
val LocalRouteScrollReadOnly = compositionLocalOf { false }

@Composable
fun rememberRestorableLazyListState(key: String): LazyListState {
    val registry = LocalRouteScrollRegistry.current
    val readOnly = LocalRouteScrollReadOnly.current
    val initial = remember(registry, key) { registry.getLazyList(key) }
    val state = remember(registry, key) { LazyListState(initial.first, initial.second) }

    if (!readOnly) {
        LaunchedEffect(registry, key, state) {
            snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
                .collect { (index, offset) ->
                    registry.saveLazyList(key, index, offset)
                }
        }
        DisposableEffect(registry, key, state) {
            onDispose {
                registry.saveLazyList(
                    key,
                    state.firstVisibleItemIndex,
                    state.firstVisibleItemScrollOffset,
                )
            }
        }
    }
    return state
}

@Composable
fun rememberRestorableLazyGridState(key: String): LazyGridState {
    val registry = LocalRouteScrollRegistry.current
    val readOnly = LocalRouteScrollReadOnly.current
    val initial = remember(registry, key) { registry.getLazyGrid(key) }
    val state = remember(registry, key) { LazyGridState(initial.first, initial.second) }

    if (!readOnly) {
        LaunchedEffect(registry, key, state) {
            snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
                .collect { (index, offset) ->
                    registry.saveLazyGrid(key, index, offset)
                }
        }
        DisposableEffect(registry, key, state) {
            onDispose {
                registry.saveLazyGrid(
                    key,
                    state.firstVisibleItemIndex,
                    state.firstVisibleItemScrollOffset,
                )
            }
        }
    }
    return state
}

@Composable
fun rememberRestorableScrollState(key: String): ScrollState {
    val registry = LocalRouteScrollRegistry.current
    val readOnly = LocalRouteScrollReadOnly.current
    val initial = remember(registry, key) { registry.getScroll(key) }
    val state = remember(registry, key) { ScrollState(initial) }

    if (!readOnly) {
        LaunchedEffect(registry, key, state) {
            snapshotFlow { state.value }
                .collect { value ->
                    registry.saveScroll(key, value)
                }
        }
        DisposableEffect(registry, key, state) {
            onDispose {
                registry.saveScroll(key, state.value)
            }
        }
    }
    return state
}
