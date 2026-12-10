package com.yawave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIView

/**
 * Bridge implemented by the iOS app target (Swift/Objective-C) to construct iOS 26+
 * UIGlassEffect views via runtime lookup without referencing iOS 26 SDK symbols at compile time.
 */
interface IosLiquidGlassHandler {
    fun isLiquidGlassAvailable(): Boolean
    fun createGlassView(cornerRadius: Double, tintArgb: Int, hasTint: Boolean, interactive: Boolean): UIView
    fun updateGlassView(view: UIView, cornerRadius: Double, tintArgb: Int, hasTint: Boolean, interactive: Boolean)
}

object IosLiquidGlassBridge {
    internal var handler: IosLiquidGlassHandler? = null

    fun register(handler: IosLiquidGlassHandler) {
        this.handler = handler
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun PlatformLiquidGlassSurface(
    modifier: Modifier,
    shape: Shape,
    cornerRadius: Dp,
    tintColor: Color,
    fallbackColor: Color,
    iosFallbackColor: Color,
    interactive: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val handler = IosLiquidGlassBridge.handler
    if (handler == null || !handler.isLiquidGlassAvailable()) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(iosFallbackColor),
            content = content,
        )
        return
    }

    val radius = cornerRadius.value.toDouble().coerceAtLeast(0.0)
    val hasTint = tintColor.alpha > 0.001f
    val tintArgb = tintColor.toArgb()

    Box(modifier = modifier.clip(shape)) {
        UIKitView(
            factory = {
                handler.createGlassView(
                    cornerRadius = radius,
                    tintArgb = tintArgb,
                    hasTint = hasTint,
                    interactive = interactive,
                )
            },
            modifier = Modifier.matchParentSize(),
            update = { view ->
                handler.updateGlassView(
                    view = view,
                    cornerRadius = radius,
                    tintArgb = tintArgb,
                    hasTint = hasTint,
                    interactive = interactive,
                )
            },
        )
        content()
    }
}
