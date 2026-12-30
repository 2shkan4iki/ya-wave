package com.yawave.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.picWide
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.BlockHeader
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.MobileTrackColumnsGrid
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.isTrackHiddenBySlopless
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
internal fun SpecialBannerBlock(
    def: BlockDef,
    block: LBlock,
    store: AppStore,
    narrow: Boolean,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val b = block.banner ?: return
    val bannerTarget = resolveBannerTarget(block)
    val bannerBg = if (YaWaveTheme.isNewYearTheme) Color(0xFF0A1B2E) else Color(0xFF0A0A0A)
    val titleColor = Color.White
    val buttonInteraction = remember { MutableInteractionSource() }
    val buttonHovered by buttonInteraction.collectIsHoveredAsState()
    val buttonBgState = animateColorAsState(
        targetValue = if (buttonHovered) {
            colors.controlsColorPrimaryDefaultHovered
        } else {
            colors.controlsColorPrimaryDefaultEnabled
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "bannerBtnBg",
    )
    val buttonFg = colors.controlsColorPrimaryOnDefaultEnabled

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .defaultMinSize(minHeight = if (narrow) 140.dp else 176.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bannerBg)
            .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(20.dp))
            .then(if (!bannerTarget.isNullOrBlank()) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(enabled = !bannerTarget.isNullOrBlank()) {
                if (!bannerTarget.isNullOrBlank()) {
                    store.openTarget(bannerTarget, b.title.ifEmpty { def.title })
                }
            }
            .padding(horizontal = if (narrow) 18.dp else 28.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = b.title.ifEmpty { def.title },
                fontFamily = typo.headlineFontFamily,
                color = titleColor,
                fontSize = if (narrow) typo.fontSizeHeadlineS else typo.fontSizeHeadlineL,
                lineHeight = if (narrow) typo.fontLineHeightHeadlineS else typo.fontLineHeightHeadlineL,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (b.subtitle.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = b.subtitle,
                    color = titleColor.copy(alpha = 0.85f),
                    fontSize = typo.fontSizeLabelM,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (b.button.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .drawBehind { drawRect(buttonBgState.value) }
                        .hoverable(buttonInteraction, enabled = !bannerTarget.isNullOrBlank())
                        .then(if (!bannerTarget.isNullOrBlank()) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                        .clickable(
                            enabled = !bannerTarget.isNullOrBlank(),
                            interactionSource = buttonInteraction,
                            indication = null,
                        ) {
                            if (!bannerTarget.isNullOrBlank()) {
                                store.openTarget(bannerTarget, b.title.ifEmpty { def.title })
                            }
                        }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = b.button,
                        color = buttonFg,
                        fontSize = typo.fontSizeLabelM,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
        if (!b.image.isNullOrBlank()) {
            Spacer(Modifier.width(16.dp))
            CoverImage(
                url = picWide(b.image),
                modifier = Modifier
                    .width(if (narrow) 110.dp else 200.dp)
                    .height(if (narrow) 100.dp else 140.dp),
                cornerRadius = 12.dp,
                requestPx = 600,
                transparentBackground = true,
            )
        }
    }
}

@Composable
internal fun TracksLandingBlock(
    def: BlockDef,
    block: LBlock,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
) {
    var pageIndex by remember(def.id) { mutableStateOf(0) }
    val hideSlopless = LocalSloplessHideFromLists.current
    val sloplessTrackIds = LocalSloplessAiTrackIds.current
    val sloplessArtistIds = LocalSloplessAiArtistIds.current
    val visibleIndexed = remember(block.tracks, hideSlopless, sloplessTrackIds, sloplessArtistIds) {
        if (!hideSlopless || (sloplessTrackIds.isEmpty() && sloplessArtistIds.isEmpty())) {
            block.tracks.mapIndexed { idx, track -> idx to track }
        } else {
            block.tracks.mapIndexedNotNull { origIdx, track ->
                if (isTrackHiddenBySlopless(track, hideSlopless, sloplessTrackIds, sloplessArtistIds)) {
                    null
                } else {
                    origIdx to track
                }
            }
        }
    }
    val visibleTracks = remember(visibleIndexed) { visibleIndexed.map { it.second } }
    if (visibleTracks.isEmpty()) return
    val pageSize = 8
    val totalPages = ((visibleTracks.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val safePage = pageIndex.coerceIn(0, totalPages - 1)
    val startOffset = safePage * pageSize
    val pageTracks = visibleTracks.drop(startOffset).take(pageSize)
    val rawMoreTarget = def.moreTarget?.takeIf { it.isNotBlank() }
    val internalBlockTarget = block.target?.takeIf { it.isNotBlank() && !it.startsWith("url:") }
    val openTarget = when {
        !rawMoreTarget.isNullOrBlank() && !rawMoreTarget.startsWith("url:") -> rawMoreTarget
        !internalBlockTarget.isNullOrBlank() -> internalBlockTarget
        block.playlist != null -> com.yawave.app.network.ApiTarget.playlist(block.playlist.uid, block.playlist.kind)
        else -> null
    }

    if (narrow) {
        Column(modifier = Modifier.fillMaxWidth()) {
            BlockHeader(
                title = def.title,
                subtitle = def.desc,
                onMoreClick = if (!openTarget.isNullOrBlank()) {
                    { store.openTarget(openTarget, def.title) }
                } else {
                    null
                },
                leading = if (!block.cover.isNullOrBlank()) {
                    {
                        CoverImage(
                            url = block.cover,
                            size = 44.dp,
                            cornerRadius = 10.dp,
                            requestPx = 150,
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(12.dp))
            MobileTrackColumnsGrid(
                tracks = visibleTracks,
                rowsPerColumn = 4,
                maxColumns = 3,
            ) { idx, track ->
                val origIdx = visibleIndexed.getOrNull(idx)?.first ?: idx
                val chartEntry = block.chart.getOrNull(origIdx)
                TrackRow(
                    track = track,
                    isCurrent = state.player.currentTrack?.id == track.id,
                    isPlaying = state.player.isPlaying,
                    isLiked = track.id in state.likedTrackIds,
                    compact = true,
                    leadingNumber = chartEntry?.first?.takeIf { it > 0 },
                    chartProgress = chartEntry?.second?.let(::chartProgressFromTrend),
                    onPlay = { store.playOrTogglePreviewQueueTrack(visibleTracks, idx, def.title, sourceTarget = openTarget.orEmpty()) },
                    onLike = { store.toggleLike(track) },
                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                )
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        BlockHeader(
            title = def.title,
            subtitle = def.desc,
            onMoreClick = if (!openTarget.isNullOrBlank()) {
                { store.openTarget(openTarget, def.title) }
            } else {
                null
            },
            leading = if (!block.cover.isNullOrBlank()) {
                {
                    CoverImage(
                        url = block.cover,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        requestPx = 150,
                    )
                }
            } else {
                null
            },
            trailing = if (!narrow && totalPages > 1) {
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YaCircleButton(
                            icon = YaIconId.ArrowLeftSmall,
                            onClick = { pageIndex = (safePage - 1).coerceAtLeast(0) },
                            size = 32.dp,
                            iconSize = 16.dp,
                            enabled = safePage > 0,
                        )
                        YaCircleButton(
                            icon = YaIconId.ArrowRightSmall,
                            onClick = { pageIndex = (safePage + 1).coerceAtMost(totalPages - 1) },
                            size = 32.dp,
                            iconSize = 16.dp,
                            enabled = safePage < totalPages - 1,
                        )
                    }
                }
            } else {
                null
            },
        )
        Spacer(Modifier.height(12.dp))

        if (narrow || pageTracks.size <= 4) {
            pageTracks.forEachIndexed { localIdx, track ->
                val globalIdx = startOffset + localIdx
                val origIdx = visibleIndexed.getOrNull(globalIdx)?.first ?: globalIdx
                val chartEntry = block.chart.getOrNull(origIdx)
                TrackRow(
                    track = track,
                    isCurrent = state.player.currentTrack?.id == track.id,
                    isPlaying = state.player.isPlaying,
                    isLiked = track.id in state.likedTrackIds,
                    compact = narrow,
                    leadingNumber = chartEntry?.first?.takeIf { it > 0 },
                    chartProgress = chartEntry?.second?.let(::chartProgressFromTrend),
                    onPlay = { store.playOrTogglePreviewQueueTrack(visibleTracks, globalIdx, def.title, sourceTarget = openTarget.orEmpty()) },
                    onLike = { store.toggleLike(track) },
                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                )
            }
        } else {
            val left = pageTracks.take(4)
            val right = pageTracks.drop(4)
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    left.forEachIndexed { localIdx, track ->
                        val globalIdx = startOffset + localIdx
                        val origIdx = visibleIndexed.getOrNull(globalIdx)?.first ?: globalIdx
                        val chartEntry = block.chart.getOrNull(origIdx)
                        TrackRow(
                            track = track,
                            isCurrent = state.player.currentTrack?.id == track.id,
                            isPlaying = state.player.isPlaying,
                            isLiked = track.id in state.likedTrackIds,
                            leadingNumber = chartEntry?.first?.takeIf { it > 0 },
                            chartProgress = chartEntry?.second?.let(::chartProgressFromTrend),
                            onPlay = { store.playOrTogglePreviewQueueTrack(visibleTracks, globalIdx, def.title, sourceTarget = openTarget.orEmpty()) },
                            onLike = { store.toggleLike(track) },
                            onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                            onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    right.forEachIndexed { localIdx, track ->
                        val globalIdx = startOffset + 4 + localIdx
                        val origIdx = visibleIndexed.getOrNull(globalIdx)?.first ?: globalIdx
                        val chartEntry = block.chart.getOrNull(origIdx)
                        TrackRow(
                            track = track,
                            isCurrent = state.player.currentTrack?.id == track.id,
                            isPlaying = state.player.isPlaying,
                            isLiked = track.id in state.likedTrackIds,
                            leadingNumber = chartEntry?.first?.takeIf { it > 0 },
                            chartProgress = chartEntry?.second?.let(::chartProgressFromTrend),
                            onPlay = { store.playOrTogglePreviewQueueTrack(visibleTracks, globalIdx, def.title, sourceTarget = openTarget.orEmpty()) },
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

@Composable
internal fun WavePillCard(
    card: LCard,
    narrow: Boolean,
    isNeuro: Boolean = false,
    onClick: () -> Unit,
) {
    val typo = YaWaveTheme.typography
    val bgColor = resolveWavePillBackgroundColor(card, isWinter = YaWaveTheme.isNewYearTheme)
    val headerText = card.extra.ifEmpty { card.subtitle }
    val fgColor = card.fg?.toComposeColor() ?: Color.White
    val titleColor = resolveWavePillTitleColor(isNeuro = isNeuro, fgColor = fgColor)
    val coverUrl = resolveCoverUrl(card.covers.firstOrNull { it.isNotBlank() }, requestPx = 400)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverOverlayAlphaState = animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(durationMillis = if (hovered) 160 else 120, easing = FastOutSlowInEasing),
        label = "wavePillHoverAlpha",
    )
    val showHoverOverlay by remember { derivedStateOf { hoverOverlayAlphaState.value > 0.01f } }
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .width(wavePillWidth(narrow))
            .height(WAVE_PILL_HEIGHT)
            .clip(shape)
            .background(bgColor)
            .then(if (isNeuro) Modifier.border(1.dp, Color(0x1A000000), shape) else Modifier)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        if (!coverUrl.isNullOrBlank()) {
            val platformContext = LocalPlatformContext.current
            val density = LocalDensity.current
            val decodeW = with(density) { wavePillWidth(narrow).roundToPx() }.coerceIn(100, 800)
            val decodeH = with(density) { WAVE_PILL_HEIGHT.roundToPx() }.coerceIn(48, 400)
            val coverRequest = remember(platformContext, coverUrl, decodeW, decodeH) {
                ImageRequest.Builder(platformContext)
                    .data(coverUrl)
                    .size(decodeW, decodeH)
                    .precision(Precision.INEXACT)
                    .build()
            }
            AsyncImage(
                model = coverRequest,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(alpha = 0.5f),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
            )
        }
        if (showHoverOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = hoverOverlayAlphaState.value }
                    .background(Color.White.copy(alpha = 0.08f)),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (headerText.isNotEmpty()) {
                Text(
                    text = headerText,
                    color = fgColor,
                    fontSize = typo.fontSizeLabelS,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                YaIcon(
                    icon = YaIconId.PlaySmall,
                    size = 20.dp,
                    tint = titleColor,
                )
                Text(
                    text = card.title,
                    color = titleColor,
                    fontSize = 20.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun NewReleaseCard(
    card: LCard,
    narrow: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val cardWidth = newReleaseCardWidth(narrow)
    val circleSize = newReleaseCircleSize(narrow)
    val artistPhoto = card.covers.firstOrNull { it.isNotBlank() }
    val albumCover = card.covers.getOrNull(1)?.takeIf { it.isNotBlank() } ?: artistPhoto
    val barColor = (card.bg ?: card.bg2)?.toComposeColor()?.let(::darkenForWhiteText)
        ?: if (YaWaveTheme.isNewYearTheme) Color(0xFF1F3B57) else Color(0xFF4A4038)

    Box(
        modifier = Modifier
            .width(cardWidth)
            .height(circleSize + 68.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        // Large circular artist photo on top
        Box(
            modifier = Modifier
                .size(circleSize)
                .align(Alignment.TopCenter)
                .clip(CircleShape),
        ) {
            CoverImage(
                url = artistPhoto,
                size = circleSize,
                round = true,
                requestPx = 600,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    ),
            )
        }

        // Artist name outside CircleShape so wider names are never sliced by the circular mask
        if (card.subtitle.isNotEmpty()) {
            val isDark = YaWaveTheme.isDark
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = if (isDark) 92.dp else 90.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = card.subtitle,
                    color = Color.White,
                    fontSize = if (narrow) 19.sp else 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.72f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 6f,
                        ),
                    ),
                    modifier = if (isDark) {
                        Modifier
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.42f))
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                    },
                )
            }
        }

        // Colored bottom album bar overlapping the bottom edge of the circle
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(barColor)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(
                url = albumCover,
                size = 62.dp,
                cornerRadius = 10.dp,
                requestPx = 200,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.title,
                    color = Color.White,
                    fontSize = typo.fontSizeLabelL,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (card.sub2.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = card.sub2,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = typo.fontSizeLabelS,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (card.explicit) {
                Spacer(Modifier.width(6.dp))
                ExplicitMark(tint = Color.White.copy(alpha = 0.85f))
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.PlaySmall,
                    size = 18.dp,
                    tint = barColor,
                    contentDescription = strings.listen,
                )
            }
        }
    }
}

@Composable
private fun ConcertDateBadge(
    date: Triple<String, String, String>,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val (monthShort, day, weekday) = date
    Column(
        modifier = modifier
            .width(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.controlsColorPrimaryDefaultEnabled)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = monthShort,
            color = colors.controlsColorPrimaryOnDefaultEnabled.copy(alpha = 0.78f),
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = day,
            color = colors.controlsColorPrimaryOnDefaultEnabled,
            fontSize = 21.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = weekday,
            color = colors.controlsColorPrimaryOnDefaultEnabled.copy(alpha = 0.78f),
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ConcertPricePill(
    priceText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pillBgState = animateColorAsState(
        targetValue = if (hovered) colors.controlsColorPrimaryDefaultHovered else colors.controlsColorPrimaryDefaultEnabled,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "concertPricePillBg",
    )
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(100.dp))
            .drawBehind { drawRect(pillBgState.value) }
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = priceText,
            color = colors.controlsColorPrimaryOnDefaultEnabled,
            fontSize = typo.fontSizeLabelS,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun BigConcertCard(
    card: LCard,
    narrow: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val cardWidth = if (narrow) 280.dp else 364.dp
    val coverHeight = if (narrow) 168.dp else 218.dp
    val metaParts = listOf(card.subtitle, card.sub2).filter { it.isNotBlank() }

    Column(
        modifier = Modifier
            .width(cardWidth)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .width(cardWidth)
                .height(coverHeight)
                .clip(RoundedCornerShape(14.dp)),
        ) {
            CoverImage(
                url = card.covers.firstOrNull { it.isNotBlank() },
                cornerRadius = 14.dp,
                requestPx = 600,
                modifier = Modifier.fillMaxSize(),
            )
            card.date?.let { date ->
                ConcertDateBadge(
                    date = date,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = card.title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = typo.fontSizeLabelM,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (metaParts.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                metaParts.forEachIndexed { idx, part ->
                    Text(
                        text = part,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelS,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (idx == 0) Modifier.weight(1f, fill = false) else Modifier,
                    )
                }
            }
        }
        if (card.extra.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            ConcertPricePill(priceText = card.extra, onClick = onClick)
        }
    }
}

@Composable
internal fun ConcertsGridBlock(
    title: String,
    subtitle: String,
    cards: List<LCard>,
    narrow: Boolean,
    onClick: (LCard) -> Unit,
) {
    if (cards.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        BlockHeader(
            title = title,
            subtitle = subtitle,
        )
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val spacing = 16.dp
            val minCardWidth = if (narrow) 168.dp else 248.dp
            val columns = ((maxWidth + spacing) / (minCardWidth + spacing)).toInt().coerceIn(if (narrow) 2 else 3, 5)
            val rows = cards.chunked(columns)
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                rows.forEach { rowCards ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        rowCards.forEach { c ->
                            ConcertPosterCard(
                                card = c,
                                fillWidth = true,
                                onClick = { onClick(c) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(columns - rowCards.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConcertPosterCard(
    card: LCard,
    onClick: () -> Unit,
    fillWidth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val metaParts = listOf(card.subtitle, card.sub2).filter { it.isNotBlank() }

    Column(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(220.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(220.dp))
                .height(if (fillWidth) 168.dp else 156.dp)
                .clip(RoundedCornerShape(14.dp)),
        ) {
            CoverImage(
                url = card.covers.firstOrNull { it.isNotBlank() },
                cornerRadius = 14.dp,
                requestPx = 400,
                modifier = Modifier.fillMaxSize(),
            )
            card.date?.let { date ->
                ConcertDateBadge(
                    date = date,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = card.title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = typo.fontSizeLabelM,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (metaParts.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                metaParts.forEachIndexed { idx, part ->
                    Text(
                        text = part,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelXs,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (idx == 0) Modifier.weight(1f, fill = false) else Modifier,
                    )
                }
            }
        }
        if (card.extra.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            ConcertPricePill(priceText = card.extra, onClick = onClick)
        }
    }
}

@Composable
internal fun DonationCard(
    card: LCard,
    narrow: Boolean,
    onClick: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = Modifier
            .width(if (narrow) 292.dp else 348.dp)
            .clip(RoundedCornerShape(16.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CoverImage(
            url = card.covers.firstOrNull(),
            size = if (narrow) 96.dp else 116.dp,
            round = true,
            requestPx = 300,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeLabelL,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = card.subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelS,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.controlsColorSecondaryDefaultEnabled)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "₽",
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = strings.supportArtist,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun LikesAndHistoryRow(
    block: LBlock?,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
) {
    val strings = LocalStrings.current
    val likesCard = block?.cards?.firstOrNull { it.target == "likes" }
    val historyCard = block?.cards?.firstOrNull { it.target == "history" }
    val likesCount = state.collection.data?.likesCount ?: state.likedTrackIds.size.toLong()
    val likesTitle = likesCard?.title?.ifEmpty { strings.likesTitle } ?: strings.likesTitle
    val likesSubtitle = likesCard?.subtitle?.takeIf { it.isNotEmpty() }
        ?: if (likesCount > 0) Fmt.tracksWord(likesCount) else strings.favoriteTracks
    val likesCover = likesCard?.covers?.firstOrNull { it.isNotBlank() } ?: state.resolvedLikesCover
    val likesPreviewCovers = state.collection.data?.likesPreview.orEmpty()
        .mapNotNull { it.cover?.takeIf { u -> u.isNotBlank() } }
        .distinct()
        .take(3)

    val historyTitle = historyCard?.title?.ifEmpty { strings.historyShort } ?: strings.historyShort
    val historySubtitle = historyCard?.subtitle?.takeIf { it.isNotEmpty() } ?: strings.recentlyPlayed
    val historyPreviewCovers = historyCard?.covers.orEmpty()
        .filter { it.isNotBlank() }
        .take(3)

    if (narrow) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickAccessCard(
                title = likesTitle,
                subtitle = likesSubtitle,
                isLikes = true,
                coverUrl = likesCover,
                previewCovers = likesPreviewCovers,
                onClick = { store.openTarget("likes", likesTitle) },
                modifier = Modifier.fillMaxWidth(),
            )
            QuickAccessCard(
                title = historyTitle,
                subtitle = historySubtitle,
                isLikes = false,
                previewCovers = historyPreviewCovers,
                onClick = { store.navigate(AppRoute.History) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            QuickAccessCard(
                title = likesTitle,
                subtitle = likesSubtitle,
                isLikes = true,
                coverUrl = likesCover,
                previewCovers = likesPreviewCovers,
                onClick = { store.openTarget("likes", likesTitle) },
                modifier = Modifier.weight(1f),
            )
            QuickAccessCard(
                title = historyTitle,
                subtitle = historySubtitle,
                isLikes = false,
                previewCovers = historyPreviewCovers,
                onClick = { store.navigate(AppRoute.History) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickAccessCard(
    title: String,
    subtitle: String,
    isLikes: Boolean,
    onClick: () -> Unit,
    coverUrl: String? = null,
    previewCovers: List<String> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = modifier
            .height(74.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.controlsColorSecondaryDefaultEnabled)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isLikes) {
            LikesCover(
                url = coverUrl,
                size = 52.dp,
                cornerRadius = 10.dp,
                requestPx = 200,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.controlsColorSecondaryDefaultHovered),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.History,
                    size = 24.dp,
                    tint = colors.controlsColorPrimaryTextEnabledVariant,
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    fontFamily = typo.headlineFontFamily,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeHeadlineXs,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                YaIcon(
                    icon = YaIconId.ArrowRightSmall,
                    size = 16.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelS,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (previewCovers.isNotEmpty()) {
            Spacer(Modifier.width(12.dp))
            StackedMiniCovers(covers = previewCovers)
        }
    }
}

@Composable
private fun StackedMiniCovers(
    covers: List<String>,
    modifier: Modifier = Modifier,
) {
    val shown = covers.take(3)
    Box(
        modifier = modifier.size(width = 52.dp, height = 48.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        if (shown.size >= 3) {
            CoverImage(
                url = shown[2],
                size = 34.dp,
                cornerRadius = 7.dp,
                requestPx = 100,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
        if (shown.size >= 2) {
            CoverImage(
                url = shown[1],
                size = 38.dp,
                cornerRadius = 8.dp,
                requestPx = 100,
                modifier = Modifier.align(Alignment.BottomCenter).offset(x = (-3).dp),
            )
        }
        CoverImage(
            url = shown[0],
            size = 44.dp,
            cornerRadius = 9.dp,
            requestPx = 100,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}
