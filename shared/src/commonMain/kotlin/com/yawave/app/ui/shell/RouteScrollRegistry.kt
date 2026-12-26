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
    private val scopeOrder = LinkedHashSet<Long>()

    private fun trackScope(key: String) {
        val scopeId = extractScopeId(key) ?: return
        scopeOrder.remove(scopeId)
        scopeOrder.add(scopeId)
        while (scopeOrder.size > MAX_SCOPES) {
            val oldest = scopeOrder.firstOrNull() ?: break
            evictScope(oldest)
        }
    }

    fun getLazyList(key: String): Pair<Int, Int> = lazyListPositions[key] ?: (0 to 0)

    fun saveLazyList(key: String, index: Int, offset: Int) {
        lazyListPositions[key] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
        trackScope(key)
    }

    fun getLazyGrid(key: String): Pair<Int, Int> = lazyGridPositions[key] ?: (0 to 0)

    fun saveLazyGrid(key: String, index: Int, offset: Int) {
        lazyGridPositions[key] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
        trackScope(key)
    }

    fun getScroll(key: String): Int = scrollPositions[key] ?: 0

    fun saveScroll(key: String, value: Int) {
        scrollPositions[key] = value.coerceAtLeast(0)
        trackScope(key)
    }

    fun evictScope(scopeId: Long) {
        if (scopeId == 0L) return
        val prefix = "$scopeId:"
        lazyListPositions.keys.removeAll { it.startsWith(prefix) }
        lazyGridPositions.keys.removeAll { it.startsWith(prefix) }
        scrollPositions.keys.removeAll { it.startsWith(prefix) }
        scopeOrder.remove(scopeId)
    }

    fun pruneScopesNotIn(activeScopeIds: Set<Long>) {
        fun isStale(key: String): Boolean {
            val scopeId = extractScopeId(key) ?: return false
            return scopeId !in activeScopeIds
        }
        lazyListPositions.keys.removeAll(::isStale)
        lazyGridPositions.keys.removeAll(::isStale)
        scrollPositions.keys.removeAll(::isStale)
        scopeOrder.removeAll { it !in activeScopeIds }
    }

    fun clear() {
        lazyListPositions.clear()
        lazyGridPositions.clear()
        scrollPositions.clear()
        scopeOrder.clear()
    }

    companion object {
        const val MAX_SCOPES = 64
    }
}

val LocalRouteScrollRegistry = compositionLocalOf { RouteScrollRegistry() }

/**
 * Navigation history entry ID scoping scroll restoration to a specific back-stack entry.
 * `0L` disables scoping (backward-compatible default for standalone tests).
 */
val LocalRouteScrollScopeId = compositionLocalOf { 0L }

/**
 * When true (e.g. swipe-back underlay), restorable scroll states read the saved position
 * without overwriting the registry.
 */
val LocalRouteScrollReadOnly = compositionLocalOf { false }

private fun scopedKey(scopeId: Long, key: String): String =
    if (scopeId != 0L) "$scopeId:$key" else key

private fun extractScopeId(key: String): Long? {
    val sep = key.indexOf(':')
    if (sep <= 0) return null
    return key.substring(0, sep).toLongOrNull()?.takeIf { it != 0L }
}

@Composable
fun rememberRestorableLazyListState(key: String): LazyListState {
    val registry = LocalRouteScrollRegistry.current
    val readOnly = LocalRouteScrollReadOnly.current
    val effectiveKey = scopedKey(LocalRouteScrollScopeId.current, key)
    val initial = remember(registry, effectiveKey) { registry.getLazyList(effectiveKey) }
    val state = remember(registry, effectiveKey) { LazyListState(initial.first, initial.second) }

    if (!readOnly) {
        LaunchedEffect(registry, effectiveKey, state) {
            snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
                .collect { (index, offset) ->
                    registry.saveLazyList(effectiveKey, index, offset)
                }
        }
        DisposableEffect(registry, effectiveKey, state) {
            onDispose {
                registry.saveLazyList(
                    effectiveKey,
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
    val effectiveKey = scopedKey(LocalRouteScrollScopeId.current, key)
    val initial = remember(registry, effectiveKey) { registry.getLazyGrid(effectiveKey) }
    val state = remember(registry, effectiveKey) { LazyGridState(initial.first, initial.second) }

    if (!readOnly) {
        LaunchedEffect(registry, effectiveKey, state) {
            snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
                .collect { (index, offset) ->
                    registry.saveLazyGrid(effectiveKey, index, offset)
                }
        }
        DisposableEffect(registry, effectiveKey, state) {
            onDispose {
                registry.saveLazyGrid(
                    effectiveKey,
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
    val effectiveKey = scopedKey(LocalRouteScrollScopeId.current, key)
    val initial = remember(registry, effectiveKey) { registry.getScroll(effectiveKey) }
    val state = remember(registry, effectiveKey) { ScrollState(initial) }

    if (!readOnly) {
        LaunchedEffect(registry, effectiveKey, state) {
            snapshotFlow { state.value }
                .collect { value ->
                    registry.saveScroll(effectiveKey, value)
                }
        }
        DisposableEffect(registry, effectiveKey, state) {
            onDispose {
                registry.saveScroll(effectiveKey, state.value)
            }
        }
    }
    return state
}
