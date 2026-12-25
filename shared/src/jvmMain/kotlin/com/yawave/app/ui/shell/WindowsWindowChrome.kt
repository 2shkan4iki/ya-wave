package com.yawave.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Color
import java.awt.RenderingHints
import java.awt.Window
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

internal const val HTNOWHERE = 0
internal const val HTCLIENT = 1
internal const val HTCAPTION = 2
internal const val HTMAXBUTTON = 9
internal const val HTLEFT = 10
internal const val HTRIGHT = 11
internal const val HTTOP = 12
internal const val HTTOPLEFT = 13
internal const val HTTOPRIGHT = 14
internal const val HTBOTTOM = 15
internal const val HTBOTTOMLEFT = 16
internal const val HTBOTTOMRIGHT = 17
internal const val HTTRANSPARENT = -1

internal const val ABE_LEFT = 0
internal const val ABE_TOP = 1
internal const val ABE_RIGHT = 2
internal const val ABE_BOTTOM = 3

internal data class WindowPixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

internal data class MaximizedBoundsResult(
    val posX: Int,
    val posY: Int,
    val width: Int,
    val height: Int,
)

internal fun classifyWindowHitTest(
    screenX: Int,
    screenY: Int,
    winLeft: Int,
    winTop: Int,
    winRight: Int,
    winBottom: Int,
    isZoomed: Boolean,
    dpiScale: Float,
    dragStartDp: Float,
    captionButtonsWidthDp: Float = 138f,
    titleBarHeightDp: Float = 32f,
    resizeBorderDp: Float = 6f,
): Int {
    val width = winRight - winLeft
    val height = winBottom - winTop
    if (width <= 0 || height <= 0) return HTNOWHERE

    val x = screenX - winLeft
    val y = screenY - winTop
    if (x < 0 || y < 0 || x >= width || y >= height) return HTNOWHERE

    val scale = if (dpiScale.isFinite() && dpiScale > 0f) dpiScale else 1f
    if (!isZoomed) {
        val borderPx = (resizeBorderDp * scale).roundToInt().coerceAtLeast(1)
        val left = x < borderPx
        val right = x >= width - borderPx
        val top = y < borderPx
        val bottom = y >= height - borderPx

        when {
            top && left -> return HTTOPLEFT
            top && right -> return HTTOPRIGHT
            bottom && left -> return HTBOTTOMLEFT
            bottom && right -> return HTBOTTOMRIGHT
            left -> return HTLEFT
            right -> return HTRIGHT
            top -> return HTTOP
            bottom -> return HTBOTTOM
        }
    }

    val titleBarHeightPx = (titleBarHeightDp * scale).roundToInt().coerceAtLeast(1)
    val captionButtonsWidthPx = (captionButtonsWidthDp * scale).roundToInt().coerceAtLeast(0)
    val buttonWidthPx = ((captionButtonsWidthDp / 3f) * scale).roundToInt().coerceAtLeast(0)
    val dragStartPx = (dragStartDp.coerceAtLeast(0f) * scale).roundToInt()
    val dragEndPx = (width - captionButtonsWidthPx).coerceAtLeast(dragStartPx)

    if (y in 0 until titleBarHeightPx) {
        if (x in dragStartPx until dragEndPx) {
            return HTCAPTION
        }
        val maxBtnStart = (width - 2 * buttonWidthPx).coerceAtLeast(dragEndPx)
        val maxBtnEnd = (width - buttonWidthPx).coerceAtLeast(maxBtnStart)
        if (x in maxBtnStart until maxBtnEnd) {
            return HTMAXBUTTON
        }
    }

    return HTCLIENT
}

internal fun computeMaximizedBounds(
    monitor: WindowPixelRect,
    work: WindowPixelRect,
    autoHideEdge: Int?,
): MaximizedBoundsResult {
    var left = work.left
    var top = work.top
    var right = work.right
    var bottom = work.bottom

    if (work == monitor && autoHideEdge != null) {
        when (autoHideEdge) {
            ABE_LEFT -> left += 1
            ABE_TOP -> top += 1
            ABE_RIGHT -> right -= 1
            ABE_BOTTOM -> bottom -= 1
        }
    }

    return MaximizedBoundsResult(
        posX = left - monitor.left,
        posY = top - monitor.top,
        width = (right - left).coerceAtLeast(1),
        height = (bottom - top).coerceAtLeast(1),
    )
}

internal fun unpackSignedScreenCoords(lParam: Pointer?): Pair<Int, Int> {
    val lp = if (lParam == null) 0 else Pointer.nativeValue(lParam).toInt()
    val x = (lp and 0xFFFF).toShort().toInt()
    val y = ((lp ushr 16) and 0xFFFF).toShort().toInt()
    return x to y
}

