package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val MOBILE_SWIPE_BACK_EDGE_DP = 28f
internal const val MOBILE_SWIPE_BACK_DISTANCE_FRACTION = 0.28f
internal const val MOBILE_SWIPE_BACK_VELOCITY_DP_PER_SEC = 900f
internal const val MOBILE_SWIPE_BACK_SLOP_RATIO = 1.2f

internal fun isSwipeBackEdgeHit(downX: Float, edgeWidthPx: Float): Boolean =
    downX >= 0f && downX <= edgeWidthPx

internal fun isHorizontalRightSwipe(dx: Float, dy: Float): Boolean =
    dx > 0f && dx > abs(dy) * MOBILE_SWIPE_BACK_SLOP_RATIO

internal fun shouldTriggerSwipeBack(
    offsetPx: Float,
    containerWidthPx: Float,
    velocityXPxPerSec: Float,
    velocityThresholdPxPerSec: Float,
): Boolean {
    if (offsetPx <= 0f) return false
    val distanceThreshold = (containerWidthPx * MOBILE_SWIPE_BACK_DISTANCE_FRACTION).coerceAtLeast(1f)
    return offsetPx > distanceThreshold || velocityXPxPerSec > velocityThresholdPxPerSec
}

@Composable
fun MobileSwipeBackContainer(
    enabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    routeKey: Any = Unit,
    previousContent: (@Composable BoxScope.() -> Unit)? = null,
    underlayOverlay: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentRouteKey by rememberUpdatedState(routeKey)
    val hasPreviousContent by rememberUpdatedState(previousContent != null)

    val offsetX = remember { Animatable(0f) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var isAnimatingCompletion by remember { mutableStateOf(false) }
    var completionStartRouteKey by remember { mutableStateOf<Any?>(null) }
    var completionToken by remember { mutableIntStateOf(0) }
    val edgeWidthPx = with(density) { MOBILE_SWIPE_BACK_EDGE_DP.dp.toPx() }
    val velocityThresholdPx = with(density) { MOBILE_SWIPE_BACK_VELOCITY_DP_PER_SEC.dp.toPx() }

    val colors = YaWaveTheme.colors
    val isDark = YaWaveTheme.isDark

    LaunchedEffect(routeKey) {
        if (isAnimatingCompletion && routeKey != completionStartRouteKey) {
            offsetX.snapTo(0f)
            isAnimatingCompletion = false
            completionStartRouteKey = null
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled && !isAnimatingCompletion && offsetX.value != 0f) {
            offsetX.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
            .pointerInput(edgeWidthPx, velocityThresholdPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!currentEnabled || isAnimatingCompletion || !isSwipeBackEdgeHit(down.position.x, edgeWidthPx)) {
                        return@awaitEachGesture
                    }

                    val touchSlop = viewConfiguration.touchSlop
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var dragStarted = false
                    var currentOffset = 0f

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        val totalDx = change.position.x - down.position.x
                        val totalDy = change.position.y - down.position.y

                        if (!dragStarted) {
                            if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                                if (isHorizontalRightSwipe(totalDx, totalDy)) {
                                    dragStarted = true
                                    change.consume()
                                    currentOffset = totalDx.coerceAtLeast(0f)
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    scope.launch { offsetX.snapTo(currentOffset) }
                                } else {
                                    return@awaitEachGesture
                                }
                            }
                        } else {
                            val dx = change.positionChange().x
                            change.consume()
                            currentOffset = (currentOffset + dx).coerceAtLeast(0f)
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            scope.launch { offsetX.snapTo(currentOffset) }
                        }
                    }

                    if (dragStarted) {
                        val velocityX = velocityTracker.calculateVelocity().x
                        val trigger = shouldTriggerSwipeBack(
                            offsetPx = currentOffset,
                            containerWidthPx = containerWidthPx,
                            velocityXPxPerSec = velocityX,
                            velocityThresholdPxPerSec = velocityThresholdPx,
                        )
                        if (trigger) {
                            if (hasPreviousContent) {
                                completionStartRouteKey = currentRouteKey
                                isAnimatingCompletion = true
                                val token = ++completionToken
                                scope.launch {
                                    try {
                                        offsetX.animateTo(
                                            targetValue = containerWidthPx.coerceAtLeast(1f),
                                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                                        )
                                        currentOnBack()
                                        delay(250)
                                        if (isAnimatingCompletion && completionToken == token) {
                                            offsetX.snapTo(0f)
                                            isAnimatingCompletion = false
                                            completionStartRouteKey = null
                                        }
                                    } catch (e: CancellationException) {
                                        if (completionToken == token) {
                                            isAnimatingCompletion = false
                                            completionStartRouteKey = null
                                        }
                                        throw e
                                    }
                                }
                            } else {
                                currentOnBack()
                                scope.launch { offsetX.snapTo(0f) }
                            }
                        } else {
                            scope.launch {
                                offsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    }
                }
            },
    ) {
        // Synchronously drop the swipe offset on the exact recomposition frame where
        // routeKey switches to the destination route, preventing the *new* previousRoute
        // (e.g., Wave) from flashing full-screen for 1 frame before LaunchedEffect runs.
        val effectiveOffsetX: () -> Float = {
            if (isAnimatingCompletion && currentRouteKey != completionStartRouteKey) {
                0f
            } else {
                offsetX.value
            }
        }
        val showUnderlay by remember { derivedStateOf { effectiveOffsetX() > 0f } }
        val showFallbackIndicator by remember { derivedStateOf { effectiveOffsetX() > 2f } }

        if (showUnderlay && previousContent != null) {
            CompositionLocalProvider(LocalIsSwipeBackUnderlay provides true) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val progress = if (containerWidthPx > 0f) {
                                (effectiveOffsetX() / containerWidthPx).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            translationX = -containerWidthPx * 0.28f * (1f - progress)
                        }
                        .background(colors.backgroundColorPrimaryEnabledContent),
                ) {
                    previousContent()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind {
                                val progress = if (containerWidthPx > 0f) {
                                    (effectiveOffsetX() / containerWidthPx).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                val scrimAlpha = 0.28f * (1f - progress)
                                if (scrimAlpha > 0.001f) {
                                    drawRect(Color.Black.copy(alpha = scrimAlpha))
                                }
                            },
                    )
                }
                if (underlayOverlay != null) {
                    underlayOverlay()
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val dragX = effectiveOffsetX()
                    translationX = if (hasPreviousContent) dragX else dragX * 0.45f
                    shadowElevation = if (hasPreviousContent && dragX > 0f) 16.dp.toPx() else 0f
                }
                .background(colors.backgroundColorPrimaryEnabledContent),
            content = content,
        )

        if (previousContent == null && showFallbackIndicator) {
            val maxIndicatorOffsetPx = with(density) { 44.dp.toPx() }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .graphicsLayer {
                        val dragValue = effectiveOffsetX()
                        val threshold = (containerWidthPx * MOBILE_SWIPE_BACK_DISTANCE_FRACTION).coerceAtLeast(72f)
                        val progress = (dragValue / threshold).coerceIn(0f, 1f)
                        translationX = (dragValue * 0.25f).coerceAtMost(maxIndicatorOffsetPx)
                        val scale = 0.4f + 0.6f * progress
                        scaleX = scale
                        scaleY = scale
                        alpha = progress
                    }
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (isDark) Color.Black.copy(alpha = 0.62f) else Color.White.copy(alpha = 0.88f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.ArrowLeft,
                    size = 20.dp,
                    tint = colors.controlsColorPrimaryTextEnabledVariant,
                )
            }
        }
    }
}
