package com.yawave.app.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
fun YaWavePlayerTopBar(
    sourceTitle: String,
    isQueueActive: Boolean,
    onDismiss: () -> Unit,
    onToggleQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typo = YaWaveTheme.typography
    val strings = LocalStrings.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        YaPlayerCircleButton(
            icon = YaIconId.ArrowDown,
            size = 38.dp,
            iconSize = 22.dp,
            tint = Color.White.copy(alpha = 0.85f),
            contentDescription = "Close player",
            onClick = onDismiss,
        )

        Text(
            text = sourceTitle.ifBlank { strings.nowPlaying },
            color = Color.White.copy(alpha = 0.9f),
            fontSize = typo.fontSizeLabelM,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        )

        YaPlayerCircleButton(
            icon = YaIconId.Queue,
            size = 38.dp,
            iconSize = 21.dp,
            tint = Color.White.copy(alpha = 0.88f),
            backgroundColor = if (isQueueActive) Color.White.copy(alpha = 0.22f) else Color.Transparent,
            contentDescription = "Queue",
            onClick = onToggleQueue,
        )
    }
}

@Composable
fun YaWavePlayerControls(
    state: PlayerUiState,
    callbacks: PlayerCallbacks,
    modifier: Modifier = Modifier,
    showVolumeSlider: Boolean = false,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Track header row: Title / Artist + Share & More
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = state.title,
                    fontFamily = typo.headlineFontFamily,
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.artist,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            YaPlayerCircleButton(
                icon = YaIconId.Share,
                size = 38.dp,
                iconSize = 20.dp,
                tint = Color.White.copy(alpha = 0.8f),
                contentDescription = "Share track",
                onClick = callbacks.onShareClick,
            )

            YaPlayerCircleButton(
                icon = YaIconId.More,
                size = 38.dp,
                iconSize = 20.dp,
                tint = Color.White.copy(alpha = 0.8f),
                contentDescription = "More options",
                onClick = callbacks.onMoreClick,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Seek bar with elapsed / remaining timestamps
        YaWaveSeekBar(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            onSeek = callbacks.onSeek,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Main transport row: Dislike | Prev | Play/Pause | Next | Like
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            YaPlayerCircleButton(
                icon = if (state.isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                size = 44.dp,
                iconSize = 22.dp,
                tint = if (state.isDisliked) Color.White else Color.White.copy(alpha = 0.72f),
                contentDescription = "Dislike",
                onClick = callbacks.onToggleDislike,
            )

            YaPlayerCircleButton(
                icon = YaIconId.PrevSmall,
                size = 46.dp,
                iconSize = 24.dp,
                tint = Color.White,
                contentDescription = "Previous track",
                onClick = callbacks.onPrevious,
            )

            val playInteraction = remember { MutableInteractionSource() }
            val playPressed by playInteraction.collectIsPressedAsState()
            val playScale by animateFloatAsState(
                targetValue = if (playPressed) 0.92f else 1f,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                label = "yaWavePlayButtonScale",
            )

            Box(
                modifier = Modifier
                    .size(68.dp)
                    .scale(playScale)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled, CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .semantics { contentDescription = if (state.isPlaying) "Pause" else "Play" }
                    .clickable(
                        interactionSource = playInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = callbacks.onPlayPause,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = state.isPlaying,
                    transitionSpec = {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.72f))
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.72f),
                            )
                    },
                    label = "yaWavePlayPauseIcon",
                ) { playing ->
                    YaIcon(
                        icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                        size = 30.dp,
                        tint = colors.controlsColorPrimaryOnDefaultEnabled,
                    )
                }
            }

            YaPlayerCircleButton(
                icon = YaIconId.NextSmall,
                size = 46.dp,
                iconSize = 24.dp,
                tint = Color.White,
                contentDescription = "Next track",
                onClick = callbacks.onNext,
            )

            YaPlayerCircleButton(
                icon = if (state.isFavorite) YaIconId.Liked else YaIconId.Like,
                size = 44.dp,
                iconSize = 22.dp,
                tint = if (state.isFavorite) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.85f),
                contentDescription = if (state.isFavorite) "Unlike" else "Like",
                onClick = callbacks.onToggleFavorite,
            )
        }

        if (showVolumeSlider) {
            Spacer(modifier = Modifier.height(16.dp))
            YaWaveVolumeBar(
                volume = state.volume,
                onVolumeChange = callbacks.onVolumeChange,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Bottom secondary pill buttons: Repeat | Lyrics | Shuffle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val repeatActive = state.repeatState != PlayerRepeatState.Off
            YaPlayerPillButton(
                active = repeatActive,
                contentDescription = "Repeat",
                onClick = callbacks.onCycleRepeat,
            ) {
                YaIcon(
                    icon = if (state.repeatState == PlayerRepeatState.One) {
                        YaIconId.RepeatOneSmall
                    } else {
                        YaIconId.RepeatSmall
                    },
                    size = 20.dp,
                    tint = if (repeatActive) {
                        colors.controlsColorPrimaryDefaultEnabled
                    } else {
                        Color.White.copy(alpha = 0.75f)
                    },
                )
            }

            YaPlayerPillButton(
                active = state.isLyricsActive,
                contentDescription = "Lyrics",
                onClick = callbacks.onToggleLyrics,
            ) {
                YaIcon(
                    icon = YaIconId.Lyrics,
                    size = 22.dp,
                    tint = if (state.isLyricsActive) {
                        colors.controlsColorPrimaryDefaultEnabled
                    } else {
                        Color.White.copy(alpha = 0.85f)
                    },
                )
            }

            YaPlayerPillButton(
                active = state.isShuffleActive,
                contentDescription = "Shuffle",
                onClick = callbacks.onToggleShuffle,
            ) {
                YaIcon(
                    icon = YaIconId.ShuffleSmall,
                    size = 20.dp,
                    tint = if (state.isShuffleActive) {
                        colors.controlsColorPrimaryDefaultEnabled
                    } else {
                        Color.White.copy(alpha = 0.75f)
                    },
                )
            }
        }
    }
}

