package com.yawave.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun YaIconButton(
    icon: YaIconId,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    active: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    hoverTint: Color? = null,
    hoverBackground: Color? = null,
    contentDescription: String? = null,
    onHoldRepeat: (() -> Unit)? = null,
    holdDelayMs: Long = 350L,
    repeatIntervalMs: Long = 100L,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val resolvedTint = when {
        tint != null && hovered && enabled && hoverTint != null -> hoverTint
        tint != null -> tint
        !enabled -> colors.controlsColorPrimaryTextDisabled
        active -> colors.controlsColorPrimaryDefaultEnabled
        hovered -> colors.controlsColorPrimaryTextEnabledVariant
        else -> colors.controlsColorPrimaryTextEnabled
    }

    val resolvedHoverBg = hoverBackground ?: colors.controlsColorSecondaryDefaultHovered
    val animatedBg by animateColorAsState(
        targetValue = if (hovered && enabled) resolvedHoverBg else Color.Transparent,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
    )

    val animatedTint by animateColorAsState(
        targetValue = resolvedTint,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
    )

    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnHoldRepeat by rememberUpdatedState(onHoldRepeat)
    val coroutineScope = rememberCoroutineScope()

    val gestureModifier = if (onHoldRepeat != null) {
        Modifier
            .hoverable(interactionSource = interaction, enabled = enabled)
            .pointerInput(enabled, holdDelayMs, repeatIntervalMs) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var held = false

                    val holdJob = coroutineScope.launch {
                        delay(holdDelayMs)
                        held = true
                        while (true) {
                            currentOnHoldRepeat?.invoke()
                            delay(repeatIntervalMs)
                        }
                    }

                    val up = waitForUpOrCancellation()
                    holdJob.cancel()
                    if (!held && up != null) {
                        currentOnClick()
                    }
                }
            }
    } else {
        Modifier.clickable(
            enabled = enabled,
            interactionSource = interaction,
            indication = null,
            onClick = onClick,
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(animatedBg)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .then(gestureModifier),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = icon,
            size = iconSize,
            tint = animatedTint,
            contentDescription = contentDescription,
        )
    }
}

@Composable
fun YaCircleButton(
    icon: YaIconId,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    primary: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
) {
    YaCircleButton(
        onClick = onClick,
        modifier = modifier,
        size = size,
        primary = primary,
        enabled = enabled,
        containerColor = containerColor,
        contentColor = contentColor,
    ) { fg ->
        YaIcon(icon = icon, size = iconSize, tint = fg, contentDescription = contentDescription)
    }
}

@Composable
fun YaCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    primary: Boolean = false,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    iconContent: @Composable (Color) -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    val targetBg = when {
        !enabled -> colors.controlsColorSecondaryDefaultDisabled
        containerColor != null -> containerColor
        primary && hovered -> colors.controlsColorPrimaryDefaultHovered
        primary -> colors.controlsColorPrimaryDefaultEnabled
        hovered -> colors.controlsColorSecondaryDefaultHovered
        else -> colors.controlsColorSecondaryDefaultEnabled
    }

    val targetFg = when {
        !enabled -> colors.controlsColorSecondaryOnDefaultDisabled
        contentColor != null -> contentColor
        primary -> colors.controlsColorPrimaryOnDefaultEnabled
        else -> colors.controlsColorSecondaryOnDefaultEnabled
    }

    val bg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
    )

    val fg by animateColorAsState(
        targetValue = targetFg,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
    )

    val btnScale by animateFloatAsState(
        targetValue = when {
            !enabled -> 1f
            pressed -> 0.93f
            hovered -> 1.04f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
    )

    Box(
        modifier = modifier
            .size(size)
            .scale(btnScale)
            .clip(CircleShape)
            .background(bg, CircleShape)
            .hoverable(interaction, enabled = enabled)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        iconContent(fg)
    }
}

