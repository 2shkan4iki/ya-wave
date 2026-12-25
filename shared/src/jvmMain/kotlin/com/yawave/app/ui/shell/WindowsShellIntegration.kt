package com.yawave.app.ui.shell

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.AppUiState
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.util.concurrent.atomic.AtomicReference

internal const val WINDOWS_APP_USER_MODEL_ID = "YaWave.Desktop"
internal const val WINDOWS_SINGLE_INSTANCE_PROP = "YaWave.SingleInstance.Window"
internal const val WINDOWS_SINGLE_INSTANCE_MUTEX = "Local\\YaWave.SingleInstance.Mutex"

internal const val THUMBBUTTON_STRIDE = 552
internal const val THUMBBUTTON_OFFSET_MASK = 0L
internal const val THUMBBUTTON_OFFSET_ID = 4L
internal const val THUMBBUTTON_OFFSET_BITMAP = 8L
internal const val THUMBBUTTON_OFFSET_ICON = 16L
internal const val THUMBBUTTON_OFFSET_TIP = 24L
internal const val THUMBBUTTON_OFFSET_FLAGS = 544L
internal const val THUMBBUTTON_MAX_TIP_CHARS = 259

internal const val PROPERTYKEY_SIZE = 20
internal const val PROPVARIANT_SIZE = 24
internal const val VT_LPWSTR: Short = 31

internal const val THUMBBAR_BTN_PREV = 1001
internal const val THUMBBAR_BTN_PLAY_PAUSE = 1002
internal const val THUMBBAR_BTN_NEXT = 1003

private const val THB_ICON = 0x0002
private const val THB_TOOLTIP = 0x0004
private const val THB_FLAGS = 0x0008
private const val THBF_ENABLED = 0x0000
private const val THBF_DISABLED = 0x0001
private const val THBN_CLICKED = 0x1800

private const val TBPF_NOPROGRESS = 0
private const val TBPF_INDETERMINATE = 1
private const val TBPF_NORMAL = 2

private const val COINIT_APARTMENTTHREADED = 0x2
private const val CLSCTX_INPROC_SERVER = 0x1
private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
private const val S_OK = 0
private const val S_FALSE = 1

private const val ERROR_ALREADY_EXISTS = 183
private const val COPYDATA_LAUNCH_ARGS_MAGIC = 0x59415756L // "YAWV"

private const val SM_CXSMICON = 49
private const val DIB_RGB_COLORS = 0

internal sealed interface WindowsLaunchCommand {
    data object ShowWindow : WindowsLaunchCommand
    data object JumpWave : WindowsLaunchCommand
    data object JumpLikes : WindowsLaunchCommand
    data object PlayPause : WindowsLaunchCommand
    data object NextTrack : WindowsLaunchCommand
    data class DeepLink(val url: String) : WindowsLaunchCommand
}

internal data class JumpListTaskSpec(
    val arg: String,
    val title: String,
)

internal data class TaskbarDownloadProgress(
    val completed: Long,
    val total: Long,
    val indeterminate: Boolean,
)

internal data class TaskbarToolbarState(
    val isPlaying: Boolean,
    val canGoPrevious: Boolean,
    val canGoNext: Boolean,
    val language: String,
)

private val SINGLE_INSTANCE_MUTEX_REF = AtomicReference<Pointer?>(null)

internal fun isWindowsShellOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
    usesIntegratedTitleBar(osName)

/** Sets the explicit AppUserModelID before any AWT/Swing window or shell handle is created. */
fun initWindowsAppUserModelId() {
    if (!isWindowsShellOs()) return
    runCatching {
        val shell32 = Native.load("shell32", ShellAppIdLibrary::class.java)
        shell32.SetCurrentProcessExplicitAppUserModelID(WString(WINDOWS_APP_USER_MODEL_ID))
    }
}

/**
 * Acquires the per-session named single-instance mutex on Windows. If another instance already
 * owns the mutex, locates its primary window via [WINDOWS_SINGLE_INSTANCE_PROP] and forwards
 * [args] over `WM_COPYDATA`. Returns `true` only when forwarding succeeded so the caller can exit.
 */
