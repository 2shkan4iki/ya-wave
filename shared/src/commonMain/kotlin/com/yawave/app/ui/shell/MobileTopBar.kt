package com.yawave.app.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CenteredHeaderBar
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.screens.WaveContextPill
import com.yawave.app.ui.screens.resolveWaveSurfacePalette
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.OfflineSection
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.delay

internal val MOBILE_TOP_BAR_HEIGHT = 52.dp

internal fun isMobileTopLevelRoute(route: AppRoute): Boolean = when (route) {
    AppRoute.Wave,
    AppRoute.Trends,
    AppRoute.Concerts,
    AppRoute.NonMusic,
    AppRoute.Collection,
    -> true
    else -> false
}

private fun defaultMobileRouteTitle(
    route: AppRoute,
    state: AppUiState,
    strings: AppStrings,
): String = when (route) {
    AppRoute.Wave -> ""
    AppRoute.Search -> strings.navSearch
    AppRoute.Trends -> strings.navTrends
    AppRoute.Concerts -> strings.navConcerts
    AppRoute.NonMusic -> strings.navNonMusic
    AppRoute.Collection -> strings.navCollection
    is AppRoute.CollectionSection -> route.title.ifBlank { strings.navCollection }
    is AppRoute.ListPage -> state.listPage.title.ifBlank { route.title }
    is AppRoute.Artist -> state.artistPage.data?.name.orEmpty()
    AppRoute.Artists -> strings.favoriteArtists
    AppRoute.Settings -> strings.settings
    is AppRoute.SettingsDetail -> when (route.section) {
        SettingsSection.GeneralPlayback -> strings.settingsGeneralPlayback
        SettingsSection.DjMix -> strings.settingsDjMix
        SettingsSection.Ai -> strings.settingsAi
        SettingsSection.Appearance -> strings.settingsAppearance
        SettingsSection.Slopless -> strings.settingsSlopless
        SettingsSection.Censorship -> strings.settingsCensorship
        SettingsSection.SidebarSections -> strings.settingsNavigationBar
        SettingsSection.Notifications -> strings.settingsNotifications
        SettingsSection.System -> strings.settingsSystem
        SettingsSection.Network -> strings.settingsNetwork
        SettingsSection.Storage -> strings.settingsStorage
        SettingsSection.OfflineRoom -> strings.settingsOfflineRoom
        SettingsSection.DevTools -> strings.settingsDevTools
    }
    is AppRoute.Grid -> route.title
    AppRoute.Chart -> strings.chart
    AppRoute.History -> strings.listeningHistory
    is AppRoute.ArtistFamiliar -> route.artistName.ifBlank { strings.familiarToYou }
    is AppRoute.Landing -> route.title.ifBlank { strings.navSectionFallback }
    is AppRoute.Offline -> when (route.section) {
        OfflineSection.Hub -> strings.offlineHubTitle
        OfflineSection.Tracks -> strings.offlineTracksTitle
        OfflineSection.Playlists -> strings.offlinePlaylistsTitle
        OfflineSection.Albums -> strings.offlineAlbumsTitle
        OfflineSection.Artists -> strings.offlineArtistsTitle
    }
    AppRoute.SyncRoom -> strings.settingsOfflineRoom
}

