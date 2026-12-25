package com.yawave.app.ui.screens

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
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

    Column(modifier = modifier.fillMaxSize()) {
        if (!narrow) {
            NavArrows(
                canBack = state.canBack,
                canForward = state.canForward,
                onBack = store::back,
                onForward = store::forward,
                title = strings.listeningHistory,
                showBack = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            )
        } else {
            Spacer(Modifier.height(topOverlay + 12.dp))
        }

        if (hist.loading && hist.days.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
            }
            return
        }

        if (hist.days.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(hist.error ?: strings.historyEmpty, color = colors.controlsColorPrimaryTextEnabled)
            }
            return
        }

        val dayIdx = hist.selectedDayIndex.coerceIn(0, hist.days.lastIndex)
        PillTabs(
            tabs = hist.days.map { it.date },
            selectedIndex = dayIdx,
            onSelect = store::selectHistoryDay,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(14.dp))

        val day = hist.days[dayIdx]
        val listState = rememberRestorableLazyListState("history:$dayIdx")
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
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = if (narrow) 16.dp else 24.dp,
                end = if (narrow) 16.dp else 24.dp,
                top = 8.dp,
                bottom = if (narrow) bottomOverlay + 24.dp else 8.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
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
                        Spacer(Modifier.height(10.dp))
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
