package com.yawave.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Vector icons of the Yandex ID profile menu (correspond to `yamusic-rs/ui/account.slint` / `yandex_id.rs`).
 */
object YandexIdIcons {

    /** Light theme / appearance icon (sun, like in Yandex ID). */
    val Sun: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdSun",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 7.8f)
                arcTo(4.2f, 4.2f, 0f, true, true, 12f, 16.2f)
                arcTo(4.2f, 4.2f, 0f, true, true, 12f, 7.8f)

                moveTo(12f, 2.5f); lineTo(12f, 4.5f)
                moveTo(12f, 19.5f); lineTo(12f, 21.5f)
                moveTo(4.5f, 12f); lineTo(2.5f, 12f)
                moveTo(21.5f, 12f); lineTo(19.5f, 12f)
                moveTo(5.64f, 5.64f); lineTo(7.05f, 7.05f)
                moveTo(16.95f, 16.95f); lineTo(18.36f, 18.36f)
                moveTo(18.36f, 5.64f); lineTo(16.95f, 7.05f)
                moveTo(7.05f, 16.95f); lineTo(5.64f, 18.36f)
            }
        }.build()
    }

    /** Dark theme icon (crescent, like in Yandex ID). */
    val Moon: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdMoon",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(20.3f, 14.7f)
                arcTo(8.5f, 8.5f, 0f, true, true, 9.3f, 3.7f)
                arcTo(6.6f, 6.6f, 0f, false, false, 20.3f, 14.7f)
                close()
            }
        }.build()
    }

    /** Language selection icon (globe). */
    val Language: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdLanguage",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, true, true, 12f, 21f)
                arcTo(9f, 9f, 0f, true, true, 12f, 3f)
                moveTo(3.4f, 9f); lineTo(20.6f, 9f)
                moveTo(3.4f, 15f); lineTo(20.6f, 15f)
                moveTo(12f, 3f)
                curveTo(14.5f, 5.5f, 15.8f, 8.6f, 15.8f, 12f)
                curveTo(15.8f, 15.4f, 14.5f, 18.5f, 12f, 21f)
                moveTo(12f, 3f)
                curveTo(9.5f, 5.5f, 8.2f, 8.6f, 8.2f, 12f)
                curveTo(8.2f, 15.4f, 9.5f, 18.5f, 12f, 21f)
            }
        }.build()
    }

    /** System theme icon (monitor, like in Yandex ID). */
    val System: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdSystem",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5f, 4f)
                lineTo(19f, 4f)
                arcTo(2f, 2f, 0f, false, true, 21f, 6f)
                lineTo(21f, 15f)
                arcTo(2f, 2f, 0f, false, true, 19f, 17f)
                lineTo(5f, 17f)
                arcTo(2f, 2f, 0f, false, true, 3f, 15f)
                lineTo(3f, 6f)
                arcTo(2f, 2f, 0f, false, true, 5f, 4f)
                close()
                moveTo(8f, 20.5f); lineTo(16f, 20.5f)
                moveTo(12f, 17f); lineTo(12f, 20.5f)
            }
        }.build()
    }

    /** Settings icon (gear, like in Yandex ID). */
    val SettingsGear: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdSettingsGear",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 9f)
                arcTo(3f, 3f, 0f, true, true, 12f, 15f)
                arcTo(3f, 3f, 0f, true, true, 12f, 9f)
                moveTo(19.4f, 15f)
                arcTo(1.65f, 1.65f, 0f, false, false, 19.73f, 16.82f)
                lineTo(19.79f, 16.88f)
                arcTo(2f, 2f, 0f, false, true, 16.96f, 19.71f)
                lineTo(16.9f, 19.65f)
                arcTo(1.65f, 1.65f, 0f, false, false, 15.08f, 19.32f)
                arcTo(1.65f, 1.65f, 0f, false, false, 14.08f, 20.83f)
                lineTo(14.08f, 21f)
                arcTo(2f, 2f, 0f, false, true, 10.08f, 21f)
                lineTo(10.08f, 20.91f)
                arcTo(1.65f, 1.65f, 0f, false, false, 9f, 19.4f)
                arcTo(1.65f, 1.65f, 0f, false, false, 7.18f, 19.73f)
                lineTo(7.12f, 19.79f)
                arcTo(2f, 2f, 0f, false, true, 4.29f, 16.96f)
                lineTo(4.35f, 16.9f)
                arcTo(1.65f, 1.65f, 0f, false, false, 4.68f, 15.08f)
                arcTo(1.65f, 1.65f, 0f, false, false, 3.17f, 14.08f)
                lineTo(3f, 14.08f)
                arcTo(2f, 2f, 0f, false, true, 3f, 10.08f)
                lineTo(3.09f, 10.08f)
                arcTo(1.65f, 1.65f, 0f, false, false, 4.6f, 9f)
                arcTo(1.65f, 1.65f, 0f, false, false, 4.27f, 7.18f)
                lineTo(4.21f, 7.12f)
                arcTo(2f, 2f, 0f, false, true, 7.04f, 4.29f)
                lineTo(7.1f, 4.35f)
                arcTo(1.65f, 1.65f, 0f, false, false, 8.92f, 4.68f)
                horizontalLineTo(9f)
                arcTo(1.65f, 1.65f, 0f, false, false, 10f, 3.17f)
                lineTo(10f, 3f)
                arcTo(2f, 2f, 0f, false, true, 14f, 3f)
                lineTo(14f, 3.09f)
                arcTo(1.65f, 1.65f, 0f, false, false, 15f, 4.6f)
                arcTo(1.65f, 1.65f, 0f, false, false, 16.82f, 4.27f)
                lineTo(16.88f, 4.21f)
                arcTo(2f, 2f, 0f, false, true, 19.71f, 7.04f)
                lineTo(19.65f, 7.1f)
                arcTo(1.65f, 1.65f, 0f, false, false, 19.32f, 8.92f)
                verticalLineTo(9f)
                arcTo(1.65f, 1.65f, 0f, false, false, 20.83f, 10f)
                lineTo(21f, 10f)
                arcTo(2f, 2f, 0f, false, true, 21f, 14f)
                lineTo(20.91f, 14f)
                arcTo(1.65f, 1.65f, 0f, false, false, 19.4f, 15f)
                close()
            }
        }.build()
    }

    /** Listening history icon (clock with an arrow backwards). */
    val HistoryClock: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdHistoryClock",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3.5f, 12f)
                arcTo(8.5f, 8.5f, 0f, true, false, 6.2f, 5.8f)
                lineTo(3.5f, 8.3f)
                moveTo(3.5f, 4.2f)
                lineTo(3.5f, 8.3f)
                lineTo(7.6f, 8.3f)
                moveTo(12f, 7.5f)
                lineTo(12f, 12.2f)
                lineTo(15.2f, 14f)
            }
        }.build()
    }

    /** Hotkey icon (keyboard). */
    val Keyboard: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdKeyboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 6f)
                lineTo(20f, 6f)
                arcTo(2f, 2f, 0f, false, true, 22f, 8f)
                lineTo(22f, 16f)
                arcTo(2f, 2f, 0f, false, true, 20f, 18f)
                lineTo(4f, 18f)
                arcTo(2f, 2f, 0f, false, true, 2f, 16f)
                lineTo(2f, 8f)
                arcTo(2f, 2f, 0f, false, true, 4f, 6f)
                close()
                moveTo(6.5f, 10f); lineTo(7.5f, 10f)
                moveTo(10.5f, 10f); lineTo(11.5f, 10f)
                moveTo(14.5f, 10f); lineTo(15.5f, 10f)
                moveTo(17.5f, 10f); lineTo(17.6f, 10f)
                moveTo(7.5f, 14f); lineTo(16.5f, 14f)
            }
        }.build()
    }

    /** Logout icon. */
    val Logout: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdLogout",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(10f, 4f)
                lineTo(6f, 4f)
                arcTo(2f, 2f, 0f, false, false, 4f, 6f)
                lineTo(4f, 18f)
                arcTo(2f, 2f, 0f, false, false, 6f, 20f)
                lineTo(10f, 20f)
                moveTo(15f, 8f)
                lineTo(20f, 12f)
                lineTo(15f, 16f)
                moveTo(20f, 12f)
                lineTo(9f, 12f)
            }
        }.build()
    }

    /** Vector letter 'Я' for the Yandex ID icon (symmetrically centered along y=4.5..19.5). */
    val YaGlyph: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexIdYaGlyph",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.EvenOdd,
            ) {
                moveTo(16.5f, 4.5f)
                lineTo(16.5f, 19.5f)
                lineTo(13.9f, 19.5f)
                lineTo(13.9f, 13.7f)
                lineTo(12.5f, 13.7f)
                lineTo(9.8f, 19.5f)
                lineTo(7.0f, 19.5f)
                lineTo(10.0f, 13.3f)
                curveTo(8.1f, 12.6f, 7.2f, 11.0f, 7.2f, 9.0f)
                curveTo(7.2f, 6.2f, 9.1f, 4.5f, 12.2f, 4.5f)
                close()
                moveTo(13.9f, 6.6f)
                lineTo(12.2f, 6.6f)
                curveTo(10.6f, 6.6f, 9.8f, 7.5f, 9.8f, 9.1f)
                curveTo(9.8f, 10.7f, 10.6f, 11.6f, 12.2f, 11.6f)
                lineTo(13.9f, 11.6f)
                close()
            }
        }.build()
    }
}

/**
 * Compact 'I ID' badge in the profile menu header.
 */
@Composable
fun YandexIdLogo(
    ink: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(Color(0xFFFC3F1D)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                imageVector = YandexIdIcons.YaGlyph,
                contentDescription = "Яндекс",
                modifier = Modifier.size(16.dp),
            )
        }

        Spacer(Modifier.width(5.dp))
        Text(
            text = "ID",
            color = ink,
            fontSize = 16.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
