package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.MediaTimelineState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlin.math.roundToLong
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import java.awt.AWTEvent
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.file.Paths
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal actual fun clearPlatformMediaCaches(): Int = 0

/**
 * Maps raw AWT KeyEvent media key codes that Compose Desktop may not bind directly to `Key.Media*`.
 */
internal fun classifyAwtMediaKeyCode(keyCode: Int, extendedKeyCode: Int): SystemMediaAction? {
    fun match(code: Int): SystemMediaAction? = when (code) {
        // Windows VK_MEDIA_* (0xB0..0xB3)
        0xB3 -> SystemMediaAction.PlayPause
        0xB0 -> SystemMediaAction.NextTrack
        0xB1 -> SystemMediaAction.PrevTrack
        0xB2 -> SystemMediaAction.Stop
        // Linux X11 XF86Audio* keysyms (0x1008FF14..0x1008FF31)
        0x1008FF14 -> SystemMediaAction.PlayPause
        0x1008FF31 -> SystemMediaAction.Pause
        0x1008FF15 -> SystemMediaAction.Stop
        0x1008FF17 -> SystemMediaAction.NextTrack
        0x1008FF16 -> SystemMediaAction.PrevTrack
        else -> null
    }
    return match(keyCode) ?: match(extendedKeyCode)
}

internal const val MAX_SMTC_COVER_BYTES = 4 * 1024 * 1024

internal object LinuxDesktopMediaHooks {
    @Volatile
    var onRaise: (() -> Unit)? = null

    @Volatile
    var onQuit: (() -> Unit)? = null

    @Volatile
    var onSetVolume: ((Float) -> Unit)? = null

    @Volatile
    var volumeProvider: () -> Float = { 1f }
}

