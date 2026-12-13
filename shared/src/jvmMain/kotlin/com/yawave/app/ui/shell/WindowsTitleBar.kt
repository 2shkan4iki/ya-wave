package com.yawave.app.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.zIndex
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import java.awt.Insets
import java.awt.Rectangle

fun usesIntegratedTitleBar(os: String = System.getProperty("os.name").orEmpty()): Boolean =
    os.startsWith("Windows", ignoreCase = true)

internal fun toggledWindowPlacement(current: WindowPlacement) =
    if (current == WindowPlacement.Floating) WindowPlacement.Maximized else WindowPlacement.Floating

internal fun windowWorkArea(screen: Rectangle, insets: Insets) = Rectangle(
    screen.x + insets.left,
    screen.y + insets.top,
    screen.width - insets.left - insets.right,
    screen.height - insets.top - insets.bottom,
)

/** Overlay the artwork, leaving the sidebar's logo and collapse button interactive. */
@Composable
fun FrameWindowScope.WindowsTitleBar(state: WindowState, hasSidebar: Boolean, onClose: () -> Unit) {
    val strings = LocalStrings.current
    val english = strings.langCode == "en"
    val maximized = state.placement == WindowPlacement.Maximized
    fun toggleMaximize() {
        if (!maximized) {
            val screen = window.graphicsConfiguration
            window.maximizedBounds = windowWorkArea(screen.bounds, window.toolkit.getScreenInsets(screen))
        }
        state.placement = toggledWindowPlacement(state.placement)
    }

    BoxWithConstraints(Modifier.fillMaxWidth().height(WINDOW_CONTROLS_HEIGHT).zIndex(1003f)) {
        val start = if (hasSidebar && maxWidth >= DESKTOP_LAYOUT_MIN_WIDTH) DESKTOP_NAVBAR_WIDTH + 8.dp else 0.dp
        Row(Modifier.fillMaxWidth().fillMaxHeight().padding(start = start)) {
            // The drag handler sees the down event before the outer double-tap handler consumes it.
            val dragArea = Modifier.weight(1f).fillMaxHeight().pointerInput(maximized) {
                detectTapGestures(onDoubleTap = { toggleMaximize() })
            }
            if (maximized) Box(dragArea) else WindowDraggableArea(dragArea)
            Row(
                Modifier.padding(top = 5.dp, end = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledContent.copy(alpha = 0.76f)),
            ) {
                CaptionButton(if (english) "Minimize" else "Свернуть", onClick = { state.isMinimized = true }) { ink, line ->
                    drawLine(ink, Offset(0f, center.y), Offset(size.width, center.y), line, StrokeCap.Round)
                }
                val placementLabel = when {
                    maximized -> if (english) "Restore" else "Восстановить"
                    else -> if (english) "Maximize" else "Развернуть"
                }
                CaptionButton(placementLabel, onClick = ::toggleMaximize) { ink, line ->
                    if (maximized) {
                        val d = 3.dp.toPx()
                        drawRect(ink, Offset(0f, d), Size(size.width - d, size.height - d), style = Stroke(line))
                        drawLine(ink, Offset(d, d), Offset(d, 0f), line)
                        drawLine(ink, Offset(d, 0f), Offset(size.width, 0f), line, StrokeCap.Square)
                        drawLine(ink, Offset(size.width, 0f), Offset(size.width, size.height - d), line, StrokeCap.Square)
                        drawLine(ink, Offset(size.width, size.height - d), Offset(size.width - d, size.height - d), line)
                    } else {
                        drawRect(ink, style = Stroke(line))
                    }
                }
                CaptionButton(strings.close, close = true, onClick = onClose) { ink, line ->
                    drawLine(ink, Offset.Zero, Offset(size.width, size.height), line, StrokeCap.Round)
                    drawLine(ink, Offset(size.width, 0f), Offset(0f, size.height), line, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun CaptionButton(
    label: String,
    close: Boolean = false,
    onClick: () -> Unit,
    draw: DrawScope.(Color, Float) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val active = hovered || pressed || focused
    val color = YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val background = when {
        !active -> Color.Transparent
        close -> if (pressed) Color(0xFFB82535) else Color(0xFFD92B3B)
        else -> color.copy(alpha = if (pressed) 0.22f else 0.13f)
    }
    Box(
        Modifier.size(42.dp, 32.dp).background(background)
            .semantics { contentDescription = label }
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(11.dp)) { draw(if (close && active) Color.White else color, 1.3.dp.toPx()) }
    }
}
