package com.yawave.app.ui.shell

import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.ByteByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

internal fun isWindowsMediaOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean {
    val lower = osName.lowercase()
    return lower.startsWith("windows") || (lower.contains("win") && !lower.contains("darwin"))
}

// Windows GUID stores Data1 (LE32), Data2 (LE16), Data3 (LE16), Data4 (BE64).
internal fun winRtGuidBytes(value: String): ByteArray {
    val id = UUID.fromString(value)
    val high = id.mostSignificantBits
    return ByteBuffer.allocate(16)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putInt((high ushr 32).toInt())
        .putShort((high ushr 16).toShort())
        .putShort(high.toShort())
        .order(ByteOrder.BIG_ENDIAN)
        .putLong(id.leastSignificantBits)
        .array()
}

private const val WINRT_TICKS_PER_MS = 10_000L
private const val WINRT_TICKS_PER_SEC = 10_000_000.0
private const val MAX_MS_FOR_WINRT_TICKS = Long.MAX_VALUE / WINRT_TICKS_PER_MS

internal fun msToWinRtTicks(ms: Long): Long =
    ms.coerceIn(0L, MAX_MS_FOR_WINRT_TICKS) * WINRT_TICKS_PER_MS

internal fun winRtTicksToSeconds(ticks: Long): Float =
    (ticks.coerceAtLeast(0L).toDouble() / WINRT_TICKS_PER_SEC).toFloat()

internal data class SmtcTimelineTicks(
    val startTicks: Long,
    val endTicks: Long,
    val minSeekTicks: Long,
    val maxSeekTicks: Long,
    val positionTicks: Long,
)

internal fun computeSmtcTimelineTicks(durationMs: Long, positionMs: Long): SmtcTimelineTicks {
    if (durationMs <= 0L) {
        return SmtcTimelineTicks(
            startTicks = 0L,
            endTicks = 0L,
            minSeekTicks = 0L,
            maxSeekTicks = 0L,
            positionTicks = 0L,
        )
    }
    val endMs = maxOf(durationMs, positionMs, 0L)
    val posMs = positionMs.coerceIn(0L, endMs)
    val endTicks = msToWinRtTicks(endMs)
    return SmtcTimelineTicks(
        startTicks = 0L,
        endTicks = endTicks,
        minSeekTicks = 0L,
        maxSeekTicks = endTicks,
        positionTicks = msToWinRtTicks(posMs),
    )
}

internal fun mapSmtcButtonToAction(buttonCode: Int): SystemMediaAction? = when (buttonCode) {
    SMTC_BUTTON_PLAY -> SystemMediaAction.Play
    SMTC_BUTTON_PAUSE -> SystemMediaAction.Pause
    SMTC_BUTTON_STOP -> SystemMediaAction.Stop
    SMTC_BUTTON_NEXT -> SystemMediaAction.NextTrack
    SMTC_BUTTON_PREVIOUS -> SystemMediaAction.PrevTrack
    else -> null
}

internal fun mapRepeatModeToSmtcAutoRepeatMode(repeatMode: RepeatMode): Int = when (repeatMode) {
    RepeatMode.Off -> SMTC_AUTO_REPEAT_NONE
    RepeatMode.One -> SMTC_AUTO_REPEAT_TRACK
    RepeatMode.All -> SMTC_AUTO_REPEAT_LIST
}

internal fun mapSmtcAutoRepeatModeToRepeatMode(modeCode: Int): RepeatMode? = when (modeCode) {
    SMTC_AUTO_REPEAT_NONE -> RepeatMode.Off
    SMTC_AUTO_REPEAT_TRACK -> RepeatMode.One
    SMTC_AUTO_REPEAT_LIST -> RepeatMode.All
    else -> null
}

/**
 * Coordinates timeline pushes for Windows SMTC: suppresses 250ms tick spam while catching
 * seek jumps (> [driftThresholdMs]), forced syncs, and periodic refreshes during playback.
 */
internal class SmtcTimelineSyncCoordinator(
    private val driftThresholdMs: Long = 900L,
    private val periodicRefreshMs: Long = 4_500L,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val tracker = NowPlayingSyncTracker(driftThresholdMs = driftThresholdMs, clockMs = clockMs)
    private var lastMetadataKey: NowPlayingSyncTracker.PublishKey? = null
    private var lastPushMs: Long = Long.MIN_VALUE

    fun requestForceSync() {
        synchronized(lock) {
            tracker.requestForceSync()
        }
    }

    private fun metadataIdentityKey(metadata: PlatformMediaMetadata?): NowPlayingSyncTracker.PublishKey? =
        metadata?.toPublishKey()?.copy(rateHundredths = 0, isBuffering = false)

    fun recordMetadataPublished(metadata: PlatformMediaMetadata?) {
        synchronized(lock) {
            lastMetadataKey = metadataIdentityKey(metadata)
            tracker.recordPublished(metadata)
            lastPushMs = if (metadata != null) clockMs() else Long.MIN_VALUE
        }
    }

    fun shouldPushTimelineOnly(metadata: PlatformMediaMetadata): Boolean {
        synchronized(lock) {
            val key = metadataIdentityKey(metadata)
            // Metadata/play-state changes are published via updateMetadata() in LaunchedEffect.
            if (key != lastMetadataKey) return false

            val now = clockMs()
            if (tracker.shouldPublish(metadata)) {
                lastPushMs = now
                return true
            }
            if (metadata.isPlaying && !metadata.isBuffering && lastPushMs != Long.MIN_VALUE && (now - lastPushMs) >= periodicRefreshMs) {
                tracker.recordPublished(metadata)
                lastPushMs = now
                return true
            }
            return false
        }
    }
}

