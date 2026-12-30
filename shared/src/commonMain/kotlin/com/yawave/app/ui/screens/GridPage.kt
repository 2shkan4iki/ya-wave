package com.yawave.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Card
import com.yawave.app.ui.components.MediaCardGridItem
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.rememberSloplessFilteredCards
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyGridState
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun GridPage(
    title: String,
    cards: List<Card>,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val strings = LocalStrings.current
    val gridTarget = (state.route as? AppRoute.Grid)?.target?.takeIf { it.isNotBlank() } ?: title
    val gridState = rememberRestorableLazyGridState("grid:$gridTarget")
    val visibleCards = rememberSloplessFilteredCards(cards)
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val baseBg = YaWaveTheme.colors.backgroundColorPrimaryEnabledContent
    val topBlurFadePx = with(density) { 32.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactorState = remember(gridState, topBlurFadePx) {
        derivedStateOf {
            if (gridState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (gridState.firstVisibleItemScrollOffset / topBlurFadePx).coerceIn(0f, 1f)
            }
        }
    }
    val canScrollForward by remember(gridState) {
        derivedStateOf { gridState.canScrollForward }
    }
    val bottomBlurFactorState = animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "gridBottomBlurFactor",
    )
    val desktopHeaderHeight = 68.dp

    RegisterMobileTopBar(
        enabled = narrow,
        title = title,
    )

    Box(modifier = modifier.fillMaxSize()) {
        if (visibleCards.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = if (narrow) 16.dp else 24.dp,
                        end = if (narrow) 16.dp else 24.dp,
                        top = if (narrow) topOverlay + 12.dp else desktopHeaderHeight + 8.dp,
                        bottom = if (narrow) bottomOverlay + 24.dp else 24.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = strings.emptyHere,
                    color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
                    fontSize = YaWaveTheme.typography.fontSizeLabelM,
                )
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = if (narrow) 156.dp else 204.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .progressiveEdgeBlur(
                        topHeight = desktopHeaderHeight + 20.dp,
                        bottomHeight = 36.dp,
                        topMaxRadius = 20.dp,
                        bottomMaxRadius = 18.dp,
                        enabled = !narrow && !lightMode,
                        topStrengthProvider = { topBlurFactorState.value },
                        bottomStrengthProvider = { bottomBlurFactorState.value },
                    ),
                contentPadding = PaddingValues(
                    start = if (narrow) 16.dp else 24.dp,
                    end = if (narrow) 16.dp else 24.dp,
                    top = if (narrow) topOverlay + 12.dp else desktopHeaderHeight + 8.dp,
                    bottom = if (narrow) bottomOverlay + 24.dp else 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 24.dp),
            ) {
                itemsIndexed(
                    items = visibleCards,
                    key = { idx, card -> "${card.target}_${card.title}_$idx" },
                    contentType = { _, _ -> "card" },
                ) { _, card ->
                    MediaCardGridItem(
                        card = card,
                        cardWidth = 204.dp,
                        state = state,
                        store = store,
                        allowNonMusicAlbumMenu = true,
                    )
                }
            }
        }

        if (!narrow) {
            NavArrows(
                canBack = state.canBack,
                onBack = store::back,
                title = title,
                showBack = true,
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
                    }
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
            )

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
        }
    }
}
