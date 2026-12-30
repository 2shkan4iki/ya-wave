package com.yawave.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Album
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

@Composable
private fun CardOverlayCircleButton(
    icon: YaIconId,
    onClick: () -> Unit,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    tint: Color = Color.White,
    contentDescription: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgState = animateColorAsState(
        targetValue = if (hovered) Color.Black.copy(alpha = 0.68f) else Color.Black.copy(alpha = 0.48f),
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "cardOverlayBtnBg",
    )
    val btnScaleState = animateFloatAsState(
        targetValue = if (hovered) 1.06f else 1f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "cardOverlayBtnScale",
    )

    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                val s = btnScaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .drawBehind { drawRect(bgState.value) }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = icon,
            size = iconSize,
            tint = tint,
            contentDescription = contentDescription,
        )
    }
}

private val NON_MUSIC_ALBUM_KINDS = setOf(
    "podcast",
    "audiobook",
    "fairy-tale",
    "lecture",
    "article",
    "show",
    "non-music",
)

internal fun isNonMusicAlbumCard(
    target: String,
    kind: String = "",
    skeletonId: String? = null,
): Boolean {
    if (!target.startsWith("album:")) return false

    val inNonMusicSkeleton = skeletonId != null && (
        skeletonId == "non_music" ||
            skeletonId.startsWith("nm-") ||
            skeletonId.startsWith("non_music")
        )

    return inNonMusicSkeleton || kind.lowercase() in NON_MUSIC_ALBUM_KINDS
}

internal fun albumFromTargetOrNull(
    target: String,
    title: String,
    artists: String = "",
    covers: List<String> = emptyList(),
    explicit: Boolean = false,
): Album? {
    if (!target.startsWith("album:")) return null
    val albumId = target.removePrefix("album:").trim()
    if (albumId.isEmpty()) return null
    return Album(
        id = albumId,
        title = title,
        artists = artists,
        cover = covers.firstOrNull { it.isNotBlank() },
        explicit = explicit,
    )
}