private interface ChromeUser32 : StdCallLibrary {
    fun GetWindowLongPtrW(hWnd: Pointer, nIndex: Int): Pointer?
    fun SetWindowLongPtrW(hWnd: Pointer, nIndex: Int, dwNewLong: Pointer?): Pointer?
    fun SetWindowLongPtrW(hWnd: Pointer, nIndex: Int, dwNewLong: WndProc): Pointer?
    fun CallWindowProcW(
        lpPrevWndFunc: Pointer,
        hWnd: Pointer,
        uMsg: Int,
        wParam: Pointer?,
        lParam: Pointer?,
    ): Pointer?
    fun DefWindowProcW(hWnd: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    fun SetWindowPos(
        hWnd: Pointer,
        hWndInsertAfter: Pointer?,
        x: Int,
        y: Int,
        cx: Int,
        cy: Int,
        uFlags: Int,
    ): Boolean
    fun GetWindowRect(hWnd: Pointer, lpRect: WinRect): Boolean
    fun GetClientRect(hWnd: Pointer, lpRect: WinRect): Boolean
    fun FillRect(hDC: Pointer, lprc: WinRect, hbr: Pointer): Int
    fun IsZoomed(hWnd: Pointer): Boolean
    fun GetDpiForWindow(hWnd: Pointer): Int
    fun MonitorFromWindow(hWnd: Pointer, dwFlags: Int): Pointer?
    fun GetMonitorInfoW(hMonitor: Pointer, lpmi: MonitorInfo): Boolean
    fun EnumChildWindows(hWndParent: Pointer, lpEnumFunc: EnumChildWindowsProc, lParam: Pointer?): Boolean
    fun RegisterWindowMessageW(lpString: WString): Int
    fun SetPropW(hWnd: Pointer, lpString: WString, hData: Pointer?): Boolean
    fun RemovePropW(hWnd: Pointer, lpString: WString): Pointer?
    fun TrackMouseEvent(lpEventTrack: TrackMouseEventStruct): Boolean
    fun PostMessageW(hWnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Boolean
    fun SendMessageW(hWnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    fun GetDC(hWnd: Pointer?): Pointer?
    fun ReleaseDC(hWnd: Pointer?, hDC: Pointer): Int
    fun CreateIconIndirect(piconinfo: IconInfo): Pointer?
    fun DestroyIcon(hIcon: Pointer): Boolean
}

private interface ChromeDwmapi : StdCallLibrary {
    fun DwmExtendFrameIntoClientArea(hWnd: Pointer, pMarInset: DwmMargins): Int
    fun DwmSetWindowAttribute(hWnd: Pointer, dwAttribute: Int, pvAttribute: Pointer, cbAttribute: Int): Int
}

private interface ChromeShell32 : StdCallLibrary {
    fun SHAppBarMessage(dwMessage: Int, pData: AppBarData): Pointer?
}

private interface ChromeGdi32 : StdCallLibrary {
    fun CreateSolidBrush(color: Int): Pointer?
    fun CreateDIBSection(
        hdc: Pointer,
        pbmi: BitmapInfoHeader,
        usage: Int,
        ppvBits: PointerByReference,
        hSection: Pointer?,
        offset: Int,
    ): Pointer?
    fun CreateBitmap(nWidth: Int, nHeight: Int, nPlanes: Int, nBitCount: Int, lpBits: ByteArray): Pointer?
    fun DeleteObject(ho: Pointer): Boolean
}

private interface WndProc : StdCallLibrary.StdCallCallback {
    fun invoke(
        hWnd: Pointer?,
        uMsg: Int,
        wParam: Pointer?,
        lParam: Pointer?,
    ): Pointer?
}

private class WndProcHook(
    val hwnd: Pointer,
    val proc: WndProc,
    val prevRef: AtomicReference<Pointer?>,
)

private interface EnumChildWindowsProc : StdCallLibrary.StdCallCallback {
    fun invoke(hWnd: Pointer?, lParam: Pointer?): Boolean
}

internal class TrackMouseEventStruct : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var dwFlags: Int = 0
    @JvmField var hwndTrack: Pointer? = null
    @JvmField var dwHoverTime: Int = 0

    override fun getFieldOrder(): List<String> = listOf("cbSize", "dwFlags", "hwndTrack", "dwHoverTime")
}

internal class WinPoint : Structure() {
    @JvmField var x: Int = 0
    @JvmField var y: Int = 0

    override fun getFieldOrder(): List<String> = listOf("x", "y")
}

internal class WinRect : Structure() {
    @JvmField var left: Int = 0
    @JvmField var top: Int = 0
    @JvmField var right: Int = 0
    @JvmField var bottom: Int = 0

    override fun getFieldOrder(): List<String> = listOf("left", "top", "right", "bottom")
}

internal class MinMaxInfo(p: Pointer? = null) : Structure(p) {
    @JvmField var ptReserved: WinPoint = WinPoint()
    @JvmField var ptMaxSize: WinPoint = WinPoint()
    @JvmField var ptMaxPosition: WinPoint = WinPoint()
    @JvmField var ptMinTrackSize: WinPoint = WinPoint()
    @JvmField var ptMaxTrackSize: WinPoint = WinPoint()

    override fun getFieldOrder(): List<String> = listOf(
        "ptReserved",
        "ptMaxSize",
        "ptMaxPosition",
        "ptMinTrackSize",
        "ptMaxTrackSize",
    )
}

internal class MonitorInfo : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var rcMonitor: WinRect = WinRect()
    @JvmField var rcWork: WinRect = WinRect()
    @JvmField var dwFlags: Int = 0

    override fun getFieldOrder(): List<String> = listOf("cbSize", "rcMonitor", "rcWork", "dwFlags")
}

internal class DwmMargins(
    @JvmField var cxLeftWidth: Int = 0,
    @JvmField var cxRightWidth: Int = 0,
    @JvmField var cyTopHeight: Int = 0,
    @JvmField var cyBottomHeight: Int = 0,
) : Structure() {
    override fun getFieldOrder(): List<String> = listOf(
        "cxLeftWidth",
        "cxRightWidth",
        "cyTopHeight",
        "cyBottomHeight",
    )
}

internal class AppBarData : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var hWnd: Pointer? = null
    @JvmField var uCallbackMessage: Int = 0
    @JvmField var uEdge: Int = 0
    @JvmField var rc: WinRect = WinRect()
    @JvmField var lParam: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf(
        "cbSize",
        "hWnd",
        "uCallbackMessage",
        "uEdge",
        "rc",
        "lParam",
    )
}

/**
 * Installs native Win32 frame styling and message subclassing on the Compose Desktop `ComposeWindow`
 * and its child `HardwareLayer` (`SunAwtCanvas`) HWNDs so Windows handles Aero Snap, Snap Layouts,
 * DWM shadows, rounded corners, resize borders, and caption drag/system-menu behavior natively.
 */
