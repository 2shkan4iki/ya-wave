package com.yawave.app.audio

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.round
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private class JvmAudioLifecycleHook : NativeAudioLifecycleHook {
    private val windowsSessionLabeled = AtomicBoolean(false)

    override fun onWillStartPlayback(): Boolean {
        if (isWindowsDesktop && windowsSessionLabeled.compareAndSet(false, true)) {
            Thread({ labelWindowsAudioSession() }, "YaWave-WinAudioSession").apply {
                isDaemon = true
                start()
            }
        }
        return true
    }
}

actual fun createAudioPlayer(): AudioPlayer {
    if (JvmNativeAudioJni.isAvailable()) {
        return NativeAudioPlayer(
            backend = JvmNativeAudioBackend(),
            lifecycleHook = JvmAudioLifecycleHook(),
        )
    }
    val tools = DesktopMediaTools()
    tools.mpv()?.let { return MpvAudioPlayer(it) }
    tools.ffmpeg()?.let { return FfmpegAudioPlayer(it) }
    return UnavailableAudioPlayer(tools.windows)
}

@Volatile
private var fallbackMpvSocketDir: Path? = null

private fun ensureOwnerOnlySocketDir(dir: Path): Boolean {
    return runCatching {
        val perms = PosixFilePermissions.fromString("rwx------")
        val posixAttr = PosixFilePermissions.asFileAttribute(perms)
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            runCatching { Files.createDirectories(dir, posixAttr) }
                .recoverCatching { Files.createDirectories(dir) }
                .getOrThrow()
        }
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || !Files.isWritable(dir)) {
            return false
        }
        runCatching { Files.setPosixFilePermissions(dir, perms) }
        true
    }.getOrDefault(false)
}

private fun resolveSecureMpvSocketDir(): Path {
    val xdgRuntime = System.getenv("XDG_RUNTIME_DIR")?.trim().orEmpty()
    if (xdgRuntime.isNotEmpty()) {
        val dir = Path.of(xdgRuntime, "yawave")
        if (ensureOwnerOnlySocketDir(dir)) return dir
    }
    val userHome = System.getProperty("user.home")?.trim().orEmpty()
    if (userHome.isNotEmpty()) {
        val dir = Path.of(userHome, ".cache", "yawave", "run")
        if (ensureOwnerOnlySocketDir(dir)) return dir
    }
    fallbackMpvSocketDir?.let { existing ->
        if (ensureOwnerOnlySocketDir(existing)) return existing
    }
    val created = runCatching {
        val posixAttr = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        Files.createTempDirectory("yawave-mpv-", posixAttr)
    }.getOrElse {
        Files.createTempDirectory("yawave-mpv-")
    }
    runCatching { created.toFile().deleteOnExit() }
    fallbackMpvSocketDir = created
    return created
}

/**
 * Audio player backed by `mpv` over a Unix JSON IPC socket.
 * Supports FLAC, MP4-wrapped FLAC, MP3, AAC, HE-AAC, instant seeking, and smooth volume.
 */