fun tryForwardToExistingWindowsInstance(args: Array<String>): Boolean {
    if (!isWindowsShellOs()) return false
    return runCatching {
        val kernel32 = Native.load("kernel32", ShellKernel32::class.java)
        val user32 = Native.load("user32", ShellUser32::class.java)

        val mutex = kernel32.CreateMutexW(null, false, WString(WINDOWS_SINGLE_INSTANCE_MUTEX))
            ?: return@runCatching false
        val lastErr = Native.getLastError()
        if (lastErr != ERROR_ALREADY_EXISTS) {
            if (!SINGLE_INSTANCE_MUTEX_REF.compareAndSet(null, mutex)) {
                kernel32.CloseHandle(mutex)
            }
            return@runCatching false
        }

        kernel32.CloseHandle(mutex)
        val targetHwnd = findExistingInstanceWindow(user32) ?: return@runCatching false

        val commands = parseWindowsLaunchCommands(args.toList())
        if (shouldBringWindowToFront(commands)) {
            val pidRef = IntByReference()
            user32.GetWindowThreadProcessId(targetHwnd, pidRef)
            if (pidRef.value != 0) {
                runCatching { user32.AllowSetForegroundWindow(pidRef.value) }
            }
        }

        val payloadBytes = args.joinToString("\n").toByteArray(Charsets.UTF_8)
        val payloadMem = if (payloadBytes.isNotEmpty()) {
            Memory(payloadBytes.size.toLong()).apply {
                write(0, payloadBytes, 0, payloadBytes.size)
            }
        } else {
            null
        }
        val cds = CopyDataStruct().apply {
            dwData = Pointer(COPYDATA_LAUNCH_ARGS_MAGIC)
            cbData = payloadBytes.size
            lpData = payloadMem
            write()
        }
        val result = user32.SendMessageW(targetHwnd, WM_COPYDATA, null, cds.pointer)
        // Keep payloadMem/cds alive across synchronous SendMessageW.
        @Suppress("UNUSED_EXPRESSION")
        payloadMem
        result != null && Pointer.nativeValue(result) != 0L
    }.getOrDefault(false)
}

private fun findExistingInstanceWindow(user32: ShellUser32): Pointer? {
    repeat(6) { attempt ->
        var found: Pointer? = null
        val enumProc = object : EnumWindowsProc {
            override fun invoke(hwnd: Pointer?, lParam: Pointer?): Boolean {
                if (hwnd != null && user32.GetPropW(hwnd, WString(WINDOWS_SINGLE_INSTANCE_PROP)) != null) {
                    found = hwnd
                    return false
                }
                return true
            }
        }
        user32.EnumWindows(enumProc, null)
        if (found != null) return found
        if (attempt < 5) Thread.sleep(50L)
    }
    return null
}

internal fun parseCopyDataLaunchPayload(lParam: Pointer?): List<String>? {
    if (lParam == null) return null
    val cds = CopyDataStruct(lParam).apply { read() }
    if (cds.dwData == null || Pointer.nativeValue(cds.dwData) != COPYDATA_LAUNCH_ARGS_MAGIC) {
        return null
    }
    if (cds.cbData <= 0 || cds.lpData == null) return emptyList()
    if (cds.cbData > 64 * 1024) return null
    val bytes = cds.lpData!!.getByteArray(0, cds.cbData)
    val decoded = bytes.toString(Charsets.UTF_8)
    if (decoded.isEmpty()) return emptyList()
    return decoded.split('\n').filter { it.isNotEmpty() }
}

internal fun isDeepLinkArg(arg: String): Boolean {
    val trimmed = arg.trim()
    return trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("yandexmusic://", ignoreCase = true) ||
        trimmed.startsWith("yawave-sync://", ignoreCase = true) ||
        trimmed.startsWith("music.yandex.", ignoreCase = true) ||
        trimmed.startsWith("www.music.yandex.", ignoreCase = true) ||
        trimmed.startsWith("m.music.yandex.", ignoreCase = true)
}

internal fun parseWindowsLaunchCommands(args: List<String>): List<WindowsLaunchCommand> {
    if (args.isEmpty()) return listOf(WindowsLaunchCommand.ShowWindow)
    val commands = ArrayList<WindowsLaunchCommand>(args.size)
    for (raw in args) {
        val arg = raw.trim()
        if (arg.isEmpty()) continue
        when {
            arg.equals("--jump-wave", ignoreCase = true) -> commands.add(WindowsLaunchCommand.JumpWave)
            arg.equals("--jump-likes", ignoreCase = true) -> commands.add(WindowsLaunchCommand.JumpLikes)
            arg.equals("--jump-play-pause", ignoreCase = true) -> commands.add(WindowsLaunchCommand.PlayPause)
            arg.equals("--jump-next", ignoreCase = true) -> commands.add(WindowsLaunchCommand.NextTrack)
            isDeepLinkArg(arg) -> commands.add(WindowsLaunchCommand.DeepLink(arg))
        }
    }
    return if (commands.isEmpty()) listOf(WindowsLaunchCommand.ShowWindow) else commands
}

