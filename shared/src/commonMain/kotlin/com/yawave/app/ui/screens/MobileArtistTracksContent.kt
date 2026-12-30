package com.yawave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaDropdownMenuItem
import com.yawave.app.ui.components.YaDropdownPopover
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSortBarsIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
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

enum class ArtistTracksSort {
    Rating,
    Title,
    Album,
}

fun sortArtistTracks(tracks: List<Track>, sort: ArtistTracksSort): List<Track> = when (sort) {
    ArtistTracksSort.Rating -> tracks
    ArtistTracksSort.Title -> tracks.sortedBy { it.title.lowercase() }
    ArtistTracksSort.Album -> tracks.sortedWith(
        compareBy<Track>(
            { it.albumTitle.lowercase() },
            { it.disk ?: Int.MAX_VALUE },
            { it.position ?: Int.MAX_VALUE },
            { it.title.lowercase() },
        ),
    )
}

@Composable
fun MobileArtistTracksContent(
    state: AppUiState,
    store: AppStore,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val page = state.listPage
    val artistId = page.target.removePrefix("artist-tracks:")
    val listState = rememberRestorableLazyListState("artist_tracks:$artistId")
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current

    var sort by rememberSaveable(page.target) { mutableStateOf(ArtistTracksSort.Rating) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    val visibleTracks = rememberSloplessFilteredTracks(page.tracks)
    val sortedTracks = remember(visibleTracks, sort) {
        sortArtistTracks(visibleTracks, sort)
    }
    val q = page.filterQuery.trim().lowercase()
    val displayTracks = remember(sortedTracks, q) {
        if (q.isEmpty()) sortedTracks else sortedTracks.filter { it.matches(q) }
    }

    val isThisSourceActive = state.player.sourceTarget == page.target && state.player.currentTrack != null
    val isThisSourcePlaying = isThisSourceActive && state.player.isPlaying
    val canPlay = displayTracks.isNotEmpty()

    RegisterMobileTopBar(
        enabled = true,
        title = strings.tracksTitle,
        transparentBackground = false,
        searchConfig = if (page.tracks.size > 5 || page.filterQuery.isNotEmpty()) {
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
        item(key = "artist_tracks_actions", contentType = "actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                YaPillButton(
                    text = if (isThisSourcePlaying) strings.pause else strings.listen,
                    onClick = {
                        if (isThisSourceActive) {
                            store.togglePlayPause()
                        } else {
                            store.playQueue(
                                tracks = displayTracks,
                                startIndex = 0,
                                sourceTitle = page.title,
                                sourceHeader = strings.popularTracks,
                                sourceTarget = page.target,
                            )
                        }
                    },
                    icon = if (isThisSourcePlaying) YaIconId.PauseFilledXs else YaIconId.PlayFilledXs,
                    primary = true,
                    height = 48.dp,
                    enabled = canPlay,
                    modifier = Modifier.weight(1f),
                )

                Box {
                    val sortTint = if (sort != ArtistTracksSort.Rating) {
                        colors.controlsColorPrimaryDefaultEnabled
                    } else {
                        null
                    }
                    YaCircleButton(
                        onClick = { sortMenuOpen = !sortMenuOpen },
                        size = 48.dp,
                        contentColor = sortTint,
                    ) { fg ->
                        YaSortBarsIcon(tint = fg, size = 18.dp)
                    }

                    YaDropdownPopover(
                        expanded = sortMenuOpen,
                        onDismissRequest = { sortMenuOpen = false },
                        preferAbove = false,
                        horizontalAlignment = Alignment.End,
                        minWidth = 200.dp,
                    ) {
                        YaDropdownMenuItem(
                            text = strings.sortByRating,
                            checked = sort == ArtistTracksSort.Rating,
                            onClick = {
                                sort = ArtistTracksSort.Rating
                                sortMenuOpen = false
                            },
                        )
                        YaDropdownMenuItem(
                            text = strings.sortByTitle,
                            checked = sort == ArtistTracksSort.Title,
                            onClick = {
                                sort = ArtistTracksSort.Title
                                sortMenuOpen = false
                            },
                        )
                        YaDropdownMenuItem(
                            text = strings.sortByAlbum,
                            checked = sort == ArtistTracksSort.Album,
                            onClick = {
                                sort = ArtistTracksSort.Album
                                sortMenuOpen = false
                            },
                        )
                    }
                }
            }
        }

        when {
            page.loading && page.tracks.isEmpty() -> {
                item(key = "artist_tracks_loading", contentType = "loading") {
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

            page.error != null && page.tracks.isEmpty() -> {
                item(key = "artist_tracks_error", contentType = "error") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight(0.65f)
                            .padding(horizontal = 24.dp),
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
            }

            displayTracks.isEmpty() -> {
                item(key = "artist_tracks_empty", contentType = "empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight(0.65f)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (q.isNotEmpty()) strings.searchNothingFound else strings.artistTracksNotFound,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelM,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            else -> {
                itemsIndexed(
                    items = displayTracks,
                    key = { idx, t -> "${t.id}_$idx" },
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
                                tracks = displayTracks,
                                startIndex = idx,
                                sourceTitle = page.title,
                                sourceHeader = strings.popularTracks,
                                sourceTarget = page.target,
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
