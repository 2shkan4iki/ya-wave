package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.yawave.app.auth.currentEpochMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Pin
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AccountDropdownMenu
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaWaveLogo
import com.yawave.app.ui.components.YaWaveLogoMark
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.nextHoverState
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

private data class NavSection(
    val route: AppRoute,
    val label: String,
    val icon: YaIconId,
    val selectedIcon: YaIconId = icon,
)

private fun desktopSections(strings: com.yawave.app.ui.i18n.AppStrings) = listOf(
    NavSection(AppRoute.Search, strings.navSearch, YaIconId.NavSearch),
    NavSection(AppRoute.Wave, strings.navWave, YaIconId.NavWave),
    NavSection(AppRoute.Trends, strings.navTrends, YaIconId.NavTrends, YaIconId.NavTrendsSelected),
    NavSection(AppRoute.Concerts, strings.navConcerts, YaIconId.NavConcerts, YaIconId.NavConcertsSelected),
    NavSection(AppRoute.NonMusic, strings.navNonMusic, YaIconId.NavNonMusic, YaIconId.NavNonMusicSelected),
    NavSection(AppRoute.Collection, strings.navCollection, YaIconId.NavCollection, YaIconId.NavCollectionSelected),
)

private fun mobileSections(
    strings: com.yawave.app.ui.i18n.AppStrings,
    hideNavTrends: Boolean = false,
    hideNavConcerts: Boolean = false,
    hideNavNonMusic: Boolean = false,
) = buildList {
    add(NavSection(AppRoute.Wave, strings.navWaveShort, YaIconId.NavWave))
    if (!hideNavTrends) {
        add(NavSection(AppRoute.Trends, strings.navTrendsShort, YaIconId.NavTrends, YaIconId.NavTrendsSelected))
    }
    if (!hideNavConcerts) {
        add(NavSection(AppRoute.Concerts, strings.navConcerts, YaIconId.NavConcerts, YaIconId.NavConcertsSelected))
    }
    if (!hideNavNonMusic) {
        add(NavSection(AppRoute.NonMusic, strings.navNonMusicShort, YaIconId.NavNonMusic, YaIconId.NavNonMusicSelected))
    }
    add(NavSection(AppRoute.Collection, strings.navCollection, YaIconId.NavCollection, YaIconId.NavCollectionSelected))
}

