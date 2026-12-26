package com.yawave.app.sync.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.formatGuestActionDescription
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

@Composable
fun GuestActionApprovalDialog(
    request: PendingGuestActionRequestUi,
    pendingCount: Int,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    val cardScale = remember(request.requestId) { Animatable(0.94f) }
    val cardAlpha = remember(request.requestId) { Animatable(0f) }

    LaunchedEffect(request.requestId) {
        launch {
            cardScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
        }
        launch {
            cardAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
        }
    }

    val cardShape = RoundedCornerShape(20.dp)
    val actionDescription = formatGuestActionDescription(
        strings = strings,
        action = request.action,
        targetPositionMs = request.targetPositionMs,
        targetTrackTitle = request.targetTrack?.title,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.backgroundColorPrimaryEnabledOverlay)
            .safeDrawingPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onDeny(request.requestId) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = cardScale.value
                    scaleY = cardScale.value
                    alpha = cardAlpha.value
                }
                .clip(cardShape)
                .background(colors.backgroundColorPrimaryEnabledPopover)
                .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Users,
                        size = 18.dp,
                        tint = colors.controlsColorPrimaryDefaultEnabled,
                    )
                }

                Text(
                    text = strings.hostApprovalTitle,
                    modifier = Modifier.weight(1f),
                    fontFamily = typo.headlineFontFamily,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (pendingCount > 1) {
                    val pillShape = RoundedCornerShape(100.dp)
                    Box(
                        modifier = Modifier
                            .clip(pillShape)
                            .background(colors.controlsColorSecondaryCardEnabled)
                            .border(1.dp, colors.outlineColorPrimaryDisabled.copy(alpha = 0.5f), pillShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "${strings.hostApprovalQueueCounter}: 1 / $pendingCount",
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = request.requesterName,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = actionDescription,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }

            val targetTrack = request.targetTrack
            if (targetTrack != null) {
                val trackBoxShape = RoundedCornerShape(12.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(trackBoxShape)
                        .background(colors.controlsColorSecondaryCardEnabled)
                        .border(1.dp, colors.outlineColorPrimaryDisabled.copy(alpha = 0.45f), trackBoxShape)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(
                        url = targetTrack.cover,
                        size = 44.dp,
                        cornerRadius = 8.dp,
                        requestPx = 140,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = targetTrack.title,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (targetTrack.artists.isNotBlank()) {
                            Text(
                                text = targetTrack.artists,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                YaPillButton(
                    text = strings.hostApprovalNo,
                    primary = false,
                    onClick = { onDeny(request.requestId) },
                    height = 42.dp,
                    modifier = Modifier.weight(1f),
                )
                YaPillButton(
                    text = strings.hostApprovalYes,
                    primary = true,
                    onClick = { onApprove(request.requestId) },
                    height = 42.dp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