internal fun shouldBringWindowToFront(commands: List<WindowsLaunchCommand>): Boolean =
    commands.any { it !is WindowsLaunchCommand.PlayPause && it !is WindowsLaunchCommand.NextTrack }

internal fun jumpListTasksForLang(lang: String): List<JumpListTaskSpec> {
    val english = stringsForLang(lang).langCode == "en"
    return if (english) {
        listOf(
            JumpListTaskSpec("--jump-wave", "My Wave"),
            JumpListTaskSpec("--jump-likes", "Liked Tracks"),
            JumpListTaskSpec("--jump-play-pause", "Play / Pause"),
            JumpListTaskSpec("--jump-next", "Next Track"),
        )
    } else {
        listOf(
            JumpListTaskSpec("--jump-wave", "Моя волна"),
            JumpListTaskSpec("--jump-likes", "Мне нравится"),
            JumpListTaskSpec("--jump-play-pause", "Пауза / Продолжить"),
            JumpListTaskSpec("--jump-next", "Следующий трек"),
        )
    }
}

internal fun resolveJumpListExecutablePath(command: String?): String? {
    val trimmed = command?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!trimmed.endsWith(".exe", ignoreCase = true)) return null
    val name = trimmed.substringAfterLast('\\').substringAfterLast('/')
    if (name.equals("java.exe", ignoreCase = true) || name.equals("javaw.exe", ignoreCase = true)) {
        return null
    }
    return trimmed
}

internal fun formatTaskbarTooltip(metadata: PlatformMediaMetadata?): String {
    if (metadata == null) return "YaWave"
    val artists = metadata.artists.filter { it.isNotBlank() }.joinToString(", ")
    val trackPart = listOf(artists, metadata.title).filter { it.isNotBlank() }.joinToString(" — ")
    return if (trackPart.isBlank()) "YaWave" else "YaWave — $trackPart"
}

internal fun computeTaskbarDownloadProgress(
    state: AppUiState,
    progressByTrackId: Map<String, Float> = state.downloadProgressByTrackId,
): TaskbarDownloadProgress? {
    val activeAndQueued = state.downloadingTrackIds + state.queuedDownloadTrackIds
    if (activeAndQueued.isEmpty()) return null
    val total = activeAndQueued.size.toLong() * 1000L
    val completed = activeAndQueued.sumOf { id ->
        val p = (progressByTrackId[id] ?: 0f).coerceIn(0f, 1f)
        (p * 1000f).toLong()
    }.coerceIn(0L, total)
    return TaskbarDownloadProgress(
        completed = completed,
        total = total,
        indeterminate = completed == 0L,
    )
}

internal fun writeThumbButton(
    mem: Memory,
    index: Int,
    mask: Int,
    id: Int,
    icon: Pointer?,
    tip: String,
    flags: Int,
) {
    val base = index.toLong() * THUMBBUTTON_STRIDE
    mem.setInt(base + THUMBBUTTON_OFFSET_MASK, mask)
    mem.setInt(base + THUMBBUTTON_OFFSET_ID, id)
    mem.setInt(base + THUMBBUTTON_OFFSET_BITMAP, 0)
    mem.setPointer(base + THUMBBUTTON_OFFSET_ICON, icon)

    val clipped = if (tip.length > THUMBBUTTON_MAX_TIP_CHARS) tip.substring(0, THUMBBUTTON_MAX_TIP_CHARS) else tip
    for (i in clipped.indices) {
        mem.setShort(base + THUMBBUTTON_OFFSET_TIP + i * 2L, clipped[i].code.toShort())
    }
    mem.setShort(base + THUMBBUTTON_OFFSET_TIP + clipped.length * 2L, 0.toShort())
    mem.setInt(base + THUMBBUTTON_OFFSET_FLAGS, flags)
}

internal fun writePropertyKey(mem: Memory, fmtidGuid: String, pid: Int) {
    val guid = winRtGuidBytes(fmtidGuid)
    mem.write(0L, guid, 0, 16)
    mem.setInt(16L, pid)
}

internal fun writePropVariantString(mem: Memory, strMem: Memory) {
    mem.clear()
    mem.setShort(0L, VT_LPWSTR)
    mem.setPointer(8L, strMem)
}

internal fun createUtf16NullTerminatedMemory(text: String): Memory {
    val bytes = ByteArray((text.length + 1) * 2)
    for (i in text.indices) {
        val code = text[i].code
        bytes[i * 2] = (code and 0xFF).toByte()
        bytes[i * 2 + 1] = ((code ushr 8) and 0xFF).toByte()
    }
    return Memory(bytes.size.toLong()).apply {
        write(0L, bytes, 0, bytes.size)
    }
}

