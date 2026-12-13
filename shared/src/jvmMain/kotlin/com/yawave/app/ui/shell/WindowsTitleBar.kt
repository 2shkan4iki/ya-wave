package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.yawave.app.ui.theme.YaWaveColors
import com.yawave.app.ui.theme.YaWaveTheme
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.beans.PropertyChangeListener

private const val HIGH_CONTRAST = "win.highContrast.on"
private const val DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY = 19
private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_BORDER_COLOR = 34
private const val DWMWA_CAPTION_COLOR = 35
private const val DWMWA_TEXT_COLOR = 36
private const val DWMWA_COLOR_DEFAULT = -1

/** Keep the native frame so Windows owns resizing, Snap Layouts and the system menu. */
@Composable
fun WindowsTitleBarEffect(window: Window) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return

    val dark = YaWaveTheme.isDark
    val colors = YaWaveTheme.colors
    DisposableEffect(window, dark, colors.controlsColorPrimaryDefaultEnabled) {
        val toolkit = window.toolkit
        fun update() {
            if (!window.isDisplayable) return
            // Optional decoration must never prevent startup if DWM or JNA is unavailable.
            runCatching {
                val hwnd = Native.getWindowPointer(window)
                val setAttribute = Function.getFunction("dwmapi", "DwmSetWindowAttribute", Function.ALT_CONVENTION)
                val highContrast = toolkit.getDesktopProperty(HIGH_CONTRAST) == true
                applyWindowsTitleBarColors(dark, colors, highContrast) { attribute, value ->
                    setAttribute.invokeInt(arrayOf(hwnd, attribute, IntByReference(value), Int.SIZE_BYTES))
                }
            }
        }

        val peerListener = HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L) update()
        }
        val contrastListener = PropertyChangeListener { update() }
        window.addHierarchyListener(peerListener)
        toolkit.addPropertyChangeListener(HIGH_CONTRAST, contrastListener)
        update()
        onDispose {
            window.removeHierarchyListener(peerListener)
            toolkit.removePropertyChangeListener(HIGH_CONTRAST, contrastListener)
        }
    }
}

internal fun applyWindowsTitleBarColors(
    dark: Boolean,
    colors: YaWaveColors,
    highContrast: Boolean,
    setAttribute: (Int, Int) -> Int,
) {
    val darkMode = if (dark && !highContrast) 1 else 0
    if (setAttribute(DWMWA_USE_IMMERSIVE_DARK_MODE, darkMode) < 0) {
        // Earlier Windows 10 builds used attribute 19. Custom colors require Windows 11.
        setAttribute(DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY, darkMode)
    }
    fun colorRef(color: Color): Int {
        if (highContrast) return DWMWA_COLOR_DEFAULT
        val argb = color.toArgb()
        // COLORREF uses 0x00BBGGRR.
        return ((argb and 0xFF) shl 16) or (argb and 0xFF00) or ((argb ushr 16) and 0xFF)
    }
    setAttribute(DWMWA_BORDER_COLOR, colorRef(colors.controlsColorPrimaryDefaultEnabled))
    setAttribute(DWMWA_CAPTION_COLOR, colorRef(colors.backgroundColorPrimaryEnabledBasic))
    setAttribute(DWMWA_TEXT_COLOR, colorRef(colors.controlsColorPrimaryTextEnabledVariant))
}
