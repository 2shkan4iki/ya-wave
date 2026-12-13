package com.yawave.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

internal const val HTNOWHERE = 0
internal const val HTCLIENT = 1
internal const val HTCAPTION = 2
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
    val dragStartPx = (dragStartDp.coerceAtLeast(0f) * scale).roundToInt()
    val dragEndPx = (width - captionButtonsWidthPx).coerceAtLeast(dragStartPx)

    if (y in 0 until titleBarHeightPx && x in dragStartPx until dragEndPx) {
        return HTCAPTION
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
    fun IsZoomed(hWnd: Pointer): Boolean
    fun GetDpiForWindow(hWnd: Pointer): Int
    fun MonitorFromWindow(hWnd: Pointer, dwFlags: Int): Pointer?
    fun GetMonitorInfoW(hMonitor: Pointer, lpmi: MonitorInfo): Boolean
    fun EnumChildWindows(hWndParent: Pointer, lpEnumFunc: EnumChildWindowsProc, lParam: Pointer?): Boolean
    fun RegisterWindowMessageW(lpString: WString): Int
    fun SetPropW(hWnd: Pointer, lpString: WString, hData: Pointer?): Boolean
    fun RemovePropW(hWnd: Pointer, lpString: WString): Pointer?
}

private interface ChromeComctl32 : StdCallLibrary {
    fun SetWindowSubclass(
        hWnd: Pointer,
        pfnSubclass: SubclassProc,
        uIdSubclass: Pointer?,
        dwRefData: Pointer?,
    ): Boolean
    fun RemoveWindowSubclass(
        hWnd: Pointer,
        pfnSubclass: SubclassProc,
        uIdSubclass: Pointer?,
    ): Boolean
    fun DefSubclassProc(
        hWnd: Pointer?,
        uMsg: Int,
        wParam: Pointer?,
        lParam: Pointer?,
    ): Pointer?
}

private interface ChromeDwmapi : StdCallLibrary {
    fun DwmExtendFrameIntoClientArea(hWnd: Pointer, pMarInset: DwmMargins): Int
    fun DwmSetWindowAttribute(hWnd: Pointer, dwAttribute: Int, pvAttribute: Pointer, cbAttribute: Int): Int
}

private interface ChromeShell32 : StdCallLibrary {
    fun SHAppBarMessage(dwMessage: Int, pData: AppBarData): Pointer?
}

private interface SubclassProc : StdCallLibrary.StdCallCallback {
    fun invoke(
        hWnd: Pointer?,
        uMsg: Int,
        wParam: Pointer?,
        lParam: Pointer?,
        uIdSubclass: Pointer?,
        dwRefData: Pointer?,
    ): Pointer?
}

private interface EnumChildWindowsProc : StdCallLibrary.StdCallCallback {
    fun invoke(hWnd: Pointer?, lParam: Pointer?): Boolean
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

    @Volatile
    private var dragStartDp: Float = 0f

    private var user32: ChromeUser32? = null
    private var comctl32: ChromeComctl32? = null
    private var dwmapi: ChromeDwmapi? = null
    private var shell32: ChromeShell32? = null

    private var frameHwnd: Pointer? = null
    private var frameSubclassProc: SubclassProc? = null
    private val childSubclasses = HashMap<Long, Pair<Pointer, SubclassProc>>()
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

