package com.yawave.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.TopArtist
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.ArtistAvatarHoverOverlay
import com.yawave.app.ui.components.BlockHeader
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.MobileTrackColumnsGrid
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.Shelf
import com.yawave.app.ui.components.TopArtistCardTile
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.isArtistIdHiddenBySlopless
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.formatPlaylistSubtitle
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.resolvePlaylistAuthor
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.OfflineSection
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun CollectionPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    if (narrow) {
        MobileCollectionContent(
            state = state,
            store = store,
            modifier = modifier,
        )
        return
    }

    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val col = state.collection
    val data = col.data
    val listState = rememberRestorableLazyListState("collection")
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
        label = "collectionBottomBlurFactor",
    )
    val desktopHeaderHeight = 64.dp
    val baseBg = colors.backgroundColorPrimaryEnabledContent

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
                    enabled = !lightMode,
                    topStrengthProvider = { topBlurFactorState.value },
                    bottomStrengthProvider = { bottomBlurFactorState.value },
                ),
            contentPadding = PaddingValues(
                top = desktopHeaderHeight + 8.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {

        if (col.loading && data == null) {
            item {
                Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                }
            }
            return@LazyColumn
        }

        if (data == null) {
            val offlineDurationMs = state.downloadedTracks.sumOf { it.durationMs.coerceAtLeast(0L) }
            item(key = "offline_downloads_fallback") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (narrow) 16.dp else 24.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.controlsColorSecondaryDefaultEnabled)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { store.navigate(AppRoute.Offline(OfflineSection.Hub)) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        YaIcon(
                            icon = YaIconId.DownloadSmall,
                            size = 20.dp,
                            tint = colors.controlsColorPrimaryDefaultEnabled,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.offlineHubTitle,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelL,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (offlineDurationMs > 0L) {
                            Text(
                                text = strings.offlineDurationFormatted(offlineDurationMs),
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelS,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    YaIcon(
                        icon = YaIconId.ArrowRightSmall,
                        size = 18.dp,
                        tint = colors.controlsColorPrimaryTextEnabled,
                    )
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = col.error ?: strings.collectionLoadFailed,
                        color = colors.controlsColorPrimaryTextEnabled,
                    )
                }
            }
            return@LazyColumn
        }

        // Mobile: vibrant "My Vibe by Collection" wave banner at top
        if (narrow) {
            item {
                val waveBannerBrush = remember {
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFD60A67),
                            Color(0xFFFF1E7A),
                            Color(0xFFB5005C),
                            Color(0xFFE61982),
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(waveBannerBrush)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            store.playWave(
                                seedOverride = listOf(com.yawave.app.network.model.WAVE),
                                titleOverride = strings.navCollection,
                                headerOverride = strings.myWaveByCollection,
                            )
                            store.navigate(AppRoute.Wave)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color(0xFFFF72B6).copy(alpha = 0.45f),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = strings.myWaveByCollection,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = typo.fontSizeLabelXs,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            YaIcon(
                                icon = YaIconId.PlaySmall,
                                size = 14.dp,
                                tint = Color.White,
                            )
                            Text(
                                text = strings.navCollection,
                                fontFamily = typo.headlineFontFamily,
                                color = Color.White,
                                fontSize = typo.fontSizeLabelL,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Liked tracks section
        item {
            if (narrow) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { store.openTarget("likes", strings.likesTitle) },
                    ) {
                        LikesCover(
                            url = state.resolvedLikesCover ?: data.likesCover?.takeIf { it.isNotBlank() },
                            size = 54.dp,
                            cornerRadius = 10.dp,
                            requestPx = 200,
                        )
                        Spacer(Modifier.width(12.dp))
                        BlockHeader(
                            title = strings.likesTitle,
                            subtitle = Fmt.tracksWord(data.likesCount),
                            onMoreClick = { store.openTarget("likes", strings.likesTitle) },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    val mobilePreview = rememberSloplessFilteredTracks(data.likesPreview).take(12)
                    MobileTrackColumnsGrid(
                        tracks = mobilePreview,
                        rowsPerColumn = 3,
                        maxColumns = 4,
                    ) { idx, track ->
                        TrackRow(
                            track = track,
                            isCurrent = state.player.currentTrack?.id == track.id,
                            isPlaying = state.player.isPlaying,
                            isLiked = track.id in state.likedTrackIds,
                            compact = true,
                            onPlay = {
                                store.playOrTogglePreviewQueueTrack(
                                    mobilePreview,
                                    idx,
                                    strings.likesTitle,
                                    strings.playlist,
                                    "likes",
                                )
                            },
                            onLike = { store.toggleLike(track) },
                            onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                            onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                        )
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { store.openTarget("likes", strings.likesTitle) },
                    ) {
                        LikesCover(
                            url = state.resolvedLikesCover ?: data.likesCover?.takeIf { it.isNotBlank() },
                            size = 58.dp,
                            cornerRadius = 10.dp,
                            requestPx = 200,
                        )
                        Spacer(Modifier.width(14.dp))
                        BlockHeader(
                            title = strings.likesTitle,
                            subtitle = Fmt.tracksWord(data.likesCount),
                            onMoreClick = { store.openTarget("likes", strings.likesTitle) },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    val preview = rememberSloplessFilteredTracks(data.likesPreview).take(8)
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
                                        store.playOrTogglePreviewQueueTrack(
                                            preview,
                                            idx,
                                            strings.likesTitle,
                                            strings.playlist,
                                            "likes",
                                        )
                                    },
                                    onLike = { store.toggleLike(track) },
                                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                )
                            }
                        }
                    } else {
                        val left = preview.take(4)
                        val right = preview.drop(4)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                left.forEachIndexed { idx, track ->
                                    TrackRow(
                                        track = track,
                                        isCurrent = state.player.currentTrack?.id == track.id,
                                        isPlaying = state.player.isPlaying,
                                        isLiked = track.id in state.likedTrackIds,
                                        onPlay = {
                                            store.playOrTogglePreviewQueueTrack(
                                                preview,
                                                idx,
                                                strings.likesTitle,
                                                strings.playlist,
                                                "likes",
                                            )
                                        },
                                        onLike = { store.toggleLike(track) },
                                        onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                right.forEachIndexed { idx, track ->
                                    TrackRow(
                                        track = track,
                                        isCurrent = state.player.currentTrack?.id == track.id,
                                        isPlaying = state.player.isPlaying,
                                        isLiked = track.id in state.likedTrackIds,
                                        onPlay = {
                                            store.playOrTogglePreviewQueueTrack(
                                                preview,
                                                idx + 4,
                                                strings.likesTitle,
                                                strings.playlist,
                                                "likes",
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
            }
        }

        // Favorite artists section
        if (data.topArtists.isNotEmpty()) {
            item {
                FavoriteArtistsShelf(
                    topArtists = data.topArtists,
                    store = store,
                )
            }
        }

        // User playlists section
        item {
            val selectedTab = if (data.playlistTabs.isNotEmpty()) {
                col.selectedPlaylistTab.coerceIn(0, data.playlistTabs.lastIndex)
            } else {
                0
            }
            val playlists = data.playlistTabs.getOrNull(selectedTab)?.second.orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BlockHeader(
                    title = strings.myPlaylists,
                    onMoreClick = {
                        store.openCollectionSection(
                            block = "playlists-liked-and-playlists-created",
                            title = strings.myPlaylists,
                        )
                    },
                    modifier = Modifier.padding(horizontal = if (narrow) 16.dp else 24.dp),
                )
                if (data.playlistTabs.size > 1) {
                    PillTabs(
                        tabs = data.playlistTabs.map { it.first },
                        selectedIndex = selectedTab,
                        onSelect = store::selectCollectionPlaylistTab,
                        modifier = Modifier.padding(horizontal = if (narrow) 16.dp else 24.dp),
                    )
                }
                val shelfItems: List<Any> = listOf("NEW_PLAYLIST_TILE") + playlists
                Shelf(
                    title = "",
                    items = shelfItems,
                ) { _, entry ->
                    if (entry == "NEW_PLAYLIST_TILE") {
                        Column(
                            modifier = Modifier
                                .width(186.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { store.openModal(ActiveModal.CreatePlaylist) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(186.dp)
                                    .clip(RoundedCornerShape(YaWaveTheme.sizes.radiusSizeM))
                                    .background(colors.controlsColorSecondaryDefaultEnabled),
                                contentAlignment = Alignment.Center,
                            ) {
                                YaIcon(
                                    icon = YaIconId.AddLarge,
                                    size = 36.dp,
                                    tint = colors.controlsColorPrimaryTextEnabled,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = strings.createPlaylist,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeLabelM,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        val pl = entry as com.yawave.app.network.model.Playlist
                        val target = ApiTarget.playlist(pl.uid, pl.kind)
                        val isLikesPl = isLikesTarget(target, pl.kind)
                        val isPinned = state.isTargetPinned(target)
                        val trackCountText = if (pl.trackCount > 0) Fmt.tracksWord(pl.trackCount) else ""
                        val author = resolvePlaylistAuthor(
                            owner = pl.owner,
                            target = target,
                            currentUid = state.uid,
                            accountName = state.accountName,
                            accountLogin = state.accountLogin,
                            playlistKind = pl.kind,
                        )
                        CardTile(
                            title = pl.title,
                            subtitle = formatPlaylistSubtitle(author = author, tracksLabel = trackCountText),
                            subtitleMaxLines = 2,
                            covers = if (isLikesPl) {
                                listOfNotNull(state.resolvedLikesCover ?: pl.covers.firstOrNull { it.isNotBlank() })
                            } else {
                                pl.covers
                            },
                            isLikes = isLikesPl,
                            isPinned = isPinned,
                            onClick = { store.openTarget(target, pl.title) },
                            onPlay = { store.playTarget(target, pl.title) },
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
        }

        // My Vibe for Two rooms section
        item {
            val isDark = YaWaveTheme.isDark
            val createCircleColor = if (isDark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.08f)
            val roomEntries: List<Any> = listOf("CREATE_VIBE_ROOM") + data.vibeRooms
            Shelf(
                title = strings.myWaveForTwo,
                items = roomEntries,
            ) { _, entry ->
                if (entry == "CREATE_VIBE_ROOM") {
                    Column(
                        modifier = Modifier
                            .width(188.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { store.createVibeRoom() },
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Box(modifier = Modifier.size(width = 188.dp, height = 176.dp)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(132.dp)
                                    .clip(CircleShape)
                                    .background(createCircleColor),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .size(132.dp)
                                    .clip(CircleShape)
                                    .background(createCircleColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                YaIcon(
                                    icon = YaIconId.AddLarge,
                                    size = 36.dp,
                                    tint = colors.controlsColorPrimaryTextEnabled,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = strings.create,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelM,
                            lineHeight = typo.fontLineHeightLabelM,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(132.dp),
                        )
                    }
                } else {
                    val room = entry as com.yawave.app.network.model.VibeRoom
                    val frontAvatar = room.avatars.getOrNull(0)
                    val backAvatar = room.avatars.getOrNull(1)
                    Column(
                        modifier = Modifier
                            .width(188.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { store.openVibeRoom(room) },
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Box(modifier = Modifier.size(width = 188.dp, height = 176.dp)) {
                            CoverImage(
                                url = backAvatar,
                                size = 132.dp,
                                round = true,
                                requestPx = 300,
                                modifier = Modifier.align(Alignment.TopEnd),
                            )
                            CoverImage(
                                url = frontAvatar,
                                size = 132.dp,
                                round = true,
                                requestPx = 300,
                                modifier = Modifier.align(Alignment.BottomStart),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = room.name,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelM,
                            lineHeight = typo.fontLineHeightLabelM,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(132.dp),
                        )
                    }
                }
            }
        }

        // Favorite albums section
        if (data.albumTabs.isNotEmpty()) {
            val selectedTab = col.selectedAlbumTab.coerceIn(0, data.albumTabs.lastIndex)
            val albums = data.albumTabs[selectedTab].second
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BlockHeader(
                        title = strings.favoriteAlbums,
                        onMoreClick = {
                            store.openCollectionSection(
                                block = "albums-liked-and-albums-presaved",
                                title = strings.favoriteAlbums,
                            )
                        },
                        modifier = Modifier.padding(horizontal = if (narrow) 16.dp else 24.dp),
                    )
                    if (data.albumTabs.size > 1) {
                        PillTabs(
                            tabs = data.albumTabs.map { it.first },
                            selectedIndex = selectedTab,
                            onSelect = store::selectCollectionAlbumTab,
                            modifier = Modifier.padding(horizontal = if (narrow) 16.dp else 24.dp),
                        )
                    }
                    Shelf(
                        title = "",
                        items = albums,
                    ) { _, alb ->
                        val target = ApiTarget.album(alb.id)
                        CardTile(
                            title = alb.title,
                            subtitle = alb.artists,
                            covers = listOfNotNull(alb.cover),
                            explicit = alb.explicit,
                            isPinned = state.isTargetPinned(target),
                            isLiked = alb.id in state.likedAlbumIds,
                            onClick = { store.openTarget(target, alb.title) },
                            onPlay = { store.playTarget(target, alb.title) },
                            onPin = { store.togglePin(target) },
                            onLike = { store.toggleLikeAlbum(alb) },
                        )
                    }
                }
            }
        }

        // Podcasts, books, and dislikes links
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = if (narrow) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { store.navigate(AppRoute.NonMusic) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = strings.podcastsAndBooks,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineXs,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(6.dp))
                    YaIcon(icon = YaIconId.ArrowRightSmall, size = 18.dp, tint = colors.controlsColorPrimaryTextEnabled)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { store.openTarget("dislikes", strings.dislikesTitle) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = strings.dislikesTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineXs,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(6.dp))
                    YaIcon(icon = YaIconId.ArrowRightSmall, size = 18.dp, tint = colors.controlsColorPrimaryTextEnabled)
                }
                val offlineDurationMs = remember(state.downloadedTracks) {
                    state.downloadedTracks.sumOf { it.durationMs.coerceAtLeast(0L) }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { store.navigate(AppRoute.Offline(OfflineSection.Hub)) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = strings.offlineHubTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineXs,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(6.dp))
                    YaIcon(icon = YaIconId.ArrowRightSmall, size = 18.dp, tint = colors.controlsColorPrimaryTextEnabled)
                    if (offlineDurationMs > 0L) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = strings.offlineDurationFormatted(offlineDurationMs),
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelM,
                        )
                    }
                }
            }
        }
        }

        NavArrows(
            canBack = state.canBack,
            onBack = store::back,
            title = strings.navCollection,
            showBack = true,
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
        )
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

@Composable
internal fun FavoriteArtistsShelf(
    topArtists: List<TopArtist>,
    store: AppStore,
    modifier: Modifier = Modifier,
) {
    val hideSlopless = LocalSloplessHideFromLists.current
    val sloplessArtistIds = LocalSloplessAiArtistIds.current
    val visibleTopArtists = remember(topArtists, hideSlopless, sloplessArtistIds) {
        if (!hideSlopless || sloplessArtistIds.isEmpty()) {
            topArtists
        } else {
            topArtists.filterNot { isArtistIdHiddenBySlopless(it.artist.id, hideSlopless, sloplessArtistIds) }
        }
    }
    if (visibleTopArtists.isEmpty()) return
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Shelf(
        title = strings.favoriteArtists,
        items = visibleTopArtists,
        onMoreClick = { store.navigate(AppRoute.Artists) },
        modifier = modifier,
    ) { idx, top ->
        val rank = if (top.position > 0) top.position else idx + 1
        val isTopOne = idx == 0 || rank == 1
        TopArtistCardTile(
            top = top,
            rank = rank,
            isTopOne = isTopOne,
            size = 191.dp,
            centerText = true,
            onClick = { store.navigate(AppRoute.Artist(top.artist.id)) },
            onPlay = { store.playArtist(top.artist.id, top.artist.name) },
        )
    }
}
