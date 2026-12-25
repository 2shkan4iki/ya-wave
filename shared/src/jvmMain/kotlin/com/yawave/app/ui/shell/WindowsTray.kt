package com.yawave.app.ui.shell

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Image
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal data class TrayRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

private val TRAY_WINDOW_CLASSES = setOf(
    "Shell_TrayWnd",
    "Shell_SecondaryTrayWnd",
    "NotifyIconOverflowWindow",
    "TopLevelWindowForOverflowXamlIsland",
    "Xaml_WindowedPopupClass",
)

internal fun isTrayWindowClass(rootWindowClass: String?): Boolean =
    rootWindowClass != null && rootWindowClass in TRAY_WINDOW_CLASSES

internal fun isTrayWheelHit(x: Int, y: Int, iconRect: TrayRect, rootWindowClass: String?): Boolean =
    iconRect.contains(x, y) && isTrayWindowClass(rootWindowClass)

/**
 * Windows WM_MOUSEWHEEL reports positive wheelDelta (+120) for scroll UP,
 * while DesktopTray.scroll expects negative delta (-120) for volume UP.
 */
internal fun windowsWheelDeltaToTrayScrollDelta(wheelDelta: Int): Int = -wheelDelta

/** Packs a Win32 POINT { LONG x; LONG y; } by value for WindowFromPoint on little-endian x86/x64. */
internal fun packWinPoint(x: Int, y: Int): Long =
    (y.toLong() shl 32) or (x.toLong() and 0xFFFFFFFFL)

internal interface TrayKernel32 : StdCallLibrary {
    fun GetModuleHandleW(lpModuleName: WString?): Pointer?
}

