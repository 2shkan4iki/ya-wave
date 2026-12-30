package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.LandingTab
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.PodcastBookCardMenuItems
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.Shelf
import com.yawave.app.ui.components.extractSloplessArtistId
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.albumFromTargetOrNull
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.isNonMusicAlbumCard
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

@Composable
fun LandingPage(
    skeletonId: String,
    fallbackTitle: String,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val page = state.landings[skeletonId]
    val skeleton = page?.skeleton
    val listState = rememberRestorableLazyListState("landing:$skeletonId")
    val scope = rememberCoroutineScope()
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val sectionTitle = if (skeletonId == "main") {
        skeleton?.title?.ifEmpty { strings.navTrends } ?: strings.navTrends
    } else {
        skeleton?.title?.ifEmpty { fallbackTitle } ?: fallbackTitle
    }

    RegisterMobileTopBar(
        enabled = narrow,
        title = sectionTitle,
    )

    val hasMultipleTabs = (skeleton?.tabs?.size ?: 0) > 1
    val selectedTabIndex = if (skeleton != null && skeleton.tabs.isNotEmpty()) {
        page.selectedTab.coerceIn(0, skeleton.tabs.lastIndex)
    } else {
        0
    }
    val showStickyTabs by remember(listState, hasMultipleTabs) {
        derivedStateOf {
            hasMultipleTabs && (listState.firstVisibleItemIndex >= 1 || (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 36))
        }
    }
    val showTopScrollScrim by remember(listState, hasMultipleTabs) {
        derivedStateOf {
            hasMultipleTabs && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 12)
        }
    }
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val topBlurFadePx = with(density) { 32.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactorState = remember(listState, topBlurFadePx) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (listState.firstVisibleItemScrollOffset / topBlurFadePx).coerceIn(0f, 1f)
            }
        }
    }
    val canScrollForward by remember(listState) {
        derivedStateOf { listState.canScrollForward }
    }
    val bottomBlurFactorState = animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "landingBottomBlurFactor",
    )
    val desktopHeaderBaseHeight = 64.dp
    val desktopBlurTopHeight by animateDpAsState(
        targetValue = desktopHeaderBaseHeight + 20.dp + if (skeleton != null && showStickyTabs) 44.dp else 0.dp,
        animationSpec = tween(durationMillis = 180),
        label = "landingDesktopBlurTopHeight",
    )

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeight = desktopBlurTopHeight,
                    bottomHeight = 36.dp,
                    topMaxRadius = 20.dp,
                    bottomMaxRadius = 18.dp,
                    enabled = !narrow && !lightMode,
                    topStrengthProvider = { topBlurFactorState.value },
                    bottomStrengthProvider = { bottomBlurFactorState.value },
                ),
            contentPadding = PaddingValues(
                top = if (narrow) topOverlay + 12.dp else desktopHeaderBaseHeight + 8.dp,
                bottom = if (narrow) bottomOverlay + 24.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {

            if (page == null || (page.loading && skeleton == null)) {
                item(key = "${skeletonId}_loading", contentType = "loading") {
                    Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                        YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                    }
                }
                return@LazyColumn
            }

            if (skeleton == null) {
                item(key = "${skeletonId}_error", contentType = "error") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            page.error ?: strings.sectionLoadFailed,
                            color = colors.controlsColorPrimaryTextEnabled,
                        )
                        if (skeletonId != "main" && skeletonId != "concerts" && skeletonId != "non_music") {
                            val webUrl = when {
                                skeletonId.startsWith("tag:") -> "https://music.yandex.ru/tag/${skeletonId.removePrefix("tag:")}"
                                skeletonId.startsWith("nm-category:") -> "https://music.yandex.ru/non-music/category/${skeletonId.removePrefix("nm-category:")}/albums"
                                else -> "https://music.yandex.ru/landing/$skeletonId"
                            }
                            YaPillButton(
                                text = strings.openInBrowser,
                                onClick = { store.openTarget("url:$webUrl", fallbackTitle) },
                            )
                        }
                    }
                }
                return@LazyColumn
            }

            if (hasMultipleTabs) {
                item(key = "${skeletonId}_tabs", contentType = "tabs") {
                    val useRichTabs = skeleton.tabs.any { it.covers.isNotEmpty() || it.subtitle.isNotEmpty() }
                    if (useRichTabs) {
                        RichLandingTabs(
                            tabs = skeleton.tabs,
                            selectedIndex = selectedTabIndex,
                            onSelect = { idx -> store.selectLandingTab(skeletonId, idx) },
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    } else {
                        PillTabs(
                            tabs = skeleton.tabs.map { it.title },
                            selectedIndex = selectedTabIndex,
                            onSelect = { idx -> store.selectLandingTab(skeletonId, idx) },
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
            }

            val activeBlocks: List<BlockDef> = skeleton.head +
                    skeleton.tabs.getOrNull(selectedTabIndex)?.blocks.orEmpty()

            if (shouldShowFallbackLikesAndHistory(skeletonId, selectedTabIndex, activeBlocks)) {
                item(key = "${skeletonId}_fallback_likes_history", contentType = "likes_history") {
                    LikesAndHistoryRow(
                        block = null,
                        state = state,
                        store = store,
                        narrow = narrow,
                    )
                }
            }

            val renderedAny = activeBlocks.any { def ->
                val data = page.blocks[def.id]
                if (data?.banner?.ad == true) return@any false
                def.kind == "LIKES_AND_HISTORY" || (data != null && hasLandingBlockContent(data))
            }
            if (!renderedAny && !page.loading && skeletonId == "concerts") {
                item(key = "${skeletonId}_empty_concerts", contentType = "empty") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(strings.concertsNotFound, color = colors.controlsColorPrimaryTextEnabled)
                    }
                }
            }

            activeBlocks.forEach { def ->
                val data = page.blocks[def.id]
                if (data?.banner?.ad == true) return@forEach
                if (def.kind == "LIKES_AND_HISTORY") {
                    item(key = "${skeletonId}_${def.id}", contentType = "likes_history") {
                        LikesAndHistoryRow(
                            block = data,
                            state = state,
                            store = store,
                            narrow = narrow,
                        )
                    }
                } else if (data != null && hasLandingBlockContent(data)) {
                    item(key = "${skeletonId}_${def.id}", contentType = "section") {
                        LandingBlockView(
                            skeletonId = skeletonId,
                            def = def,
                            block = data,
                            state = state,
                            store = store,
                            narrow = narrow,
                        )
                    }
                } else if (def.text.isNotBlank()) {
                    item(key = "${skeletonId}_${def.id}_text", contentType = "text_section") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (def.title.isNotBlank()) {
                                Text(
                                    text = def.title,
                                    fontFamily = YaWaveTheme.typography.headlineFontFamily,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = YaWaveTheme.typography.fontSizeHeadlineM,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = def.text,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = YaWaveTheme.typography.fontSizeLabelM,
                                lineHeight = YaWaveTheme.typography.fontLineHeightLabelM,
                            )
                        }
                    }
                }
            }
        }

        if (!narrow) {
            val baseBg = colors.backgroundColorPrimaryEnabledContent
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .drawBehind {
                        val topBlurFactor = topBlurFactorState.value
                        if (topBlurFactor > 0.005f) {
                            val extraBottomPx = 18.dp.toPx()
                            val veilHeight = size.height + extraBottomPx
                            val brush = if (lightMode) {
                                Brush.verticalGradient(
                                    0.00f to baseBg.copy(alpha = 0.90f * topBlurFactor),
                                    0.65f to baseBg.copy(alpha = 0.78f * topBlurFactor),
                                    1.00f to Color.Transparent,
                                    startY = 0f,
                                    endY = veilHeight,
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to baseBg.copy(alpha = 0.62f * topBlurFactor),
                                    0.60f to baseBg.copy(alpha = 0.28f * topBlurFactor),
                                    1.00f to Color.Transparent,
                                    startY = 0f,
                                    endY = veilHeight,
                                )
                            }
                            drawRect(
                                brush = brush,
                                topLeft = Offset.Zero,
                                size = Size(size.width, veilHeight),
                            )
                        }
                    },
            ) {
                NavArrows(
                    canBack = state.canBack,
                    onBack = store::back,
                    title = sectionTitle,
                    showBack = state.canBack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
                )
                if (skeleton != null && hasMultipleTabs) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showStickyTabs,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.padding(start = 24.dp, bottom = 8.dp),
                    ) {
                        StickyCompactTabs(
                            tabs = skeleton.tabs.map { it.title },
                            selectedIndex = selectedTabIndex,
                            onSelect = { idx ->
                                store.selectLandingTab(skeletonId, idx)
                                scope.launch { listState.animateScrollToItem(0) }
                            },
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(28.dp)
                    .graphicsLayer { alpha = bottomBlurFactorState.value }
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            1.00f to baseBg.copy(alpha = if (lightMode) 0.72f else 0.34f),
                        ),
                    ),
            )
        } else if (skeleton != null && hasMultipleTabs) {
            androidx.compose.animation.AnimatedVisibility(
                visible = showTopScrollScrim,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
            ) {
                val scrimBase = colors.backgroundColorPrimaryEnabledContent
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topOverlay + 64.dp)
                        .background(
                            if (lightMode) {
                                Brush.verticalGradient(
                                    0.00f to scrimBase.copy(alpha = 0.86f),
                                    0.50f to scrimBase.copy(alpha = 0.56f),
                                    1.00f to Color.Transparent,
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to scrimBase.copy(alpha = 0.54f),
                                    0.50f to scrimBase.copy(alpha = 0.24f),
                                    1.00f to Color.Transparent,
                                )
                            },
                        ),
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = showStickyTabs,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        start = 16.dp,
                        top = topOverlay + 6.dp,
                    ),
            ) {
                StickyCompactTabs(
                    tabs = skeleton.tabs.map { it.title },
                    selectedIndex = selectedTabIndex,
                    onSelect = { idx ->
                        store.selectLandingTab(skeletonId, idx)
                        scope.launch { listState.animateScrollToItem(0) }
                    },
                )
            }
        }
    }
}