/**
 * Registers the 4 localized Jump List User Tasks via `ICustomDestinationList` when running from
 * the packaged `.exe` on Windows. Safe to call on a background IO thread.
 */
internal fun registerWindowsJumpList(lang: String): Boolean {
    if (!isWindowsShellOs()) return false
    val exePath = resolveJumpListExecutablePath(ProcessHandle.current().info().command().orElse(null))
        ?: return false
    if (!File(exePath).isFile) return false

    return runCatching {
        val ole32 = Native.load("ole32", ShellOle32::class.java)
        val initHr = ole32.CoInitializeEx(null, COINIT_APARTMENTTHREADED)
        val shouldUninit = initHr == S_OK || initHr == S_FALSE
        if (initHr < 0 && initHr != RPC_E_CHANGED_MODE) return@runCatching false

        var destList: Pointer? = null
        var committed = false
        try {
            val destRef = PointerByReference()
            if (ole32.CoCreateInstance(CLSID_DESTINATION_LIST, null, CLSCTX_INPROC_SERVER, IID_ICUSTOM_DESTINATION_LIST, destRef) < 0) {
                return@runCatching false
            }
            destList = destRef.value ?: return@runCatching false

            if (comVtableCall(destList, CDL_SET_APP_ID, WString(WINDOWS_APP_USER_MODEL_ID)) < 0) {
                return@runCatching false
            }

            val minSlots = IntByReference()
            val removedRef = PointerByReference()
            if (comVtableCall(destList, CDL_BEGIN_LIST, minSlots, IID_IOBJECT_ARRAY, removedRef) < 0) {
                return@runCatching false
            }
            releaseComObject(removedRef.value)

            val collRef = PointerByReference()
            if (ole32.CoCreateInstance(CLSID_ENUMERABLE_OBJECT_COLLECTION, null, CLSCTX_INPROC_SERVER, IID_IOBJECT_COLLECTION, collRef) < 0) {
                return@runCatching false
            }
            val collection = collRef.value ?: return@runCatching false

            try {
                val pkeyTitle = Memory(PROPERTYKEY_SIZE.toLong()).apply {
                    writePropertyKey(this, PKEY_TITLE_FMTID, PKEY_TITLE_PID)
                }

                for (task in jumpListTasksForLang(lang)) {
                    val linkRef = PointerByReference()
                    if (ole32.CoCreateInstance(CLSID_SHELL_LINK, null, CLSCTX_INPROC_SERVER, IID_ISHELL_LINK_W, linkRef) < 0) {
                        continue
                    }
                    val link = linkRef.value ?: continue
                    try {
                        comVtableCall(link, SL_SET_PATH, WString(exePath))
                        comVtableCall(link, SL_SET_ARGUMENTS, WString(task.arg))
                        comVtableCall(link, SL_SET_DESCRIPTION, WString(task.title))
                        comVtableCall(link, SL_SET_ICON_LOCATION, WString(exePath), 0)

                        val propRef = PointerByReference()
                        if (comVtableCall(link, IUNKNOWN_QUERY_INTERFACE, IID_IPROPERTY_STORE, propRef) >= 0) {
                            val propStore = propRef.value
                            if (propStore != null) {
                                try {
                                    val titleStrMem = createUtf16NullTerminatedMemory(task.title)
                                    val propVar = Memory(PROPVARIANT_SIZE.toLong()).apply {
                                        writePropVariantString(this, titleStrMem)
                                    }
                                    comVtableCall(propStore, PS_SET_VALUE, pkeyTitle, propVar)
                                    comVtableCall(propStore, PS_COMMIT)
                                    // Keep titleStrMem alive until Commit completes.
                                    @Suppress("UNUSED_EXPRESSION")
                                    titleStrMem
                                } finally {
                                    releaseComObject(propStore)
                                }
                            }
                        }

                        comVtableCall(collection, OC_ADD_OBJECT, link)
                    } finally {
                        releaseComObject(link)
                    }
                }

                val arrayRef = PointerByReference()
                if (comVtableCall(collection, IUNKNOWN_QUERY_INTERFACE, IID_IOBJECT_ARRAY, arrayRef) < 0) {
                    return@runCatching false
                }
                val objectArray = arrayRef.value ?: return@runCatching false
                try {
                    if (comVtableCall(destList, CDL_ADD_USER_TASKS, objectArray) < 0) {
                        return@runCatching false
                    }
                } finally {
                    releaseComObject(objectArray)
                }

                if (comVtableCall(destList, CDL_COMMIT_LIST) >= 0) {
                    committed = true
                }
            } finally {
                releaseComObject(collection)
            }
            committed
        } finally {
            if (destList != null) {
                if (!committed) {
                    runCatching { comVtableCall(destList, CDL_ABORT_LIST) }
                }
                releaseComObject(destList)
            }
            if (shouldUninit) {
                runCatching { ole32.CoUninitialize() }
            }
        }
    }.getOrDefault(false)
}

