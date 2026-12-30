package com.yawave.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.State
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineArtistSummary
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.localArtistCoverUri
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LazyColumnScrollbar
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.LocalArtistCoverLoader
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.LocalSloplessTrackObserver
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.isArtistIdHiddenBySlopless
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.YaAnchoredPopup
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.MobileTopBarSearchConfig
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.OfflineSection
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

internal enum class OfflineTrackFilter {
    Mine,
    Auto,
    All,
}

private enum class OfflineSortOption {
    Recent,
    ByArtist,
    Alphabetical,
}

@Composable
fun MobileOfflineScreen(
    section: OfflineSection,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean = true,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) {
        if (state.downloadedTracks.isEmpty() && state.downloadedTrackMetas.isEmpty()) {
            store.refreshOfflineDownloads()
        }
    }

    when (section) {
        OfflineSection.Hub -> MobileOfflineHubScreen(state, store, narrow, modifier)
        OfflineSection.Tracks -> MobileOfflineTracksScreen(state, store, narrow, modifier)
        OfflineSection.Playlists -> MobileOfflinePlaylistsScreen(state, store, narrow, modifier)
        OfflineSection.Albums -> MobileOfflineAlbumsScreen(state, store, narrow, modifier)
        OfflineSection.Artists -> MobileOfflineArtistsScreen(state, store, narrow, modifier)
    }
}