internal suspend fun loadCoverArtBytes(
    coverUrl: String?,
    api: YaMusicApi?,
    maxBytes: Int = MAX_SMTC_COVER_BYTES,
): ByteArray? {
    val trimmed = coverUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        when {
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> {
                if (api != null) {
                    val response = api.client.get(trimmed)
                    if (!response.status.isSuccess()) return@runCatching null
                    val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                    if (contentLength != null && contentLength > maxBytes) return@runCatching null
                    val bytes = response.readRawBytes()
                    bytes.takeIf { it.isNotEmpty() && it.size <= maxBytes }
                } else {
                    val connection = URI(trimmed).toURL().openConnection().apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                    }
                    val contentLength = connection.contentLengthLong
                    if (contentLength > maxBytes) return@runCatching null
                    connection.getInputStream().use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) return@runCatching null
                            out.write(buf, 0, read)
                        }
                        out.toByteArray().takeIf { it.isNotEmpty() }
                    }
                }
            }
            trimmed.startsWith("file://", ignoreCase = true) -> {
                val file = File(URI(trimmed))
                if (file.isFile && file.canRead() && file.length() in 1L..maxBytes.toLong()) {
                    file.readBytes().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
            else -> {
                val file = File(trimmed)
                if (file.isFile && file.canRead() && file.length() in 1L..maxBytes.toLong()) {
                    file.readBytes().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        }
    }.getOrNull()
}

@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onSetShuffle: (Boolean) -> Unit,
    onSetRepeatMode: (RepeatMode) -> Unit,
    stateFlow: StateFlow<AppUiState>?,
    timelineFlow: StateFlow<MediaTimelineState>?,
    api: YaMusicApi?,
) {
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnSeekToSec by rememberUpdatedState(onSeekToSec)
    val currentOnSetShuffle by rememberUpdatedState(onSetShuffle)
    val currentOnSetRepeatMode by rememberUpdatedState(onSetRepeatMode)
    val latestMetadata by rememberUpdatedState(metadata)
    val notifyTrackSwitchFlow = remember(stateFlow) {
        stateFlow?.map { it.notifyTrackSwitch }?.distinctUntilChanged()
    }
    val notifyTrackSwitch by (
        notifyTrackSwitchFlow?.collectAsState(initial = stateFlow?.value?.notifyTrackSwitch ?: true)
            ?: remember { mutableStateOf(true) }
        )

    var mprisController by remember { mutableStateOf<MprisMediaController?>(null) }
    var notificationsClient by remember { mutableStateOf<LinuxNotificationsClient?>(null) }
    var windowsController by remember { mutableStateOf<WindowsMediaController?>(null) }
    val timelineCoordinator = remember { SmtcTimelineSyncCoordinator() }
    val mprisSeekTracker = remember { NowPlayingSyncTracker(driftThresholdMs = 1000L) }
    var lastMprisSeekKey by remember { mutableStateOf<NowPlayingSyncTracker.PublishKey?>(null) }
    var cachedLinuxCover by remember { mutableStateOf<Pair<String, String>?>(null) }
    var cachedCover by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var hasSeenInitialNotifTrack by remember { mutableStateOf(false) }
    var previousNotifTrackId by remember { mutableStateOf<String?>(null) }
    var pendingNotifTrackId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (GraphicsEnvironment.isHeadless()) return@LaunchedEffect
        val osName = System.getProperty("os.name").orEmpty()
        val isLinux = osName.lowercase().contains("linux")
        val isWindows = isWindowsMediaOs(osName)

        if (isLinux) {
            val controller = MprisMediaController(
                callbacks = MprisCallbacks(
                    onPlay = { currentOnAction(SystemMediaAction.Play, SystemMediaSource.OsMediaSession) },
                    onPause = { currentOnAction(SystemMediaAction.Pause, SystemMediaSource.OsMediaSession) },
                    onPlayPause = { currentOnAction(SystemMediaAction.PlayPause, SystemMediaSource.OsMediaSession) },
                    onStop = { currentOnAction(SystemMediaAction.Stop, SystemMediaSource.OsMediaSession) },
                    onNext = { currentOnAction(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession) },
                    onPrevious = { currentOnAction(SystemMediaAction.PrevTrack, SystemMediaSource.OsMediaSession) },
                    onSeekToSec = { targetSec -> currentOnSeekToSec(targetSec) },
                    onSetShuffle = { enabled -> currentOnSetShuffle(enabled) },
                    onSetRepeatMode = { mode -> currentOnSetRepeatMode(mode) },
                    onSetVolume = LinuxDesktopMediaHooks.onSetVolume,
                    onRaise = LinuxDesktopMediaHooks.onRaise,
                    onQuit = LinuxDesktopMediaHooks.onQuit,
                ),
                dispatch = { action -> SwingUtilities.invokeLater(action) },
                volumeProvider = { LinuxDesktopMediaHooks.volumeProvider() },
            )
            val started = withContext(Dispatchers.IO) { controller.start() }
            if (!started) {
                controller.close()
                return@LaunchedEffect
            }
            val notifClient = LinuxNotificationsClient(
                onPlayPause = { currentOnAction(SystemMediaAction.PlayPause, SystemMediaSource.OsMediaSession) },
                onNext = { currentOnAction(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession) },
                dispatch = { action -> SwingUtilities.invokeLater(action) },
            )
            withContext(Dispatchers.IO) { notifClient.start() }
            mprisController = controller
            notificationsClient = notifClient
            try {
                val initialMeta = latestMetadata?.withTimeline(timelineFlow?.value)
                val initialArtUri = initialMeta?.coverUrl?.let { url ->
                    cachedLinuxCover?.takeIf { it.first == url }?.second
                }
                withContext(Dispatchers.IO) {
                    controller.updateMetadata(initialMeta, initialArtUri)
                }
                awaitCancellation()
            } finally {
                notificationsClient = null
                mprisController = null
                withContext(Dispatchers.IO) {
                    notifClient.close()
                    controller.close()
                }
            }
        } else if (isWindows) {
            val controller = WindowsMediaController(
                callbacks = WindowsMediaCallbacks(
                    onAction = { action -> currentOnAction(action, SystemMediaSource.OsMediaSession) },
                    onSeekToSec = { targetSec ->
                        timelineCoordinator.requestForceSync()
                        currentOnSeekToSec(targetSec)
                    },
                    onSetShuffle = { enabled -> currentOnSetShuffle(enabled) },
                    onSetRepeatMode = { mode -> currentOnSetRepeatMode(mode) },
                ),
                dispatch = { action -> SwingUtilities.invokeLater(action) },
            )
            val started = withContext(Dispatchers.IO) { controller.start() }
            if (!started) {
                controller.close()
                return@LaunchedEffect
            }
            windowsController = controller
            try {
                val initialMeta = latestMetadata?.withTimeline(timelineFlow?.value)
                val initialCover = initialMeta?.coverUrl?.let { url ->
                    cachedCover?.takeIf { it.first == url }?.second
                }
                controller.updateMetadata(initialMeta, initialCover)
                timelineCoordinator.recordMetadataPublished(initialMeta)
                awaitCancellation()
            } finally {
                windowsController = null
                withContext(Dispatchers.IO) {
                    controller.close()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        if (GraphicsEnvironment.isHeadless()) {
            return@DisposableEffect onDispose {}
        }

        val awtListener = AWTEventListener { event ->
            if (event !is KeyEvent || event.id != KeyEvent.KEY_PRESSED || event.isConsumed) return@AWTEventListener
            val action = classifyAwtMediaKeyCode(event.keyCode, event.extendedKeyCode) ?: return@AWTEventListener
            event.consume()
            currentOnAction(action, SystemMediaSource.AwtKey)
        }
        val toolkit = runCatching { Toolkit.getDefaultToolkit() }.getOrNull()
        try {
            toolkit?.addAWTEventListener(awtListener, AWTEvent.KEY_EVENT_MASK)
        } catch (_: Throwable) {
        }

        onDispose {
            try {
                toolkit?.removeAWTEventListener(awtListener)
            } catch (_: Throwable) {
            }
        }
    }

    SideEffect {
        val meta = metadata?.withTimeline(timelineFlow?.value)
        val linuxController = mprisController
        if (linuxController != null) {
            linuxController.updatePositionSnapshot(meta)
            if (meta == null) {
                mprisSeekTracker.recordPublished(null)
                lastMprisSeekKey = null
            } else {
                val key = meta.toPublishKey()
                if (key != lastMprisSeekKey) {
                    mprisSeekTracker.recordPublished(meta)
                    lastMprisSeekKey = key
                } else if (mprisSeekTracker.shouldPublish(meta)) {
                    linuxController.emitSeeked(meta.positionMs)
                }
            }
        }
        val winController = windowsController
        if (winController != null && meta != null && timelineCoordinator.shouldPushTimelineOnly(meta)) {
            winController.updateTimeline(meta)
        }
    }

    LaunchedEffect(mprisController, metadata?.coverUrl, api) {
        val controller = mprisController ?: return@LaunchedEffect
        val url = metadata?.coverUrl?.takeIf { it.isNotBlank() }
        if (url == null) {
            cachedLinuxCover = null
            return@LaunchedEffect
        }
        if (cachedLinuxCover?.first == url) return@LaunchedEffect

        val localUri = withContext(Dispatchers.IO) {
            val bytes = loadCoverArtBytes(url, api) ?: return@withContext null
            cacheLinuxArtworkFile(url, bytes)
        } ?: return@LaunchedEffect

        cachedLinuxCover = url to localUri
        val meta = latestMetadata?.withTimeline(timelineFlow?.value)
        if (meta != null && meta.coverUrl == url) {
            withContext(Dispatchers.IO) {
                controller.updateMetadata(meta, localUri)
            }
        }
    }

    LaunchedEffect(
        mprisController,
        metadata?.trackId,
        metadata?.title,
        metadata?.artists,
        metadata?.album,
        metadata?.coverUrl,
        metadata?.durationMs,
        metadata?.isPlaying,
        metadata?.canGoNext,
        metadata?.canGoPrevious,
        metadata?.isShuffled,
        metadata?.repeatMode,
    ) {
        val controller = mprisController ?: return@LaunchedEffect
        val meta = metadata?.withTimeline(timelineFlow?.value)
        val localUri = meta?.coverUrl?.let { url ->
            cachedLinuxCover?.takeIf { it.first == url }?.second
        }
        withContext(Dispatchers.IO) {
            controller.updateMetadata(meta, localUri)
        }
    }

    LaunchedEffect(notificationsClient, metadata?.trackId, metadata?.isPlaying, notifyTrackSwitch) {
        val notifClient = notificationsClient ?: return@LaunchedEffect
        val meta = metadata
        val trackId = meta?.trackId
        if (!hasSeenInitialNotifTrack) {
            hasSeenInitialNotifTrack = true
            previousNotifTrackId = trackId
            return@LaunchedEffect
        }

        val prevId = previousNotifTrackId
        if (trackId == null) {
            previousNotifTrackId = null
            pendingNotifTrackId = null
            return@LaunchedEffect
        }
        if (!notifyTrackSwitch) {
            previousNotifTrackId = trackId
            pendingNotifTrackId = null
            return@LaunchedEffect
        }
        if (prevId != null && trackId != prevId) {
            pendingNotifTrackId = trackId
        }
        previousNotifTrackId = trackId

        if (!meta.isPlaying || pendingNotifTrackId != trackId) {
            return@LaunchedEffect
        }

        val isUnfocused = runCatching {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow == null
        }.getOrDefault(false)
        pendingNotifTrackId = null
        if (!isUnfocused) return@LaunchedEffect

        val coverUrl = meta.coverUrl?.takeIf { it.isNotBlank() }
        val localUri = when {
            coverUrl == null -> null
            cachedLinuxCover?.first == coverUrl -> cachedLinuxCover?.second
            else -> withTimeoutOrNull(800L) {
                withContext(Dispatchers.IO) {
                    loadCoverArtBytes(coverUrl, api)?.let { bytes ->
                        cacheLinuxArtworkFile(coverUrl, bytes)
                    }
                }
            }?.also { uri ->
                if (latestMetadata?.coverUrl == coverUrl) {
                    cachedLinuxCover = coverUrl to uri
                }
            }
        }

        val currentMeta = latestMetadata ?: return@LaunchedEffect
        if (currentMeta.trackId != trackId || !currentMeta.isPlaying) return@LaunchedEffect
        if (stateFlow?.value?.notifyTrackSwitch == false) return@LaunchedEffect
        val stillUnfocused = runCatching {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow == null
        }.getOrDefault(false)
        if (!stillUnfocused) return@LaunchedEffect

        val imagePath = localUri?.let { uri ->
            runCatching { Paths.get(URI(uri)).toString() }.getOrNull()
        }
        val lang = stateFlow?.value?.lang ?: "ru"
        withContext(Dispatchers.IO) {
            notifClient.notifyTrack(
                title = currentMeta.title,
                artist = currentMeta.artists.joinToString(", "),
                album = currentMeta.album,
                imageFilePath = imagePath,
                isPlaying = currentMeta.isPlaying,
                langCode = lang,
            )
        }
    }

    LaunchedEffect(windowsController, metadata?.coverUrl, api) {
        val controller = windowsController ?: return@LaunchedEffect
        val url = metadata?.coverUrl?.takeIf { it.isNotBlank() }
        if (url == null) {
            cachedCover = null
            return@LaunchedEffect
        }
        if (cachedCover?.first == url) return@LaunchedEffect

        val bytes = withContext(Dispatchers.IO) {
            loadCoverArtBytes(url, api)
        } ?: return@LaunchedEffect

        cachedCover = url to bytes
        val meta = latestMetadata?.withTimeline(timelineFlow?.value)
        if (meta != null && meta.coverUrl == url) {
            controller.updateMetadata(meta, bytes)
            timelineCoordinator.recordMetadataPublished(meta)
        }
    }

    LaunchedEffect(
        windowsController,
        metadata?.trackId,
        metadata?.title,
        metadata?.artists,
        metadata?.album,
        metadata?.coverUrl,
        metadata?.durationMs,
        metadata?.isPlaying,
        metadata?.canGoNext,
        metadata?.canGoPrevious,
        metadata?.isShuffled,
        metadata?.repeatMode,
    ) {
        val controller = windowsController ?: return@LaunchedEffect
        val meta = metadata?.withTimeline(timelineFlow?.value)
        val coverBytes = meta?.coverUrl?.let { url ->
            cachedCover?.takeIf { it.first == url }?.second
        }
        controller.updateMetadata(meta, coverBytes)
        timelineCoordinator.recordMetadataPublished(meta)
    }

    LaunchedEffect(mprisController, windowsController, timelineFlow) {
        val flow = timelineFlow ?: return@LaunchedEffect
        val linuxController = mprisController
        val winController = windowsController
        if (linuxController == null && winController == null) return@LaunchedEffect
        flow.collect { timeline ->
            val base = latestMetadata ?: return@collect
            val merged = base.withTimeline(timeline)
            if (linuxController != null) {
                linuxController.updatePositionSnapshot(merged)
                val key = merged.toPublishKey()
                val prevKey = lastMprisSeekKey
                if (key != prevKey) {
                    val rateOrBufferChanged = prevKey != null &&
                        prevKey.trackId == key.trackId &&
                        prevKey.isPlaying == key.isPlaying &&
                        (prevKey.rateHundredths != key.rateHundredths || prevKey.isBuffering != key.isBuffering)
                    mprisSeekTracker.recordPublished(merged)
                    lastMprisSeekKey = key
                    if (rateOrBufferChanged) {
                        val localUri = merged.coverUrl?.let { url ->
                            cachedLinuxCover?.takeIf { it.first == url }?.second
                        }
                        withContext(Dispatchers.IO) {
                            linuxController.updateMetadata(merged, localUri)
                            linuxController.emitSeeked(merged.positionMs)
                        }
                    }
                } else if (mprisSeekTracker.shouldPublish(merged)) {
                    withContext(Dispatchers.IO) {
                        linuxController.emitSeeked(merged.positionMs)
                    }
                }
            }
            if (winController != null && timelineCoordinator.shouldPushTimelineOnly(merged)) {
                winController.updateTimeline(merged)
            }
        }
    }

    LaunchedEffect(windowsController, metadata?.trackId, metadata?.isPlaying) {
        val controller = windowsController ?: return@LaunchedEffect
        if (metadata?.isPlaying != true) return@LaunchedEffect
        while (true) {
            delay(4_500L)
            val base = latestMetadata ?: break
            if (!base.isPlaying) break
            val meta = base.withTimeline(timelineFlow?.value)
            if (timelineCoordinator.shouldPushTimelineOnly(meta)) {
                controller.updateTimeline(meta)
            }
        }
    }
}

private fun PlatformMediaMetadata.withTimeline(timeline: MediaTimelineState?): PlatformMediaMetadata {
    if (timeline == null) return this
    val posMs = timeline.positionSec.takeIf { it.isFinite() && it >= 0f }
        ?.let { (it * 1000f).roundToLong() }
        ?: positionMs
    val rate = timeline.playbackRate.takeIf { it.isFinite() && it > 0f } ?: playbackRate
    return copy(
        positionMs = posMs,
        playbackRate = rate,
        isBuffering = timeline.isBuffering,
        syncEpoch = timeline.syncEpoch,
    )
}