class WindowsWindowChromeController {
    var isActive by mutableStateOf(false)
        private set
    var maxButtonHovered by mutableStateOf(false)
        private set
    var maxButtonPressed by mutableStateOf(false)
        private set

    @Volatile
    private var dragStartDp: Float = 0f

    @Volatile
    private var rawIsActive: Boolean = false

    @Volatile
    private var rawMaxButtonHovered: Boolean = false

    @Volatile
    private var rawMaxButtonPressed: Boolean = false

    @Volatile
    private var trackingNcMouseLeave: Boolean = false

    private val hookLock = Any()
    private val brushLock = Any()
    private val iconLock = Any()

    private var user32: ChromeUser32? = null
    private var dwmapi: ChromeDwmapi? = null
    private var shell32: ChromeShell32? = null
    private var gdi32: ChromeGdi32? = null
    private var customSmallIcon: Pointer? = null
    private var customBigIcon: Pointer? = null

    @Volatile
    private var targetWindow: Window? = null
    private var backgroundBrush: Pointer? = null
    private var backgroundBrushColorRef: Int = 0

    @Volatile
    private var frameHwnd: Pointer? = null

    @Volatile
    private var frameHook: WndProcHook? = null
    private val childHooks = ConcurrentHashMap<Long, WndProcHook>()
    private var taskbarButtonCreatedMsg: Int = 0
    private var singleInstanceTagged: Boolean = false

    private var onTaskbarButtonCreated: (() -> Unit)? = null
    private var onCommand: ((wParam: Pointer?, lParam: Pointer?) -> Boolean)? = null
    private var onCopyData: ((wParam: Pointer?, lParam: Pointer?) -> Boolean)? = null
    private var onNcDestroy: (() -> Unit)? = null

    fun setDragStartDp(dp: Float) {
        dragStartDp = dp.coerceAtLeast(0f)
    }

    internal fun frameHandle(): Pointer? = frameHwnd

    /**
     * Replaces the native Win32 small (titlebar) and big (taskbar / Alt-Tab) icons on the
     * currently attached frame HWND, destroying any previously installed custom HICON handles.
     */
    fun applyWindowIcons(smallIcon: BufferedImage, bigIcon: BufferedImage) {
        val hwnd = frameHwnd ?: return
        applyWindowIcons(hwnd, smallIcon, bigIcon)
    }

    /**
     * Replaces the native Win32 small (titlebar) and big (taskbar / Alt-Tab) icons on [hwnd],
     * destroying any previously installed custom HICON handles owned by this controller.
     */
    internal fun applyWindowIcons(hwnd: Pointer, smallIcon: BufferedImage, bigIcon: BufferedImage) {
        if (!usesIntegratedTitleBar()) return
        runCatching {
            synchronized(iconLock) {
                val u32 = user32 ?: Native.load("user32", ChromeUser32::class.java)
                val g32 = gdi32 ?: Native.load("gdi32", ChromeGdi32::class.java)

                val newSmall = createHIconFromImage(u32, g32, smallIcon)
                if (newSmall != null) {
                    u32.SendMessageW(hwnd, WM_SETICON, null, newSmall)
                    val previous = customSmallIcon
                    customSmallIcon = newSmall
                    if (previous != null) {
                        runCatching { u32.DestroyIcon(previous) }
                    }
                }

                val newBig = createHIconFromImage(u32, g32, bigIcon)
                if (newBig != null) {
                    u32.SendMessageW(hwnd, WM_SETICON, Pointer(ICON_BIG), newBig)
                    val previous = customBigIcon
                    customBigIcon = newBig
                    if (previous != null) {
                        runCatching { u32.DestroyIcon(previous) }
                    }
                }
            }
        }
    }

