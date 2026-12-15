package com.yawave.app.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.zIndex
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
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
fun FrameWindowScope.WindowsTitleBar(
    state: WindowState,
    hasSidebar: Boolean,
    darkBackground: Boolean,
    onClose: () -> Unit,
    nativeChrome: WindowsWindowChromeController? = null,
) {
    val maximized = state.placement == WindowPlacement.Maximized
    val nativeActive = nativeChrome?.isActive == true
    fun toggleMaximize() {
        if (!nativeActive && !maximized) {
            val screen = window.graphicsConfiguration
            window.maximizedBounds = windowWorkArea(screen.bounds, window.toolkit.getScreenInsets(screen))
        }
        state.placement = toggledWindowPlacement(state.placement)
    }

    BoxWithConstraints(Modifier.fillMaxWidth().height(WINDOW_CONTROLS_HEIGHT).zIndex(1003f)) {
        val start = if (hasSidebar && maxWidth >= DESKTOP_LAYOUT_MIN_WIDTH) DESKTOP_NAVBAR_WIDTH + 8.dp else 0.dp
        SideEffect {
            nativeChrome?.setDragStartDp(start.value)
        }
        Row(Modifier.fillMaxWidth().fillMaxHeight().padding(start = start)) {
            if (nativeActive) {
                Box(Modifier.weight(1f).fillMaxHeight())
            } else {
                // The drag handler sees the down event before the outer double-tap handler consumes it.
                val dragArea = Modifier.weight(1f).fillMaxHeight().pointerInput(maximized) {
                    detectTapGestures(onDoubleTap = { toggleMaximize() })
                }
                if (maximized) Box(dragArea) else WindowDraggableArea(dragArea)
            }
            WindowsCaptionButtons(
                maximized = maximized,
                onMinimize = { state.isMinimized = true },
                onToggleMaximize = ::toggleMaximize,
                onClose = onClose,
                darkBackground = darkBackground,
                maxButtonExternalHovered = nativeActive && nativeChrome.maxButtonHovered,
                maxButtonExternalPressed = nativeActive && nativeChrome.maxButtonPressed,
            )
        }
    }
}

private enum class CaptionIcon(val glyph: Char) {
    Minimize('\uE921'), Maximize('\uE922'), Restore('\uE923'), Close('\uE8BB'),
}

// Only use a system font if it provides all four caption glyphs.
@OptIn(ExperimentalTextApi::class)
private val captionFont by lazy {
    listOf("Segoe Fluent Icons", "Segoe MDL2 Assets").firstOrNull { family ->
        FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL)?.use { face ->
            CaptionIcon.entries.all { face.getUTF32Glyph(it.glyph.code).toInt() != 0 }
        } == true
    }?.let { FontFamily(it) }
}

@Composable
internal fun WindowsCaptionButtons(
    maximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    darkBackground: Boolean = YaWaveTheme.isDark,
    maxButtonExternalHovered: Boolean = false,
    maxButtonExternalPressed: Boolean = false,
) {
    val strings = LocalStrings.current
    val english = strings.langCode == "en"
    val ink = if (darkBackground) Color.White else Color.Black
    Row {
        CaptionButton(CaptionIcon.Minimize, if (english) "Minimize" else "Свернуть", ink, onMinimize)
        val placementLabel = when {
            maximized -> if (english) "Restore" else "Восстановить"
            else -> if (english) "Maximize" else "Развернуть"
        }
        CaptionButton(
            icon = if (maximized) CaptionIcon.Restore else CaptionIcon.Maximize,
            label = placementLabel,
            ink = ink,
            onClick = onToggleMaximize,
            externalHovered = maxButtonExternalHovered,
            externalPressed = maxButtonExternalPressed,
        )
        CaptionButton(CaptionIcon.Close, strings.close, ink, onClose)
    }
}

@Composable
private fun CaptionButton(
    icon: CaptionIcon,
    label: String,
    ink: Color,
    onClick: () -> Unit,
    externalHovered: Boolean = false,
    externalPressed: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val interactionHovered by source.collectIsHoveredAsState()
    val interactionPressed by source.collectIsPressedAsState()
    val hovered = interactionHovered || externalHovered
    val pressed = interactionPressed || externalPressed
    val focused by source.collectIsFocusedAsState()
    val active = LocalWindowInfo.current.isWindowFocused
    val showFocus = active && focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val highlightClose = icon == CaptionIcon.Close && (hovered || pressed)
    val background = when {
        highlightClose -> if (pressed) Color(0xFFAA2518) else Color(0xFFC42B1C)
        pressed -> ink.copy(alpha = 0.04f)
        hovered -> ink.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    val foreground = when {
        highlightClose -> Color.White
        pressed -> ink.copy(alpha = 0.65f)
        !active && !hovered -> ink.copy(alpha = 0.45f)
        else -> ink
    }
    Box(
        Modifier.size(46.dp, WINDOW_CONTROLS_HEIGHT).background(background)
            .then(if (showFocus) Modifier.border(1.dp, foreground) else Modifier)
            .semantics { contentDescription = label }
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val font = captionFont
        if (font != null) {
            BasicText(
                text = icon.glyph.toString(),
                modifier = Modifier.clearAndSetSemantics {},
                style = TextStyle(
                    fontFamily = font,
                    fontSize = with(LocalDensity.current) { 10.dp.toSp() },
                    color = foreground,
                ),
            )
        } else {
            Canvas(Modifier.size(10.dp)) { drawCaptionIcon(icon, foreground) }
        }
    }
}

private fun DrawScope.drawCaptionIcon(icon: CaptionIcon, ink: Color) {
    val line = 1.dp.toPx()
    val inset = line / 2
    val edge = size.width - inset
    val radius = CornerRadius(1.5.dp.toPx())
    when (icon) {
        CaptionIcon.Minimize -> drawRect(ink, Offset(0f, center.y - line), Size(size.width, line))
        CaptionIcon.Maximize -> drawRoundRect(
            ink, Offset(inset, inset), Size(size.width - line, size.height - line), radius, Stroke(line),
        )
        CaptionIcon.Restore -> {
            val gap = 2.dp.toPx()
            val side = size.width - gap - line
            val box = Size(side, side)
            clipRect(top = gap, right = size.width - gap, clipOp = ClipOp.Difference) {
                drawRoundRect(ink, Offset(gap + inset, inset), box, radius, Stroke(line))
            }
            drawRoundRect(ink, Offset(inset, gap + inset), box, radius, Stroke(line))
        }
        CaptionIcon.Close -> {
            drawLine(ink, Offset(inset, inset), Offset(edge, edge), line)
            drawLine(ink, Offset(edge, inset), Offset(inset, edge), line)
        }
    }
}
