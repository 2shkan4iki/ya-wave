package com.yawave.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.yawave.app.network.ynison.YnisonDeviceType

/**
 * Vector icons for Ynison v2 multi-device playback / handover UI.
 */
object YnisonIcons {

    /** Connect / playback devices icon (monitor + speaker). */
    val Devices: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonDevices",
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
                // Monitor left/top frame
                moveTo(11f, 16f)
                lineTo(4.5f, 16f)
                arcTo(2f, 2f, 0f, false, true, 2.5f, 14f)
                lineTo(2.5f, 6f)
                arcTo(2f, 2f, 0f, false, true, 4.5f, 4f)
                lineTo(16.5f, 4f)
                arcTo(2f, 2f, 0f, false, true, 18.5f, 6f)
                lineTo(18.5f, 7.5f)
                // Monitor stand
                moveTo(6.5f, 19.5f)
                lineTo(11f, 19.5f)
                moveTo(9f, 16f)
                lineTo(9f, 19.5f)
                // Compact speaker on bottom-right
                moveTo(15.5f, 10f)
                lineTo(19.5f, 10f)
                arcTo(1.5f, 1.5f, 0f, false, true, 21f, 11.5f)
                lineTo(21f, 18.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 20f)
                lineTo(15.5f, 20f)
                arcTo(1.5f, 1.5f, 0f, false, true, 14f, 18.5f)
                lineTo(14f, 11.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 15.5f, 10f)
                close()
                // Speaker woofer circle
                moveTo(17.5f, 14.7f)
                arcTo(1.8f, 1.8f, 0f, true, true, 17.5f, 18.3f)
                arcTo(1.8f, 1.8f, 0f, true, true, 17.5f, 14.7f)
                // Speaker tweeter dot
                moveTo(17.5f, 12.2f)
                lineTo(17.5f, 12.25f)
            }
        }.build()
    }

    /** Mobile phone icon (Android / iOS). */
    val Phone: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonPhone",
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
                moveTo(8f, 3f)
                lineTo(16f, 3f)
                arcTo(2f, 2f, 0f, false, true, 18f, 5f)
                lineTo(18f, 19f)
                arcTo(2f, 2f, 0f, false, true, 16f, 21f)
                lineTo(8f, 21f)
                arcTo(2f, 2f, 0f, false, true, 6f, 19f)
                lineTo(6f, 5f)
                arcTo(2f, 2f, 0f, false, true, 8f, 3f)
                close()
                moveTo(11f, 17.8f)
                lineTo(13f, 17.8f)
            }
        }.build()
    }

    /** Desktop computer icon (WEB_DESKTOP). */
    val Desktop: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonDesktop",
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
                moveTo(8f, 20.5f)
                lineTo(16f, 20.5f)
                moveTo(12f, 17f)
                lineTo(12f, 20.5f)
            }
        }.build()
    }

    /** Web browser icon (WEB). */
    val Web: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonWeb",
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
                moveTo(3.4f, 9f)
                lineTo(20.6f, 9f)
                moveTo(3.4f, 15f)
                lineTo(20.6f, 15f)
                moveTo(12f, 3f)
                curveTo(14.5f, 5.5f, 15.8f, 8.6f, 15.8f, 12f)
                curveTo(15.8f, 15.4f, 14.5f, 18.5f, 12f, 21f)
                moveTo(12f, 3f)
                curveTo(9.5f, 5.5f, 8.2f, 8.6f, 8.2f, 12f)
                curveTo(8.2f, 15.4f, 9.5f, 18.5f, 12f, 21f)
            }
        }.build()
    }

    /** Smart speaker icon (SMART_SPEAKER, e.g. Yandex Station). */
    val SmartSpeaker: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonSmartSpeaker",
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
                moveTo(7.5f, 3f)
                lineTo(16.5f, 3f)
                arcTo(2f, 2f, 0f, false, true, 18.5f, 5f)
                lineTo(18.5f, 19f)
                arcTo(2f, 2f, 0f, false, true, 16.5f, 21f)
                lineTo(7.5f, 21f)
                arcTo(2f, 2f, 0f, false, true, 5.5f, 19f)
                lineTo(5.5f, 5f)
                arcTo(2f, 2f, 0f, false, true, 7.5f, 3f)
                close()
                // Top ring/tweeter
                moveTo(12f, 6.5f)
                arcTo(1.2f, 1.2f, 0f, true, true, 12f, 8.9f)
                arcTo(1.2f, 1.2f, 0f, true, true, 12f, 6.5f)
                // Main woofer
                moveTo(12f, 11.7f)
                arcTo(3.3f, 3.3f, 0f, true, true, 12f, 18.3f)
                arcTo(3.3f, 3.3f, 0f, true, true, 12f, 11.7f)
            }
        }.build()
    }

    /** TV icon (WEB_TV / ANDROID_TV / APPLE_TV). */
    val Tv: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonTv",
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
                moveTo(4f, 5f)
                lineTo(20f, 5f)
                arcTo(2f, 2f, 0f, false, true, 22f, 7f)
                lineTo(22f, 16f)
                arcTo(2f, 2f, 0f, false, true, 20f, 18f)
                lineTo(4f, 18f)
                arcTo(2f, 2f, 0f, false, true, 2f, 16f)
                lineTo(2f, 7f)
                arcTo(2f, 2f, 0f, false, true, 4f, 5f)
                close()
                moveTo(7.5f, 21f)
                lineTo(16.5f, 21f)
            }
        }.build()
    }

    /** Smartwatch icon (ANDROID_WEAR). */
    val Watch: ImageVector by lazy {
        ImageVector.Builder(
            name = "YnisonWatch",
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
                // Watch body
                moveTo(9f, 6.5f)
                lineTo(15f, 6.5f)
                arcTo(2f, 2f, 0f, false, true, 17f, 8.5f)
                lineTo(17f, 15.5f)
                arcTo(2f, 2f, 0f, false, true, 15f, 17.5f)
                lineTo(9f, 17.5f)
                arcTo(2f, 2f, 0f, false, true, 7f, 15.5f)
                lineTo(7f, 8.5f)
                arcTo(2f, 2f, 0f, false, true, 9f, 6.5f)
                close()
                // Top strap
                moveTo(9.5f, 6.5f)
                lineTo(10.2f, 3f)
                lineTo(13.8f, 3f)
                lineTo(14.5f, 6.5f)
                // Bottom strap
                moveTo(9.5f, 17.5f)
                lineTo(10.2f, 21f)
                lineTo(13.8f, 21f)
                lineTo(14.5f, 17.5f)
            }
        }.build()
    }

    fun iconForDeviceType(type: YnisonDeviceType): ImageVector = when (type) {
        YnisonDeviceType.ANDROID,
        YnisonDeviceType.IOS,
        -> Phone
        YnisonDeviceType.WEB_DESKTOP -> Desktop
        YnisonDeviceType.WEB -> Web
        YnisonDeviceType.SMART_SPEAKER -> SmartSpeaker
        YnisonDeviceType.WEB_TV,
        YnisonDeviceType.ANDROID_TV,
        YnisonDeviceType.APPLE_TV,
        -> Tv
        YnisonDeviceType.ANDROID_WEAR -> Watch
        YnisonDeviceType.UNSPECIFIED,
        YnisonDeviceType.UNRECOGNIZED,
        -> Devices
    }
}