internal interface TrayUser32 : StdCallLibrary {
    fun RegisterClassExW(lpwcx: TrayWndClassExW): Short
    fun UnregisterClassW(lpClassName: WString, hInstance: Pointer?): Boolean
    fun RegisterWindowMessageW(lpString: WString): Int
    fun CreateWindowExW(
        dwExStyle: Int,
        lpClassName: WString,
        lpWindowName: WString,
        dwStyle: Int,
        x: Int,
        y: Int,
        nWidth: Int,
        nHeight: Int,
        hWndParent: Pointer?,
        hMenu: Pointer?,
        hInstance: Pointer?,
        lpParam: Pointer?,
    ): Pointer?
    fun DestroyWindow(hWnd: Pointer): Boolean
    fun DefWindowProcW(hWnd: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    fun GetMessageW(lpMsg: WinMsg, hWnd: Pointer?, wMsgFilterMin: Int, wMsgFilterMax: Int): Int
    fun TranslateMessage(lpMsg: WinMsg): Boolean
    fun DispatchMessageW(lpMsg: WinMsg): Pointer?
    fun PostMessageW(hWnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Boolean
    fun PostQuitMessage(nExitCode: Int)
    fun SetForegroundWindow(hWnd: Pointer): Boolean
    fun GetCursorPos(lpPoint: WinPoint): Boolean
    fun CreatePopupMenu(): Pointer?
    fun AppendMenuW(hMenu: Pointer, uFlags: Int, uIDNewItem: Pointer?, lpNewItem: WString?): Boolean
    fun TrackPopupMenuEx(
        hMenu: Pointer,
        uFlags: Int,
        x: Int,
        y: Int,
        hwnd: Pointer,
        lptpm: Pointer?,
    ): Int
    fun DestroyMenu(hMenu: Pointer): Boolean
    fun GetDC(hWnd: Pointer?): Pointer?
    fun ReleaseDC(hWnd: Pointer?, hDC: Pointer): Int
    fun CreateIconIndirect(piconinfo: IconInfo): Pointer?
    fun DestroyIcon(hIcon: Pointer): Boolean
    fun GetSystemMetrics(nIndex: Int): Int
    fun SetWindowsHookExW(idHook: Int, lpfn: LowLevelMouseProc, hmod: Pointer?, dwThreadId: Int): Pointer?
    fun UnhookWindowsHookEx(hhk: Pointer): Boolean
    fun CallNextHookEx(hhk: Pointer?, nCode: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    fun WindowFromPoint(point: Long): Pointer?
    fun GetAncestor(hwnd: Pointer, gaFlags: Int): Pointer?
    fun GetClassNameW(hWnd: Pointer, lpClassName: CharArray, nMaxCount: Int): Int
}

internal interface TrayGdi32 : StdCallLibrary {
    fun CreateDIBSection(
        hdc: Pointer?,
        pbmi: BitmapInfoHeader,
        usage: Int,
        ppvBits: PointerByReference,
        hSection: Pointer?,
        offset: Int,
    ): Pointer?
    fun CreateBitmap(nWidth: Int, nHeight: Int, nPlanes: Int, nBitCount: Int, lpBits: ByteArray): Pointer?
    fun DeleteObject(ho: Pointer): Boolean
}

internal interface TrayShell32 : StdCallLibrary {
    fun Shell_NotifyIconW(dwMessage: Int, lpData: NotifyIconDataW): Boolean
    fun Shell_NotifyIconGetRect(identifier: NotifyIconIdentifier, iconLocation: WinRect): Int
}

internal interface TrayWindowProc : StdCallLibrary.StdCallCallback {
    fun invoke(hWnd: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
}

internal interface LowLevelMouseProc : StdCallLibrary.StdCallCallback {
    fun invoke(nCode: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
}

internal class TrayWndClassExW : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var style: Int = 0
    @JvmField var lpfnWndProc: TrayWindowProc? = null
    @JvmField var cbClsExtra: Int = 0
    @JvmField var cbWndExtra: Int = 0
    @JvmField var hInstance: Pointer? = null
    @JvmField var hIcon: Pointer? = null
    @JvmField var hCursor: Pointer? = null
    @JvmField var hbrBackground: Pointer? = null
    @JvmField var lpszMenuName: WString? = null
    @JvmField var lpszClassName: WString? = null
    @JvmField var hIconSm: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf(
        "cbSize", "style", "lpfnWndProc", "cbClsExtra", "cbWndExtra",
        "hInstance", "hIcon", "hCursor", "hbrBackground",
        "lpszMenuName", "lpszClassName", "hIconSm",
    )
}

internal class WinGuid : Structure() {
    @JvmField var data1: Int = 0
    @JvmField var data2: Short = 0
    @JvmField var data3: Short = 0
    @JvmField var data4: ByteArray = ByteArray(8)

    override fun getFieldOrder(): List<String> = listOf("data1", "data2", "data3", "data4")
}

internal class NotifyIconDataW : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var hWnd: Pointer? = null
    @JvmField var uID: Int = 0
    @JvmField var uFlags: Int = 0
    @JvmField var uCallbackMessage: Int = 0
    @JvmField var hIcon: Pointer? = null
    @JvmField var szTip: CharArray = CharArray(128)
    @JvmField var dwState: Int = 0
    @JvmField var dwStateMask: Int = 0
    @JvmField var szInfo: CharArray = CharArray(256)
    @JvmField var uTimeoutOrVersion: Int = 0
    @JvmField var szInfoTitle: CharArray = CharArray(64)
    @JvmField var dwInfoFlags: Int = 0
    @JvmField var guidItem: WinGuid = WinGuid()
    @JvmField var hBalloonIcon: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf(
        "cbSize", "hWnd", "uID", "uFlags", "uCallbackMessage", "hIcon",
        "szTip", "dwState", "dwStateMask", "szInfo", "uTimeoutOrVersion",
        "szInfoTitle", "dwInfoFlags", "guidItem", "hBalloonIcon",
    )
}

internal class NotifyIconIdentifier : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var hWnd: Pointer? = null
    @JvmField var uID: Int = 0
    @JvmField var guidItem: WinGuid = WinGuid()

    override fun getFieldOrder(): List<String> = listOf("cbSize", "hWnd", "uID", "guidItem")
}

internal class MsllHookStruct(p: Pointer? = null) : Structure(p) {
    @JvmField var ptX: Int = 0
    @JvmField var ptY: Int = 0
    @JvmField var mouseData: Int = 0
    @JvmField var flags: Int = 0
    @JvmField var time: Int = 0
    @JvmField var dwExtraInfo: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf(
        "ptX", "ptY", "mouseData", "flags", "time", "dwExtraInfo",
    )
}

/**
 * Native Win32 system tray backend using Shell_NotifyIconW and a WH_MOUSE_LL hook
 * so mouse wheel scrolling over the tray icon adjusts playback volume.
 */
internal class WindowsTray(
    private val initialImage: Image,
    initial: DesktopTrayState,
    private val activate: (TrayAction) -> Unit,
    private val availability: (Boolean) -> Unit,
    private val onScroll: (Int, String) -> Unit = { _, _ -> },
    private val isWindows: () -> Boolean = { isWindowsShellOs() },
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val stateRef = AtomicReference(initial)
    private val pendingIconRef = AtomicReference<Image?>(null)

    @Volatile private var user32: TrayUser32? = null
    @Volatile private var hwnd: Pointer? = null
    @Volatile private var loopThread: Thread? = null

    // Keep strong references to JNA callbacks while native hooks/window classes hold pointers.
    private var wndProcRef: TrayWindowProc? = null
    private var mouseHookProcRef: LowLevelMouseProc? = null

    fun start(): Boolean {
        if (!isWindows() || closed.get()) return false
        val initDone = CountDownLatch(1)
        val initOk = AtomicBoolean(false)
        val thread = Thread(
            { runMessageLoop(initDone, initOk) },
            "yawave-win-tray",
        ).apply {
            isDaemon = true
        }
        loopThread = thread
        thread.start()
        runCatching { initDone.await(3, TimeUnit.SECONDS) }
        val ok = initOk.get()
        if (!ok) close()
        return ok
    }

    fun update(state: DesktopTrayState) {
        val previous = stateRef.getAndSet(state)
        if (closed.get() || previous.tooltip == state.tooltip) return
        postToWindow(WM_APP_UPDATE_TIP)
    }

    fun updateIcon(image: Image) {
        if (closed.get()) return
        pendingIconRef.set(image)
        postToWindow(WM_APP_UPDATE_ICON)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        postToWindow(WM_CLOSE)
        val thread = loopThread
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(2_000L) }
        }
        loopThread = null
    }