/**
 * Manages the Windows Taskbar thumbnail toolbar (`ITaskbarList3`), tooltip, and download progress
 * indicator for a single `ComposeWindow` HWND. All methods must be called on the AWT/Swing EDT.
 */
internal class WindowsTaskbarController(
    private val onPrev: () -> Unit,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
) {
    private var ole32: ShellOle32? = null
    private var user32: ShellUser32? = null
    private var gdi32: ShellGdi32? = null
    private var comInitialized = false

    private var hwnd: Pointer? = null
    private var taskbarList3: Pointer? = null
    private var buttonsAdded = false

    private var prevIcon: Pointer? = null
    private var playIcon: Pointer? = null
    private var pauseIcon: Pointer? = null
    private var nextIcon: Pointer? = null

    private var lastToolbarState = TaskbarToolbarState(
        isPlaying = false,
        canGoPrevious = false,
        canGoNext = false,
        language = "ru",
    )
    private var lastTooltip = "YaWave"
    private var lastProgress: TaskbarDownloadProgress? = null
    private var lastProgressActive = false

    fun attach(windowHwnd: Pointer) {
        if (!isWindowsShellOs()) return
        dispose()

        runCatching {
            val o32 = Native.load("ole32", ShellOle32::class.java)
            val u32 = Native.load("user32", ShellUser32::class.java)
            val g32 = Native.load("gdi32", ShellGdi32::class.java)

            val hr = o32.CoInitializeEx(null, COINIT_APARTMENTTHREADED)
            if (hr < 0 && hr != RPC_E_CHANGED_MODE) return
            comInitialized = hr == S_OK || hr == S_FALSE

            ole32 = o32
            user32 = u32
            gdi32 = g32
            hwnd = windowHwnd

            val iconSize = runCatching { u32.GetSystemMetrics(SM_CXSMICON) }
                .getOrDefault(16)
                .coerceIn(16, 32)
            prevIcon = createGlyphIcon(u32, g32, iconSize, GlyphKind.Prev)
            playIcon = createGlyphIcon(u32, g32, iconSize, GlyphKind.Play)
            pauseIcon = createGlyphIcon(u32, g32, iconSize, GlyphKind.Pause)
            nextIcon = createGlyphIcon(u32, g32, iconSize, GlyphKind.Next)

            if (u32.IsWindowVisible(windowHwnd)) {
                ensureTaskbarInitialized()
            }
        }
    }

    fun onTaskbarButtonCreated() {
        if (hwnd == null) return
        // Re-create ITaskbarList3 on TaskbarButtonCreated (handles Explorer restarts cleanly).
        releaseComObject(taskbarList3)
        taskbarList3 = null
        buttonsAdded = false
        lastProgressActive = false
        ensureTaskbarInitialized()
    }

    fun handleCommand(wParam: Pointer?): Boolean {
        if (wParam == null) return false
        val wp = Pointer.nativeValue(wParam).toInt()
        val notifyCode = (wp ushr 16) and 0xFFFF
        if (notifyCode != THBN_CLICKED) return false
        val buttonId = wp and 0xFFFF
        return when (buttonId) {
            THUMBBAR_BTN_PREV -> {
                onPrev()
                true
            }
            THUMBBAR_BTN_PLAY_PAUSE -> {
                onPlayPause()
                true
            }
            THUMBBAR_BTN_NEXT -> {
                onNext()
                true
            }
            else -> false
        }
    }

    fun updateState(
        toolbarState: TaskbarToolbarState,
        tooltip: String,
        progress: TaskbarDownloadProgress?,
    ) {
        val toolbarChanged = toolbarState != lastToolbarState
        val tooltipChanged = tooltip != lastTooltip
        val progressChanged = progress != lastProgress

        lastToolbarState = toolbarState
        lastTooltip = tooltip
        lastProgress = progress

        val tl3 = taskbarList3 ?: return
        val windowHwnd = hwnd ?: return

        if (toolbarChanged && buttonsAdded) {
            applyButtons(tl3, windowHwnd, updateOnly = true)
        }
        if (tooltipChanged) {
            runCatching { comVtableCall(tl3, TL3_SET_THUMBNAIL_TOOLTIP, windowHwnd, WString(tooltip)) }
        }
        if (progressChanged) {
            applyProgress(tl3, windowHwnd, progress)
        }
    }

    fun dispose() {
        releaseComObject(taskbarList3)
        taskbarList3 = null
        buttonsAdded = false

        val u32 = user32
        if (u32 != null) {
            prevIcon?.let { runCatching { u32.DestroyIcon(it) } }
            playIcon?.let { runCatching { u32.DestroyIcon(it) } }
            pauseIcon?.let { runCatching { u32.DestroyIcon(it) } }
            nextIcon?.let { runCatching { u32.DestroyIcon(it) } }
        }
        prevIcon = null
        playIcon = null
        pauseIcon = null
        nextIcon = null

        if (comInitialized) {
            ole32?.let { runCatching { it.CoUninitialize() } }
            comInitialized = false
        }
        ole32 = null
        user32 = null
        gdi32 = null
        hwnd = null
        lastProgressActive = false
    }

    private fun ensureTaskbarInitialized() {
        val windowHwnd = hwnd ?: return
        val o32 = ole32 ?: return

        if (taskbarList3 == null) {
            val tlRef = PointerByReference()
            if (o32.CoCreateInstance(CLSID_TASKBAR_LIST, null, CLSCTX_INPROC_SERVER, IID_ITASKBAR_LIST3, tlRef) < 0) {
                return
            }
            val ptr = tlRef.value ?: return
            if (comVtableCall(ptr, TL3_HR_INIT) < 0) {
                releaseComObject(ptr)
                return
            }
            taskbarList3 = ptr
        }

        val tl3 = taskbarList3 ?: return
        if (!buttonsAdded) {
            if (applyButtons(tl3, windowHwnd, updateOnly = false)) {
                buttonsAdded = true
            }
        }
        runCatching { comVtableCall(tl3, TL3_SET_THUMBNAIL_TOOLTIP, windowHwnd, WString(lastTooltip)) }
        applyProgress(tl3, windowHwnd, lastProgress)
    }

    private fun applyButtons(tl3: Pointer, windowHwnd: Pointer, updateOnly: Boolean): Boolean {
        val english = stringsForLang(lastToolbarState.language).langCode == "en"
        val prevTip = if (english) "Previous track" else "Предыдущий трек"
        val playTip = if (lastToolbarState.isPlaying) {
            if (english) "Pause" else "Пауза"
        } else {
            if (english) "Play" else "Воспроизвести"
        }
        val nextTip = if (english) "Next track" else "Следующий трек"

        val mask = THB_ICON or THB_TOOLTIP or THB_FLAGS
        val prevFlags = if (lastToolbarState.canGoPrevious) THBF_ENABLED else THBF_DISABLED
        val playFlags = THBF_ENABLED
        val nextFlags = if (lastToolbarState.canGoNext) THBF_ENABLED else THBF_DISABLED

        val buffer = Memory(3L * THUMBBUTTON_STRIDE).apply { clear() }
        writeThumbButton(buffer, 0, mask, THUMBBAR_BTN_PREV, prevIcon, prevTip, prevFlags)
        writeThumbButton(
            buffer,
            1,
            mask,
            THUMBBAR_BTN_PLAY_PAUSE,
            if (lastToolbarState.isPlaying) pauseIcon else playIcon,
            playTip,
            playFlags,
        )
        writeThumbButton(buffer, 2, mask, THUMBBAR_BTN_NEXT, nextIcon, nextTip, nextFlags)

        val slot = if (updateOnly) TL3_THUMB_BAR_UPDATE_BUTTONS else TL3_THUMB_BAR_ADD_BUTTONS
        val hr = runCatching { comVtableCall(tl3, slot, windowHwnd, 3, buffer) }.getOrDefault(-1)
        return hr >= 0
    }

    private fun applyProgress(tl3: Pointer, windowHwnd: Pointer, progress: TaskbarDownloadProgress?) {
        if (progress == null) {
            if (lastProgressActive) {
                runCatching { comVtableCall(tl3, TL3_SET_PROGRESS_STATE, windowHwnd, TBPF_NOPROGRESS) }
                lastProgressActive = false
            }
            return
        }
        lastProgressActive = true
        if (progress.indeterminate) {
            runCatching { comVtableCall(tl3, TL3_SET_PROGRESS_STATE, windowHwnd, TBPF_INDETERMINATE) }
        } else {
            runCatching {
                comVtableCall(tl3, TL3_SET_PROGRESS_STATE, windowHwnd, TBPF_NORMAL)
                comVtableCall(tl3, TL3_SET_PROGRESS_VALUE, windowHwnd, progress.completed, progress.total)
            }
        }
    }

    private enum class GlyphKind { Prev, Play, Pause, Next }

    private fun createGlyphIcon(
        u32: ShellUser32,
        g32: ShellGdi32,
        size: Int,
        kind: GlyphKind,
    ): Pointer? {
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB_PRE)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g.color = Color.WHITE
            drawGlyph(g, size.toFloat(), kind)
        } finally {
            g.dispose()
        }

        val pixels = (img.raster.dataBuffer as DataBufferInt).data
        val bmi = BitmapInfoHeader().apply {
            biSize = size()
            biWidth = size
            biHeight = -size // top-down DIB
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

            val stride = ((size + 15) / 16) * 2
            val maskBytes = ByteArray(stride * size)
            hbmMask = g32.CreateBitmap(size, size, 1, 1, maskBytes) ?: return null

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

    private fun drawGlyph(g: Graphics2D, s: Float, kind: GlyphKind) {
        val pad = s * 0.18f
        val top = pad
        val bottom = s - pad
        val midY = s * 0.5f
        val barW = (s * 0.13f).coerceAtLeast(2f)
        val barArc = barW * 0.4f

        when (kind) {
            GlyphKind.Play -> {
                val left = s * 0.28f
                val right = s * 0.80f
                val tri = Path2D.Float().apply {
                    moveTo(left, top)
                    lineTo(right, midY)
                    lineTo(left, bottom)
                    closePath()
                }
                g.fill(tri)
            }
            GlyphKind.Pause -> {
                val gap = s * 0.16f
                val w = (s * 0.18f).coerceAtLeast(2.5f)
                val leftX = (s - (2f * w + gap)) * 0.5f
                val rightX = leftX + w + gap
                val h = bottom - top
                val arc = w * 0.35f
                g.fill(RoundRectangle2D.Float(leftX, top, w, h, arc, arc))
                g.fill(RoundRectangle2D.Float(rightX, top, w, h, arc, arc))
            }
            GlyphKind.Prev -> {
                g.fill(RoundRectangle2D.Float(pad, top, barW, bottom - top, barArc, barArc))
                val triLeft = pad + barW + s * 0.04f
                val triRight = s - pad
                val tri = Path2D.Float().apply {
                    moveTo(triLeft, midY)
                    lineTo(triRight, top)
                    lineTo(triRight, bottom)
                    closePath()
                }
                g.fill(tri)
            }
            GlyphKind.Next -> {
                val barX = s - pad - barW
                g.fill(RoundRectangle2D.Float(barX, top, barW, bottom - top, barArc, barArc))
                val triLeft = pad
                val triRight = barX - s * 0.04f
                val tri = Path2D.Float().apply {
                    moveTo(triLeft, top)
                    lineTo(triRight, midY)
                    lineTo(triLeft, bottom)
                    closePath()
                }
                g.fill(tri)
            }
        }
        g.stroke = BasicStroke(1f)
    }
}