internal fun hasLandingBlockContent(block: LBlock): Boolean =
    block.cards.isNotEmpty() ||
            block.tracks.isNotEmpty() ||
            block.tabs.any { it.third.isNotEmpty() } ||
            block.banner != null

internal fun resolveLandingBlockCards(block: LBlock, selectedTab: Int): List<LCard> =
    if (block.cards.isNotEmpty()) {
        block.cards
    } else if (block.tabs.isNotEmpty()) {
        block.tabs[selectedTab.coerceIn(0, block.tabs.lastIndex)].third
    } else {
        emptyList()
    }

internal fun chartProgressFromTrend(trend: Int): String? = when (trend) {
    2 -> "up"
    3 -> "down"
    4 -> "new"
    1 -> "same"
    else -> null
}

internal fun resolveBannerTarget(block: LBlock): String? {
    val direct = block.target?.trim()?.takeIf { it.isNotEmpty() }
    if (direct != null) return direct
    val url = block.banner?.url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (url.startsWith("url:")) url else "url:$url"
}

internal fun isWaveLandingBlock(def: BlockDef, card: LCard): Boolean =
    def.kind in setOf("SETS_BY_WAVES", "WAVES", "EDITORIAL_WAVES", "META_TAG_WAVE", "NEUROMUSIC") ||
            card.target.startsWith("station:") ||
            card.target.startsWith("wave:")

