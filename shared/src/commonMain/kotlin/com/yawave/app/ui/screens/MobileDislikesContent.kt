package com.yawave.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.MobileTopBarSearchConfig
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun MobileDislikesContent(
    state: AppUiState,
    store: AppStore,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val page = state.listPage
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current

    var selectedTab by rememberSaveable { mutableStateOf(0) }
    val listState = rememberRestorableLazyListState("dislikes:$selectedTab")
    val q = page.filterQuery.trim().lowercase()
    val filteredTracks = if (q.isEmpty()) page.tracks else page.tracks.filter { it.matches(q) }

    RegisterMobileTopBar(
        enabled = true,
        title = page.title.ifEmpty { strings.dislikesTitle },
        searchConfig = if (selectedTab == 0 && (page.tracks.size > 5 || page.filterQuery.isNotEmpty())) {
            MobileTopBarSearchConfig(
                query = page.filterQuery,
                placeholder = strings.searchTrackPlaceholder,
                onQueryChange = store::updateListFilter,
                clearOnCollapse = true,
            )
        } else {
            null
        },
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledContent),
    ) {
        Spacer(Modifier.height(topOverlay + 8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DislikesTabPill(
                label = strings.tracksTitle,
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
            )
            DislikesTabPill(
                label = strings.artistsTitle,
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
            )
        }

        Spacer(Modifier.height(8.dp))

        when {
            page.loading && page.tracks.isEmpty() && page.dislikedArtists.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = bottomOverlay),
                    contentAlignment = Alignment.Center,
                ) {
                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                }
            }
            page.error != null && page.tracks.isEmpty() && page.dislikedArtists.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 24.dp)
                        .padding(bottom = bottomOverlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = page.error,
                        color = colors.messageColorErrorTextEnabled,
                        fontSize = typo.fontSizeLabelM,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            selectedTab == 0 -> {
                if (page.tracks.isEmpty()) {
                    DislikesEmptyState(
                        text = strings.emptyHere,
                        bottomOverlay = bottomOverlay,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else if (filteredTracks.isEmpty()) {
                    DislikesEmptyState(
                        text = strings.searchNothingFound,
                        bottomOverlay = bottomOverlay,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = bottomOverlay + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(
                            items = filteredTracks,
                            key = { idx, track -> "${track.id}_$idx" },
                        ) { idx, track ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TrackRow(
                                    track = track,
                                    isCurrent = state.player.currentTrack?.id == track.id,
                                    isPlaying = state.player.isPlaying,
                                    isLiked = track.id in state.likedTrackIds,
                                    isDisliked = track.id in state.dislikedTrackIds,
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                    onPlay = {
                                        store.playOrToggleQueueTrack(
                                            tracks = filteredTracks,
                                            startIndex = idx,
                                            sourceTitle = page.title.ifEmpty { strings.dislikesTitle },
                                            sourceHeader = strings.playlist,
                                            sourceTarget = page.target,
                                        )
                                    },
                                    onLike = { store.toggleLike(track) },
                                    onDislike = { store.toggleDislike(track) },
                                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                )
                                YaIconButton(
                                    icon = YaIconId.Disliked,
                                    onClick = { store.toggleDislike(track) },
                                    size = 36.dp,
                                    iconSize = 18.dp,
                                    tint = colors.messageColorErrorTextEnabled,
                                    contentDescription = strings.removeFromDisliked,
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                if (page.dislikedArtists.isEmpty()) {
                    DislikesEmptyState(
                        text = strings.emptyHere,
                        bottomOverlay = bottomOverlay,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = bottomOverlay + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(
                            items = page.dislikedArtists,
                            key = { artist -> artist.id },
                        ) { artist ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { store.navigate(AppRoute.Artist(artist.id)) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CoverImage(
                                    url = artist.cover,
                                    size = 48.dp,
                                    round = true,
                                    requestPx = 200,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = artist.name,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                YaIconButton(
                                    icon = YaIconId.Disliked,
                                    onClick = { store.toggleDislikeArtist(artist.id, artist.name) },
                                    size = 40.dp,
                                    iconSize = 18.dp,
                                    tint = colors.messageColorErrorTextEnabled,
                                    contentDescription = strings.removeFromDisliked,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DislikesTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val bg by animateColorAsState(
        targetValue = if (selected) colors.controlsColorSecondaryDefaultEnabled else Color.Transparent,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "dislikesTabBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) colors.controlsColorPrimaryTextEnabledVariant else colors.controlsColorPrimaryTextEnabled,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "dislikesTabFg",
    )

    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = typo.fontSizeLabelM,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun DislikesEmptyState(
    text: String,
    bottomOverlay: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Box(
        modifier = modifier
            .padding(horizontal = 24.dp)
            .padding(bottom = bottomOverlay),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = typo.fontSizeLabelM,
            textAlign = TextAlign.Center,
        )
    }
}
