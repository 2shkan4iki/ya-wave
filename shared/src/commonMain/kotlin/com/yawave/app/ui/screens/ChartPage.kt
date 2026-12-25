package com.yawave.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.ChartRow
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.rememberSloplessFilteredChartTracks
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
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

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (narrow) 16.dp else 24.dp,
                    end = if (narrow) 16.dp else 24.dp,
                    top = if (narrow) topOverlay + 12.dp else 20.dp,
                    bottom = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (narrow) Arrangement.Start else Arrangement.SpaceBetween,
        ) {
            if (!narrow) {
                NavArrows(
                    canBack = state.canBack,
                    canForward = state.canForward,
                    onBack = store::back,
                    onForward = store::forward,
                    title = strings.chart,
                    showBack = true,
                )
            }
            YaPillButton(
                text = strings.listen,
                icon = YaIconId.PlaySmall,
                primary = true,
                enabled = allTracks.isNotEmpty(),
                onClick = { store.playQueue(allTracks, 0, strings.chart) },
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = if (narrow) 16.dp else 24.dp,
                end = if (narrow) 16.dp else 24.dp,
                top = 4.dp,
                bottom = if (narrow) bottomOverlay + 24.dp else 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {

        if (chart.loading) {
            item {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                }
            }
        } else if (chart.error != null && chart.tracks.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(text = chart.error, color = colors.messageColorErrorTextEnabled)
                }
            }
        } else if (chart.tracks.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(text = strings.chartEmpty, color = colors.controlsColorPrimaryTextEnabled)
                }
            }
        } else {
            itemsIndexed(visibleEntries, key = { idx, ct -> "${ct.track.id}_$idx" }) { idx, ct ->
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
    }
}
