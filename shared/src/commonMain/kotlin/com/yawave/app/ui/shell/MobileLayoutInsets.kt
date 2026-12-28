package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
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

@Immutable
data class MobileTopBarWaveContextPill(
    val text: String,
    val closeContentDescription: String,
    val useDarkContent: Boolean,
    val hasMediaBackdrop: Boolean,
    val loading: Boolean = false,
)

private data class MobileTopBarRegistration(
    val route: AppRoute,
    val order: Long,
    val title: String?,
    val transparentBackground: Boolean,
    val lightIconsOnTransparent: Boolean,
    val searchConfig: MobileTopBarSearchConfig?,
    val waveContextPill: MobileTopBarWaveContextPill?,
    val trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)? = null,
    val contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)?,
    val onTitleClick: (() -> Unit)? = null,
)

private const val MAX_ROUTE_SNAPSHOTS = 16

class MobileTopBarController(initialRoute: AppRoute = AppRoute.Wave) {
    private var nextOrder = 1L
    private val registrations = mutableStateMapOf<Any, MobileTopBarRegistration>()
    private val waveContextResetCallbacks = mutableMapOf<Any, () -> Unit>()
    private val routeSnapshots = LinkedHashMap<AppRoute, MobileTopBarRegistration>()
    private val routeResetSnapshots = LinkedHashMap<AppRoute, () -> Unit>()
    private var pendingSeed: MobileTopBarRegistration? = null
    private var pendingSeedReset: (() -> Unit)? = null

    var currentRoute: AppRoute by mutableStateOf(initialRoute)
        private set

    var searchExpanded: Boolean by mutableStateOf(initialRoute == AppRoute.Search)

    private val activeRegistration: MobileTopBarRegistration?
        get() = registrations.values
            .asSequence()
            .filter { it.route == currentRoute }
            .maxByOrNull { it.order }
            ?: pendingSeed?.takeIf { it.route == currentRoute }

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

    val waveContextPill: MobileTopBarWaveContextPill?
        get() = activeRegistration?.waveContextPill

    val onWaveContextReset: (() -> Unit)?
        get() {
            val registration = activeRegistration ?: return null
            val token = registrations.entries.firstOrNull { it.value === registration }?.key
            return if (token != null) waveContextResetCallbacks[token] else pendingSeedReset
        }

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
            if (pendingSeed?.route != route) {
                pendingSeed = null
                pendingSeedReset = null
            }
        }
    }

    /**
     * Copies the active registration snapshot from an underlay controller so the
     * foreground bar matches on the first frame after swipe-back completes.
     */
    fun seedFrom(other: MobileTopBarController) {
        val reg = other.activeRegistration ?: return
        pendingSeed = reg.copy(order = 0L)
        pendingSeedReset = other.onWaveContextReset
        if (reg.route == currentRoute) {
            searchExpanded = reg.route == AppRoute.Search
        }
    }

    /**
     * Copies the latest recorded registration snapshot for [route] from [other]
     * so a newly created underlay controller matches on its first frame.
     */
    fun seedFromRoute(other: MobileTopBarController, route: AppRoute) {
        val reg = other.routeSnapshots[route] ?: return
        pendingSeed = reg.copy(order = 0L)
        pendingSeedReset = null
        if (reg.route == currentRoute) {
            searchExpanded = reg.route == AppRoute.Search
        }
    }

    private fun recordRouteSnapshot(
        route: AppRoute,
        registration: MobileTopBarRegistration,
        @Suppress("UNUSED_PARAMETER") onWaveContextReset: (() -> Unit)?,
    ) {
        routeSnapshots.remove(route)
        routeSnapshots[route] = registration.copy(
            order = 0L,
            searchConfig = registration.searchConfig?.copy(onQueryChange = {}),
            contextMenu = if (registration.contextMenu != null) { _, _ -> } else null,
            onTitleClick = null,
        )
        routeResetSnapshots.remove(route)
        while (routeSnapshots.size > MAX_ROUTE_SNAPSHOTS) {
            val oldest = routeSnapshots.keys.firstOrNull() ?: break
            routeSnapshots.remove(oldest)
            routeResetSnapshots.remove(oldest)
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
        waveContextPill: MobileTopBarWaveContextPill? = null,
        onWaveContextReset: (() -> Unit)? = null,
        trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)? = null,
        contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? = null,
        onTitleClick: (() -> Unit)? = null,
    ) {
        if (onWaveContextReset != null) {
            waveContextResetCallbacks[token] = onWaveContextReset
        } else {
            waveContextResetCallbacks.remove(token)
        }
        val existing = registrations[token]
        val existingOrder = existing?.order ?: nextOrder++
        val updated = MobileTopBarRegistration(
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
        if (updated != existing) {
            registrations[token] = updated
        }
        recordRouteSnapshot(route, updated, onWaveContextReset)
        if (route == currentRoute) {
            pendingSeed = null
            pendingSeedReset = null
        }
        if (route == currentRoute && searchConfig == null && currentRoute != AppRoute.Search && searchExpanded) {
            searchExpanded = false
        }
    }

    fun clear(token: Any) {
        waveContextResetCallbacks.remove(token)
        val removed = registrations.remove(token)
        if (removed != null && removed.route == currentRoute && activeRegistration?.searchConfig == null && currentRoute != AppRoute.Search && searchExpanded) {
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

/** True when rendering a previous route as a swipe-back underlay. */
val LocalIsSwipeBackUnderlay = compositionLocalOf { false }

@Composable
fun RegisterMobileTopBar(
    enabled: Boolean,
    title: String? = null,
    transparentBackground: Boolean = false,
    lightIconsOnTransparent: Boolean = false,
    searchConfig: MobileTopBarSearchConfig? = null,
    waveContextPill: MobileTopBarWaveContextPill? = null,
    onWaveContextReset: (() -> Unit)? = null,
    trailingAction: (@Composable (iconTint: Color, buttonBg: Color) -> Unit)? = null,
    contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
) {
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
                onWaveContextReset = onWaveContextReset,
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
