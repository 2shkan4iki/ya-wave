package com.yawave.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.Album
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun MobileArtistFamiliarScreen(
    state: AppUiState,
    store: AppStore,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val fam = state.artistFamiliar
    val visibleCollectionTracks = rememberSloplessFilteredTracks(fam.collectionTracks)
    val visibleWaveTracks = rememberSloplessFilteredTracks(fam.waveTracks)
    val routeArtistName = (state.route as? AppRoute.ArtistFamiliar)?.artistName.orEmpty()
    val resolvedArtistName = fam.artistName.ifBlank { routeArtistName }
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current

    var selectedTab by rememberSaveable(fam.artistId) { mutableStateOf(0) }
    val artistId = (state.route as? AppRoute.ArtistFamiliar)?.artistId ?: fam.artistId
    val listState = rememberRestorableLazyListState(
        if (selectedTab == 0) "artist_familiar:$artistId" else "artist_familiar:$artistId:wave",
    )

    RegisterMobileTopBar(
        enabled = true,
        title = resolvedArtistName.ifBlank { strings.familiarToYou },
        transparentBackground = false,
    )

    val hasAnyContent = visibleCollectionTracks.isNotEmpty() ||
        fam.collectionAlbums.isNotEmpty() ||
        visibleWaveTracks.isNotEmpty()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledContent),
        contentPadding = PaddingValues(
            top = topOverlay,
            bottom = bottomOverlay + 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "familiar_header_tabs", contentType = "header_tabs") {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (resolvedArtistName.isNotBlank()) {
                    Text(
                        text = strings.familiarToYou,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelS,
                        lineHeight = typo.fontLineHeightLabelS,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                } else {
                    Spacer(Modifier.height(8.dp))
                }

                FamiliarPillTabs(
                    tabs = listOf(strings.familiarInCollection, strings.familiarInMyWave),
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )

                Spacer(Modifier.height(12.dp))
            }
        }

        when {
            fam.loading && !hasAnyContent -> {
                item(key = "familiar_loading", contentType = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight(0.65f),
                        contentAlignment = Alignment.Center,
                    ) {
                        YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                    }
                }
            }

            fam.error != null && !hasAnyContent -> {
                item(key = "familiar_error", contentType = "error") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight(0.65f)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = fam.error,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelM,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            selectedTab == 0 -> {
                if (visibleCollectionTracks.isEmpty() && fam.collectionAlbums.isEmpty()) {
                    item(key = "familiar_collection_empty", contentType = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillParentMaxHeight(0.65f)
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.emptyHere,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelM,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    if (visibleCollectionTracks.isNotEmpty()) {
                        item(key = "header_collection_tracks", contentType = "section_header") {
                            Text(
                                text = strings.tracksTitle,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineS,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        itemsIndexed(
                            items = visibleCollectionTracks,
                            key = { idx, t -> "col_track_${t.id}_$idx" },
                            contentType = { _, _ -> "track_row" },
                        ) { idx, track ->
                            TrackRow(
                                track = track,
                                isCurrent = state.player.currentTrack?.id == track.id,
                                isPlaying = state.player.isPlaying,
                                isLiked = track.id in state.likedTrackIds,
                                isDisliked = track.id in state.dislikedTrackIds,
                                compact = true,
                                modifier = Modifier.padding(horizontal = 12.dp),
                                onPlay = {
                                    store.playOrToggleQueueTrack(
                                        tracks = visibleCollectionTracks,
                                        startIndex = idx,
                                        sourceTitle = resolvedArtistName.ifBlank { strings.familiarToYou },
                                        sourceHeader = strings.familiarToYou,
                                        sourceTarget = "artist-familiar:${fam.artistId}",
                                    )
                                },
                                onLike = { store.toggleLike(track) },
                                onDislike = { store.toggleDislike(track) },
                                onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                            )
                        }
                    }

                    if (fam.collectionAlbums.isNotEmpty()) {
                        if (visibleCollectionTracks.isNotEmpty()) {
                            item(key = "spacer_collection_albums", contentType = "spacer") {
                                Spacer(Modifier.height(16.dp))
                            }
                        }
                        item(key = "header_collection_albums", contentType = "section_header") {
                            Text(
                                text = strings.albumsTitle,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineS,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        items(
                            items = fam.collectionAlbums,
                            key = { "col_album_${it.id}" },
                            contentType = { "album_row" },
                        ) { album ->
                            FamiliarAlbumRow(
                                album = album,
                                onClick = { store.openTarget(ApiTarget.album(album.id), album.title) },
                            )
                        }
                    }
                }
            }

            else -> {
                if (visibleWaveTracks.isEmpty()) {
                    item(key = "familiar_wave_empty", contentType = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillParentMaxHeight(0.65f)
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.emptyHere,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelM,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = visibleWaveTracks,
                        key = { idx, t -> "wave_track_${t.id}_$idx" },
                        contentType = { _, _ -> "track_row" },
                    ) { idx, track ->
                        TrackRow(
                            track = track,
                            isCurrent = state.player.currentTrack?.id == track.id,
                            isPlaying = state.player.isPlaying,
                            isLiked = track.id in state.likedTrackIds,
                            isDisliked = track.id in state.dislikedTrackIds,
                            compact = true,
                            modifier = Modifier.padding(horizontal = 12.dp),
                            onPlay = {
                                store.playOrToggleQueueTrack(
                                    tracks = visibleWaveTracks,
                                    startIndex = idx,
                                    sourceTitle = resolvedArtistName.ifBlank { strings.familiarToYou },
                                    sourceHeader = strings.familiarInMyWave,
                                    sourceTarget = "artist-familiar:${fam.artistId}:wave",
                                )
                            },
                            onLike = { store.toggleLike(track) },
                            onDislike = { store.toggleDislike(track) },
                            onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                            onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FamiliarPillTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val tabBg by animateColorAsState(
                targetValue = if (selected) colors.controlsColorSecondaryOutlineSelected else Color.Transparent,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                label = "familiarTabBg",
            )
            val tabFg by animateColorAsState(
                targetValue = if (selected) colors.controlsColorPrimaryTextEnabledVariant else colors.controlsColorPrimaryTextEnabled,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                label = "familiarTabFg",
            )

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(tabBg)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(idx) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = tabFg,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FamiliarAlbumRow(
    album: Album,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(sizes.radiusSizeS))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = sizes.spacerSizeXs, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = album.cover,
            size = 56.dp,
            cornerRadius = 8.dp,
            requestPx = 160,
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = album.title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelM,
                    lineHeight = typo.fontLineHeightLabelM,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (album.about?.explicit == true) {
                    ExplicitMark()
                }
            }
            val albumSubtitle = album.artists.ifBlank {
                album.year?.toString().orEmpty()
            }
            if (albumSubtitle.isNotBlank()) {
                Text(
                    text = albumSubtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelM,
                    lineHeight = typo.fontLineHeightLabelM,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        YaIcon(
            icon = YaIconId.ArrowRight,
            size = 16.dp,
            tint = colors.controlsColorPrimaryTextEnabled,
        )
    }
}