private fun comVtableCall(receiver: Pointer, slot: Int, vararg args: Any?): Int {
    val vtable = receiver.getPointer(0)
    val fnPtr = vtable.getPointer(slot.toLong() * Native.POINTER_SIZE)
    return Function.getFunction(fnPtr, Function.ALT_CONVENTION).invokeInt(arrayOf(receiver, *args))
}

private fun releaseComObject(ptr: Pointer?) {
    if (ptr != null) {
        runCatching { comVtableCall(ptr, IUNKNOWN_RELEASE) }
    }
}

private interface ShellAppIdLibrary : StdCallLibrary {
    fun SetCurrentProcessExplicitAppUserModelID(appId: WString): Int
}

private interface ShellKernel32 : StdCallLibrary {
    fun CreateMutexW(lpMutexAttributes: Pointer?, bInitialOwner: Boolean, lpName: WString): Pointer?
    fun CloseHandle(hObject: Pointer): Boolean
}

private interface ShellOle32 : StdCallLibrary {
    fun CoInitializeEx(pvReserved: Pointer?, dwCoInit: Int): Int
    fun CoUninitialize()
    fun CoCreateInstance(
        rclsid: ByteArray,
        pUnkOuter: Pointer?,
        dwClsContext: Int,
        riid: ByteArray,
        ppv: PointerByReference,
    ): Int
}

