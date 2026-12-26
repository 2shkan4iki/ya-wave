package com.yawave.app.ui.shell

import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary

internal const val WS_OVERLAPPEDWINDOW = 0x00CF0000
internal const val WM_DESTROY = 0x0002
internal const val WM_CLOSE = 0x0010
internal const val WM_APP = 0x8000

internal interface Win32Kernel32 : StdCallLibrary {
    fun GetModuleHandleW(lpModuleName: WString?): Pointer?
}

internal interface Win32WindowProc : StdCallLibrary.StdCallCallback {
    fun invoke(hWnd: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
}

internal interface Win32MessageWindowUser32 : StdCallLibrary {
    fun RegisterClassExW(lpwcx: WinWndClassExW): Short
    fun UnregisterClassW(lpClassName: WString, hInstance: Pointer?): Boolean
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
}

internal class WinWndClassExW : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var style: Int = 0
    @JvmField var lpfnWndProc: Win32WindowProc? = null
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

internal class WinMsg : Structure() {
    @JvmField var hwnd: Pointer? = null
    @JvmField var message: Int = 0
    @JvmField var wParam: Pointer? = null
    @JvmField var lParam: Pointer? = null
    @JvmField var time: Int = 0
    @JvmField var ptX: Int = 0
    @JvmField var ptY: Int = 0

    override fun getFieldOrder(): List<String> = listOf(
        "hwnd", "message", "wParam", "lParam", "time", "ptX", "ptY",
    )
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

internal fun registerAndCreateHiddenWindow(
    user: Win32MessageWindowUser32,
    hInstance: Pointer?,
    className: String,
    windowTitle: String,
    wndProc: Win32WindowProc,
    onClassRegistered: (String) -> Unit,
): Pointer? {
    val classNameW = WString(className)
    val wc = WinWndClassExW().apply {
        this.lpfnWndProc = wndProc
        this.hInstance = hInstance
        this.lpszClassName = classNameW
        this.cbSize = size()
    }
    if (user.RegisterClassExW(wc).toInt() == 0) return null
    onClassRegistered(className)
    // Top-level WS_OVERLAPPEDWINDOW without WS_VISIBLE (SMTC requires a non-message-only top-level HWND;
    // tray requires a top-level HWND to receive TaskbarCreated broadcasts).
    return user.CreateWindowExW(
        0,
        classNameW,
        WString(windowTitle),
        WS_OVERLAPPEDWINDOW,
        0,
        0,
        0,
        0,
        null,
        null,
        hInstance,
        null,
    )
}

internal fun runWin32MessageLoop(user: Win32MessageWindowUser32) {
    val msg = WinMsg()
    while (true) {
        val res = user.GetMessageW(msg, null, 0, 0)
        if (res <= 0) break
        user.TranslateMessage(msg)
        user.DispatchMessageW(msg)
    }
}
