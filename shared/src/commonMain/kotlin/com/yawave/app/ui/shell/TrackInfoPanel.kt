package com.yawave.app.ui.shell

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AiBadge
import com.yawave.app.ui.components.ArtistClickAction
import com.yawave.app.ui.components.ArtistPickerMenu
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalSloplessTrackObserver
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.state.TrackInfoPanelUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun TrackInfoSidePanel(
    panel: TrackInfoPanelUiState,
    likedTrackIds: Set<String>,
    currentTrackId: String?,
    isPlaying: Boolean,
    onClose: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onToggleLike: (Track) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenFullLyrics: (Track) -> Unit,
    onPlaySimilar: (List<Track>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val track = panel.track
    val isLiked = track.id in likedTrackIds
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    var menuOpen by remember(track.id) { mutableStateOf(false) }
    var lyricsExpanded by remember(track.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(sizes.radiusSizeXl)

    val lyricsLines = remember(panel.lyrics) {
        panel.lyrics?.synced.orEmpty().map { it.text }.filter { it.isNotBlank() }
    }
    val albumId = panel.album?.id ?: panel.info?.albumId ?: track.albumId
    val albumTitle = panel.album?.title?.ifBlank { null }
        ?: panel.info?.albumTitle?.ifBlank { null }
        ?: track.albumTitle.ifBlank { null }
    val albumCover = panel.album?.cover ?: track.cover
    val firstArtistId = track.artistList.firstOrNull()?.id?.takeIf { it.isNotBlank() }

    val visibleSimilarTracks = rememberSloplessFilteredTracks(panel.similarTracks)
    val panelBgInteraction = remember { MutableInteractionSource() }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val lightMode = LocalLightMode.current
    val baseBg = colors.backgroundColorPrimaryEnabledContent
    val topBlurFadePx = with(density) { 28.dp.toPx().coerceAtLeast(1f) }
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
        label = "trackInfoBottomBlurFactor",
    )
    val headerHeight = 56.dp

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .background(baseBg)
            .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
            .clickable(interactionSource = panelBgInteraction, indication = null) {},
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeight = headerHeight + 16.dp,
                    bottomHeight = 28.dp,
                    topMaxRadius = 18.dp * topBlurFactor,
                    bottomMaxRadius = 16.dp * bottomBlurFactor,
                    enabled = !lightMode && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
                ),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = headerHeight + 8.dp,
                bottom = 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = track.title,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineL,
                            lineHeight = typo.fontLineHeightHeadlineL,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (track.explicit) {
                            ExplicitMark()
                        }
                        if (track.id in LocalSloplessAiTrackIds.current) {
                            AiBadge()
                        }
                    }

                    if (track.artists.isNotBlank()) {
                        val artistAction = remember(track.id, track.artistList) { resolveTrackArtistClick(track) }
                        var artistPickerOpen by remember(track.id) { mutableStateOf(false) }
                        val artistInteraction = remember { MutableInteractionSource() }
                        val artistHovered by artistInteraction.collectIsHoveredAsState()
                        Box {
                            Text(
                                text = track.artists,
                                color = if (artistAction != ArtistClickAction.None && artistHovered) {
                                    colors.controlsColorPrimaryTextEnabledVariant
                                } else {
                                    colors.controlsColorPrimaryTextEnabled
                                },
                                fontSize = typo.fontSizeLabelM,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (artistAction != ArtistClickAction.None) {
                                    Modifier
                                        .hoverable(artistInteraction)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = artistInteraction, indication = null) {
                                            when (artistAction) {
                                                is ArtistClickAction.OpenDirect -> onOpenArtist(artistAction.artistId)
                                                is ArtistClickAction.ShowPicker -> artistPickerOpen = true
                                                ArtistClickAction.None -> Unit
                                            }
                                        }
                                } else {
                                    Modifier
                                },
                            )
                            if (artistAction is ArtistClickAction.ShowPicker) {
                                ArtistPickerMenu(
                                    artists = artistAction.artists,
                                    expanded = artistPickerOpen,
                                    onDismiss = { artistPickerOpen = false },
                                    onSelectArtist = onOpenArtist,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(2.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val isThisTrackPlaying = track.id == currentTrackId && isPlaying
                        YaPillButton(
                            text = if (isThisTrackPlaying) strings.pause else strings.listen,
                            icon = if (isThisTrackPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                            primary = true,
                            onClick = { onPlayTrack(track) },
                        )
                        YaCircleButton(
                            icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                            onClick = { onToggleLike(track) },
                            contentDescription = if (isLiked) strings.removeFromLikes else strings.like,
                        )
                        Box {
                            YaCircleButton(
                                icon = YaIconId.MoreSmall,
                                onClick = { menuOpen = !menuOpen },
                                contentDescription = strings.more,
                            )
                            if (trackMenuCallbacks != null) {
                                TrackDropdownMenu(
                                    track = track,
                                    expanded = menuOpen,
                                    onDismiss = { menuOpen = false },
                                    callbacks = trackMenuCallbacks,
                                    preferAbove = false,
                                    horizontalAlignment = Alignment.End,
                                )
                            }
                        }
                    }
                }
            }

            if (!albumId.isNullOrBlank() && !albumTitle.isNullOrBlank()) {
                item(key = "album") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = strings.album,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineXs,
                            fontWeight = FontWeight.Bold,
                        )
                        val albumInteraction = remember { MutableInteractionSource() }
                        val albumHovered by albumInteraction.collectIsHoveredAsState()

                        val albumBg by animateColorAsState(
                            targetValue = if (albumHovered) colors.controlsColorSecondaryDefaultEnabled else Color.Transparent,
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(albumBg)
                                .hoverable(albumInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = albumInteraction, indication = null) {
                                    onOpenAlbum(ApiTarget.album(albumId), albumTitle)
                                }
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverImage(
                                url = albumCover,
                                size = 48.dp,
                                cornerRadius = 8.dp,
                                requestPx = 200,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = albumTitle,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = typo.fontSizeLabelM,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                val sub = when {
                                    panel.albumTrackCount > 0 -> Fmt.tracksWord(panel.albumTrackCount.toLong())
                                    panel.album?.year != null -> panel.album.year.toString()
                                    else -> ""
                                }
                                if (sub.isNotEmpty()) {
                                    Text(
                                        text = sub,
                                        color = colors.controlsColorPrimaryTextEnabled,
                                        fontSize = typo.fontSizeLabelS,
                                        maxLines = 1,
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
                }
            }

            if (lyricsLines.isNotEmpty()) {
                item(key = "lyrics") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = strings.lyricsTab,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineXs,
                            fontWeight = FontWeight.Bold,
                        )
                        val visibleLines = if (lyricsExpanded) lyricsLines else lyricsLines.take(4)
                        Box {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                visibleLines.forEachIndexed { idx, line ->
                                    val alpha = if (!lyricsExpanded && idx >= 2) {
                                        if (idx == 2) 0.55f else 0.32f
                                    } else {
                                        0.92f
                                    }
                                    Text(
                                        text = line,
                                        color = colors.controlsColorPrimaryTextEnabledVariant.copy(alpha = alpha),
                                        fontSize = typo.fontSizeLabelM,
                                        lineHeight = typo.fontLineHeightLabelM,
                                        fontWeight = if (!lyricsExpanded && idx < 2) FontWeight.Medium else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                        if (lyricsLines.size > 4 || currentTrackId == track.id) {
                            val readMoreInteraction = remember { MutableInteractionSource() }
                            val readMoreHovered by readMoreInteraction.collectIsHoveredAsState()
                            Text(
                                text = if (lyricsExpanded) strings.collapse else strings.readMore,
                                color = if (readMoreHovered) {
                                    colors.controlsColorPrimaryTextEnabledVariant
                                } else {
                                    colors.controlsColorPrimaryTextEnabled
                                },
                                fontSize = typo.fontSizeLabelS,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .hoverable(readMoreInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(interactionSource = readMoreInteraction, indication = null) {
                                        if (currentTrackId == track.id && !lyricsExpanded) {
                                            onOpenFullLyrics(track)
                                        } else {
                                            lyricsExpanded = !lyricsExpanded
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            if (panel.loading && panel.similarTracks.isEmpty() && lyricsLines.isEmpty() && panel.credits.isEmpty()) {
                item(key = "loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(80.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                    }
                }
            }

            if (visibleSimilarTracks.isNotEmpty()) {
                item(key = "similar_header") {
                    Text(
                        text = strings.similarTracks,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineXs,
                        fontWeight = FontWeight.Bold,
                    )
                }
                itemsIndexed(
                    items = visibleSimilarTracks.take(10),
                    key = { idx, t -> "sim_${t.id}_$idx" },
                ) { idx, sim ->
                    SimilarTrackCompactRow(
                        track = sim,
                        isCurrent = sim.id == currentTrackId,
                        isPlaying = isPlaying,
                        isLiked = sim.id in likedTrackIds,
                        onPlay = { onPlaySimilar(visibleSimilarTracks, idx) },
                        onToggleLike = { onToggleLike(sim) },
                    )
                }
            }

            val shortDesc = panel.info?.shortDescription.orEmpty()
            if (shortDesc.isNotBlank() || panel.credits.isNotEmpty()) {
                item(key = "about_details") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = strings.aboutTrack,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineXs,
                            fontWeight = FontWeight.Bold,
                        )
                        if (shortDesc.isNotBlank()) {
                            Text(
                                text = shortDesc,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelS,
                                lineHeight = typo.fontLineHeightLabelS,
                            )
                        }
                        panel.credits.forEach { (role, name) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = role,
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = typo.fontSizeLabelS,
                                    modifier = Modifier.weight(0.45f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = name,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = typo.fontSizeLabelS,
                                    modifier = Modifier.weight(0.55f),
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .drawBehind {
                    if (topBlurFactor > 0.005f) {
                        val extraBottomPx = 16.dp.toPx()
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
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = strings.track,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelS,
                fontWeight = FontWeight.Medium,
            )
            YaCircleButton(
                icon = YaIconId.CloseSmall,
                onClick = onClose,
                size = 32.dp,
                iconSize = 16.dp,
                contentDescription = strings.close,
            )
        }

        if (bottomBlurFactor > 0.005f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(24.dp)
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

@Composable
private fun SimilarTrackCompactRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLiked: Boolean,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val sloplessObserver = LocalSloplessTrackObserver.current
    LaunchedEffect(track.id, sloplessObserver) {
        sloplessObserver?.invoke(track)
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val rowBg by animateColorAsState(
        targetValue = when {
            isCurrent -> colors.controlsColorSecondaryDefaultHovered
            hovered -> colors.controlsColorSecondaryDefaultEnabled
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(rowBg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onPlay)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = track.cover,
            size = 40.dp,
            cornerRadius = 6.dp,
            requestPx = 200,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = track.title,
                    color = if (isCurrent) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    ExplicitMark()
                }
                if (track.id in LocalSloplessAiTrackIds.current) {
                    AiBadge()
                }
            }
            if (track.artists.isNotBlank()) {
                Text(
                    text = track.artists,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelXs,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        YaIconButton(
            icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
            onClick = onToggleLike,
            size = 28.dp,
            iconSize = 16.dp,
            tint = colors.controlsColorPrimaryTextEnabled,
            contentDescription = strings.like,
        )
        if (track.durationMs > 0L) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = Fmt.mmSs(track.durationMs),
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelXs,
                maxLines = 1,
            )
        }
    }
}
