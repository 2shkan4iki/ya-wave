package com.yawave.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.getPlatform
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileTopBarController
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.delay

@Composable
fun TrackRow(
    track: Track,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    isLiked: Boolean = false,
    isDisliked: Boolean = false,
    compact: Boolean = false,
    showBestMark: Boolean = false,
    leadingNumber: Int? = null,
    chartProgress: String? = null,
    onLike: (() -> Unit)? = null,
    onDislike: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
    onTitleClick: ((Track) -> Unit)? = null,
) {
    val strings = LocalStrings.current
    val sloplessObserver = LocalSloplessTrackObserver.current
    if (sloplessObserver != null) {
        LaunchedEffect(track.id, sloplessObserver) {
            sloplessObserver(track)
        }
    }
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val menuCallbacks = LocalTrackMenuCallbacks.current
    val menuDynamicState = LocalTrackMenuState.current ?: menuCallbacks?.dynamicState
    val isTouchDevice = remember { getPlatform().isMobile }
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null || isTouchDevice
    val interaction = if (isTouchDevice) null else remember { MutableInteractionSource() }
    val interactionHovered = if (interaction != null) interaction.collectIsHoveredAsState().value else false
    var pointerHovered by remember(track.id) { mutableStateOf(false) }
    val hovered = if (isTouchDevice) false else (interactionHovered || pointerHovered)
    var menuOpen by remember(track.id) { mutableStateOf(false) }
    var menuMounted by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(menuOpen) {
        if (menuOpen) {
            menuMounted = true
        } else if (menuMounted) {
            delay(240)
            menuMounted = false
        }
    }

    val rowHeight = if (compact) 64.dp else 56.dp
    val coverSize = if (compact) 52.dp else 40.dp

    val targetBg = when {
        isCurrent -> colors.controlsColorSecondaryDefaultHovered
        hovered || menuOpen -> colors.controlsColorSecondaryDefaultEnabled
        else -> Color.Transparent
    }

    val bgState = if (isTouchDevice) {
        null
    } else {
        animateColorAsState(
            targetValue = targetBg,
            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
            .clip(RoundedCornerShape(sizes.radiusSizeS))
            .drawBehind {
                val bg = bgState?.value ?: targetBg
                if (bg != Color.Transparent) drawRect(bg)
            }
            .then(
                if (!isMobile) {
                    Modifier
                        .pointerInput(track.id) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    pointerHovered = event.nextHoverState(pointerHovered)
                                }
                            }
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                },
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onPlay)
            .padding(horizontal = sizes.spacerSizeXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingNumber != null) {
            Column(
                modifier = Modifier.width(34.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = leadingNumber.toString(),
                    color = if (isCurrent) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = if (chartProgress != null) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                )

                if (!chartProgress.isNullOrEmpty()) {
                    val trendIcon = when (chartProgress) {
                        "up" -> YaIconId.ChartUp
                        "down" -> YaIconId.ChartDown
                        "new" -> YaIconId.ChartNew
                        else -> YaIconId.ChartSame
                    }

                    val trendTint = when (chartProgress) {
                        "up" -> colors.messageColorSuccessfulTextEnabled
                        "down" -> colors.messageColorErrorTextEnabled
                        "new" -> colors.controlsColorPrimaryDefaultEnabled
                        else -> colors.controlsColorPrimaryTextEnabled
                    }

                    YaIcon(icon = trendIcon, size = 10.dp, tint = trendTint)
                }
            }

            Spacer(Modifier.width(4.dp))
        }

        Box(modifier = Modifier.size(coverSize), contentAlignment = Alignment.Center) {
            CoverImage(
                url = track.cover,
                size = coverSize,
                cornerRadius = sizes.radiusSizeXs,
                requestPx = 100,
            )

            val overlayAlphaState = if (isTouchDevice) {
                null
            } else {
                animateFloatAsState(
                    targetValue = if (hovered || isCurrent) 1f else 0f,
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                    label = "trackRowOverlayAlpha",
                )
            }
            val showOverlay = if (overlayAlphaState != null) {
                remember(overlayAlphaState) { derivedStateOf { overlayAlphaState.value > 0.01f } }.value
            } else {
                isCurrent
            }

            if (showOverlay) {
                Box(
                    modifier = Modifier
                        .size(coverSize)
                        .then(
                            if (overlayAlphaState != null) {
                                Modifier.graphicsLayer { alpha = overlayAlphaState.value }
                            } else {
                                Modifier
                            },
                        )
                        .clip(RoundedCornerShape(sizes.radiusSizeXs))
                        .background(colors.backgroundColorPrimaryEnabledOverlay),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isCurrent && isPlaying && !hovered) {
                        if (LocalLightMode.current) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.controlsColorPrimaryDefaultEnabled),
                            )
                        } else {
                            val pulseTransition = rememberInfiniteTransition(label = "trackRowPlayingBubble")

                            val bubbleScaleState = pulseTransition.animateFloat(
                                initialValue = 1.0f,
                                targetValue = 1.6f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse,
                                ),
                                label = "trackRowBubbleScale",
                            )

                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .graphicsLayer {
                                        val s = bubbleScaleState.value
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .clip(CircleShape)
                                    .background(colors.controlsColorPrimaryDefaultEnabled),
                            )
                        }
                    } else {
                        AnimatedContent(
                            targetState = isCurrent && isPlaying,
                            transitionSpec = {
                                (fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.75f))
                                    .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.75f))
                            },
                            label = "trackRowPlayPause",
                        ) { playing ->
                            YaIcon(
                                icon = if (playing) YaIconId.PauseSmall else YaIconId.PlaySmall,
                                size = 18.dp,
                                tint = if (isCurrent) colors.controlsColorPrimaryDefaultEnabled else Color.White,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val versionText = track.version.takeIf { it.isNotEmpty() }
            val isAiTrack = track.id in LocalSloplessAiTrackIds.current
            val showBest = showBestMark && track.best
            val hasTrailing = track.explicit || isAiTrack || showBest
            TrackTitleVersionRow(
                spacing = 6.dp,
                title = {
                    val resolvedTitleClick = if (isMobile) null else (onTitleClick ?: menuCallbacks?.onTrackTitleClick)
                    val titleInteraction = if (resolvedTitleClick != null) remember { MutableInteractionSource() } else null
                    val titleHovered = if (titleInteraction != null) titleInteraction.collectIsHoveredAsState().value else false

                    Text(
                        text = track.title,
                        color = if (isCurrent) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeLabelM,
                        lineHeight = typo.fontLineHeightLabelM,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (resolvedTitleClick != null && titleHovered) TextDecoration.Underline else TextDecoration.None,
                        modifier = if (resolvedTitleClick != null && titleInteraction != null) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = titleInteraction, indication = null) {
                                    resolvedTitleClick(track)
                                }
                        } else {
                            Modifier
                        },
                    )
                },
                version = versionText?.let { text ->
                    {
                        Text(
                            text = text,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelM,
                            lineHeight = typo.fontLineHeightLabelM,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                trailing = if (hasTrailing) {
                    {
                        if (track.explicit) {
                            ExplicitMark()
                        }
                        if (isAiTrack) {
                            AiBadge()
                        }
                        if (showBest) {
                            BestMark()
                        }
                    }
                } else {
                    null
                },
            )

            if (track.artists.isNotEmpty()) {
                val artistAction = remember(track.id, track.artistList) { resolveTrackArtistClick(track) }
                val artistClickable = !isMobile && onArtistClick != null && artistAction != ArtistClickAction.None
                var artistPickerOpen by remember(track.id) { mutableStateOf(false) }
                Box {
                    Text(
                        text = track.artists,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelM,
                        lineHeight = typo.fontLineHeightLabelM,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (artistClickable) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    when (artistAction) {
                                        is ArtistClickAction.OpenDirect -> onArtistClick(artistAction.artistId)
                                        is ArtistClickAction.ShowPicker -> artistPickerOpen = true
                                        ArtistClickAction.None -> Unit
                                    }
                                }
                        } else {
                            Modifier
                        },
                    )
                    if (artistClickable && artistAction is ArtistClickAction.ShowPicker) {
                        ArtistPickerMenu(
                            artists = artistAction.artists,
                            expanded = artistPickerOpen,
                            onDismiss = { artistPickerOpen = false },
                            onSelectArtist = onArtistClick,
                        )
                    }
                }
            }
        }

        val isTrackDownloading by remember(track.id, menuDynamicState, menuCallbacks) {
            derivedStateOf {
                if (menuDynamicState != null) {
                    track.id in menuDynamicState.value.downloadingTrackIds
                } else {
                    track.id in (menuCallbacks?.downloadingTrackIds ?: emptySet())
                }
            }
        }
        val isTrackDownloaded by remember(track.id, menuDynamicState, menuCallbacks) {
            derivedStateOf {
                if (menuDynamicState != null) {
                    track.id in menuDynamicState.value.downloadedTrackIds
                } else {
                    track.id in (menuCallbacks?.downloadedTrackIds ?: emptySet())
                }
            }
        }

        if (isTrackDownloading) {
            Box(
                modifier = Modifier.size(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                YaSpinner(
                    size = 15.dp,
                    strokeWidth = 1.8.dp,
                    color = colors.controlsColorPrimaryDefaultEnabled,
                )
            }
        } else if (isTrackDownloaded) {
            Box(
                modifier = Modifier.size(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.DownloadSmall,
                    size = 14.dp,
                    tint = colors.controlsColorPrimaryDefaultEnabled,
                    contentDescription = strings.offlineDownloaded,
                    modifier = Modifier.offset(y = (-0.5).dp),
                )
            }
        }

        if (onLike != null) {
            YaIconButton(
                icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                onClick = onLike,
                size = 32.dp,
                iconSize = 20.dp,
                tint = colors.controlsColorPrimaryTextEnabled,
                hoverTint = colors.controlsColorPrimaryTextEnabledVariant,
                contentDescription = strings.like,
            )
        }

        if (onDislike != null && !compact) {
            val dislikeAlphaState = if (isTouchDevice) {
                null
            } else {
                animateFloatAsState(
                    targetValue = if (hovered || isDisliked) 1f else 0f,
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                    label = "trackRowDislikeAlpha",
                )
            }
            val showDislike = if (dislikeAlphaState != null) {
                remember(dislikeAlphaState) { derivedStateOf { dislikeAlphaState.value > 0.01f } }.value
            } else {
                isDisliked
            }
            if (showDislike) {
                YaIconButton(
                    icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                    onClick = onDislike,
                    size = 32.dp,
                    iconSize = 18.dp,
                    tint = if (isDisliked) colors.messageColorErrorTextEnabled else colors.controlsColorPrimaryTextEnabled,
                    contentDescription = strings.dislike,
                    modifier = if (dislikeAlphaState != null) {
                        Modifier.graphicsLayer { alpha = dislikeAlphaState.value }
                    } else {
                        Modifier
                    },
                )
            }
        }

        if (!compact) {
            val showMore = onMore != null && (hovered || menuOpen)

            val moreAlphaState = if (isTouchDevice) {
                null
            } else {
                animateFloatAsState(
                    targetValue = if (showMore) 1f else 0f,
                    animationSpec = tween(durationMillis = 150),
                )
            }
            val showMoreBtn = if (moreAlphaState != null) {
                remember(moreAlphaState) { derivedStateOf { moreAlphaState.value > 0.01f } }.value
            } else {
                showMore
            }

            val durationAlphaState = if (isTouchDevice) {
                null
            } else {
                animateFloatAsState(
                    targetValue = if (showMore) 0f else 1f,
                    animationSpec = tween(durationMillis = 150),
                )
            }
            val showDurationText = if (durationAlphaState != null) {
                remember(durationAlphaState) { derivedStateOf { durationAlphaState.value > 0.01f } }.value
            } else {
                !showMore
            }

            if (track.durationMs > 0L || onMore != null) {
                Box(
                    modifier = Modifier.width(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (track.durationMs > 0L && showDurationText) {
                        Text(
                            text = Fmt.mmSs(track.durationMs),
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelS,
                            maxLines = 1,
                            modifier = if (durationAlphaState != null) {
                                Modifier.graphicsLayer { alpha = durationAlphaState.value }
                            } else {
                                Modifier
                            },
                        )
                    }

                    if (onMore != null && showMoreBtn) {
                        YaIconButton(
                            icon = YaIconId.MoreSmall,
                            onClick = {
                                if (menuCallbacks != null) {
                                    if (!menuOpen) menuMounted = true
                                    menuOpen = !menuOpen
                                } else {
                                    onMore()
                                }
                            },
                            size = 32.dp,
                            iconSize = 18.dp,
                            contentDescription = strings.more,
                            modifier = if (moreAlphaState != null) {
                                Modifier.graphicsLayer { alpha = moreAlphaState.value }
                            } else {
                                Modifier
                            },
                        )
                    }

                    if (onMore != null && menuCallbacks != null && menuMounted) {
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
        } else if (onMore != null) {
            Box {
                YaIconButton(
                    icon = YaIconId.MoreSmall,
                    onClick = {
                        if (menuCallbacks != null) {
                            if (!menuOpen) menuMounted = true
                            menuOpen = !menuOpen
                        } else {
                            onMore()
                        }
                    },
                    size = 32.dp,
                    iconSize = 18.dp,
                    contentDescription = strings.more,
                )

                if (menuCallbacks != null && menuMounted) {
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
}

@Composable
fun AlbumTrackRow(
    number: Int,
    track: Track,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    isLiked: Boolean = false,
    onLike: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
) {
    TrackRow(
        track = track,
        onPlay = onPlay,
        modifier = modifier,
        isCurrent = isCurrent,
        isPlaying = isPlaying,
        isLiked = isLiked,
        leadingNumber = number,
        onLike = onLike,
        onMore = onMore,
        onArtistClick = onArtistClick,
    )
}

@Composable
fun ChartRow(
    chartTrack: ChartTrack,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    isLiked: Boolean = false,
    onLike: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
) {
    TrackRow(
        track = chartTrack.track,
        onPlay = onPlay,
        modifier = modifier,
        isCurrent = isCurrent,
        isPlaying = isPlaying,
        isLiked = isLiked,
        leadingNumber = chartTrack.position,
        chartProgress = chartTrack.progress,
        onLike = onLike,
        onMore = onMore,
        onArtistClick = onArtistClick,
    )
}