private interface ShellUser32 : StdCallLibrary {
    fun EnumWindows(lpEnumFunc: EnumWindowsProc, lParam: Pointer?): Boolean
    fun GetPropW(hWnd: Pointer, lpString: WString): Pointer?
    fun GetWindowThreadProcessId(hWnd: Pointer, lpdwProcessId: IntByReference): Int
    fun AllowSetForegroundWindow(dwProcessId: Int): Boolean
    fun SendMessageW(hWnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    fun IsWindowVisible(hWnd: Pointer): Boolean
    fun GetSystemMetrics(nIndex: Int): Int
    fun GetDC(hWnd: Pointer?): Pointer?
    fun ReleaseDC(hWnd: Pointer?, hDC: Pointer): Int
    fun CreateIconIndirect(piconinfo: IconInfo): Pointer?
    fun DestroyIcon(hIcon: Pointer): Boolean
}

private interface ShellGdi32 : StdCallLibrary {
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

private interface EnumWindowsProc : StdCallLibrary.StdCallCallback {
    fun invoke(hwnd: Pointer?, lParam: Pointer?): Boolean
}

internal class CopyDataStruct(p: Pointer? = null) : Structure(p) {
    @JvmField var dwData: Pointer? = null
    @JvmField var cbData: Int = 0
    @JvmField var lpData: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf("dwData", "cbData", "lpData")
}

internal class BitmapInfoHeader : Structure() {
    @JvmField var biSize: Int = 0
    @JvmField var biWidth: Int = 0
    @JvmField var biHeight: Int = 0
    @JvmField var biPlanes: Short = 0
    @JvmField var biBitCount: Short = 0
    @JvmField var biCompression: Int = 0
    @JvmField var biSizeImage: Int = 0
    @JvmField var biXPelsPerMeter: Int = 0
    @JvmField var biYPelsPerMeter: Int = 0
    @JvmField var biClrUsed: Int = 0
    @JvmField var biClrImportant: Int = 0

