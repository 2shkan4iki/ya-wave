package com.yawave.app.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AccountDropdownMenu
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaDropdownMenuItem
import com.yawave.app.ui.components.YaDropdownPopover
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.theme.YaWaveTheme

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
        SettingsSection.Appearance -> strings.settingsAppearance
        SettingsSection.Slopless -> strings.settingsSlopless
        SettingsSection.Censorship -> strings.settingsCensorship
        SettingsSection.SidebarSections -> strings.settingsSidebarSections
        SettingsSection.Network -> strings.settingsNetwork
    }
    is AppRoute.Grid -> route.title
    AppRoute.Chart -> strings.chart
    AppRoute.History -> strings.listeningHistory
    is AppRoute.Landing -> route.title.ifBlank { strings.navSectionFallback }
}

@Composable
fun MobileTopBar(
    state: AppUiState,
    controller: MobileTopBarController,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHistory: () -> Unit,
    onToggleTheme: () -> Unit,
    onSetDarkTheme: (Boolean) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSelectLang: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val route = state.route
    val isWave = route is AppRoute.Wave
    val isTopLevel = isMobileTopLevelRoute(route)

    val isTransparent = isWave || (controller.transparentBackground && !controller.searchExpanded)
    val bgAlpha by animateFloatAsState(
        targetValue = if (isTransparent) 0f else 0.86f,
        animationSpec = tween(durationMillis = 180),
        label = "mobileTopBarBgAlpha",
    )

    var accountMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember(route) { mutableStateOf(false) }

    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val bgBrush = if (bgAlpha > 0.01f) {
        Brush.verticalGradient(
            listOf(
                baseBg.copy(alpha = (bgAlpha + 0.08f).coerceAtMost(0.95f)),
                baseBg.copy(alpha = (bgAlpha * 0.88f).coerceAtMost(0.88f)),
            ),
        )
    } else {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
    }

    val useLightOverlayIcons = isWave || (isTransparent && controller.lightIconsOnTransparent)
    val iconTint = if (useLightOverlayIcons) Color.White else colors.controlsColorPrimaryTextEnabledVariant
    val buttonBg = when {
        useLightOverlayIcons -> Color.Black.copy(alpha = 0.28f)
        isTransparent -> colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.72f)
        else -> Color.Transparent
    }
    val searchFocusRequester = remember { FocusRequester() }
    val activeSearch = controller.searchConfig
    LaunchedEffect(controller.searchExpanded, activeSearch != null) {
        if (controller.searchExpanded && activeSearch != null) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(bgBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MOBILE_TOP_BAR_HEIGHT)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Left controls: Account avatar on top-level tabs; Back + Home on nested routes
            if (isTopLevel) {
                val plusBrush = remember {
                    Brush.linearGradient(
                        listOf(Color(0xFFFF5C4D), Color(0xFFEB469F), Color(0xFF8341EF), Color(0xFF3F68F9)),
                    )
                }
                Box {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { accountMenuOpen = !accountMenuOpen },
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
                    AccountDropdownMenu(
                        expanded = accountMenuOpen,
                        onDismiss = { accountMenuOpen = false },
                        accountName = state.accountName,
                        accountLogin = state.accountLogin,
                        avatarUrl = state.avatarUrl,
                        darkTheme = state.darkTheme,
                        themeMode = state.themeMode,
                        hasPlus = state.hasPlus,
                        lang = state.lang,
                        onOpenHistory = onOpenHistory,
                        onToggleTheme = onToggleTheme,
                        onSetDarkTheme = onSetDarkTheme,
                        onSetThemeMode = onSetThemeMode,
                        onSelectLang = onSelectLang,
                        onOpenSettings = onOpenSettings,
                        onOpenShortcuts = onOpenShortcuts,
                        onLogout = onLogout,
                        preferAbove = false,
                        horizontalAlignment = Alignment.Start,
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MobileTopBarIconButton(
                        onClick = onBack,
                        backgroundColor = buttonBg,
                    ) {
                        YaIcon(
                            icon = YaIconId.ArrowLeft,
                            size = 20.dp,
                            tint = iconTint,
                            contentDescription = strings.back,
                        )
                    }
                    MobileTopBarIconButton(
                        onClick = onGoHome,
                        backgroundColor = buttonBg,
                    ) {
                        MobileHomeIcon(
                            tint = iconTint,
                            size = 19.dp,
                        )
                    }
                }
            }

            // Center: Expanded Search field, Wave context pill, or page title
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    controller.searchExpanded && activeSearch != null -> {
                        YaTextField(
                            value = activeSearch.query,
                            onValueChange = activeSearch.onQueryChange,
                            placeholder = activeSearch.placeholder,
                            leadingIcon = YaIconId.Search,
                            height = 36.dp,
                            searchGlow = activeSearch.searchGlow,
                            focusRequester = searchFocusRequester,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    isWave && controller.waveContextPill != null -> {
                        controller.waveContextPill?.invoke()
                    }
                    else -> {
                        val resolvedTitle = controller.title ?: defaultMobileRouteTitle(route, state, strings)
                        if (resolvedTitle.isNotBlank()) {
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
                                    .padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }

            // Right controls: Search + More menu
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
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
                ) {
                    YaIcon(
                        icon = if (controller.searchExpanded && activeSearch != null) YaIconId.CloseSmall else YaIconId.Search,
                        size = 20.dp,
                        tint = iconTint,
                        contentDescription = strings.navSearch,
                    )
                }

                Box {
                    MobileTopBarIconButton(
                        onClick = { moreMenuOpen = !moreMenuOpen },
                        backgroundColor = buttonBg,
                    ) {
                        YaIcon(
                            icon = YaIconId.More,
                            size = 20.dp,
                            tint = iconTint,
                            contentDescription = strings.more,
                        )
                    }

                    val screenMenu = controller.contextMenu
                    if (screenMenu != null) {
                        screenMenu(moreMenuOpen) { moreMenuOpen = false }
                    } else {
                        YaDropdownPopover(
                            expanded = moreMenuOpen,
                            onDismissRequest = { moreMenuOpen = false },
                            preferAbove = false,
                            horizontalAlignment = Alignment.End,
                            minWidth = 220.dp,
                        ) {
                            YaDropdownMenuItem(
                                text = strings.listeningHistory,
                                onClick = {
                                    moreMenuOpen = false
                                    onOpenHistory()
                                },
                            )
                            YaDropdownMenuItem(
                                text = strings.settings,
                                onClick = {
                                    moreMenuOpen = false
                                    onOpenSettings()
                                },
                            )
                            YaDropdownMenuItem(
                                text = if (state.lang == "en") strings.languageRussian else strings.languageEnglish,
                                onClick = {
                                    moreMenuOpen = false
                                    onSelectLang(if (state.lang == "en") "ru" else "en")
                                },
                            )
                            YaDropdownMenuItem(
                                text = if (state.darkTheme) strings.themeLight else strings.themeDark,
                                onClick = {
                                    moreMenuOpen = false
                                    onToggleTheme()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MobileTopBarIconButton(
    onClick: () -> Unit,
    backgroundColor: Color,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(backgroundColor)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun MobileHomeIcon(
    tint: Color,
    size: Dp = 19.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokeWidth = (w * 0.1f).coerceAtLeast(1.6f)
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val roof = Path().apply {
            moveTo(w * 0.14f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.16f)
            lineTo(w * 0.86f, h * 0.48f)
        }
        drawPath(roof, color = tint, style = stroke)
        val body = Path().apply {
            moveTo(w * 0.24f, h * 0.44f)
            lineTo(w * 0.24f, h * 0.84f)
            lineTo(w * 0.42f, h * 0.84f)
            lineTo(w * 0.42f, h * 0.62f)
            lineTo(w * 0.58f, h * 0.62f)
            lineTo(w * 0.58f, h * 0.84f)
            lineTo(w * 0.76f, h * 0.84f)
            lineTo(w * 0.76f, h * 0.44f)
        }
        drawPath(body, color = tint, style = stroke)
    }
}
