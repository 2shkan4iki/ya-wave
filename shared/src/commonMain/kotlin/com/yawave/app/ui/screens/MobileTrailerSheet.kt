package com.yawave.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.TRAILER_PREVIEW_LIMIT_MS
import com.yawave.app.ui.state.TrailerSheetUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val TrailerSheetBg = Color(0xFF18181A)
private val TrailerBadgeCrimson = Color(0xFFFF3347)
private val TrailerActiveDotPurple = Color(0xFF9E7BFF)
private val TrailerLikedRed = Color(0xFFFF3B30)

@Composable
fun MobileTrailerSheet(
    trailerSheet: TrailerSheetUiState,
    player: PlayerUiState,
    likedTrackIds: Set<String>,
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onTrackClick: (Int) -> Unit,
    onToggleLike: (Track) -> Unit,
    onMore: (Track) -> Unit,
    onListenFull: () -> Unit,
    positionSecFlow: kotlinx.coroutines.flow.StateFlow<Float>? = null,
    modifier: Modifier = Modifier,
    sheetModifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val sheetBg = if (YaWaveTheme.isNewYearTheme) Color(0xFF0C1B2D) else TrailerSheetBg
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissOffsetY = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    val latestOnClose by rememberUpdatedState(onClose)
    val listState = rememberLazyListState()

    LaunchedEffect(trailerSheet.open) {
        if (trailerSheet.open) {
            dismissOffsetY.snapTo(0f)
        }
    }

    val settleDismissDrag: (Float) -> Unit = { velocityY ->
        scope.launch {
            if (dismissOffsetY.value > dismissThresholdPx || velocityY > 900f) {
                dismissOffsetY.animateTo(
                    targetValue = dismissThresholdPx * 3f,
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                )
                latestOnClose()
            } else {
                dismissOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            }
        }
    }

    val sheetNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && dismissOffsetY.value > 0f) {
                    val next = (dismissOffsetY.value + available.y).coerceAtLeast(0f)
                    val consumed = next - dismissOffsetY.value
                    scope.launch { dismissOffsetY.snapTo(next) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                    if (atTop || dismissOffsetY.value > 0f) {
                        val next = (dismissOffsetY.value + available.y).coerceAtLeast(0f)
                        scope.launch { dismissOffsetY.snapTo(next) }
                        return Offset(0f, available.y)
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dismissOffsetY.value > 0f) {
                    settleDismissDrag(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dismissOffsetY.value > 0f) {
                    settleDismissDrag(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxSheetHeight = maxHeight * 0.86f
        val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

        // Dimmed backdrop (tap outside to close)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.60f))
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { latestOnClose() })
                },
        )

        Column(
            modifier = sheetModifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .offset { IntOffset(0, dismissOffsetY.value.roundToInt()) }
                .clip(sheetShape)
                .background(sheetBg)
                .nestedScroll(sheetNestedScroll)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            // Top drag handle + X close button (draggable downward to dismiss)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dismissThresholdPx) {
                        val velocityTracker = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = { velocityTracker.resetTracking() },
                            onVerticalDrag = { change, dragAmount ->
                                val cur = dismissOffsetY.value
                                if (dragAmount > 0f || cur > 0f) {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    change.consume()
                                    val next = (cur + dragAmount).coerceAtLeast(0f)
                                    scope.launch { dismissOffsetY.snapTo(next) }
                                }
                            },
                            onDragEnd = { settleDismissDrag(velocityTracker.calculateVelocity().y) },
                            onDragCancel = { settleDismissDrag(0f) },
                        )
                    }
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp, bottom = 4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.CloseSmall,
                        size = 14.dp,
                        tint = Color.White.copy(alpha = 0.85f),
                        contentDescription = strings.close,
                    )
                }
            }

            // Header row: 64.dp cover + waveform badge | title + entity | 44.dp white play/pause
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(width = 68.dp, height = 68.dp)) {
                    CoverImage(
                        url = trailerSheet.coverUrl,
                        size = 64.dp,
                        cornerRadius = 10.dp,
                        requestPx = 200,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(TrailerBadgeCrimson)
                            .border(2.dp, sheetBg, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        YaIcon(
                            icon = YaIconId.Trailer,
                            size = 14.dp,
                            tint = Color.White,
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = trailerSheet.headerTitle.ifBlank { strings.trailer },
                        color = Color.White,
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (trailerSheet.entityTitle.isNotBlank()) {
                        Text(
                            text = trailerSheet.entityTitle,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                val isTrailerPlaying = player.trailerMode && player.isPlaying
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            enabled = !trailerSheet.loading && trailerSheet.tracks.isNotEmpty(),
                            onClick = onTogglePlayPause,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (isTrailerPlaying) YaIconId.Pause else YaIconId.Play,
                        size = 20.dp,
                        tint = Color(0xFF141416),
                        contentDescription = if (isTrailerPlaying) strings.pause else strings.play,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Track list
            if (trailerSheet.loading && trailerSheet.tracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    YaSpinner(size = 28.dp, color = Color.White)
                }
            } else {
                val lightMode = LocalLightMode.current
                val trailerDensity = LocalDensity.current
                val topBlurFadePx = with(trailerDensity) { 24.dp.toPx().coerceAtLeast(1f) }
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
                    label = "trailerBottomBlurFactor",
                )

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .progressiveEdgeBlur(
                            topHeight = 24.dp,
                            bottomHeight = 24.dp,
                            topMaxRadius = 16.dp * topBlurFactor,
                            bottomMaxRadius = 16.dp * bottomBlurFactor,
                            enabled = !lightMode && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
                        )
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(
                        items = trailerSheet.tracks,
                        key = { idx, track -> "${track.id}_$idx" },
                        contentType = { _, _ -> "trailer_track_row" },
                    ) { index, track ->
                        val isActive = player.trailerMode && player.currentTrack?.id == track.id
                        val isLiked = track.id in likedTrackIds
                        val activePositionSec = if (isActive) {
                            positionSecFlow?.collectAsState()?.value ?: player.positionSec
                        } else {
                            0f
                        }
                        val progressFraction = if (isActive) {
                            ((activePositionSec * 1000f).coerceIn(0f, TRAILER_PREVIEW_LIMIT_MS.toFloat()) /
                                TRAILER_PREVIEW_LIMIT_MS.toFloat())
                        } else {
                            0f
                        }

                        TrailerTrackRow(
                            index = index,
                            track = track,
                            isActive = isActive,
                            isLiked = isLiked,
                            progressFraction = progressFraction,
                            onClick = { onTrackClick(index) },
                            onToggleLike = { onToggleLike(track) },
                            onMore = { onMore(track) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Bottom CTA pill: "Слушать полностью"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.10f))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        enabled = !trailerSheet.loading && (trailerSheet.fullTracks.isNotEmpty() || trailerSheet.tracks.isNotEmpty()),
                        onClick = onListenFull,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    YaIcon(
                        icon = YaIconId.PlaySmall,
                        size = 16.dp,
                        tint = Color.White,
                    )
                    Text(
                        text = strings.listenFull,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailerTrackRow(
    index: Int,
    track: Track,
    isActive: Boolean,
    isLiked: Boolean,
    progressFraction: Float,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    onMore: () -> Unit,
) {
    val strings = LocalStrings.current
    val activeDotColor = if (YaWaveTheme.isNewYearTheme) {
        YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled
    } else {
        TrailerActiveDotPurple
    }
    val rowShape = RoundedCornerShape(10.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(rowShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        if (isActive && progressFraction > 0f) {
            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                        .background(Color.White.copy(alpha = 0.08f)),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.width(42.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (track.best) {
                    YaIcon(
                        icon = YaIconId.Best,
                        size = 11.dp,
                        tint = Color.White.copy(alpha = 0.72f),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                if (isActive) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(activeDotColor),
                    )
                } else {
                    Text(
                        text = (track.position ?: (index + 1)).toString(),
                        color = Color.White.copy(alpha = 0.50f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = track.title,
                    color = if (isActive) Color.White else Color.White.copy(alpha = 0.92f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    ExplicitMark(tint = Color.White.copy(alpha = 0.55f))
                }
            }

            Spacer(Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onToggleLike),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                    size = 18.dp,
                    tint = if (isLiked) TrailerLikedRed else Color.White.copy(alpha = 0.55f),
                    contentDescription = if (isLiked) strings.unlike else strings.like,
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onMore),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.MoreSmall,
                    size = 18.dp,
                    tint = Color.White.copy(alpha = 0.55f),
                    contentDescription = strings.more,
                )
            }
        }
    }
}