internal fun isNewReleaseLandingBlock(def: BlockDef): Boolean =
    def.kind == "NEW_RELEASES" ||
        def.kind == "EDITORIAL_NEW_RELEASES" ||
        def.kind.contains("NEW_RELEASE", ignoreCase = true) ||
        def.uri?.contains("new-release", ignoreCase = true) == true ||
        def.uri?.contains("new_release", ignoreCase = true) == true ||
        def.title.equals("Новые релизы", ignoreCase = true) ||
        def.title.equals("New releases", ignoreCase = true)

internal fun isMixLandingBlock(def: BlockDef): Boolean =
    def.kind.contains("mix", ignoreCase = true)

internal fun shouldShowFallbackLikesAndHistory(
    skeletonId: String,
    selectedTab: Int,
    activeBlocks: List<BlockDef>,
): Boolean = skeletonId == "main" &&
        selectedTab == 0 &&
        activeBlocks.none { it.kind == "LIKES_AND_HISTORY" }

internal fun RgbColor.toComposeColor(): Color =
    Color(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

internal val WAVE_PILL_HEIGHT: Dp = 64.dp

internal fun wavePillWidth(narrow: Boolean): Dp = if (narrow) 276.dp else 321.dp

internal fun newReleaseCardWidth(narrow: Boolean): Dp = if (narrow) 296.dp else 360.dp

internal fun newReleaseCircleSize(narrow: Boolean): Dp = if (narrow) 232.dp else 284.dp

internal fun resolveWavePillTitleColor(isNeuro: Boolean, fgColor: Color): Color =
    if (isNeuro) fgColor else Color.White

private val WAVE_FALLBACK_PALETTE = listOf(
    Color(0xFF6B6599),
    Color(0xFF3E9C7B),
    Color(0xFFA88346),
    Color(0xFF6E6866),
    Color(0xFF4F5BD5),
)

internal fun resolveWavePillBackgroundColor(card: LCard, isWinter: Boolean = false): Color {
    val palette = if (isWinter) WinterPalette.CardWaveFallbackPalette else WAVE_FALLBACK_PALETTE
    return card.bg?.toComposeColor()
        ?: palette[(card.title.hashCode() and 0x7FFFFFFF) % palette.size]
}

internal fun darkenForWhiteText(color: Color): Color {
    val luma = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
    if (luma <= 0.56f) return color
    val factor = (0.52f / luma).coerceIn(0.45f, 0.85f)
    return Color(
        red = (color.red * factor).coerceIn(0f, 1f),
        green = (color.green * factor).coerceIn(0f, 1f),
        blue = (color.blue * factor).coerceIn(0f, 1f),
        alpha = color.alpha,
    )
}

@Composable
private fun RichLandingTabs(
    tabs: List<LandingTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { idx, tab ->
            val selected = idx == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()

            val bg by animateColorAsState(
                targetValue = when {
                    selected -> colors.controlsColorPrimaryTextEnabledVariant
                    hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                },
                animationSpec = tween(150),
                label = "richLandingTabBg",
            )
            val titleColor by animateColorAsState(
                targetValue = if (selected) {
                    colors.backgroundColorPrimaryEnabledContent
                } else {
                    colors.controlsColorPrimaryTextEnabledVariant
                },
                animationSpec = tween(150),
                label = "richLandingTabTitle",
            )
            val subtitleColor by animateColorAsState(
                targetValue = if (selected) {
                    colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.72f)
                } else {
                    colors.controlsColorPrimaryTextEnabled
                },
                animationSpec = tween(150),
                label = "richLandingTabSubtitle",
            )
            Row(
                modifier = Modifier
                    .height(52.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(bg)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null) { onSelect(idx) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val avatars = tab.covers.filter { it.isNotBlank() }.take(2)
                if (avatars.isNotEmpty()) {
                    val stackWidth = if (avatars.size > 1) 52.dp else 32.dp
                    Box(modifier = Modifier.width(stackWidth).height(32.dp)) {
                        avatars.forEachIndexed { avatarIdx, url ->
                            Box(
                                modifier = Modifier
                                    .offset(x = (avatarIdx * 20).dp)
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, bg, CircleShape),
                            ) {
                                CoverImage(
                                    url = url,
                                    size = 32.dp,
                                    round = true,
                                    requestPx = 100,
                                )
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically)) {
                    Text(
                        text = tab.title,
                        color = titleColor,
                        fontSize = typo.fontSizeLabelM,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tab.subtitle.isNotEmpty()) {
                        Text(
                            text = tab.subtitle,
                            color = subtitleColor,
                            fontSize = typo.fontSizeLabelXs,
                            lineHeight = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StickyCompactTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(100.dp))
            .background(colors.backgroundColorPrimaryEnabledPopover.copy(alpha = 0.92f))
            .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(100.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val tabBg by animateColorAsState(
                targetValue = when {
                    selected -> colors.controlsColorPrimaryTextEnabledVariant
                    hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> Color.Transparent
                },
                animationSpec = tween(150),
                label = "stickyCompactTabBg",
            )
            val tabFg by animateColorAsState(
                targetValue = if (selected) {
                    colors.backgroundColorPrimaryEnabledContent
                } else {
                    colors.controlsColorPrimaryTextEnabled
                },
                animationSpec = tween(150),
                label = "stickyCompactTabFg",
            )
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(tabBg)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null) { onSelect(idx) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = tabFg,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SubFilterTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    PillTabs(
        tabs = tabs,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        modifier = modifier,
    )
}

@Composable
private fun InStyleArtistTabs(
    tabs: List<Triple<String, String?, List<LCard>>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { idx, (label, coverUri, _) ->
            val selected = idx == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()

            val bg by animateColorAsState(
                targetValue = when {
                    selected -> colors.controlsColorPrimaryTextEnabledVariant
                    hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                },
                animationSpec = tween(150),
                label = "inStyleArtistTabBg",
            )
            val fg by animateColorAsState(
                targetValue = if (selected) {
                    colors.backgroundColorPrimaryEnabledContent
                } else {
                    colors.controlsColorPrimaryTextEnabledVariant
                },
                animationSpec = tween(150),
                label = "inStyleArtistTabFg",
            )
            Row(
                modifier = Modifier
                    .height(40.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(bg)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null) { onSelect(idx) }
                    .padding(start = if (!coverUri.isNullOrBlank()) 6.dp else 14.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!coverUri.isNullOrBlank()) {
                    CoverImage(
                        url = coverUri,
                        size = 28.dp,
                        round = true,
                        requestPx = 100,
                    )
                }
                Text(
                    text = label,
                    color = fg,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LandingBlockView(
    skeletonId: String,
    def: BlockDef,
    block: LBlock,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
) {
    val strings = LocalStrings.current
    when {
        block.banner != null -> {
            SpecialBannerBlock(def = def, block = block, store = store, narrow = narrow)
        }

        block.tracks.isNotEmpty() -> {
            TracksLandingBlock(def = def, block = block, state = state, store = store, narrow = narrow)
        }

        def.kind == "CONCERTS_GRID" -> {
            ConcertsGridBlock(
                title = def.title.ifEmpty { strings.concertsForYou },
                subtitle = def.desc,
                cards = block.cards,
                narrow = narrow,
                onClick = { c -> if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
            )
        }

        else -> {
            var selectedBlockTab by remember(def.id) { mutableStateOf(0) }
            val cards: List<LCard> = resolveLandingBlockCards(block, selectedBlockTab)
            val hideSlopless = LocalSloplessHideFromLists.current
            val sloplessArtistIds = LocalSloplessAiArtistIds.current
            val visibleCards = remember(cards, hideSlopless, sloplessArtistIds) {
                if (!hideSlopless || sloplessArtistIds.isEmpty()) {
                    cards
                } else {
                    cards.filterNot { c ->
                        val artistId = extractSloplessArtistId(c.target)
                        artistId != null && artistId in sloplessArtistIds
                    }
                }
            }
            if (visibleCards.isEmpty() && block.tabs.size <= 1) return
            val asGridCards = visibleCards.map { c ->
                Card(
                    title = c.title,
                    subtitle = c.subtitle,
                    covers = c.covers,
                    round = c.round,
                    explicit = c.explicit,
                    target = c.target,
                    kind = c.kind,
                )
            }
            val isInStyle = def.kind == "IN_STYLE"
            val isNewReleases = isNewReleaseLandingBlock(def)
            val isMix = isMixLandingBlock(def)
            val isDonations = def.kind == "DONATIONS"
            val resolvedTitle = when {
                def.title.isNotBlank() && def.title != "CONTINUE_LISTEN" -> def.title
                def.kind == "CONTINUE_LISTEN" -> strings.continueListen
                else -> def.kind
            }
            val rawMoreTarget = def.moreTarget?.takeIf { it.isNotBlank() } ?: block.target?.takeIf { it.isNotBlank() }
            val moreTarget = when {
                isNewReleases && (rawMoreTarget.isNullOrBlank() || rawMoreTarget.startsWith("url:")) -> "new-releases"
                else -> rawMoreTarget
            }
            val onMoreClick: (() -> Unit)? = when {
                !moreTarget.isNullOrBlank() && !moreTarget.startsWith("url:") -> {
                    { store.openTarget(moreTarget, resolvedTitle) }
                }

                (def.more || !moreTarget.isNullOrBlank()) && visibleCards.isNotEmpty() -> {
                    { store.openGrid(resolvedTitle, asGridCards) }
                }

                !moreTarget.isNullOrBlank() -> {
                    { store.openTarget(moreTarget, resolvedTitle) }
                }

                visibleCards.size > 6 && !isWaveLandingBlock(def, visibleCards.first()) && !isDonations -> {
                    { store.openGrid(resolvedTitle, asGridCards) }
                }

                else -> null
            }

            val headerTabs: (@Composable () -> Unit)? = if (block.cards.isEmpty() && block.tabs.size > 1) {
                {
                    if (isInStyle) {
                        InStyleArtistTabs(
                            tabs = block.tabs,
                            selectedIndex = selectedBlockTab.coerceIn(0, block.tabs.lastIndex),
                            onSelect = { selectedBlockTab = it },
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    } else {
                        SubFilterTabs(
                            tabs = block.tabs.map { it.first },
                            selectedIndex = selectedBlockTab.coerceIn(0, block.tabs.lastIndex),
                            onSelect = { selectedBlockTab = it },
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
            } else {
                null
            }

            Shelf(
                title = resolvedTitle,
                subtitle = def.desc,
                items = visibleCards,
                onMoreClick = onMoreClick,
                itemSpacing = if (isNewReleases) 20.dp else 16.dp,
                headerContent = headerTabs,
            ) { _, c ->
                ObserveSloplessArtist(extractSloplessArtistId(c.target))
                when {
                    isDonations -> {
                        DonationCard(
                            card = c,
                            narrow = narrow,
                            onClick = { if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
                        )
                    }

                    def.kind == "CONCERTS_BIG" -> {
                        BigConcertCard(
                            card = c,
                            narrow = narrow,
                            onClick = { if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
                        )
                    }

                    c.date != null || def.kind.startsWith("CONCERTS_") || def.kind == "VIEWED_CONCERTS" -> {
                        ConcertPosterCard(
                            card = c,
                            onClick = { if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
                        )
                    }

                    isWaveLandingBlock(def, c) -> {
                        WavePillCard(
                            card = c,
                            narrow = narrow,
                            isNeuro = def.kind == "NEUROMUSIC",
                            onClick = { if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
                        )
                    }

                    isNewReleases -> {
                        NewReleaseCard(
                            card = c,
                            narrow = narrow,
                            onClick = { if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
                            onPlay = { if (c.target.isNotEmpty()) store.playTarget(c.target, c.title) },
                        )
                    }

                    else -> {
                        val isLikesCard = isLikesTarget(c.target)
                        val isPlaylistCard = c.target.startsWith("playlist:") || isLikesCard
                        val isNonMusicAlbum = isNonMusicAlbumCard(c.target, c.kind, skeletonId)
                        val album = albumFromTargetOrNull(
                            target = c.target,
                            title = c.title,
                            artists = c.subtitle,
                            covers = c.covers,
                            explicit = c.explicit,
                        )
                        val isAlbumCard = album != null
                        val isAlbumLiked = album != null && album.id in state.likedAlbumIds
                        val isPinned = (isPlaylistCard || isAlbumCard) && state.isTargetPinned(c.target)
                        CardTile(
                            title = c.title,
                            subtitle = c.subtitle,
                            sub2 = c.sub2,
                            likesCount = c.likes,
                            covers = if (isLikesCard) {
                                listOfNotNull(c.covers.firstOrNull { it.isNotBlank() } ?: state.resolvedLikesCover)
                            } else {
                                c.covers
                            },
                            round = c.round,
                            explicit = c.explicit,
                            isMix = isMix,
                            mixAccentColor = c.bg?.toComposeColor(),
                            isLikes = isLikesCard,
                            isPinned = isPinned,
                            isLiked = isAlbumLiked,
                            centerText = c.round || isMix,
                            titleMaxLines = if (isMix) 2 else 1,
                            cardWidth = if (isMix) 148.dp else 186.dp,
                            onClick = { if (c.target.isNotEmpty()) store.openTarget(c.target, c.title) },
                            onPlay = when {
                                isPlaylistCard || isAlbumCard -> {
                                    { store.playTarget(c.target, c.title) }
                                }

                                c.round && c.target.startsWith("artist:") -> {
                                    { store.playArtist(c.target.removePrefix("artist:"), c.title) }
                                }

                                else -> null
                            },
                            onWave = if (isPlaylistCard) {
                                { store.startPlaylistWave(c.target, c.title) }
                            } else {
                                null
                            },
                            onPin = if (isPlaylistCard || isAlbumCard) {
                                { store.togglePin(c.target) }
                            } else {
                                null
                            },
                            onLike = album?.let { { store.toggleLikeAlbum(it) } },
                            moreMenuContent = when {
                                isPlaylistCard -> {
                                    { dismiss ->
                                        PlaylistCardMenuItems(
                                            target = c.target,
                                            isPinned = isPinned,
                                            onPlay = { store.playTarget(c.target, c.title) },
                                            onWave = { store.startPlaylistWave(c.target, c.title) },
                                            onTogglePin = { store.togglePin(c.target) },
                                            onOpen = { store.openTarget(c.target, c.title) },
                                            onDismiss = dismiss,
                                        )
                                    }
                                }

                                isNonMusicAlbum && album != null -> {
                                    { dismiss ->
                                        PodcastBookCardMenuItems(
                                            target = c.target,
                                            isPinned = isPinned,
                                            isLiked = isAlbumLiked,
                                            onPlay = { store.playTarget(c.target, c.title) },
                                            onToggleLike = { store.toggleLikeAlbum(album) },
                                            onTogglePin = { store.togglePin(c.target) },
                                            onOpen = { store.openTarget(c.target, c.title) },
                                            onDismiss = dismiss,
                                        )
                                    }
                                }

                                else -> null
                            },
                        )
                    }
                }
            }
        }
    }
}