    private fun createHIconFromImage(
        u32: ChromeUser32,
        g32: ChromeGdi32,
        image: BufferedImage,
    ): Pointer? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val argb = if (image.type == BufferedImage.TYPE_INT_ARGB) {
            image
        } else {
            BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { converted ->
                val g = converted.createGraphics()
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                    g.drawImage(image, 0, 0, width, height, null)
                } finally {
                    g.dispose()
                }
            }
        }
        val pixels = argb.getRGB(0, 0, width, height, null, 0, width)
        val bmi = BitmapInfoHeader().apply {
            biSize = size()
            biWidth = width
            biHeight = -height // top-down DIB
            biPlanes = 1
            biBitCount = 32
            biCompression = 0
        }

        val hdc = u32.GetDC(null) ?: return null
        var hbmColor: Pointer? = null
        var hbmMask: Pointer? = null
        return try {
            val bitsRef = PointerByReference()
            hbmColor = g32.CreateDIBSection(hdc, bmi, DIB_RGB_COLORS, bitsRef, null, 0) ?: return null
            val bitsPtr = bitsRef.value ?: return null
            bitsPtr.write(0L, pixels, 0, pixels.size)

            val stride = ((width + 15) / 16) * 2
            val maskBytes = ByteArray(stride * height)
            hbmMask = g32.CreateBitmap(width, height, 1, 1, maskBytes) ?: return null

            val iconInfo = IconInfo().apply {
                fIcon = 1
                xHotspot = 0
                yHotspot = 0
                this.hbmMask = hbmMask
                this.hbmColor = hbmColor
            }
            u32.CreateIconIndirect(iconInfo)
        } finally {
            hbmColor?.let { runCatching { g32.DeleteObject(it) } }
            hbmMask?.let { runCatching { g32.DeleteObject(it) } }
            runCatching { u32.ReleaseDC(null, hdc) }
        }
    }

    internal fun install(
        window: Window,
        onTaskbarButtonCreated: (() -> Unit)? = null,
        onCommand: ((wParam: Pointer?, lParam: Pointer?) -> Boolean)? = null,
        onCopyData: ((wParam: Pointer?, lParam: Pointer?) -> Boolean)? = null,
        onNcDestroy: (() -> Unit)? = null,
    ): Boolean {
        if (!usesIntegratedTitleBar()) return false
        dispose()

        synchronized(hookLock) {
            this.onTaskbarButtonCreated = onTaskbarButtonCreated
            this.onCommand = onCommand
            this.onCopyData = onCopyData
            this.onNcDestroy = onNcDestroy
        }

        val installed = try {
            val u32 = Native.load("user32", ChromeUser32::class.java)
            val dwm = runCatching { Native.load("dwmapi", ChromeDwmapi::class.java) }.getOrNull()
            val sh32 = runCatching { Native.load("shell32", ChromeShell32::class.java) }.getOrNull()
            val g32 = runCatching { Native.load("gdi32", ChromeGdi32::class.java) }.getOrNull()

            val hwnd = Native.getWindowPointer(window)
            if (hwnd == null) {
                System.err.println("[WindowsWindowChrome] install failed: window HWND is null")
                false
            } else {
                val msgId = runCatching {
                    u32.RegisterWindowMessageW(WString("TaskbarButtonCreated"))
                }.getOrDefault(0)

                val hookInstalled = synchronized(hookLock) {
                    user32 = u32
                    dwmapi = dwm
                    shell32 = sh32
                    synchronized(brushLock) {
                        gdi32 = g32
                    }
                    targetWindow = window
                    frameHwnd = hwnd
                    taskbarButtonCreatedMsg = msgId

                    val hook = installWndProcHook(u32, hwnd) { prevRef ->
                        createFrameWndProc(u32, prevRef)
                    }
                    if (hook == null) {
                        false
                    } else {
                        frameHook = hook
                        true
                    }
                }

                if (!hookInstalled) {
                    System.err.println("[WindowsWindowChrome] install failed: SetWindowLongPtrW(GWLP_WNDPROC) failed for frame HWND")
                    false
                } else {
                    // Subclass child HardwareLayer (SunAwtCanvas) windows before/after frame style change.
                    syncChildSubclasses()

                    dwm?.let {
                        runCatching {
                            val darkMode = IntByReference(if (isDarkColor(window.background)) 1 else 0)
                            it.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, darkMode.pointer, 4)
                        }
                    }

                    ensureFrameStyle(u32, hwnd, forceFrameChanged = true)

                    dwm?.let {
                        runCatching { it.DwmExtendFrameIntoClientArea(hwnd, DwmMargins(0, 0, 0, 1)) }
                        runCatching {
                            val cornerPref = IntByReference(DWMWCP_ROUND)
                            it.DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, cornerPref.pointer, 4)
                        }
                    }

                    val tagged = runCatching {
                        u32.SetPropW(hwnd, WString(WINDOWS_SINGLE_INSTANCE_PROP), Pointer(1L))
                    }.getOrDefault(false)
                    synchronized(hookLock) {
                        if (frameHwnd === hwnd) {
                            singleInstanceTagged = tagged
                        }
                    }

                    // Re-scan child HWNDs once Skiko finishes attaching its canvas.
                    SwingUtilities.invokeLater {
                        if (frameHwnd === hwnd) syncChildSubclasses()
                    }
                    true
                }
            }
        } catch (t: Throwable) {
            System.err.println("[WindowsWindowChrome] install failed: ${t.message ?: t::class.simpleName}")
            false
        }

        if (!installed) {
            dispose()
            return false
        }

        setActiveState(true)
        return true
    }

    fun dispose() {
        setActiveState(false)
        trackingNcMouseLeave = false
        updateMaxButtonState(hovered = false, pressed = false)

        var hwndToUntag: Pointer? = null
        var u32ToUntag: ChromeUser32? = null
        var u32ForIcons: ChromeUser32? = null

        synchronized(hookLock) {
            val hwnd = frameHwnd
            val u32 = user32
            u32ForIcons = u32

            if (hwnd != null && u32 != null && singleInstanceTagged) {
                hwndToUntag = hwnd
                u32ToUntag = u32
            }
            singleInstanceTagged = false

            if (u32 != null) {
                for (key in childHooks.keys.toList()) {
                    childHooks.remove(key)?.let { unhookWndProc(u32, it) }
                }
                val currentFrameHook = frameHook
                frameHook = null
                if (currentFrameHook != null) {
                    unhookWndProc(u32, currentFrameHook)
                }
            } else {
                childHooks.clear()
                frameHook = null
            }

            frameHwnd = null
            targetWindow = null
            user32 = null
            dwmapi = null
            shell32 = null
            taskbarButtonCreatedMsg = 0
            onTaskbarButtonCreated = null
            onCommand = null
            onCopyData = null
            onNcDestroy = null
        }

        synchronized(iconLock) {
            val oldSmall = customSmallIcon
            val oldBig = customBigIcon
            customSmallIcon = null
            customBigIcon = null
            if (oldSmall != null || oldBig != null) {
                val u32 = u32ForIcons ?: runCatching { Native.load("user32", ChromeUser32::class.java) }.getOrNull()
                if (u32 != null) {
                    oldSmall?.let { runCatching { u32.DestroyIcon(it) } }
                    oldBig?.let { runCatching { u32.DestroyIcon(it) } }
                }
            }
        }

        synchronized(brushLock) {
            val g32 = gdi32
            val brush = backgroundBrush
            backgroundBrush = null
            backgroundBrushColorRef = 0
            if (brush != null && g32 != null) {
                runCatching { g32.DeleteObject(brush) }
            }
            gdi32 = null
        }

        val hwnd = hwndToUntag
        val u32 = u32ToUntag
        if (hwnd != null && u32 != null) {
            runCatching { u32.RemovePropW(hwnd, WString(WINDOWS_SINGLE_INSTANCE_PROP)) }
        }
    }

    private fun setActiveState(active: Boolean) {
        rawIsActive = active
        if (SwingUtilities.isEventDispatchThread()) {
            isActive = rawIsActive
        } else {
            SwingUtilities.invokeLater {
                isActive = rawIsActive
            }
        }
    }

    private fun updateMaxButtonState(hovered: Boolean, pressed: Boolean) {
        if (rawMaxButtonHovered == hovered && rawMaxButtonPressed == pressed) return
        rawMaxButtonHovered = hovered
        rawMaxButtonPressed = pressed
        if (SwingUtilities.isEventDispatchThread()) {
            maxButtonHovered = rawMaxButtonHovered
            maxButtonPressed = rawMaxButtonPressed
        } else {
            SwingUtilities.invokeLater {
                maxButtonHovered = rawMaxButtonHovered
                maxButtonPressed = rawMaxButtonPressed
            }
        }
    }

    private fun ensureFrameStyle(
        u32: ChromeUser32,
        hwnd: Pointer,
        forceFrameChanged: Boolean = false,
    ) {
        val oldStylePtr = u32.GetWindowLongPtrW(hwnd, GWL_STYLE)
        val oldStyle = oldStylePtr?.let { Pointer.nativeValue(it).toInt() } ?: 0
        val newStyle = (oldStyle and WS_POPUP.inv()) or
            WS_CAPTION or
            WS_THICKFRAME or
            WS_MAXIMIZEBOX or
            WS_MINIMIZEBOX or
            WS_SYSMENU
        if (forceFrameChanged || newStyle != oldStyle) {
            u32.SetWindowLongPtrW(hwnd, GWL_STYLE, Pointer(newStyle.toLong() and 0xFFFFFFFFL))
            u32.SetWindowPos(
                hwnd,
                null,
                0,
                0,
                0,
                0,
                SWP_FRAMECHANGED or SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE,
            )
        }
    }

    private fun installWndProcHook(
        u32: ChromeUser32,
        hwnd: Pointer,
        procFactory: (AtomicReference<Pointer?>) -> WndProc,
    ): WndProcHook? {
        val initialPrev = u32.GetWindowLongPtrW(hwnd, GWLP_WNDPROC) ?: return null
        val prevRef = AtomicReference<Pointer?>(initialPrev)
        val proc = procFactory(prevRef)
        val returnedPrev = u32.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, proc) ?: return null
        prevRef.set(returnedPrev)
        return WndProcHook(hwnd = hwnd, proc = proc, prevRef = prevRef)
    }

    private fun unhookWndProc(u32: ChromeUser32, hook: WndProcHook) {
        val prev = hook.prevRef.get() ?: return
        runCatching { u32.SetWindowLongPtrW(hook.hwnd, GWLP_WNDPROC, prev) }
    }

    private fun callPrev(
        u32: ChromeUser32,
        prev: Pointer?,
        hWnd: Pointer?,
        uMsg: Int,
        wParam: Pointer?,
        lParam: Pointer?,
    ): Pointer? = if (prev != null && hWnd != null) {
        u32.CallWindowProcW(prev, hWnd, uMsg, wParam, lParam)
    } else {
        u32.DefWindowProcW(hWnd, uMsg, wParam, lParam)
    }

    private fun syncChildSubclasses() {
        val hwnd: Pointer
        val u32: ChromeUser32
        synchronized(hookLock) {
            hwnd = frameHwnd ?: return
            u32 = user32 ?: return
        }

        val discovered = ArrayList<Pointer>(4)
        val enumProc = object : EnumChildWindowsProc {
            override fun invoke(hWnd: Pointer?, lParam: Pointer?): Boolean {
                if (hWnd != null) discovered.add(hWnd)
                return true
            }
        }
        runCatching { u32.EnumChildWindows(hwnd, enumProc, null) }

        for (child in discovered) {
            val key = Pointer.nativeValue(child)
            if (key == 0L) continue
            synchronized(hookLock) {
                if (frameHwnd === hwnd && !childHooks.containsKey(key)) {
                    val hook = installWndProcHook(u32, child) { prevRef ->
                        createChildWndProc(u32, key, prevRef)
                    }
                    if (hook != null) {
                        childHooks[key] = hook
                    }
                }
            }
        }
    }

    private fun createChildWndProc(
        u32: ChromeUser32,
        childKey: Long,
        prevRef: AtomicReference<Pointer?>,
    ): WndProc = object : WndProc {
        override fun invoke(
            hWnd: Pointer?,
            uMsg: Int,
            wParam: Pointer?,
            lParam: Pointer?,
        ): Pointer? {
            when (uMsg) {
                WM_ERASEBKGND -> {
                    if (hWnd != null && handleEraseBkgnd(u32, hWnd, wParam)) {
                        return Pointer(1L)
                    }
                }
                WM_NCHITTEST -> {
                    val parentHwnd = frameHwnd
                    if (parentHwnd != null) {
                        val (screenX, screenY) = unpackSignedScreenCoords(lParam)
                        val hit = computeHitTestForWindow(u32, parentHwnd, screenX, screenY)
                        if (hit != HTCLIENT && hit != HTNOWHERE) {
                            return Pointer(HTTRANSPARENT.toLong())
                        }
                    }
                }
                WM_MOUSEMOVE -> {
                    if (rawMaxButtonHovered || rawMaxButtonPressed) {
                        updateMaxButtonState(hovered = false, pressed = false)
                    }
                }
                WM_NCDESTROY -> {
                    synchronized(hookLock) {
                        childHooks.remove(childKey)?.let { unhookWndProc(u32, it) }
                    }
                }
            }
            return callPrev(u32, prevRef.get(), hWnd, uMsg, wParam, lParam)
        }
    }

    private fun ensureTrackNcMouseLeave(u32: ChromeUser32, hWnd: Pointer) {
        if (trackingNcMouseLeave) return
        val tme = TrackMouseEventStruct().apply {
            cbSize = size()
            dwFlags = TME_NONCLIENT or TME_LEAVE
            hwndTrack = hWnd
            dwHoverTime = 0
        }
        if (runCatching { u32.TrackMouseEvent(tme) }.getOrDefault(false)) {
            trackingNcMouseLeave = true
        }
    }

    private fun createFrameWndProc(
        u32: ChromeUser32,
        prevRef: AtomicReference<Pointer?>,
    ): WndProc = object : WndProc {
        override fun invoke(
            hWnd: Pointer?,
            uMsg: Int,
            wParam: Pointer?,
            lParam: Pointer?,
        ): Pointer? {
            val prev = prevRef.get()
            if (hWnd == null) return callPrev(u32, prev, hWnd, uMsg, wParam, lParam)

            if (taskbarButtonCreatedMsg != 0 && uMsg == taskbarButtonCreatedMsg) {
                runCatching { onTaskbarButtonCreated?.invoke() }
                return callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
            }

            return when (uMsg) {
                WM_ERASEBKGND -> {
                    if (handleEraseBkgnd(u32, hWnd, wParam)) {
                        Pointer(1L)
                    } else {
                        callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_NCCALCSIZE -> {
                    if (wParam != null && Pointer.nativeValue(wParam) != 0L) {
                        // Return 0 without trimming rgrc[0] so AWT insets stay 0.
                        Pointer(0L)
                    } else {
                        callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_GETMINMAXINFO -> {
                    val res = callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    if (lParam != null) {
                        applyMinMaxInfo(u32, hWnd, lParam)
                    }
                    res
                }
                WM_NCHITTEST -> {
                    if (childHooks.isEmpty()) {
                        syncChildSubclasses()
                    }
                    val (screenX, screenY) = unpackSignedScreenCoords(lParam)
                    Pointer(computeHitTestForWindow(u32, hWnd, screenX, screenY).toLong())
                }
                WM_NCMOUSEMOVE -> {
                    val hitTest = wParam?.let { Pointer.nativeValue(it).toInt() } ?: 0
                    if (hitTest == HTMAXBUTTON) {
                        updateMaxButtonState(hovered = true, pressed = rawMaxButtonPressed)
                        ensureTrackNcMouseLeave(u32, hWnd)
                    } else {
                        updateMaxButtonState(hovered = false, pressed = false)
                    }
                    callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_NCMOUSELEAVE -> {
                    trackingNcMouseLeave = false
                    updateMaxButtonState(hovered = false, pressed = false)
                    callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_NCLBUTTONDOWN -> {
                    val hitTest = wParam?.let { Pointer.nativeValue(it).toInt() } ?: 0
                    if (hitTest == HTMAXBUTTON) {
                        updateMaxButtonState(hovered = true, pressed = true)
                        ensureTrackNcMouseLeave(u32, hWnd)
                        Pointer(0L)
                    } else {
                        callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_NCLBUTTONDBLCLK -> {
                    val hitTest = wParam?.let { Pointer.nativeValue(it).toInt() } ?: 0
                    if (hitTest == HTMAXBUTTON) {
                        Pointer(0L)
                    } else {
                        callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_NCLBUTTONUP -> {
                    val hitTest = wParam?.let { Pointer.nativeValue(it).toInt() } ?: 0
                    if (hitTest == HTMAXBUTTON) {
                        val wasPressed = rawMaxButtonPressed
                        updateMaxButtonState(hovered = rawMaxButtonHovered, pressed = false)
                        if (wasPressed) {
                            val sysCmd = if (u32.IsZoomed(hWnd)) SC_RESTORE else SC_MAXIMIZE
                            u32.PostMessageW(hWnd, WM_SYSCOMMAND, Pointer(sysCmd.toLong()), null)
                        }
                        Pointer(0L)
                    } else {
                        if (rawMaxButtonPressed) {
                            updateMaxButtonState(hovered = rawMaxButtonHovered, pressed = false)
                        }
                        callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_NCXBUTTONDOWN, WM_APPCOMMAND -> {
                    when (
                        val action = classifyWin32MouseNavMessage(
                            uMsg = uMsg,
                            wParamValue = wParam?.let(Pointer::nativeValue) ?: 0L,
                            lParamValue = lParam?.let(Pointer::nativeValue) ?: 0L,
                        )
                    ) {
                        is Win32MouseNavAction.Dispatch -> if (PlatformMouseNavHooks.hasHandlers()) {
                            PlatformMouseNavHooks.dispatch(action.direction)
                            Pointer(1L)
                        } else {
                            callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                        }
                        Win32MouseNavAction.ConsumeOnly -> if (PlatformMouseNavHooks.hasHandlers()) {
                            Pointer(1L)
                        } else {
                            callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                        }
                        null -> callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_NCXBUTTONUP -> {
                    val xButton = wParam?.let { ((Pointer.nativeValue(it) ushr 16) and 0xFFFFL).toInt() } ?: 0
                    if ((xButton == XBUTTON1 || xButton == XBUTTON2) && PlatformMouseNavHooks.hasHandlers()) {
                        Pointer(1L)
                    } else {
                        callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_ACTIVATE -> {
                    val activeFlag = wParam?.let { Pointer.nativeValue(it).toInt() and 0xFFFF } ?: 0
                    if (activeFlag == 0 && (rawMaxButtonHovered || rawMaxButtonPressed)) {
                        trackingNcMouseLeave = false
                        updateMaxButtonState(hovered = false, pressed = false)
                    }
                    callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_MOUSEMOVE, WM_CAPTURECHANGED, WM_CANCELMODE -> {
                    if (rawMaxButtonHovered || rawMaxButtonPressed) {
                        updateMaxButtonState(hovered = false, pressed = false)
                    }
                    callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_PARENTNOTIFY -> {
                    val event = wParam?.let { Pointer.nativeValue(it).toInt() and 0xFFFF } ?: 0
                    if (event == WM_CREATE) {
                        syncChildSubclasses()
                    }
                    callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_SHOWWINDOW -> {
                    if (wParam != null && Pointer.nativeValue(wParam) != 0L) {
                        ensureFrameStyle(u32, hWnd)
                    }
                    syncChildSubclasses()
                    callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_COMMAND -> {
                    val handled = runCatching { onCommand?.invoke(wParam, lParam) == true }.getOrDefault(false)
                    if (handled) Pointer(0L) else callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_COPYDATA -> {
                    val handled = runCatching { onCopyData?.invoke(wParam, lParam) == true }.getOrDefault(false)
                    if (handled) Pointer(1L) else callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                }
                WM_NCDESTROY -> {
                    val destroyCb: (() -> Unit)?
                    synchronized(hookLock) {
                        destroyCb = onNcDestroy
                        val removedFrame = frameHook
                        frameHook = null
                        if (removedFrame != null) {
                            unhookWndProc(u32, removedFrame)
                        }
                    }
                    val res = callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
                    runCatching { destroyCb?.invoke() }
                    dispose()
                    res
                }
                else -> callPrev(u32, prev, hWnd, uMsg, wParam, lParam)
            }
        }
    }

    private fun computeHitTestForWindow(
        u32: ChromeUser32,
        hwnd: Pointer,
        screenX: Int,
        screenY: Int,
    ): Int {
        val rect = WinRect()
        if (!u32.GetWindowRect(hwnd, rect)) return HTCLIENT
        val zoomed = u32.IsZoomed(hwnd)
        val dpiScale = getDpiScale(u32, hwnd)
        return classifyWindowHitTest(
            screenX = screenX,
            screenY = screenY,
            winLeft = rect.left,
            winTop = rect.top,
            winRight = rect.right,
            winBottom = rect.bottom,
            isZoomed = zoomed,
            dpiScale = dpiScale,
            dragStartDp = dragStartDp,
        )
    }

    private fun applyMinMaxInfo(u32: ChromeUser32, hwnd: Pointer, lParam: Pointer) {
        val mmi = MinMaxInfo(lParam)
        mmi.read()

        val dpiScale = getDpiScale(u32, hwnd)
        val minWidth = (360f * dpiScale).roundToInt()
        val minHeight = (420f * dpiScale).roundToInt()
        mmi.ptMinTrackSize.x = maxOf(mmi.ptMinTrackSize.x, minWidth)
        mmi.ptMinTrackSize.y = maxOf(mmi.ptMinTrackSize.y, minHeight)

        val hMon = u32.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST)
        if (hMon != null) {
            val mi = MonitorInfo().apply { cbSize = size() }
            if (u32.GetMonitorInfoW(hMon, mi)) {
                val monRect = WindowPixelRect(
                    mi.rcMonitor.left,
                    mi.rcMonitor.top,
                    mi.rcMonitor.right,
                    mi.rcMonitor.bottom,
                )
                val workRect = WindowPixelRect(
                    mi.rcWork.left,
                    mi.rcWork.top,
                    mi.rcWork.right,
                    mi.rcWork.bottom,
                )
                val autoHideEdge = if (workRect == monRect) queryAutoHideEdge(monRect) else null
                val bounds = computeMaximizedBounds(monRect, workRect, autoHideEdge)
                mmi.ptMaxPosition.x = bounds.posX
                mmi.ptMaxPosition.y = bounds.posY
                mmi.ptMaxSize.x = bounds.width
                mmi.ptMaxSize.y = bounds.height
            }
        }
        mmi.write()
    }

    private fun queryAutoHideEdge(monitor: WindowPixelRect): Int? {
        val sh32 = shell32 ?: return null
        val stateData = AppBarData().apply { cbSize = size() }
        val statePtr = runCatching { sh32.SHAppBarMessage(ABM_GETSTATE, stateData) }.getOrNull()
        val stateVal = statePtr?.let { Pointer.nativeValue(it) } ?: 0L
        if ((stateVal and ABS_AUTOHIDE.toLong()) == 0L) return null

        val posData = AppBarData().apply { cbSize = size() }
        val posOk = runCatching { sh32.SHAppBarMessage(ABM_GETTASKBARPOS, posData) }.getOrNull()
        if (posOk == null || Pointer.nativeValue(posOk) == 0L) return null

        val bar = posData.rc
        val overlapsMonitor = bar.left < monitor.right &&
            bar.right > monitor.left &&
            bar.top < monitor.bottom &&
            bar.bottom > monitor.top
        return if (overlapsMonitor) posData.uEdge else null
    }

    private fun handleEraseBkgnd(
        u32: ChromeUser32,
        hWnd: Pointer,
        wParam: Pointer?,
    ): Boolean {
        if (wParam == null) return false
        val rect = WinRect()
        if (!u32.GetClientRect(hWnd, rect)) return false
        val colorRef = toColorRef(targetWindow?.background)
        synchronized(brushLock) {
            val g32 = gdi32 ?: return false
            val brush = getOrCreateBackgroundBrushLocked(g32, colorRef) ?: return false
            return runCatching { u32.FillRect(wParam, rect, brush) != 0 }.getOrDefault(false)
        }
    }

    private fun getOrCreateBackgroundBrushLocked(g32: ChromeGdi32, colorRef: Int): Pointer? {
        val existing = backgroundBrush
        if (existing != null && backgroundBrushColorRef == colorRef) {
            return existing
        }
        if (existing != null) {
            runCatching { g32.DeleteObject(existing) }
            backgroundBrush = null
        }
        val created = runCatching { g32.CreateSolidBrush(colorRef) }.getOrNull()
        if (created != null) {
            backgroundBrush = created
            backgroundBrushColorRef = colorRef
        }
        return created
    }

    private fun getDpiScale(u32: ChromeUser32, hwnd: Pointer): Float {
        val dpi = runCatching { u32.GetDpiForWindow(hwnd) }.getOrDefault(96)
        return if (dpi > 0) dpi / 96f else 1f
    }
}

private const val GWLP_WNDPROC = -4
private const val GWL_STYLE = -16
private const val WS_POPUP = 0x80000000.toInt()
private const val WS_CAPTION = 0x00C00000
private const val WS_THICKFRAME = 0x00040000
private const val WS_MAXIMIZEBOX = 0x00010000
private const val WS_MINIMIZEBOX = 0x00020000
private const val WS_SYSMENU = 0x00080000

private const val SWP_NOSIZE = 0x0001
private const val SWP_NOMOVE = 0x0002
private const val SWP_NOZORDER = 0x0004
private const val SWP_NOACTIVATE = 0x0010
private const val SWP_FRAMECHANGED = 0x0020

private fun isDarkColor(color: Color?): Boolean {
    if (color == null) return true
    val luminance = 0.299 * color.red + 0.587 * color.green + 0.114 * color.blue
    return luminance < 128.0
}

private fun toColorRef(color: Color?): Int {
    if (color == null) return 0x00000000
    return ((color.blue and 0xFF) shl 16) or
        ((color.green and 0xFF) shl 8) or
        (color.red and 0xFF)
}

private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
private const val DWMWCP_ROUND = 2

private const val MONITOR_DEFAULTTONEAREST = 2

private const val ABM_GETSTATE = 0x00000004
private const val ABM_GETTASKBARPOS = 0x00000005
private const val ABS_AUTOHIDE = 0x00000001

private const val WM_CREATE = 0x0001
private const val WM_ACTIVATE = 0x0006
private const val WM_ERASEBKGND = 0x0014
private const val WM_SHOWWINDOW = 0x0018
private const val WM_CANCELMODE = 0x001F
private const val WM_GETMINMAXINFO = 0x0024
internal const val WM_COPYDATA = 0x004A
private const val WM_SETICON = 0x0080
private const val WM_NCDESTROY = 0x0082
private const val WM_NCCALCSIZE = 0x0083
private const val ICON_BIG = 1L
private const val DIB_RGB_COLORS = 0
private const val WM_NCHITTEST = 0x0084
private const val WM_NCMOUSEMOVE = 0x00A0
private const val WM_NCLBUTTONDOWN = 0x00A1
private const val WM_NCLBUTTONUP = 0x00A2
private const val WM_NCLBUTTONDBLCLK = 0x00A3
internal const val WM_NCXBUTTONDOWN = 0x00AB
internal const val WM_NCXBUTTONUP = 0x00AC
internal const val WM_COMMAND = 0x0111
private const val WM_SYSCOMMAND = 0x0112
private const val WM_MOUSEMOVE = 0x0200
private const val WM_PARENTNOTIFY = 0x0210
private const val WM_CAPTURECHANGED = 0x0215
private const val WM_NCMOUSELEAVE = 0x02A2
internal const val WM_APPCOMMAND = 0x0319

internal const val XBUTTON1 = 0x0001
internal const val XBUTTON2 = 0x0002
private const val APPCOMMAND_MASK = 0x0FFFL
private const val APPCOMMAND_DEVICE_MASK = 0xF000L
internal const val FAPPCOMMAND_KEY = 0x0000
internal const val FAPPCOMMAND_OEM = 0x1000
internal const val FAPPCOMMAND_MOUSE = 0x8000
internal const val APPCOMMAND_BROWSER_BACKWARD = 1
internal const val APPCOMMAND_BROWSER_FORWARD = 2

internal sealed interface Win32MouseNavAction {
    data class Dispatch(val direction: MouseNavDirection) : Win32MouseNavAction
    data object ConsumeOnly : Win32MouseNavAction
}

internal fun classifyWin32MouseNavMessage(
    uMsg: Int,
    wParamValue: Long,
    lParamValue: Long,
): Win32MouseNavAction? = when (uMsg) {
    WM_NCXBUTTONDOWN -> when (((wParamValue ushr 16) and 0xFFFFL).toInt()) {
        XBUTTON1 -> Win32MouseNavAction.Dispatch(MouseNavDirection.Back)
        XBUTTON2 -> Win32MouseNavAction.Dispatch(MouseNavDirection.Forward)
        else -> null
    }
    WM_APPCOMMAND -> {
        val hiWord = lParamValue ushr 16
        val direction = when ((hiWord and APPCOMMAND_MASK).toInt()) {
            APPCOMMAND_BROWSER_BACKWARD -> MouseNavDirection.Back
            APPCOMMAND_BROWSER_FORWARD -> MouseNavDirection.Forward
            else -> null
        }
        if (direction == null) {
            null
        } else {
            val device = (hiWord and APPCOMMAND_DEVICE_MASK).toInt()
            // Client-area mouse clicks are handled by AWT and title-bar clicks by WM_NCXBUTTONDOWN;
            // DefWindowProc translates WM_XBUTTONUP into WM_APPCOMMAND with FAPPCOMMAND_MOUSE.
            if (device == FAPPCOMMAND_MOUSE) {
                Win32MouseNavAction.ConsumeOnly
            } else {
                Win32MouseNavAction.Dispatch(direction)
            }
        }
    }
    else -> null
}

private const val SC_MAXIMIZE = 0xF030
private const val SC_RESTORE = 0xF120
private const val TME_LEAVE = 0x00000002
private const val TME_NONCLIENT = 0x00000010