@Composable
fun PodcastBookCardMenuItems(
    target: String,
    isPinned: Boolean,
    isLiked: Boolean,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onTogglePin: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val trackCallbacks = LocalTrackMenuCallbacks.current

    YaDropdownMenuItem(
        text = strings.listen,
        icon = YaIconId.PlaySmall,
        onClick = {
            onDismiss()
            onPlay()
        },
    )

    YaDropdownMenuItem(
        text = if (isLiked) strings.removeFromCollection else strings.like,
        icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
        onClick = {
            onDismiss()
            onToggleLike()
        },
    )

    YaDropdownMenuItem(
        text = if (isPinned) strings.unpin else strings.pin,
        icon = if (isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
        onClick = {
            onDismiss()
            onTogglePin()
        },
    )

    if (trackCallbacks != null && target.startsWith("album:")) {
        val albumId = target.removePrefix("album:")
        if (albumId.isNotBlank()) {
            YaDropdownMenuItem(
                text = strings.copyLink,
                icon = YaIconId.Link,
                onClick = {
                    onDismiss()
                    trackCallbacks.onCopyLink("https://music.yandex.ru/album/$albumId")
                },
            )
        }
    }

    YaDropdownMenuItem(
        text = strings.open,
        icon = YaIconId.ArrowRightSmall,
        onClick = {
            onDismiss()
            onOpen()
        },
    )
}

@Composable
fun PlaylistCardMenuItems(
    target: String,
    isPinned: Boolean,
    onPlay: () -> Unit,
    onWave: () -> Unit,
    onTogglePin: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val trackCallbacks = LocalTrackMenuCallbacks.current

    YaDropdownMenuItem(
        text = strings.listen,
        icon = YaIconId.PlaySmall,
        onClick = {
            onDismiss()
            onPlay()
        },
    )

    YaDropdownMenuItem(
        text = strings.myWaveByPlaylist,
        icon = YaIconId.Vibe,
        onClick = {
            onDismiss()
            onWave()
        },
    )

    YaDropdownMenuItem(
        text = if (isPinned) strings.unpin else strings.pin,
        icon = if (isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
        onClick = {
            onDismiss()
            onTogglePin()
        },
    )

    if (trackCallbacks != null && target.startsWith("playlist:")) {
        val parts = target.removePrefix("playlist:").split(':')
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            YaDropdownMenuItem(
                text = strings.copyLink,
                icon = YaIconId.Link,
                onClick = {
                    onDismiss()
                    trackCallbacks.onCopyLink("https://music.yandex.ru/users/${parts[0]}/playlists/${parts[1]}")
                },
            )
        }
    }

    YaDropdownMenuItem(
        text = strings.openPlaylist,
        icon = YaIconId.ArrowRightSmall,
        onClick = {
            onDismiss()
            onOpen()
        },
    )
}

internal fun resolvePlaylistAuthor(
    owner: String,
    target: String,
    currentUid: String,
    accountName: String,
    accountLogin: String = "",
    playlistKind: String? = null,
): String {
    val trimmed = owner.trim()
    if (trimmed.isNotEmpty()) return trimmed
    val ownerUid = if (target.startsWith("playlist:")) {
        target.removePrefix("playlist:").substringBefore(':')
    } else {
        ""
    }
    val isOwn = target == "likes" ||
        (ownerUid.isNotEmpty() && currentUid.isNotEmpty() && ownerUid == currentUid)
    return if (isOwn) accountName.trim().ifEmpty { accountLogin.trim() } else ""
}

internal fun formatPlaylistSubtitle(
    author: String,
    tracksLabel: String,
): String {
    val cleanAuthor = author.trim()
    val nonBreakingTracks = tracksLabel.trim()
        .replace('\u2008', '\u202F')
        .replace('\u2009', '\u202F')
        .replace(' ', '\u00A0')
    return when {
        cleanAuthor.isNotEmpty() && nonBreakingTracks.isNotEmpty() -> "$cleanAuthor\u00A0· $nonBreakingTracks"
        cleanAuthor.isNotEmpty() -> cleanAuthor
        else -> nonBreakingTracks
    }
}

@Composable
fun CardTile(
    title: String,
    subtitle: String = "",
    sub2: String = "",
    likesCount: Long? = null,
    covers: List<String> = emptyList(),
    round: Boolean = false,
    explicit: Boolean = false,
    isMix: Boolean = false,
    mixAccentColor: Color? = null,
    isLikes: Boolean = false,
    isPinned: Boolean = false,
    isLiked: Boolean = false,
    centerText: Boolean = round,
    titleMaxLines: Int = 1,
    subtitleMaxLines: Int = 1,
    cardWidth: Dp = 186.dp,
    onClick: () -> Unit,
    onPlay: (() -> Unit)? = null,
    onWave: (() -> Unit)? = null,
    onPin: (() -> Unit)? = null,
    onLike: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    moreMenuContent: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val interactionHovered by interaction.collectIsHoveredAsState()
    var pointerHovered by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    val hovered = interactionHovered || pointerHovered || moreMenuOpen
    val hasCornerActions = onWave != null || onMore != null || moreMenuContent != null || (onPin != null && onLike != null)

    Column(
        modifier = modifier
            .width(cardWidth)
            .clip(RoundedCornerShape(sizes.radiusSizeM))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        pointerHovered = event.nextHoverState(pointerHovered)
                    }
                }
            }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(bottom = 4.dp),
        horizontalAlignment = if (round || centerText) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        val coverBoxHeight = if (isMix && !round) cardWidth + 6.dp else cardWidth

        Box(modifier = Modifier.size(width = cardWidth, height = coverBoxHeight), contentAlignment = Alignment.Center) {
            if (isMix && !round) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .size(width = cardWidth - 22.dp, height = 14.dp)
                        .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                        .background(mixAccentColor ?: colors.controlsColorSecondaryDefaultHovered),
                )
            }

            val tileModifier = if (isMix && !round) Modifier.align(Alignment.BottomCenter) else Modifier
            if (isLikes && !round) {
                LikesCover(
                    url = covers.firstOrNull { it.isNotBlank() },
                    size = cardWidth,
                    cornerRadius = sizes.radiusSizeM,
                    requestPx = 300,
                    modifier = tileModifier,
                )
            } else {
                PlaylistCollage(
                    covers = covers,
                    size = cardWidth,
                    round = round,
                    cornerRadius = sizes.radiusSizeM,
                    requestPx = 300,
                    modifier = tileModifier,
                )
            }

            val isArtistRoundOverlay = round && onPlay != null && onPin == null && onLike == null
            if (isArtistRoundOverlay) {
                ArtistAvatarHoverOverlay(
                    size = cardWidth,
                    onPlay = onPlay,
                    visible = hovered,
                )
            } else if (onPlay != null || onPin != null || onLike != null || hasCornerActions) {
                val overlayAlpha by animateFloatAsState(
                    targetValue = if (hovered) 1f else 0f,
                    animationSpec = tween(durationMillis = if (hovered) 160 else 120, easing = FastOutSlowInEasing),
                    label = "cardOverlayAlpha",
                )
                val overlayScale by animateFloatAsState(
                    targetValue = if (hovered) 1f else 0.94f,
                    animationSpec = tween(durationMillis = if (hovered) 160 else 120, easing = FastOutSlowInEasing),
                    label = "cardOverlayScale",
                )

                if (overlayAlpha > 0.01f) {
                    if (hasCornerActions && !round) {
                        Box(
                            modifier = Modifier
                                .size(cardWidth)
                                .graphicsLayer {
                                    alpha = overlayAlpha
                                    scaleX = overlayScale
                                    scaleY = overlayScale
                                }
                                .clip(RoundedCornerShape(sizes.radiusSizeM))
                                .background(Color.Black.copy(alpha = 0.28f))
                                .padding(10.dp),
                        ) {
                            if (onPin != null) {
                                Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                    CardOverlayCircleButton(
                                        icon = if (isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                                        onClick = onPin,
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                        contentDescription = if (isPinned) strings.unpin else strings.pin,
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.align(Alignment.BottomStart),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.Start,
                            ) {
                                if (onWave != null) {
                                    CardOverlayCircleButton(
                                        icon = YaIconId.Vibe,
                                        onClick = onWave,
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                        contentDescription = strings.myWave,
                                    )
                                }

                                if (onPlay != null) {
                                    CardOverlayCircleButton(
                                        icon = YaIconId.Play,
                                        onClick = onPlay,
                                        size = 48.dp,
                                        iconSize = 22.dp,
                                        contentDescription = strings.listen,
                                    )
                                }
                            }

                            if (onLike != null || onMore != null || moreMenuContent != null) {
                                Row(
                                    modifier = Modifier.align(Alignment.BottomEnd),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (onLike != null) {
                                        CardOverlayCircleButton(
                                            icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                                            onClick = onLike,
                                            size = 36.dp,
                                            iconSize = 18.dp,
                                            tint = Color.White.copy(alpha = 0.72f),
                                            contentDescription = if (isLiked) strings.removeFromCollection else strings.like,
                                        )
                                    }

                                    if (onMore != null || moreMenuContent != null) {
                                        Box {
                                            CardOverlayCircleButton(
                                                icon = YaIconId.MoreSmall,
                                                onClick = {
                                                    if (moreMenuContent != null) {
                                                        moreMenuOpen = !moreMenuOpen
                                                    } else {
                                                        onMore?.invoke()
                                                    }
                                                },
                                                size = 36.dp,
                                                iconSize = 18.dp,
                                                contentDescription = strings.more,
                                            )

                                            if (moreMenuContent != null) {
                                                YaDropdownPopover(
                                                    expanded = moreMenuOpen,
                                                    onDismissRequest = { moreMenuOpen = false },
                                                    preferAbove = false,
                                                    horizontalAlignment = Alignment.End,
                                                    minWidth = 220.dp,
                                                ) {
                                                    moreMenuContent { moreMenuOpen = false }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(cardWidth)
                                .graphicsLayer {
                                    alpha = overlayAlpha
                                    scaleX = overlayScale
                                    scaleY = overlayScale
                                }
                                .clip(if (round) CircleShape else RoundedCornerShape(sizes.radiusSizeM))
                                .background(colors.backgroundColorPrimaryEnabledOverlay),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (onPin != null) {
                                    YaCircleButton(
                                        icon = if (isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                                        onClick = onPin,
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                    )
                                }

                                if (onPlay != null) {
                                    YaCircleButton(
                                        icon = YaIconId.Play,
                                        onClick = onPlay,
                                        size = 48.dp,
                                        iconSize = 22.dp,
                                        primary = true,
                                    )
                                }

                                if (onLike != null) {
                                    YaCircleButton(
                                        icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                                        onClick = onLike,
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(sizes.spacerSizeXs))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeLabelM,
                lineHeight = typo.fontLineHeightLabelM,
                fontWeight = if (isMix) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (round || centerText) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.weight(1f, fill = false),
            )

            if (explicit) {
                ExplicitMark()
            }
        }
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelS,
                lineHeight = typo.fontLineHeightLabelS,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (round || centerText) TextAlign.Center else TextAlign.Start,
            )
        }
        if (sub2.isNotEmpty()) {
            Spacer(Modifier.height(1.dp))
            Text(
                text = sub2,
                color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.78f),
                fontSize = typo.fontSizeLabelXs,
                lineHeight = typo.fontLineHeightLabelXs,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (round || centerText) TextAlign.Center else TextAlign.Start,
            )
        }
        if (likesCount != null && likesCount > 0L) {
            Spacer(Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                YaIcon(
                    icon = YaIconId.LikeSmall,
                    size = 13.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                )

                Text(
                    text = Fmt.groupDigits(likesCount),
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelXs,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun ArtistAvatarHoverOverlay(
    size: Dp,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val overlayAlphaState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 160 else 120, easing = FastOutSlowInEasing),
        label = "artistOverlayAlpha",
    )
    val overlayScaleState = animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = tween(durationMillis = if (visible) 160 else 120, easing = FastOutSlowInEasing),
        label = "artistOverlayScale",
    )
    val showOverlay by remember { derivedStateOf { overlayAlphaState.value > 0.01f } }
    if (!showOverlay) return

    val strings = LocalStrings.current
    val playBtnInteraction = remember { MutableInteractionSource() }
    val playBtnHovered by playBtnInteraction.collectIsHoveredAsState()
    val playBtnAlphaState = animateFloatAsState(
        targetValue = if (playBtnHovered) 1f else 0.90f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "artistPlayAlpha",
    )
    val playBtnScaleState = animateFloatAsState(
        targetValue = if (playBtnHovered) 1.06f else 1f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "artistPlayScale",
    )
    val buttonSize = (size * 0.28f).coerceIn(40.dp, 54.dp)
    val bottomPad = (size * 0.13f).coerceIn(14.dp, 26.dp)

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                alpha = overlayAlphaState.value
                val s = overlayScaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.18f)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = bottomPad)
                .size(buttonSize)
                .graphicsLayer {
                    val s = playBtnScaleState.value
                    scaleX = s
                    scaleY = s
                    alpha = playBtnAlphaState.value
                }
                .clip(CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = playBtnInteraction,
                    indication = null,
                    onClick = onPlay,
                ),
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(
                icon = YaIconId.PlayFilled,
                size = buttonSize,
                tint = Color.White,
                contentDescription = strings.listen,
            )
        }
    }
}

@Composable
fun BlockHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onMoreClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (onMoreClick != null) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onMoreClick)
                } else {
                    Modifier
                },
            ) {
                Text(
                    text = title,
                    fontFamily = typo.headlineFontFamily,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeHeadlineM,
                    lineHeight = typo.fontLineHeightHeadlineM,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (onMoreClick != null) {
                    Spacer(Modifier.width(4.dp))
                    YaIcon(
                        icon = YaIconId.ArrowRightSmall,
                        size = 18.dp,
                        tint = colors.controlsColorPrimaryTextEnabled,
                    )
                }
            }

            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelM,
                    lineHeight = typo.fontLineHeightLabelM,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
fun <T> Shelf(
    title: String,
    items: List<T>,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onMoreClick: (() -> Unit)? = null,
    itemSpacing: Dp = 16.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp),
    key: ((Int, T) -> Any)? = null,
    contentType: (Int, T) -> Any? = { _, _ -> "shelf_item" },
    headerContent: (@Composable () -> Unit)? = null,
    itemContent: @Composable (Int, T) -> Unit,
) {
    if (items.isEmpty()) return

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val canPrev by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canNext by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val showArrows = !LocalIsMobileLayout.current && (canPrev || canNext)

    Column(modifier = modifier.fillMaxWidth()) {
        BlockHeader(
            title = title,
            subtitle = subtitle,
            onMoreClick = onMoreClick,
            modifier = Modifier.padding(horizontal = 24.dp),
            trailing = if (showArrows) {
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YaCircleButton(
                            icon = YaIconId.ArrowLeftSmall,
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem((listState.firstVisibleItemIndex - 3).coerceAtLeast(0))
                                }
                            },
                            size = 32.dp,
                            iconSize = 16.dp,
                            enabled = canPrev,
                        )

                        YaCircleButton(
                            icon = YaIconId.ArrowRightSmall,
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem((listState.firstVisibleItemIndex + 3).coerceAtMost(items.lastIndex))
                                }
                            },
                            size = 32.dp,
                            iconSize = 16.dp,
                            enabled = canNext,
                        )
                    }
                }
            } else {
                null
            },
        )

        if (headerContent != null) {
            Spacer(Modifier.height(12.dp))
            headerContent()
        }

        Spacer(Modifier.height(16.dp))
        LazyRow(
            state = listState,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            itemsIndexed(
                items = items,
                key = key,
                contentType = contentType,
            ) { index, item ->
                itemContent(index, item)
            }
        }
    }
}

