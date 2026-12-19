package com.yawave.app.ui.shell

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PlayerUiState
import java.awt.Frame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsShellIntegrationTest {

    @Test
    fun thumbButtonX64LayoutMatchesWindowsSdkAbi() {
        assertEquals(552, THUMBBUTTON_STRIDE)

        val mem = Memory(2L * THUMBBUTTON_STRIDE).apply { clear() }
        val icon0 = Pointer(0x123456789ABCDEF0L)
        val icon1 = Pointer(0x0FEDCBA987654321L)

        writeThumbButton(
            mem = mem,
            index = 0,
            mask = 0x000E,
            id = THUMBBAR_BTN_PREV,
            icon = icon0,
            tip = "Предыдущий",
            flags = 0,
        )
        val longTip = "A".repeat(300)
        writeThumbButton(
            mem = mem,
            index = 1,
            mask = 0x000E,
            id = THUMBBAR_BTN_NEXT,
            icon = icon1,
            tip = longTip,
            flags = 1,
        )

        // Entry 0 offsets: 0=dwMask, 4=iId, 8=iBitmap, 16=hIcon, 24=szTip[260], 544=dwFlags
        assertEquals(0x000E, mem.getInt(0L))
        assertEquals(THUMBBAR_BTN_PREV, mem.getInt(4L))
        assertEquals(0, mem.getInt(8L))
        assertEquals(0x123456789ABCDEF0L, Pointer.nativeValue(mem.getPointer(16L)))
        assertEquals('П'.code.toShort(), mem.getShort(24L))
        assertEquals('й'.code.toShort(), mem.getShort(24L + 9 * 2L))
        assertEquals(0.toShort(), mem.getShort(24L + 10 * 2L))
        assertEquals(0, mem.getInt(544L))

        // Entry 1 starts at exact 552-byte stride and clips szTip to 259 chars + NUL
        val base1 = THUMBBUTTON_STRIDE.toLong()
        assertEquals(0x000E, mem.getInt(base1 + 0L))
        assertEquals(THUMBBAR_BTN_NEXT, mem.getInt(base1 + 4L))
        assertEquals(0x0FEDCBA987654321L, Pointer.nativeValue(mem.getPointer(base1 + 16L)))
        assertEquals('A'.code.toShort(), mem.getShort(base1 + 24L))
        assertEquals('A'.code.toShort(), mem.getShort(base1 + 24L + 258 * 2L))
        assertEquals(0.toShort(), mem.getShort(base1 + 24L + 259 * 2L))
        assertEquals(1, mem.getInt(base1 + 544L))
    }

    @Test
    fun propertyKeyAndPropVariantLayoutsMatchWin32Abi() {
        assertEquals(20, PROPERTYKEY_SIZE)
        assertEquals(24, PROPVARIANT_SIZE)

        // PKEY_Title: F29F85E0-4FF9-1068-AB91-08002B27B3D9, pid = 2
        val pkeyMem = Memory(PROPERTYKEY_SIZE.toLong())
        writePropertyKey(pkeyMem, "F29F85E0-4FF9-1068-AB91-08002B27B3D9", 2)

        assertContentEquals(
            byteArrayOf(
                0xE0.toByte(), 0x85.toByte(), 0x9F.toByte(), 0xF2.toByte(),
                0xF9.toByte(), 0x4F,
                0x68, 0x10,
                0xAB.toByte(), 0x91.toByte(),
                0x08, 0x00, 0x2B, 0x27, 0xB3.toByte(), 0xD9.toByte(),
            ),
            pkeyMem.getByteArray(0L, 16),
        )
        assertEquals(2, pkeyMem.getInt(16L))

        val strMem = createUtf16NullTerminatedMemory("My Wave")
        val propVarMem = Memory(PROPVARIANT_SIZE.toLong())
        writePropVariantString(propVarMem, strMem)

        assertEquals(VT_LPWSTR, propVarMem.getShort(0L))
        assertEquals(0.toShort(), propVarMem.getShort(2L))
        assertEquals(0.toShort(), propVarMem.getShort(4L))
        assertEquals(0.toShort(), propVarMem.getShort(6L))
        assertEquals(Pointer.nativeValue(strMem), Pointer.nativeValue(propVarMem.getPointer(8L)))
        assertEquals('M'.code.toShort(), strMem.getShort(0L))
        assertEquals('e'.code.toShort(), strMem.getShort(12L))
        assertEquals(0.toShort(), strMem.getShort(14L))
    }

    @Test
    fun trackMouseEventStructLayoutMatchesWin32Abi() {
        if (Native.POINTER_SIZE == 8) {
            assertEquals(24, TrackMouseEventStruct().size())
        }
    }

    @Test
    fun hitTestHandlesNegativeMonitorCoordsDpiScalingSidebarAndMaximizedState() {
        // Negative monitor coordinates (secondary monitor left of primary) at 150% DPI
        val winLeft = -1920
        val winTop = -120
        val winRight = -120 // width = 1800 px
        val winBottom = 960 // height = 1080 px
        val dpiScale = 1.5f // border = 9px, titleBarH = 48px, captionButtons = 207px, dragStart = 318px (212dp)
        val dragStartDp = 212f

        // Corners and edges when floating
        assertEquals(
            HTTOPLEFT,
            classifyWindowHitTest(-1920, -120, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTTOPRIGHT,
            classifyWindowHitTest(-121, -120, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTBOTTOMLEFT,
            classifyWindowHitTest(-1920, 959, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTBOTTOMRIGHT,
            classifyWindowHitTest(-121, 959, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTLEFT,
            classifyWindowHitTest(-1915, 200, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTRIGHT,
            classifyWindowHitTest(-125, 200, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTTOP,
            classifyWindowHitTest(-1000, -115, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTBOTTOM,
            classifyWindowHitTest(-1000, 955, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )

        // Sidebar area in title bar remains HTCLIENT so collapse/logo buttons receive input
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-1920 + 100, -120 + 20, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )

        // Title bar drag region returns HTCAPTION
        assertEquals(
            HTCAPTION,
            classifyWindowHitTest(-1920 + 400, -120 + 20, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )

        // Caption buttons region on the right: Minimize -> HTCLIENT, Maximize -> HTMAXBUTTON, Close -> HTCLIENT
        // At 150% DPI (69px per button): [1593, 1662) Minimize, [1662, 1731) Maximize, [1731, 1800) Close
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-1920 + 1630, -120 + 20, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTMAXBUTTON,
            classifyWindowHitTest(-1920 + 1700, -120 + 20, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-121 - 50, -120 + 20, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )

        // Body below title bar is HTCLIENT
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-1920 + 500, -120 + 80, winLeft, winTop, winRight, winBottom, false, dpiScale, dragStartDp),
        )

        // When maximized: no resize borders even at top-left or top-right pixels, drag zone still HTCAPTION,
        // Minimize/Close remain HTCLIENT, and Maximize/Restore still returns HTMAXBUTTON for Snap Layouts
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-1920, -120, winLeft, winTop, winRight, winBottom, true, dpiScale, dragStartDp),
        )
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-121, -120, winLeft, winTop, winRight, winBottom, true, dpiScale, dragStartDp),
        )
        assertEquals(
            HTCAPTION,
            classifyWindowHitTest(-1920 + 400, -120 + 5, winLeft, winTop, winRight, winBottom, true, dpiScale, dragStartDp),
        )
        assertEquals(
            HTCLIENT,
            classifyWindowHitTest(-1920 + 1630, -120 + 5, winLeft, winTop, winRight, winBottom, true, dpiScale, dragStartDp),
        )
        assertEquals(
            HTMAXBUTTON,
            classifyWindowHitTest(-1920 + 1700, -120 + 5, winLeft, winTop, winRight, winBottom, true, dpiScale, dragStartDp),
        )

        // Signed lParam unpacking preserves negative coordinates
        val packed = ((-120 and 0xFFFF) shl 16) or (-1920 and 0xFFFF)
        assertEquals(-1920 to -120, unpackSignedScreenCoords(Pointer(packed.toLong())))
    }

    @Test
    fun maximizedBoundsAccountForWorkAreaAndAutoHideTaskbar() {
        val mon = WindowPixelRect(-1920, 0, 0, 1080)
        val work = WindowPixelRect(-1920, 0, 0, 1032)
        assertEquals(
            MaximizedBoundsResult(0, 0, 1920, 1032),
            computeMaximizedBounds(mon, work, autoHideEdge = null),
        )

        // Auto-hide taskbar at bottom shrinks height by 1px so edge hover still wakes taskbar
        assertEquals(
            MaximizedBoundsResult(0, 0, 1920, 1079),
            computeMaximizedBounds(mon, mon, autoHideEdge = ABE_BOTTOM),
        )
        assertEquals(
            MaximizedBoundsResult(1, 0, 1919, 1080),
            computeMaximizedBounds(mon, mon, autoHideEdge = ABE_LEFT),
        )
    }

    @Test
    fun jumpListCommandParserAndFocusRulesWorkCorrectly() {
        assertEquals(
            listOf(WindowsLaunchCommand.ShowWindow),
            parseWindowsLaunchCommands(emptyList()),
        )
        assertEquals(
            listOf(WindowsLaunchCommand.JumpWave),
            parseWindowsLaunchCommands(listOf("--jump-wave")),
        )
        assertEquals(
            listOf(WindowsLaunchCommand.JumpLikes),
            parseWindowsLaunchCommands(listOf("--JUMP-LIKES")),
        )
        assertEquals(
            listOf(WindowsLaunchCommand.PlayPause),
            parseWindowsLaunchCommands(listOf("--jump-play-pause")),
        )
        assertEquals(
            listOf(WindowsLaunchCommand.NextTrack),
            parseWindowsLaunchCommands(listOf("--jump-next")),
        )
        assertEquals(
            listOf(WindowsLaunchCommand.DeepLink("https://music.yandex.ru/album/123")),
            parseWindowsLaunchCommands(listOf("https://music.yandex.ru/album/123")),
        )
        assertEquals(
            listOf(WindowsLaunchCommand.DeepLink("yawave-sync://v1?room=r1&platform=win&mode=LAN_BONJOUR&token=t1")),
            parseWindowsLaunchCommands(listOf("yawave-sync://v1?room=r1&platform=win&mode=LAN_BONJOUR&token=t1")),
        )

        assertTrue(shouldBringWindowToFront(listOf(WindowsLaunchCommand.ShowWindow)))
        assertTrue(shouldBringWindowToFront(listOf(WindowsLaunchCommand.JumpWave)))
        assertTrue(shouldBringWindowToFront(listOf(WindowsLaunchCommand.JumpLikes)))
        assertTrue(shouldBringWindowToFront(listOf(WindowsLaunchCommand.DeepLink("yandexmusic://album/1"))))
        assertTrue(shouldBringWindowToFront(listOf(WindowsLaunchCommand.DeepLink("yawave-sync://v1?room=r1"))))
        assertFalse(shouldBringWindowToFront(listOf(WindowsLaunchCommand.PlayPause)))
        assertFalse(shouldBringWindowToFront(listOf(WindowsLaunchCommand.NextTrack)))

        val ruTasks = jumpListTasksForLang("ru")
        val enTasks = jumpListTasksForLang("en")
        assertEquals(listOf("--jump-wave", "--jump-likes", "--jump-play-pause", "--jump-next"), ruTasks.map { it.arg })
        assertEquals(listOf("Моя волна", "Мне нравится", "Пауза / Продолжить", "Следующий трек"), ruTasks.map { it.title })
        assertEquals(listOf("My Wave", "Liked Tracks", "Play / Pause", "Next Track"), enTasks.map { it.title })

        assertNull(resolveJumpListExecutablePath(null))
        assertNull(resolveJumpListExecutablePath("/usr/lib/jvm/java"))
        assertNull(resolveJumpListExecutablePath("C:\\Program Files\\Zulu\\bin\\java.exe"))
        assertNull(resolveJumpListExecutablePath("C:\\Program Files\\Zulu\\bin\\javaw.exe"))
        assertEquals(
            "C:\\Program Files\\YaWave\\YaWave.exe",
            resolveJumpListExecutablePath("C:\\Program Files\\YaWave\\YaWave.exe"),
        )
    }

    @Test
    fun taskbarTooltipAndDownloadProgressFormattingWorkCorrectly() {
        assertEquals("YaWave", formatTaskbarTooltip(null))

        val track = Track(id = "1", title = "Sunset", artists = "Artist One")
        val meta = buildPlatformMediaMetadata(PlayerUiState(queue = listOf(track), index = 0))
        assertNotNull(meta)
        assertEquals("YaWave — Artist One — Sunset", formatTaskbarTooltip(meta))

        val idleState = AppUiState()
        assertNull(computeTaskbarDownloadProgress(idleState))

        val queuedState = AppUiState(
            downloadingTrackIds = setOf("t1"),
            queuedDownloadTrackIds = setOf("t2"),
        )
        assertEquals(
            TaskbarDownloadProgress(completed = 0L, total = 2000L, indeterminate = true),
            computeTaskbarDownloadProgress(queuedState),
        )

        val activeState = AppUiState(
            downloadingTrackIds = setOf("t1"),
            queuedDownloadTrackIds = setOf("t2"),
            downloadProgressByTrackId = mapOf("t1" to 0.5f),
        )
        assertEquals(
            TaskbarDownloadProgress(completed = 500L, total = 2000L, indeterminate = false),
            computeTaskbarDownloadProgress(activeState),
        )
    }

    @Test
    fun nonWindowsEntryPointsSafelyNoOpOnNonWindowsHosts() {
        if (isWindowsShellOs()) return

        initWindowsAppUserModelId()
        assertFalse(tryForwardToExistingWindowsInstance(emptyArray()))
        assertFalse(tryForwardToExistingWindowsInstance(arrayOf("--jump-wave")))
        assertFalse(registerWindowsJumpList("ru"))

        val chrome = WindowsWindowChromeController()
        val dummyWindow = runCatching { Frame() }.getOrNull()
        if (dummyWindow != null) {
            try {
                assertFalse(chrome.install(dummyWindow))
            } finally {
                dummyWindow.dispose()
            }
        }
        chrome.dispose()

        val taskbar = WindowsTaskbarController(onPrev = {}, onPlayPause = {}, onNext = {})
        taskbar.updateState(TaskbarToolbarState(false, false, false, "ru"), "YaWave", null)
        taskbar.dispose()
    }
}
