package com.yawave.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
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
import com.yawave.app.ui.components.BlockHeader
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.isTrackHiddenBySlopless
import com.yawave.app.ui.components.YaSpinner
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
fun HistoryPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val hist = state.history
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent

    RegisterMobileTopBar(
        enabled = narrow,
        title = strings.listeningHistory,
    )

    val dayIdx = if (hist.days.isNotEmpty()) hist.selectedDayIndex.coerceIn(0, hist.days.lastIndex) else 0
    val listState = rememberRestorableLazyListState("history:$dayIdx")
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
        label = "historyBottomBlurFactor",
    )
    val desktopHeaderHeight = if (hist.days.isNotEmpty()) 114.dp else 68.dp

    Box(modifier = modifier.fillMaxSize()) {
        when {
            hist.loading && hist.days.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                }
            }

            hist.days.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(hist.error ?: strings.historyEmpty, color = colors.controlsColorPrimaryTextEnabled)
                }
            }

            else -> {
                val day = hist.days[dayIdx]
                val hideSlopless = LocalSloplessHideFromLists.current
                val aiTrackIds = LocalSloplessAiTrackIds.current
                val aiArtistIds = LocalSloplessAiArtistIds.current
                val filteredGroups = remember(day.groups, hideSlopless, aiTrackIds, aiArtistIds) {
                    day.groups.mapNotNull { group ->
                        val visibleTracks = if (!hideSlopless || (aiTrackIds.isEmpty() && aiArtistIds.isEmpty())) {
                            group.tracks
                        } else {
                            group.tracks.filterNot { isTrackHiddenBySlopless(it, hideSlopless, aiTrackIds, aiArtistIds) }
                        }
                        if (visibleTracks.isEmpty()) null else group to visibleTracks
                    }
                }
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
                        item(key = "history_day_tabs", contentType = "history_tabs") {
                            PillTabs(
                                tabs = hist.days.map { it.date },
                                selectedIndex = dayIdx,
                                onSelect = store::selectHistoryDay,
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                    }

                    filteredGroups.forEachIndexed { gIdx, (group, visibleTracks) ->
                        item(
                            key = "${day.date}_${gIdx}_header",
                            contentType = "history_header",
                        ) {
                            Column(
                                modifier = if (gIdx > 0) Modifier.padding(top = 16.dp) else Modifier,
                            ) {
                                BlockHeader(
                                    title = group.title.ifEmpty { strings.listeningSessionFallback },
                                    subtitle = group.subtitle,
                                    onMoreClick = if (group.target.isNotEmpty()) {
                                        { store.openTarget(group.target, group.title) }
                                    } else {
                                        null
                                    },
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                        itemsIndexed(
                            items = visibleTracks,
                            key = { tIdx, track -> "${day.date}_${gIdx}_${track.id}_$tIdx" },
                            contentType = { _, _ -> "track_row" },
                        ) { tIdx, track ->
                            TrackRow(
                                track = track,
                                isCurrent = state.player.currentTrack?.id == track.id,
                                isPlaying = state.player.isPlaying,
                                isLiked = track.id in state.likedTrackIds,
                                compact = narrow,
                                onPlay = {
                                    store.playOrTogglePreviewQueueTrack(
                                        visibleTracks,
                                        tIdx,
                                        group.title,
                                        sourceTarget = group.target,
                                    )
                                },
                                onLike = { store.toggleLike(track) },
                                onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                            )
                        }
                    }
                }
            }
        }

        if (!narrow) {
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
                    }
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
            ) {
                NavArrows(
                    canBack = state.canBack,
                    onBack = store::back,
                    title = strings.listeningHistory,
                    showBack = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hist.days.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    PillTabs(
                        tabs = hist.days.map { it.date },
                        selectedIndex = dayIdx,
                        onSelect = store::selectHistoryDay,
                    )
                }
            }

            if (hist.days.isNotEmpty()) {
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
}
