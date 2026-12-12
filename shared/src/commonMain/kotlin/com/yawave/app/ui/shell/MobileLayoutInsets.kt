package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.state.AppRoute

/** Height of the translucent mobile top bar + top safe area inset (0.dp on desktop). */
val LocalMobileTopOverlayPadding = compositionLocalOf { 0.dp }

/** Height of the translucent mobile bottom chrome (MiniPlayer + MobileNavbar + bottom safe inset, 0.dp on desktop). */
val LocalMobileBottomOverlayPadding = compositionLocalOf { 0.dp }

data class MobileTopBarSearchConfig(
    val query: String,
    val placeholder: String,
    val onQueryChange: (String) -> Unit,
    val searchGlow: Boolean = false,
    val clearOnCollapse: Boolean = false,
)

private data class MobileTopBarRegistration(
    val route: AppRoute,
    val order: Long,
    val title: String?,
    val transparentBackground: Boolean,
    val lightIconsOnTransparent: Boolean,
    val searchConfig: MobileTopBarSearchConfig?,
    val waveContextPill: (@Composable () -> Unit)?,
    val trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)? = null,
    val contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)?,
    val onTitleClick: (() -> Unit)? = null,
)

class MobileTopBarController(initialRoute: AppRoute = AppRoute.Wave) {
    private var nextOrder = 1L
    private val registrations = mutableStateMapOf<Any, MobileTopBarRegistration>()

    var currentRoute: AppRoute by mutableStateOf(initialRoute)
        private set

    var searchExpanded: Boolean by mutableStateOf(initialRoute == AppRoute.Search)

    private val activeRegistration: MobileTopBarRegistration?
        get() = registrations.values
            .asSequence()
            .filter { it.route == currentRoute }
            .maxByOrNull { it.order }

    val title: String?
        get() = activeRegistration?.title

    val transparentBackground: Boolean
        get() = activeRegistration?.transparentBackground ?: false

    val lightIconsOnTransparent: Boolean
        get() = activeRegistration?.lightIconsOnTransparent ?: false

    val searchConfig: MobileTopBarSearchConfig?
        get() = activeRegistration?.searchConfig?.let { config ->
            config.copy(onQueryChange = ::updateSearchQuery)
        }

    val waveContextPill: (@Composable () -> Unit)?
        get() = activeRegistration?.waveContextPill

    val trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)?
        get() = activeRegistration?.trailingAction

    val contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)?
        get() = activeRegistration?.contextMenu

    val onTitleClick: (() -> Unit)?
        get() = activeRegistration?.onTitleClick

    fun syncRoute(route: AppRoute) {
        if (currentRoute != route) {
            currentRoute = route
            searchExpanded = route == AppRoute.Search
        }
    }

    fun openSearchExpanded() {
        searchExpanded = true
    }

    private fun updateSearchQuery(query: String) {
        val registration = activeRegistration ?: return
        val config = registration.searchConfig ?: return
        val token = registrations.entries.firstOrNull { it.value === registration }?.key ?: return
        registrations[token] = registration.copy(searchConfig = config.copy(query = query))
        config.onQueryChange(query)
    }

    fun update(
        token: Any,
        route: AppRoute = currentRoute,
        title: String? = null,
        transparentBackground: Boolean = false,
        lightIconsOnTransparent: Boolean = false,
        searchConfig: MobileTopBarSearchConfig? = null,
        waveContextPill: (@Composable () -> Unit)? = null,
        trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)? = null,
        contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? = null,
        onTitleClick: (() -> Unit)? = null,
    ) {
        val existingOrder = registrations[token]?.order ?: nextOrder++
        registrations[token] = MobileTopBarRegistration(
            route = route,
            order = existingOrder,
            title = title,
            transparentBackground = transparentBackground,
            lightIconsOnTransparent = lightIconsOnTransparent,
            searchConfig = searchConfig,
            waveContextPill = waveContextPill,
            trailingAction = trailingAction,
            contextMenu = contextMenu,
            onTitleClick = onTitleClick,
        )
        if (route == currentRoute && searchConfig == null && currentRoute != AppRoute.Search) {
            searchExpanded = false
        }
    }

    fun clear(token: Any) {
        val removed = registrations.remove(token)
        if (removed != null && removed.route == currentRoute && activeRegistration?.searchConfig == null && currentRoute != AppRoute.Search) {
            searchExpanded = false
        }
    }
}

val LocalMobileTopBarController = compositionLocalOf<MobileTopBarController?> { null }

/**
 * True whenever AppShell is rendering in narrow/mobile layout, including overlays
 * such as FullscreenPlayer, TrackInfoSidePanel, and modals.
 */
val LocalIsMobileLayout = compositionLocalOf { false }

/** True when rendering a previous route as a swipe-back underlay; prevents overwriting active MobileTopBar registrations. */
val LocalIsSwipeBackUnderlay = compositionLocalOf { false }

@Composable
fun RegisterMobileTopBar(
    enabled: Boolean,
    title: String? = null,
    transparentBackground: Boolean = false,
    lightIconsOnTransparent: Boolean = false,
    searchConfig: MobileTopBarSearchConfig? = null,
    waveContextPill: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)? = null,
    contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
) {
    if (LocalIsSwipeBackUnderlay.current) return
    val controller = LocalMobileTopBarController.current ?: return
    val token = remember { Any() }
    val boundRoute = remember(controller) { controller.currentRoute }

    SideEffect {
        if (enabled) {
            controller.update(
                token = token,
                route = boundRoute,
                title = title,
                transparentBackground = transparentBackground,
                lightIconsOnTransparent = lightIconsOnTransparent,
                searchConfig = searchConfig,
                waveContextPill = waveContextPill,
                trailingAction = trailingAction,
                contextMenu = contextMenu,
                onTitleClick = onTitleClick,
            )
        } else {
            controller.clear(token)
        }
    }

    DisposableEffect(controller, token) {
        onDispose {
            controller.clear(token)
        }
    }
}
