package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import com.yawave.app.ui.i18n.LocalStrings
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.LandingTab
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.picWide
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.BlockHeader
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.ChartRow
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.PodcastBookCardMenuItems
import com.yawave.app.ui.components.Shelf
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.isNonMusicAlbumCard
import com.yawave.app.ui.components.isTargetPinned
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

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
    val allTracks = chart.tracks.map { it.track }
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = if (narrow) 16.dp else 24.dp,
            end = if (narrow) 16.dp else 24.dp,
            top = if (narrow) topOverlay + 12.dp else 20.dp,
            bottom = if (narrow) bottomOverlay + 24.dp else 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
            Spacer(Modifier.height(16.dp))
        }

        if (chart.loading) {
            item {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                }
            }
        } else if (chart.error != null && chart.tracks.isEmpty()) {
            val chartError = chart.error.orEmpty()
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(text = chartError, color = colors.messageColorErrorTextEnabled)
                }
            }
        } else if (chart.tracks.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(text = strings.chartEmpty, color = colors.controlsColorPrimaryTextEnabled)
                }
            }
        } else {
            itemsIndexed(chart.tracks, key = { idx, ct -> "${ct.track.id}_$idx" }) { idx, ct ->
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