@Composable
fun PillTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val tabInteraction = remember { MutableInteractionSource() }
            val hovered by tabInteraction.collectIsHoveredAsState()
            val pressed by tabInteraction.collectIsPressedAsState()

            val tabBg by animateColorAsState(
                targetValue = when {
                    selected -> colors.controlsColorPrimaryTextEnabledVariant
                    hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                },
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                label = "pillTabBg",
            )

            val tabFg by animateColorAsState(
                targetValue = if (selected) colors.backgroundColorPrimaryEnabledContent else colors.controlsColorPrimaryTextEnabledVariant,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                label = "pillTabFg",
            )

            val tabScale by animateFloatAsState(
                targetValue = if (pressed) 0.96f else 1f,
                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
                label = "pillTabScale",
            )

            Box(
                modifier = Modifier
                    .height(36.dp)
                    .scale(tabScale)
                    .clip(RoundedCornerShape(100.dp))
                    .background(tabBg)
                    .hoverable(tabInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = tabInteraction, indication = null) { onSelect(idx) }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = tabFg,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

class TextInputFocusTracker {
    private val activeTokens = mutableSetOf<Any>()
    val isFocused: Boolean get() = activeTokens.isNotEmpty()

    fun setFocused(token: Any, focused: Boolean) {
        if (focused) activeTokens.add(token) else activeTokens.remove(token)
    }
}

val LocalTextInputFocusTracker = compositionLocalOf<TextInputFocusTracker?> { null }

@Composable
fun YaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: YaIconId? = YaIconId.Search,
    height: Dp = 42.dp,
    searchGlow: Boolean = false,
    focusRequester: FocusRequester? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    inputTransformation: InputTransformation? = null,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val focusTracker = LocalTextInputFocusTracker.current
    val focusToken = remember { Any() }
    var focused by remember { mutableStateOf(false) }
    val hoverInteraction = remember { MutableInteractionSource() }
    val hovered by hoverInteraction.collectIsHoveredAsState()
    val glowActive = searchGlow && (focused || hovered || value.isNotEmpty())

    val glowAlpha by animateFloatAsState(
        targetValue = if (glowActive) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "searchGlowAlpha",
    )

    val strokeColor by animateColorAsState(
        targetValue = when {
            focused || hovered -> colors.controlsColorSecondaryOutlineHoveredStroke
            else -> colors.controlsColorSecondaryOutlineEnabledStroke
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "yaTextFieldStroke",
    )

    DisposableEffect(focusTracker, focusToken) {
        onDispose { focusTracker?.setFocused(focusToken, false) }
    }

    val shape = RoundedCornerShape(100.dp)
    val textFieldState = rememberTextFieldState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestValue by rememberUpdatedState(value)

    LaunchedEffect(value) {
        if (textFieldState.text.toString() != value) {
            textFieldState.setTextAndPlaceCursorAtEnd(value)
        }
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { currentText ->
            if (currentText != latestValue) {
                latestOnValueChange(currentText)
            }
        }
    }

    val isWinter = YaWaveTheme.isNewYearTheme
    val glowColors = if (isWinter) {
        WinterPalette.SearchGlowColors
    } else {
        listOf(
            Color(0xFF9100DF),
            Color(0xFFDA95FF),
            Color(0xFFB900B7),
            Color(0xFFF44DBB),
        )
    }

    Row(
        modifier = modifier
            .height(height)
            .drawBehind {
                if (glowAlpha > 0.01f) {
                    val glowBrush = Brush.horizontalGradient(glowColors)

                    val radius = size.height / 2f
                    val layers = listOf(
                        7.dp.toPx() to 0.06f,
                        4.5.dp.toPx() to 0.11f,
                        2.5.dp.toPx() to 0.19f,
                        1.dp.toPx() to 0.30f,
                    )

                    for ((spread, baseAlpha) in layers) {
                        val r = radius + spread
                        drawRoundRect(
                            brush = glowBrush,
                            topLeft = Offset(-spread, -spread),
                            size = Size(size.width + spread * 2f, size.height + spread * 2f),
                            cornerRadius = CornerRadius(r, r),
                            alpha = baseAlpha * glowAlpha,
                            style = Stroke(width = spread.coerceAtLeast(1.5.dp.toPx())),
                        )
                    }
                }
            }
            .clip(shape)
            .background(colors.backgroundColorPrimaryEnabledContent)
            .then(
                if (glowAlpha > 0.01f) {
                    Modifier.border(
                        width = 1.25.dp,
                        brush = Brush.horizontalGradient(
                            listOf(
                                glowColors[0].copy(alpha = 0.85f * glowAlpha),
                                glowColors[1].copy(alpha = 0.70f * glowAlpha),
                                glowColors[2].copy(alpha = 0.85f * glowAlpha),
                                glowColors[3].copy(alpha = 0.65f * glowAlpha),
                            ),
                        ),
                        shape = shape,
                    )
                } else {
                    Modifier.border(1.dp, strokeColor, shape)
                },
            )
            .hoverable(hoverInteraction)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            YaIcon(
                icon = leadingIcon,
                size = 18.dp,
                tint = colors.controlsColorPrimaryTextEnabled,
            )
            Spacer(Modifier.width(10.dp))
        }

        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelM,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            BasicTextField(
                state = textFieldState,
                lineLimits = TextFieldLineLimits.SingleLine,
                inputTransformation = inputTransformation,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = onKeyboardAction,
                textStyle = TextStyle(
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelM,
                    fontFamily = typo.bodyFontFamily,
                ),
                cursorBrush = SolidColor(colors.controlsColorPrimaryDefaultEnabled),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .onFocusChanged { focusState ->
                        focused = focusState.isFocused
                        focusTracker?.setFocused(focusToken, focusState.isFocused)
                    },
            )
        }

        if (value.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            YaIconButton(
                icon = YaIconId.CloseSmall,
                onClick = { onValueChange("") },
                size = 26.dp,
                iconSize = 14.dp,
                contentDescription = strings.clear,
            )
        }
    }
}
