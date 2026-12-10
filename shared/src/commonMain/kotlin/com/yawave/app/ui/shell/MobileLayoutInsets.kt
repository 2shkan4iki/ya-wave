package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
)

class MobileTopBarController {
    private var ownerToken: Any? = null

    var title: String? by mutableStateOf(null)
        private set

    var transparentBackground: Boolean by mutableStateOf(false)
        private set

    var searchConfig: MobileTopBarSearchConfig? by mutableStateOf(null)
        private set

    var searchExpanded: Boolean by mutableStateOf(false)

    var waveContextPill: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    var contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? by mutableStateOf(null)
        private set

    private var lastRoute: AppRoute? = null

    fun onRouteChanged(route: AppRoute) {
        if (lastRoute != route) {
            lastRoute = route
            searchExpanded = route == AppRoute.Search
        }
    }

    fun openSearchExpanded() {
        searchExpanded = true
    }

    fun update(
        token: Any,
        title: String? = null,
        transparentBackground: Boolean = false,
        searchConfig: MobileTopBarSearchConfig? = null,
        waveContextPill: (@Composable () -> Unit)? = null,
        contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? = null,
    ) {
        ownerToken = token
        this.title = title
        this.transparentBackground = transparentBackground
        this.searchConfig = searchConfig
        this.waveContextPill = waveContextPill
        this.contextMenu = contextMenu
        if (searchConfig == null) {
            searchExpanded = false
        }
    }

    fun clear(token: Any) {
        if (ownerToken === token) {
            ownerToken = null
            title = null
            transparentBackground = false
            searchConfig = null
            waveContextPill = null
            contextMenu = null
            searchExpanded = false
        }
    }
}

val LocalMobileTopBarController = compositionLocalOf<MobileTopBarController?> { null }

@Composable
fun RegisterMobileTopBar(
    enabled: Boolean,
    title: String? = null,
    transparentBackground: Boolean = false,
    searchConfig: MobileTopBarSearchConfig? = null,
    waveContextPill: (@Composable () -> Unit)? = null,
    contextMenu: (@Composable (expanded: Boolean, onDismiss: () -> Unit) -> Unit)? = null,
) {
    val controller = LocalMobileTopBarController.current ?: return
    val token = remember { Any() }

    SideEffect {
        if (enabled) {
            controller.update(
                token = token,
                title = title,
                transparentBackground = transparentBackground,
                searchConfig = searchConfig,
                waveContextPill = waveContextPill,
                contextMenu = contextMenu,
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