@Composable
fun YaPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: YaIconId? = null,
    primary: Boolean = false,
    destructive: Boolean = false,
    outlined: Boolean = false,
    loading: Boolean = false,
    height: Dp = 40.dp,
    horizontalPadding: Dp = 16.dp,
    fontSize: TextUnit = TextUnit.Unspecified,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
    leadingContent: (@Composable (Color) -> Unit)? = null,
    trailingIcon: YaIconId? = null,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val interactive = enabled && !loading

    val targetBg = when {
        !enabled && !loading -> colors.controlsColorSecondaryDefaultDisabled
        containerColor != null -> containerColor
        destructive && hovered -> colors.messageColorErrorTextEnabled.copy(alpha = 0.22f)
        destructive -> colors.messageColorErrorTextEnabled.copy(alpha = 0.14f)
        outlined && hovered -> colors.controlsColorSecondaryDefaultHovered
        outlined -> Color.Transparent
        primary && hovered -> colors.controlsColorPrimaryDefaultHovered
        primary -> colors.controlsColorPrimaryDefaultEnabled
        hovered -> colors.controlsColorSecondaryDefaultHovered
        else -> colors.controlsColorSecondaryDefaultEnabled
    }

    val targetFg = when {
        !enabled && !loading -> colors.controlsColorSecondaryOnDefaultDisabled
        contentColor != null -> contentColor
        destructive -> colors.messageColorErrorTextEnabled
        outlined -> colors.controlsColorPrimaryTextEnabledVariant
        primary -> colors.controlsColorPrimaryOnDefaultEnabled
        else -> colors.controlsColorSecondaryOnDefaultEnabled
    }

    val resolvedBorder = when {
        !enabled && !loading -> if (outlined) colors.outlineColorPrimaryDisabled else null
        borderColor != null -> borderColor
        destructive -> colors.messageColorErrorTextEnabled.copy(alpha = 0.30f)
        outlined -> colors.outlineColorPrimaryDisabled
        else -> null
    }

    val bg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
    )

    val fg by animateColorAsState(
        targetValue = targetFg,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
    )

    val pillScale by animateFloatAsState(
        targetValue = if (interactive && pressed) 0.97f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
    )

    val pillShape = RoundedCornerShape(100.dp)
    Box(
        modifier = modifier
            .height(height)
            .scale(pillScale)
            .clip(pillShape)
            .background(bg, pillShape)
            .then(
                if (resolvedBorder != null) {
                    Modifier.border(1.dp, resolvedBorder, pillShape)
                } else {
                    Modifier
                },
            )
            .hoverable(interaction, enabled = interactive)
            .then(if (interactive) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = interactive,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (loading) {
                YaSpinner(size = 16.dp, strokeWidth = 2.dp, color = fg)
                if (text.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                }
            } else if (leadingContent != null) {
                leadingContent(fg)
                if (text.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                }
            } else if (icon != null) {
                YaIcon(icon = icon, size = 18.dp, tint = fg)
                if (text.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                }
            }

            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    color = fg,
                    fontSize = if (fontSize != TextUnit.Unspecified) fontSize else typo.fontSizeLabelM,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!loading && trailingIcon != null) {
                if (text.isNotEmpty() || icon != null || leadingContent != null) {
                    Spacer(Modifier.width(8.dp))
                }
                YaIcon(icon = trailingIcon, size = 16.dp, tint = fg)
            }
        }
    }
}

@Composable
fun YaSortBarsIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = (this.size.height * 0.11f).coerceAtLeast(1.8f)
        val x0 = this.size.width * 0.12f
        val y1 = this.size.height * 0.26f
        val y2 = this.size.height * 0.50f
        val y3 = this.size.height * 0.74f
        drawLine(tint, Offset(x0, y1), Offset(this.size.width * 0.88f, y1), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(x0, y2), Offset(this.size.width * 0.64f, y2), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(x0, y3), Offset(this.size.width * 0.42f, y3), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun NavArrows(
    canBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "",
    showBack: Boolean = true,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = showBack,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)) + expandHorizontally(tween(180, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(150, easing = FastOutSlowInEasing)) + shrinkHorizontally(tween(150, easing = FastOutSlowInEasing)),
        ) {
            val backInteraction = remember { MutableInteractionSource() }
            val backHovered by backInteraction.collectIsHoveredAsState()
            val backPressed by backInteraction.collectIsPressedAsState()

            val backBg by animateColorAsState(
                targetValue = when {
                    !canBack -> colors.controlsColorSecondaryDefaultDisabled
                    backHovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                },
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            )

            val backFg by animateColorAsState(
                targetValue = if (canBack) {
                    colors.controlsColorSecondaryOnDefaultEnabled
                } else {
                    colors.controlsColorSecondaryOnDefaultDisabled
                },
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            )

            val backScale by animateFloatAsState(
                targetValue = when {
                    !canBack -> 1f
                    backPressed -> 0.92f
                    backHovered -> 1.05f
                    else -> 1f
                },
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            )

            val arrowNudgeX by animateDpAsState(
                targetValue = when {
                    !canBack -> 0.dp
                    backPressed -> (-2.5).dp
                    backHovered -> (-1.5).dp
                    else -> 0.dp
                },
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            )

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .scale(backScale)
                    .clip(CircleShape)
                    .background(backBg, CircleShape)
                    .then(if (canBack) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .clickable(
                        enabled = canBack,
                        interactionSource = backInteraction,
                        indication = null,
                        onClick = onBack,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.ArrowLeftSmall,
                    size = 16.dp,
                    tint = backFg,
                    contentDescription = strings.back,
                    modifier = Modifier.offset(x = arrowNudgeX),
                )
            }
        }

        if (title.isNotEmpty()) {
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
        }
    }
}

@Composable
fun ExplicitMark(
    modifier: Modifier = Modifier,
    tint: Color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val iconTint by animateColorAsState(
        targetValue = if (hovered) colors.controlsColorPrimaryTextEnabledVariant else tint,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "explicitMarkTint",
    )

    Box(
        modifier = modifier.hoverable(interaction),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = YaIconId.Exclamation,
            size = 16.dp,
            tint = iconTint,
            contentDescription = strings.explicitAgeRestriction,
        )

        if (hovered) {
            YaTooltipPopup(
                text = strings.explicitAgeRestriction,
                preferAbove = true,
            )
        }
    }
}

@Composable
fun BestMark(
    modifier: Modifier = Modifier,
    tint: Color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
) {
    YaIcon(
        icon = YaIconId.Best,
        size = 14.dp,
        tint = tint,
        modifier = modifier,
    )
}

val LocalSloplessAiTrackIds = androidx.compose.runtime.compositionLocalOf<Set<String>> { emptySet() }
val LocalSloplessTrackObserver = androidx.compose.runtime.compositionLocalOf<((com.yawave.app.network.model.Track) -> Unit)?> { null }

/**
 * Red rounded "AI" pill badge matching FckYMusic / Slopless styling (`#FF3B30`, bold white "AI").
 */
@Composable
fun AiBadge(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(22.dp)
            .height(15.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFFFF3B30)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "AI",
            color = Color.White,
            fontSize = 9.sp,
            lineHeight = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}