@Composable
fun MobileTopBar(
    state: AppUiState,
    controller: MobileTopBarController,
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenProfile: () -> Unit = {},
    modifier: Modifier = Modifier,
    route: AppRoute = state.route,
    interactive: Boolean = true,
    animateBackground: Boolean = interactive,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isWave = route is AppRoute.Wave
    val isTopLevel = isMobileTopLevelRoute(route)

    val isTransparent = isWave || (controller.transparentBackground && !controller.searchExpanded)
    val lightMode = LocalLightMode.current
    val targetBgFactor = if (isTransparent) 0f else 1f
    val bgFactorState = if (animateBackground) {
        key(route) {
            animateFloatAsState(
                targetValue = targetBgFactor,
                animationSpec = tween(durationMillis = 180),
                label = "mobileTopBarBgFactor",
            )
        }
    } else {
        null
    }

    var moreMenuOpen by remember(route) { mutableStateOf(false) }

    val baseBg = colors.backgroundColorPrimaryEnabledContent

    val useLightOverlayIcons = isTransparent && controller.lightIconsOnTransparent
    val iconTint = if (useLightOverlayIcons) Color.White else colors.controlsColorPrimaryTextEnabledVariant
    val buttonBg = when {
        useLightOverlayIcons -> Color.Black.copy(alpha = 0.28f)
        isTransparent -> colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.72f)
        else -> Color.Transparent
    }
    val searchFocusRequester = remember { FocusRequester() }
    val activeSearch = controller.searchConfig
    LaunchedEffect(interactive, controller.searchExpanded, activeSearch != null) {
        if (interactive && controller.searchExpanded && activeSearch != null) {
            withFrameNanos { }
            delay(180L)
            if (interactive && controller.searchExpanded && controller.searchConfig != null) {
                runCatching { searchFocusRequester.requestFocus() }
            }
        }
    }

    val resolvedTitle = controller.title ?: defaultMobileRouteTitle(route, state, strings)
    val titleClickAction = if (interactive && !controller.searchExpanded && resolvedTitle.isNotBlank()) controller.onTitleClick else null
    val waveContextPill = controller.waveContextPill

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val bgFactor = bgFactorState?.value ?: targetBgFactor
                if (bgFactor > 0.01f) {
                    val extraBottomPx = if (lightMode) 0f else 20.dp.toPx()
                    val veilHeight = size.height + extraBottomPx
                    val brush = if (lightMode) {
                        Brush.verticalGradient(
                            0.00f to baseBg.copy(alpha = (0.88f * bgFactor).coerceIn(0f, 1f)),
                            1.00f to baseBg.copy(alpha = (0.78f * bgFactor).coerceIn(0f, 1f)),
                            startY = 0f,
                            endY = veilHeight,
                        )
                    } else {
                        Brush.verticalGradient(
                            0.00f to baseBg.copy(alpha = (0.58f * bgFactor).coerceIn(0f, 1f)),
                            0.62f to baseBg.copy(alpha = (0.30f * bgFactor).coerceIn(0f, 1f)),
                            1.00f to Color.Transparent,
                            startY = 0f,
                            endY = veilHeight,
                        )
                    }
                    drawRect(brush = brush, size = Size(size.width, veilHeight))
                }
            }
            .then(
                if (!interactive) {
                    Modifier
                } else if (titleClickAction != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = titleClickAction,
                    )
                } else {
                    // Consume only unconsumed tap transitions so empty bar space blocks page taps
                    // underneath without attaching a clickable node that swallows child misses.
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                event.changes.forEach { change ->
                                    if (!change.isConsumed && (change.changedToDown() || change.changedToUp())) {
                                        change.consume()
                                    }
                                }
                            }
                        }
                    }
                },
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        val leadingControls: @Composable () -> Unit = {
            // Left controls: Account avatar on top-level tabs; Back on nested routes
            if (isTopLevel) {
                val plusBrush = remember {
                    Brush.linearGradient(
                        listOf(Color(0xFFFF5C4D), Color(0xFFEB469F), Color(0xFF8341EF), Color(0xFF3F68F9)),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .then(
                            if (interactive) {
                                Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = onOpenProfile,
                                    )
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .then(
                                if (state.hasPlus) {
                                    Modifier.border(1.75.dp, plusBrush, CircleShape)
                                } else {
                                    Modifier.border(1.dp, colors.outlineColorPrimaryDisabled, CircleShape)
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        CoverImage(
                            url = state.avatarUrl,
                            size = 30.dp,
                            round = true,
                            requestPx = 100,
                        )
                    }
                }
            } else {
                MobileTopBarIconButton(
                    onClick = onBack,
                    backgroundColor = buttonBg,
                    enabled = interactive,
                ) {
                    YaIcon(
                        icon = YaIconId.ArrowLeft,
                        size = 20.dp,
                        tint = iconTint,
                        contentDescription = strings.back,
                    )
                }
            }
        }

        val trailingControls: @Composable () -> Unit = {
            // Right controls: Trailing action + Search + More menu
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!controller.searchExpanded) {
                    key(route) {
                        controller.trailingAction?.invoke(iconTint, buttonBg)
                    }
                }

                MobileTopBarIconButton(
                    onClick = {
                        if (activeSearch != null) {
                            val collapsing = controller.searchExpanded
                            controller.searchExpanded = !collapsing
                            if (collapsing && activeSearch.clearOnCollapse && activeSearch.query.isNotEmpty()) {
                                activeSearch.onQueryChange("")
                            }
                        } else {
                            controller.openSearchExpanded()
                            onOpenSearch()
                        }
                    },
                    backgroundColor = buttonBg,
                    enabled = interactive,
                ) {
                    YaIcon(
                        icon = if (controller.searchExpanded && activeSearch != null) YaIconId.CloseSmall else YaIconId.Search,
                        size = 20.dp,
                        tint = iconTint,
                        contentDescription = strings.navSearch,
                    )
                }

                val screenMenu = controller.contextMenu
                if (screenMenu != null) {
                    Box {
                        MobileTopBarIconButton(
                            onClick = { moreMenuOpen = !moreMenuOpen },
                            backgroundColor = buttonBg,
                            enabled = interactive,
                        ) {
                            YaIcon(
                                icon = YaIconId.More,
                                size = 20.dp,
                                tint = iconTint,
                                contentDescription = strings.more,
                            )
                        }

                        if (interactive) {
                            screenMenu(moreMenuOpen) { moreMenuOpen = false }
                        }
                    }
                }
            }
        }

        if (controller.searchExpanded && activeSearch != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MOBILE_TOP_BAR_HEIGHT)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                leadingControls()
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    YaTextField(
                        value = activeSearch.query,
                        onValueChange = if (interactive) activeSearch.onQueryChange else ({}),
                        placeholder = activeSearch.placeholder,
                        leadingIcon = YaIconId.Search,
                        height = 36.dp,
                        searchGlow = activeSearch.searchGlow,
                        focusRequester = if (interactive) searchFocusRequester else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                trailingControls()
            }
        } else {
            CenteredHeaderBar(
                leading = leadingControls,
                center = {
                    if (isWave && waveContextPill != null) {
                        val palette = remember(waveContextPill.useDarkContent, waveContextPill.hasMediaBackdrop) {
                            resolveWaveSurfacePalette(
                                isDark = !waveContextPill.useDarkContent,
                                hasMediaBackdrop = waveContextPill.hasMediaBackdrop,
                            )
                        }
                        WaveContextPill(
                            text = waveContextPill.text,
                            onReset = remember(controller, interactive) {
                                { if (interactive) controller.onWaveContextReset?.invoke() }
                            },
                            closeContentDescription = waveContextPill.closeContentDescription,
                            palette = palette,
                            compact = true,
                            loading = waveContextPill.loading,
                        )
                    } else if (resolvedTitle.isNotBlank()) {
                        Text(
                            text = resolvedTitle,
                            fontFamily = typo.headlineFontFamily,
                            color = iconTint,
                            fontSize = typo.fontSizeLabelL,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (titleClickAction != null) {
                                        Modifier
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = titleClickAction,
                                            )
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = 4.dp),
                        )
                    }
                },
                trailing = trailingControls,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MOBILE_TOP_BAR_HEIGHT)
                    .padding(horizontal = 10.dp),
                centerGap = 6.dp,
            )
        }
    }
}

@Composable
private fun MobileTopBarIconButton(
    onClick: () -> Unit,
    backgroundColor: Color,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(backgroundColor)
            .then(
                if (enabled) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