@Composable
fun DesktopNavbar(
    currentRoute: AppRoute,
    collapsed: Boolean,
    pins: List<Pin>,
    accountName: String,
    accountLogin: String,
    avatarUrl: String?,
    hasPlus: Boolean,
    darkTheme: Boolean,
    themeMode: com.yawave.app.ui.state.ThemeMode = if (darkTheme) com.yawave.app.ui.state.ThemeMode.Dark else com.yawave.app.ui.state.ThemeMode.Light,
    lang: String = "ru",
    hideNavTrends: Boolean = false,
    hideNavConcerts: Boolean = false,
    hideNavNonMusic: Boolean = false,
    likesCover: String? = null,
    onSelectRoute: (AppRoute) -> Unit,
    onToggleCollapse: () -> Unit,
    onOpenPin: (Pin) -> Unit,
    onUnpinPin: ((Pin) -> Unit)? = null,
    onOpenHistory: () -> Unit,
    onToggleTheme: () -> Unit,
    onSetDarkTheme: ((Boolean) -> Unit)? = null,
    onSetThemeMode: ((com.yawave.app.ui.state.ThemeMode) -> Unit)? = null,
    onSelectLang: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onLogout: () -> Unit,
    onOpenAvatar: (() -> Unit)? = null,
    onOpenDevTools: () -> Unit = {},
    subtleOnWave: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val strings = LocalStrings.current
    var collectionTapCount by remember { mutableIntStateOf(0) }
    var lastCollectionTapMs by remember { mutableLongStateOf(0L) }

    val width by animateDpAsState(
        targetValue = if (collapsed) 72.dp else DESKTOP_NAVBAR_WIDTH,
        animationSpec = tween(durationMillis = 150),
    )
    var sidebarHovered by remember { mutableStateOf(false) }
    var accountMenuOpen by remember { mutableStateOf(false) }
    val collapseInteraction = remember { MutableInteractionSource() }
    val collapseHovered by collapseInteraction.collectIsHoveredAsState()

    val isSidebarEngaged = sidebarHovered || collapseHovered || accountMenuOpen
    val collapseAlpha by animateFloatAsState(
        targetValue = if (sidebarHovered || collapseHovered) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
    )
    val sidebarContentAlpha by animateFloatAsState(
        targetValue = if (subtleOnWave && !isSidebarEngaged) 0.55f else 1f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
    )

    Column(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        sidebarHovered = event.nextHoverState(sidebarHovered)
                    }
                }
            }
            .alpha(sidebarContentAlpha)
            .padding(top = 8.dp, bottom = 12.dp),
    ) {
        // YaWave brand header (horizontal lockup when expanded; centered mark when collapsed) + hover-revealed collapse button
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = if (collapsed) 0.dp else 14.dp, end = if (collapsed) 0.dp else 4.dp),
            contentAlignment = if (collapsed) Alignment.Center else Alignment.CenterStart,
        ) {
            if (collapsed) {
                YaWaveLogoMark(
                    size = 34.dp,
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelectRoute(AppRoute.Wave) },
                )
            } else {
                YaWaveLogo(
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelectRoute(AppRoute.Wave) },
                )
            }

            if (collapseAlpha > 0.01f) {
                val collapseBg by animateColorAsState(
                    targetValue = if (collapseHovered) colors.controlsColorSecondaryDefaultHovered else colors.controlsColorSecondaryDefaultEnabled,
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                )

                val collapseTint by animateColorAsState(
                    targetValue = if (collapseHovered) {
                        colors.controlsColorSecondaryOnDefaultEnabled
                    } else {
                        colors.controlsColorSecondaryOnOutlineEnabledVariant
                    },
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .alpha(collapseAlpha)
                        .size(width = 16.dp, height = 28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(collapseBg)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = collapseInteraction,
                            indication = null,
                            onClick = {
                                if (!collapsed) sidebarHovered = false
                                onToggleCollapse()
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (collapsed) YaIconId.ArrowRightSmall else YaIconId.ArrowLeftSmall,
                        size = 16.dp,
                        tint = collapseTint,
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Main 6 sections (48dp each, 4dp vertical gap, pill hover only, no permanent selected background)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (collapsed) 12.dp else 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            desktopSections(strings).filterNot { section ->
                (section.route == AppRoute.Trends && hideNavTrends) ||
                    (section.route == AppRoute.Concerts && hideNavConcerts) ||
                    (section.route == AppRoute.NonMusic && hideNavNonMusic)
            }.forEach { section ->
                val selected = currentRoute == section.route
                val rowInteraction = remember { MutableInteractionSource() }
                val hovered by rowInteraction.collectIsHoveredAsState()
                val pressed by rowInteraction.collectIsPressedAsState()

                val itemColor by animateColorAsState(
                    targetValue = if (selected || hovered) {
                        colors.controlsColorPrimaryTextEnabledVariant
                    } else {
                        colors.controlsColorPrimaryTextEnabled
                    },
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                )

                val rowBg by animateColorAsState(
                    targetValue = if (hovered) colors.surfaceColorPrimaryEnabledList else Color.Transparent,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                )

                val rowScale by animateFloatAsState(
                    targetValue = if (pressed) 0.97f else 1f,
                    animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .scale(rowScale)
                        .clip(CircleShape)
                        .background(rowBg)
                        .hoverable(rowInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = rowInteraction, indication = null) {
                            if (section.route == AppRoute.Collection) {
                                val now = currentEpochMillis()
                                collectionTapCount = if (now - lastCollectionTapMs <= 2_500L) collectionTapCount + 1 else 1
                                lastCollectionTapMs = now
                                if (collectionTapCount >= 10) {
                                    collectionTapCount = 0
                                    onOpenDevTools()
                                } else {
                                    onSelectRoute(section.route)
                                }
                            } else {
                                collectionTapCount = 0
                                onSelectRoute(section.route)
                            }
                        }
                        .padding(horizontal = if (collapsed) 0.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
                ) {
                    if (section.route == AppRoute.Wave) {
                        Box(
                            modifier = Modifier.size(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaWaveLogoMark(
                                size = 32.dp,
                                modifier = Modifier.requiredSize(32.dp),
                                tint = itemColor,
                            )
                        }
                    } else {
                        YaIcon(
                            icon = if (selected) section.selectedIcon else section.icon,
                            size = 24.dp,
                            tint = itemColor,
                        )
                    }
                    if (!collapsed) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = section.label,
                            color = itemColor,
                            fontSize = typo.fontSizeLabelM,
                            lineHeight = typo.fontLineHeightLabelM,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (pins.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            YaDivider(
                color = if (subtleOnWave && !isSidebarEngaged) {
                    colors.outlineColorPrimaryDisabled.copy(alpha = colors.outlineColorPrimaryDisabled.alpha * 0.55f)
                } else {
                    colors.outlineColorPrimaryDisabled
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Spacer(Modifier.height(8.dp))
        }

        // Scrollable pins (56dp each, 40dp cover; aligned on x=36dp vertical axis)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = if (collapsed) 8.dp else 6.dp, end = if (collapsed) 8.dp else 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(pins, key = { it.target }, contentType = { "nav_pin" }) { pin ->
                val pinInteraction = remember { MutableInteractionSource() }
                val interactionHovered by pinInteraction.collectIsHoveredAsState()
                var pointerHovered by remember(pin.target) { mutableStateOf(false) }
                val hovered = interactionHovered || pointerHovered
                val isLikesPin = isLikesTarget(pin.target)
                val isWavePin = pin.target.startsWith("station:") || pin.target.startsWith("wave:")
                val isDuoWavePin = isWavePin && (
                    pin.target.removePrefix("station:").removePrefix("wave:").startsWith("multivibe:") ||
                        pin.subtitle.contains(strings.navWaveForTwoSuffix, ignoreCase = true) ||
                        pin.title.contains(strings.navWaveForTwoSuffix, ignoreCase = true)
                    )
                val isRegularWavePin = isWavePin && !isDuoWavePin

                val pinBg by animateColorAsState(
                    targetValue = if (hovered) colors.controlsColorSecondaryDefaultEnabled else Color.Transparent,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pinBg)
                        .hoverable(pinInteraction)
                        .pointerInput(pin.target) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    pointerHovered = event.nextHoverState(pointerHovered)
                                }
                            }
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = pinInteraction, indication = null) { onOpenPin(pin) }
                        .padding(horizontal = if (collapsed) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
                ) {
                    if (isLikesPin) {
                        LikesCover(
                            url = pin.cover?.takeIf { it.isNotBlank() } ?: likesCover,
                            size = 40.dp,
                            cornerRadius = 8.dp,
                            requestPx = 100,
                        )
                    } else if (isRegularWavePin) {
                        CoverImage(
                            url = pin.cover,
                            size = 40.dp,
                            round = false,
                            cornerRadius = 0.dp,
                            requestPx = 100,
                            transparentBackground = true,
                        )
                    } else {
                        CoverImage(
                            url = pin.cover,
                            size = 40.dp,
                            round = pin.round,
                            cornerRadius = 8.dp,
                            requestPx = 100,
                        )
                    }
                    if (!collapsed) {
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pin.title,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeLabelM,
                                lineHeight = typo.fontLineHeightLabelM,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (pin.subtitle.isNotEmpty()) {
                                Text(
                                    text = pin.subtitle,
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = typo.fontSizeLabelS,
                                    lineHeight = typo.fontLineHeightLabelS,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (onUnpinPin != null) {
                            AnimatedVisibility(
                                visible = hovered,
                                enter = fadeIn(tween(150, easing = FastOutSlowInEasing)),
                                exit = fadeOut(tween(120, easing = FastOutSlowInEasing)),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(4.dp))
                                    YaIconButton(
                                        icon = YaIconId.UnpinSmall,
                                        onClick = { onUnpinPin(pin) },
                                        size = 28.dp,
                                        iconSize = 16.dp,
                                        contentDescription = strings.unpin,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Bottom profile block (80dp height aligned with DesktopPlayerBar; 34dp avatar inside 42dp Plus ring on x=36dp axis; centered username)
        val profileInteraction = remember { MutableInteractionSource() }
        val profileHovered by profileInteraction.collectIsHoveredAsState()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp)
                .padding(start = if (collapsed) 12.dp else 9.dp, end = if (collapsed) 12.dp else 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            val plusBrush = remember {
                Brush.linearGradient(
                    listOf(Color(0xFFFF5C4D), Color(0xFFEB469F), Color(0xFF8341EF), Color(0xFF3F68F9)),
                )
            }

            val profileBg by animateColorAsState(
                targetValue = if (profileHovered || accountMenuOpen) colors.surfaceColorPrimaryEnabledList else Color.Transparent,
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            )

            val avatarScale by animateFloatAsState(
                targetValue = if (profileHovered) 1.05f else 1f,
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(CircleShape)
                    .background(profileBg)
                    .hoverable(profileInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = profileInteraction, indication = null) {
                        accountMenuOpen = !accountMenuOpen
                    }
                    .padding(horizontal = if (collapsed) 0.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .then(
                            if (hasPlus) {
                                Modifier.border(2.dp, plusBrush, CircleShape)
                            } else {
                                Modifier.border(1.dp, colors.outlineColorPrimaryDisabled, CircleShape)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    CoverImage(
                        url = avatarUrl,
                        size = 34.dp,
                        round = true,
                        requestPx = 100,
                        modifier = Modifier.scale(avatarScale),
                    )
                }
                if (!collapsed) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = accountName.ifEmpty { strings.navProfile },
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeLabelM,
                        lineHeight = typo.fontLineHeightLabelM,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            AccountDropdownMenu(
                expanded = accountMenuOpen,
                onDismiss = { accountMenuOpen = false },
                accountName = accountName,
                accountLogin = accountLogin,
                avatarUrl = avatarUrl,
                darkTheme = darkTheme,
                themeMode = themeMode,
                hasPlus = hasPlus,
                lang = lang,
                onOpenHistory = onOpenHistory,
                onToggleTheme = onToggleTheme,
                onSetDarkTheme = onSetDarkTheme,
                onSetThemeMode = onSetThemeMode,
                onSelectLang = onSelectLang,
                onOpenSettings = onOpenSettings,
                onOpenShortcuts = onOpenShortcuts,
                onLogout = onLogout,
                onOpenAvatar = onOpenAvatar,
                preferAbove = true,
                horizontalAlignment = Alignment.Start,
            )
        }
    }
}

@Composable
fun MobileNavbar(
    currentRoute: AppRoute,
    accountName: String = "",
    accountLogin: String = "",
    avatarUrl: String? = null,
    hasPlus: Boolean = false,
    darkTheme: Boolean = true,
    themeMode: com.yawave.app.ui.state.ThemeMode = if (darkTheme) com.yawave.app.ui.state.ThemeMode.Dark else com.yawave.app.ui.state.ThemeMode.Light,
    lang: String = "ru",
    hideNavTrends: Boolean = false,
    hideNavConcerts: Boolean = false,
    hideNavNonMusic: Boolean = false,
    onSelectRoute: (AppRoute) -> Unit,
    onOpenHistory: () -> Unit = {},
    onToggleTheme: () -> Unit = {},
    onSetDarkTheme: ((Boolean) -> Unit)? = null,
    onSetThemeMode: ((com.yawave.app.ui.state.ThemeMode) -> Unit)? = null,
    onSelectLang: (String) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenShortcuts: () -> Unit = {},
    onLogout: () -> Unit = {},
    onOpenDevTools: () -> Unit = {},
    lightIconsOnTransparent: Boolean = false,
    animateBackground: Boolean = true,
    snapKey: Any = Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val strings = LocalStrings.current
    val isDark = YaWaveTheme.isDark
    val lightMode = LocalLightMode.current
    val isWave = currentRoute is AppRoute.Wave
    var collectionTapCount by remember { mutableIntStateOf(0) }
    var lastCollectionTapMs by remember { mutableLongStateOf(0L) }
    val targetBgFactor = if (isWave) 0f else 1f
    val targetDividerAlpha = if (isWave || !lightMode) 0f else 1f
    val bgFactor = if (animateBackground) {
        androidx.compose.runtime.key(snapKey) {
            animateFloatAsState(
                targetValue = targetBgFactor,
                animationSpec = tween(durationMillis = 180),
                label = "mobileNavbarBgFactor",
            ).value
        }
    } else {
        targetBgFactor
    }
    val dividerAlpha = if (animateBackground) {
        androidx.compose.runtime.key(snapKey) {
            animateFloatAsState(
                targetValue = targetDividerAlpha,
                animationSpec = tween(durationMillis = 180),
                label = "mobileNavbarDividerAlpha",
            ).value
        }
    } else {
        targetDividerAlpha
    }
    val baseBg = colors.backgroundColorPrimaryEnabledBasic

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (bgFactor > 0.01f) {
                    if (lightMode) {
                        drawRect(color = baseBg.copy(alpha = (0.86f * bgFactor).coerceIn(0f, 1f)))
                    } else {
                        val extraTopPx = 36.dp.toPx()
                        val startY = -extraTopPx
                        val veilHeight = size.height + extraTopPx
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.45f to baseBg.copy(alpha = (0.42f * bgFactor).coerceIn(0f, 1f)),
                                1.00f to baseBg.copy(alpha = (0.70f * bgFactor).coerceIn(0f, 1f)),
                                startY = startY,
                                endY = size.height,
                            ),
                            topLeft = Offset(0f, startY),
                            size = Size(size.width, veilHeight),
                        )
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding((WindowInsets.systemBars.union(WindowInsets.displayCutout)).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.outlineColorPrimaryDisabled.copy(alpha = colors.outlineColorPrimaryDisabled.alpha * dividerAlpha)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            mobileSections(
                strings = strings,
                hideNavTrends = hideNavTrends,
                hideNavConcerts = hideNavConcerts,
                hideNavNonMusic = hideNavNonMusic,
            ).forEach { section ->
                val selected = currentRoute == section.route
                val useLightOverlayIcons = isWave && lightIconsOnTransparent

                val iconTint = when {
                    selected && section.route == AppRoute.Wave -> colors.controlsColorPrimaryDefaultEnabled
                    selected -> if (isDark || useLightOverlayIcons) Color.White else Color.Black
                    useLightOverlayIcons -> Color.White.copy(alpha = 0.72f)
                    else -> colors.controlsColorPrimaryTextEnabled
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (section.route == AppRoute.Collection) {
                                val now = currentEpochMillis()
                                collectionTapCount = if (now - lastCollectionTapMs <= 2_500L) collectionTapCount + 1 else 1
                                lastCollectionTapMs = now
                                if (collectionTapCount >= 10) {
                                    collectionTapCount = 0
                                    onOpenDevTools()
                                } else {
                                    onSelectRoute(section.route)
                                }
                            } else {
                                collectionTapCount = 0
                                onSelectRoute(section.route)
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (section.route == AppRoute.Wave) {
                        Box(
                            modifier = Modifier.size(26.4.dp)
                                .semantics { contentDescription = section.label },
                            contentAlignment = Alignment.Center,
                        ) {
                            YaWaveLogoMark(
                                size = 33.6.dp,
                                modifier = Modifier.requiredSize(33.6.dp),
                                tint = iconTint,
                            )
                        }
                    } else {
                        YaIcon(
                            icon = if (selected) section.selectedIcon else section.icon,
                            size = 26.4.dp,
                            tint = iconTint,
                            contentDescription = section.label,
                        )
                    }
                }
            }
        }
    }
    }
}
