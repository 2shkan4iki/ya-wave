package com.yawave.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
internal fun DesktopDownloadActionButton(
    isDownloading: Boolean,
    isDownloaded: Boolean,
    progress: Float,
    downloadContentDescription: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    isPreparing: Boolean = false,
    progressAnimationLabel: String = "desktopDownloadProgress",
) {
    val colors = YaWaveTheme.colors
    val strings = LocalStrings.current
    if (isPreparing) {
        Row(
            modifier = Modifier
                .height(40.dp)
                .clip(CircleShape)
                .background(colors.controlsColorSecondaryDefaultEnabled)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onCancel)
                .padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YaSpinner(
                size = 18.dp,
                color = colors.controlsColorPrimaryDefaultEnabled,
            )
            Text(
                text = strings.offlineDownloading,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = YaWaveTheme.typography.fontSizeLabelM,
                fontWeight = FontWeight.SemiBold,
            )
        }
    } else if (isDownloading) {
        val animatedProgress by animateFloatAsState(
            targetValue = progress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            label = progressAnimationLabel,
        )
        val accentColor = colors.controlsColorPrimaryDefaultEnabled
        val trackColor = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.22f)
        val iconColor = colors.controlsColorPrimaryTextEnabledVariant
        Row(
            modifier = Modifier
                .height(40.dp)
                .clip(CircleShape)
                .background(colors.controlsColorSecondaryDefaultEnabled)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onCancel)
                .padding(start = 8.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.size(26.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 2.5.dp.toPx()
                    drawCircle(
                        color = trackColor,
                        style = Stroke(width = strokePx),
                    )
                    drawArc(
                        color = accentColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedProgress,
                        useCenter = false,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(iconColor),
                )
            }
            Text(
                text = "${(animatedProgress * 100f).toInt()}%",
                color = iconColor,
                fontSize = YaWaveTheme.typography.fontSizeLabelM,
                fontWeight = FontWeight.SemiBold,
            )
        }
    } else if (isDownloaded) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(colors.controlsColorSecondaryDefaultEnabled)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onDownload),
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(
                icon = YaIconId.DownloadSmall,
                size = 18.dp,
                tint = colors.messageColorSuccessfulTextEnabled,
            )
        }
    } else {
        YaCircleButton(
            icon = YaIconId.DownloadSmall,
            onClick = onDownload,
            contentDescription = downloadContentDescription,
        )
    }
}