    override fun getFieldOrder(): List<String> = listOf(
        "biSize", "biWidth", "biHeight", "biPlanes", "biBitCount", "biCompression",
        "biSizeImage", "biXPelsPerMeter", "biYPelsPerMeter", "biClrUsed", "biClrImportant",
    )
}

internal class IconInfo : Structure() {
    @JvmField var fIcon: Int = 0
    @JvmField var xHotspot: Int = 0
    @JvmField var yHotspot: Int = 0
    @JvmField var hbmMask: Pointer? = null
    @JvmField var hbmColor: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf(
        "fIcon", "xHotspot", "yHotspot", "hbmMask", "hbmColor",
    )
}

// 0-based COM vtable slots
private const val IUNKNOWN_QUERY_INTERFACE = 0
private const val IUNKNOWN_RELEASE = 2

private const val TL3_HR_INIT = 3
private const val TL3_SET_PROGRESS_VALUE = 9
private const val TL3_SET_PROGRESS_STATE = 10
private const val TL3_THUMB_BAR_ADD_BUTTONS = 15
private const val TL3_THUMB_BAR_UPDATE_BUTTONS = 16
private const val TL3_SET_THUMBNAIL_TOOLTIP = 19

private const val CDL_SET_APP_ID = 3
private const val CDL_BEGIN_LIST = 4
private const val CDL_ADD_USER_TASKS = 7
private const val CDL_COMMIT_LIST = 8
private const val CDL_ABORT_LIST = 11

private const val OC_ADD_OBJECT = 5

private const val SL_SET_DESCRIPTION = 7
private const val SL_SET_ARGUMENTS = 11
private const val SL_SET_ICON_LOCATION = 17
private const val SL_SET_PATH = 20

private const val PS_SET_VALUE = 6
private const val PS_COMMIT = 7

private const val PKEY_TITLE_FMTID = "F29F85E0-4FF9-1068-AB91-08002B27B3D9"
private const val PKEY_TITLE_PID = 2

private val CLSID_TASKBAR_LIST = winRtGuidBytes("56FDF344-FD6D-11D0-958A-006097C9A090")
private val IID_ITASKBAR_LIST3 = winRtGuidBytes("EA1AFB91-9E28-4B86-90E9-9E9F8A5EEFAF")

private val CLSID_DESTINATION_LIST = winRtGuidBytes("77F10CF0-3DB5-4966-B520-B7C54FD35ED6")
private val IID_ICUSTOM_DESTINATION_LIST = winRtGuidBytes("6332DEBF-87B5-4670-90C0-5E57B408A49E")

private val CLSID_ENUMERABLE_OBJECT_COLLECTION = winRtGuidBytes("2D3468C1-36A7-43B6-AC24-D3F02FD9607A")
private val IID_IOBJECT_COLLECTION = winRtGuidBytes("5632B1A4-E38A-400A-928A-D4CD63230295")
private val IID_IOBJECT_ARRAY = winRtGuidBytes("92CA9DCD-5622-4BBA-A805-5E9F541BD8C9")

private val CLSID_SHELL_LINK = winRtGuidBytes("00021401-0000-0000-C000-000000000046")
private val IID_ISHELL_LINK_W = winRtGuidBytes("000214F9-0000-0000-C000-000000000046")
private val IID_IPROPERTY_STORE = winRtGuidBytes("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99")
