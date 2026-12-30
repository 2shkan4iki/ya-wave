package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.PointerIcon
import com.yawave.app.ui.components.DesktopDownloadActionButton
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.network.ApiLinks
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Card
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.BlockHeader
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.MobileArtistAboutSheetContent
import com.yawave.app.ui.components.MobileArtistMenuSheetContent
import com.yawave.app.ui.components.MobileHeroAction
import com.yawave.app.ui.components.MobileHeroActionBar
import com.yawave.app.ui.components.MobileTrackColumnsGrid
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.Shelf
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.extractSloplessArtistId
import com.yawave.app.ui.components.rememberSloplessFilteredCards
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaDropdownMenuItem
import com.yawave.app.ui.components.YaDropdownPopover
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaMobileBottomSheetOverlay
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.albumFromTargetOrNull
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun ArtistPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val page = state.artistPage
    val artist = page.data
    val visiblePopular = rememberSloplessFilteredTracks(artist?.popular.orEmpty())
    val visibleSimilar = rememberSloplessFilteredCards(artist?.similar.orEmpty())
    val savedArtistMeta = remember(artist?.id, state.downloadedArtistMetas) {
        artist?.id?.let { id -> state.downloadedArtistMetas.firstOrNull { it.id == id } }
    }
    val isArtistPreparing = artist != null && artist.id in state.downloadingArtistIds
    val artistTrackIds = remember(artist?.id, artist?.popular, savedArtistMeta) {
        val savedIds = savedArtistMeta?.trackIds.orEmpty().filter { it.isNotBlank() }
        if (savedIds.isNotEmpty()) savedIds else artist?.popular.orEmpty().mapNotNull { it.id.takeIf(String::isNotBlank) }
    }
    val artistTrackIdSet = remember(artistTrackIds) { artistTrackIds.toHashSet() }
    val isArtistDownloading = isArtistPreparing || remember(
        artistTrackIdSet,
        state.downloadingTrackIds,
        state.queuedDownloadTrackIds,
    ) {
        artistTrackIdSet.any { it in state.downloadingTrackIds || it in state.queuedDownloadTrackIds }
    }
    val isArtistDownloaded = savedArtistMeta != null &&
        artistTrackIdSet.isNotEmpty() &&
        !isArtistDownloading &&
        remember(artistTrackIdSet, state.downloadedTrackIds) {
            artistTrackIdSet.all { it in state.downloadedTrackIds }
        }
    val downloadProgressMap = if (isArtistDownloading && !isArtistPreparing) {
        store.downloadProgress.collectAsState().value
    } else {
        emptyMap()
    }
    val artistDownloadProgress = remember(
        isArtistPreparing,
        artistTrackIdSet,
        state.downloadedTrackIds,
        downloadProgressMap,
    ) {
        if (isArtistPreparing || artistTrackIdSet.isEmpty()) {
            0f
        } else {
            var doneCount = 0
            var inFlightSum = 0f
            for (id in artistTrackIdSet) {
                if (id in state.downloadedTrackIds) {
                    doneCount++
                } else {
                    inFlightSum += (downloadProgressMap[id] ?: 0f).coerceIn(0f, 1f)
                }
            }
            ((doneCount + inFlightSum) / artistTrackIdSet.size.toFloat()).coerceIn(0f, 1f)
        }
    }
    val artistId = (state.route as? AppRoute.Artist)?.id ?: page.id.ifBlank { artist?.id.orEmpty() }
    val listState = rememberRestorableLazyListState("artist:$artistId")
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val platformShare = com.yawave.app.ui.shell.rememberPlatformShare()
    val uriHandler = LocalUriHandler.current
    var artistAboutOpen by remember(artist?.id) { mutableStateOf(false) }
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val density = LocalDensity.current
    val scrollThresholdPx = with(density) { (if (narrow) 260.dp else 180.dp).roundToPx() }
    val scrolledPastHeader by remember(listState, scrollThresholdPx) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > scrollThresholdPx }
    }
    val topBarBlurThresholdPx = with(density) { 24.dp.roundToPx() }
    val topBarScrolled by remember(listState, topBarBlurThresholdPx) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > topBarBlurThresholdPx }
    }

    RegisterMobileTopBar(
        enabled = narrow,
        title = if (scrolledPastHeader) artist?.name.orEmpty() else "",
        transparentBackground = !topBarScrolled,
        lightIconsOnTransparent = true,
        contextMenu = if (artist != null) {
            val isArtistDisliked = artist.id in state.dislikedArtistIds
            { expanded, onDismiss ->
                YaMobileBottomSheetOverlay(
                    expanded = expanded,
                    onDismissRequest = onDismiss,
                    backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
                    maxHeightFraction = 0.85f,
                ) {
                    MobileArtistMenuSheetContent(
                        artist = artist,
                        isDisliked = isArtistDisliked,
                        isDownloaded = isArtistDownloaded || savedArtistMeta != null,
                        isDownloading = isArtistDownloading,
                        onDownload = { store.downloadArtist(artist) },
                        onCancelDownload = { store.cancelArtistDownload(artist.id) },
                        onRemoveDownload = { store.removeDownloadedArtist(artist.id) },
                        onDismiss = onDismiss,
                        onStartWave = {
                            store.playWave(
                                seedOverride = listOf("artist:${artist.id}"),
                                titleOverride = artist.name,
                                headerOverride = strings.myWaveByArtist,
                            )
                            store.navigate(AppRoute.Wave)
                        },
                        onShare = {
                            com.yawave.app.ui.shell.shareOrCopyLink(
                                url = ApiLinks.artistLink(artist.id),
                                title = artist.name,
                                useSystemShare = com.yawave.app.getPlatform().isMobile,
                                platformShare = platformShare,
                                copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                                showCopiedToast = { store.showToast(strings.linkCopied) },
                            )
                        },
                        onOpenAbout = { artistAboutOpen = true },
                        onToggleDislike = { store.toggleDislikeArtist(artist.id, artist.name) },
                    )
                }
            }
        } else {
            null
        },
    )

    if (narrow && artist != null) {
        YaMobileBottomSheetOverlay(
            expanded = artistAboutOpen,
            onDismissRequest = { artistAboutOpen = false },
            backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
            maxHeightFraction = 0.92f,
        ) {
            MobileArtistAboutSheetContent(
                artist = artist,
                onDismiss = { artistAboutOpen = false },
                onOpenUrl = { url ->
                    runCatching { uriHandler.openUri(url) }
                        .onFailure { openBrowserUrl(url) }
                },
            )
        }
    }

    val lightMode = LocalLightMode.current
    val topBlurFadePx = with(density) { 32.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactor by remember(listState, topBlurFadePx) {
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
    val bottomBlurFactor by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "artistBottomBlurFactor",
    )
    val desktopHeaderHeight = 64.dp

    Box(modifier = modifier.fillMaxSize()) {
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
                top = if (narrow) 0.dp else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 24.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(if (narrow) 24.dp else 32.dp),
        ) {

        if (page.loading && artist == null) {
            item(key = "artist_loading", contentType = "loading") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = topOverlay)
                        .height(240.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                }
            }
            return@LazyColumn
        }

        if (artist == null) {
            item(key = "artist_error", contentType = "error") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = topOverlay + 24.dp, start = 24.dp, end = 24.dp, bottom = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(page.error ?: strings.artistLoadFailed, color = colors.controlsColorPrimaryTextEnabled)
                }
            }
            return@LazyColumn
        }

        // Artist header
        item(key = "artist_header_${artist.id}", contentType = "header") {
            val artistTarget = ApiTarget.artist(artist.id)
            val isArtistLiked = artist.id in state.likedArtistIds
            val isArtistDisliked = artist.id in state.dislikedArtistIds
            val isArtistPinned = state.isTargetPinned(artistTarget)
            var artistMenuOpen by remember(artist.id) { mutableStateOf(false) }
            val artistPhotos = remember(artist.cover, artist.bannerCovers) {
                (listOfNotNull(artist.cover) + artist.bannerCovers).filter { it.isNotBlank() }.distinct()
            }

            if (narrow) {
                val isWinter = YaWaveTheme.isNewYearTheme
                val heroTint = remember(artist.color, isWinter) {
                    val rgb = artist.color
                    if (rgb != null) {
                        Color(
                            red = (rgb.r * 0.45f).toInt().coerceIn(18, 120),
                            green = (rgb.g * 0.45f).toInt().coerceIn(18, 120),
                            blue = (rgb.b * 0.45f).toInt().coerceIn(18, 120),
                        )
                    } else if (isWinter) {
                        Color(0xFF12263D)
                    } else {
                        Color(0xFF282630)
                    }
                }
                val heroCoverUrl = resolveCoverUrl(artist.cover, requestPx = 1000)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(390.dp + topOverlay)
                        .background(heroTint),
                ) {
                    if (!heroCoverUrl.isNullOrBlank()) {
                        val platformContext = LocalPlatformContext.current
                        val heroDecodePx = with(density) { (390.dp + topOverlay).roundToPx() }.coerceIn(200, 1080)
                        val heroRequest = remember(platformContext, heroCoverUrl, heroDecodePx) {
                            ImageRequest.Builder(platformContext)
                                .data(heroCoverUrl)
                                .size(heroDecodePx, heroDecodePx)
                                .precision(Precision.INEXACT)
                                .build()
                        }
                        AsyncImage(
                            model = heroRequest,
                            contentDescription = artist.name,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    store.openImageViewer(artistPhotos, initialIndex = 0, title = artist.name, round = true)
                                },
                        )
                    }
                    // Subtle top scrim so transparent MobileTopBar icons stay legible over bright photos
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(topOverlay + 56.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = 0.42f),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )
                    // Smooth bottom scrim that stays dark behind white hero controls in both dark & light themes
                    val heroBottomBg = if (YaWaveTheme.isDark) {
                        colors.backgroundColorPrimaryEnabledContent
                    } else {
                        heroTint
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.36f to Color.Transparent,
                                    0.64f to heroTint.copy(alpha = 0.84f),
                                    0.88f to heroBottomBg.copy(alpha = 0.95f),
                                    1.0f to heroBottomBg,
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = artist.name,
                            fontFamily = typo.headlineFontFamily,
                            color = Color.White,
                            fontSize = typo.fontSizeHeadlineXl,
                            lineHeight = typo.fontLineHeightHeadlineXl,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (artist.listeners != null && artist.listeners > 0L) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                YaIcon(
                                    icon = YaIconId.Users,
                                    size = 15.dp,
                                    tint = Color.White.copy(alpha = 0.86f),
                                )
                                Text(
                                    text = Fmt.listenersWord(artist.listeners),
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = typo.fontSizeLabelM,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        val mobileDownloadAction = when {
                            isArtistPreparing -> MobileHeroAction(
                                icon = YaIconId.DownloadSmall,
                                label = strings.offlineDownloading,
                                progress = 0f,
                                isStopAction = true,
                                onClick = { store.cancelArtistDownload(artist.id) },
                            )
                            isArtistDownloading -> MobileHeroAction(
                                icon = YaIconId.DownloadSmall,
                                label = "${(artistDownloadProgress * 100).toInt()}%",
                                progress = artistDownloadProgress,
                                isStopAction = true,
                                onClick = { store.cancelArtistDownload(artist.id) },
                            )
                            isArtistDownloaded -> MobileHeroAction(
                                icon = YaIconId.DownloadSmall,
                                label = strings.offlineDownloaded,
                                active = true,
                                activeTint = colors.messageColorSuccessfulTextEnabled,
                                onClick = { store.downloadArtist(artist) },
                            )
                            else -> MobileHeroAction(
                                icon = YaIconId.DownloadSmall,
                                label = strings.download,
                                onClick = { store.downloadArtist(artist) },
                            )
                        }
                        MobileHeroActionBar(
                            onDarkHero = true,
                            actions = listOf(
                                MobileHeroAction(
                                    icon = if (isArtistLiked) YaIconId.Liked else YaIconId.Like,
                                    label = strings.like,
                                    active = isArtistLiked,
                                    activeTint = Color(0xFFFF3B30),
                                    onClick = { store.toggleLikeArtist(artist.id, artist.name) },
                                ),
                                mobileDownloadAction,
                                MobileHeroAction(
                                    icon = YaIconId.Vibe,
                                    label = strings.navWaveShort,
                                    onClick = {
                                        store.playWave(
                                            seedOverride = listOf("artist:${artist.id}"),
                                            titleOverride = artist.name,
                                            headerOverride = strings.myWaveByArtist,
                                        )
                                        store.navigate(AppRoute.Wave)
                                    },
                                ),
                                MobileHeroAction(
                                    icon = YaIconId.Trailer,
                                    label = strings.trailer,
                                    onClick = {
                                        store.openMobileTrailer(
                                            path = "artists/${artist.id}",
                                            headerTitle = strings.trailerArtist,
                                            entityTitle = artist.name,
                                            coverUrl = artist.cover,
                                            fullTracks = visiblePopular,
                                            fullSourceTitle = artist.name,
                                            fullSourceHeader = strings.artist,
                                        )
                                    },
                                ),
                                MobileHeroAction(
                                    icon = YaIconId.Play,
                                    label = strings.listen,
                                    primary = true,
                                    enabled = visiblePopular.isNotEmpty(),
                                    onClick = { store.playArtist(artist.id, artist.name) },
                                ),
                            ),
                        )
                    }
                }
            } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(
                    url = artist.cover,
                    size = 204.dp,
                    round = true,
                    requestPx = 400,
                    modifier = if (!artist.cover.isNullOrBlank()) {
                        Modifier
                            .clip(CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                store.openImageViewer(artistPhotos, initialIndex = 0, title = artist.name, round = true)
                            }
                    } else {
                        Modifier
                    },
                )
                Spacer(Modifier.width(24.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.artist,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelM,
                        lineHeight = typo.fontLineHeightLabelM,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = artist.name,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineXxl,
                        lineHeight = typo.fontLineHeightHeadlineXxl,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (artist.listeners != null && artist.listeners > 0L) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            YaIcon(
                                icon = YaIconId.Users,
                                size = 16.dp,
                                tint = colors.controlsColorPrimaryTextEnabledVariant,
                            )
                            Text(
                                text = Fmt.listenersWord(artist.listeners),
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeLabelM,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        YaPillButton(
                            text = strings.listen,
                            icon = YaIconId.PlaySmall,
                            primary = true,
                            enabled = visiblePopular.isNotEmpty(),
                            onClick = { store.playArtist(artist.id, artist.name) },
                        )
                        YaPillButton(
                            text = strings.trailer,
                            icon = YaIconId.TrailerSmall,
                            primary = false,
                            onClick = { store.playTrailer("artists/${artist.id}", artist.name) },
                        )
                        YaCircleButton(
                            icon = if (isArtistLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                            onClick = { store.toggleLikeArtist(artist.id, artist.name) },
                            contentDescription = if (isArtistLiked) strings.removeFromCollection else strings.like,
                        )
                        YaCircleButton(
                            icon = if (isArtistPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                            onClick = { store.togglePin(artistTarget) },
                            contentDescription = if (isArtistPinned) strings.unpin else strings.pin,
                        )
                        Box {
                            YaCircleButton(
                                icon = YaIconId.MoreSmall,
                                onClick = { artistMenuOpen = !artistMenuOpen },
                                contentDescription = strings.more,
                            )
                            YaDropdownPopover(
                                expanded = artistMenuOpen,
                                onDismissRequest = { artistMenuOpen = false },
                                preferAbove = false,
                                horizontalAlignment = Alignment.Start,
                                minWidth = 240.dp,
                            ) {
                                YaDropdownMenuItem(
                                    text = strings.myWaveByArtist,
                                    icon = YaIconId.Vibe,
                                    onClick = {
                                        artistMenuOpen = false
                                        store.playWave(
                                            seedOverride = listOf("artist:${artist.id}"),
                                            titleOverride = artist.name,
                                            headerOverride = strings.myWaveByArtist,
                                        )
                                        store.navigate(AppRoute.Wave)
                                    },
                                )
                                YaDropdownMenuItem(
                                    text = strings.dislike,
                                    icon = if (isArtistDisliked) YaIconId.Disliked else YaIconId.Dislike,
                                    onClick = {
                                        artistMenuOpen = false
                                        store.toggleDislikeArtist(artist.id, artist.name)
                                    },
                                )
                                YaDropdownMenuItem(
                                    text = strings.share,
                                    icon = YaIconId.Share,
                                    onClick = {
                                        artistMenuOpen = false
                                        com.yawave.app.ui.shell.shareOrCopyLink(
                                            url = ApiLinks.artistLink(artist.id),
                                            title = artist.name,
                                            useSystemShare = com.yawave.app.getPlatform().isMobile,
                                            platformShare = platformShare,
                                            copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                                            showCopiedToast = { store.showToast(strings.linkCopied) },
                                        )
                                    },
                                )
                                if (isArtistDownloading) {
                                    YaDropdownMenuItem(
                                        text = strings.offlineStopDownload,
                                        icon = YaIconId.CloseSmall,
                                        onClick = {
                                            artistMenuOpen = false
                                            store.cancelArtistDownload(artist.id)
                                        },
                                    )
                                } else if (isArtistDownloaded || savedArtistMeta != null) {
                                    YaDropdownMenuItem(
                                        text = strings.removeArtistFromDownloads,
                                        icon = YaIconId.BucketSmall,
                                        onClick = {
                                            artistMenuOpen = false
                                            store.removeDownloadedArtist(artist.id)
                                        },
                                    )
                                } else {
                                    YaDropdownMenuItem(
                                        text = strings.downloadArtist,
                                        icon = YaIconId.DownloadSmall,
                                        onClick = {
                                            artistMenuOpen = false
                                            store.downloadArtist(artist)
                                        },
                                    )
                                }
                            }
                        }
                        DesktopDownloadActionButton(
                            isPreparing = isArtistPreparing,
                            isDownloading = isArtistDownloading,
                            isDownloaded = isArtistDownloaded,
                            progress = artistDownloadProgress,
                            downloadContentDescription = strings.downloadArtist,
                            onDownload = { store.downloadArtist(artist) },
                            onCancel = { store.cancelArtistDownload(artist.id) },
                            progressAnimationLabel = "desktopArtistDownloadProgress",
                        )
                    }
                }
            }
            }
        }

        // 60% / 40% split: Popular tracks + New release
        if (visiblePopular.isNotEmpty() || artist.release != null) {
            item(key = "artist_popular_${artist.id}", contentType = "popular_tracks") {
                if (narrow) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (artist.release != null) {
                            val rel = artist.release
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                BlockHeader(title = strings.newRelease)
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { store.openTarget(rel.target, rel.title) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CoverImage(
                                        url = rel.covers.firstOrNull(),
                                        size = 72.dp,
                                        cornerRadius = 10.dp,
                                        requestPx = 200,
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = rel.title,
                                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                                fontSize = typo.fontSizeLabelL,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (rel.explicit) {
                                                ExplicitMark(tint = colors.controlsColorPrimaryTextEnabled)
                                            }
                                        }
                                        val releaseMeta = rel.year.trim()
                                        if (releaseMeta.isNotBlank()) {
                                            Text(
                                                text = releaseMeta,
                                                color = colors.controlsColorPrimaryTextEnabled,
                                                fontSize = typo.fontSizeLabelM,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    YaIcon(
                                        icon = YaIconId.ArrowRightSmall,
                                        size = 18.dp,
                                        tint = colors.controlsColorPrimaryTextEnabled,
                                    )
                                }
                            }
                            Spacer(Modifier.height(24.dp))
                        }
                        if (visiblePopular.isNotEmpty()) {
                            BlockHeader(
                                title = strings.popularTracks,
                                onMoreClick = { store.openTarget("artist-tracks:${artist.id}", artist.name) },
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            MobileTrackColumnsGrid(
                                tracks = visiblePopular,
                                rowsPerColumn = 3,
                                maxColumns = 4,
                            ) { idx, track ->
                                TrackRow(
                                    track = track,
                                    isCurrent = state.player.currentTrack?.id == track.id,
                                    isPlaying = state.player.isPlaying,
                                    isLiked = track.id in state.likedTrackIds,
                                    compact = true,
                                    showBestMark = true,
                                    onPlay = {
                                        store.playOrTogglePreviewQueueTrack(
                                            previewTracks = visiblePopular,
                                            startIndex = idx,
                                            sourceTitle = artist.name,
                                            sourceHeader = strings.artist,
                                            sourceTarget = "artist-tracks:${artist.id}",
                                        )
                                    },
                                    onLike = { store.toggleLike(track) },
                                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                )
                            }
                        }
                        if (artist.familiarTracks > 0L || artist.familiarAlbums > 0L) {
                            Spacer(Modifier.height(24.dp))
                            val familiarParts = buildList {
                                if (artist.familiarTracks > 0L) add(Fmt.tracksWord(artist.familiarTracks))
                                if (artist.familiarAlbums > 0L) add(Fmt.albumsWord(artist.familiarAlbums))
                            }
                            val openFamiliar: () -> Unit = {
                                store.navigate(AppRoute.ArtistFamiliar(artist.id, artist.name))
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(onClick = openFamiliar)
                                    .padding(vertical = 4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(Color(0xFFFF7A7A), Color(0xFFD94A5A)),
                                            ),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    YaIcon(
                                        icon = YaIconId.Liked,
                                        size = 24.dp,
                                        tint = Color.White,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = strings.familiarToYou,
                                            fontFamily = typo.headlineFontFamily,
                                            color = colors.controlsColorPrimaryTextEnabledVariant,
                                            fontSize = typo.fontSizeHeadlineM,
                                            lineHeight = typo.fontLineHeightHeadlineM,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        YaIcon(
                                            icon = YaIconId.ArrowRightSmall,
                                            size = 18.dp,
                                            tint = colors.controlsColorPrimaryTextEnabled,
                                        )
                                    }
                                    if (familiarParts.isNotEmpty()) {
                                        Spacer(Modifier.height(2.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            familiarParts.forEach { part ->
                                                Text(
                                                    text = part,
                                                    color = colors.controlsColorPrimaryTextEnabled,
                                                    fontSize = typo.fontSizeLabelM,
                                                    lineHeight = typo.fontLineHeightLabelM,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (artist.release == null) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        BlockHeader(
                            title = strings.popularTracks,
                            onMoreClick = { store.openTarget("artist-tracks:${artist.id}", artist.name) },
                        )
                        Spacer(Modifier.height(12.dp))
                        visiblePopular.take(5).forEachIndexed { idx, track ->
                            TrackRow(
                                track = track,
                                isCurrent = state.player.currentTrack?.id == track.id,
                                isPlaying = state.player.isPlaying,
                                isLiked = track.id in state.likedTrackIds,
                                compact = false,
                                showBestMark = true,
                                onPlay = {
                                    store.playOrTogglePreviewQueueTrack(
                                        previewTracks = visiblePopular,
                                        startIndex = idx,
                                        sourceTitle = artist.name,
                                        sourceHeader = strings.artist,
                                        sourceTarget = "artist-tracks:${artist.id}",
                                    )
                                },
                                onLike = { store.toggleLike(track) },
                                onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(0.6f)) {
                            if (visiblePopular.isNotEmpty()) {
                                BlockHeader(
                                    title = strings.popularTracks,
                                    onMoreClick = { store.openTarget("artist-tracks:${artist.id}", artist.name) },
                                )
                                Spacer(Modifier.height(12.dp))
                                visiblePopular.take(5).forEachIndexed { idx, track ->
                                    TrackRow(
                                        track = track,
                                        isCurrent = state.player.currentTrack?.id == track.id,
                                        isPlaying = state.player.isPlaying,
                                        isLiked = track.id in state.likedTrackIds,
                                        showBestMark = true,
                                        onPlay = {
                                            store.playOrTogglePreviewQueueTrack(
                                                previewTracks = visiblePopular,
                                                startIndex = idx,
                                                sourceTitle = artist.name,
                                                sourceHeader = strings.artist,
                                                sourceTarget = "artist-tracks:${artist.id}",
                                            )
                                        },
                                        onLike = { store.toggleLike(track) },
                                        onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(0.4f)) {
                            BlockHeader(title = strings.newRelease)
                            Spacer(Modifier.height(12.dp))
                            val rel = artist.release
                            val relAlbum = albumFromTargetOrNull(
                                target = rel.target,
                                title = rel.title,
                                artists = rel.subtitle.ifEmpty { artist.name },
                                covers = rel.covers,
                                explicit = rel.explicit,
                            )
                            CardTile(
                                title = rel.title,
                                subtitle = rel.subtitle,
                                sub2 = rel.year,
                                covers = rel.covers,
                                explicit = rel.explicit,
                                isPinned = relAlbum != null && state.isTargetPinned(rel.target),
                                isLiked = relAlbum != null && relAlbum.id in state.likedAlbumIds,
                                cardWidth = 220.dp,
                                onClick = { store.openTarget(rel.target, rel.title) },
                                onPlay = relAlbum?.let { { store.playTarget(rel.target, rel.title) } },
                                onPin = relAlbum?.let { { store.togglePin(rel.target) } },
                                onLike = relAlbum?.let { { store.toggleLikeAlbum(it) } },
                            )
                        }
                    }
                }
            }
        }

        if (artist.studio.isNotEmpty()) {
            item(key = "artist_studio_${artist.id}", contentType = "shelf") {
                Shelf(
                    title = strings.albums,
                    items = artist.studio,
                    onMoreClick = { store.openGrid(strings.artistAlbumsTitle(artist.name), artist.studio) },
                ) { _, card ->
                    ArtistAlbumCardTile(
                        card = card,
                        artistName = artist.name,
                        state = state,
                        store = store,
                    )
                }
            }
        }

        if (artist.albums.isNotEmpty()) {
            item(key = "artist_albums_${artist.id}", contentType = "shelf") {
                Shelf(
                    title = strings.popularReleases,
                    items = artist.albums,
                    onMoreClick = { store.openGrid(strings.artistReleasesTitle(artist.name), artist.albums) },
                ) { _, card ->
                    ArtistAlbumCardTile(
                        card = card,
                        artistName = artist.name,
                        state = state,
                        store = store,
                    )
                }
            }
        }

        if (artist.compilations.isNotEmpty()) {
            item(key = "artist_compilations_${artist.id}", contentType = "shelf") {
                Shelf(title = strings.compilations, items = artist.compilations) { _, card ->
                    ArtistAlbumCardTile(
                        card = card,
                        artistName = artist.name,
                        state = state,
                        store = store,
                        showExplicit = false,
                    )
                }
            }
        }

        if (artist.playlists.isNotEmpty()) {
            item(key = "artist_playlists_${artist.id}", contentType = "shelf") {
                Shelf(title = strings.playlists, items = artist.playlists) { _, card ->
                    val isPinned = state.isTargetPinned(card.target)
                    CardTile(
                        title = card.title,
                        subtitle = card.subtitle,
                        covers = card.covers,
                        isPinned = isPinned,
                        onClick = { store.openTarget(card.target, card.title) },
                        onPlay = { store.playTarget(card.target, card.title) },
                        onWave = { store.startPlaylistWave(card.target, card.title) },
                        onPin = { store.togglePin(card.target) },
                        moreMenuContent = { dismiss ->
                            PlaylistCardMenuItems(
                                target = card.target,
                                isPinned = isPinned,
                                onPlay = { store.playTarget(card.target, card.title) },
                                onWave = { store.startPlaylistWave(card.target, card.title) },
                                onTogglePin = { store.togglePin(card.target) },
                                onOpen = { store.openTarget(card.target, card.title) },
                                onDismiss = dismiss,
                            )
                        },
                    )
                }
            }
        }

        if (visibleSimilar.isNotEmpty()) {
            item(key = "artist_similar_${artist.id}", contentType = "shelf") {
                Shelf(title = strings.similarArtists, items = visibleSimilar) { _, card ->
                    ObserveSloplessArtist(extractSloplessArtistId(card.target))
                    CardTile(
                        title = card.title,
                        covers = card.covers,
                        round = true,
                        onClick = { store.openTarget(card.target, card.title) },
                        onPlay = if (card.target.startsWith("artist:")) {
                            { store.playArtist(card.target.removePrefix("artist:"), card.title) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
        }

        if (!narrow) {
            val baseBg = colors.backgroundColorPrimaryEnabledContent
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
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
                    }
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NavArrows(
                    canBack = state.canBack,
                    onBack = store::back,
                )
                AnimatedVisibility(
                    visible = scrolledPastHeader && artist != null,
                    enter = fadeIn(tween(180, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(150, easing = FastOutSlowInEasing)),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = artist?.name.orEmpty(),
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineM,
                        lineHeight = typo.fontLineHeightHeadlineM,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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
private fun ArtistAlbumCardTile(
    card: Card,
    artistName: String,
    state: AppUiState,
    store: AppStore,
    showExplicit: Boolean = true,
) {
    val album = albumFromTargetOrNull(
        target = card.target,
        title = card.title,
        artists = card.subtitle.ifEmpty { artistName },
        covers = card.covers,
        explicit = card.explicit,
    )
    CardTile(
        title = card.title,
        subtitle = card.year.ifEmpty { card.subtitle },
        covers = card.covers,
        explicit = showExplicit && card.explicit,
        isPinned = album != null && state.isTargetPinned(card.target),
        isLiked = album != null && album.id in state.likedAlbumIds,
        onClick = { store.openTarget(card.target, card.title) },
        onPlay = album?.let { { store.playTarget(card.target, card.title) } },
        onPin = album?.let { { store.togglePin(card.target) } },
        onLike = album?.let { { store.toggleLikeAlbum(it) } },
    )
}