internal interface SmtcCombase : StdCallLibrary {
    fun RoInitialize(initType: Int): Int
    fun RoUninitialize()
    fun RoActivateInstance(activatableClassId: Pointer?, instance: PointerByReference): Int
    fun RoGetActivationFactory(activatableClassId: Pointer?, iid: ByteArray, factory: PointerByReference): Int
    fun WindowsCreateString(sourceString: WString?, length: Int, string: PointerByReference): Int
    fun WindowsDeleteString(string: Pointer?): Int
}

internal interface SmtcShlwapi : StdCallLibrary {
    fun SHCreateMemStream(pInit: ByteArray, cbInit: Int): Pointer?
}

internal interface SmtcShcore : StdCallLibrary {
    fun CreateRandomAccessStreamOverStream(
        stream: Pointer,
        options: Int,
        riid: ByteArray,
        ppv: PointerByReference,
    ): Int
}

internal interface SmtcKernel32 : StdCallLibrary {
    fun GetModuleHandleW(lpModuleName: WString?): Pointer?
}

internal interface SmtcUser32 : StdCallLibrary {
    fun RegisterClassExW(lpwcx: WndClassExW): Short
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

internal interface QiCallback : StdCallLibrary.StdCallCallback {
    fun invoke(thisPtr: Pointer?, riid: Pointer?, ppvObject: Pointer?): Int
}

internal interface RefCallback : StdCallLibrary.StdCallCallback {
    fun invoke(thisPtr: Pointer?): Int
}

internal interface InvokeCallback : StdCallLibrary.StdCallCallback {
    fun invoke(thisPtr: Pointer?, sender: Pointer?, args: Pointer?): Int
}

internal interface SmtcWindowProc : StdCallLibrary.StdCallCallback {
    fun invoke(windowHandle: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
}

internal class WndClassExW : Structure() {
    @JvmField var cbSize: Int = 0
    @JvmField var style: Int = 0
    @JvmField var lpfnWndProc: SmtcWindowProc? = null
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

internal data class WindowsMediaCallbacks(
    val onAction: (SystemMediaAction) -> Unit,
    val onSeekToSec: (Float) -> Unit,
    val onSetShuffle: (Boolean) -> Unit = {},
    val onSetRepeatMode: (RepeatMode) -> Unit = {},
)

/**
 * Windows SystemMediaTransportControls (SMTC) integration over WinRT COM ABI.
 * All COM/WinRT calls execute on a dedicated STA thread with a hidden top-level Win32 message window.
 */
internal class WindowsMediaController(
    private val callbacks: WindowsMediaCallbacks,
    private val dispatch: (() -> Unit) -> Unit = { action -> SwingUtilities.invokeLater(action) },
    private val isWindows: () -> Boolean = { isWindowsMediaOs() },
) : AutoCloseable {
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val taskQueue = ConcurrentLinkedQueue<() -> Unit>()

    @Volatile
    private var staThread: Thread? = null

    @Volatile
    private var hwnd: Pointer? = null

    @Volatile
    private var user32: SmtcUser32? = null

    fun start(): Boolean {
        if (!isWindows() || closed.get()) return false
        if (!started.compareAndSet(false, true)) return false

        val initDone = CountDownLatch(1)
        val initOk = AtomicBoolean(false)

        val thread = Thread({
            runStaLoop(initDone, initOk)
        }, "yawave-win-smtc").apply {
            isDaemon = true
        }
        staThread = thread
        thread.start()

        val completed = runCatching { initDone.await(5, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!completed || !initOk.get()) {
            close()
            return false
        }
        return true
    }

    fun updateMetadata(metadata: PlatformMediaMetadata?, coverBytes: ByteArray?) {
        if (!started.get() || closed.get()) return
        val coverCopy = coverBytes?.copyOf()
        enqueueOnSta { session ->
            session.applyMetadata(metadata, coverCopy)
        }
    }

    fun updateTimeline(metadata: PlatformMediaMetadata) {
        if (!started.get() || closed.get()) return
        enqueueOnSta { session ->
            session.applyTimeline(metadata)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val window = hwnd
        val u32 = user32
        val thread = staThread
        if (window != null && u32 != null) {
            taskQueue.offer {
                activeSession?.shutdown()
                runCatching { u32.DestroyWindow(window) }
            }
            runCatching { u32.PostMessageW(window, WM_DRAIN_QUEUE, null, null) }
        }
        if (thread != null && Thread.currentThread() !== thread) {
            runCatching { thread.join(2_000L) }
        }
        staThread = null
        hwnd = null
        user32 = null
    }

    @Volatile
    private var activeSession: StaSmtcSession? = null

    private fun enqueueOnSta(work: (StaSmtcSession) -> Unit) {
        val window = hwnd ?: return
        val u32 = user32 ?: return
        taskQueue.offer {
            if (closed.get()) return@offer
            activeSession?.let { session ->
                runCatching { work(session) }
            }
        }
        runCatching { u32.PostMessageW(window, WM_DRAIN_QUEUE, null, null) }
    }

    private fun runStaLoop(initDone: CountDownLatch, initOk: AtomicBoolean) {
        var combase: SmtcCombase? = null
        var u32: SmtcUser32? = null
        var hInstance: Pointer? = null
        var className: String? = null
        var window: Pointer? = null
        var roInitialized = false
        var session: StaSmtcSession? = null

        try {
            val cb = Native.load("combase", SmtcCombase::class.java)
            val shlwapi = Native.load("shlwapi", SmtcShlwapi::class.java)
            val shcore = Native.load("shcore", SmtcShcore::class.java)
            val k32 = Native.load("kernel32", SmtcKernel32::class.java)
            val user = Native.load("user32", SmtcUser32::class.java)
            combase = cb
            u32 = user
            user32 = user

            val roHr = cb.RoInitialize(RO_INIT_SINGLETHREADED)
            if (roHr < 0) return
            roInitialized = true

            hInstance = k32.GetModuleHandleW(null)
            val uniqueClass = "YaWaveSmtcWindow_${CLASS_COUNTER.incrementAndGet()}"
            val classNameW = WString(uniqueClass)

            // Hold strong reference to window proc for the lifetime of the hidden window.
            val wndProc = object : SmtcWindowProc {
                override fun invoke(windowHandle: Pointer?, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer? {
                    return when (uMsg) {
                        WM_DRAIN_QUEUE -> {
                            drainQueue()
                            null
                        }
                        WM_CLOSE -> {
                            if (windowHandle != null) user.DestroyWindow(windowHandle)
                            null
                        }
                        WM_DESTROY -> {
                            user.PostQuitMessage(0)
                            null
                        }
                        else -> user.DefWindowProcW(windowHandle, uMsg, wParam, lParam)
                    }
                }
            }

            val wc = WndClassExW().apply {
                this.lpfnWndProc = wndProc
                this.hInstance = hInstance
                this.lpszClassName = classNameW
                this.cbSize = size()
            }
            if (user.RegisterClassExW(wc).toInt() == 0) return
            className = uniqueClass

            // Top-level WS_OVERLAPPEDWINDOW without WS_VISIBLE (SMTC requires a non-message-only top-level HWND).
            window = user.CreateWindowExW(
                0,
                classNameW,
                WString("YaWave SMTC"),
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

            session = StaSmtcSession(
                combase = cb,
                shlwapi = shlwapi,
                shcore = shcore,
                hwnd = window,
                closed = closed,
                callbacks = callbacks,
                dispatch = dispatch,
            )
            if (!session.initialize()) {
                session.shutdown()
                session = null
                return
            }
            activeSession = session
            initOk.set(true)
            initDone.countDown()

            val msg = WinMsg()
            while (true) {
                val res = user.GetMessageW(msg, null, 0, 0)
                if (res <= 0) break
                user.TranslateMessage(msg)
                user.DispatchMessageW(msg)
            }
            // Keep wndProc reachable until message loop terminates.
            @Suppress("UNUSED_EXPRESSION")
            wndProc
        } catch (_: Throwable) {
            // Gracefully degrade on unsupported Windows environments.
        } finally {
            activeSession = null
            runCatching { session?.shutdown() }
            if (window != null && u32 != null) {
                runCatching { u32.DestroyWindow(window) }
            }
            hwnd = null
            if (className != null && u32 != null) {
                runCatching { u32.UnregisterClassW(WString(className), hInstance) }
            }
            if (roInitialized && combase != null) {
                runCatching { combase.RoUninitialize() }
            }
            initDone.countDown()
        }
    }

    private fun drainQueue() {
        while (true) {
            val task = taskQueue.poll() ?: break
            runCatching { task() }
        }
    }
}

private class StaSmtcSession(
    private val combase: SmtcCombase,
    private val shlwapi: SmtcShlwapi,
    private val shcore: SmtcShcore,
    private val hwnd: Pointer,
    private val closed: AtomicBoolean,
    private val callbacks: WindowsMediaCallbacks,
    private val dispatch: (() -> Unit) -> Unit,
) {
    private var smtc: Pointer? = null
    private var smtc2: Pointer? = null
    private var timelineProps: Pointer? = null
    private var rasRefFactory: Pointer? = null

    private var buttonHandler: ComTypedEventHandler? = null
    private var buttonToken: Long = 0L
    private var hasButtonToken: Boolean = false

    private var seekHandler: ComTypedEventHandler? = null
    private var seekToken: Long = 0L
    private var hasSeekToken: Boolean = false

    private var shuffleHandler: ComTypedEventHandler? = null
    private var shuffleToken: Long = 0L
    private var hasShuffleToken: Boolean = false

    private var autoRepeatHandler: ComTypedEventHandler? = null
    private var autoRepeatToken: Long = 0L
    private var hasAutoRepeatToken: Boolean = false

    private var shutdownDone = false

    fun initialize(): Boolean {
        val interopPtr = getActivationFactory(CLASS_SMTC, IID_SMTC_INTEROP) ?: return false
        val smtcPtr = try {
            val out = PointerByReference()
            val hr = vtableCall(interopPtr, INTEROP_GET_FOR_WINDOW, hwnd, IID_SMTC, out)
            if (hr < 0) null else out.value
        } finally {
            releaseCom(interopPtr)
        } ?: return false
        smtc = smtcPtr

        val smtc2Out = PointerByReference()
        if (vtableCall(smtcPtr, IUNKNOWN_QUERY_INTERFACE, IID_SMTC2, smtc2Out) >= 0) {
            smtc2 = smtc2Out.value
        }

        val btnHandler = ComTypedEventHandler(IID_TYPED_EVENT_HANDLER_BUTTON_PRESSED) { _, args ->
            if (closed.get() || args == null) return@ComTypedEventHandler
            val btnRef = IntByReference()
            if (vtableCall(args, BUTTON_EVENT_ARGS_GET_BUTTON, btnRef) >= 0) {
                val action = mapSmtcButtonToAction(btnRef.value) ?: return@ComTypedEventHandler
                dispatch { callbacks.onAction(action) }
            }
        }
        val btnTokenRef = LongByReference()
        if (vtableCall(smtcPtr, SMTC_ADD_BUTTON_PRESSED, btnHandler.comPtr, btnTokenRef) >= 0) {
            buttonHandler = btnHandler
            buttonToken = btnTokenRef.value
            hasButtonToken = true
        }

        smtc2?.let { s2 ->
            val posHandler = ComTypedEventHandler(IID_TYPED_EVENT_HANDLER_POSITION_CHANGE) { _, args ->
                if (closed.get() || args == null) return@ComTypedEventHandler
                val posRef = LongByReference()
                if (vtableCall(args, POSITION_EVENT_ARGS_GET_REQUESTED_POSITION, posRef) >= 0) {
                    val targetSec = winRtTicksToSeconds(posRef.value)
                    if (targetSec.isFinite()) {
                        dispatch { callbacks.onSeekToSec(targetSec.coerceAtLeast(0f)) }
                    }
                }
            }
            val posTokenRef = LongByReference()
            if (vtableCall(s2, SMTC2_ADD_PLAYBACK_POSITION_CHANGE_REQUESTED, posHandler.comPtr, posTokenRef) >= 0) {
                seekHandler = posHandler
                seekToken = posTokenRef.value
                hasSeekToken = true
            }

            val shufHandler = ComTypedEventHandler(IID_TYPED_EVENT_HANDLER_SHUFFLE_ENABLED_CHANGE) { _, args ->
                if (closed.get() || args == null) return@ComTypedEventHandler
                val shuffleRef = ByteByReference()
                if (vtableCall(args, SHUFFLE_EVENT_ARGS_GET_REQUESTED_SHUFFLE, shuffleRef) >= 0) {
                    val requested = shuffleRef.value.toInt() != 0
                    dispatch { callbacks.onSetShuffle(requested) }
                }
            }
            val shufTokenRef = LongByReference()
            if (vtableCall(s2, SMTC2_ADD_SHUFFLE_ENABLED_CHANGE_REQUESTED, shufHandler.comPtr, shufTokenRef) >= 0) {
                shuffleHandler = shufHandler
                shuffleToken = shufTokenRef.value
                hasShuffleToken = true
            }

            val repeatHandler = ComTypedEventHandler(IID_TYPED_EVENT_HANDLER_AUTO_REPEAT_MODE_CHANGE) { _, args ->
                if (closed.get() || args == null) return@ComTypedEventHandler
                val repeatRef = IntByReference()
                if (vtableCall(args, AUTO_REPEAT_EVENT_ARGS_GET_REQUESTED_MODE, repeatRef) >= 0) {
                    val mode = mapSmtcAutoRepeatModeToRepeatMode(repeatRef.value) ?: return@ComTypedEventHandler
                    dispatch { callbacks.onSetRepeatMode(mode) }
                }
            }
            val repeatTokenRef = LongByReference()
            if (vtableCall(s2, SMTC2_ADD_AUTO_REPEAT_MODE_CHANGE_REQUESTED, repeatHandler.comPtr, repeatTokenRef) >= 0) {
                autoRepeatHandler = repeatHandler
                autoRepeatToken = repeatTokenRef.value
                hasAutoRepeatToken = true
            }
        }

        return true
    }

    fun applyMetadata(metadata: PlatformMediaMetadata?, coverBytes: ByteArray?) {
        val smtcPtr = smtc ?: return
        if (metadata == null) {
            vtableCall(smtcPtr, SMTC_PUT_PLAYBACK_STATUS, PLAYBACK_STATUS_CLOSED)
            vtableCall(smtcPtr, SMTC_PUT_IS_ENABLED, 0.toByte())
            withDisplayUpdater(smtcPtr) { updater ->
                vtableCall(updater, UPDATER_CLEAR_ALL)
                vtableCall(updater, UPDATER_UPDATE)
            }
            smtc2?.let { s2 ->
                vtableCall(s2, SMTC2_PUT_SHUFFLE_ENABLED, 0.toByte())
                vtableCall(s2, SMTC2_PUT_AUTO_REPEAT_MODE, SMTC_AUTO_REPEAT_NONE)
                applyTimelineTicks(s2, SmtcTimelineTicks(0L, 0L, 0L, 0L, 0L))
            }
            return
        }

        vtableCall(smtcPtr, SMTC_PUT_IS_ENABLED, 1.toByte())
        vtableCall(smtcPtr, SMTC_PUT_IS_PLAY_ENABLED, 1.toByte())
        vtableCall(smtcPtr, SMTC_PUT_IS_PAUSE_ENABLED, 1.toByte())
        vtableCall(smtcPtr, SMTC_PUT_IS_STOP_ENABLED, 1.toByte())
        vtableCall(smtcPtr, SMTC_PUT_IS_NEXT_ENABLED, if (metadata.canGoNext) 1.toByte() else 0.toByte())
        vtableCall(smtcPtr, SMTC_PUT_IS_PREVIOUS_ENABLED, if (metadata.canGoPrevious) 1.toByte() else 0.toByte())
        vtableCall(
            smtcPtr,
            SMTC_PUT_PLAYBACK_STATUS,
            if (metadata.isPlaying) PLAYBACK_STATUS_PLAYING else PLAYBACK_STATUS_PAUSED,
        )

        withDisplayUpdater(smtcPtr) { updater ->
            vtableCall(updater, UPDATER_CLEAR_ALL)
            // Type must be set after ClearAll().
            vtableCall(updater, UPDATER_PUT_TYPE, MEDIA_PLAYBACK_TYPE_MUSIC)
            withHString(metadata.trackId) { hTrackId ->
                vtableCall(updater, UPDATER_PUT_APP_MEDIA_ID, hTrackId)
            }

            val musicRef = PointerByReference()
            if (vtableCall(updater, UPDATER_GET_MUSIC_PROPERTIES, musicRef) >= 0) {
                val musicProps = musicRef.value
                if (musicProps != null) {
                    try {
                        withHString(metadata.title) { hTitle ->
                            vtableCall(musicProps, MUSIC_PUT_TITLE, hTitle)
                        }
                        withHString(metadata.artists.joinToString(", ")) { hArtist ->
                            vtableCall(musicProps, MUSIC_PUT_ARTIST, hArtist)
                        }
                        val music2Ref = PointerByReference()
                        if (vtableCall(musicProps, IUNKNOWN_QUERY_INTERFACE, IID_MUSIC_DISPLAY_PROPERTIES_2, music2Ref) >= 0) {
                            val musicProps2 = music2Ref.value
                            if (musicProps2 != null) {
                                try {
                                    withHString(metadata.album) { hAlbum ->
                                        vtableCall(musicProps2, MUSIC2_PUT_ALBUM_TITLE, hAlbum)
                                    }
                                } finally {
                                    releaseCom(musicProps2)
                                }
                            }
                        }
                    } finally {
                        releaseCom(musicProps)
                    }
                }
            }

            if (coverBytes != null && coverBytes.isNotEmpty()) {
                val thumbRef = createThumbnailStreamReference(coverBytes)
                if (thumbRef != null) {
                    try {
                        vtableCall(updater, UPDATER_PUT_THUMBNAIL, thumbRef)
                    } finally {
                        releaseCom(thumbRef)
                    }
                }
            }

            vtableCall(updater, UPDATER_UPDATE)
        }

        smtc2?.let { s2 ->
            vtableCall(s2, SMTC2_PUT_PLAYBACK_RATE, resolveSmtcPlaybackRate(metadata))
            vtableCall(s2, SMTC2_PUT_SHUFFLE_ENABLED, if (metadata.isShuffled) 1.toByte() else 0.toByte())
            vtableCall(s2, SMTC2_PUT_AUTO_REPEAT_MODE, mapRepeatModeToSmtcAutoRepeatMode(metadata.repeatMode))
        }
        applyTimeline(metadata)
    }

    fun applyTimeline(metadata: PlatformMediaMetadata) {
        val s2 = smtc2 ?: return
        vtableCall(s2, SMTC2_PUT_PLAYBACK_RATE, resolveSmtcPlaybackRate(metadata))
        applyTimelineTicks(s2, computeSmtcTimelineTicks(metadata.durationMs, metadata.positionMs))
    }

    private fun resolveSmtcPlaybackRate(metadata: PlatformMediaMetadata): Double =
        if (metadata.isPlaying && !metadata.isBuffering) {
            metadata.playbackRate.toDouble()
                .takeIf { it.isFinite() && it > 0.0 }
                ?.coerceIn(0.25, 4.0)
                ?: 1.0
        } else {
            0.0
        }

    private fun applyTimelineTicks(s2: Pointer, ticks: SmtcTimelineTicks) {
        val props = getOrCreateTimelineProperties() ?: return
        vtableCall(props, TIMELINE_PUT_START_TIME, ticks.startTicks)
        vtableCall(props, TIMELINE_PUT_END_TIME, ticks.endTicks)
        vtableCall(props, TIMELINE_PUT_MIN_SEEK_TIME, ticks.minSeekTicks)
        vtableCall(props, TIMELINE_PUT_MAX_SEEK_TIME, ticks.maxSeekTicks)
        vtableCall(props, TIMELINE_PUT_POSITION, ticks.positionTicks)
        vtableCall(s2, SMTC2_UPDATE_TIMELINE_PROPERTIES, props)
    }

    fun shutdown() {
        if (shutdownDone) return
        shutdownDone = true

        val smtcPtr = smtc
        val smtc2Ptr = smtc2

        if (smtcPtr != null && hasButtonToken) {
            runCatching { vtableCall(smtcPtr, SMTC_REMOVE_BUTTON_PRESSED, buttonToken) }
            hasButtonToken = false
        }
        if (smtc2Ptr != null && hasSeekToken) {
            runCatching { vtableCall(smtc2Ptr, SMTC2_REMOVE_PLAYBACK_POSITION_CHANGE_REQUESTED, seekToken) }
            hasSeekToken = false
        }
        if (smtc2Ptr != null && hasShuffleToken) {
            runCatching { vtableCall(smtc2Ptr, SMTC2_REMOVE_SHUFFLE_ENABLED_CHANGE_REQUESTED, shuffleToken) }
            hasShuffleToken = false
        }
        if (smtc2Ptr != null && hasAutoRepeatToken) {
            runCatching { vtableCall(smtc2Ptr, SMTC2_REMOVE_AUTO_REPEAT_MODE_CHANGE_REQUESTED, autoRepeatToken) }
            hasAutoRepeatToken = false
        }

        // Release handler JVM references only after remove_* has unregistered them from WinRT.
        buttonHandler = null
        seekHandler = null
        shuffleHandler = null
        autoRepeatHandler = null

        if (smtcPtr != null) {
            runCatching {
                vtableCall(smtcPtr, SMTC_PUT_PLAYBACK_STATUS, PLAYBACK_STATUS_CLOSED)
                vtableCall(smtcPtr, SMTC_PUT_IS_ENABLED, 0.toByte())
            }
        }

        releaseCom(timelineProps)
        timelineProps = null
        releaseCom(rasRefFactory)
        rasRefFactory = null
        releaseCom(smtc2Ptr)
        smtc2 = null
        releaseCom(smtcPtr)
        smtc = null
    }

    private inline fun withDisplayUpdater(smtcPtr: Pointer, block: (Pointer) -> Unit) {
        val updaterRef = PointerByReference()
        if (vtableCall(smtcPtr, SMTC_GET_DISPLAY_UPDATER, updaterRef) < 0) return
        val updater = updaterRef.value ?: return
        try {
            block(updater)
        } finally {
            releaseCom(updater)
        }
    }

    private fun createThumbnailStreamReference(coverBytes: ByteArray): Pointer? {
        val memStream = shlwapi.SHCreateMemStream(coverBytes, coverBytes.size) ?: return null
        return try {
            val rasRef = PointerByReference()
            val hrRas = shcore.CreateRandomAccessStreamOverStream(
                memStream,
                BSOS_DEFAULT,
                IID_IRANDOM_ACCESS_STREAM,
                rasRef,
            )
            val ras = if (hrRas >= 0) rasRef.value else null
            if (ras == null) return null
            try {
                val factory = getOrCreateRasRefFactory() ?: return null
                val outThumb = PointerByReference()
                val hrThumb = vtableCall(factory, RAS_REF_STATICS_CREATE_FROM_STREAM, ras, outThumb)
                if (hrThumb >= 0) outThumb.value else null
            } finally {
                releaseCom(ras)
            }
        } finally {
            releaseCom(memStream)
        }
    }

    private fun getOrCreateRasRefFactory(): Pointer? {
        rasRefFactory?.let { return it }
        return getActivationFactory(CLASS_RANDOM_ACCESS_STREAM_REFERENCE, IID_IRANDOM_ACCESS_STREAM_REFERENCE_STATICS)
            ?.also { rasRefFactory = it }
    }

    private fun getOrCreateTimelineProperties(): Pointer? {
        timelineProps?.let { return it }
        val inspectable = activateInstance(CLASS_SMTC_TIMELINE_PROPERTIES) ?: return null
        return try {
            val out = PointerByReference()
            val hr = vtableCall(inspectable, IUNKNOWN_QUERY_INTERFACE, IID_SMTC_TIMELINE_PROPERTIES, out)
            if (hr >= 0) out.value?.also { timelineProps = it } else null
        } finally {
            releaseCom(inspectable)
        }
    }

    private fun getActivationFactory(className: String, iid: ByteArray): Pointer? =
        withHString(className) { hClass ->
            val out = PointerByReference()
            val hr = combase.RoGetActivationFactory(hClass, iid, out)
            if (hr >= 0) out.value else null
        }

    private fun activateInstance(className: String): Pointer? =
        withHString(className) { hClass ->
            val out = PointerByReference()
            val hr = combase.RoActivateInstance(hClass, out)
            if (hr >= 0) out.value else null
        }

    private inline fun <T> withHString(value: String, block: (Pointer?) -> T): T {
        if (value.isEmpty()) return block(null)
        val ref = PointerByReference()
        val hr = combase.WindowsCreateString(WString(value), value.length, ref)
        val hstr = if (hr >= 0) ref.value else null
        return try {
            block(hstr)
        } finally {
            if (hstr != null) {
                runCatching { combase.WindowsDeleteString(hstr) }
            }
        }
    }

    private fun releaseCom(ptr: Pointer?) {
        if (ptr != null) {
            runCatching { vtableCall(ptr, IUNKNOWN_RELEASE) }
        }
    }

    private fun vtableCall(receiver: Pointer, slot: Int, vararg args: Any?): Int {
        val vtable = receiver.getPointer(0)
        val fnPtr = vtable.getPointer(slot.toLong() * Native.POINTER_SIZE)
        return Function.getFunction(fnPtr, Function.ALT_CONVENTION).invokeInt(arrayOf(receiver, *args))
    }
}

private class ComTypedEventHandler(
    private val iid: ByteArray,
    private val onInvoke: (sender: Pointer?, args: Pointer?) -> Unit,
) {
    private val refCount = AtomicInteger(1)

    private val queryInterfaceCb = object : QiCallback {
        override fun invoke(thisPtr: Pointer?, riid: Pointer?, ppvObject: Pointer?): Int {
            if (ppvObject == null) return E_POINTER
            if (riid == null) {
                ppvObject.setPointer(0, null)
                return E_POINTER
            }
            val requested = riid.getByteArray(0, 16)
            return if (
                requested.contentEquals(IID_IUNKNOWN) ||
                requested.contentEquals(IID_IAGILE_OBJECT) ||
                requested.contentEquals(iid)
            ) {
                refCount.incrementAndGet()
                ppvObject.setPointer(0, thisPtr)
                S_OK
            } else {
                ppvObject.setPointer(0, null)
                E_NOINTERFACE
            }
        }
    }

    private val addRefCb = object : RefCallback {
        override fun invoke(thisPtr: Pointer?): Int = refCount.incrementAndGet()
    }

    private val releaseCb = object : RefCallback {
        override fun invoke(thisPtr: Pointer?): Int = refCount.decrementAndGet().coerceAtLeast(0)
    }

    private val invokeCb = object : InvokeCallback {
        override fun invoke(thisPtr: Pointer?, sender: Pointer?, args: Pointer?): Int {
            runCatching { onInvoke(sender, args) }
            return S_OK
        }
    }

    private val vtableMem = Memory(4L * Native.POINTER_SIZE).apply {
        val ptrSize = Native.POINTER_SIZE.toLong()
        setPointer(0L * ptrSize, CallbackReference.getFunctionPointer(queryInterfaceCb))
        setPointer(1L * ptrSize, CallbackReference.getFunctionPointer(addRefCb))
        setPointer(2L * ptrSize, CallbackReference.getFunctionPointer(releaseCb))
        setPointer(3L * ptrSize, CallbackReference.getFunctionPointer(invokeCb))
    }

    val comPtr: Memory = Memory(Native.POINTER_SIZE.toLong()).apply {
        setPointer(0, vtableMem)
    }
}

private val CLASS_COUNTER = AtomicInteger(0)

private const val RO_INIT_SINGLETHREADED = 0
private const val BSOS_DEFAULT = 0

private const val WS_OVERLAPPEDWINDOW = 0x00CF0000
private const val WM_DESTROY = 0x0002
private const val WM_CLOSE = 0x0010
private const val WM_APP = 0x8000
private const val WM_DRAIN_QUEUE = WM_APP + 1

private const val S_OK = 0
private const val E_NOINTERFACE = 0x80004002.toInt()
private const val E_POINTER = 0x80004003.toInt()

private const val CLASS_SMTC = "Windows.Media.SystemMediaTransportControls"
private const val CLASS_SMTC_TIMELINE_PROPERTIES = "Windows.Media.SystemMediaTransportControlsTimelineProperties"
private const val CLASS_RANDOM_ACCESS_STREAM_REFERENCE = "Windows.Storage.Streams.RandomAccessStreamReference"

// MediaPlaybackStatus
private const val PLAYBACK_STATUS_CLOSED = 0
private const val PLAYBACK_STATUS_PLAYING = 3
private const val PLAYBACK_STATUS_PAUSED = 4

// MediaPlaybackType
private const val MEDIA_PLAYBACK_TYPE_MUSIC = 1

// SystemMediaTransportControlsButton
private const val SMTC_BUTTON_PLAY = 0
private const val SMTC_BUTTON_PAUSE = 1
private const val SMTC_BUTTON_STOP = 2
private const val SMTC_BUTTON_NEXT = 6
private const val SMTC_BUTTON_PREVIOUS = 7

// MediaPlaybackAutoRepeatMode
private const val SMTC_AUTO_REPEAT_NONE = 0
private const val SMTC_AUTO_REPEAT_TRACK = 1
private const val SMTC_AUTO_REPEAT_LIST = 2

// 0-based vtable slots
private const val IUNKNOWN_QUERY_INTERFACE = 0
private const val IUNKNOWN_RELEASE = 2

private const val INTEROP_GET_FOR_WINDOW = 6

private const val SMTC_PUT_PLAYBACK_STATUS = 7
private const val SMTC_GET_DISPLAY_UPDATER = 8
private const val SMTC_PUT_IS_ENABLED = 11
private const val SMTC_PUT_IS_PLAY_ENABLED = 13
private const val SMTC_PUT_IS_STOP_ENABLED = 15
private const val SMTC_PUT_IS_PAUSE_ENABLED = 17
private const val SMTC_PUT_IS_PREVIOUS_ENABLED = 25
private const val SMTC_PUT_IS_NEXT_ENABLED = 27
private const val SMTC_ADD_BUTTON_PRESSED = 32
private const val SMTC_REMOVE_BUTTON_PRESSED = 33

private const val SMTC2_PUT_AUTO_REPEAT_MODE = 7
private const val SMTC2_PUT_SHUFFLE_ENABLED = 9
private const val SMTC2_PUT_PLAYBACK_RATE = 11
private const val SMTC2_UPDATE_TIMELINE_PROPERTIES = 12
private const val SMTC2_ADD_PLAYBACK_POSITION_CHANGE_REQUESTED = 13
private const val SMTC2_REMOVE_PLAYBACK_POSITION_CHANGE_REQUESTED = 14
private const val SMTC2_ADD_SHUFFLE_ENABLED_CHANGE_REQUESTED = 17
private const val SMTC2_REMOVE_SHUFFLE_ENABLED_CHANGE_REQUESTED = 18
private const val SMTC2_ADD_AUTO_REPEAT_MODE_CHANGE_REQUESTED = 19
private const val SMTC2_REMOVE_AUTO_REPEAT_MODE_CHANGE_REQUESTED = 20

private const val UPDATER_PUT_TYPE = 7
private const val UPDATER_PUT_APP_MEDIA_ID = 9
private const val UPDATER_PUT_THUMBNAIL = 11
private const val UPDATER_GET_MUSIC_PROPERTIES = 12
private const val UPDATER_CLEAR_ALL = 16
private const val UPDATER_UPDATE = 17

private const val MUSIC_PUT_TITLE = 7
private const val MUSIC_PUT_ARTIST = 11
private const val MUSIC2_PUT_ALBUM_TITLE = 7

private const val TIMELINE_PUT_START_TIME = 7
private const val TIMELINE_PUT_END_TIME = 9
private const val TIMELINE_PUT_MIN_SEEK_TIME = 11
private const val TIMELINE_PUT_MAX_SEEK_TIME = 13
private const val TIMELINE_PUT_POSITION = 15

private const val BUTTON_EVENT_ARGS_GET_BUTTON = 6
private const val POSITION_EVENT_ARGS_GET_REQUESTED_POSITION = 6
private const val SHUFFLE_EVENT_ARGS_GET_REQUESTED_SHUFFLE = 6
private const val AUTO_REPEAT_EVENT_ARGS_GET_REQUESTED_MODE = 6
private const val RAS_REF_STATICS_CREATE_FROM_STREAM = 8

// Exact GUIDs
private val IID_IUNKNOWN = winRtGuidBytes("00000000-0000-0000-C000-000000000046")
private val IID_IAGILE_OBJECT = winRtGuidBytes("94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90")
private val IID_SMTC_INTEROP = winRtGuidBytes("DDB0472D-C911-4A1F-86D9-DC3D71A95F5A")
private val IID_SMTC = winRtGuidBytes("99FA3FF4-1742-42A6-902E-087D41F965EC")
private val IID_SMTC2 = winRtGuidBytes("EA98D2F6-7F3C-4AF2-A586-72889808EFB1")
private val IID_MUSIC_DISPLAY_PROPERTIES_2 = winRtGuidBytes("00368462-97D3-44B9-B00F-008AFCEFAF18")
private val IID_SMTC_TIMELINE_PROPERTIES = winRtGuidBytes("5125316A-C3A2-475B-8507-93534DC88F15")
private val IID_TYPED_EVENT_HANDLER_BUTTON_PRESSED = winRtGuidBytes("0557E996-7B23-5BAE-AA81-EA0D671143A4")
private val IID_TYPED_EVENT_HANDLER_POSITION_CHANGE = winRtGuidBytes("44E34F15-BDC0-50A7-ACE4-39E91FB753F1")
private val IID_TYPED_EVENT_HANDLER_SHUFFLE_ENABLED_CHANGE = winRtGuidBytes("17ECEA80-27E4-5DAE-ABB4-C858AD1C5307")
private val IID_TYPED_EVENT_HANDLER_AUTO_REPEAT_MODE_CHANGE = winRtGuidBytes("A6214BDE-02D5-55B3-AB0D-C6031BE70DA1")
private val IID_IRANDOM_ACCESS_STREAM_REFERENCE_STATICS = winRtGuidBytes("857309DC-3FBF-4E7D-986F-EF3B1A07A964")
private val IID_IRANDOM_ACCESS_STREAM = winRtGuidBytes("905A0FE1-BC53-11DF-8C49-001E4FC686DA")