internal class MpvAudioPlayer(private val executable: String = "mpv") : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
    override val supportsPlaybackRateControl: Boolean = true
    override val supportsSyncDualDeck: Boolean = true

    private val json = Json { ignoreUnknownKeys = true }
    private val commandExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "yawave-mpv-cmd").apply { isDaemon = true }
    }
    private val released = AtomicBoolean(false)
    private val beatResetPending = AtomicBoolean(false)
    private val beatTimeline = MpvBeatTimeline(leadSec = VISUAL_SYNC_LEAD_SEC)
    private val beatPacerLock = ReentrantLock()
    private val beatPacerCondition = beatPacerLock.newCondition()
    private val beatFilterUpdateQueued = AtomicBoolean(false)
    @Volatile
    private var beatCaptureEnabled = false
    private var activeDjFilterSession: MpvDjFilterSession? = null
    private val requestId = AtomicInteger(1)
    private val ipcSessionId = AtomicLong(0L)
    private val loadSeq = AtomicLong(0L)
    @Volatile
    private var pausedForCache = false

    @Volatile
    private var pendingStartSec: Float = 0f

    @Volatile
    private var currentProcessSessionId: Long = 0L

    @Volatile
    private var volume: Float = 0.8f

    @Volatile
    private var normalizeVolume: Boolean = false

    @Volatile
    private var activeNormGainDb: Float = 0f

    @Volatile
    private var preloadedNormGainDb: Float = 0f

    @Volatile
    private var syncDeckBNormGainDb: Float = 0f

    @Volatile
    private var fadeInGainFactor: Float = 1f

    @Volatile
    private var fadeInGen: Long = 0L

    private val fadeInLock = Any()

    @Volatile
    private var fadeInThread: Thread? = null

    @Volatile
    private var fadeInPaused: Boolean = false

    @Volatile
    private var incomingReadyLatch: CountDownLatch? = null

    private class OutgoingFadeSession(
        val process: Process,
        val writer: BufferedWriter,
        val channel: SocketChannel?,
        val socketPath: Path?,
        val djMode: Boolean,
        val fadeSec: Float,
        val normGainDb: Float = 0f,
    ) {
        @Volatile
        var fadeThread: Thread? = null

        @Volatile
        var cancelled: Boolean = false

        @Volatile
        var fadeAborted: Boolean = false

        @Volatile
        var paused: Boolean = false

        @Volatile
        var currentGainFactor: Float = 1f

        val commandLock = Any()
    }

    private val outgoingFadeLock = Any()

    @Volatile
    private var outgoingFade: OutgoingFadeSession? = null

    private class SyncDeckBSession(
        val gen: Long,
        val process: Process,
        val writer: BufferedWriter,
        val channel: SocketChannel?,
        val socketPath: Path?,
        val expectFlac: Boolean,
    ) {
        val commandLock = Any()

        @Volatile
        var filterSession: MpvDjFilterSession? = null

        @Volatile
        var lastFilterMode: DjDeckFilterMode = DjDeckFilterMode.Bypass

        @Volatile
        var lastFilterUpdateMs: Long = 0L

        @Volatile
        var lastRate: Float = 1f

        @Volatile
        var lastPreservePitch: Boolean = true

        @Volatile
        var lastSpeedUpdateMs: Long = 0L

        @Volatile
        var prepared: Boolean = false

        @Volatile
        var flacVerified: Boolean = !expectFlac

        @Volatile
        var paused: Boolean = true

        @Volatile
        var positionSec: Float = 0f

        @Volatile
        var durationSec: Float = 0f

        @Volatile
        var audioCodec: String = ""

        @Volatile
        var cancelled: Boolean = false

        @Volatile
        var promotedSessionId: Long = 0L

        @Volatile
        var readerThread: Thread? = null
    }

    private val syncDeckBLock = Any()
    private val syncDeckBGen = AtomicLong(0L)
    private val syncDeckBPendingStart = AtomicBoolean(false)

    @Volatile
    private var syncDeckB: SyncDeckBSession? = null

    @Volatile
    private var syncTransitionActive: Boolean = false

    @Volatile
    private var lastSyncARate: Float = 1f

    @Volatile
    private var lastSyncAPreservePitch: Boolean = true

    @Volatile
    private var lastSyncASpeedUpdateMs: Long = 0L

    @Volatile
    private var lastSyncAFilterMode: DjDeckFilterMode = DjDeckFilterMode.Bypass

    @Volatile
    private var lastSyncAFilterUpdateMs: Long = 0L

    @Volatile
    private var eqSettings: AudioEqSettings = AudioEqSettings()

    @Volatile
    private var djSettings: DjMixSettings = DjMixSettings()

    @Volatile
    private var djEnabled: Boolean = false

    @Volatile
    private var muted: Boolean = false

    @Volatile
    private var desiredPlaying: Boolean = false

    @Volatile
    private var awaitingFileLoaded: Boolean = false

    @Volatile
    private var expectFlacForCurrent: Boolean = false

    @Volatile
    private var flacVerified: Boolean = false

    @Volatile
    private var mpvPaused: Boolean = true

    @Volatile
    private var lastSeekAtMs: Long = 0L

    @Volatile
    private var process: Process? = null

    @Volatile
    private var channel: SocketChannel? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var socketPath: Path? = null

    @Volatile
    private var readerThread: Thread? = null

    @Volatile
    private var preloadedUrl: String? = null

    @Volatile
    private var syncPlaybackRate: Float = 1f

    @Volatile
    private var syncPreservePitch: Boolean = true

    @Volatile
    private var pitchCorrectionApplied: Boolean = false

    private data class PosSnapshot(val positionSec: Double, val nanoTime: Long)

    @Volatile
    private var posSnapshot = PosSnapshot(0.0, 0L)

    private val shutdownHook = Thread {
        runCatching { finishOutgoingCrossfade() }
        runCatching { cancelSyncDeckB() }
        runCatching { destroyProcess() }
    }

    init {
        runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
        Thread({
            while (!released.get()) {
                beatPacerLock.withLock {
                    val active = beatCaptureEnabled && BassMeterBus.isCaptureActive() &&
                        desiredPlaying && !mpvPaused && !awaitingFileLoaded
                    if (!released.get() && !active) {
                        runCatching { beatPacerCondition.await() }
                    } else if (!released.get()) {
                        val nowNanos = System.nanoTime()
                        val dueTarget = beatTimeline.pollDueTarget(nowNanos)
                        if (dueTarget != null) {
                            BassMeterBus.publishTargetEnergy(dueTarget)
                        }
                        val waitMs = beatTimeline.millisUntilNext(nowNanos)
                        if (waitMs < 0L) {
                            runCatching { beatPacerCondition.await() }
                        } else {
                            runCatching { beatPacerCondition.await(waitMs.coerceIn(1L, 12L), TimeUnit.MILLISECONDS) }
                        }
                    }
                }
            }
        }, "yawave-mpv-beat-pacer").apply {
            isDaemon = true
            start()
        }
    }

    private fun wakeBeatPacer() {
        beatPacerLock.withLock {
            beatPacerCondition.signalAll()
        }
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean) {
        preloadNext(url = url, userAgent = userAgent, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean, normalizationGainDb: Float) {
        if (released.get() || url.isBlank() || url == preloadedUrl) return
        preloadedUrl = url
        preloadedNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
    }

    override fun clearPreload() {
        preloadedUrl = null
        preloadedNormGainDb = 0f
    }

    override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
        this.djSettings = settings.sanitized()
        this.djEnabled = enabled
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = 0f,
            startPositionSec = 0f,
        )
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = 0f,
        )
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        if (released.get()) return
        val wasPlaying = _state.value.status == PlaybackStatus.Playing && !mpvPaused
        val cleanStartSec = if (startPositionSec.isFinite() && startPositionSec > 0.05f) startPositionSec else 0f
        activeNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        val myLoadSeq = loadSeq.incrementAndGet()
        syncTransitionActive = false
        incomingReadyLatch?.countDown()
        incomingReadyLatch = null
        syncPlaybackRate = 1f
        syncPreservePitch = true
        pendingStartSec = cleanStartSec
        posSnapshot = PosSnapshot(cleanStartSec.toDouble(), 0L)
        pausedForCache = false
        desiredPlaying = autoPlay
        awaitingFileLoaded = true
        expectFlacForCurrent = expectFlac
        flacVerified = !expectFlac
        beatResetPending.set(true)
        beatTimeline.reset()
        BassMeterBus.reset()
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cleanStartSec,
            durationSec = 0f,
            audioCodec = "",
            buffering = autoPlay,
            playbackInstanceId = myLoadSeq,
            playbackRate = 1f,
        )
        commandExecutor.execute {
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            if (wasPlaying && !muted && writer != null && process?.isAlive == true) {
                val activeFadeInThread = synchronized(fadeInLock) {
                    fadeInGen++
                    fadeInPaused = false
                    fadeInThread
                }
                activeFadeInThread?.interrupt()
                val outSession = synchronized(outgoingFadeLock) {
                    outgoingFade?.takeIf { !it.cancelled }?.also { session ->
                        session.fadeAborted = true
                        session.fadeThread?.interrupt()
                    }
                }
                activeFadeInThread?.let { t ->
                    runCatching { t.join(50L) }
                }
                outSession?.fadeThread?.let { t ->
                    runCatching { t.join(50L) }
                }
                val startGain = fadeInGainFactor.coerceIn(0f, 2f)
                val startOutGain = outSession?.currentGainFactor ?: 0f
                val fadeOutSteps = 5
                for (step in 1..fadeOutSteps) {
                    if (released.get() || loadSeq.get() != myLoadSeq) {
                        if (outSession != null && !outSession.cancelled) {
                            synchronized(outgoingFadeLock) {
                                if (outgoingFade === outSession) {
                                    outgoingFade = null
                                }
                            }
                            outSession.cancelled = true
                            if (outSession.process.isAlive) {
                                sendOutgoingCommand(outSession, """{"command":["quit"]}""", allowWhenCancelled = true)
                            }
                            cleanupOutgoingSession(outSession)
                        }
                        return@execute
                    }
                    val ratio = 1f - (step.toFloat() / fadeOutSteps.toFloat())
                    fadeInGainFactor = startGain * ratio
                    applyGainLocked()
                    if (outSession != null && !outSession.cancelled) {
                        outSession.currentGainFactor = startOutGain * ratio
                        applyOutgoingGain(outSession)
                    }
                    runCatching { Thread.sleep(15L) }
                }
            }
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            clearPreload()
            cancelSyncDeckB()
            finishOutgoingCrossfade()
            cancelFadeIn()
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            if (!ensureStarted()) {
                if (released.get() || loadSeq.get() != myLoadSeq) return@execute
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "Не удалось запустить аудиодвижок mpv",
                    playbackInstanceId = myLoadSeq,
                )
                return@execute
            }
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            if (userAgent.isNotEmpty()) {
                sendCommand("set_property", "user-agent", userAgent)
            }
            val useDeClickRamp = autoPlay && !muted
            val deClickLatch = if (useDeClickRamp) {
                CountDownLatch(1).also { latch ->
                    incomingReadyLatch?.countDown()
                    incomingReadyLatch = latch
                }
            } else {
                null
            }
            fadeInGainFactor = if (useDeClickRamp) 0.05f else 1f
            applyGainLocked()
            applyEqLocked()
            if (cleanStartSec > 0.05f) {
                sendCommand("set_property", "start", String.format(Locale.US, "%.3f", cleanStartSec))
            } else {
                sendCommand("set_property", "start", "none")
            }
            applyPitchCorrectionForCurrentRateLocked()
            sendCommand("set_property", "speed", syncPlaybackRate.toDouble())
            sendCommand("set_property", "replaygain", "no")
            // Keep paused while expecting FLAC until the actual codec is verified
            sendCommand("set_property", "pause", if (expectFlac) true else !autoPlay)
            sendCommand("playlist-clear")
            sendCommand("loadfile", url, "replace")
            if (useDeClickRamp && deClickLatch != null) {
                val myFadeGen = synchronized(fadeInLock) { ++fadeInGen }
                val rampThread = Thread({
                    try {
                        awaitIncomingReady(deClickLatch) { fadeInGen != myFadeGen || loadSeq.get() != myLoadSeq }
                        if (released.get() || fadeInGen != myFadeGen || loadSeq.get() != myLoadSeq) return@Thread
                        val rampSteps = 4
                        for (step in 1..rampSteps) {
                            if (released.get() || fadeInGen != myFadeGen || loadSeq.get() != myLoadSeq) return@Thread
                            val targetGain = 0.05f + 0.95f * (step.toFloat() / rampSteps.toFloat())
                            commandExecutor.execute {
                                if (released.get() || writer == null || fadeInGen != myFadeGen || loadSeq.get() != myLoadSeq) return@execute
                                fadeInGainFactor = targetGain
                                applyGainLocked()
                            }
                            if (step < rampSteps) {
                                runCatching { Thread.sleep(5L) }
                            }
                        }
                    } finally {
                        synchronized(fadeInLock) {
                            if (fadeInThread === Thread.currentThread()) {
                                fadeInThread = null
                            }
                        }
                    }
                }, "yawave-mpv-declick-$myFadeGen").apply { isDaemon = true }
                synchronized(fadeInLock) {
                    if (!released.get() && fadeInGen == myFadeGen && loadSeq.get() == myLoadSeq) {
                        fadeInThread = rampThread
                        rampThread.start()
                    }
                }
            }
        }
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        normalizationGainDb: Float,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
            seekToSec = 0f,
            outgoingBpm = null,
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = normalizationGainDb,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
            incomingBpm = incomingBpm,
            incomingGainTrim = incomingGainTrim,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
        normalizationGainDb: Float,
    ) {
        if (released.get()) return
        clearPreload()
        val prevNormGainDb = activeNormGainDb
        activeNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        val myLoadSeq = loadSeq.incrementAndGet()
        syncTransitionActive = false
        cancelSyncDeckB()
        finishOutgoingCrossfade()
        cancelFadeIn()
        pausedForCache = false
        val fadeSec = durationSec.coerceIn(0.5f, 35f)
        val cleanDj = djSettings.sanitized()
        val isV2 = djMode && cleanDj.engineVersion == DjEngineVersion.V2
        if (isV2) {
            DjTelemetryBus.snapshotOutgoingTelemetry()
        }
        val cleanStartSec = if (seekToSec.isFinite() && seekToSec > 0.05f) seekToSec else 0f
        val quantizedSwapPoint = if (isV2) {
            DjMixEvaluator.resolveQuantizedSwapPoint(
                settings = cleanDj,
                beatPhase01 = DjTelemetryBus.beatPhase01,
                beatConfidence = DjTelemetryBus.bpmConfidence,
            )
        } else {
            null
        }
        val outgoingRms = if (isV2) DjTelemetryBus.lastOutgoingRms else null
        val resolvedOutgoingBpm = if (isV2) {
            outgoingBpm?.takeIf { it.isFinite() && it > 20f } ?: DjTelemetryBus.lastOutgoingBpm
        } else {
            null
        }
        val preIncomingBpm = if (isV2) incomingBpm?.takeIf { it.isFinite() && it > 20f } else null
        val preIncomingGainTrim = if (isV2 && !normalizeVolume) {
            incomingGainTrim?.takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f)
        } else {
            null
        }
        val initIncomingGainTrim = preIncomingGainTrim ?: 1f
        if (isV2) {
            DjTelemetryBus.resetTrack()
        }

        // Immediately invalidate the outgoing mpv reader thread so it can no longer emit
        // stale time-pos or eof-reached events into _state while fading out.
        ipcSessionId.incrementAndGet()
        desiredPlaying = true
        awaitingFileLoaded = true
        expectFlacForCurrent = expectFlac
        flacVerified = !expectFlac
        beatResetPending.set(true)
        beatTimeline.reset()
        BassMeterBus.reset()
        val readyLatch = CountDownLatch(1)
        incomingReadyLatch?.countDown()
        incomingReadyLatch = readyLatch
        pendingStartSec = cleanStartSec
        posSnapshot = PosSnapshot(cleanStartSec.toDouble(), 0L)
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cleanStartSec,
            durationSec = 0f,
            audioCodec = "",
            buffering = true,
            playbackInstanceId = myLoadSeq,
            playbackRate = 1f,
        )

        commandExecutor.execute {
            if (released.get() || loadSeq.get() != myLoadSeq) {
                readyLatch.countDown()
                return@execute
            }
            // Cancel any previous outgoing fade BEFORE detaching the new outgoing process,
            // so rapid double-crossfades never stack.
            finishOutgoingCrossfade()
            val oldProc = process
            val oldWriter = writer
            val oldChannel = channel
            val oldSocket = socketPath
            val initV2Pair = if (isV2) {
                DjMixEvaluator.evaluate(
                    settings = cleanDj,
                    progress = 0f,
                    outgoingBpm = resolvedOutgoingBpm,
                    incomingBpm = preIncomingBpm,
                    quantizedSwapPoint = quantizedSwapPoint,
                    incomingGainTrim = initIncomingGainTrim,
                )
            } else {
                null
            }
            fadeInGainFactor = when {
                initV2Pair != null -> initV2Pair.incoming.volume.coerceIn(0f, 2.0f)
                djMode -> 0.01f
                else -> 0.01f
            }
            if (oldProc != null && oldProc.isAlive && oldWriter != null && !mpvPaused) {
                process = null
                writer = null
                channel = null
                socketPath = null
                readerThread = null
                currentProcessSessionId = 0L
                if (isV2) {
                    spawnMpvFadeOutV2(
                        oldProc = oldProc,
                        oldWriter = oldWriter,
                        oldChannel = oldChannel,
                        oldSocket = oldSocket,
                        fadeSec = fadeSec,
                        dj = cleanDj,
                        quantizedSwapPoint = quantizedSwapPoint,
                        incomingGainTrim = initIncomingGainTrim,
                        outgoingBpm = resolvedOutgoingBpm,
                        incomingBpm = preIncomingBpm,
                        myLoadSeq = myLoadSeq,
                        initialPaused = !desiredPlaying,
                        outgoingNormGainDb = prevNormGainDb,
                    )
                } else {
                    spawnMpvFadeOut(
                        oldProc = oldProc,
                        oldWriter = oldWriter,
                        oldChannel = oldChannel,
                        oldSocket = oldSocket,
                        fadeSec = fadeSec,
                        djMode = djMode,
                        myLoadSeq = myLoadSeq,
                        initialPaused = !desiredPlaying,
                        outgoingNormGainDb = prevNormGainDb,
                    )
                }
            }

            if (!ensureStarted()) {
                readyLatch.countDown()
                if (released.get() || loadSeq.get() != myLoadSeq) return@execute
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "Не удалось запустить mpv для воспроизведения",
                    playbackInstanceId = myLoadSeq,
                )
                return@execute
            }
            if (released.get() || loadSeq.get() != myLoadSeq) {
                readyLatch.countDown()
                return@execute
            }
            if (userAgent.isNotEmpty()) {
                sendCommand("set_property", "user-agent", userAgent)
            }
            cancelFadeIn()
            val myFadeGen = fadeInGen
            fadeInPaused = !desiredPlaying

            if (isV2 && initV2Pair != null) {
                DjTelemetryBus.onTransitionState(active = true, progress = 0f, style = cleanDj.transitionStyle)
                val initPair = initV2Pair
                fadeInGainFactor = initPair.incoming.volume.coerceIn(0f, 2.0f)
                val filterSession = MpvDjFilterSession(initPair.incoming, includeEcho = false)
                applyGainLocked()
                applyEqLocked(djFilterSession = filterSession)
                var lastRate = 1f
                var lastPreservePitch = true
                if (abs(initPair.incoming.playbackRate - lastRate) >= 0.015f ||
                    initPair.incoming.preservePitch != lastPreservePitch
                ) {
                    lastPreservePitch = initPair.incoming.preservePitch
                    lastRate = initPair.incoming.playbackRate.coerceIn(0.2f, 1.5f)
                    sendCommand("set_property", "audio-pitch-correction", lastPreservePitch)
                    pitchCorrectionApplied = lastPreservePitch
                    sendCommand("set_property", "speed", lastRate.toDouble())
                    _state.update { it.copy(playbackRate = lastRate) }
                } else {
                    sendCommand("set_property", "audio-pitch-correction", false)
                    pitchCorrectionApplied = false
                    sendCommand("set_property", "speed", 1.0)
                    _state.update { it.copy(playbackRate = 1f) }
                }
                if (cleanStartSec > 0.05f) {
                    sendCommand("set_property", "start", String.format(Locale.US, "%.3f", cleanStartSec))
                } else {
                    sendCommand("set_property", "start", "none")
                }
                sendCommand("set_property", "replaygain", "no")
                sendCommand("set_property", "pause", if (expectFlac || !desiredPlaying) true else false)
                sendCommand("playlist-clear")
                sendCommand("loadfile", url, "replace")

                val initFilterMode = initPair.incoming.filterMode
                val thread = Thread({
                    try {
                        awaitIncomingReady(readyLatch) { fadeInGen != myFadeGen }
                        if (released.get() || fadeInGen != myFadeGen) return@Thread
                        val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                        val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                        var lastFilterMode = initFilterMode
                        var lastFilterUpdateMs = 0L
                        var currentRate = lastRate
                        var currentPreservePitch = lastPreservePitch
                        var lastSpeedUpdateMs = 0L
                        var currentIncomingGainTrim = initIncomingGainTrim
                        var incomingTrimLatched = preIncomingGainTrim != null
                        for (step in 1..steps) {
                            while ((fadeInPaused || !desiredPlaying) && !released.get() && fadeInGen == myFadeGen) {
                                runCatching { Thread.sleep(40L) }
                            }
                            if (released.get() || fadeInGen != myFadeGen) return@Thread
                            var sleptMs = 0L
                            while (sleptMs < stepMs && !released.get() && fadeInGen == myFadeGen) {
                                if (fadeInPaused || !desiredPlaying) {
                                    runCatching { Thread.sleep(40L) }
                                    continue
                                }
                                val chunk = minOf(25L, stepMs - sleptMs)
                                runCatching { Thread.sleep(chunk) }
                                sleptMs += chunk
                            }
                            while ((fadeInPaused || !desiredPlaying) && !released.get() && fadeInGen == myFadeGen) {
                                runCatching { Thread.sleep(40L) }
                            }
                            if (released.get() || fadeInGen != myFadeGen) return@Thread
                            val p = step.toFloat() / steps.toFloat()
                            if (!incomingTrimLatched && cleanDj.autoGainMatch && !normalizeVolume &&
                                outgoingRms != null && outgoingRms > 1e-4f && p >= 0.15f
                            ) {
                                val inRms = DjTelemetryBus.recentRms
                                if (inRms > 0.005f) {
                                    currentIncomingGainTrim = DjMixEvaluator.computeAutoGainTrim(outgoingRms, inRms)
                                    incomingTrimLatched = true
                                }
                            }
                            val liveIncomingBpm = DjTelemetryBus.detectedBpm.takeIf {
                                it.isFinite() && it > 20f && DjTelemetryBus.bpmConfidence >= 0.35f
                            }
                            val pair = DjMixEvaluator.evaluate(
                                settings = cleanDj,
                                progress = p,
                                outgoingBpm = resolvedOutgoingBpm,
                                incomingBpm = preIncomingBpm ?: liveIncomingBpm,
                                quantizedSwapPoint = quantizedSwapPoint,
                                incomingGainTrim = currentIncomingGainTrim,
                            )
                            val inFrame = pair.incoming
                            fadeInGainFactor = inFrame.volume.coerceIn(0f, 2.0f)
                            DjTelemetryBus.onTransitionState(active = true, progress = p, style = cleanDj.transitionStyle)

                            val nowMs = System.currentTimeMillis()
                            val modeChanged = inFrame.filterMode != lastFilterMode
                            val filterCmds = if (!awaitingFileLoaded &&
                                (modeChanged || lastFilterUpdateMs == 0L || nowMs - lastFilterUpdateMs >= 85L)
                            ) {
                                filterSession.diffCommands(inFrame).also { cmds ->
                                    if (cmds.isNotEmpty() || modeChanged) {
                                        lastFilterUpdateMs = nowMs
                                        lastFilterMode = inFrame.filterMode
                                    }
                                }
                            } else {
                                emptyList()
                            }

                            val targetRate = inFrame.playbackRate.coerceIn(0.2f, 1.5f)
                            val pitchChanged = inFrame.preservePitch != currentPreservePitch
                            val shouldUpdateSpeed = pitchChanged ||
                                (abs(targetRate - currentRate) >= 0.015f && (lastSpeedUpdateMs == 0L || nowMs - lastSpeedUpdateMs >= 85L))
                            if (shouldUpdateSpeed) {
                                currentRate = targetRate
                                currentPreservePitch = inFrame.preservePitch
                                lastSpeedUpdateMs = nowMs
                            }

                            val sendSpeedNow = shouldUpdateSpeed
                            val speedToSend = currentRate
                            val preservePitchToSend = currentPreservePitch

                            commandExecutor.execute {
                                if (released.get() || writer == null || fadeInGen != myFadeGen || fadeInPaused || !desiredPlaying) return@execute
                                applyGainLocked()
                                for (cmd in filterCmds) {
                                    sendCommand(*cmd.toTypedArray())
                                }
                                if (sendSpeedNow) {
                                    sendCommand("set_property", "audio-pitch-correction", preservePitchToSend)
                                    pitchCorrectionApplied = preservePitchToSend
                                    sendCommand("set_property", "speed", speedToSend.toDouble())
                                    _state.update { it.copy(playbackRate = speedToSend) }
                                }
                            }
                        }
                        while ((fadeInPaused || !desiredPlaying) && !released.get() && fadeInGen == myFadeGen) {
                            runCatching { Thread.sleep(40L) }
                        }
                        if (!released.get() && fadeInGen == myFadeGen) {
                            fadeInGainFactor = 1f
                            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
                            commandExecutor.execute {
                                if (released.get() || writer == null || fadeInGen != myFadeGen) return@execute
                                applyGainLocked()
                                applyEqLocked(djFilterSession = null)
                                sendCommand("set_property", "start", "none")
                                applyPitchCorrectionForCurrentRateLocked()
                                sendCommand("set_property", "speed", syncPlaybackRate.toDouble())
                                _state.update { it.copy(playbackRate = syncPlaybackRate) }
                            }
                        }
                    } finally {
                        synchronized(fadeInLock) {
                            if (fadeInThread === Thread.currentThread()) {
                                fadeInThread = null
                            }
                        }
                    }
                }, "yawave-mpv-fadein-v2-$myFadeGen").apply { isDaemon = true }
                synchronized(fadeInLock) {
                    if (!released.get() && fadeInGen == myFadeGen) {
                        fadeInThread = thread
                        thread.start()
                    }
                }
            } else {
                fadeInGainFactor = 0.01f
                val v1FilterSession = if (djMode) {
                    val (lo0, mid0, hi0) = DjCrossover.incomingGains(0f)
                    MpvDjFilterSession(v1CrossoverFrame(lo0, mid0, hi0), includeEcho = false)
                } else {
                    null
                }
                applyGainLocked()
                applyEqLocked(djFilterSession = v1FilterSession)
                if (cleanStartSec > 0.05f) {
                    sendCommand("set_property", "start", String.format(Locale.US, "%.3f", cleanStartSec))
                } else {
                    sendCommand("set_property", "start", "none")
                }
                sendCommand("set_property", "speed", 1.0)
                sendCommand("set_property", "audio-pitch-correction", false)
                pitchCorrectionApplied = false
                sendCommand("set_property", "replaygain", "no")
                sendCommand("set_property", "pause", if (expectFlac || !desiredPlaying) true else false)
                sendCommand("playlist-clear")
                sendCommand("loadfile", url, "replace")

                val thread = Thread({
                    try {
                        awaitIncomingReady(readyLatch) { fadeInGen != myFadeGen }
                        if (released.get() || fadeInGen != myFadeGen) return@Thread
                        val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                        val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                        var lastFilterUpdateMs = 0L
                        for (step in 1..steps) {
                            while ((fadeInPaused || !desiredPlaying) && !released.get() && fadeInGen == myFadeGen) {
                                runCatching { Thread.sleep(40L) }
                            }
                            if (released.get() || fadeInGen != myFadeGen) return@Thread
                            var sleptMs = 0L
                            while (sleptMs < stepMs && !released.get() && fadeInGen == myFadeGen) {
                                if (fadeInPaused || !desiredPlaying) {
                                    runCatching { Thread.sleep(40L) }
                                    continue
                                }
                                val chunk = minOf(25L, stepMs - sleptMs)
                                runCatching { Thread.sleep(chunk) }
                                sleptMs += chunk
                            }
                            while ((fadeInPaused || !desiredPlaying) && !released.get() && fadeInGen == myFadeGen) {
                                runCatching { Thread.sleep(40L) }
                            }
                            if (released.get() || fadeInGen != myFadeGen) return@Thread
                            val p = step.toFloat() / steps.toFloat()
                            var filterCmds: List<List<String>> = emptyList()
                            val factor = if (djMode) {
                                val (lo, mid, hi) = DjCrossover.incomingGains(p)
                                val nowMs = System.currentTimeMillis()
                                if (v1FilterSession != null && !awaitingFileLoaded &&
                                    (lastFilterUpdateMs == 0L || nowMs - lastFilterUpdateMs >= 85L)
                                ) {
                                    val cmds = v1FilterSession.diffCommands(v1CrossoverFrame(lo, mid, hi))
                                    if (cmds.isNotEmpty()) {
                                        lastFilterUpdateMs = nowMs
                                        filterCmds = cmds
                                    }
                                }
                                (0.35f * lo + 0.35f * mid + 0.30f * hi).coerceIn(0.01f, 1f)
                            } else {
                                p.coerceIn(0.01f, 1f)
                            }
                            fadeInGainFactor = factor
                            commandExecutor.execute {
                                if (released.get() || writer == null || fadeInGen != myFadeGen || fadeInPaused || !desiredPlaying) return@execute
                                applyGainLocked()
                                for (cmd in filterCmds) {
                                    sendCommand(*cmd.toTypedArray())
                                }
                            }
                        }
                        while ((fadeInPaused || !desiredPlaying) && !released.get() && fadeInGen == myFadeGen) {
                            runCatching { Thread.sleep(40L) }
                        }
                        if (!released.get() && fadeInGen == myFadeGen) {
                            fadeInGainFactor = 1f
                            commandExecutor.execute {
                                if (released.get() || writer == null || fadeInGen != myFadeGen) return@execute
                                applyGainLocked()
                                applyEqLocked(djFilterSession = null)
                                sendCommand("set_property", "start", "none")
                                applyPitchCorrectionForCurrentRateLocked()
                                sendCommand("set_property", "speed", syncPlaybackRate.toDouble())
                            }
                        }
                    } finally {
                        synchronized(fadeInLock) {
                            if (fadeInThread === Thread.currentThread()) {
                                fadeInThread = null
                            }
                        }
                    }
                }, "yawave-mpv-fadein-$myFadeGen").apply { isDaemon = true }
                synchronized(fadeInLock) {
                    if (!released.get() && fadeInGen == myFadeGen) {
                        fadeInThread = thread
                        thread.start()
                    }
                }
            }
        }
    }

    private fun cancelFadeIn() {
        synchronized(fadeInLock) {
            fadeInGen++
            fadeInPaused = false
            fadeInThread?.interrupt()
            fadeInThread = null
        }
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
    }

    private fun sendOutgoingCommand(
        session: OutgoingFadeSession,
        jsonLine: String,
        allowWhenCancelled: Boolean = false,
    ): Boolean {
        if (!allowWhenCancelled && session.cancelled) return false
        return synchronized(session.commandLock) {
            if (!allowWhenCancelled && session.cancelled) return@synchronized false
            runCatching {
                session.writer.write(jsonLine)
                session.writer.newLine()
                session.writer.flush()
                true
            }.getOrDefault(false)
        }
    }

    private fun cleanupOutgoingSession(session: OutgoingFadeSession) {
        synchronized(session.commandLock) {
            runCatching { session.writer.close() }
            runCatching { session.channel?.close() }
        }
        runCatching { session.process.destroy() }
        runCatching { session.process.destroyForcibly() }
        session.socketPath?.let { runCatching { Files.deleteIfExists(it) } }
    }

    private fun finishOutgoingCrossfade() {
        val session = synchronized(outgoingFadeLock) {
            val current = outgoingFade
            outgoingFade = null
            current?.also { it.cancelled = true }
        } ?: return
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        if (session.process.isAlive) {
            sendOutgoingCommand(session, """{"command":["quit"]}""", allowWhenCancelled = true)
        }
        session.fadeThread?.interrupt()
        cleanupOutgoingSession(session)
    }

    private fun pauseOutgoingCrossfade(paused: Boolean) {
        val session = synchronized(outgoingFadeLock) { outgoingFade } ?: return
        if (session.cancelled) return
        session.paused = paused
        sendOutgoingCommand(session, """{"command":["set_property","pause",$paused]}""")
    }

    private fun applyOutgoingGain(session: OutgoingFadeSession) {
        if (session.cancelled) return
        val pairedIn = synchronized(fadeInLock) { if (fadeInThread != null) fadeInGainFactor else 0f }
        val g = effectiveGain(session.currentGainFactor, pairedIn, session.normGainDb)
        val effectiveMuted = muted || g <= 0.0001f
        sendOutgoingCommand(session, """{"command":["set_property","mute",$effectiveMuted]}""")
        if (!effectiveMuted) {
            val db = (20.0 * log10(g.toDouble())).coerceIn(-60.0, 6.0)
            sendOutgoingCommand(session, """{"command":["set_property","volume-gain",$db]}""")
        }
    }

    private fun applyOutgoingGainIfActive() {
        val session = synchronized(outgoingFadeLock) { outgoingFade } ?: return
        applyOutgoingGain(session)
    }

    private fun formatMpvCommandJson(vararg args: Any): String {
        val elements: List<JsonElement> = args.map { arg ->
            when (arg) {
                is String -> JsonPrimitive(arg)
                is Number -> JsonPrimitive(arg)
                is Boolean -> JsonPrimitive(arg)
                else -> JsonPrimitive(arg.toString())
            }
        }
        return buildJsonObject {
            put("command", JsonArray(elements))
        }.toString()
    }

    private fun signalIncomingReady() {
        incomingReadyLatch?.countDown()
    }

    private fun awaitIncomingReady(
        latch: CountDownLatch?,
        timeoutMs: Long = 2_500L,
        isCancelled: () -> Boolean,
    ) {
        if (latch == null || latch.count == 0L) return
        val deadline = System.currentTimeMillis() + timeoutMs
        while (latch.count > 0L && !isCancelled() && !released.get()) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            try {
                if (latch.await(minOf(40L, remaining), TimeUnit.MILLISECONDS)) return
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    @JvmOverloads
    private fun spawnMpvFadeOut(
        oldProc: Process,
        oldWriter: BufferedWriter,
        oldChannel: SocketChannel?,
        oldSocket: Path?,
        fadeSec: Float,
        djMode: Boolean,
        myLoadSeq: Long,
        initialPaused: Boolean,
        outgoingNormGainDb: Float = 0f,
    ) {
        val readyLatch = incomingReadyLatch
        val session = OutgoingFadeSession(
            process = oldProc,
            writer = oldWriter,
            channel = oldChannel,
            socketPath = oldSocket,
            djMode = djMode,
            fadeSec = fadeSec,
            normGainDb = outgoingNormGainDb,
        ).apply {
            paused = initialPaused
        }
        synchronized(outgoingFadeLock) {
            if (released.get() || loadSeq.get() != myLoadSeq) {
                session.cancelled = true
                cleanupOutgoingSession(session)
                return
            }
            outgoingFade = session
        }
        if (initialPaused) {
            sendOutgoingCommand(session, """{"command":["set_property","pause",true]}""")
        }
        val thread = Thread({
            try {
                awaitIncomingReady(readyLatch) { session.cancelled || session.fadeAborted || !oldProc.isAlive }
                if (session.cancelled || session.fadeAborted || released.get() || !oldProc.isAlive) return@Thread
                val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                val filterSession = if (djMode) {
                    MpvDjFilterSession(v1CrossoverFrame(1f, 1f, 1f), includeEcho = false)
                } else {
                    null
                }
                if (filterSession != null) {
                    val outChain = buildOutgoingFilterChain(filterSession, eqSettings)
                    sendOutgoingCommand(session, formatMpvCommandJson("af", "set", outChain))
                }
                var lastFilterUpdateMs = 0L
                for (step in 1..steps) {
                    while (session.paused && !session.cancelled && !session.fadeAborted && !released.get()) {
                        runCatching { Thread.sleep(40L) }
                    }
                    if (session.cancelled || session.fadeAborted || released.get() || !oldProc.isAlive) break
                    val p = step.toFloat() / steps.toFloat()
                    val factor = if (djMode) {
                        val (lo, mid, hi) = DjCrossover.outgoingGains(p)
                        val nowMs = System.currentTimeMillis()
                        if (filterSession != null && (lastFilterUpdateMs == 0L || nowMs - lastFilterUpdateMs >= 85L)) {
                            val cmds = filterSession.diffCommands(v1CrossoverFrame(lo, mid, hi))
                            if (cmds.isNotEmpty()) {
                                lastFilterUpdateMs = nowMs
                                for (cmd in cmds) {
                                    sendOutgoingCommand(session, formatMpvCommandJson(*cmd.toTypedArray()))
                                }
                            }
                        }
                        (0.35f * lo + 0.35f * mid + 0.30f * hi).coerceIn(0f, 1f)
                    } else {
                        (1f - p).coerceIn(0f, 1f)
                    }
                    if (session.cancelled || session.fadeAborted || released.get()) break
                    session.currentGainFactor = factor
                    applyOutgoingGain(session)
                    var sleptMs = 0L
                    while (sleptMs < stepMs && !session.cancelled && !session.fadeAborted && !released.get()) {
                        if (session.paused) {
                            runCatching { Thread.sleep(40L) }
                            continue
                        }
                        val chunk = minOf(25L, stepMs - sleptMs)
                        runCatching { Thread.sleep(chunk) }
                        sleptMs += chunk
                    }
                    if (session.cancelled || session.fadeAborted || released.get()) break
                }
                while (session.paused && !session.cancelled && !session.fadeAborted && !released.get()) {
                    runCatching { Thread.sleep(40L) }
                }
                if (!session.cancelled && !session.fadeAborted && !released.get() && oldProc.isAlive) {
                    sendOutgoingCommand(session, """{"command":["quit"]}""")
                }
            } finally {
                if (!session.fadeAborted) {
                    synchronized(outgoingFadeLock) {
                        if (outgoingFade === session) {
                            outgoingFade = null
                        }
                    }
                    if (!released.get()) {
                        runCatching {
                            commandExecutor.execute {
                                if (!released.get() && writer != null) applyGainLocked()
                            }
                        }
                    }
                    cleanupOutgoingSession(session)
                }
            }
        }, "yawave-mpv-fadeout")
        session.fadeThread = thread
        thread.isDaemon = true
        thread.start()
    }

    @JvmOverloads
    private fun spawnMpvFadeOutV2(
        oldProc: Process,
        oldWriter: BufferedWriter,
        oldChannel: SocketChannel?,
        oldSocket: Path?,
        fadeSec: Float,
        dj: DjMixSettings,
        quantizedSwapPoint: Float?,
        incomingGainTrim: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        myLoadSeq: Long,
        initialPaused: Boolean,
        outgoingNormGainDb: Float = 0f,
    ) {
        val readyLatch = incomingReadyLatch
        val session = OutgoingFadeSession(
            process = oldProc,
            writer = oldWriter,
            channel = oldChannel,
            socketPath = oldSocket,
            djMode = true,
            fadeSec = fadeSec,
            normGainDb = outgoingNormGainDb,
        ).apply {
            paused = initialPaused
        }
        synchronized(outgoingFadeLock) {
            if (released.get() || loadSeq.get() != myLoadSeq) {
                session.cancelled = true
                cleanupOutgoingSession(session)
                return
            }
            outgoingFade = session
        }
        if (initialPaused) {
            sendOutgoingCommand(session, """{"command":["set_property","pause",true]}""")
        }
        val thread = Thread({
            try {
                awaitIncomingReady(readyLatch) { session.cancelled || session.fadeAborted || !oldProc.isAlive }
                if (session.cancelled || session.fadeAborted || released.get() || !oldProc.isAlive) return@Thread
                val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                val initPair = DjMixEvaluator.evaluate(
                    settings = dj,
                    progress = 0f,
                    outgoingBpm = outgoingBpm,
                    incomingBpm = incomingBpm,
                    quantizedSwapPoint = quantizedSwapPoint,
                    incomingGainTrim = incomingGainTrim,
                )
                val echoEnabled = dj.echoTailEnabled || dj.transitionStyle == DjTransitionStyle.EchoWash
                val initOutFrame = initPair.outgoing
                val filterSession = MpvDjFilterSession(initOutFrame, includeEcho = echoEnabled)
                val outChain = buildOutgoingFilterChain(filterSession, eqSettings)
                sendOutgoingCommand(session, formatMpvCommandJson("af", "set", outChain))

                var lastFilterMode: DjDeckFilterMode = initOutFrame.filterMode
                var lastFilterUpdateMs = 0L
                var currentRate = 1f
                var currentPreservePitch = true
                var lastSpeedUpdateMs = 0L
                for (step in 1..steps) {
                    while (session.paused && !session.cancelled && !session.fadeAborted && !released.get()) {
                        runCatching { Thread.sleep(40L) }
                    }
                    if (session.cancelled || session.fadeAborted || released.get() || !oldProc.isAlive) break
                    val p = step.toFloat() / steps.toFloat()
                    val pair = DjMixEvaluator.evaluate(
                        settings = dj,
                        progress = p,
                        outgoingBpm = outgoingBpm,
                        incomingBpm = incomingBpm,
                        quantizedSwapPoint = quantizedSwapPoint,
                        incomingGainTrim = incomingGainTrim,
                    )
                    val outFrame = pair.outgoing
                    if (session.cancelled || session.fadeAborted || released.get()) break
                    session.currentGainFactor = outFrame.volume.coerceIn(0f, 1.6f)
                    applyOutgoingGain(session)

                    val nowMs = System.currentTimeMillis()
                    val modeChanged = outFrame.filterMode != lastFilterMode
                    if (modeChanged || lastFilterUpdateMs == 0L || nowMs - lastFilterUpdateMs >= 85L) {
                        val cmds = filterSession.diffCommands(outFrame)
                        if (cmds.isNotEmpty() || modeChanged) {
                            lastFilterUpdateMs = nowMs
                            lastFilterMode = outFrame.filterMode
                            for (cmd in cmds) {
                                sendOutgoingCommand(session, formatMpvCommandJson(*cmd.toTypedArray()))
                            }
                        }
                    }

                    val targetRate = outFrame.playbackRate.coerceIn(0.2f, 1.5f)
                    val pitchChanged = outFrame.preservePitch != currentPreservePitch
                    if (pitchChanged ||
                        (abs(targetRate - currentRate) >= 0.015f && (lastSpeedUpdateMs == 0L || nowMs - lastSpeedUpdateMs >= 85L))
                    ) {
                        currentRate = targetRate
                        currentPreservePitch = outFrame.preservePitch
                        lastSpeedUpdateMs = nowMs
                        sendOutgoingCommand(
                            session,
                            formatMpvCommandJson("set_property", "audio-pitch-correction", currentPreservePitch),
                        )
                        sendOutgoingCommand(
                            session,
                            formatMpvCommandJson("set_property", "speed", currentRate.toDouble()),
                        )
                    }

                    var sleptMs = 0L
                    while (sleptMs < stepMs && !session.cancelled && !session.fadeAborted && !released.get()) {
                        if (session.paused) {
                            runCatching { Thread.sleep(40L) }
                            continue
                        }
                        val chunk = minOf(25L, stepMs - sleptMs)
                        runCatching { Thread.sleep(chunk) }
                        sleptMs += chunk
                    }
                    if (session.cancelled || session.fadeAborted || released.get()) break
                }
                while (session.paused && !session.cancelled && !session.fadeAborted && !released.get()) {
                    runCatching { Thread.sleep(40L) }
                }
                if (!session.cancelled && !session.fadeAborted && !released.get() && oldProc.isAlive) {
                    sendOutgoingCommand(session, """{"command":["quit"]}""")
                }
            } finally {
                if (!session.fadeAborted) {
                    synchronized(outgoingFadeLock) {
                        if (outgoingFade === session) {
                            outgoingFade = null
                        }
                    }
                    if (!released.get()) {
                        runCatching {
                            commandExecutor.execute {
                                if (!released.get() && writer != null) applyGainLocked()
                            }
                        }
                    }
                    cleanupOutgoingSession(session)
                }
            }
        }, "yawave-mpv-fadeout-v2")
        session.fadeThread = thread
        thread.isDaemon = true
        thread.start()
    }

    override fun play() {
        if (released.get()) return
        desiredPlaying = true
        fadeInPaused = false
        if (_state.value.status == PlaybackStatus.Ended) {
            posSnapshot = PosSnapshot(
                0.0,
                if (!mpvPaused && !pausedForCache && !awaitingFileLoaded) System.nanoTime() else 0L,
            )
        } else if (posSnapshot.nanoTime == 0L) {
            val baseSec = if (posSnapshot.positionSec > 0.0) posSnapshot.positionSec else _state.value.positionSec.toDouble()
            posSnapshot = PosSnapshot(
                baseSec,
                if (!mpvPaused && !pausedForCache && !awaitingFileLoaded) System.nanoTime() else 0L,
            )
        }
        if (_state.value.status != PlaybackStatus.Ended) {
            pauseOutgoingCrossfade(paused = false)
            if (syncTransitionActive && syncDeckBPendingStart.get()) {
                synchronized(syncDeckBLock) { syncDeckB }?.let { session ->
                    if (session.prepared) {
                        sendSyncDeckBCommand(session, """{"command":["set_property","pause",false]}""")
                    }
                }
            }
        }
        wakeBeatPacer()
        commandExecutor.execute {
            if (released.get()) return@execute
            if (_state.value.status != PlaybackStatus.Ended) {
                pauseOutgoingCrossfade(paused = false)
            }
            if (writer == null) return@execute
            if (_state.value.status == PlaybackStatus.Ended) {
                finishOutgoingCrossfade()
                sendCommand("seek", 0.0, "absolute")
            }
            sendCommand("set_property", "pause", false)
            _state.update { cur ->
                if (cur.status == PlaybackStatus.Paused || cur.status == PlaybackStatus.Ended) {
                    cur.copy(status = PlaybackStatus.Playing, buffering = pausedForCache || awaitingFileLoaded)
                } else {
                    cur
                }
            }
        }
    }

    override fun pause() {
        if (released.get()) return
        desiredPlaying = false
        fadeInPaused = true
        val frozenSec = exactPositionMs() / 1000.0
        posSnapshot = PosSnapshot(frozenSec, 0L)
        _state.update { cur ->
            if (cur.status == PlaybackStatus.Playing || cur.status == PlaybackStatus.Loading) {
                cur.copy(positionSec = frozenSec.toFloat())
            } else {
                cur
            }
        }
        pauseOutgoingCrossfade(paused = true)
        if (syncTransitionActive) {
            synchronized(syncDeckBLock) { syncDeckB }?.let { session ->
                if (session.prepared) {
                    sendSyncDeckBCommand(session, """{"command":["set_property","pause",true]}""")
                }
            }
        }
        beatTimeline.reset()
        BassMeterBus.reset()
        commandExecutor.execute {
            if (released.get()) return@execute
            pauseOutgoingCrossfade(paused = true)
            if (writer == null) return@execute
            sendCommand("set_property", "pause", true)
            _state.update { cur ->
                if (cur.status == PlaybackStatus.Playing || cur.status == PlaybackStatus.Loading) {
                    cur.copy(status = PlaybackStatus.Paused, buffering = false)
                } else {
                    cur
                }
            }
        }
    }

    override fun stop() {
        if (released.get()) return
        clearPreload()
        val myLoadSeq = loadSeq.incrementAndGet()
        syncTransitionActive = false
        cancelSyncDeckB()
        finishOutgoingCrossfade()
        cancelFadeIn()
        incomingReadyLatch?.countDown()
        incomingReadyLatch = null
        fadeInGainFactor = 1f
        syncPlaybackRate = 1f
        syncPreservePitch = true
        pendingStartSec = 0f
        posSnapshot = PosSnapshot(0.0, 0L)
        desiredPlaying = false
        awaitingFileLoaded = true
        beatResetPending.set(true)
        beatTimeline.reset()
        BassMeterBus.reset()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = myLoadSeq)
        commandExecutor.execute {
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            finishOutgoingCrossfade()
            cancelFadeIn()
            fadeInGainFactor = 1f
            if (writer != null) {
                applyGainLocked()
                sendCommand("stop")
                sendCommand("playlist-clear")
                sendCommand("set_property", "start", "none")
                sendCommand("set_property", "speed", 1.0)
                applyPitchCorrectionForCurrentRateLocked()
                if (activeDjFilterSession != null) {
                    applyEqLocked()
                }
            }
        }
    }

    override fun seekTo(positionSec: Float) {
        if (released.get()) return
        val clamped = positionSec.coerceAtLeast(0f)
        lastSeekAtMs = System.currentTimeMillis()
        pendingStartSec = 0f
        posSnapshot = PosSnapshot(
            clamped.toDouble(),
            if (desiredPlaying && !mpvPaused && !pausedForCache && !awaitingFileLoaded) System.nanoTime() else 0L,
        )
        beatResetPending.set(true)
        beatTimeline.reset()
        BassMeterBus.reset()
        _state.update { it.copy(positionSec = clamped, playbackRate = syncPlaybackRate) }
        finishOutgoingCrossfade()
        val wasFadingIn = fadeInThread != null || fadeInGainFactor < 0.999f || activeDjFilterSession != null
        cancelFadeIn()
        fadeInGainFactor = 1f
        commandExecutor.execute {
            if (released.get()) return@execute
            finishOutgoingCrossfade()
            val shouldRestore = wasFadingIn || fadeInThread != null || fadeInGainFactor < 0.999f || activeDjFilterSession != null
            cancelFadeIn()
            fadeInGainFactor = 1f
            if (writer == null) return@execute
            if (shouldRestore) {
                applyGainLocked()
                if (activeDjFilterSession != null) {
                    applyEqLocked()
                }
            }
            applyPitchCorrectionForCurrentRateLocked()
            sendCommand("set_property", "speed", syncPlaybackRate.toDouble())
            sendCommand("seek", clamped.toDouble(), "absolute+exact")
        }
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        if (released.get() || syncTransitionActive) return
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null || syncTransitionActive) return@execute
            applyGainLocked()
        }
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        this.normalizeVolume = enabled
        if (released.get() || syncTransitionActive) return
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null || syncTransitionActive) return@execute
            applyGainLocked()
        }
    }

    override fun setTrackNormalizationGainDb(gainDb: Float) {
        this.activeNormGainDb = if (gainDb.isFinite()) gainDb else 0f
        if (released.get() || syncTransitionActive) return
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null || syncTransitionActive) return@execute
            applyGainLocked()
        }
    }

    override fun setEqualizer(settings: AudioEqSettings) {
        this.eqSettings = settings.normalized()
        if (released.get()) return
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyEqLocked(activeDjFilterSession)
        }
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        if (released.get()) return
        if (syncTransitionActive) {
            if (muted) {
                commandExecutor.execute {
                    if (!released.get() && writer != null) sendCommand("set_property", "mute", true)
                }
                synchronized(syncDeckBLock) { syncDeckB }?.let { session ->
                    sendSyncDeckBCommand(session, """{"command":["set_property","mute",true]}""")
                }
            }
            return
        }
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
        }
    }

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
        if (released.get()) return
        val clamped = if (rate.isFinite()) rate.coerceIn(0.5f, 2.0f) else 1f
        val prevWantPitch = abs(syncPlaybackRate - 1f) >= 0.001f && syncPreservePitch
        val nextWantPitch = abs(clamped - 1f) >= 0.001f && preservePitch
        if (abs(clamped - syncPlaybackRate) < 0.001f && prevWantPitch == nextWantPitch) {
            syncPreservePitch = preservePitch
            return
        }
        val currentMs = exactPositionMs()
        posSnapshot = PosSnapshot(
            positionSec = currentMs / 1000.0,
            nanoTime = if (_state.value.status == PlaybackStatus.Playing && !mpvPaused && !pausedForCache && !awaitingFileLoaded) {
                System.nanoTime()
            } else {
                0L
            },
        )
        syncPlaybackRate = clamped
        syncPreservePitch = preservePitch
        if (fadeInThread != null) return
        _state.update { it.copy(playbackRate = clamped) }
        commandExecutor.execute {
            if (released.get() || writer == null || fadeInThread != null) return@execute
            applyPitchCorrectionForCurrentRateLocked()
            sendCommand("set_property", "speed", syncPlaybackRate.toDouble())
        }
    }

    private fun applyPitchCorrectionForCurrentRateLocked() {
        val wantPitchCorrection = abs(syncPlaybackRate - 1f) >= 0.001f && syncPreservePitch
        if (wantPitchCorrection != pitchCorrectionApplied) {
            sendCommand("set_property", "audio-pitch-correction", wantPitchCorrection)
            pitchCorrectionApplied = wantPitchCorrection
        }
    }

    override fun exactPositionMs(): Long {
        val st = _state.value
        val snap = posSnapshot
        val baseSec = if (snap.nanoTime > 0L) snap.positionSec else st.positionSec.toDouble()
        var posMs = (baseSec * 1000.0).toLong()
        if (st.status == PlaybackStatus.Playing &&
            !mpvPaused &&
            !pausedForCache &&
            !awaitingFileLoaded &&
            snap.nanoTime > 0L
        ) {
            val elapsedMs = ((System.nanoTime() - snap.nanoTime) / 1_000_000L).coerceAtLeast(0L)
            val rate = st.playbackRate.takeIf { it.isFinite() && it > 0f } ?: 1f
            posMs += (elapsedMs.coerceAtMost(2_000L) * rate.toDouble()).toLong()
        }
        if (st.durationSec > 0f) {
            val durMs = (st.durationSec * 1000.0).toLong()
            if (durMs > 0L) posMs = posMs.coerceAtMost(durMs)
        }
        return posMs.coerceAtLeast(0L)
    }

    private fun effectiveGain(
        factor: Float,
        pairedFactor: Float = 0f,
        normGainDb: Float = activeNormGainDb,
    ): Float {
        if (muted) return 0f
        val safeFactor = if (factor.isFinite()) factor.coerceAtLeast(0f) else 0f
        val headroom = crossfadePairHeadroom(safeFactor, pairedFactor)
        val normLinear = if (normalizeVolume) dbToLinearGain(normGainDb) else 1f
        return (volumeToGain(volume) * safeFactor * headroom * normLinear).coerceIn(0f, 2.0f)
    }

    private fun applyGainLocked() {
        val outSession = synchronized(outgoingFadeLock) { outgoingFade?.takeIf { !it.cancelled } }
        val outFactor = outSession?.currentGainFactor ?: 0f
        val gain = effectiveGain(fadeInGainFactor, outFactor, activeNormGainDb)
        val effectiveMuted = muted || gain <= 0.0001f
        sendCommand("set_property", "volume", 100.0)
        sendCommand("set_property", "mute", effectiveMuted)
        if (!effectiveMuted) {
            val db = (20.0 * log10(gain.toDouble())).coerceIn(-60.0, 6.0)
            sendCommand("set_property", "volume-gain", db)
        }
    }

    private fun v1CrossoverFrame(lowGain: Float, midGain: Float, highGain: Float): DjDeckDspFrame =
        DjDeckDspFrame(
            volume = 1f,
            lowGain = lowGain,
            midGain = midGain,
            highGain = highGain,
            lowCrossHz = DjCrossover.LOW_SPLIT_HZ.toFloat(),
            highCrossHz = DjCrossover.HIGH_SPLIT_HZ.toFloat(),
            filterOrder24Db = false,
            filterMode = DjDeckFilterMode.Bypass,
            filterCutoffHz = 20f,
            filterQ = 0.707f,
            playbackRate = 1f,
            preservePitch = true,
            echoWet = 0f,
            echoFeedback = 0f,
            echoDelayMs = 320f,
            limiterMode = DjLimiterMode.Off,
            limiterCeilingLinear = 1f,
        )

    private fun buildOutgoingFilterChain(
        djFilterSession: MpvDjFilterSession,
        eq: AudioEqSettings,
    ): String = buildList {
        add(djFilterSession.buildChain())
        buildUserEqLavfi(eq)?.let { add("@user_eq:lavfi=[$it]") }
    }.joinToString(",")

    private fun buildUserEqLavfi(eq: AudioEqSettings): String? {
        if (!eq.enabled) return null
        val parts = buildList {
            add(String.format(Locale.US, "volume=%.4f", eq.preamp))
            for (i in AudioEq.FREQS.indices) {
                val g = eq.gains.getOrElse(i) { 0f }
                if (kotlin.math.abs(g) >= 0.05f) {
                    add(String.format(Locale.US, "equalizer=f=%.0f:t=q:w=%.1f:g=%.2f", AudioEq.FREQS[i], AudioEq.Q, g))
                }
            }
            add("asoftclip=type=tanh:threshold=0.9:output=1")
        }
        return parts.joinToString(",")
    }

    private fun applyEqLocked(djFilterSession: MpvDjFilterSession? = null) {
        activeDjFilterSession = djFilterSession
        val eq = eqSettings
        val wasBeatCaptureEnabled = beatCaptureEnabled
        beatCaptureEnabled = BassMeterBus.captureEnabled
        if (!beatCaptureEnabled) {
            beatTimeline.reset()
            BassMeterBus.clearPcmTap()
        } else if (!wasBeatCaptureEnabled) {
            beatResetPending.set(true)
        }
        val chains = buildList {
            if (djFilterSession != null) {
                add(djFilterSession.buildChain())
            }
            buildUserEqLavfi(eq)?.let { add("@user_eq:lavfi=[$it]") }
            if (beatCaptureEnabled) {
                add("@beat_tap:lavfi=[$MPV_BEAT_TAP_FILTER]")
            }
        }
        if (chains.isEmpty()) sendCommand("af", "clr") else sendCommand("af", "set", chains.joinToString(","))
        wakeBeatPacer()
    }

    private fun syncBeatCaptureSetting() {
        if (released.get() || beatCaptureEnabled == BassMeterBus.captureEnabled ||
            !beatFilterUpdateQueued.compareAndSet(false, true)
        ) return
        commandExecutor.execute {
            beatFilterUpdateQueued.set(false)
            if (!released.get() && writer != null && beatCaptureEnabled != BassMeterBus.captureEnabled) {
                applyEqLocked(activeDjFilterSession)
            }
        }
    }

    override fun prepareSyncDeckB(url: String, cueInSec: Float, expectFlac: Boolean) {
        prepareSyncDeckB(url = url, cueInSec = cueInSec, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun prepareSyncDeckB(
        url: String,
        cueInSec: Float,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        if (released.get() || url.isBlank()) return
        syncDeckBNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        syncTransitionActive = false
        syncDeckBPendingStart.set(false)
        cancelSyncDeckB()
        val gen = syncDeckBGen.get()
        lastSyncARate = 1f
        lastSyncAPreservePitch = true
        lastSyncASpeedUpdateMs = 0L
        lastSyncAFilterMode = DjDeckFilterMode.Bypass
        lastSyncAFilterUpdateMs = 0L
        val cleanCue = if (cueInSec.isFinite() && cueInSec > 0.05f) cueInSec else 0f

        Thread({
            if (released.get() || syncDeckBGen.get() != gen) return@Thread
            val sock = resolveSecureMpvSocketDir().resolve(
                "yawave-mpv-syncb-${UUID.randomUUID()}.sock",
            )
            runCatching { Files.deleteIfExists(sock) }
            val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
            val cmd = mutableListOf(
                executable,
                "--no-config",
                "--no-video",
                "--no-terminal",
                "--idle=yes",
                "--keep-open=yes",
                "--keep-open-pause=yes",
                "--audio-display=no",
                "--force-window=no",
                "--volume=100",
                "--audio-format=float",
                "--audio-channels=auto-safe",
                "--audio-normalize-downmix=no",
                "--audio-pitch-correction=no",
                "--audio-swresample-o=resampler=soxr,precision=28",
                "--audio-buffer=0.2",
                "--replaygain=no",
                "--cache=yes",
                "--demuxer-max-bytes=8MiB",
                "--demuxer-max-back-bytes=512KiB",
                "--input-ipc-server=$sock",
            )
            if (isLinux) {
                cmd.add("--ao=pipewire,pulse,alsa")
            }
            val started = runCatching {
                ProcessBuilder(cmd).apply { redirectErrorStream(true) }.start()
            }.getOrNull() ?: return@Thread

            if (released.get() || syncDeckBGen.get() != gen) {
                runCatching { started.destroyForcibly() }
                return@Thread
            }

            Thread({
                val meter = BassMeter(sampleRate = 48_000f, channels = 1)
                var pendingLow: Float? = null
                var lastPtsTime: Double? = null
                var currentPtsTime: Double? = null
                runCatching {
                    started.inputStream.bufferedReader().use { r ->
                        while (true) {
                            val line = r.readLine() ?: break
                            if (released.get() || process !== started || !beatCaptureEnabled || !BassMeterBus.isCaptureActive()) continue
                            if (beatResetPending.compareAndSet(true, false)) {
                                meter.reset()
                                pendingLow = null
                                lastPtsTime = null
                                currentPtsTime = null
                            }
                            when {
                                line.startsWith("frame:") -> {
                                    val ptsIdx = line.indexOf("pts_time:")
                                    if (ptsIdx >= 0) {
                                        currentPtsTime = line.substring(ptsIdx + 9).trim().toDoubleOrNull()
                                    }
                                }
                                line.startsWith(ASTATS_LOW_PREFIX) -> {
                                    pendingLow = parseAstatsRmsDbToLinear(line.substring(ASTATS_LOW_PREFIX.length))
                                }
                                line.startsWith(ASTATS_MID_PREFIX) -> {
                                    val low = pendingLow ?: continue
                                    pendingLow = null
                                    if (mpvPaused || !desiredPlaying) continue
                                    val mid = parseAstatsRmsDbToLinear(line.substring(ASTATS_MID_PREFIX.length))
                                    val pts = currentPtsTime
                                    val dt = if (pts != null && lastPtsTime != null) {
                                        val delta = pts - lastPtsTime!!
                                        if (delta in 0.004..0.08) delta.toFloat() else DEFAULT_MPV_BLOCK_DT
                                    } else {
                                        DEFAULT_MPV_BLOCK_DT
                                    }
                                    lastPtsTime = pts
                                    val target = meter.processBandRms(
                                        rmsLow = low,
                                        rmsMid = mid,
                                        dtSec = dt,
                                        publishToBus = false,
                                    )
                                    if (pts != null && pts.isFinite()) {
                                        beatTimeline.enqueue(pts, target)
                                        wakeBeatPacer()
                                    } else {
                                        BassMeterBus.publishTargetEnergy(target)
                                    }
                                }
                            }
                        }
                    }
                }
            }, "yawave-mpv-syncb-out-$gen").apply {
                isDaemon = true
                start()
            }

            val deadline = System.currentTimeMillis() + 4_000L
            var sockChannel: SocketChannel? = null
            while (System.currentTimeMillis() < deadline && started.isAlive &&
                !released.get() && syncDeckBGen.get() == gen
            ) {
                if (Files.exists(sock)) {
                    val attempt = runCatching {
                        val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
                        ch.connect(UnixDomainSocketAddress.of(sock))
                        ch
                    }.getOrNull()
                    if (attempt != null) {
                        sockChannel = attempt
                        break
                    }
                }
                runCatching { Thread.sleep(30L) }
            }

            if (sockChannel == null || released.get() || syncDeckBGen.get() != gen) {
                runCatching { sockChannel?.close() }
                runCatching { started.destroyForcibly() }
                runCatching { Files.deleteIfExists(sock) }
                return@Thread
            }

            val sessWriter = BufferedWriter(OutputStreamWriter(Channels.newOutputStream(sockChannel), StandardCharsets.UTF_8))
            val sessReader = BufferedReader(InputStreamReader(Channels.newInputStream(sockChannel), StandardCharsets.UTF_8))
            val session = SyncDeckBSession(
                gen = gen,
                process = started,
                writer = sessWriter,
                channel = sockChannel,
                socketPath = sock,
                expectFlac = expectFlac,
            )

            synchronized(syncDeckBLock) {
                if (released.get() || syncDeckBGen.get() != gen) {
                    session.cancelled = true
                    cleanupSyncDeckBSession(session)
                    return@Thread
                }
                syncDeckB = session
            }

            val readerThread = Thread({
                readSyncDeckBIpcLoop(sessReader, session)
            }, "yawave-mpv-syncb-ipc-$gen").apply {
                isDaemon = true
                start()
            }
            session.readerThread = readerThread

            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 1, "time-pos"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 2, "duration"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 3, "pause"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 4, "eof-reached"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 5, "audio-codec-name"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 6, "paused-for-cache"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 7, "cache-buffering-state"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("observe_property", 8, "demuxer-cache-time"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "volume", 100.0))
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "mute", true))
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "volume-gain", -60.0))
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "replaygain", "no"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "audio-pitch-correction", false))
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "speed", 1.0))
            if (cleanCue > 0.05f) {
                sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "start", String.format(Locale.US, "%.3f", cleanCue)))
            } else {
                sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "start", "none"))
            }
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "pause", true))
            sendSyncDeckBCommand(session, formatMpvCommandJson("playlist-clear"))
            sendSyncDeckBCommand(session, formatMpvCommandJson("loadfile", url, "replace"))
        }, "yawave-mpv-syncb-start-$gen").apply {
            isDaemon = true
            start()
        }
    }

    private fun readSyncDeckBIpcLoop(reader: BufferedReader, session: SyncDeckBSession) {
        try {
            while (!released.get() && !session.cancelled) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                val promotedId = session.promotedSessionId
                if (promotedId != 0L) {
                    if (promotedId == ipcSessionId.get()) {
                        handleEvent(obj, promotedId)
                    }
                    continue
                }
                val event = obj["event"]?.jsonPrimitive?.content ?: continue
                when (event) {
                    "file-loaded" -> {
                        session.prepared = true
                        if (syncDeckBPendingStart.get() && syncDeckBGen.get() == session.gen &&
                            (!session.expectFlac || session.flacVerified)
                        ) {
                            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "pause", false))
                        }
                    }
                    "property-change" -> {
                        val name = obj["name"]?.jsonPrimitive?.content ?: continue
                        val data = obj["data"]
                        when (name) {
                            "duration" -> {
                                val dur = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: continue
                                if (dur > 0f) session.durationSec = dur
                            }
                            "time-pos" -> {
                                val sec = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: continue
                                if (sec >= 0f) session.positionSec = sec
                            }
                            "pause" -> {
                                val p = data?.jsonPrimitive?.booleanOrNull ?: continue
                                session.paused = p
                            }
                            "audio-codec-name" -> {
                                val codec = data?.jsonPrimitive?.content?.trim().orEmpty()
                                if (codec.isNotEmpty() && codec != "null") {
                                    session.audioCodec = codec
                                    if (session.expectFlac && !session.flacVerified && codec.equals("flac", ignoreCase = true)) {
                                        session.flacVerified = true
                                        if (session.prepared && syncDeckBPendingStart.get() && syncDeckBGen.get() == session.gen) {
                                            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "pause", false))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "end-file" -> {
                        if (obj["reason"]?.jsonPrimitive?.content == "error") {
                            session.prepared = false
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun startSyncDeckB() {
        if (released.get()) return
        syncDeckBPendingStart.set(true)
        syncTransitionActive = true
        val session = synchronized(syncDeckBLock) { syncDeckB } ?: return
        if (session.cancelled || !session.prepared) return
        if (!session.expectFlac || session.flacVerified) {
            sendSyncDeckBCommand(session, formatMpvCommandJson("set_property", "pause", false))
        }
    }

    override fun applySyncTransitionFrame(
        outgoing: DjDeckDspFrame,
        incoming: DjDeckDspFrame,
        outgoingRateMultiplier: Float,
        incomingRateMultiplier: Float,
        incomingGainTrim: Float,
    ) {
        if (released.get()) return
        syncTransitionActive = true
        val safeTrim = if (incomingGainTrim.isFinite()) incomingGainTrim.coerceIn(0.5f, 2.0f) else 1f
        val headroom = crossfadePairHeadroom(outgoing.weightedScalarGain(), incoming.weightedScalarGain() * safeTrim)
        val baseGain = if (muted) 0f else volumeToGain(volume)
        val outNorm = if (normalizeVolume) dbToLinearGain(activeNormGainDb) else 1f
        val inNorm = if (normalizeVolume) dbToLinearGain(syncDeckBNormGainDb) else 1f
        val outGain = (baseGain * outgoing.volume * headroom * outNorm).coerceIn(0f, 2.0f)
        val inGain = (baseGain * incoming.volume * safeTrim * headroom * inNorm).coerceIn(0f, 2.0f)
        val outMult = if (outgoingRateMultiplier.isFinite()) outgoingRateMultiplier else 1f
        val inMult = if (incomingRateMultiplier.isFinite()) incomingRateMultiplier else 1f
        val nowMs = System.currentTimeMillis()

        commandExecutor.execute {
            if (released.get() || !syncTransitionActive || writer == null) return@execute
            val outMuted = muted || outGain <= 0.0001f
            sendCommand("set_property", "volume", 100.0)
            sendCommand("set_property", "mute", outMuted)
            if (!outMuted) {
                val db = (20.0 * log10(outGain.toDouble())).coerceIn(-60.0, 6.0)
                sendCommand("set_property", "volume-gain", db)
            }
            val currentSession = activeDjFilterSession
            if (currentSession == null) {
                val echoEnabled = djSettings.echoTailEnabled || djSettings.transitionStyle == DjTransitionStyle.EchoWash
                val fs = MpvDjFilterSession(outgoing, includeEcho = echoEnabled)
                lastSyncAFilterMode = outgoing.filterMode
                lastSyncAFilterUpdateMs = nowMs
                applyEqLocked(fs)
            } else {
                val modeChanged = outgoing.filterMode != lastSyncAFilterMode
                if (modeChanged || lastSyncAFilterUpdateMs == 0L || nowMs - lastSyncAFilterUpdateMs >= 85L) {
                    val cmds = currentSession.diffCommands(outgoing)
                    if (cmds.isNotEmpty() || modeChanged) {
                        lastSyncAFilterUpdateMs = nowMs
                        lastSyncAFilterMode = outgoing.filterMode
                        for (cmd in cmds) {
                            sendCommand(*cmd.toTypedArray())
                        }
                    }
                }
            }
            val targetRate = (outgoing.playbackRate * outMult).coerceIn(0.5f, 2.0f)
            val wantPitch = abs(targetRate - 1f) >= 0.001f && outgoing.preservePitch
            val prevWantPitch = abs(lastSyncARate - 1f) >= 0.001f && lastSyncAPreservePitch
            val pitchChanged = wantPitch != prevWantPitch
            if (pitchChanged ||
                (abs(targetRate - lastSyncARate) >= 0.015f && (lastSyncASpeedUpdateMs == 0L || nowMs - lastSyncASpeedUpdateMs >= 85L))
            ) {
                lastSyncARate = targetRate
                lastSyncAPreservePitch = outgoing.preservePitch
                lastSyncASpeedUpdateMs = nowMs
                if (wantPitch != pitchCorrectionApplied) {
                    sendCommand("set_property", "audio-pitch-correction", wantPitch)
                    pitchCorrectionApplied = wantPitch
                }
                sendCommand("set_property", "speed", targetRate.toDouble())
                _state.update { it.copy(playbackRate = targetRate) }
            }
        }

        val sessionB = synchronized(syncDeckBLock) { syncDeckB } ?: return
        if (sessionB.cancelled || !sessionB.process.isAlive) return
        val inMuted = muted || inGain <= 0.0001f
        sendSyncDeckBCommand(sessionB, formatMpvCommandJson("set_property", "volume", 100.0))
        sendSyncDeckBCommand(sessionB, formatMpvCommandJson("set_property", "mute", inMuted))
        if (!inMuted) {
            val db = (20.0 * log10(inGain.toDouble())).coerceIn(-60.0, 6.0)
            sendSyncDeckBCommand(sessionB, formatMpvCommandJson("set_property", "volume-gain", db))
        }
        val filterB = sessionB.filterSession
        if (filterB == null) {
            val echoEnabled = djSettings.echoTailEnabled || djSettings.transitionStyle == DjTransitionStyle.EchoWash
            val fs = MpvDjFilterSession(incoming, includeEcho = echoEnabled)
            sessionB.filterSession = fs
            sessionB.lastFilterMode = incoming.filterMode
            sessionB.lastFilterUpdateMs = nowMs
            val chain = buildSyncDeckBFilterChain(fs)
            sendSyncDeckBCommand(sessionB, formatMpvCommandJson("af", "set", chain))
        } else if (sessionB.prepared) {
            val modeChanged = incoming.filterMode != sessionB.lastFilterMode
            if (modeChanged || sessionB.lastFilterUpdateMs == 0L || nowMs - sessionB.lastFilterUpdateMs >= 85L) {
                val cmds = filterB.diffCommands(incoming)
                if (cmds.isNotEmpty() || modeChanged) {
                    sessionB.lastFilterUpdateMs = nowMs
                    sessionB.lastFilterMode = incoming.filterMode
                    for (cmd in cmds) {
                        sendSyncDeckBCommand(sessionB, formatMpvCommandJson(*cmd.toTypedArray()))
                    }
                }
            }
        }
        val targetRateB = (incoming.playbackRate * inMult).coerceIn(0.5f, 2.0f)
        val wantPitchB = abs(targetRateB - 1f) >= 0.001f && incoming.preservePitch
        val prevWantPitchB = abs(sessionB.lastRate - 1f) >= 0.001f && sessionB.lastPreservePitch
        val pitchChangedB = wantPitchB != prevWantPitchB
        if (pitchChangedB ||
            (abs(targetRateB - sessionB.lastRate) >= 0.015f && (sessionB.lastSpeedUpdateMs == 0L || nowMs - sessionB.lastSpeedUpdateMs >= 85L))
        ) {
            sessionB.lastRate = targetRateB
            sessionB.lastPreservePitch = incoming.preservePitch
            sessionB.lastSpeedUpdateMs = nowMs
            if (pitchChangedB) {
                sendSyncDeckBCommand(sessionB, formatMpvCommandJson("set_property", "audio-pitch-correction", wantPitchB))
            }
            sendSyncDeckBCommand(sessionB, formatMpvCommandJson("set_property", "speed", targetRateB.toDouble()))
        }
    }

    override fun completeSyncTransition() {
        if (released.get()) return
        syncTransitionActive = false
        syncDeckBPendingStart.set(false)
        syncDeckBGen.incrementAndGet()
        val session = synchronized(syncDeckBLock) {
            val s = syncDeckB
            syncDeckB = null
            s
        }
        if (session == null) {
            restoreDeckAAfterSyncCancel()
            return
        }
        commandExecutor.execute {
            if (released.get()) {
                session.cancelled = true
                cleanupSyncDeckBSession(session)
                return@execute
            }
            runCatching { sendCommand("quit") }
            destroyProcess()
            val promotedId = ipcSessionId.incrementAndGet()
            currentProcessSessionId = promotedId
            session.promotedSessionId = promotedId
            process = session.process
            writer = session.writer
            channel = session.channel
            socketPath = session.socketPath
            readerThread = session.readerThread
            mpvPaused = session.paused
            awaitingFileLoaded = !session.prepared
            expectFlacForCurrent = session.expectFlac
            flacVerified = session.flacVerified
            pausedForCache = false
            beatResetPending.set(true)
            beatTimeline.reset()
            BassMeterBus.reset()
            syncPlaybackRate = 1f
            syncPreservePitch = true
            activeNormGainDb = syncDeckBNormGainDb
            syncDeckBNormGainDb = 0f
            fadeInGainFactor = 1f
            lastSyncARate = 1f
            lastSyncAPreservePitch = true
            lastSyncASpeedUpdateMs = 0L
            lastSyncAFilterMode = DjDeckFilterMode.Bypass
            lastSyncAFilterUpdateMs = 0L
            posSnapshot = PosSnapshot(
                session.positionSec.toDouble(),
                if (desiredPlaying && !session.paused) System.nanoTime() else 0L,
            )
            val myLoadSeq = loadSeq.incrementAndGet()
            _state.value = AudioPlaybackState(
                status = when {
                    !desiredPlaying -> PlaybackStatus.Paused
                    session.prepared -> PlaybackStatus.Playing
                    else -> PlaybackStatus.Loading
                },
                positionSec = session.positionSec,
                durationSec = session.durationSec,
                audioCodec = session.audioCodec,
                buffering = desiredPlaying && !session.prepared,
                playbackInstanceId = myLoadSeq,
            )
            sendCommand("set_property", "start", "none")
            sendCommand("set_property", "audio-pitch-correction", false)
            pitchCorrectionApplied = false
            sendCommand("set_property", "speed", 1.0)
            applyEqLocked(djFilterSession = null)
            applyGainLocked()
            if (desiredPlaying && session.prepared && session.paused) {
                sendCommand("set_property", "pause", false)
            }
            wakeBeatPacer()
        }
    }

    override fun cancelSyncTransition(keepIncoming: Boolean) {
        if (released.get()) return
        if (keepIncoming) {
            completeSyncTransition()
            return
        }
        syncTransitionActive = false
        syncDeckBPendingStart.set(false)
        cancelSyncDeckB()
        restoreDeckAAfterSyncCancel()
    }

    private fun restoreDeckAAfterSyncCancel() {
        syncPlaybackRate = 1f
        syncPreservePitch = true
        lastSyncARate = 1f
        lastSyncAPreservePitch = true
        lastSyncASpeedUpdateMs = 0L
        lastSyncAFilterMode = DjDeckFilterMode.Bypass
        lastSyncAFilterUpdateMs = 0L
        _state.update { it.copy(playbackRate = 1f) }
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyEqLocked(djFilterSession = null)
            sendCommand("set_property", "audio-pitch-correction", false)
            pitchCorrectionApplied = false
            sendCommand("set_property", "speed", 1.0)
            applyGainLocked()
        }
    }

    private fun buildSyncDeckBFilterChain(djFilterSession: MpvDjFilterSession): String = buildList {
        add(djFilterSession.buildChain())
        buildUserEqLavfi(eqSettings)?.let { add("@user_eq:lavfi=[$it]") }
        if (BassMeterBus.captureEnabled) {
            add("@beat_tap:lavfi=[$MPV_BEAT_TAP_FILTER]")
        }
    }.joinToString(",")

    private fun sendSyncDeckBCommand(session: SyncDeckBSession, jsonLine: String): Boolean {
        if (session.cancelled) return false
        return synchronized(session.commandLock) {
            if (session.cancelled) return@synchronized false
            runCatching {
                session.writer.write(jsonLine)
                session.writer.newLine()
                session.writer.flush()
                true
            }.getOrDefault(false)
        }
    }

    private fun cleanupSyncDeckBSession(session: SyncDeckBSession) {
        synchronized(session.commandLock) {
            runCatching { session.writer.close() }
            runCatching { session.channel?.close() }
        }
        runCatching { session.process.destroy() }
        runCatching { session.process.destroyForcibly() }
        session.readerThread?.interrupt()
        session.socketPath?.let { runCatching { Files.deleteIfExists(it) } }
    }

    private fun cancelSyncDeckB() {
        syncDeckBGen.incrementAndGet()
        syncDeckBPendingStart.set(false)
        val session = synchronized(syncDeckBLock) {
            val current = syncDeckB
            syncDeckB = null
            current?.also { it.cancelled = true }
        } ?: return
        if (session.process.isAlive) {
            synchronized(session.commandLock) {
                runCatching {
                    session.writer.write("""{"command":["quit"]}""")
                    session.writer.newLine()
                    session.writer.flush()
                }
            }
        }
        cleanupSyncDeckBSession(session)
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        clearPreload()
        syncTransitionActive = false
        cancelSyncDeckB()
        finishOutgoingCrossfade()
        cancelFadeIn()
        incomingReadyLatch?.countDown()
        incomingReadyLatch = null
        beatTimeline.reset()
        BassMeterBus.reset()
        wakeBeatPacer()
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        commandExecutor.execute {
            finishOutgoingCrossfade()
            cancelFadeIn()
            runCatching { sendCommand("quit") }
            destroyProcess()
        }
        commandExecutor.shutdown()
    }

    private fun ensureStarted(): Boolean {
        val p = process
        if (p != null && p.isAlive && writer != null && currentProcessSessionId == ipcSessionId.get()) {
            return true
        }
        destroyProcess()
        mpvPaused = true

        val sock = resolveSecureMpvSocketDir().resolve(
            "yawave-mpv-${UUID.randomUUID()}.sock",
        )
        runCatching { Files.deleteIfExists(sock) }
        socketPath = sock

        val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
        val cmd = mutableListOf(
            executable,
            "--no-config",
            "--no-video",
            "--no-terminal",
            "--idle=yes",
            "--keep-open=yes",
            "--keep-open-pause=yes",
            "--audio-display=no",
            "--force-window=no",
            "--volume=100",
            "--volume-max=200",
            "--audio-format=float",
            "--audio-channels=auto-safe",
            "--audio-normalize-downmix=no",
            "--audio-pitch-correction=no",
            "--audio-swresample-o=resampler=soxr,precision=28",
            "--audio-buffer=0.2",
            "--replaygain=no",
            "--cache=yes",
            "--demuxer-max-bytes=8MiB",
            "--demuxer-max-back-bytes=512KiB",
            "--input-ipc-server=$sock",
        )
        if (isLinux) {
            cmd.add("--ao=pipewire,pulse,alsa")
        }
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        val started = runCatching { pb.start() }.getOrNull() ?: return false
        process = started

        // Parse real-time dual-band RMS frames from mpv's lavfi beat tap and drain stdout/stderr
        Thread({
            val meter = BassMeter(sampleRate = 48_000f, channels = 1)
            var pendingLow: Float? = null
            var lastPtsTime: Double? = null
            var currentPtsTime: Double? = null
            runCatching {
                started.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        if (released.get() || process !== started || !beatCaptureEnabled || !BassMeterBus.isCaptureActive()) continue
                        if (beatResetPending.compareAndSet(true, false)) {
                            meter.reset()
                            pendingLow = null
                            lastPtsTime = null
                            currentPtsTime = null
                        }
                        when {
                            line.startsWith("frame:") -> {
                                val ptsIdx = line.indexOf("pts_time:")
                                if (ptsIdx >= 0) {
                                    currentPtsTime = line.substring(ptsIdx + 9).trim().toDoubleOrNull()
                                }
                            }
                            line.startsWith(ASTATS_LOW_PREFIX) -> {
                                pendingLow = parseAstatsRmsDbToLinear(line.substring(ASTATS_LOW_PREFIX.length))
                            }
                            line.startsWith(ASTATS_MID_PREFIX) -> {
                                val low = pendingLow ?: continue
                                pendingLow = null
                                if (mpvPaused || !desiredPlaying) continue
                                val mid = parseAstatsRmsDbToLinear(line.substring(ASTATS_MID_PREFIX.length))
                                val pts = currentPtsTime
                                val dt = if (pts != null && lastPtsTime != null) {
                                    val delta = pts - lastPtsTime!!
                                    if (delta in 0.004..0.08) delta.toFloat() else DEFAULT_MPV_BLOCK_DT
                                } else {
                                    DEFAULT_MPV_BLOCK_DT
                                }
                                lastPtsTime = pts
                                val target = meter.processBandRms(
                                    rmsLow = low,
                                    rmsMid = mid,
                                    dtSec = dt,
                                    publishToBus = false,
                                )
                                if (pts != null && pts.isFinite()) {
                                    beatTimeline.enqueue(pts, target)
                                    wakeBeatPacer()
                                } else {
                                    BassMeterBus.publishTargetEnergy(target)
                                }
                            }
                        }
                    }
                }
            }
        }, "yawave-mpv-out").apply {
            isDaemon = true
            start()
        }

        val deadline = System.currentTimeMillis() + 4_000L
        var sockChannel: SocketChannel? = null
        while (System.currentTimeMillis() < deadline && started.isAlive) {
            if (Files.exists(sock)) {
                val attempt = runCatching {
                    val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
                    ch.connect(UnixDomainSocketAddress.of(sock))
                    ch
                }.getOrNull()
                if (attempt != null) {
                    sockChannel = attempt
                    break
                }
            }
            Thread.sleep(30L)
        }

        if (sockChannel == null) {
            destroyProcess()
            return false
        }

        val sessionId = ipcSessionId.incrementAndGet()
        currentProcessSessionId = sessionId
        channel = sockChannel
        writer = BufferedWriter(OutputStreamWriter(Channels.newOutputStream(sockChannel), StandardCharsets.UTF_8))

        val reader = BufferedReader(InputStreamReader(Channels.newInputStream(sockChannel), StandardCharsets.UTF_8))
        readerThread = Thread({
            readIpcLoop(reader, sessionId)
        }, "yawave-mpv-ipc-$sessionId").apply {
            isDaemon = true
            start()
        }

        sendCommand("observe_property", 1, "time-pos")
        sendCommand("observe_property", 2, "duration")
        sendCommand("observe_property", 3, "pause")
        sendCommand("observe_property", 4, "eof-reached")
        sendCommand("observe_property", 5, "audio-codec-name")
        sendCommand("observe_property", 6, "paused-for-cache")
        sendCommand("observe_property", 7, "cache-buffering-state")
        sendCommand("observe_property", 8, "demuxer-cache-time")
        applyGainLocked()
        applyEqLocked()
        return true
    }

    private fun readIpcLoop(reader: BufferedReader, sessionId: Long) {
        try {
            while (!released.get()) {
                val line = reader.readLine() ?: break
                // Keep draining detached fade-out sockets until closed, without mutating player state.
                if (sessionId != ipcSessionId.get()) continue
                if (line.isBlank()) continue
                val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                if (sessionId != ipcSessionId.get()) continue
                handleEvent(obj, sessionId)
            }
        } catch (_: Exception) {
            // Socket closed on stop/release
        }
    }

    private fun handleEvent(obj: JsonObject, sessionId: Long) {
        if (sessionId != ipcSessionId.get()) return
        val event = obj["event"]?.jsonPrimitive?.content ?: return
        when (event) {
            "start-file" -> {
                if (_state.value.status == PlaybackStatus.Idle) return
                awaitingFileLoaded = true
                val preservedPos = pendingStartSec.coerceAtLeast(0f)
                _state.update {
                    it.copy(
                        status = PlaybackStatus.Loading,
                        positionSec = preservedPos,
                        error = null,
                        buffering = desiredPlaying,
                    )
                }
            }

            "file-loaded" -> {
                if (_state.value.status == PlaybackStatus.Idle) return
                awaitingFileLoaded = false
                if (!expectFlacForCurrent || flacVerified) {
                    signalIncomingReady()
                    val nextStatus = if (desiredPlaying && !mpvPaused) PlaybackStatus.Playing else if (desiredPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                    val startPos = if (pendingStartSec > 0f) pendingStartSec else _state.value.positionSec
                    if (nextStatus == PlaybackStatus.Playing && !pausedForCache) {
                        posSnapshot = PosSnapshot(startPos.toDouble(), System.nanoTime())
                    }
                    _state.update {
                        it.copy(
                            status = nextStatus,
                            positionSec = startPos,
                            error = null,
                            buffering = desiredPlaying && pausedForCache,
                        )
                    }
                }
            }

            "property-change" -> {
                val name = obj["name"]?.jsonPrimitive?.content ?: return
                val data = obj["data"]
                when (name) {
                    "paused-for-cache" -> {
                        pausedForCache = data?.jsonPrimitive?.booleanOrNull ?: return
                        if (pausedForCache) {
                            posSnapshot = PosSnapshot(_state.value.positionSec.toDouble(), 0L)
                        } else if (desiredPlaying && !mpvPaused && !awaitingFileLoaded) {
                            posSnapshot = PosSnapshot(_state.value.positionSec.toDouble(), System.nanoTime())
                        }
                        _state.update { cur ->
                            if (cur.status == PlaybackStatus.Idle || cur.status == PlaybackStatus.Ended || cur.status == PlaybackStatus.Error) cur
                            else cur.copy(buffering = desiredPlaying && (pausedForCache || awaitingFileLoaded))
                        }
                    }

                    "cache-buffering-state" -> {
                        data?.jsonPrimitive?.doubleOrNull ?: return
                        _state.update { cur ->
                            if (cur.status == PlaybackStatus.Idle || cur.status == PlaybackStatus.Ended || cur.status == PlaybackStatus.Error) cur
                            else cur.copy(buffering = desiredPlaying && (awaitingFileLoaded || pausedForCache))
                        }
                    }

                    "demuxer-cache-time" -> {
                        val seconds = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: return
                        if (seconds.isFinite() && seconds >= 0f) _state.update { it.copy(bufferedPositionSec = seconds) }
                    }

                    "audio-codec-name" -> {
                        if (_state.value.status == PlaybackStatus.Idle) return
                        val codec = data?.jsonPrimitive?.content?.trim().orEmpty()
                        if (codec.isEmpty() || codec == "null") return
                        if (expectFlacForCurrent && !flacVerified) {
                            if (codec.equals("flac", ignoreCase = true)) {
                                flacVerified = true
                                if (!awaitingFileLoaded) {
                                    signalIncomingReady()
                                }
                                val wantPlay = desiredPlaying
                                _state.update {
                                    it.copy(
                                        audioCodec = codec,
                                        status = if (wantPlay) PlaybackStatus.Playing else PlaybackStatus.Paused,
                                        error = null,
                                    )
                                }
                                if (wantPlay) {
                                    commandExecutor.execute {
                                        if (!released.get() && writer != null && sessionId == ipcSessionId.get()) {
                                            sendCommand("set_property", "pause", false)
                                        }
                                    }
                                }
                            } else {
                                awaitingFileLoaded = false
                                expectFlacForCurrent = false
                                signalIncomingReady()
                                commandExecutor.execute {
                                    if (!released.get() && writer != null && sessionId == ipcSessionId.get()) {
                                        sendCommand("stop")
                                    }
                                }
                                _state.value = AudioPlaybackState(
                                    status = PlaybackStatus.Error,
                                    audioCodec = codec,
                                    error = "Вместо FLAC получен кодек $codec",
                                    playbackInstanceId = loadSeq.get(),
                                )
                            }
                        } else {
                            _state.update { it.copy(audioCodec = codec) }
                        }
                    }

                    "time-pos" -> {
                        if (awaitingFileLoaded || _state.value.status == PlaybackStatus.Idle) return
                        syncBeatCaptureSetting()
                        if (System.currentTimeMillis() - lastSeekAtMs < 180L) return
                        val sec = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: return
                        if (sec >= 0f) {
                            pendingStartSec = 0f
                            posSnapshot = PosSnapshot(
                                positionSec = sec.toDouble(),
                                nanoTime = if (!mpvPaused && !pausedForCache && desiredPlaying) System.nanoTime() else 0L,
                            )
                            if (beatCaptureEnabled && BassMeterBus.isCaptureActive() && !mpvPaused && desiredPlaying) {
                                beatTimeline.updatePlaybackClock(sec.toDouble(), System.nanoTime())
                                wakeBeatPacer()
                            }
                            _state.update { cur ->
                                if (cur.status == PlaybackStatus.Idle) cur else cur.copy(positionSec = sec)
                            }
                        }
                    }

                    "duration" -> {
                        if (_state.value.status == PlaybackStatus.Idle) return
                        val dur = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: return
                        if (dur > 0f) {
                            _state.update { cur ->
                                if (cur.status == PlaybackStatus.Idle) cur else cur.copy(durationSec = dur)
                            }
                        }
                    }

                    "pause" -> {
                        val paused = data?.jsonPrimitive?.booleanOrNull ?: return
                        mpvPaused = paused
                        if (paused) {
                            beatTimeline.reset()
                            posSnapshot = PosSnapshot(_state.value.positionSec.toDouble(), 0L)
                        } else {
                            if (desiredPlaying && !awaitingFileLoaded && !pausedForCache) {
                                posSnapshot = PosSnapshot(_state.value.positionSec.toDouble(), System.nanoTime())
                            }
                            wakeBeatPacer()
                        }
                        if (awaitingFileLoaded) return
                        _state.update { cur ->
                            if (cur.status == PlaybackStatus.Ended || cur.status == PlaybackStatus.Idle || cur.status == PlaybackStatus.Error) {
                                cur
                            } else {
                                cur.copy(
                                    status = if (paused && !desiredPlaying) PlaybackStatus.Paused else PlaybackStatus.Playing,
                                    buffering = desiredPlaying && pausedForCache,
                                )
                            }
                        }
                    }

                    "eof-reached" -> {
                        val eof = data?.jsonPrimitive?.booleanOrNull ?: return
                        if (awaitingFileLoaded || _state.value.status == PlaybackStatus.Idle) return
                        if (eof) {
                            beatTimeline.reset()
                            BassMeterBus.reset()
                            posSnapshot = PosSnapshot(_state.value.positionSec.toDouble(), 0L)
                            _state.update { cur ->
                                if (cur.status == PlaybackStatus.Idle) {
                                    cur
                                } else {
                                    cur.copy(
                                        status = PlaybackStatus.Ended,
                                        buffering = false,
                                        positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                                    )
                                }
                            }
                        } else {
                            _state.update { cur ->
                                if (cur.status == PlaybackStatus.Ended) {
                                    cur.copy(status = if (mpvPaused) PlaybackStatus.Paused else PlaybackStatus.Playing)
                                } else {
                                    cur
                                }
                            }
                        }
                    }
                }
            }

            "end-file" -> {
                if (_state.value.status == PlaybackStatus.Idle) return
                val reason = obj["reason"]?.jsonPrimitive?.content ?: return
                when (reason) {
                    "error" -> {
                        awaitingFileLoaded = false
                        signalIncomingReady()
                        val fileError = obj["file_error"]?.jsonPrimitive?.content ?: "Ошибка воспроизведения"
                        _state.update { it.copy(status = PlaybackStatus.Error, error = fileError, buffering = false) }
                    }
                    "stop" -> {
                        signalIncomingReady()
                    }
                    "eof" -> {
                        if (awaitingFileLoaded) {
                            signalIncomingReady()
                        } else {
                            _state.update { cur ->
                                if (cur.status == PlaybackStatus.Idle) {
                                    cur
                                } else {
                                    cur.copy(
                                        status = PlaybackStatus.Ended,
                                        buffering = false,
                                        positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun sendCommand(vararg args: Any) {
        val w = writer ?: return
        val elements: List<JsonElement> = args.map { arg ->
            when (arg) {
                is String -> JsonPrimitive(arg)
                is Number -> JsonPrimitive(arg)
                is Boolean -> JsonPrimitive(arg)
                else -> JsonPrimitive(arg.toString())
            }
        }
        val payload = buildJsonObject {
            put("command", JsonArray(elements))
            put("request_id", JsonPrimitive(requestId.getAndIncrement()))
        }.toString()
        runCatching {
            w.write(payload)
            w.write("\n")
            w.flush()
        }.onFailure {
            destroyProcess()
        }
    }

    private fun destroyProcess() {
        ipcSessionId.incrementAndGet()
        currentProcessSessionId = 0L
        pitchCorrectionApplied = false
        runCatching { writer?.close() }
        writer = null
        runCatching { channel?.close() }
        channel = null
        runCatching { process?.destroy() }
        runCatching { process?.destroyForcibly() }
        process = null
        readerThread?.interrupt()
        readerThread = null
        socketPath?.let { p -> runCatching { Files.deleteIfExists(p) } }
        socketPath = null
    }

    companion object {
        private const val ASTATS_LOW_PREFIX = "lavfi.astats.1.RMS_level="
        private const val ASTATS_MID_PREFIX = "lavfi.astats.2.RMS_level="
        private const val DEFAULT_MPV_BLOCK_DT = 1024f / 48_000f
        // Pre-fire beat targets ahead of audible time-pos to compensate for BeatEnvelopeSmoother
        // attack rise (~35ms), display vsync sampling (~8ms), and GPU frame presentation (~16ms).
        internal const val VISUAL_SYNC_LEAD_SEC = 0.065
        private const val MPV_BEAT_TAP_FILTER =
            "asplit=3[out][l1][m1];" +
            "[l1]aformat=channel_layouts=mono,lowpass=f=160:p=1[lo];" +
            "[m1]aformat=channel_layouts=mono,lowpass=f=1800:p=1,highpass=f=160:p=1[mi];" +
            "[lo][mi]amerge=inputs=2,asetnsamples=n=1024:p=0," +
            "astats=metadata=1:reset=1:measure_perchannel=RMS_level:measure_overall=none," +
            "ametadata=print:direct=1:file=-,anullsink"

        internal fun parseAstatsRmsDbToLinear(raw: String): Float {
            val trimmed = raw.trim()
            if (trimmed.equals("-inf", ignoreCase = true) || trimmed.equals("nan", ignoreCase = true)) {
                return 0f
            }
            val db = trimmed.toDoubleOrNull() ?: return 0f
            if (!db.isFinite() || db <= -120.0) return 0f
            return Math.pow(10.0, db / 20.0).toFloat().coerceIn(0f, 4f)
        }
    }
}

/**
 * Fallback audio player backed by `ffmpeg` and `javax.sound.sampled.SourceDataLine`.
 */
internal class FfmpegAudioPlayer(private val executable: String) : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    /**
     * `FfmpegAudioPlayer` does not support pitch-preserved rate control or dual-deck sync
     * (`supportsSyncDualDeck` remains `false`), so `DriftController` and `RoomSyncEngine`
     * automatically fall back to single-deck `seekTo`/`load` behavior.
     */
    override val supportsPlaybackRateControl: Boolean = false

    override val recommendedFallbackHardSeekThresholdMs: Long = 350L

    private val generation = AtomicLong(0L)
    private val playbackInstance = AtomicLong(0L)
    private val exactPosMs = AtomicLong(0L)
    private val released = AtomicBoolean(false)
    private val pauseLock = ReentrantLock()
    private val pauseCondition = pauseLock.newCondition()

    @Volatile
    private var paused = false

    @Volatile
    private var playRequestedNano: Long = 0L

    @Volatile
    private var volume = 0.8f

    @Volatile
    private var eqSettings = AudioEqSettings()

    @Volatile
    private var muted = false

    @Volatile
    private var currentUrl = ""

    @Volatile
    private var currentUserAgent = ""

    @Volatile
    private var normalizeVolume: Boolean = false

    @Volatile
    private var activeNormGainDb: Float = 0f

    @Volatile
    private var djSettings: DjMixSettings = DjMixSettings()

    @Volatile
    private var djEnabled: Boolean = false

    private val deckLock = Any()
    private val lineLock = Any()

    @Volatile
    private var activeLineOwnerGen: Long = 0L

    @Volatile
    private var activeLineBaseFrame: Long = 0L

    @Volatile
    private var activeStreamGen: Long = 0L

    @Volatile
    private var activeStreamStartMs: Long = 0L

    @Volatile
    private var activeStreamSkippedFrames: Long = 0L

    @Volatile
    private var activeStreamWrittenFrames: Long = 0L

    @Volatile
    private var activePrimer: FfmpegStreamPrimer<ActiveFfmpegStream>? = null

    private class ActiveFfmpegStream(
        val process: Process,
        val stream: InputStream,
        val pcmReader: FfmpegPcmStreamReader = FfmpegPcmStreamReader(stream, bytesPerFrame = 4),
    )

    private class OutgoingFfmpegDeck(
        val process: Process,
        val stream: InputStream,
        val pcmReader: FfmpegPcmStreamReader,
        val dsp: DjDspProcessor = DjDspProcessor().apply { prepare(48_000.0, 2) },
        val normGainDb: Float = 0f,
    ) {
        private val closed = AtomicBoolean(false)

        fun closeAndDestroy() {
            if (!closed.compareAndSet(false, true)) return
            pcmReader.detached.set(true)
            runCatching { stream.close() }
            runCatching { process.destroy() }
            runCatching { process.destroyForcibly() }
        }
    }

    @Volatile
    private var activeStream: ActiveFfmpegStream? = null

    @Volatile
    private var outgoingDeck: OutgoingFfmpegDeck? = null

    @Volatile
    private var activeLine: SourceDataLine? = null

    @Volatile
    private var workerThread: Thread? = null

    override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
        this.djSettings = settings.sanitized()
        this.djEnabled = enabled
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = 0f,
            startPositionSec = 0f,
        )
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = 0f,
        )
    }

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        if (released.get()) return
        activeNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        currentUrl = url
        currentUserAgent = userAgent
        paused = !autoPlay
        val instanceId = playbackInstance.incrementAndGet()
        val cleanStartSec = if (startPositionSec.isFinite() && startPositionSec > 0.05f) startPositionSec else 0f
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        startStream(url, userAgent, startSec = cleanStartSec, autoPlay = autoPlay, instanceId = instanceId)
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        normalizationGainDb: Float,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
            seekToSec = 0f,
            outgoingBpm = null,
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = normalizationGainDb,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
            incomingBpm = null,
            incomingGainTrim = null,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
    ) {
        crossfadeTo(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            durationSec = durationSec,
            djMode = djMode,
            djSettings = djSettings,
            seekToSec = seekToSec,
            outgoingBpm = outgoingBpm,
            incomingBpm = incomingBpm,
            incomingGainTrim = incomingGainTrim,
            normalizationGainDb = 0f,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
        djSettings: DjMixSettings,
        seekToSec: Float,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        incomingGainTrim: Float?,
        normalizationGainDb: Float,
    ) {
        if (released.get()) return
        val prevNormGainDb = activeNormGainDb
        activeNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
        currentUrl = url
        currentUserAgent = userAgent
        val cleanDj = djSettings.sanitized()
        val fadeSec = durationSec.coerceIn(0.5f, 35f)
        val cleanStartSec = if (seekToSec.isFinite() && seekToSec > 0.05f) seekToSec else 0f
        val isV2 = djMode && cleanDj.engineVersion == DjEngineVersion.V2
        if (isV2) {
            DjTelemetryBus.snapshotOutgoingTelemetry()
        }
        val quantizedSwap = if (isV2) {
            DjMixEvaluator.resolveQuantizedSwapPoint(
                settings = cleanDj,
                beatPhase01 = DjTelemetryBus.beatPhase01,
                beatConfidence = DjTelemetryBus.bpmConfidence,
            )
        } else {
            null
        }
        val outgoingRms = if (isV2) DjTelemetryBus.lastOutgoingRms else null
        val outBpm = if (isV2) {
            outgoingBpm?.takeIf { it.isFinite() && it > 20f } ?: DjTelemetryBus.lastOutgoingBpm
        } else {
            null
        }
        val preIncomingBpm = if (isV2) incomingBpm?.takeIf { it.isFinite() && it > 20f } else null
        val preIncomingGainTrim = if (isV2 && !normalizeVolume) {
            incomingGainTrim?.takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f)
        } else {
            null
        }
        val initIncomingGainTrim = preIncomingGainTrim ?: 1f
        if (isV2) {
            DjTelemetryBus.resetTrack()
        }

        val gen = generation.incrementAndGet()
        val instanceId = playbackInstance.incrementAndGet()
        val prevWorker = workerThread
        val detachedDeck = synchronized(deckLock) {
            closeOutgoingDeckLocked()
            val prev = activeStream
            if (prev != null && prev.process.isAlive && !paused) {
                prev.pcmReader.detached.set(true)
                activeStream = null
                OutgoingFfmpegDeck(prev.process, prev.stream, prev.pcmReader, normGainDb = prevNormGainDb).also { outgoingDeck = it }
            } else {
                null
            }
        }
        val reusedLine = synchronized(lineLock) {
            if (detachedDeck != null) {
                activeLine?.takeIf { it.isOpen }?.also {
                    activeLineOwnerGen = gen
                }
            } else {
                null
            }
        }
        teardownActive(keepOutgoingDeck = detachedDeck != null, keepLine = reusedLine != null)
        paused = false
        playRequestedNano = 0L
        if (isV2) {
            DjTelemetryBus.onTransitionState(active = true, progress = 0f, style = cleanDj.transitionStyle)
        } else {
            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        }
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cleanStartSec,
            buffering = true,
            playbackInstanceId = instanceId,
        )

        val thread = Thread({
            runStream(
                gen = gen,
                instanceId = instanceId,
                url = url,
                userAgent = userAgent,
                startSec = cleanStartSec,
                fadeInSec = fadeSec,
                djMode = djMode,
                activeDjSettings = cleanDj,
                quantizedSwapPoint = quantizedSwap,
                incomingGainTrim = initIncomingGainTrim,
                incomingTrimPreLatched = preIncomingGainTrim != null,
                outgoingRms = outgoingRms,
                outgoingBpm = outBpm,
                incomingBpm = preIncomingBpm,
                initialOutgoingDeck = detachedDeck,
                reusedLine = reusedLine,
                previousWorker = if (reusedLine != null) prevWorker else null,
            )
        }, "yawave-ffmpeg-$gen").apply {
            isDaemon = true
        }
        workerThread = thread
        thread.start()
    }

    override fun play() {
        if (released.get()) return
        if (_state.value.status == PlaybackStatus.Ended && currentUrl.isNotEmpty()) {
            startStream(currentUrl, currentUserAgent, startSec = 0f, autoPlay = true)
            return
        }
        pauseLock.withLock {
            if (paused && _state.value.status == PlaybackStatus.Loading && playRequestedNano == 0L) {
                playRequestedNano = System.nanoTime()
            }
            paused = false
            activeLine?.start()
            pauseCondition.signalAll()
        }
        _state.update { if (it.status == PlaybackStatus.Paused) it.copy(status = PlaybackStatus.Playing) else it }
    }

    override fun pause() {
        if (released.get()) return
        pauseLock.withLock {
            paused = true
            playRequestedNano = 0L
            captureRenderedPositionMs()?.let { exactPosMs.set(it) }
            activeLine?.stop()
        }
        BassMeterBus.reset()
        _state.update {
            if (it.status == PlaybackStatus.Playing || it.status == PlaybackStatus.Loading) {
                it.copy(status = PlaybackStatus.Paused, buffering = false)
            } else it
        }
    }

    override fun stop() {
        generation.incrementAndGet()
        playRequestedNano = 0L
        exactPosMs.set(0L)
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        teardownActive()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = playbackInstance.get())
    }

    override fun seekTo(positionSec: Float) {
        if (released.get() || currentUrl.isEmpty()) return
        val target = positionSec.coerceAtLeast(0f)
        val shouldPlay = !paused
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        startStream(
            url = currentUrl,
            userAgent = currentUserAgent,
            startSec = target,
            autoPlay = shouldPlay,
            catchUpStartupDelay = shouldPlay,
        )
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        this.normalizeVolume = enabled
    }

    override fun setTrackNormalizationGainDb(gainDb: Float) {
        this.activeNormGainDb = if (gainDb.isFinite()) gainDb else 0f
    }

    override fun setEqualizer(settings: AudioEqSettings) {
        this.eqSettings = settings.normalized()
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
    }

    private fun captureRenderedPositionMs(): Long? {
        val curGen = generation.get()
        if (activeStreamGen != curGen) return null
        val lineRef = synchronized(lineLock) {
            if (activeLineOwnerGen == curGen) activeLine else null
        } ?: return null
        if (!lineRef.isOpen) return null
        val played = (lineRef.longFramePosition - activeLineBaseFrame).coerceIn(0L, activeStreamWrittenFrames)
        val totalFrames = activeStreamSkippedFrames + played
        return (activeStreamStartMs + (totalFrames * 1000.0 / 48_000.0).toLong()).coerceAtLeast(0L)
    }

    override fun exactPositionMs(): Long {
        val status = _state.value.status
        return when (status) {
            PlaybackStatus.Playing -> captureRenderedPositionMs() ?: exactPosMs.get()
            PlaybackStatus.Paused -> exactPosMs.get()
            else -> (state.value.positionSec * 1000f).toLong()
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        generation.incrementAndGet()
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        teardownActive()
    }

    private fun startStream(
        url: String,
        userAgent: String,
        startSec: Float,
        autoPlay: Boolean,
        catchUpStartupDelay: Boolean = false,
        instanceId: Long = playbackInstance.get(),
    ) {
        val gen = generation.incrementAndGet()
        val streamStartNano = System.nanoTime()
        teardownActive()
        paused = !autoPlay
        playRequestedNano = 0L
        exactPosMs.set((startSec * 1000f).toLong().coerceAtLeast(0L))
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = startSec,
            buffering = autoPlay,
            playbackInstanceId = instanceId,
        )

        val thread = Thread({
            runStream(
                gen = gen,
                instanceId = instanceId,
                url = url,
                userAgent = userAgent,
                startSec = startSec,
                catchUpStartupDelay = catchUpStartupDelay,
                streamStartNano = streamStartNano,
            )
        }, "yawave-ffmpeg-$gen").apply {
            isDaemon = true
        }
        workerThread = thread
        thread.start()
    }

    private fun runStream(
        gen: Long,
        instanceId: Long,
        url: String,
        userAgent: String,
        startSec: Float,
        fadeInSec: Float = 0f,
        djMode: Boolean = false,
        activeDjSettings: DjMixSettings = DjMixSettings(),
        quantizedSwapPoint: Float? = null,
        incomingGainTrim: Float = 1f,
        incomingTrimPreLatched: Boolean = false,
        outgoingRms: Float? = null,
        outgoingBpm: Float? = null,
        incomingBpm: Float? = null,
        initialOutgoingDeck: OutgoingFfmpegDeck? = null,
        reusedLine: SourceDataLine? = null,
        previousWorker: Thread? = null,
        catchUpStartupDelay: Boolean = false,
        streamStartNano: Long = System.nanoTime(),
    ) {
        val sampleRate = 48_000f
        val channels = 2
        val bytesPerFrame = channels * 2
        val format = AudioFormat(sampleRate, 16, channels, true, false)

        var streamHandle: ActiveFfmpegStream? = null
        var primer: FfmpegStreamPrimer<ActiveFfmpegStream>? = null
        var line: SourceDataLine? = null
        var activeOutgoing = initialOutgoingDeck
        val fadeInFrames = (fadeInSec * sampleRate).toLong().coerceAtLeast(0L)
        try {
            if (previousWorker != null && previousWorker !== Thread.currentThread()) {
                runCatching { previousWorker.join(150L) }
            }
            if (generation.get() != gen || released.get()) return

            val canReuseLine = reusedLine != null &&
                (previousWorker == null || !previousWorker.isAlive) &&
                reusedLine.isOpen &&
                reusedLine.format.matches(format)
            if (canReuseLine) {
                line = reusedLine
                synchronized(lineLock) {
                    if (generation.get() != gen || released.get()) return
                    activeLine = line
                    activeLineOwnerGen = gen
                }
                if (!paused && !line.isRunning) {
                    line.start()
                }
            } else {
                if (reusedLine != null) {
                    val closeOld = synchronized(lineLock) {
                        if (activeLine === reusedLine && activeLineOwnerGen == gen) {
                            activeLine = null
                            activeLineOwnerGen = 0L
                            true
                        } else {
                            false
                        }
                    }
                    if (closeOld) {
                        runCatching { reusedLine.stop() }
                        runCatching { reusedLine.flush() }
                        runCatching { reusedLine.close() }
                    }
                }
                val info = DataLine.Info(SourceDataLine::class.java, format)
                val opened = (AudioSystem.getLine(info) as SourceDataLine).apply {
                    open(format, 65_536)
                    if (!paused) start()
                }
                line = opened
                synchronized(lineLock) {
                    if (generation.get() != gen || released.get()) return
                    activeLine = opened
                    activeLineOwnerGen = gen
                }
                labelWindowsAudioSession()
            }

            var lineBaseFrame = line.longFramePosition
            val prePrimeBaseFrame = lineBaseFrame
            var totalPrimingFramesWritten = 0L
            activeLineBaseFrame = lineBaseFrame
            activeStreamStartMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
            activeStreamSkippedFrames = 0L
            activeStreamWrittenFrames = 0L
            activeStreamGen = gen

            val buffer = ByteArray(4096)
            val eqProcessor = AudioEqProcessor(sampleRate = sampleRate, channels = channels)
            val bassMeter = BassMeter(sampleRate = sampleRate, channels = channels)
            val isV2 = djMode && activeDjSettings.engineVersion == DjEngineVersion.V2
            val incomingDsp = if (djMode && fadeInFrames > 0L) {
                DjDspProcessor().apply { prepare(sampleRate.toDouble(), channels) }
            } else {
                null
            }
            val maxChunkFrames = buffer.size / bytesPerFrame
            val outBuffer = if (activeOutgoing != null && fadeInFrames > 0L) ByteArray(buffer.size) else null
            val outFloats = if (fadeInFrames > 0L) FloatArray(maxChunkFrames * channels) else null
            val inFloats = if (fadeInFrames > 0L) FloatArray(maxChunkFrames * channels) else null
            var outgoingEof = activeOutgoing == null
            var transitionFinished = fadeInFrames <= 0L
            var totalFramesWritten = 0L
            var totalBytesWritten = 0L
            var skippedFrames = 0L
            var started = false
            var lastPosEmit = 0L
            var lastTelemetryEmitMs = 0L
            val preIncomingBpm = incomingBpm?.takeIf { it.isFinite() && it > 20f }
            var currentIncomingGainTrim = incomingGainTrim
            var incomingTrimLatched = incomingTrimPreLatched
            var pendingFirstChunk: ByteArray? = null
            var pendingFirstChunkLen = 0
            var primedEof = false

            val cmd = ffmpegAudioCommand(executable, url, userAgent, startSec)
            val outgoingForPriming = activeOutgoing
            if (outgoingForPriming != null && fadeInFrames > 0L) {
                val p = FfmpegStreamPrimer(
                    chunkSize = buffer.size,
                    threadName = "yawave-ffmpeg-prime-$gen",
                    isCancelled = { generation.get() != gen || released.get() },
                    openStream = {
                        val proc = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                        val handle = ActiveFfmpegStream(proc, proc.inputStream)
                        handle to handle.pcmReader
                    },
                    closeStream = { handle ->
                        runCatching { handle.stream.close() }
                        runCatching { handle.process.destroyForcibly() }
                    },
                )
                val shouldStartPrimer = synchronized(deckLock) {
                    if (generation.get() != gen || released.get()) {
                        false
                    } else {
                        primer = p
                        activePrimer = p
                        true
                    }
                }
                if (!shouldStartPrimer) return
                p.start()

                val primeDeadlineMs = System.currentTimeMillis() + 12_000L
                while (generation.get() == gen && !released.get() && !p.isReady && !outgoingEof) {
                    pauseLock.withLock {
                        while (paused && generation.get() == gen && !released.get()) {
                            pauseCondition.await(200L, TimeUnit.MILLISECONDS)
                        }
                    }
                    if (generation.get() != gen || released.get() || p.isReady) break
                    if (System.currentTimeMillis() >= primeDeadlineMs) break

                    if (!outgoingForPriming.pcmReader.readOutgoingExactOrPad(buffer, buffer.size)) {
                        outgoingEof = true
                    }
                    val curEq = eqSettings
                    eqProcessor.update(curEq)
                    val outNorm = if (normalizeVolume) dbToLinearGain(outgoingForPriming.normGainDb) else 1f
                    val gain = if (muted) 0f else volumeToGain(volume) * outNorm
                    if (BassMeterBus.isCaptureActive()) {
                        bassMeter.processPcm16Le(buffer, buffer.size)
                    }
                    if (curEq.enabled || abs(gain - 1f) > 0.001f) {
                        processPcm16Le(
                            buf = buffer,
                            length = buffer.size,
                            eq = eqProcessor,
                            eqEnabled = curEq.enabled,
                            gain = gain,
                        )
                    }
                    line.write(buffer, 0, buffer.size)
                    totalPrimingFramesWritten += buffer.size / bytesPerFrame
                }

                while (generation.get() == gen && !released.get() && !p.isReady) {
                    val remaining = primeDeadlineMs - System.currentTimeMillis()
                    if (remaining <= 0L) break
                    p.await(minOf(100L, remaining))
                }
                if (generation.get() != gen || released.get()) return
                if (totalPrimingFramesWritten > 0L) {
                    lineBaseFrame = prePrimeBaseFrame + totalPrimingFramesWritten
                    activeLineBaseFrame = lineBaseFrame
                }

                val primed = p.consumeResult()
                    ?: throw IllegalStateException("Превышено время ожидания запуска аудиопотока")
                if (activePrimer === p) activePrimer = null
                when (primed) {
                    is FfmpegStreamPrimer.Result.Ready -> {
                        streamHandle = primed.handle
                        synchronized(deckLock) {
                            if (generation.get() != gen || released.get()) return
                            activeStream = primed.handle
                        }
                        pendingFirstChunk = primed.firstChunk
                        pendingFirstChunkLen = primed.firstChunkBytes
                    }
                    is FfmpegStreamPrimer.Result.Eof -> {
                        streamHandle = primed.handle
                        synchronized(deckLock) {
                            if (generation.get() != gen || released.get()) return
                            activeStream = primed.handle
                        }
                        primedEof = true
                    }
                    is FfmpegStreamPrimer.Result.Failed -> {
                        throw (primed.error as? Exception ?: RuntimeException(primed.error))
                    }
                    FfmpegStreamPrimer.Result.Cancelled -> return
                }
            } else {
                val proc = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                val input = proc.inputStream
                val handle = ActiveFfmpegStream(proc, input)
                streamHandle = handle
                synchronized(deckLock) {
                    if (generation.get() != gen || released.get()) {
                        runCatching { input.close() }
                        runCatching { proc.destroyForcibly() }
                        return
                    }
                    activeStream = handle
                }
            }

            val pcmReader = streamHandle.pcmReader
            while (!primedEof && generation.get() == gen && !released.get()) {
                if (started) {
                    pauseLock.withLock {
                        while (paused && generation.get() == gen && !released.get()) {
                            pauseCondition.await(200L, TimeUnit.MILLISECONDS)
                        }
                    }
                    if (generation.get() != gen || released.get()) break
                }

                var aligned = if (pendingFirstChunk != null) {
                    val len = pendingFirstChunkLen
                    System.arraycopy(pendingFirstChunk, 0, buffer, 0, len)
                    pendingFirstChunk = null
                    pendingFirstChunkLen = 0
                    len
                } else {
                    pcmReader.readActiveAligned(buffer) {
                        generation.get() != gen || released.get()
                    }
                }
                if (aligned < 0) break
                if (generation.get() != gen || released.get()) break

                if (!started) {
                    if (aligned == 0) continue
                    val startupOriginNano = when {
                        catchUpStartupDelay -> streamStartNano
                        playRequestedNano > 0L -> playRequestedNano
                        else -> 0L
                    }
                    playRequestedNano = 0L
                    if (startupOriginNano > 0L && !paused) {
                        val startupElapsedMs = ((System.nanoTime() - startupOriginNano) / 1_000_000L).coerceIn(0L, 5_000L)
                        if (startupElapsedMs >= 40L) {
                            var remainingSkipFrames = (startupElapsedMs * sampleRate / 1000.0).toLong()
                            val skipDeadlineNano = System.nanoTime() + 400_000_000L
                            var eofDuringSkip = false
                            while (remainingSkipFrames > 0L &&
                                generation.get() == gen &&
                                !released.get() &&
                                System.nanoTime() < skipDeadlineNano
                            ) {
                                val availableFrames = aligned / bytesPerFrame
                                if (availableFrames <= remainingSkipFrames) {
                                    remainingSkipFrames -= availableFrames
                                    skippedFrames += availableFrames
                                    val nextAligned = pcmReader.readActiveAligned(buffer) {
                                        generation.get() != gen || released.get()
                                    }
                                    if (nextAligned < 0) {
                                        eofDuringSkip = true
                                        break
                                    }
                                    aligned = nextAligned
                                } else {
                                    val dropBytes = (remainingSkipFrames * bytesPerFrame).toInt()
                                    val remainBytes = aligned - dropBytes
                                    System.arraycopy(buffer, dropBytes, buffer, 0, remainBytes)
                                    skippedFrames += remainingSkipFrames
                                    remainingSkipFrames = 0L
                                    aligned = remainBytes
                                }
                            }
                            if (eofDuringSkip || generation.get() != gen || released.get()) break
                            activeStreamSkippedFrames = skippedFrames
                            exactPosMs.set(activeStreamStartMs + ((skippedFrames * 1000.0) / sampleRate).toLong())
                        }
                    }
                    started = true
                    pauseLock.withLock {
                        _state.update {
                            if (generation.get() != gen || it.playbackInstanceId != instanceId) it else it.copy(
                                status = if (paused) PlaybackStatus.Paused else PlaybackStatus.Playing,
                                buffering = false,
                            )
                        }
                        while (paused && generation.get() == gen && !released.get()) {
                            pauseCondition.await(200L, TimeUnit.MILLISECONDS)
                        }
                        if (!paused && generation.get() == gen && !released.get() && !line.isRunning) {
                            line.start()
                        }
                    }
                    if (generation.get() != gen || released.get()) break
                }

                if (aligned > 0) {
                    val chunkFrames = aligned / bytesPerFrame
                    val curEq = eqSettings
                    eqProcessor.update(curEq)
                    val baseGain = if (muted) 0f else volumeToGain(volume)
                    val inNorm = if (normalizeVolume) dbToLinearGain(activeNormGainDb) else 1f
                    val gain = baseGain * inNorm

                    if (fadeInFrames > 0L && totalFramesWritten < fadeInFrames) {
                        val mixFrames = minOf(chunkFrames.toLong(), fadeInFrames - totalFramesWritten).toInt()
                        val mixBytes = mixFrames * bytesPerFrame
                        val deck = activeOutgoing
                        if (deck != null && !outgoingEof && outBuffer != null) {
                            if (!deck.pcmReader.readOutgoingExactOrPad(outBuffer, mixBytes)) {
                                outgoingEof = true
                            }
                        } else {
                            outBuffer?.fill(0, 0, mixBytes)
                        }

                        val inF = inFloats!!
                        val outF = outFloats!!
                        pcm16LeToFloat(buffer, inF, mixBytes)
                        if (deck != null && outBuffer != null) {
                            pcm16LeToFloat(outBuffer, outF, mixBytes)
                        } else {
                            outF.fill(0f, 0, mixFrames * channels)
                        }

                        val p = (totalFramesWritten.toFloat() / fadeInFrames.toFloat()).coerceIn(0f, 1f)
                        if (djMode) {
                            if (isV2 && !incomingTrimLatched && activeDjSettings.autoGainMatch && !normalizeVolume &&
                                outgoingRms != null && outgoingRms > 1e-4f && p >= 0.15f
                            ) {
                                val inRms = DjTelemetryBus.recentRms
                                if (inRms > 0.005f) {
                                    currentIncomingGainTrim = DjMixEvaluator.computeAutoGainTrim(outgoingRms, inRms)
                                    incomingTrimLatched = true
                                }
                            }
                            val liveIncomingBpm = if (isV2) {
                                DjTelemetryBus.detectedBpm.takeIf {
                                    it.isFinite() && it > 20f && DjTelemetryBus.bpmConfidence >= 0.35f
                                }
                            } else {
                                null
                            }
                            val pair = DjMixEvaluator.evaluate(
                                settings = activeDjSettings,
                                progress = p,
                                outgoingBpm = outgoingBpm,
                                incomingBpm = preIncomingBpm ?: liveIncomingBpm,
                                quantizedSwapPoint = quantizedSwapPoint,
                                incomingGainTrim = currentIncomingGainTrim,
                            )
                            if (deck != null) {
                                deck.dsp.setFrame(pair.outgoing.copy(limiterMode = DjLimiterMode.Off))
                                deck.dsp.processInterleaved(outF, mixFrames, channels)
                            }
                            incomingDsp?.setFrame(pair.incoming.copy(limiterMode = DjLimiterMode.Off))
                            incomingDsp?.processInterleaved(inF, mixFrames, channels)

                            val limMode = pair.incoming.limiterMode
                            val limCeil = pair.incoming.limiterCeilingLinear
                            val outNorm = if (normalizeVolume && deck != null) dbToLinearGain(deck.normGainDb) else 1f
                            val meterActive = BassMeterBus.isCaptureActive()
                            for (f in 0 until mixFrames) {
                                val sIdx0 = f * 2
                                val sIdx1 = sIdx0 + 1
                                var l = inF[sIdx0] * inNorm + (if (deck != null) outF[sIdx0] * outNorm else 0f)
                                var r = inF[sIdx1] * inNorm + (if (deck != null) outF[sIdx1] * outNorm else 0f)
                                if (isV2 && limMode != DjLimiterMode.Off) {
                                    l = DjDspProcessor.applyLimiter(l, limMode, limCeil)
                                    r = DjDspProcessor.applyLimiter(r, limMode, limCeil)
                                } else {
                                    l = AudioEq.softLimit(l)
                                    r = AudioEq.softLimit(r)
                                }
                                if (meterActive) {
                                    bassMeter.processMonoSample(0.5f * (l + r))
                                }
                                if (curEq.enabled) {
                                    l = eqProcessor.processSample(l, 0)
                                    r = eqProcessor.processSample(r, 1)
                                }
                                writeS16LeSample(buffer, sIdx0 * 2, l * baseGain)
                                writeS16LeSample(buffer, sIdx1 * 2, r * baseGain)
                            }
                        } else {
                            val outNorm = if (normalizeVolume && deck != null) dbToLinearGain(deck.normGainDb) else 1f
                            val needSoftLimit = inNorm > 1f || outNorm > 1f
                            val meterActive = BassMeterBus.isCaptureActive()
                            for (f in 0 until mixFrames) {
                                val fp = ((totalFramesWritten + f).toFloat() / fadeInFrames.toFloat()).coerceIn(0f, 1f)
                                val outScale = 1f - fp
                                val inScale = fp
                                val sIdx0 = f * 2
                                val sIdx1 = sIdx0 + 1
                                var l = inF[sIdx0] * inScale * inNorm + (if (deck != null) outF[sIdx0] * outScale * outNorm else 0f)
                                var r = inF[sIdx1] * inScale * inNorm + (if (deck != null) outF[sIdx1] * outScale * outNorm else 0f)
                                if (meterActive) {
                                    bassMeter.processMonoSample(0.5f * (l + r))
                                }
                                if (curEq.enabled) {
                                    l = eqProcessor.processSample(l, 0)
                                    r = eqProcessor.processSample(r, 1)
                                }
                                l *= baseGain
                                r *= baseGain
                                if (needSoftLimit) {
                                    l = AudioEq.softLimit(l)
                                    r = AudioEq.softLimit(r)
                                }
                                writeS16LeSample(buffer, sIdx0 * 2, l)
                                writeS16LeSample(buffer, sIdx1 * 2, r)
                            }
                        }

                        if (isV2) {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastTelemetryEmitMs >= 45L) {
                                lastTelemetryEmitMs = nowMs
                                DjTelemetryBus.onTransitionState(
                                    active = true,
                                    progress = p,
                                    style = activeDjSettings.transitionStyle,
                                )
                            }
                        }

                        if (mixBytes < aligned) {
                            processTailPcm16Le(
                                buf = buffer,
                                startOffset = mixBytes,
                                endOffset = aligned,
                                bassMeter = if (BassMeterBus.isCaptureActive()) bassMeter else null,
                                eq = eqProcessor,
                                eqEnabled = curEq.enabled,
                                gain = gain,
                            )
                        }

                        if (totalFramesWritten + chunkFrames >= fadeInFrames && !transitionFinished) {
                            transitionFinished = true
                            activeOutgoing?.let { deckToClose ->
                                synchronized(deckLock) {
                                    if (outgoingDeck === deckToClose) outgoingDeck = null
                                }
                                Thread({
                                    deckToClose.closeAndDestroy()
                                }, "yawave-ffmpeg-close-$gen").apply {
                                    isDaemon = true
                                    start()
                                }
                            }
                            activeOutgoing = null
                            if (generation.get() == gen) {
                                DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
                            }
                        }
                    } else {
                        if (BassMeterBus.isCaptureActive()) {
                            bassMeter.processPcm16Le(buffer, aligned)
                        }
                        if (curEq.enabled || abs(gain - 1f) > 0.001f) {
                            processPcm16Le(
                                buf = buffer,
                                length = aligned,
                                eq = eqProcessor,
                                eqEnabled = curEq.enabled,
                                gain = gain,
                            )
                        }
                    }

                    line.write(buffer, 0, aligned)
                    totalBytesWritten += aligned
                    totalFramesWritten += chunkFrames
                    if (generation.get() == gen) {
                        activeStreamWrittenFrames = totalFramesWritten
                        val playedFrames = (line.longFramePosition - lineBaseFrame).coerceIn(0L, totalFramesWritten)
                        exactPosMs.set((startSec * 1000.0 + ((skippedFrames + playedFrames) * 1000.0) / sampleRate).toLong())
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastPosEmit >= 200L) {
                    lastPosEmit = now
                    val playedFrames = (line.longFramePosition - lineBaseFrame).coerceIn(0L, totalFramesWritten)
                    val pos = startSec + ((skippedFrames + playedFrames).toFloat() / sampleRate)
                    _state.update {
                        if (generation.get() != gen || it.playbackInstanceId != instanceId) it else it.copy(
                            positionSec = pos,
                            bufferedPositionSec = pos,
                        )
                    }
                }
            }

            if (generation.get() == gen && !released.get()) {
                if (totalBytesWritten > 0L) {
                    line.drain()
                }
                BassMeterBus.reset()
                val exitCode = runCatching { streamHandle.process.waitFor() }.getOrDefault(0)
                if (totalBytesWritten == 0L && exitCode != 0) {
                    _state.update {
                        if (generation.get() != gen || it.playbackInstanceId != instanceId) it else it.copy(
                            status = PlaybackStatus.Error,
                            error = "Ошибка декодирования аудио",
                            buffering = false,
                        )
                    }
                } else {
                    val endPos = startSec + ((skippedFrames + totalFramesWritten).toFloat() / sampleRate)
                    _state.update {
                        if (generation.get() != gen || it.playbackInstanceId != instanceId) it else it.copy(
                            status = PlaybackStatus.Ended,
                            positionSec = endPos,
                            buffering = false,
                        )
                    }
                }
            }
        } catch (e: Exception) {
            if (generation.get() == gen && !released.get()) {
                _state.update {
                    if (generation.get() != gen || it.playbackInstanceId != instanceId) it else it.copy(
                        status = PlaybackStatus.Error,
                        error = e.message ?: "Ошибка аудиоплеера",
                        buffering = false,
                    )
                }
            }
        } finally {
            primer?.cancel()
            synchronized(deckLock) {
                if (activePrimer === primer) activePrimer = null
            }
            activeOutgoing?.let { deckToClose ->
                synchronized(deckLock) {
                    if (outgoingDeck === deckToClose) outgoingDeck = null
                }
                deckToClose.closeAndDestroy()
            }
            if (fadeInFrames > 0L && generation.get() == gen) {
                DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
            }
            val shouldCloseLine = synchronized(lineLock) {
                val owned = activeLineOwnerGen == gen
                if (owned) {
                    if (activeLine === line) activeLine = null
                    activeLineOwnerGen = 0L
                }
                owned || (line != null && activeLine !== line)
            }
            if (shouldCloseLine) {
                runCatching { line?.stop() }
                runCatching { line?.close() }
            }
            if (streamHandle != null && !streamHandle.pcmReader.detached.get()) {
                runCatching { streamHandle.stream.close() }
                runCatching { streamHandle.process.destroyForcibly() }
            }
            synchronized(deckLock) {
                if (activeStream === streamHandle) activeStream = null
            }
        }
    }

    private fun pcm16LeToFloat(src: ByteArray, dst: FloatArray, byteLength: Int) {
        var i = 0
        var sIdx = 0
        while (i + 1 < byteLength) {
            val lo = src[i].toInt() and 0xFF
            val hi = src[i + 1].toInt()
            dst[sIdx++] = ((hi shl 8) or lo) / 32768f
            i += 2
        }
    }

    private fun writeS16LeSample(dst: ByteArray, byteOffset: Int, sample: Float) {
        val clean = if (sample.isFinite()) sample else 0f
        val scaled = (clean * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        dst[byteOffset] = (scaled and 0xFF).toByte()
        dst[byteOffset + 1] = ((scaled shr 8) and 0xFF).toByte()
    }

    private fun processTailPcm16Le(
        buf: ByteArray,
        startOffset: Int,
        endOffset: Int,
        bassMeter: BassMeter?,
        eq: AudioEqProcessor,
        eqEnabled: Boolean,
        gain: Float,
    ) {
        var i = startOffset
        val softClip = gain > 1f
        while (i + 3 < endOffset) {
            var l = (((buf[i + 1].toInt()) shl 8) or (buf[i].toInt() and 0xFF)) / 32768f
            var r = (((buf[i + 3].toInt()) shl 8) or (buf[i + 2].toInt() and 0xFF)) / 32768f
            bassMeter?.processMonoSample(0.5f * (l + r))
            if (eqEnabled) {
                l = eq.processSample(l, 0)
                r = eq.processSample(r, 1)
            }
            l *= gain
            r *= gain
            if (softClip) {
                l = AudioEq.softLimit(l)
                r = AudioEq.softLimit(r)
            }
            writeS16LeSample(buf, i, l)
            writeS16LeSample(buf, i + 2, r)
            i += 4
        }
    }

    private fun processPcm16Le(
        buf: ByteArray,
        length: Int,
        eq: AudioEqProcessor,
        eqEnabled: Boolean,
        gain: Float,
    ) {
        var i = 0
        var ch = 0
        val softClip = gain > 1f
        while (i + 1 < length) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            var sample = ((hi shl 8) or lo) / 32768f
            if (eqEnabled) {
                sample = eq.processSample(sample, ch)
            }
            sample *= gain
            if (softClip) {
                sample = AudioEq.softLimit(sample)
            }
            val scaled = (sample * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buf[i] = (scaled and 0xFF).toByte()
            buf[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            ch = (ch + 1) and 1
            i += 2
        }
    }

    private fun closeOutgoingDeckLocked() {
        val deck = outgoingDeck ?: return
        outgoingDeck = null
        deck.closeAndDestroy()
    }

    private fun teardownActive(keepOutgoingDeck: Boolean = false, keepLine: Boolean = false) {
        if (!keepOutgoingDeck) {
            BassMeterBus.reset()
            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
            synchronized(deckLock) {
                closeOutgoingDeckLocked()
            }
        }
        val primerToCancel = synchronized(deckLock) {
            val cur = activePrimer
            activePrimer = null
            cur
        }
        primerToCancel?.cancel()
        pauseLock.withLock {
            pauseCondition.signalAll()
        }
        if (!keepLine) {
            val lineToClose = synchronized(lineLock) {
                val cur = activeLine
                activeLine = null
                activeLineOwnerGen = 0L
                cur
            }
            runCatching { lineToClose?.stop() }
            runCatching { lineToClose?.flush() }
            runCatching { lineToClose?.close() }
        }
        val streamHandle = synchronized(deckLock) {
            val cur = activeStream
            activeStream = null
            cur
        }
        if (streamHandle != null && !streamHandle.pcmReader.detached.get()) {
            runCatching { streamHandle.stream.close() }
            runCatching { streamHandle.process.destroyForcibly() }
        }
        if (!keepLine) {
            workerThread?.interrupt()
        }
        workerThread = null
    }
}

private class UnavailableAudioPlayer(private val windows: Boolean) : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
    private var playbackInstanceId = 0L

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Error,
            error = if (windows) {
                "FFmpeg не найден. Переустановите YaWave или добавьте FFmpeg в PATH."
            } else {
                "Не найден системный аудиодвижок mpv или ffmpeg"
            },
            playbackInstanceId = ++playbackInstanceId,
        )
    }

    override fun play() = Unit
    override fun pause() = Unit
    override fun stop() {
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = playbackInstanceId)
    }
    override fun seekTo(positionSec: Float) = Unit
    override fun setVolume(volume: Float) = Unit
    override fun setMuted(muted: Boolean) = Unit
    override fun release() = Unit
}

/**
 * Aligns burst-decoded `mpv` lavfi beat samples (`pts_time`) with actual audible speaker playback
 * (`time-pos`) so beats neither fire 200-400 ms early nor get overwritten within 1 ms bursts.
 */
internal class MpvBeatTimeline(
    private val maxEntries: Int = 300,
    private val leadSec: Double = 0.0,
) {
    private data class TimedSample(val ptsSec: Double, val targetEnergy: Float)

    private val queue = ArrayDeque<TimedSample>()
    private var anchorPtsSec: Double = 0.0
    private var anchorWallNanos: Long = 0L
    private var hasAnchor: Boolean = false
    private var lastQueuedPtsSec: Double = Double.NEGATIVE_INFINITY

    @Synchronized
    fun reset() {
        queue.clear()
        anchorPtsSec = 0.0
        anchorWallNanos = 0L
        hasAnchor = false
        lastQueuedPtsSec = Double.NEGATIVE_INFINITY
    }

    @Synchronized
    fun enqueue(ptsSec: Double, targetEnergy: Float) {
        if (!ptsSec.isFinite()) return
        if (lastQueuedPtsSec.isFinite() && ptsSec + 0.25 < lastQueuedPtsSec) {
            queue.clear()
        }
        lastQueuedPtsSec = ptsSec
        while (queue.size >= maxEntries) {
            queue.removeFirst()
        }
        queue.addLast(TimedSample(ptsSec, targetEnergy.coerceIn(0f, 1f)))
    }

    @Synchronized
    fun updatePlaybackClock(timePosSec: Double, nowNanos: Long) {
        if (!timePosSec.isFinite() || timePosSec < 0.0) return
        anchorPtsSec = timePosSec
        anchorWallNanos = nowNanos
        hasAnchor = true
    }

    @Synchronized
    fun pollDueTarget(nowNanos: Long): Float? {
        if (!hasAnchor || queue.isEmpty()) return null
        val elapsedSec = ((nowNanos - anchorWallNanos) / 1_000_000_000.0).coerceIn(0.0, 0.5)
        val effectivePts = anchorPtsSec + elapsedSec + leadSec

        // Drop any severely stale frames (> 0.35s behind effective target clock)
        while (queue.isNotEmpty() && queue.first().ptsSec < effectivePts - 0.35) {
            queue.removeFirst()
        }

        var peakDue: Float? = null
        while (queue.isNotEmpty() && queue.first().ptsSec <= effectivePts + 0.005) {
            val sample = queue.removeFirst()
            peakDue = if (peakDue == null) sample.targetEnergy else maxOf(peakDue, sample.targetEnergy)
        }
        return peakDue
    }

    @Synchronized
    fun millisUntilNext(nowNanos: Long): Long {
        if (!hasAnchor || queue.isEmpty()) return -1L
        val elapsedSec = ((nowNanos - anchorWallNanos) / 1_000_000_000.0).coerceIn(0.0, 0.5)
        val effectivePts = anchorPtsSec + elapsedSec + leadSec
        val deltaMs = ((queue.first().ptsSec - effectivePts) * 1000.0).toLong()
        return deltaMs.coerceIn(1L, 12L)
    }
}

/**
 * Persistent labeled mpv `lavfi` filter-chain controller for DJ transitions.
 * Installs `@dj_lo`, `@dj_mid`, `@dj_hi`, `@dj_hp`, `@dj_lp` once at transition start
 * and mutates parameters via `af-command` without rebuilding the filter graph.
 */
internal class MpvDjFilterSession(
    initialFrame: DjDeckDspFrame,
    includeEcho: Boolean = false,
) {
    data class Params(
        val lowDb: Float,
        val midDb: Float,
        val highDb: Float,
        val hpHz: Int,
        val lpHz: Int,
        val echoWet: Float = 0f,
    )

    private val hasEcho: Boolean = includeEcho
    private val lowCrossHz: Int = (if (initialFrame.lowCrossHz.isFinite()) initialFrame.lowCrossHz else 250f)
        .coerceIn(80f, 1000f).toInt()
    private val highCrossHz: Int = (if (initialFrame.highCrossHz.isFinite()) initialFrame.highCrossHz else 3200f)
        .coerceIn((lowCrossHz + 200).toFloat(), 12000f).toInt()
    private val midCenterHz: Int = sqrt(lowCrossHz.toDouble() * highCrossHz.toDouble()).toInt().coerceIn(200, 5000)
    private val poles: Int = if (initialFrame.filterOrder24Db) 2 else 1

    private val echoFilter: String? = if (hasEcho) {
        val delayMs = (if (initialFrame.echoDelayMs.isFinite()) initialFrame.echoDelayMs else 320f).coerceIn(80f, 620f).toInt()
        val fb = (if (initialFrame.echoFeedback.isFinite()) initialFrame.echoFeedback else 0.45f).coerceIn(0.05f, 0.75f)
        val d1 = delayMs
        val d2 = (delayMs * 2).coerceAtMost(1800)
        val d3 = (delayMs * 3).coerceAtMost(2400)
        val w1 = 1.00f
        val w2 = fb.coerceIn(0.05f, 0.75f)
        val w3 = (fb * fb).coerceIn(0.02f, 0.56f)
        val initWet = quantizeEchoWet(initialFrame.echoWet)
        String.format(
            Locale.US,
            "@dj_echo:lavfi=[asplit=2[dry][wet];[wet]aecho=0.0:1.0:%d|%d|%d:%.2f|%.2f|%.2f,volume@dj_echo_wet=%.2f[ew];[dry][ew]amix=inputs=2:duration=first:normalize=0]",
            d1, d2, d3, w1, w2, w3, initWet,
        )
    } else {
        null
    }

    private val limiterFilter: String? = run {
        val ceiling = (if (initialFrame.limiterCeilingLinear.isFinite()) initialFrame.limiterCeilingLinear else 1f)
            .coerceIn(0.5f, 1f)
        when (initialFrame.limiterMode) {
            DjLimiterMode.Off -> null
            DjLimiterMode.SoftTanh -> String.format(Locale.US, "@dj_lim:lavfi=[asoftclip=type=tanh:output=%.2f]", ceiling)
            DjLimiterMode.ClubHard -> String.format(Locale.US, "@dj_lim:lavfi=[alimiter=limit=%.2f:level=disabled]", ceiling)
        }
    }

    @Volatile
    private var lastParams: Params = computeParams(initialFrame)

    fun currentParams(): Params = lastParams

    fun buildChain(): String {
        val p = lastParams
        val parts = ArrayList<String>(7)
        parts.add(String.format(Locale.US, "@dj_lo:lavfi=[bass@dj_lo=f=%d:g=%.1f:t=q:w=0.7]", lowCrossHz, p.lowDb))
        parts.add(String.format(Locale.US, "@dj_mid:lavfi=[equalizer@dj_mid=f=%d:t=o:w=1.8:g=%.1f]", midCenterHz, p.midDb))
        parts.add(String.format(Locale.US, "@dj_hi:lavfi=[treble@dj_hi=f=%d:g=%.1f:t=q:w=0.7]", highCrossHz, p.highDb))
        parts.add(String.format(Locale.US, "@dj_hp:lavfi=[highpass@dj_hp=f=%d:p=%d]", p.hpHz, poles))
        parts.add(String.format(Locale.US, "@dj_lp:lavfi=[lowpass@dj_lp=f=%d:p=%d]", p.lpHz, poles))
        if (echoFilter != null) parts.add(echoFilter)
        if (limiterFilter != null) parts.add(limiterFilter)
        return parts.joinToString(",")
    }

    fun diffCommands(frame: DjDeckDspFrame): List<List<String>> {
        val next = computeParams(frame)
        val prev = lastParams
        val cmds = ArrayList<List<String>>(6)
        if (next.lowDb != prev.lowDb) {
            cmds.add(listOf("af-command", "dj_lo", "g", String.format(Locale.US, "%.1f", next.lowDb), "bass@dj_lo"))
        }
        if (next.midDb != prev.midDb) {
            cmds.add(listOf("af-command", "dj_mid", "g", String.format(Locale.US, "%.1f", next.midDb), "equalizer@dj_mid"))
        }
        if (next.highDb != prev.highDb) {
            cmds.add(listOf("af-command", "dj_hi", "g", String.format(Locale.US, "%.1f", next.highDb), "treble@dj_hi"))
        }
        if (next.hpHz != prev.hpHz) {
            cmds.add(listOf("af-command", "dj_hp", "f", next.hpHz.toString(), "highpass@dj_hp"))
        }
        if (next.lpHz != prev.lpHz) {
            cmds.add(listOf("af-command", "dj_lp", "f", next.lpHz.toString(), "lowpass@dj_lp"))
        }
        if (hasEcho && next.echoWet != prev.echoWet) {
            cmds.add(listOf("af-command", "dj_echo", "volume", String.format(Locale.US, "%.2f", next.echoWet), "volume@dj_echo_wet"))
        }
        lastParams = next
        return cmds
    }

    private fun computeParams(frame: DjDeckDspFrame): Params {
        val lowGain = if (frame.lowGain.isFinite()) frame.lowGain else 1f
        val lowDb = if (lowGain <= 0.02f) -36f else quantizeDb(gainToDb(lowGain, -36f, 6f), -36f, 6f)
        val midGain = if (frame.midGain.isFinite()) frame.midGain else 1f
        val midDb = quantizeDb(gainToDb(midGain, -30f, 6f), -30f, 6f)
        val highGain = if (frame.highGain.isFinite()) frame.highGain else 1f
        val highDb = quantizeDb(gainToDb(highGain, -30f, 6f), -30f, 6f)

        val fc = quantizeHz(frame.filterCutoffHz, 20f, 18000f)
        var hpHz = 20
        var lpHz = 20000
        when (frame.filterMode) {
            DjDeckFilterMode.Bypass -> Unit
            DjDeckFilterMode.HighPass -> hpHz = fc.coerceIn(20, 18000)
            DjDeckFilterMode.LowPass -> lpHz = fc.coerceIn(20, 20000)
            DjDeckFilterMode.BandPass -> {
                val q = (if (frame.filterQ.isFinite()) frame.filterQ else 1.4f).coerceIn(0.5f, 5f)
                val halfScale = 1.0 + 0.5 / q.toDouble()
                hpHz = quantizeHz((fc / halfScale).toFloat(), 20f, 18000f)
                lpHz = quantizeHz((fc * halfScale).toFloat(), (hpHz + 50).toFloat(), 20000f)
            }
        }
        val echoWet = if (hasEcho) quantizeEchoWet(frame.echoWet) else 0f
        return Params(lowDb = lowDb, midDb = midDb, highDb = highDb, hpHz = hpHz, lpHz = lpHz, echoWet = echoWet)
    }

    private fun quantizeEchoWet(wet: Float): Float {
        val safe = (if (wet.isFinite()) wet else 0f).coerceIn(0f, 0.85f)
        return (round(safe * 50f) / 50f).coerceIn(0f, 0.85f)
    }

    private fun gainToDb(gain: Float, minDb: Float, maxDb: Float): Float {
        if (!gain.isFinite() || gain <= 0.0001f) return minDb
        val db = (20.0 * log10(gain.toDouble())).toFloat()
        return if (db.isFinite()) db.coerceIn(minDb, maxDb) else minDb
    }

    private fun quantizeHz(hz: Float, minHz: Float = 20f, maxHz: Float = 20000f): Int {
        val safe = (if (hz.isFinite()) hz else minHz).coerceIn(minHz, maxHz)
        val step = ln(1.12)
        val q = exp(round(ln(safe.toDouble()) / step) * step)
        return q.toInt().coerceIn(minHz.toInt(), maxHz.toInt())
    }

    private fun quantizeDb(db: Float, minDb: Float = -36f, maxDb: Float = 6f): Float {
        val safe = (if (db.isFinite()) db else 0f).coerceIn(minDb, maxDb)
        return (round(safe / 1.5f) * 1.5f).coerceIn(minDb, maxDb)
    }
}

/**
 * Thread-safe PCM frame-aligned reader with carry buffer and atomic handoff across
 * `FfmpegAudioPlayer` crossfade transitions.
 */
internal class FfmpegPcmStreamReader(
    private val stream: InputStream,
    private val bytesPerFrame: Int = 4,
) {
    private val readLock = Any()
    private val carryBuf = ByteArray(bytesPerFrame)
    private var carryLen = 0
    private var handoffBytes: ByteArray? = null
    private var handoffOffset = 0
    val detached = AtomicBoolean(false)

    fun readActiveAligned(
        buffer: ByteArray,
        shouldAbort: () -> Boolean,
    ): Int {
        synchronized(readLock) {
            if (detached.get() || shouldAbort()) return -1
            val carry = carryLen
            if (carry > 0) {
                System.arraycopy(carryBuf, 0, buffer, 0, carry)
            }
            val read = stream.read(buffer, carry, buffer.size - carry)
            if (read < 0) {
                carryLen = 0
                return -1
            }
            val total = carry + read
            if (detached.get() || shouldAbort()) {
                if (total > 0) {
                    handoffBytes = buffer.copyOf(total)
                    handoffOffset = 0
                }
                carryLen = 0
                return -1
            }
            val aligned = total - (total % bytesPerFrame)
            val remaining = total - aligned
            if (remaining > 0) {
                System.arraycopy(buffer, aligned, carryBuf, 0, remaining)
            }
            carryLen = remaining
            return aligned
        }
    }

    fun readOutgoingExactOrPad(dst: ByteArray, length: Int): Boolean {
        synchronized(readLock) {
            var offset = 0
            val handoff = handoffBytes
            if (handoff != null) {
                val avail = handoff.size - handoffOffset
                val take = minOf(avail, length - offset)
                if (take > 0) {
                    System.arraycopy(handoff, handoffOffset, dst, offset, take)
                    handoffOffset += take
                    offset += take
                }
                if (handoffOffset >= handoff.size) {
                    handoffBytes = null
                    handoffOffset = 0
                }
            }
            if (carryLen > 0 && offset < length) {
                val take = minOf(carryLen, length - offset)
                System.arraycopy(carryBuf, 0, dst, offset, take)
                offset += take
                val rem = carryLen - take
                if (rem > 0) {
                    System.arraycopy(carryBuf, take, carryBuf, 0, rem)
                }
                carryLen = rem
            }
            while (offset < length) {
                val n = runCatching { stream.read(dst, offset, length - offset) }.getOrDefault(-1)
                if (n <= 0) {
                    dst.fill(0, offset, length)
                    return false
                }
                offset += n
            }
            return true
        }
    }
}

/**
 * Background primer for incoming `ffmpeg` streams during `FfmpegAudioPlayer` crossfades.
 * Opens the incoming stream and reads its first frame-aligned PCM chunk off the playback thread
 * so the outgoing deck can continue feeding the open `SourceDataLine` without any silence gap.
 */
internal class FfmpegStreamPrimer<T>(
    private val chunkSize: Int,
    private val threadName: String,
    private val isCancelled: () -> Boolean,
    private val openStream: () -> Pair<T, FfmpegPcmStreamReader>,
    private val closeStream: (T) -> Unit,
) {
    sealed interface Result<out T> {
        data class Ready<T>(
            val handle: T,
            val reader: FfmpegPcmStreamReader,
            val firstChunk: ByteArray,
            val firstChunkBytes: Int,
        ) : Result<T>

        data class Eof<T>(
            val handle: T,
            val reader: FfmpegPcmStreamReader,
        ) : Result<T>

        data class Failed(val error: Throwable) : Result<Nothing>

        data object Cancelled : Result<Nothing>
    }

    private val doneLatch = CountDownLatch(1)
    private val aborted = AtomicBoolean(false)
    private val handleLock = Any()

    @Volatile
    private var openedHandle: T? = null

    @Volatile
    private var result: Result<T>? = null

    @Volatile
    private var worker: Thread? = null

    val isReady: Boolean
        get() = doneLatch.count == 0L

    fun start() {
        val thread = Thread({
            var handle: T? = null
            try {
                if (aborted.get() || isCancelled()) {
                    result = Result.Cancelled
                    return@Thread
                }
                val (opened, reader) = openStream()
                handle = opened
                synchronized(handleLock) {
                    if (aborted.get() || isCancelled()) {
                        runCatching { closeStream(opened) }
                        result = Result.Cancelled
                        return@Thread
                    }
                    openedHandle = opened
                }
                val buf = ByteArray(chunkSize)
                while (true) {
                    if (aborted.get() || isCancelled()) {
                        closeOpenedHandle(opened)
                        result = Result.Cancelled
                        return@Thread
                    }
                    val aligned = reader.readActiveAligned(buf) { aborted.get() || isCancelled() }
                    if (aligned < 0) {
                        if (aborted.get() || isCancelled()) {
                            closeOpenedHandle(opened)
                            result = Result.Cancelled
                        } else {
                            result = Result.Eof(opened, reader)
                        }
                        return@Thread
                    }
                    if (aligned > 0) {
                        if (aborted.get() || isCancelled()) {
                            closeOpenedHandle(opened)
                            result = Result.Cancelled
                        } else {
                            result = Result.Ready(opened, reader, buf, aligned)
                        }
                        return@Thread
                    }
                }
            } catch (e: Throwable) {
                handle?.let { closeOpenedHandle(it) }
                result = if (aborted.get() || isCancelled()) {
                    Result.Cancelled
                } else {
                    Result.Failed(e)
                }
            } finally {
                doneLatch.countDown()
            }
        }, threadName).apply {
            isDaemon = true
        }
        worker = thread
        thread.start()
    }

    fun await(timeoutMs: Long): Boolean =
        runCatching { doneLatch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)

    fun consumeResult(): Result<T>? {
        if (doneLatch.count > 0L) return null
        val res = result
        synchronized(handleLock) {
            if (res is Result.Ready || res is Result.Eof) {
                openedHandle = null
            }
        }
        return res
    }

    fun cancel() {
        aborted.set(true)
        val toClose = synchronized(handleLock) {
            openedHandle.also { openedHandle = null }
        }
        toClose?.let { runCatching { closeStream(it) } }
        worker?.interrupt()
    }

    private fun closeOpenedHandle(expected: T) {
        val shouldClose = synchronized(handleLock) {
            if (openedHandle === expected) {
                openedHandle = null
                true
            } else {
                false
            }
        }
        if (shouldClose) {
            runCatching { closeStream(expected) }
        }
    }
}