    private fun postToWindow(msg: Int, wParam: Pointer? = null, lParam: Pointer? = null) {
        val u32 = user32 ?: return
        val window = hwnd ?: return
        runCatching { u32.PostMessageW(window, msg, wParam, lParam) }
    }

    private fun runMessageLoop(initDone: CountDownLatch, initOk: AtomicBoolean) {
        var u32: TrayUser32? = null
        var g32: TrayGdi32? = null
        var s32: TrayShell32? = null
        var hInstance: Pointer? = null
        var className: String? = null
        var window: Pointer? = null
        var currentHIcon: Pointer? = null
        var iconAdded = false
        var mouseHook: Pointer? = null

        try {
            val k32 = Native.load("kernel32", TrayKernel32::class.java)
            val user = Native.load("user32", TrayUser32::class.java)
            val gdi = Native.load("gdi32", TrayGdi32::class.java)
            val shell = Native.load("shell32", TrayShell32::class.java)
            u32 = user
            g32 = gdi
            s32 = shell
            user32 = user

            hInstance = k32.GetModuleHandleW(null)
            val uniqueClass = "YaWaveTrayWindow_${CLASS_COUNTER.incrementAndGet()}"
            val classNameW = WString(uniqueClass)
            val taskbarCreatedMsg = user.RegisterWindowMessageW(WString("TaskbarCreated"))

            fun buildNotifyIconData(targetHwnd: Pointer, flags: Int, hIcon: Pointer?, tip: String?): NotifyIconDataW =
                NotifyIconDataW().apply {
                    cbSize = size()
                    hWnd = targetHwnd
                    uID = TRAY_ICON_ID
                    uFlags = flags
                    uCallbackMessage = WM_APP_TRAY_CALLBACK
                    this.hIcon = hIcon
                    if (tip != null) writeWideChars(szTip, tip)
                }

            fun showPopupMenu(targetHwnd: Pointer) {
                val hMenu = user.CreatePopupMenu() ?: return
                try {
                    val entries = stateRef.get().menuEntries()
                    for (entry in entries) {
                        val action = entry.action
                        if (action == null) {
                            user.AppendMenuW(hMenu, MF_SEPARATOR, null, null)
                        } else {
                            val flags = MF_STRING or if (entry.enabled) 0 else MF_GRAYED
                            user.AppendMenuW(
                                hMenu,
                                flags,
                                Pointer.createConstant((action.ordinal + 1).toLong()),
                                WString(entry.label),
                            )
                        }
                    }
                    val pt = WinPoint()
                    user.GetCursorPos(pt)
                    user.SetForegroundWindow(targetHwnd)
                    val selected = user.TrackPopupMenuEx(
                        hMenu,
                        TPM_RIGHTBUTTON or TPM_RETURNCMD or TPM_NONOTIFY,
                        pt.x,
                        pt.y,
                        targetHwnd,
                        null,
                    )
                    user.PostMessageW(targetHwnd, WM_NULL, null, null)
                    if (selected > 0) {
                        TrayAction.entries.getOrNull(selected - 1)?.let(activate)
                    }
                } finally {
                    user.DestroyMenu(hMenu)
                }
            }

            val wndProc = object : TrayWindowProc {
                override fun invoke(hWnd: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer? {
                    if (hWnd == null) return user.DefWindowProcW(hWnd, uMsg, wParam, lParam)
                    return when {
                        uMsg == WM_APP_TRAY_CALLBACK -> {
                            val event = if (lParam != null) Pointer.nativeValue(lParam).toInt() and 0xFFFF else 0
                            when (event) {
                                WM_LBUTTONUP -> activate(TrayAction.Show)
                                WM_RBUTTONUP, WM_CONTEXTMENU -> showPopupMenu(hWnd)
                            }
                            null
                        }
                        uMsg == WM_APP_TRAY_SCROLL -> {
                            val trayDelta = if (wParam != null) Pointer.nativeValue(wParam).toInt() else 0
                            if (trayDelta != 0) onScroll(trayDelta, "vertical")
                            null
                        }
                        uMsg == WM_APP_UPDATE_TIP -> {
                            if (iconAdded) {
                                val nid = buildNotifyIconData(hWnd, NIF_TIP, null, stateRef.get().tooltip)
                                shell.Shell_NotifyIconW(NIM_MODIFY, nid)
                            }
                            null
                        }
                        uMsg == WM_APP_UPDATE_ICON -> {
                            val nextImage = pendingIconRef.getAndSet(null)
                            if (nextImage != null) {
                                val nextHIcon = createTrayHIcon(user, gdi, nextImage)
                                if (nextHIcon != null) {
                                    val prevHIcon = currentHIcon
                                    currentHIcon = nextHIcon
                                    if (iconAdded) {
                                        val nid = buildNotifyIconData(hWnd, NIF_ICON, nextHIcon, null)
                                        shell.Shell_NotifyIconW(NIM_MODIFY, nid)
                                    }
                                    if (prevHIcon != null) runCatching { user.DestroyIcon(prevHIcon) }
                                }
                            }
                            null
                        }
                        taskbarCreatedMsg != 0 && uMsg == taskbarCreatedMsg -> {
                            val nid = buildNotifyIconData(
                                hWnd,
                                NIF_MESSAGE or NIF_ICON or NIF_TIP,
                                currentHIcon,
                                stateRef.get().tooltip,
                            )
                            val restored = shell.Shell_NotifyIconW(NIM_ADD, nid)
                            iconAdded = restored
                            availability(restored)
                            null
                        }
                        uMsg == WM_CLOSE -> {
                            user.DestroyWindow(hWnd)
                            null
                        }
                        uMsg == WM_DESTROY -> {
                            user.PostQuitMessage(0)
                            null
                        }
                        else -> user.DefWindowProcW(hWnd, uMsg, wParam, lParam)
                    }
                }
            }
            wndProcRef = wndProc

            val wc = TrayWndClassExW().apply {
                this.lpfnWndProc = wndProc
                this.hInstance = hInstance
                this.lpszClassName = classNameW
                this.cbSize = size()
            }
            if (user.RegisterClassExW(wc).toInt() == 0) return
            className = uniqueClass

            // Top-level hidden HWND (not HWND_MESSAGE) so it receives TaskbarCreated broadcasts.
            window = user.CreateWindowExW(
                0,
                classNameW,
                WString("YaWave Tray"),
                WS_OVERLAPPEDWINDOW,
                0,
                0,
                0,
                0,
                null,
                null,
                hInstance,
                null,
            ) ?: return
            hwnd = window

            currentHIcon = createTrayHIcon(user, gdi, initialImage) ?: return
            val addNid = buildNotifyIconData(
                window,
                NIF_MESSAGE or NIF_ICON or NIF_TIP,
                currentHIcon,
                stateRef.get().tooltip,
            )
            if (!shell.Shell_NotifyIconW(NIM_ADD, addNid)) return
            iconAdded = true

            // Pre-allocated structs reused on the single message-loop thread inside WH_MOUSE_LL.
            val iconId = NotifyIconIdentifier().apply {
                cbSize = size()
                hWnd = window
                uID = TRAY_ICON_ID
            }
            val iconRect = WinRect()
            val classBuf = CharArray(128)
            val targetWindow = window

            val hookProc = object : LowLevelMouseProc {
                override fun invoke(nCode: Int, wParam: Pointer?, lParam: Pointer?): Pointer? {
                    if (nCode >= 0 && wParam != null && lParam != null &&
                        Pointer.nativeValue(wParam).toInt() == WM_MOUSEWHEEL
                    ) {
                        val mouseData = lParam.getInt(8)
                        val wheelDelta = mouseData shr 16
                        if (wheelDelta != 0 && shell.Shell_NotifyIconGetRect(iconId, iconRect) == 0) {
                            val ptX = lParam.getInt(0)
                            val ptY = lParam.getInt(4)
                            val rect = TrayRect(iconRect.left, iconRect.top, iconRect.right, iconRect.bottom)
                            if (rect.contains(ptX, ptY)) {
                                val hitHwnd = user.WindowFromPoint(packWinPoint(ptX, ptY))
                                val rootHwnd = if (hitHwnd != null) user.GetAncestor(hitHwnd, GA_ROOT) ?: hitHwnd else null
                                val rootClass = if (rootHwnd != null) {
                                    val len = user.GetClassNameW(rootHwnd, classBuf, classBuf.size)
                                    if (len > 0) String(classBuf, 0, len) else null
                                } else null
                                if (isTrayWheelHit(ptX, ptY, rect, rootClass)) {
                                    val trayDelta = windowsWheelDeltaToTrayScrollDelta(wheelDelta)
                                    user.PostMessageW(
                                        targetWindow,
                                        WM_APP_TRAY_SCROLL,
                                        Pointer.createConstant(trayDelta.toLong()),
                                        null,
                                    )
                                    return Pointer.createConstant(1L)
                                }
                            }
                        }
                    }
                    return user.CallNextHookEx(mouseHook, nCode, wParam, lParam)
                }
            }
            mouseHookProcRef = hookProc
            mouseHook = user.SetWindowsHookExW(WH_MOUSE_LL, hookProc, hInstance, 0)

            initOk.set(true)
            initDone.countDown()

            val msg = WinMsg()
            while (true) {
                val res = user.GetMessageW(msg, null, 0, 0)
                if (res <= 0) break
                user.TranslateMessage(msg)
                user.DispatchMessageW(msg)
            }
        } catch (_: Throwable) {
            // Fall back to AWT tray when Win32 tray initialization fails.
        } finally {
            if (mouseHook != null && u32 != null) {
                runCatching { u32.UnhookWindowsHookEx(mouseHook) }
            }
            if (iconAdded && window != null && s32 != null) {
                runCatching {
                    val delNid = NotifyIconDataW().apply {
                        cbSize = size()
                        hWnd = window
                        uID = TRAY_ICON_ID
                    }
                    s32.Shell_NotifyIconW(NIM_DELETE, delNid)
                }
            }
            if (window != null && u32 != null) {
                runCatching { u32.DestroyWindow(window) }
            }
            hwnd = null
            if (className != null && u32 != null) {
                runCatching { u32.UnregisterClassW(WString(className), hInstance) }
            }
            if (currentHIcon != null && u32 != null) {
                runCatching { u32.DestroyIcon(currentHIcon) }
            }
            wndProcRef = null
            mouseHookProcRef = null
            user32 = null
            initDone.countDown()
        }
    }

    private fun createTrayHIcon(u32: TrayUser32, g32: TrayGdi32, image: Image): Pointer? {
        val targetW = u32.GetSystemMetrics(SM_CXSMICON).takeIf { it > 0 } ?: 32
        val targetH = u32.GetSystemMetrics(SM_CYSMICON).takeIf { it > 0 } ?: 32
        val argb = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB).also { canvas ->
            val g = canvas.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                g.drawImage(image, 0, 0, targetW, targetH, null)
            } finally {
                g.dispose()
            }
        }
        val pixels = argb.getRGB(0, 0, targetW, targetH, null, 0, targetW)
        val bmi = BitmapInfoHeader().apply {
            biSize = size()
            biWidth = targetW
            biHeight = -targetH // top-down DIB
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

            val stride = ((targetW + 15) / 16) * 2
            val maskBytes = ByteArray(stride * targetH)
            hbmMask = g32.CreateBitmap(targetW, targetH, 1, 1, maskBytes) ?: return null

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

    private companion object {
        val CLASS_COUNTER = AtomicInteger(0)

        const val TRAY_ICON_ID = 1

        const val WM_NULL = 0x0000
        const val WM_DESTROY = 0x0002
        const val WM_CLOSE = 0x0010
        const val WM_CONTEXTMENU = 0x007B
        const val WM_LBUTTONUP = 0x0202
        const val WM_RBUTTONUP = 0x0205
        const val WM_MOUSEWHEEL = 0x020A

        const val WM_APP = 0x8000
        const val WM_APP_TRAY_CALLBACK = WM_APP + 1
        const val WM_APP_TRAY_SCROLL = WM_APP + 2
        const val WM_APP_UPDATE_TIP = WM_APP + 3
        const val WM_APP_UPDATE_ICON = WM_APP + 4

        const val WS_OVERLAPPEDWINDOW = 0x00CF0000

        const val NIM_ADD = 0x00000000
        const val NIM_MODIFY = 0x00000001
        const val NIM_DELETE = 0x00000002

        const val NIF_MESSAGE = 0x00000001
        const val NIF_ICON = 0x00000002
        const val NIF_TIP = 0x00000004

        const val MF_STRING = 0x00000000
        const val MF_GRAYED = 0x00000001
        const val MF_SEPARATOR = 0x00000800

        const val TPM_RIGHTBUTTON = 0x0002
        const val TPM_NONOTIFY = 0x0080
        const val TPM_RETURNCMD = 0x0100

        const val WH_MOUSE_LL = 14
        const val GA_ROOT = 2

        const val SM_CXSMICON = 49
        const val SM_CYSMICON = 50
        const val DIB_RGB_COLORS = 0

        fun writeWideChars(target: CharArray, text: String) {
            target.fill('\u0000')
            val maxLen = (target.size - 1).coerceAtLeast(0)
            val len = text.length.coerceAtMost(maxLen)
            for (i in 0 until len) {
                target[i] = text[i]
            }
        }
    }
}