    internal fun install(
        window: Window,
        onTaskbarButtonCreated: (() -> Unit)? = null,
        onCommand: ((wParam: Pointer?, lParam: Pointer?) -> Boolean)? = null,
        onCopyData: ((wParam: Pointer?, lParam: Pointer?) -> Boolean)? = null,
        onNcDestroy: (() -> Unit)? = null,
    ): Boolean {
        if (!usesIntegratedTitleBar()) return false
        dispose()

        this.onTaskbarButtonCreated = onTaskbarButtonCreated
        this.onCommand = onCommand
        this.onCopyData = onCopyData
        this.onNcDestroy = onNcDestroy

        val installed = runCatching {
            val u32 = Native.load("user32", ChromeUser32::class.java)
            val cc32 = Native.load("comctl32", ChromeComctl32::class.java)
            val dwm = runCatching { Native.load("dwmapi", ChromeDwmapi::class.java) }.getOrNull()
            val sh32 = runCatching { Native.load("shell32", ChromeShell32::class.java) }.getOrNull()

            val hwnd = Native.getWindowPointer(window) ?: return@runCatching false
            user32 = u32
            comctl32 = cc32
            dwmapi = dwm
            shell32 = sh32
            frameHwnd = hwnd
            taskbarButtonCreatedMsg = runCatching {
                u32.RegisterWindowMessageW(WString("TaskbarButtonCreated"))
            }.getOrDefault(0)

            val proc = createFrameSubclassProc(u32, cc32)
            if (!cc32.SetWindowSubclass(hwnd, proc, SUBCLASS_ID, null)) {
                return@runCatching false
            }
            frameSubclassProc = proc

            // Subclass child HardwareLayer (SunAwtCanvas) windows before/after frame style change.
            syncChildSubclasses()

            val oldStylePtr = u32.GetWindowLongPtrW(hwnd, GWL_STYLE)
            val oldStyle = oldStylePtr?.let { Pointer.nativeValue(it).toInt() } ?: 0
            val newStyle = (oldStyle and WS_POPUP.inv()) or
                WS_CAPTION or
                WS_THICKFRAME or
                WS_MAXIMIZEBOX or
                WS_MINIMIZEBOX or
                WS_SYSMENU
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

            dwm?.let {
                runCatching { it.DwmExtendFrameIntoClientArea(hwnd, DwmMargins(0, 0, 0, 1)) }
                runCatching {
                    val cornerPref = IntByReference(DWMWCP_ROUND)
                    it.DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, cornerPref.pointer, 4)
                }
            }

            singleInstanceTagged = runCatching {
                u32.SetPropW(hwnd, WString(WINDOWS_SINGLE_INSTANCE_PROP), Pointer(1L))
            }.getOrDefault(false)

            // Re-scan child HWNDs once Skiko finishes attaching its canvas.
            SwingUtilities.invokeLater {
                if (frameHwnd === hwnd) syncChildSubclasses()
            }
            true
        }.getOrDefault(false)

        if (!installed) {
            dispose()
            return false
        }

