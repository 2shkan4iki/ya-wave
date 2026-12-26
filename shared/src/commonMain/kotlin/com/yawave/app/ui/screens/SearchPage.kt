package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.Card
import com.yawave.app.ui.components.BlockHeader
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.ChartRow
import com.yawave.app.ui.components.MobileItemColumnsGrid
import com.yawave.app.ui.components.MobileTrackColumnsGrid
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.Shelf
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.extractSloplessArtistId
import com.yawave.app.ui.components.rememberSloplessFilteredArtists
import com.yawave.app.ui.components.rememberSloplessFilteredCards
import com.yawave.app.ui.components.rememberSloplessFilteredChartTracks
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.components.albumFromTargetOrNull
import com.yawave.app.ui.components.isLikesTarget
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
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun SearchPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val search = state.search
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp

    RegisterMobileTopBar(
        enabled = narrow,
        title = strings.navSearch,
        searchConfig = MobileTopBarSearchConfig(
            query = search.query,
            placeholder = strings.searchPlaceholder,
            onQueryChange = store::updateSearchQuery,
            searchGlow = true,
        ),
    )

    val hasSuggestions = search.suggestions.isNotEmpty() && search.query.isNotBlank()
    val homeListState = rememberRestorableLazyListState("search")
    val resultsListState = rememberRestorableLazyListState("search:results:${search.query.trim()}")
    val activeListState = if (search.query.isBlank()) homeListState else resultsListState
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val topBlurFadePx = with(density) { 32.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactor by remember(activeListState, topBlurFadePx) {
        derivedStateOf {
            if (activeListState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (activeListState.firstVisibleItemScrollOffset / topBlurFadePx).coerceIn(0f, 1f)
            }
        }
    }
    val canScrollForward by remember(activeListState) {
        derivedStateOf { activeListState.canScrollForward }
    }
    val bottomBlurFactor by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "searchBottomBlurFactor",
    )
    val desktopHeaderHeight by animateDpAsState(
        targetValue = if (hasSuggestions) 118.dp else 74.dp,
        animationSpec = tween(durationMillis = 180),
        label = "searchDesktopHeaderHeight",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (narrow) {
                Spacer(Modifier.height(topOverlay + 8.dp))
                SearchSuggestionsBar(
                    visible = hasSuggestions,
                    suggestions = search.suggestions,
                    onSelect = store::updateSearchQuery,
                )
            }

            AnimatedContent(
                targetState = search.query.isBlank(),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    if (targetState) {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 10 })
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { it / 14 },
                            )
                    } else {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 10 })
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { -it / 14 },
                            )
                    }
                },
                label = "searchModeTransition",
            ) { isSearchHome ->
            val listState = if (isSearchHome) homeListState else resultsListState
            val landing = search.landing
            val histTracks = rememberSloplessFilteredTracks(search.historyTracks)
            val histCards = rememberSloplessFilteredCards(search.historyCards.ifEmpty { landing?.history.orEmpty() })
            val visibleMixes = rememberSloplessFilteredCards(landing?.mixes.orEmpty())
            val visibleChart = rememberSloplessFilteredChartTracks(landing?.chart.orEmpty())
            val visibleNewPlaylists = rememberSloplessFilteredCards(landing?.newPlaylists.orEmpty())
            val visibleTracks = rememberSloplessFilteredTracks(search.result?.tracks.orEmpty())
            val visibleArtists = rememberSloplessFilteredArtists(search.result?.artists.orEmpty())
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .progressiveEdgeBlur(
                        topHeight = desktopHeaderHeight + 20.dp,
                        bottomHeight = 36.dp,
                        topMaxRadius = 20.dp * topBlurFactor,
                        bottomMaxRadius = 18.dp * bottomBlurFactor,
                        enabled = !narrow && !lightMode && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
                    ),
                contentPadding = PaddingValues(
                    top = if (narrow) 0.dp else desktopHeaderHeight,
                    bottom = if (narrow) bottomOverlay + 24.dp else 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
            if (isSearchHome) {
                item {
                    PillTabs(
                        tabs = listOf(strings.searchTabPopular, strings.searchTabHistory),
                        selectedIndex = search.selectedTab,
                        onSelect = store::selectSearchTab,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }

                if (search.selectedTab == 1) {
                    when {
                        search.historyLoading && histTracks.isEmpty() && histCards.isEmpty() -> {
                            item {
                                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                                }
                            }
                        }
                        histTracks.isEmpty() && histCards.isEmpty() -> {
                            item {
                                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                    Text(strings.searchHistoryEmpty, color = colors.controlsColorPrimaryTextEnabled)
                                }
                            }
                        }
                        else -> {
                            if (histTracks.isNotEmpty()) {
                                item {
                                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                                        BlockHeader(title = strings.tracks)
                                        Spacer(Modifier.height(10.dp))
                                        histTracks.forEachIndexed { idx, track ->
                                            TrackRow(
                                                track = track,
                                                isCurrent = state.player.currentTrack?.id == track.id,
                                                isPlaying = state.player.isPlaying,
                                                isLiked = track.id in state.likedTrackIds,
                                                compact = narrow,
                                                onPlay = { store.playOrToggleQueueTrack(histTracks, idx, strings.searchHistoryTitle) },
                                                onLike = { store.toggleLike(track) },
                                                onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                                onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                            )
                                        }
                                    }
                                }
                            }
                            if (histCards.isNotEmpty()) {
                                item {
                                    Shelf(
                                        title = if (histTracks.isEmpty()) strings.searchHistoryTitle else strings.searchRecentlySearched,
                                        items = histCards,
                                    ) { _, card ->
                                        ObserveSloplessArtist(extractSloplessArtistId(card.target))
                                        val isLikesCard = isLikesTarget(card.target)
                                        val isPlaylistCard = card.target.startsWith("playlist:") || isLikesCard
                                        val album = albumFromTargetOrNull(
                                            target = card.target,
                                            title = card.title,
                                            artists = card.subtitle,
                                            covers = card.covers,
                                            explicit = card.explicit,
                                        )
                                        val isAlbumCard = album != null
                                        val isAlbumLiked = album != null && album.id in state.likedAlbumIds
                                        val isPinned = (isPlaylistCard || isAlbumCard) && state.isTargetPinned(card.target)
                                        CardTile(
                                            title = card.title,
                                            subtitle = card.subtitle,
                                            covers = card.covers,
                                            round = card.round,
                                            explicit = card.explicit,
                                            isLikes = isLikesCard,
                                            isPinned = isPinned,
                                            isLiked = isAlbumLiked,
                                            onClick = { store.openTarget(card.target, card.title) },
                                            onPlay = when {
                                                isPlaylistCard || isAlbumCard -> {
                                                    { store.playTarget(card.target, card.title) }
                                                }
                                                card.round && card.target.startsWith("artist:") -> {
                                                    { store.playArtist(card.target.removePrefix("artist:"), card.title) }
                                                }
                                                else -> null
                                            },
                                            onWave = if (isPlaylistCard) {
                                                { store.startPlaylistWave(card.target, card.title) }
                                            } else {
                                                null
                                            },
                                            onPin = if (isPlaylistCard || isAlbumCard) {
                                                { store.togglePin(card.target) }
                                            } else {
                                                null
                                            },
                                            onLike = album?.let { { store.toggleLikeAlbum(it) } },
                                            moreMenuContent = if (isPlaylistCard) {
                                                { dismiss ->
                                                    PlaylistCardMenuItems(
                                                        target = card.target,
                                                        isPinned = isPinned,
                                                        onPlay = { store.playTarget(card.target, card.title) },
                                                        onWave = { store.startPlaylistWave(card.target, card.title) },
                                                        onTogglePin = { store.togglePin(card.target) },
                                                        onOpen = { store.openTarget(card.target, card.title) },
                                                        onDismiss = dismiss,
                                                    )
                                                }
                                            } else {
                                                null
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (search.loading && landing == null) {
                    item {
                        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                            YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                        }
                    }
                } else if (landing != null) {
                    if (visibleMixes.isNotEmpty()) {
                            item {
                                Shelf(
                                    title = strings.searchCollections,
                                    items = visibleMixes,
                                    onMoreClick = { store.openGrid(strings.searchCollections, visibleMixes) },
                                ) { _, card ->
                                    ObserveSloplessArtist(extractSloplessArtistId(card.target))
                                    val isLikesCard = isLikesTarget(card.target)
                                    val isPlaylistCard = card.target.startsWith("playlist:") || isLikesCard
                                    val album = albumFromTargetOrNull(
                                        target = card.target,
                                        title = card.title,
                                        artists = card.subtitle,
                                        covers = card.covers,
                                        explicit = card.explicit,
                                    )
                                    val isAlbumCard = album != null
                                    val isAlbumLiked = album != null && album.id in state.likedAlbumIds
                                    val isPinned = (isPlaylistCard || isAlbumCard) && state.isTargetPinned(card.target)
                                    CardTile(
                                        title = card.title,
                                        subtitle = card.subtitle,
                                        covers = card.covers,
                                        explicit = card.explicit,
                                        isMix = true,
                                        isLikes = isLikesCard,
                                        isPinned = isPinned,
                                        isLiked = isAlbumLiked,
                                        onClick = { store.openTarget(card.target, card.title) },
                                        onPlay = if (isPlaylistCard || isAlbumCard) {
                                            { store.playTarget(card.target, card.title) }
                                        } else {
                                            null
                                        },
                                        onWave = if (isPlaylistCard) {
                                            { store.startPlaylistWave(card.target, card.title) }
                                        } else {
                                            null
                                        },
                                        onPin = if (isPlaylistCard || isAlbumCard) {
                                            { store.togglePin(card.target) }
                                        } else {
                                            null
                                        },
                                        onLike = album?.let { { store.toggleLikeAlbum(it) } },
                                        moreMenuContent = if (isPlaylistCard) {
                                            { dismiss ->
                                                PlaylistCardMenuItems(
                                                    target = card.target,
                                                    isPinned = isPinned,
                                                    onPlay = { store.playTarget(card.target, card.title) },
                                                    onWave = { store.startPlaylistWave(card.target, card.title) },
                                                    onTogglePin = { store.togglePin(card.target) },
                                                    onOpen = { store.openTarget(card.target, card.title) },
                                                    onDismiss = dismiss,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                        if (visibleChart.isNotEmpty()) {
                            item {
                                if (narrow) {
                                    val chartEntries = visibleChart.take(12)
                                    val chartTracks = chartEntries.map { it.track }
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        BlockHeader(
                                            title = strings.chart,
                                            onMoreClick = { store.navigate(AppRoute.Chart) },
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                        Spacer(Modifier.height(12.dp))
                                        MobileItemColumnsGrid(
                                            items = chartEntries,
                                            rowsPerColumn = 4,
                                            maxColumns = 3,
                                        ) { idx, ct ->
                                            ChartRow(
                                                chartTrack = ct,
                                                isCurrent = state.player.currentTrack?.id == ct.track.id,
                                                isPlaying = state.player.isPlaying,
                                                isLiked = ct.track.id in state.likedTrackIds,
                                                onPlay = { store.playOrToggleQueueTrack(chartTracks, idx, strings.chart) },
                                                onLike = { store.toggleLike(ct.track) },
                                                onMore = { store.openModal(ActiveModal.TrackMenu(ct.track)) },
                                                onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                            )
                                        }
                                    }
                                } else {
                                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                                        BlockHeader(
                                            title = strings.chart,
                                            onMoreClick = { store.navigate(AppRoute.Chart) },
                                        )
                                        Spacer(Modifier.height(12.dp))
                                        val top10 = visibleChart.take(10)
                                        val chartTracks = top10.map { it.track }
                                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                top10.take(5).forEachIndexed { idx, ct ->
                                                    ChartRow(
                                                        chartTrack = ct,
                                                        isCurrent = state.player.currentTrack?.id == ct.track.id,
                                                        isPlaying = state.player.isPlaying,
                                                        isLiked = ct.track.id in state.likedTrackIds,
                                                        onPlay = { store.playOrToggleQueueTrack(chartTracks, idx, strings.chart) },
                                                        onLike = { store.toggleLike(ct.track) },
                                                        onMore = { store.openModal(ActiveModal.TrackMenu(ct.track)) },
                                                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                top10.drop(5).forEachIndexed { idx, ct ->
                                                    ChartRow(
                                                        chartTrack = ct,
                                                        isCurrent = state.player.currentTrack?.id == ct.track.id,
                                                        isPlaying = state.player.isPlaying,
                                                        isLiked = ct.track.id in state.likedTrackIds,
                                                        onPlay = { store.playOrToggleQueueTrack(chartTracks, idx + 5, strings.chart) },
                                                        onLike = { store.toggleLike(ct.track) },
                                                        onMore = { store.openModal(ActiveModal.TrackMenu(ct.track)) },
                                                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (visibleNewPlaylists.isNotEmpty()) {
                            item {
                                Shelf(
                                    title = strings.searchNewPlaylists,
                                    items = visibleNewPlaylists,
                                    onMoreClick = { store.openGrid(strings.searchNewPlaylists, visibleNewPlaylists) },
                                ) { _, card ->
                                    ObserveSloplessArtist(extractSloplessArtistId(card.target))
                                    val album = albumFromTargetOrNull(
                                        target = card.target,
                                        title = card.title,
                                        artists = card.subtitle,
                                        covers = card.covers,
                                        explicit = card.explicit,
                                    )
                                    val isAlbumCard = album != null
                                    val isAlbumLiked = album != null && album.id in state.likedAlbumIds
                                    val isPinned = state.isTargetPinned(card.target)
                                    CardTile(
                                        title = card.title,
                                        subtitle = card.subtitle,
                                        covers = card.covers,
                                        explicit = card.explicit,
                                        isPinned = isPinned,
                                        isLiked = isAlbumLiked,
                                        onClick = { store.openTarget(card.target, card.title) },
                                        onPlay = { store.playTarget(card.target, card.title) },
                                        onWave = if (!isAlbumCard) {
                                            { store.startPlaylistWave(card.target, card.title) }
                                        } else {
                                            null
                                        },
                                        onPin = { store.togglePin(card.target) },
                                        onLike = album?.let { { store.toggleLikeAlbum(it) } },
                                        moreMenuContent = if (!isAlbumCard) {
                                            { dismiss ->
                                                PlaylistCardMenuItems(
                                                    target = card.target,
                                                    isPinned = isPinned,
                                                    onPlay = { store.playTarget(card.target, card.title) },
                                                    onWave = { store.startPlaylistWave(card.target, card.title) },
                                                    onTogglePin = { store.togglePin(card.target) },
                                                    onOpen = { store.openTarget(card.target, card.title) },
                                                    onDismiss = dismiss,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                }
            } else {
                // Search results
                val res = search.result
                if (search.loading && res == null) {
                    item {
                        Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                        }
                    }
                } else if (res != null) {
                    if (visibleTracks.isNotEmpty()) {
                        item {
                            if (narrow) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    BlockHeader(
                                        title = strings.tracks,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    MobileTrackColumnsGrid(
                                        tracks = visibleTracks,
                                        rowsPerColumn = 4,
                                        maxColumns = 3,
                                    ) { idx, track ->
                                        TrackRow(
                                            track = track,
                                            isCurrent = state.player.currentTrack?.id == track.id,
                                            isPlaying = state.player.isPlaying,
                                            isLiked = track.id in state.likedTrackIds,
                                            compact = true,
                                            onPlay = {
                                                if (state.player.currentTrack?.id != track.id) {
                                                    store.recordSearchClick(
                                                        blockType = "track",
                                                        rawId = track.id,
                                                        clickType = "play",
                                                        blockPosition = 0,
                                                        position = idx,
                                                        track = track,
                                                    )
                                                }
                                                store.playOrToggleQueueTrack(visibleTracks, idx, strings.searchTitle(search.query))
                                            },
                                            onLike = {
                                                store.recordSearchClick(
                                                    blockType = "track",
                                                    rawId = track.id,
                                                    clickType = "like",
                                                    blockPosition = 0,
                                                    position = idx,
                                                    track = track,
                                                )
                                                store.toggleLike(track)
                                            },
                                            onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                            onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                        )
                                    }
                                }
                            } else {
                                Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                                    BlockHeader(title = strings.tracks)
                                    Spacer(Modifier.height(10.dp))
                                    val preview = visibleTracks.take(8)
                                    if (preview.size <= 4) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            preview.forEachIndexed { idx, track ->
                                                TrackRow(
                                                    track = track,
                                                    isCurrent = state.player.currentTrack?.id == track.id,
                                                    isPlaying = state.player.isPlaying,
                                                    isLiked = track.id in state.likedTrackIds,
                                                    compact = false,
                                                    onPlay = {
                                                        if (state.player.currentTrack?.id != track.id) {
                                                            store.recordSearchClick(
                                                                blockType = "track",
                                                                rawId = track.id,
                                                                clickType = "play",
                                                                blockPosition = 0,
                                                                position = idx,
                                                                track = track,
                                                            )
                                                        }
                                                        store.playOrToggleQueueTrack(visibleTracks, idx, strings.searchTitle(search.query))
                                                    },
                                                    onLike = {
                                                        store.recordSearchClick(
                                                            blockType = "track",
                                                            rawId = track.id,
                                                            clickType = "like",
                                                            blockPosition = 0,
                                                            position = idx,
                                                            track = track,
                                                        )
                                                        store.toggleLike(track)
                                                    },
                                                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                                )
                                            }
                                        }
                                    } else {
                                        val left = preview.take(4)
                                        val right = preview.drop(4)
                                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                left.forEachIndexed { idx, track ->
                                                    TrackRow(
                                                        track = track,
                                                        isCurrent = state.player.currentTrack?.id == track.id,
                                                        isPlaying = state.player.isPlaying,
                                                        isLiked = track.id in state.likedTrackIds,
                                                        onPlay = {
                                                            if (state.player.currentTrack?.id != track.id) {
                                                                store.recordSearchClick(
                                                                    blockType = "track",
                                                                    rawId = track.id,
                                                                    clickType = "play",
                                                                    blockPosition = 0,
                                                                    position = idx,
                                                                    track = track,
                                                                )
                                                            }
                                                            store.playOrToggleQueueTrack(visibleTracks, idx, strings.searchTitle(search.query))
                                                        },
                                                        onLike = {
                                                            store.recordSearchClick(
                                                                blockType = "track",
                                                                rawId = track.id,
                                                                clickType = "like",
                                                                blockPosition = 0,
                                                                position = idx,
                                                                track = track,
                                                            )
                                                            store.toggleLike(track)
                                                        },
                                                        onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                                    )
                                                }
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                right.forEachIndexed { idx, track ->
                                                    TrackRow(
                                                        track = track,
                                                        isCurrent = state.player.currentTrack?.id == track.id,
                                                        isPlaying = state.player.isPlaying,
                                                        isLiked = track.id in state.likedTrackIds,
                                                        onPlay = {
                                                            if (state.player.currentTrack?.id != track.id) {
                                                                store.recordSearchClick(
                                                                    blockType = "track",
                                                                    rawId = track.id,
                                                                    clickType = "play",
                                                                    blockPosition = 0,
                                                                    position = idx + 4,
                                                                    track = track,
                                                                )
                                                            }
                                                            store.playOrToggleQueueTrack(visibleTracks, idx + 4, strings.searchTitle(search.query))
                                                        },
                                                        onLike = {
                                                            store.recordSearchClick(
                                                                blockType = "track",
                                                                rawId = track.id,
                                                                clickType = "like",
                                                                blockPosition = 0,
                                                                position = idx + 4,
                                                                track = track,
                                                            )
                                                            store.toggleLike(track)
                                                        },
                                                        onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (visibleArtists.isNotEmpty()) {
                        item {
                            Shelf(title = strings.artists, items = visibleArtists) { idx, artist ->
                                ObserveSloplessArtist(artist.id)
                                val artistCard = Card(
                                    title = artist.name,
                                    covers = listOfNotNull(artist.cover),
                                    round = true,
                                    target = ApiTarget.artist(artist.id),
                                )
                                CardTile(
                                    title = artist.name,
                                    covers = listOfNotNull(artist.cover),
                                    round = true,
                                    onClick = {
                                        store.recordSearchClick(
                                            blockType = "artist",
                                            rawId = artist.id,
                                            clickType = "navigate",
                                            blockPosition = 1,
                                            position = idx,
                                            card = artistCard,
                                        )
                                        store.navigate(AppRoute.Artist(artist.id))
                                    },
                                    onPlay = {
                                        store.recordSearchClick(
                                            blockType = "artist",
                                            rawId = artist.id,
                                            clickType = "play",
                                            blockPosition = 1,
                                            position = idx,
                                            card = artistCard,
                                        )
                                        store.playArtist(artist.id, artist.name)
                                    },
                                )
                            }
                        }
                    }
                    if (res.albums.isNotEmpty()) {
                        item {
                            Shelf(title = strings.albums, items = res.albums) { idx, alb ->
                                val target = ApiTarget.album(alb.id)
                                val isPinned = state.isTargetPinned(target)
                                val isLiked = alb.id in state.likedAlbumIds
                                val albumCard = Card(
                                    title = alb.title,
                                    subtitle = alb.artists,
                                    covers = listOfNotNull(alb.cover),
                                    target = target,
                                    explicit = alb.explicit,
                                )
                                CardTile(
                                    title = alb.title,
                                    subtitle = alb.artists,
                                    covers = listOfNotNull(alb.cover),
                                    explicit = alb.explicit,
                                    isPinned = isPinned,
                                    isLiked = isLiked,
                                    onClick = {
                                        store.recordSearchClick(
                                            blockType = "album",
                                            rawId = alb.id,
                                            clickType = "navigate",
                                            blockPosition = 2,
                                            position = idx,
                                            card = albumCard,
                                        )
                                        store.openTarget(target, alb.title)
                                    },
                                    onPlay = {
                                        store.recordSearchClick(
                                            blockType = "album",
                                            rawId = alb.id,
                                            clickType = "play",
                                            blockPosition = 2,
                                            position = idx,
                                            card = albumCard,
                                        )
                                        store.playTarget(target, alb.title)
                                    },
                                    onPin = { store.togglePin(target) },
                                    onLike = {
                                        store.recordSearchClick(
                                            blockType = "album",
                                            rawId = alb.id,
                                            clickType = "like",
                                            blockPosition = 2,
                                            position = idx,
                                            card = albumCard,
                                        )
                                        store.toggleLikeAlbum(alb)
                                    },
                                )
                            }
                        }
                    }
                    if (res.playlists.isNotEmpty()) {
                        item {
                            Shelf(title = strings.playlists, items = res.playlists) { idx, pl ->
                                val target = ApiTarget.playlist(pl.uid, pl.kind)
                                val isLikesPl = isLikesTarget(target, pl.kind)
                                val isPinned = state.isTargetPinned(target)
                                val plCard = Card(
                                    title = pl.title,
                                    subtitle = pl.owner,
                                    covers = pl.covers,
                                    target = target,
                                )
                                CardTile(
                                    title = pl.title,
                                    subtitle = pl.owner,
                                    covers = if (isLikesPl) {
                                        listOfNotNull(pl.covers.firstOrNull { it.isNotBlank() } ?: state.resolvedLikesCover)
                                    } else {
                                        pl.covers
                                    },
                                    isLikes = isLikesPl,
                                    isPinned = isPinned,
                                    onClick = {
                                        store.recordSearchClick(
                                            blockType = "playlist",
                                            rawId = "${pl.uid}:${pl.kind}",
                                            clickType = "navigate",
                                            blockPosition = 3,
                                            position = idx,
                                            card = plCard,
                                        )
                                        store.openTarget(target, pl.title)
                                    },
                                    onPlay = {
                                        store.recordSearchClick(
                                            blockType = "playlist",
                                            rawId = "${pl.uid}:${pl.kind}",
                                            clickType = "play",
                                            blockPosition = 3,
                                            position = idx,
                                            card = plCard,
                                        )
                                        store.playTarget(target, pl.title)
                                    },
                                    onWave = { store.startPlaylistWave(target, pl.title) },
                                    onPin = { store.togglePin(target) },
                                    moreMenuContent = { dismiss ->
                                        PlaylistCardMenuItems(
                                            target = target,
                                            isPinned = isPinned,
                                            onPlay = { store.playTarget(target, pl.title) },
                                            onWave = { store.startPlaylistWave(target, pl.title) },
                                            onTogglePin = { store.togglePin(target) },
                                            onOpen = { store.openTarget(target, pl.title) },
                                            onDismiss = dismiss,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    if (visibleTracks.isEmpty() && visibleArtists.isEmpty() && res.albums.isEmpty() && res.playlists.isEmpty()) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                Text(strings.searchNothingFound, color = colors.controlsColorPrimaryTextEnabled)
                            }
                        }
                    }
                }
            }
        }
        }
        }

        if (!narrow) {
            val baseBg = colors.backgroundColorPrimaryEnabledContent
            SearchDesktopTopHeader(
                canBack = state.canBack || search.query.isNotEmpty(),
                onBack = store::back,
                query = search.query,
                onQueryChange = store::updateSearchQuery,
                placeholder = strings.searchPlaceholder,
                hasSuggestions = hasSuggestions,
                suggestions = search.suggestions,
                topBlurFactor = topBlurFactor,
                lightMode = lightMode,
                baseBg = baseBg,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            if (bottomBlurFactor > 0.005f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(28.dp)
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                1.00f to baseBg.copy(alpha = (if (lightMode) 0.72f else 0.34f) * bottomBlurFactor),
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
private fun SearchDesktopTopHeader(
    canBack: Boolean,
    onBack: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    hasSuggestions: Boolean,
    suggestions: List<String>,
    topBlurFactor: Float,
    lightMode: Boolean,
    baseBg: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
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
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NavArrows(
                canBack = canBack,
                onBack = onBack,
            )
            YaTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = placeholder,
                searchGlow = true,
                modifier = Modifier.weight(1f),
            )
        }
        SearchSuggestionsBar(
            visible = hasSuggestions,
            suggestions = suggestions,
            onSelect = onQueryChange,
        )
    }
}

@Composable
private fun SearchSuggestionsBar(
    visible: Boolean,
    suggestions: List<String>,
    onSelect: (String) -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(180)) + fadeIn(tween(180)),
        exit = shrinkVertically(tween(140)) + fadeOut(tween(140)),
    ) {
        Column {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = suggestions,
                    key = { idx, suggestion -> "${suggestion}_$idx" },
                    contentType = { _, _ -> "suggestion" },
                ) { _, suggestion ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(colors.controlsColorSecondaryDefaultEnabled)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSelect(suggestion) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = suggestion,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelS,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