@Composable
private fun MobileOfflineHubScreen(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current
    val hPad = if (narrow) 16.dp else 24.dp

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(OfflineTrackFilter.Mine) }

    val listState = rememberRestorableLazyListState("offline_hub")
    val scrolledPastHeader by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }
    val isScrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 8
        }
    }

    if (narrow) {
        RegisterMobileTopBar(
            enabled = true,
            title = if (scrolledPastHeader) strings.offlineHubTitle else "",
            transparentBackground = !isScrolled,
            searchConfig = MobileTopBarSearchConfig(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = strings.offlineSearchPlaceholder,
                clearOnCollapse = true,
            ),
        )
    }

    val sortedMetas = remember(state.downloadedTrackMetas) {
        state.downloadedTrackMetas.sortedByDescending { it.savedAtMs }
    }
    val filteredMetas = remember(sortedMetas, selectedFilter, state.likedTrackIds) {
        filterOfflineMetas(sortedMetas, selectedFilter, state.likedTrackIds)
    }
    val filteredTracks = remember(filteredMetas) {
        filteredMetas.map(OfflineTrackMeta::toTrack)
    }
    val visibleFilteredTracks = rememberSloplessFilteredTracks(filteredTracks)
    val totalFilteredDurationMs = remember(visibleFilteredTracks) {
        visibleFilteredTracks.sumOf { it.durationMs.coerceAtLeast(0L) }
    }

    val metaDurationById = remember(state.downloadedTrackMetas) {
        state.downloadedTrackMetas.associate { it.id to it.durationMs.coerceAtLeast(0L) }
    }
    val playlistsDurationMs = remember(state.downloadedPlaylists, metaDurationById) {
        state.downloadedPlaylists.sumOf { pl -> pl.trackIds.sumOf { metaDurationById[it] ?: 0L } }
    }
    val albumsDurationMs = remember(state.downloadedAlbums, metaDurationById) {
        state.downloadedAlbums.sumOf { alb -> alb.trackIds.sumOf { metaDurationById[it] ?: 0L } }
    }

    val trimmedQuery = searchQuery.trim()
    val isSearching = trimmedQuery.isNotEmpty()
    val matchingTracks = remember(sortedMetas, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            sortedMetas
                .filter { matchesTrackQuery(it, trimmedQuery) }
                .map(OfflineTrackMeta::toTrack)
        }
    }
    val matchingPlaylists = remember(state.downloadedPlaylists, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            state.downloadedPlaylists.filter {
                it.title.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    val matchingAlbums = remember(state.downloadedAlbums, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            state.downloadedAlbums.filter {
                it.title.contains(trimmedQuery, ignoreCase = true) ||
                    it.artists.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    val matchingArtists = remember(state.downloadedArtists, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            state.downloadedArtists.filter {
                it.name.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    val hideSlopless = LocalSloplessHideFromLists.current
    val sloplessArtistIds = LocalSloplessAiArtistIds.current
    val visibleMatchingTracks = rememberSloplessFilteredTracks(matchingTracks)
    val visibleMatchingArtists = remember(matchingArtists, hideSlopless, sloplessArtistIds) {
        if (!hideSlopless || sloplessArtistIds.isEmpty()) {
            matchingArtists
        } else {
            matchingArtists.filterNot { isArtistIdHiddenBySlopless(it.id, hideSlopless, sloplessArtistIds) }
        }
    }
    val visibleDownloadedArtists = remember(state.downloadedArtists, hideSlopless, sloplessArtistIds) {
        if (!hideSlopless || sloplessArtistIds.isEmpty()) {
            state.downloadedArtists
        } else {
            state.downloadedArtists.filterNot { isArtistIdHiddenBySlopless(it.id, hideSlopless, sloplessArtistIds) }
        }
    }

    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val (topBlurFactorState, bottomBlurFactorState) = rememberOfflineBlurFactors(listState)
    val desktopHeaderHeight = 74.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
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
                top = if (narrow) topOverlay else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 16.dp else 24.dp,
            ),
        ) {
            if (narrow) {
                item(key = "hub_header", contentType = "header") {
                    Text(
                        text = strings.offlineHubTitle,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = hPad)
                            .padding(top = 4.dp, bottom = 14.dp),
                    )
                }
            }

        if (isSearching) {
            if (visibleMatchingTracks.isEmpty() && matchingPlaylists.isEmpty() && matchingAlbums.isEmpty() && visibleMatchingArtists.isEmpty()) {
                item(key = "search_empty", contentType = "empty") {
                    Text(
                        text = strings.searchNothingFound,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                    )
                }
            } else {
                if (visibleMatchingTracks.isNotEmpty()) {
                    item(key = "search_tracks_header", contentType = "section_header") {
                        OfflineSectionTitle(title = strings.offlineTracksTitle, horizontalPadding = hPad)
                    }
                    itemsIndexed(
                        items = visibleMatchingTracks,
                        key = { idx, t -> "search_track_${t.id}_$idx" },
                        contentType = { _, _ -> "track_row" },
                    ) { idx, track ->
                        MobileOfflineTrackRow(
                            track = track,
                            isCurrent = state.player.currentTrack?.id == track.id,
                            isDownloading = track.id in state.downloadingTrackIds,
                            onPlay = {
                                store.playOrToggleQueueTrack(
                                    tracks = visibleMatchingTracks,
                                    startIndex = idx,
                                    sourceTitle = strings.offlineHubTitle,
                                    sourceTarget = "offline",
                                )
                            },
                            onFallbackMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                            modifier = Modifier.padding(horizontal = hPad, vertical = 4.dp),
                        )
                    }
                }
                if (matchingPlaylists.isNotEmpty()) {
                    item(key = "search_playlists_header", contentType = "section_header") {
                        Spacer(Modifier.height(12.dp))
                        OfflineSectionTitle(title = strings.playlists, horizontalPadding = hPad)
                    }
                    itemsIndexed(
                        items = matchingPlaylists,
                        key = { idx, it -> "search_pl_${it.target}_$idx" },
                        contentType = { _, _ -> "playlist_row" },
                    ) { _, playlist ->
                        OfflinePlaylistRow(
                            playlist = playlist,
                            onClick = { store.openTarget(playlist.target, playlist.title) },
                            horizontalPadding = hPad,
                        )
                    }
                }
                if (matchingAlbums.isNotEmpty()) {
                    item(key = "search_albums_header", contentType = "section_header") {
                        Spacer(Modifier.height(12.dp))
                        OfflineSectionTitle(title = strings.albums, horizontalPadding = hPad)
                    }
                    itemsIndexed(
                        items = matchingAlbums,
                        key = { idx, it -> "search_alb_${it.id}_$idx" },
                        contentType = { _, _ -> "album_row" },
                    ) { _, album ->
                        OfflineAlbumRow(
                            album = album,
                            onClick = { store.openTarget("album:${album.id}", album.title) },
                            horizontalPadding = hPad,
                        )
                    }
                }
                if (visibleMatchingArtists.isNotEmpty()) {
                    item(key = "search_artists_header", contentType = "section_header") {
                        Spacer(Modifier.height(12.dp))
                        OfflineSectionTitle(title = strings.offlineArtistsTitle, horizontalPadding = hPad)
                    }
                    itemsIndexed(
                        items = visibleMatchingArtists,
                        key = { idx, it -> "search_art_${it.id}_${it.name}_$idx" },
                        contentType = { _, _ -> "artist_row" },
                    ) { _, artist ->
                        OfflineArtistRow(
                            artist = artist,
                            onClick = {
                                if (artist.id.isNotBlank()) {
                                    store.navigate(AppRoute.Artist(artist.id))
                                }
                            },
                            horizontalPadding = hPad,
                        )
                    }
                }
            }
        } else {
            // Section 1: "Скачанные треки >"
            item(key = "tracks_section", contentType = "section") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OfflineSectionNavHeader(
                        title = strings.offlineDownloads,
                        onClick = { store.navigate(AppRoute.Offline(OfflineSection.Tracks)) },
                        horizontalPadding = hPad,
                    )
                    Row(
                        modifier = Modifier.padding(horizontal = hPad),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = strings.tracksCountFormatted(visibleFilteredTracks.size),
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = strings.offlineDurationFormatted(totalFilteredDurationMs),
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OfflineFilterChipsRow(
                        selected = selectedFilter,
                        onSelect = { selectedFilter = it },
                        modifier = Modifier.padding(horizontal = hPad),
                    )
                    Spacer(Modifier.height(12.dp))
                    if (visibleFilteredTracks.isEmpty()) {
                        Text(
                            text = if (sortedMetas.isEmpty()) strings.offlineEmpty else strings.offlineEmptyFilter,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = hPad, vertical = 18.dp),
                        )
                    } else {
                        OfflineHubTracksColumns(
                            tracks = visibleFilteredTracks,
                            currentTrackId = state.player.currentTrack?.id,
                            downloadingTrackIds = state.downloadingTrackIds,
                            onPlayTrack = { idx ->
                                store.playOrToggleQueueTrack(
                                    tracks = visibleFilteredTracks,
                                    startIndex = idx,
                                    sourceTitle = strings.offlineDownloads,
                                    sourceTarget = "offline",
                                )
                            },
                            onFallbackMore = { track -> store.openModal(ActiveModal.TrackMenu(track)) },
                            narrow = narrow,
                        )
                    }
                }
            }

            // Section 2: "Ещё в скачанном"
            if (state.downloadedPlaylists.isNotEmpty() || state.downloadedAlbums.isNotEmpty()) {
                item(key = "more_section", contentType = "shelf") {
                    Spacer(Modifier.height(24.dp))
                    OfflineSectionTitle(title = strings.offlineMoreTitle, horizontalPadding = hPad)
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = hPad),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        if (state.downloadedPlaylists.isNotEmpty()) {
                            item(key = "more_playlists", contentType = "summary_tile") {
                                val firstPlaylist = state.downloadedPlaylists.first()
                                OfflineMoreSummaryTile(
                                    title = strings.playlists,
                                    subtitle = strings.offlineDurationFormatted(playlistsDurationMs),
                                    coverUrl = firstPlaylist.cover,
                                    isLikesCover = firstPlaylist.isLikes,
                                    onClick = { store.navigate(AppRoute.Offline(OfflineSection.Playlists)) },
                                )
                            }
                        }
                        if (state.downloadedAlbums.isNotEmpty()) {
                            item(key = "more_albums", contentType = "summary_tile") {
                                val firstAlbum = state.downloadedAlbums.first()
                                OfflineMoreSummaryTile(
                                    title = strings.albums,
                                    subtitle = strings.offlineDurationFormatted(albumsDurationMs),
                                    coverUrl = firstAlbum.cover,
                                    isLikesCover = false,
                                    onClick = { store.navigate(AppRoute.Offline(OfflineSection.Albums)) },
                                )
                            }
                        }
                    }
                }
            }

            // Section 3: "Исполнители >"
            if (visibleDownloadedArtists.isNotEmpty()) {
                item(key = "artists_section", contentType = "shelf") {
                    Spacer(Modifier.height(24.dp))
                    OfflineSectionNavHeader(
                        title = strings.offlineArtistsTitle,
                        onClick = { store.navigate(AppRoute.Offline(OfflineSection.Artists)) },
                        horizontalPadding = hPad,
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = hPad),
                        horizontalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 20.dp),
                    ) {
                        itemsIndexed(
                            items = visibleDownloadedArtists,
                            key = { idx, it -> "hub_artist_${it.id}_${it.name}_$idx" },
                            contentType = { _, _ -> "artist_card" },
                        ) { _, artist ->
                            OfflineHubArtistCard(
                                artist = artist,
                                avatarSize = if (narrow) 144.dp else 160.dp,
                                onClick = {
                                    if (artist.id.isNotBlank()) {
                                        store.navigate(AppRoute.Artist(artist.id))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        }

        if (!narrow) {
            DesktopOfflineHeader(
                title = strings.offlineHubTitle,
                state = state,
                store = store,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offlineDesktopHeaderVeil({ topBlurFactorState.value }, lightMode, baseBg)
                    .padding(start = hPad, end = hPad, top = 20.dp, bottom = 12.dp),
                trailingAction = if (state.downloadedTracks.isNotEmpty()) {
                    {
                        YaPillButton(
                            text = strings.offlineClearAll,
                            icon = YaIconId.BucketSmall,
                            onClick = store::clearOfflineDownloads,
                            height = 38.dp,
                        )
                    }
                } else {
                    null
                },
            )
            OfflineDesktopBottomVeil(
                bottomBlurFactorProvider = { bottomBlurFactorState.value },
                lightMode = lightMode,
                baseBg = baseBg,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun OfflineHubTracksColumns(
    tracks: List<Track>,
    currentTrackId: String?,
    downloadingTrackIds: Set<String>,
    onPlayTrack: (Int) -> Unit,
    onFallbackMore: (Track) -> Unit,
    narrow: Boolean = true,
) {
    val columns = remember(tracks) { tracks.chunked(3) }
    val rowListState = rememberLazyListState()
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = rowListState)
    val hPad = if (narrow) 16.dp else 24.dp

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columnWidth = if (narrow) {
            if (columns.size > 1) {
                (maxWidth * 0.86f).coerceAtLeast(240.dp)
            } else {
                (maxWidth - 32.dp).coerceAtLeast(200.dp)
            }
        } else {
            minOf(380.dp, (maxWidth - 56.dp).coerceAtLeast(240.dp))
        }

        LazyRow(
            state = rowListState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(horizontal = hPad),
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(
                items = columns,
                key = { colIdx, colTracks -> colTracks.firstOrNull()?.id?.let { "${it}_$colIdx" } ?: colIdx },
                contentType = { _, _ -> "track_column" },
            ) { colIdx, colTracks ->
                Column(
                    modifier = Modifier.width(columnWidth),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    colTracks.forEachIndexed { rowIdx, track ->
                        val flatIndex = colIdx * 3 + rowIdx
                        MobileOfflineTrackRow(
                            track = track,
                            isCurrent = currentTrackId == track.id,
                            isDownloading = track.id in downloadingTrackIds,
                            onPlay = { onPlayTrack(flatIndex) },
                            onFallbackMore = { onFallbackMore(track) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineMoreSummaryTile(
    title: String,
    subtitle: String,
    coverUrl: String,
    isLikesCover: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isLikesCover) {
            LikesCover(
                url = coverUrl.takeIf { it.isNotBlank() },
                size = 64.dp,
                cornerRadius = 10.dp,
                requestPx = 200,
            )
        } else {
            CoverImage(
                url = coverUrl.takeIf { it.isNotBlank() },
                size = 64.dp,
                cornerRadius = 10.dp,
                requestPx = 200,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OfflineHubArtistCard(
    artist: OfflineArtistSummary,
    avatarSize: Dp = 144.dp,
    onClick: () -> Unit,
) {
    ObserveSloplessArtist(artist.id.takeIf { it.isNotBlank() })
    val colors = YaWaveTheme.colors
    val resolvedCover = rememberResolvedArtistCover(artist)
    Column(
        modifier = Modifier
            .width(avatarSize)
            .clip(RoundedCornerShape(12.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(enabled = artist.id.isNotBlank(), onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CoverImage(
            url = resolvedCover,
            size = avatarSize,
            round = true,
            requestPx = 320,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = artist.name,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun MobileOfflineTracksScreen(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current
    val hPad = if (narrow) 16.dp else 24.dp

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(OfflineTrackFilter.Mine) }
    var selectedSort by rememberSaveable { mutableStateOf(OfflineSortOption.Recent) }

    val listState = rememberRestorableLazyListState("offline_tracks")
    val coroutineScope = rememberCoroutineScope()
    val isScrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 8
        }
    }

    if (narrow) {
        RegisterMobileTopBar(
            enabled = true,
            title = strings.offlineTracksTitle,
            transparentBackground = !isScrolled,
            onTitleClick = if (isScrolled) {
                {
                    coroutineScope.launch {
                        listState.animateScrollToItem(0)
                    }
                }
            } else {
                null
            },
            searchConfig = MobileTopBarSearchConfig(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = strings.offlineSearchPlaceholder,
                clearOnCollapse = true,
            ),
            trailingAction = { iconTint, buttonBg ->
                OfflineSortButton(
                    selectedSort = selectedSort,
                    options = listOf(
                        OfflineSortOption.Recent,
                        OfflineSortOption.ByArtist,
                        OfflineSortOption.Alphabetical,
                    ),
                    onSelectSort = { selectedSort = it },
                    iconTint = iconTint,
                    buttonBg = buttonBg,
                )
            },
        )
    }

    val trimmedQuery = searchQuery.trim()
    val displayedTracks = remember(state.downloadedTrackMetas, selectedFilter, selectedSort, trimmedQuery, state.likedTrackIds) {
        val byFilter = filterOfflineMetas(state.downloadedTrackMetas, selectedFilter, state.likedTrackIds)
        val byQuery = if (trimmedQuery.isEmpty()) {
            byFilter
        } else {
            byFilter.filter { matchesTrackQuery(it, trimmedQuery) }
        }
        val sorted = when (selectedSort) {
            OfflineSortOption.Recent -> byQuery.sortedByDescending { it.savedAtMs }
            OfflineSortOption.ByArtist -> byQuery.sortedWith(
                compareBy<OfflineTrackMeta>({ it.artists.lowercase() }, { it.title.lowercase() }),
            )
            OfflineSortOption.Alphabetical -> byQuery.sortedBy { it.title.lowercase() }
        }
        sorted.map(OfflineTrackMeta::toTrack)
    }
    val visibleTracks = rememberSloplessFilteredTracks(displayedTracks)
    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val (topBlurFactorState, bottomBlurFactorState) = rememberOfflineBlurFactors(listState)
    val desktopHeaderHeight = 122.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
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
                top = if (narrow) topOverlay + 8.dp else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 20.dp else 24.dp,
            ),
        ) {
            if (narrow) {
                item(key = "offline_tracks_filter", contentType = "filter_chips") {
                    OfflineFilterChipsRow(
                        selected = selectedFilter,
                        onSelect = { selectedFilter = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = hPad)
                            .padding(bottom = 12.dp),
                    )
                }
            }

        if (visibleTracks.isEmpty()) {
            item(key = "tracks_empty", contentType = "empty") {
                Text(
                    text = when {
                        trimmedQuery.isNotEmpty() -> strings.searchNothingFound
                        state.downloadedTrackMetas.isEmpty() -> strings.offlineEmpty
                        else -> strings.offlineEmptyFilter
                    },
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                )
            }
        } else {
            itemsIndexed(
                items = visibleTracks,
                key = { idx, t -> "offline_track_${t.id}_$idx" },
                contentType = { _, _ -> "track_row" },
            ) { idx, track ->
                MobileOfflineTrackRow(
                    track = track,
                    isCurrent = state.player.currentTrack?.id == track.id,
                    isDownloading = track.id in state.downloadingTrackIds,
                    onPlay = {
                        store.playOrToggleQueueTrack(
                            tracks = visibleTracks,
                            startIndex = idx,
                            sourceTitle = strings.offlineTracksTitle,
                            sourceTarget = "offline",
                        )
                    },
                    onFallbackMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                    modifier = Modifier.padding(horizontal = hPad, vertical = 5.dp),
                )
            }
        }
        }

        LazyColumnScrollbar(
            listState = listState,
            topPadding = if (narrow) topOverlay + 8.dp else desktopHeaderHeight + 6.dp,
            bottomPadding = if (narrow) bottomOverlay + 6.dp else 8.dp,
            modifier = Modifier.align(Alignment.CenterEnd),
        )

        if (!narrow) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .offlineDesktopHeaderVeil({ topBlurFactorState.value }, lightMode, baseBg)
                    .padding(start = hPad, end = hPad, top = 20.dp, bottom = 12.dp),
            ) {
                DesktopOfflineHeader(
                    title = strings.offlineTracksTitle,
                    state = state,
                    store = store,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    trailingAction = {
                        OfflineSortButton(
                            selectedSort = selectedSort,
                            options = listOf(
                                OfflineSortOption.Recent,
                                OfflineSortOption.ByArtist,
                                OfflineSortOption.Alphabetical,
                            ),
                            onSelectSort = { selectedSort = it },
                            iconTint = colors.controlsColorSecondaryOnDefaultEnabled,
                            buttonBg = colors.controlsColorSecondaryDefaultEnabled,
                        )
                    },
                )
                Spacer(Modifier.height(12.dp))
                OfflineFilterChipsRow(
                    selected = selectedFilter,
                    onSelect = { selectedFilter = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OfflineDesktopBottomVeil(
                bottomBlurFactorProvider = { bottomBlurFactorState.value },
                lightMode = lightMode,
                baseBg = baseBg,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun MobileOfflinePlaylistsScreen(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current
    val hPad = if (narrow) 16.dp else 24.dp

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var selectedSort by rememberSaveable { mutableStateOf(OfflineSortOption.Recent) }

    if (narrow) {
        RegisterMobileTopBar(
            enabled = true,
            title = strings.offlinePlaylistsTitle,
            searchConfig = MobileTopBarSearchConfig(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = strings.offlineSearchPlaceholder,
                clearOnCollapse = true,
            ),
            trailingAction = { iconTint, buttonBg ->
                OfflineSortButton(
                    selectedSort = selectedSort,
                    options = listOf(OfflineSortOption.Recent, OfflineSortOption.Alphabetical),
                    onSelectSort = { selectedSort = it },
                    iconTint = iconTint,
                    buttonBg = buttonBg,
                )
            },
        )
    }

    val trimmedQuery = searchQuery.trim()
    val displayedPlaylists = remember(state.downloadedPlaylists, selectedTab, selectedSort, trimmedQuery) {
        val wantCreated = selectedTab == 0
        val byTab = state.downloadedPlaylists.filter { it.isCreatedByUser == wantCreated }
        val byQuery = if (trimmedQuery.isEmpty()) {
            byTab
        } else {
            byTab.filter { it.title.contains(trimmedQuery, ignoreCase = true) }
        }
        when (selectedSort) {
            OfflineSortOption.Alphabetical -> byQuery.sortedBy { it.title.lowercase() }
            else -> byQuery.sortedByDescending { it.savedAtMs }
        }
    }

    val listState = rememberRestorableLazyListState("offline_playlists")
    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val (topBlurFactorState, bottomBlurFactorState) = rememberOfflineBlurFactors(listState)
    val desktopHeaderHeight = 122.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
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
                top = if (narrow) topOverlay + 8.dp else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 20.dp else 24.dp,
            ),
        ) {
            if (narrow) {
                item(key = "offline_playlists_tabs", contentType = "playlist_tabs") {
                    OfflineTwoPillTabs(
                        leftLabel = strings.offlinePlaylistTabCollected,
                        rightLabel = strings.offlinePlaylistTabLiked,
                        selectedIndex = selectedTab,
                        onSelect = { selectedTab = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = hPad)
                            .padding(bottom = 12.dp),
                    )
                }
            }

        if (displayedPlaylists.isEmpty()) {
            item(key = "playlists_empty", contentType = "empty") {
                Text(
                    text = if (trimmedQuery.isNotEmpty()) strings.searchNothingFound else strings.offlineEmptyFilter,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                )
            }
        } else {
            itemsIndexed(
                items = displayedPlaylists,
                key = { idx, it -> "offline_pl_${it.target}_$idx" },
                contentType = { _, _ -> "playlist_row" },
            ) { _, playlist ->
                OfflinePlaylistRow(
                    playlist = playlist,
                    fallbackOwner = if (playlist.isLikes || playlist.isCreatedByUser) {
                        state.accountName.ifBlank { state.accountLogin }
                    } else {
                        ""
                    },
                    onClick = { store.openTarget(playlist.target, playlist.title) },
                    horizontalPadding = hPad,
                )
            }
        }
        }

        if (!narrow) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .offlineDesktopHeaderVeil({ topBlurFactorState.value }, lightMode, baseBg)
                    .padding(start = hPad, end = hPad, top = 20.dp, bottom = 12.dp),
            ) {
                DesktopOfflineHeader(
                    title = strings.offlinePlaylistsTitle,
                    state = state,
                    store = store,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    trailingAction = {
                        OfflineSortButton(
                            selectedSort = selectedSort,
                            options = listOf(OfflineSortOption.Recent, OfflineSortOption.Alphabetical),
                            onSelectSort = { selectedSort = it },
                            iconTint = colors.controlsColorSecondaryOnDefaultEnabled,
                            buttonBg = colors.controlsColorSecondaryDefaultEnabled,
                        )
                    },
                )
                Spacer(Modifier.height(12.dp))
                OfflineTwoPillTabs(
                    leftLabel = strings.offlinePlaylistTabCollected,
                    rightLabel = strings.offlinePlaylistTabLiked,
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OfflineDesktopBottomVeil(
                bottomBlurFactorProvider = { bottomBlurFactorState.value },
                lightMode = lightMode,
                baseBg = baseBg,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun MobileOfflineAlbumsScreen(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current
    val hPad = if (narrow) 16.dp else 24.dp

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSort by rememberSaveable { mutableStateOf(OfflineSortOption.Recent) }

    val listState = rememberRestorableLazyListState("offline_albums")
    val scrolledPastHeader by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }
    val isScrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 8
        }
    }

    if (narrow) {
        RegisterMobileTopBar(
            enabled = true,
            title = if (scrolledPastHeader) strings.offlineAlbumsTitle else "",
            transparentBackground = !isScrolled,
            searchConfig = MobileTopBarSearchConfig(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = strings.offlineSearchPlaceholder,
                clearOnCollapse = true,
            ),
            trailingAction = { iconTint, buttonBg ->
                OfflineSortButton(
                    selectedSort = selectedSort,
                    options = listOf(
                        OfflineSortOption.Recent,
                        OfflineSortOption.ByArtist,
                        OfflineSortOption.Alphabetical,
                    ),
                    onSelectSort = { selectedSort = it },
                    iconTint = iconTint,
                    buttonBg = buttonBg,
                )
            },
        )
    }

    val trimmedQuery = searchQuery.trim()
    val displayedAlbums = remember(state.downloadedAlbums, selectedSort, trimmedQuery) {
        val byQuery = if (trimmedQuery.isEmpty()) {
            state.downloadedAlbums
        } else {
            state.downloadedAlbums.filter {
                it.title.contains(trimmedQuery, ignoreCase = true) ||
                    it.artists.contains(trimmedQuery, ignoreCase = true)
            }
        }
        when (selectedSort) {
            OfflineSortOption.Recent -> byQuery.sortedByDescending { it.savedAtMs }
            OfflineSortOption.ByArtist -> byQuery.sortedWith(
                compareBy<OfflineAlbumMeta>({ it.artists.lowercase() }, { it.title.lowercase() }),
            )
            OfflineSortOption.Alphabetical -> byQuery.sortedBy { it.title.lowercase() }
        }
    }

    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val (topBlurFactorState, bottomBlurFactorState) = rememberOfflineBlurFactors(listState)
    val desktopHeaderHeight = 74.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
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
                top = if (narrow) topOverlay else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 20.dp else 24.dp,
            ),
        ) {
            if (narrow) {
                item(key = "albums_header", contentType = "header") {
                    Text(
                        text = strings.offlineAlbumsTitle,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = hPad)
                            .padding(top = 4.dp, bottom = 12.dp),
                    )
                }
            }

        if (displayedAlbums.isEmpty()) {
            item(key = "albums_empty", contentType = "empty") {
                Text(
                    text = if (trimmedQuery.isNotEmpty()) strings.searchNothingFound else strings.offlineEmptyFilter,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                )
            }
        } else {
            itemsIndexed(
                items = displayedAlbums,
                key = { idx, it -> "offline_alb_${it.id}_$idx" },
                contentType = { _, _ -> "album_row" },
            ) { _, album ->
                OfflineAlbumRow(
                    album = album,
                    onClick = { store.openTarget("album:${album.id}", album.title) },
                    horizontalPadding = hPad,
                )
            }
        }
        }

        if (!narrow) {
            DesktopOfflineHeader(
                title = strings.offlineAlbumsTitle,
                state = state,
                store = store,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offlineDesktopHeaderVeil({ topBlurFactorState.value }, lightMode, baseBg)
                    .padding(start = hPad, end = hPad, top = 20.dp, bottom = 12.dp),
                trailingAction = {
                    OfflineSortButton(
                        selectedSort = selectedSort,
                        options = listOf(
                            OfflineSortOption.Recent,
                            OfflineSortOption.ByArtist,
                            OfflineSortOption.Alphabetical,
                        ),
                        onSelectSort = { selectedSort = it },
                        iconTint = colors.controlsColorSecondaryOnDefaultEnabled,
                        buttonBg = colors.controlsColorSecondaryDefaultEnabled,
                    )
                },
            )
            OfflineDesktopBottomVeil(
                bottomBlurFactorProvider = { bottomBlurFactorState.value },
                lightMode = lightMode,
                baseBg = baseBg,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun MobileOfflineArtistsScreen(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current
    val hPad = if (narrow) 16.dp else 24.dp

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSort by rememberSaveable { mutableStateOf(OfflineSortOption.Recent) }

    if (narrow) {
        RegisterMobileTopBar(
            enabled = true,
            title = strings.offlineArtistsTitle,
            searchConfig = MobileTopBarSearchConfig(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = strings.offlineSearchPlaceholder,
                clearOnCollapse = true,
            ),
            trailingAction = { iconTint, buttonBg ->
                OfflineSortButton(
                    selectedSort = selectedSort,
                    options = listOf(OfflineSortOption.Recent, OfflineSortOption.Alphabetical),
                    onSelectSort = { selectedSort = it },
                    iconTint = iconTint,
                    buttonBg = buttonBg,
                )
            },
        )
    }

    val trimmedQuery = searchQuery.trim()
    val displayedArtists = remember(state.downloadedArtists, selectedSort, trimmedQuery) {
        val byQuery = if (trimmedQuery.isEmpty()) {
            state.downloadedArtists
        } else {
            state.downloadedArtists.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
        }
        when (selectedSort) {
            OfflineSortOption.Alphabetical -> byQuery.sortedBy { it.name.lowercase() }
            else -> byQuery.sortedByDescending { it.latestSavedAtMs }
        }
    }
    val hideSlopless = LocalSloplessHideFromLists.current
    val sloplessArtistIds = LocalSloplessAiArtistIds.current
    val visibleArtists = remember(displayedArtists, hideSlopless, sloplessArtistIds) {
        if (!hideSlopless || sloplessArtistIds.isEmpty()) {
            displayedArtists
        } else {
            displayedArtists.filterNot { isArtistIdHiddenBySlopless(it.id, hideSlopless, sloplessArtistIds) }
        }
    }

    val listState = rememberRestorableLazyListState("offline_artists")
    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val (topBlurFactorState, bottomBlurFactorState) = rememberOfflineBlurFactors(listState)
    val desktopHeaderHeight = 74.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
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
                top = if (narrow) topOverlay + 8.dp else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 20.dp else 24.dp,
            ),
        ) {

        if (visibleArtists.isEmpty()) {
            item(key = "artists_empty", contentType = "empty") {
                Text(
                    text = if (trimmedQuery.isNotEmpty()) strings.searchNothingFound else strings.offlineEmptyFilter,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                )
            }
        } else {
            itemsIndexed(
                items = visibleArtists,
                key = { idx, it -> "offline_art_${it.id}_${it.name}_$idx" },
                contentType = { _, _ -> "artist_row" },
            ) { _, artist ->
                OfflineArtistRow(
                    artist = artist,
                    onClick = {
                        if (artist.id.isNotBlank()) {
                            store.navigate(AppRoute.Artist(artist.id))
                        }
                    },
                    horizontalPadding = hPad,
                )
            }
        }
        }

        if (!narrow) {
            DesktopOfflineHeader(
                title = strings.offlineArtistsTitle,
                state = state,
                store = store,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offlineDesktopHeaderVeil({ topBlurFactorState.value }, lightMode, baseBg)
                    .padding(start = hPad, end = hPad, top = 20.dp, bottom = 12.dp),
                trailingAction = {
                    OfflineSortButton(
                        selectedSort = selectedSort,
                        options = listOf(OfflineSortOption.Recent, OfflineSortOption.Alphabetical),
                        onSelectSort = { selectedSort = it },
                        iconTint = colors.controlsColorSecondaryOnDefaultEnabled,
                        buttonBg = colors.controlsColorSecondaryDefaultEnabled,
                    )
                },
            )
            OfflineDesktopBottomVeil(
                bottomBlurFactorProvider = { bottomBlurFactorState.value },
                lightMode = lightMode,
                baseBg = baseBg,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun rememberOfflineBlurFactors(listState: LazyListState): Pair<State<Float>, State<Float>> {
    val density = LocalDensity.current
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
        label = "offlineBottomBlurFactor",
    )
    return topBlurFactorState to bottomBlurFactorState
}

private fun Modifier.offlineDesktopHeaderVeil(
    topBlurFactorProvider: () -> Float,
    lightMode: Boolean,
    baseBg: Color,
): Modifier = drawBehind {
    val topBlurFactor = topBlurFactorProvider()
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

@Composable
private fun OfflineDesktopBottomVeil(
    bottomBlurFactorProvider: () -> Float,
    lightMode: Boolean,
    baseBg: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .graphicsLayer { alpha = bottomBlurFactorProvider() }
            .background(
                Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    1.00f to baseBg.copy(alpha = if (lightMode) 0.72f else 0.34f),
                ),
            ),
    )
}

@Composable
private fun DesktopOfflineHeader(
    title: String,
    state: AppUiState,
    store: AppStore,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    val strings = LocalStrings.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NavArrows(
            canBack = state.canBack,
            onBack = store::back,
            title = title,
            modifier = Modifier.weight(1f),
        )
        trailingAction?.invoke()
        YaTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = strings.offlineSearchPlaceholder,
            height = 38.dp,
            modifier = Modifier.width(260.dp),
        )
    }
}

@Composable
private fun OfflineSectionNavHeader(
    title: String,
    onClick: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            fontFamily = typo.headlineFontFamily,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        YaIcon(
            icon = YaIconId.ArrowRight,
            size = 18.dp,
            tint = colors.controlsColorPrimaryTextEnabledVariant,
        )
    }
}

@Composable
private fun OfflineSectionTitle(
    title: String,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Text(
        text = title,
        fontFamily = typo.headlineFontFamily,
        color = colors.controlsColorPrimaryTextEnabledVariant,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
    )
}

@Composable
private fun OfflineFilterChipsRow(
    selected: OfflineTrackFilter,
    onSelect: (OfflineTrackFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val options = listOf(
        OfflineTrackFilter.Mine to strings.offlineFilterMine,
        OfflineTrackFilter.Auto to strings.offlineFilterAuto,
        OfflineTrackFilter.All to strings.offlineFilterAll,
    )
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (filter, label) ->
            val isSelected = selected == filter
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .then(
                        if (isSelected) {
                            Modifier.border(
                                width = 1.5.dp,
                                color = colors.controlsColorPrimaryTextEnabled,
                                shape = CircleShape,
                            )
                        } else {
                            Modifier.background(colors.controlsColorSecondaryDefaultEnabled)
                        },
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onSelect(filter) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun OfflineTwoPillTabs(
    leftLabel: String,
    rightLabel: String,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(leftLabel, rightLabel).forEachIndexed { idx, label ->
            val isSelected = selectedIndex == idx
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isSelected) colors.controlsColorSecondaryDefaultEnabled else Color.Transparent)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (isSelected) {
                        colors.controlsColorPrimaryTextEnabledVariant
                    } else {
                        colors.controlsColorPrimaryTextEnabled
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OfflinePlaylistRow(
    playlist: OfflinePlaylistMeta,
    fallbackOwner: String = "",
    onClick: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playlist.isLikes) {
            LikesCover(
                url = playlist.cover.takeIf { it.isNotBlank() },
                size = 68.dp,
                cornerRadius = 10.dp,
                requestPx = 200,
            )
        } else {
            CoverImage(
                url = playlist.cover.takeIf { it.isNotBlank() },
                size = 68.dp,
                cornerRadius = 10.dp,
                requestPx = 200,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val tracksLabel = strings.tracksCountFormatted(playlist.trackIds.size)
            val resolvedOwner = playlist.owner.trim().ifEmpty { fallbackOwner.trim() }
            val subtitleParts = listOf(resolvedOwner, tracksLabel).filter { it.isNotEmpty() }
            Spacer(Modifier.height(3.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                subtitleParts.forEachIndexed { idx, part ->
                    Text(
                        text = part,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (idx == 0) Modifier.weight(1f, fill = false) else Modifier,
                    )
                }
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

@Composable
private fun OfflineAlbumRow(
    album: OfflineAlbumMeta,
    onClick: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = YaWaveTheme.colors
    val subtitleParts = remember(album.artists, album.year) {
        listOfNotNull(
            album.artists.takeIf { it.isNotBlank() },
            album.year?.toString(),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = album.cover.takeIf { it.isNotBlank() },
            size = 68.dp,
            cornerRadius = 10.dp,
            requestPx = 200,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = album.title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitleParts.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    subtitleParts.forEachIndexed { idx, part ->
                        Text(
                            text = part,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (idx == 0) Modifier.weight(1f, fill = false) else Modifier,
                        )
                    }
                }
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

@Composable
private fun OfflineArtistRow(
    artist: OfflineArtistSummary,
    onClick: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    ObserveSloplessArtist(artist.id.takeIf { it.isNotBlank() })
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val resolvedCover = rememberResolvedArtistCover(artist)
    val subtitleParts = remember(artist.trackIds.size, artist.albumCount, strings) {
        buildList {
            add(strings.tracksCountFormatted(artist.trackIds.size))
            if (artist.albumCount > 0) {
                add(strings.albumsCountFormatted(artist.albumCount))
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(enabled = artist.id.isNotBlank(), onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = resolvedCover,
            size = 56.dp,
            round = true,
            requestPx = 200,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                subtitleParts.forEach { part ->
                    Text(
                        text = part,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (artist.id.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            YaIcon(
                icon = YaIconId.ArrowRight,
                size = 16.dp,
                tint = colors.controlsColorPrimaryTextEnabled,
            )
        }
    }
}

@Composable
private fun MobileOfflineTrackRow(
    track: Track,
    isCurrent: Boolean,
    isDownloading: Boolean,
    onPlay: () -> Unit,
    onFallbackMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val menuCallbacks = LocalTrackMenuCallbacks.current
    val sloplessObserver = LocalSloplessTrackObserver.current
    LaunchedEffect(track.id, sloplessObserver) {
        sloplessObserver?.invoke(track)
    }
    var menuOpen by remember(track.id) { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onPlay),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = track.cover,
            size = 52.dp,
            cornerRadius = 8.dp,
            requestPx = 150,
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
                    text = track.title,
                    color = if (isCurrent) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    ExplicitMark()
                }
            }
            if (track.artists.isNotBlank()) {
                Text(
                    text = track.artists,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (isDownloading) {
            YaSpinner(
                size = 16.dp,
                strokeWidth = 1.8.dp,
                color = colors.controlsColorPrimaryDefaultEnabled,
            )
        } else {
            YaIcon(
                icon = YaIconId.DownloadSmall,
                size = 18.dp,
                tint = colors.messageColorSuccessfulTextEnabled,
                contentDescription = strings.offlineDownloaded,
            )
        }
        Spacer(Modifier.width(6.dp))
        Box {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        if (menuCallbacks != null) {
                            menuOpen = !menuOpen
                        } else {
                            onFallbackMore()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.MoreSmall,
                    size = 20.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                    contentDescription = strings.more,
                )
            }

            if (menuCallbacks != null) {
                TrackDropdownMenu(
                    track = track,
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    callbacks = menuCallbacks,
                    preferAbove = false,
                    horizontalAlignment = Alignment.End,
                )
            }
        }
    }
}

@Composable
private fun OfflineSortButton(
    selectedSort: OfflineSortOption,
    options: List<OfflineSortOption>,
    onSelectSort: (OfflineSortOption) -> Unit,
    iconTint: Color,
    buttonBg: Color,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(buttonBg)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { menuExpanded = !menuExpanded },
            contentAlignment = Alignment.Center,
        ) {
            OfflineSortIcon(tint = iconTint, size = 20.dp)
        }

        OfflineSortDropdown(
            expanded = menuExpanded,
            selectedSort = selectedSort,
            options = options,
            onSelect = { option ->
                onSelectSort(option)
                menuExpanded = false
            },
            onDismiss = { menuExpanded = false },
        )
    }
}

@Composable
private fun OfflineSortDropdown(
    expanded: Boolean,
    selectedSort: OfflineSortOption,
    options: List<OfflineSortOption>,
    onSelect: (OfflineSortOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(20.dp)

    YaAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        preferAbove = false,
        horizontalAlignment = Alignment.End,
        gap = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .width(220.dp)
                .shadow(16.dp, shape, ambientColor = Color(0x44000000), spotColor = Color(0x44000000))
                .clip(shape)
                .background(colors.backgroundColorPrimaryEnabledPopover)
                .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {}
                .padding(vertical = 8.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selectedSort
                val label = sortOptionLabel(option, strings)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelect(option) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isSelected) {
                        YaIcon(
                            icon = YaIconId.Check,
                            size = 20.dp,
                            tint = colors.controlsColorPrimaryTextEnabledVariant,
                        )
                    } else {
                        Spacer(Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = label,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineSortIcon(
    tint: Color,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val barHeight = (this.size.height * 0.11f).coerceAtLeast(1.5f)
        val radius = CornerRadius(barHeight / 2f, barHeight / 2f)
        val widths = listOf(0.82f, 0.54f, 0.26f)
        val yCenters = listOf(0.26f, 0.50f, 0.74f)
        for (i in widths.indices) {
            val barW = this.size.width * widths[i]
            val x = (this.size.width - barW) / 2f
            val y = this.size.height * yCenters[i] - barHeight / 2f
            drawRoundRect(
                color = tint,
                topLeft = Offset(x, y),
                size = Size(barW, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun rememberResolvedArtistCover(artist: OfflineArtistSummary): String? {
    val coverLoader = LocalArtistCoverLoader.current
    val localCover = remember(artist.id) {
        OfflineMusicStore.localArtistCoverUri(artist.id)
    }
    var resolved by remember(artist.id, artist.fallbackCover, localCover) {
        mutableStateOf(localCover ?: artist.fallbackCover.takeIf { it.isNotBlank() })
    }
    LaunchedEffect(artist.id, artist.fallbackCover, localCover, coverLoader) {
        if (localCover != null || artist.id.isBlank() || coverLoader == null) return@LaunchedEffect
        val loaded = runCatching { coverLoader(artist.id) }.getOrNull()?.takeIf { it.isNotBlank() }
        if (loaded != null) {
            resolved = loaded
        }
    }
    return resolved
}

internal fun filterOfflineMetas(
    metas: List<OfflineTrackMeta>,
    filter: OfflineTrackFilter,
    likedTrackIds: Set<String> = emptySet(),
): List<OfflineTrackMeta> = when (filter) {
    OfflineTrackFilter.Mine -> metas.filter { it.hasManualOwnership || it.id in likedTrackIds }
    OfflineTrackFilter.Auto -> metas.filter { it.hasAutomaticOwnership && it.id !in likedTrackIds }
    OfflineTrackFilter.All -> metas
}

private fun matchesTrackQuery(meta: OfflineTrackMeta, query: String): Boolean =
    meta.title.contains(query, ignoreCase = true) ||
        meta.artists.contains(query, ignoreCase = true) ||
        meta.albumTitle.contains(query, ignoreCase = true)

private fun sortOptionLabel(option: OfflineSortOption, strings: AppStrings): String = when (option) {
    OfflineSortOption.Recent -> strings.offlineSortRecent
    OfflineSortOption.ByArtist -> strings.offlineSortByArtist
    OfflineSortOption.Alphabetical -> strings.offlineSortAlpha
}