        isActive = true
        return true
    }

    fun dispose() {
        isActive = false
        val hwnd = frameHwnd
        val u32 = user32
        val cc32 = comctl32

        if (hwnd != null && u32 != null && singleInstanceTagged) {
            runCatching { u32.RemovePropW(hwnd, WString(WINDOWS_SINGLE_INSTANCE_PROP)) }
        }
        singleInstanceTagged = false

        if (cc32 != null) {
            for ((_, pair) in childSubclasses) {
                runCatching { cc32.RemoveWindowSubclass(pair.first, pair.second, SUBCLASS_ID) }
            }
            val frameProc = frameSubclassProc
            if (hwnd != null && frameProc != null) {
                runCatching { cc32.RemoveWindowSubclass(hwnd, frameProc, SUBCLASS_ID) }
            }
        }

        childSubclasses.clear()
        frameSubclassProc = null
        frameHwnd = null
        user32 = null
        comctl32 = null
        dwmapi = null
        shell32 = null
        taskbarButtonCreatedMsg = 0
        onTaskbarButtonCreated = null
        onCommand = null
        onCopyData = null
        onNcDestroy = null
    }

    private fun syncChildSubclasses() {
        val hwnd = frameHwnd ?: return
        val u32 = user32 ?: return
        val cc32 = comctl32 ?: return

        val discovered = ArrayList<Pointer>(4)
        val enumProc = object : EnumChildWindowsProc {
            override fun invoke(childHwnd: Pointer?, lParam: Pointer?): Boolean {
                if (childHwnd != null) discovered.add(childHwnd)
                return true
            }
        }
        runCatching { u32.EnumChildWindows(hwnd, enumProc, null) }

        for (child in discovered) {
            val key = Pointer.nativeValue(child)
            if (key == 0L || childSubclasses.containsKey(key)) continue
            val childProc = createChildSubclassProc(u32, cc32, key)
            if (cc32.SetWindowSubclass(child, childProc, SUBCLASS_ID, null)) {
                childSubclasses[key] = child to childProc
            }
        }
    }

    private fun createChildSubclassProc(
        u32: ChromeUser32,
        cc32: ChromeComctl32,
        childKey: Long,
    ): SubclassProc = object : SubclassProc {
        override fun invoke(
            hWnd: Pointer?,
            uMsg: Int,
            wParam: Pointer?,
            lParam: Pointer?,
            uIdSubclass: Pointer?,
            dwRefData: Pointer?,
        ): Pointer? {
            when (uMsg) {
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
                WM_NCDESTROY -> {
                    val removed = childSubclasses.remove(childKey)
                    if (removed != null) {
                        runCatching { cc32.RemoveWindowSubclass(removed.first, removed.second, SUBCLASS_ID) }
                    }
                }
            }
            return cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
        }
    }

    private fun createFrameSubclassProc(
        u32: ChromeUser32,
        cc32: ChromeComctl32,
    ): SubclassProc = object : SubclassProc {
        override fun invoke(
            hWnd: Pointer?,
            uMsg: Int,
            wParam: Pointer?,
            lParam: Pointer?,
            uIdSubclass: Pointer?,
            dwRefData: Pointer?,
        ): Pointer? {
            if (hWnd == null) return cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)

            if (taskbarButtonCreatedMsg != 0 && uMsg == taskbarButtonCreatedMsg) {
                runCatching { onTaskbarButtonCreated?.invoke() }
                return cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
            }

            return when (uMsg) {
                WM_NCCALCSIZE -> {
                    if (wParam != null && Pointer.nativeValue(wParam) != 0L) {
                        // Return 0 without trimming rgrc[0] so AWT insets stay 0.
                        Pointer(0L)
                    } else {
                        cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                    }
                }
                WM_GETMINMAXINFO -> {
                    val res = cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                    if (lParam != null) {
                        applyMinMaxInfo(u32, hWnd, lParam)
                    }
                    res
                }
                WM_NCHITTEST -> {
                    syncChildSubclasses()
                    val (screenX, screenY) = unpackSignedScreenCoords(lParam)
                    Pointer(computeHitTestForWindow(u32, hWnd, screenX, screenY).toLong())
                }
                WM_PARENTNOTIFY -> {
                    val event = Pointer.nativeValue(wParam).toInt() and 0xFFFF
                    if (event == WM_CREATE) {
                        syncChildSubclasses()
                    }
                    cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                }
                WM_SHOWWINDOW, WM_SIZE -> {
                    syncChildSubclasses()
                    cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                }
                WM_COMMAND -> {
                    val handled = runCatching { onCommand?.invoke(wParam, lParam) == true }.getOrDefault(false)
                    if (handled) Pointer(0L) else cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                }
                WM_COPYDATA -> {
                    val handled = runCatching { onCopyData?.invoke(wParam, lParam) == true }.getOrDefault(false)
                    if (handled) Pointer(1L) else cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                }
                WM_NCDESTROY -> {
                    val destroyCb = onNcDestroy
                    val res = cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
                    runCatching { destroyCb?.invoke() }
                    dispose()
                    res
                }
                else -> cc32.DefSubclassProc(hWnd, uMsg, wParam, lParam)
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

    private fun getDpiScale(u32: ChromeUser32, hwnd: Pointer): Float {
        val dpi = runCatching { u32.GetDpiForWindow(hwnd) }.getOrDefault(96)
        return if (dpi > 0) dpi / 96f else 1f
    }
}

private val SUBCLASS_ID = Pointer(1L)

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

private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
private const val DWMWCP_ROUND = 2

private const val MONITOR_DEFAULTTONEAREST = 2

private const val ABM_GETSTATE = 0x00000004
private const val ABM_GETTASKBARPOS = 0x00000005
private const val ABS_AUTOHIDE = 0x00000001

private const val WM_CREATE = 0x0001
private const val WM_SIZE = 0x0005
private const val WM_SHOWWINDOW = 0x0018
private const val WM_GETMINMAXINFO = 0x0024
internal const val WM_COPYDATA = 0x004A
private const val WM_NCDESTROY = 0x0082
private const val WM_NCCALCSIZE = 0x0083
private const val WM_NCHITTEST = 0x0084
internal const val WM_COMMAND = 0x0111
private const val WM_PARENTNOTIFY = 0x0210
