package com.yawave.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.ChartRow
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.rememberSloplessFilteredChartTracks
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun ChartPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val chart = state.chart
    val visibleEntries = rememberSloplessFilteredChartTracks(chart.tracks)
    val allTracks = visibleEntries.map { it.track }
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val listState = rememberRestorableLazyListState("chart")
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
        label = "chartBottomBlurFactor",
    )
    val desktopHeaderHeight = 68.dp
    val baseBg = colors.backgroundColorPrimaryEnabledContent

    RegisterMobileTopBar(
        enabled = narrow,
        title = strings.chart,
    )

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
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
                bottom = if (narrow) bottomOverlay + 24.dp else 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (narrow) {
                item(key = "chart_listen_cta", contentType = "chart_cta") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Start,
                    ) {
                        YaPillButton(
                            text = strings.listen,
                            icon = YaIconId.PlaySmall,
                            primary = true,
                            enabled = allTracks.isNotEmpty(),
                            onClick = { store.playQueue(allTracks, 0, strings.chart) },
                        )
                    }
                }
            }

            if (chart.loading) {
                item(contentType = "loading") {
                    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                        YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                    }
                }
            } else if (chart.error != null && chart.tracks.isEmpty()) {
                item(contentType = "error") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(text = chart.error, color = colors.messageColorErrorTextEnabled)
                    }
                }
            } else if (chart.tracks.isEmpty()) {
                item(contentType = "empty") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(text = strings.chartEmpty, color = colors.controlsColorPrimaryTextEnabled)
                    }
                }
            } else {
                itemsIndexed(visibleEntries, key = { idx, ct -> "${ct.track.id}_$idx" }, contentType = { _, _ -> "chart_row" }) { idx, ct ->
                    ChartRow(
                        chartTrack = ct,
                        isCurrent = state.player.currentTrack?.id == ct.track.id,
                        isPlaying = state.player.isPlaying,
                        isLiked = ct.track.id in state.likedTrackIds,
                        onPlay = { store.playOrToggleQueueTrack(allTracks, idx, strings.chart) },
                        onLike = { store.toggleLike(ct.track) },
                        onMore = { store.openModal(ActiveModal.TrackMenu(ct.track)) },
                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                    )
                }
            }
        }

        if (!narrow) {
            Row(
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                NavArrows(
                    canBack = state.canBack,
                    onBack = store::back,
                    title = strings.chart,
                    showBack = true,
                )
                YaPillButton(
                    text = strings.listen,
                    icon = YaIconId.PlaySmall,
                    primary = true,
                    enabled = allTracks.isNotEmpty(),
                    onClick = { store.playQueue(allTracks, 0, strings.chart) },
                )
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
        }
    }
}