@Composable
fun YaWaveSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val safeDuration = durationMs.coerceAtLeast(0L)
    val externalFraction = if (safeDuration > 0L) {
        (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(externalFraction) }
    var barWidthPx by remember { mutableIntStateOf(1) }

    val latestDuration by rememberUpdatedState(safeDuration)
    val latestOnSeek by rememberUpdatedState(onSeek)

    val displayedFraction = if (isDragging) dragFraction else externalFraction
    val displayedPositionMs = if (isDragging) {
        (displayedFraction * safeDuration).roundToLong()
    } else {
        positionMs.coerceIn(0L, safeDuration)
    }
    val remainingMs = (safeDuration - displayedPositionMs).coerceAtLeast(0L)

    val active = hovered || isDragging
    val thumbScale by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
        label = "seekThumbScale",
    )

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (latestDuration > 0L) {
                            val frac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            latestOnSeek((frac * latestDuration).roundToLong())
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (latestDuration > 0L) {
                                isDragging = true
                                dragFraction = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (isDragging && latestDuration > 0L) {
                                change.consume()
                                dragFraction = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            }
                        },
                        onDragEnd = {
                            if (isDragging) {
                                val targetMs = (dragFraction * latestDuration).roundToLong()
                                isDragging = false
                                if (latestDuration > 0L) {
                                    latestOnSeek(targetMs)
                                }
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(displayedFraction)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White),
                )
            }

            if (thumbScale > 0.01f) {
                val thumbSizePx = with(density) { 12.dp.toPx() }
                val thumbX = (displayedFraction * barWidthPx - thumbSizePx / 2f)
                    .coerceIn(0f, (barWidthPx - thumbSizePx).coerceAtLeast(0f))
                Box(
                    modifier = Modifier
                        .offset { IntOffset(thumbX.roundToInt(), 0) }
                        .size(12.dp)
                        .scale(thumbScale)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val timeStyle = TextStyle(
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                fontFeatureSettings = "tnum",
            )
            Text(
                text = formatPlayerTime(displayedPositionMs),
                color = Color.White.copy(alpha = 0.65f),
                style = timeStyle,
            )
            Text(
                text = if (safeDuration > 0L) formatPlayerTime(-remainingMs) else "0:00",
                color = Color.White.copy(alpha = 0.65f),
                style = timeStyle,
            )
        }
    }
}

@Composable
fun YaWaveVolumeBar(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clamped = volume.coerceIn(0f, 1f)
    var isDragging by remember { mutableStateOf(false) }
    var dragVolume by remember { mutableFloatStateOf(clamped) }
    var barWidthPx by remember { mutableIntStateOf(1) }
    val latestOnVolumeChange by rememberUpdatedState(onVolumeChange)

    val displayedVolume = if (isDragging) dragVolume else clamped

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        YaIcon(
            icon = YaIconId.VolumeOff,
            size = 16.dp,
            tint = Color.White.copy(alpha = 0.62f),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .height(20.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        latestOnVolumeChange((offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            val v = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            dragVolume = v
                            latestOnVolumeChange(v)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val v = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            dragVolume = v
                            latestOnVolumeChange(v)
                        },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(displayedVolume)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.88f)),
                )
            }
        }

        YaIcon(
            icon = YaIconId.Volume,
            size = 16.dp,
            tint = Color.White.copy(alpha = 0.62f),
        )
    }
}

@Composable
private fun YaPlayerCircleButton(
    icon: YaIconId,
    size: Dp,
    iconSize: Dp,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
    backgroundColor: Color = Color.Transparent,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "yaPlayerCircleScale",
    )

    Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(backgroundColor, CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = icon,
            size = iconSize,
            tint = tint,
        )
    }
}

@Composable
private fun YaPlayerPillButton(
    active: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    width: Dp = 76.dp,
    height: Dp = 42.dp,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(height / 2)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "yaPlayerPillScale",
    )

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .scale(scale)
            .clip(shape)
            .background(Color.White.copy(alpha = if (active) 0.20f else 0.10f), shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
