package com.yawave.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.state.AppIconVariant
import com.yawave.app.ui.theme.YaWaveTheme

val LocalAppIconVariant = compositionLocalOf { AppIconVariant.Default }

@Composable
fun YaWaveLogoMark(
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    iconVariant: AppIconVariant = LocalAppIconVariant.current,
) {
    val path = remember { Path() }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension / 512f
        val r = 20f * s
        path.reset()
        path.moveTo(64f * s, 256f * s)
        path.lineTo(104f * s, 256f * s)
        path.arcTo(
            rect = Rect(104f * s - r, 276f * s - r, 104f * s + r, 276f * s + r),
            startAngleDegrees = -90f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false,
        )
        path.lineTo(124f * s, 292f * s)
        path.arcTo(
            rect = Rect(144f * s - r, 292f * s - r, 144f * s + r, 292f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false,
        )
        path.lineTo(164f * s, 196f * s)
        path.arcTo(
            rect = Rect(184f * s - r, 196f * s - r, 184f * s + r, 196f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        path.lineTo(204f * s, 376f * s)
        path.arcTo(
            rect = Rect(224f * s - r, 376f * s - r, 224f * s + r, 376f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false,
        )
        path.lineTo(244f * s, 120f * s)
        path.arcTo(
            rect = Rect(264f * s - r, 120f * s - r, 264f * s + r, 120f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        path.lineTo(284f * s, 336f * s)
        path.arcTo(
            rect = Rect(304f * s - r, 336f * s - r, 304f * s + r, 336f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false,
        )
        path.lineTo(324f * s, 184f * s)
        path.arcTo(
            rect = Rect(344f * s - r, 184f * s - r, 344f * s + r, 184f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
        )
        path.lineTo(364f * s, 284f * s)
        path.arcTo(
            rect = Rect(384f * s - r, 284f * s - r, 384f * s + r, 284f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false,
        )
        path.lineTo(404f * s, 276f * s)
        path.arcTo(
            rect = Rect(424f * s - r, 276f * s - r, 424f * s + r, 276f * s + r),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false,
        )
        path.lineTo(448f * s, 256f * s)

        val strokeStyle = Stroke(
            width = 32f * s,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        if (tint != null) {
            drawPath(
                path = path,
                color = tint,
                style = strokeStyle,
            )
        } else {
            val brush = Brush.linearGradient(
                colors = listOf(
                    Color(iconVariant.waveTopHex),
                    Color(iconVariant.waveMidHex),
                    Color(iconVariant.waveBottomHex),
                ),
                start = Offset(0f, 96f * s),
                end = Offset(0f, 416f * s),
            )
            drawPath(
                path = path,
                brush = brush,
                style = strokeStyle,
            )
        }
    }
}

@Composable
fun YaWaveLogo(
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        YaWaveLogoMark(size = 34.dp)
        Text(
            text = "YaWave",
            fontFamily = typo.headlineFontFamily,
            fontSize = 21.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.5).sp,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            maxLines = 1,
        )
    }
}
