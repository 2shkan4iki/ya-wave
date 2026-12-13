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
import java.nio.file.Path
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.round
import kotlin.math.sqrt
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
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

actual fun createAudioPlayer(): AudioPlayer {
    val tools = DesktopMediaTools()
    tools.mpv()?.let { return MpvAudioPlayer(it) }
    tools.ffmpeg()?.let { return FfmpegAudioPlayer(it) }
    return UnavailableAudioPlayer(tools.windows)
}

/**
 * Audio player backed by `mpv` over a Unix JSON IPC socket.
 * Supports FLAC, MP4-wrapped FLAC, MP3, AAC, HE-AAC, instant seeking, and smooth volume.
 */
internal class MpvAudioPlayer(private val executable: String = "mpv") : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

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
    private var activeExtraFilter: String? = null
    private val requestId = AtomicInteger(1)
    private val ipcSessionId = AtomicLong(0L)
    private val loadSeq = AtomicLong(0L)
    @Volatile
    private var pausedForCache = false

    @Volatile
    private var currentProcessSessionId: Long = 0L

    @Volatile
    private var volume: Float = 0.8f

    @Volatile
    private var loudness: AudioLoudness = AudioLoudness.Square

    @Volatile
    private var normalizeVolume: Boolean = false

    @Volatile
    private var fadeInGainFactor: Float = 1f

    @Volatile
    private var fadeInGen: Long = 0L

    @Volatile
    private var fadeInThread: Thread? = null

    @Volatile
    private var fadeInPaused: Boolean = false

    private class OutgoingFadeSession(
        val process: Process,
        val writer: BufferedWriter,
        val channel: SocketChannel?,
        val socketPath: Path?,
        val djMode: Boolean,
        val fadeSec: Float,
    ) {
        @Volatile
        var fadeThread: Thread? = null

        @Volatile
        var cancelled: Boolean = false

        @Volatile
        var paused: Boolean = false

        @Volatile
        var currentGainFactor: Float = 1f

        val commandLock = Any()
    }

    private val outgoingFadeLock = Any()

    @Volatile
    private var outgoingFade: OutgoingFadeSession? = null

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

    private val shutdownHook = Thread {
        runCatching { finishOutgoingCrossfade() }
        runCatching { destroyProcess() }
    }

    init {
        runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
        Thread({
            while (!released.get()) {
                beatPacerLock.withLock {
                    val active = beatCaptureEnabled && BassMeterBus.captureEnabled &&
                        desiredPlaying && !mpvPaused && !awaitingFileLoaded
                    if (!released.get() && !active) {
                        runCatching { beatPacerCondition.await() }
                    } else if (!released.get()) {
                        val nowNanos = System.nanoTime()
                        val dueTarget = beatTimeline.pollDueTarget(nowNanos)
                        if (dueTarget != null) {
                            BassMeterBus.publishTargetEnergy(dueTarget)
                        }
                        val waitMs = beatTimeline.millisUntilNext(nowNanos).coerceIn(1L, 12L)
                        runCatching { beatPacerCondition.await(waitMs, TimeUnit.MILLISECONDS) }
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
        if (released.get() || url.isBlank() || url == preloadedUrl) return
        preloadedUrl = url
    }

    override fun clearPreload() {
        preloadedUrl = null
    }

    override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
        this.djSettings = settings.sanitized()
        this.djEnabled = enabled
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        if (released.get()) return
        clearPreload()
        val myLoadSeq = loadSeq.incrementAndGet()
        finishOutgoingCrossfade()
        cancelFadeIn()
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
            positionSec = 0f,
            durationSec = 0f,
            audioCodec = "",
            buffering = autoPlay,
            playbackInstanceId = myLoadSeq,
        )
        commandExecutor.execute {
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            finishOutgoingCrossfade()
            cancelFadeIn()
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
            fadeInGainFactor = 1f
            applyGainLocked()
            applyEqLocked()
            sendCommand("set_property", "start", "none")
            sendCommand("set_property", "speed", 1.0)
            sendCommand("set_property", "audio-pitch-correction", true)
            sendCommand("set_property", "replaygain", if (normalizeVolume) "track" else "no")
            // Keep paused while expecting FLAC until the actual codec is verified
            sendCommand("set_property", "pause", if (expectFlac) true else !autoPlay)
            sendCommand("playlist-clear")
            sendCommand("loadfile", url, "replace")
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
            djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
            seekToSec = 0f,
            outgoingBpm = null,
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
        if (released.get()) return
        clearPreload()
        val myLoadSeq = loadSeq.incrementAndGet()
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
        val preIncomingGainTrim = if (isV2) {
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
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cleanStartSec,
            durationSec = 0f,
            audioCodec = "",
            buffering = true,
            playbackInstanceId = myLoadSeq,
        )

        commandExecutor.execute {
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            // Cancel any previous outgoing fade BEFORE detaching the new outgoing process,
            // so rapid double-crossfades never stack.
            finishOutgoingCrossfade()
            val oldProc = process
            val oldWriter = writer
            val oldChannel = channel
            val oldSocket = socketPath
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
                    )
                }
            }

            if (!ensureStarted()) {
                if (released.get() || loadSeq.get() != myLoadSeq) return@execute
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "Не удалось запустить mpv для воспроизведения",
                    playbackInstanceId = myLoadSeq,
                )
                return@execute
            }
            if (released.get() || loadSeq.get() != myLoadSeq) return@execute
            if (userAgent.isNotEmpty()) {
                sendCommand("set_property", "user-agent", userAgent)
            }
            cancelFadeIn()
            val myFadeGen = fadeInGen
            fadeInPaused = !desiredPlaying

            if (isV2) {
                DjTelemetryBus.onTransitionState(active = true, progress = 0f, style = cleanDj.transitionStyle)
                val initPair = DjMixEvaluator.evaluate(
                    settings = cleanDj,
                    progress = 0f,
                    outgoingBpm = resolvedOutgoingBpm,
                    incomingBpm = preIncomingBpm,
                    quantizedSwapPoint = quantizedSwapPoint,
                    incomingGainTrim = initIncomingGainTrim,
                )
                fadeInGainFactor = initPair.incoming.volume.coerceIn(0f, 2.0f)
                applyGainLocked()
                val initFilter = buildMpvDjLavfi(initPair.incoming, includeEcho = false)
                applyEqLocked(extraFilter = initFilter)
                var lastRate = 1f
                var lastPreservePitch = true
                if (abs(initPair.incoming.playbackRate - lastRate) >= 0.015f ||
                    initPair.incoming.preservePitch != lastPreservePitch
                ) {
                    lastPreservePitch = initPair.incoming.preservePitch
                    lastRate = initPair.incoming.playbackRate.coerceIn(0.2f, 1.5f)
                    sendCommand("set_property", "audio-pitch-correction", lastPreservePitch)
                    sendCommand("set_property", "speed", lastRate.toDouble())
                } else {
                    sendCommand("set_property", "audio-pitch-correction", true)
                    sendCommand("set_property", "speed", 1.0)
                }
                if (cleanStartSec > 0.05f) {
                    sendCommand("set_property", "start", String.format(Locale.US, "%.3f", cleanStartSec))
                } else {
                    sendCommand("set_property", "start", "none")
                }
                sendCommand("set_property", "replaygain", if (normalizeVolume) "track" else "no")
                sendCommand("set_property", "pause", if (expectFlac || !desiredPlaying) true else false)
                sendCommand("playlist-clear")
                sendCommand("loadfile", url, "replace")

                val initFilterMode = initPair.incoming.filterMode
                val thread = Thread({
                    val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                    val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                    var lastFilterGraph = initFilter
                    var lastFilterMode = initFilterMode
                    var lastFilterUpdateMs = System.currentTimeMillis()
                    var currentRate = lastRate
                    var currentPreservePitch = lastPreservePitch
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
                        if (!incomingTrimLatched && cleanDj.autoGainMatch &&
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

                        val newGraph = buildMpvDjLavfi(inFrame, includeEcho = false)
                        val nowMs = System.currentTimeMillis()
                        val modeChanged = inFrame.filterMode != lastFilterMode
                        val shouldUpdateFilter = newGraph != lastFilterGraph &&
                            (modeChanged || lastFilterUpdateMs == 0L || nowMs - lastFilterUpdateMs >= 140L)
                        if (shouldUpdateFilter) {
                            lastFilterGraph = newGraph
                            lastFilterMode = inFrame.filterMode
                            lastFilterUpdateMs = nowMs
                        }

                        val targetRate = inFrame.playbackRate.coerceIn(0.2f, 1.5f)
                        val shouldUpdateSpeed = abs(targetRate - currentRate) >= 0.015f ||
                            inFrame.preservePitch != currentPreservePitch
                        if (shouldUpdateSpeed) {
                            currentRate = targetRate
                            currentPreservePitch = inFrame.preservePitch
                        }

                        val sendFilterNow = shouldUpdateFilter
                        val filterToSend = newGraph
                        val sendSpeedNow = shouldUpdateSpeed
                        val speedToSend = currentRate
                        val preservePitchToSend = currentPreservePitch

                        commandExecutor.execute {
                            if (released.get() || writer == null || fadeInGen != myFadeGen || fadeInPaused || !desiredPlaying) return@execute
                            applyGainLocked()
                            if (sendFilterNow) {
                                applyEqLocked(extraFilter = filterToSend)
                            }
                            if (sendSpeedNow) {
                                sendCommand("set_property", "audio-pitch-correction", preservePitchToSend)
                                sendCommand("set_property", "speed", speedToSend.toDouble())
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
                            applyEqLocked()
                            sendCommand("set_property", "start", "none")
                            sendCommand("set_property", "speed", 1.0)
                            sendCommand("set_property", "audio-pitch-correction", true)
                        }
                    }
                }, "yawave-mpv-fadein-v2-$myFadeGen").apply { isDaemon = true }
                fadeInThread = thread
                thread.start()
            } else {
                fadeInGainFactor = 0.01f
                applyGainLocked()
                applyEqLocked(extraFilter = if (djMode) "highpass=f=250" else null)
                if (cleanStartSec > 0.05f) {
                    sendCommand("set_property", "start", String.format(Locale.US, "%.3f", cleanStartSec))
                } else {
                    sendCommand("set_property", "start", "none")
                }
                sendCommand("set_property", "speed", 1.0)
                sendCommand("set_property", "audio-pitch-correction", true)
                sendCommand("set_property", "replaygain", if (normalizeVolume) "track" else "no")
                sendCommand("set_property", "pause", if (expectFlac || !desiredPlaying) true else false)
                sendCommand("playlist-clear")
                sendCommand("loadfile", url, "replace")

                val thread = Thread({
                    val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                    val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                    val bassRestored = AtomicBoolean(!djMode)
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
                        val factor = if (djMode) {
                            val (lo, mid, hi) = DjCrossover.incomingGains(p)
                            (0.35f * lo + 0.35f * mid + 0.30f * hi).coerceIn(0.01f, 1f)
                        } else {
                            p.coerceIn(0.01f, 1f)
                        }
                        fadeInGainFactor = factor
                        commandExecutor.execute {
                            if (released.get() || writer == null || fadeInGen != myFadeGen || fadeInPaused || !desiredPlaying) return@execute
                            applyGainLocked()
                            if (!bassRestored.get() && activeExtraFilter != null && p >= 0.48f) {
                                bassRestored.set(true)
                                applyEqLocked()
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
                            applyEqLocked()
                            sendCommand("set_property", "start", "none")
                            sendCommand("set_property", "speed", 1.0)
                            sendCommand("set_property", "audio-pitch-correction", true)
                        }
                    }
                }, "yawave-mpv-fadein-$myFadeGen").apply { isDaemon = true }
                fadeInThread = thread
                thread.start()
            }
        }
    }

    private fun cancelFadeIn() {
        fadeInGen++
        fadeInPaused = false
        fadeInThread?.interrupt()
        fadeInThread = null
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
        val g = effectiveGain(session.currentGainFactor)
        val effectiveMuted = muted || g <= 0.0001f
        sendOutgoingCommand(session, """{"command":["set_property","mute",$effectiveMuted]}""")
        if (!effectiveMuted) {
            val db = (20.0 * log10(g.toDouble())).coerceAtLeast(-60.0)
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

    private fun spawnMpvFadeOut(
        oldProc: Process,
        oldWriter: BufferedWriter,
        oldChannel: SocketChannel?,
        oldSocket: Path?,
        fadeSec: Float,
        djMode: Boolean,
        myLoadSeq: Long,
        initialPaused: Boolean,
    ) {
        val session = OutgoingFadeSession(
            process = oldProc,
            writer = oldWriter,
            channel = oldChannel,
            socketPath = oldSocket,
            djMode = djMode,
            fadeSec = fadeSec,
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
                val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                var bassCutApplied = false
                for (step in 1..steps) {
                    while (session.paused && !session.cancelled && !released.get()) {
                        runCatching { Thread.sleep(40L) }
                    }
                    if (session.cancelled || released.get() || !oldProc.isAlive) break
                    val p = step.toFloat() / steps.toFloat()
                    val factor = if (djMode) {
                        val (lo, mid, hi) = DjCrossover.outgoingGains(p)
                        (0.35f * lo + 0.35f * mid + 0.30f * hi).coerceIn(0f, 1f)
                    } else {
                        (1f - p).coerceIn(0f, 1f)
                    }
                    session.currentGainFactor = factor
                    if (djMode && !bassCutApplied && p >= 0.44f) {
                        bassCutApplied = true
                        sendOutgoingCommand(session, """{"command":["af","set","lavfi=[highpass=f=250]"]}""")
                    }
                    applyOutgoingGain(session)
                    var sleptMs = 0L
                    while (sleptMs < stepMs && !session.cancelled && !released.get()) {
                        if (session.paused) {
                            runCatching { Thread.sleep(40L) }
                            continue
                        }
                        val chunk = minOf(25L, stepMs - sleptMs)
                        runCatching { Thread.sleep(chunk) }
                        sleptMs += chunk
                    }
                    if (session.cancelled || released.get()) break
                }
                while (session.paused && !session.cancelled && !released.get()) {
                    runCatching { Thread.sleep(40L) }
                }
                if (!session.cancelled && !released.get() && oldProc.isAlive) {
                    sendOutgoingCommand(session, """{"command":["quit"]}""")
                }
            } finally {
                synchronized(outgoingFadeLock) {
                    if (outgoingFade === session) {
                        outgoingFade = null
                    }
                }
                cleanupOutgoingSession(session)
            }
        }, "yawave-mpv-fadeout")
        session.fadeThread = thread
        thread.isDaemon = true
        thread.start()
    }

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
    ) {
        val session = OutgoingFadeSession(
            process = oldProc,
            writer = oldWriter,
            channel = oldChannel,
            socketPath = oldSocket,
            djMode = true,
            fadeSec = fadeSec,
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
                val steps = (fadeSec * 20f).toInt().coerceIn(10, 700)
                val stepMs = ((fadeSec * 1000f) / steps).toLong().coerceAtLeast(25L)
                var lastFilterGraph: String? = null
                var lastFilterMode: DjDeckFilterMode? = null
                var lastFilterUpdateMs = 0L
                var echoEntered = false
                var echoLavfiFrozen = false
                var latchedEchoWet = 0f
                var currentRate = 1f
                var currentPreservePitch = true
                for (step in 1..steps) {
                    while (session.paused && !session.cancelled && !released.get()) {
                        runCatching { Thread.sleep(40L) }
                    }
                    if (session.cancelled || released.get() || !oldProc.isAlive) break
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
                    session.currentGainFactor = outFrame.volume.coerceIn(0f, 1.6f)
                    applyOutgoingGain(session)

                    if (!echoLavfiFrozen) {
                        var echoTransitioned = false
                        if (!echoEntered && outFrame.echoWet > 0.05f) {
                            echoEntered = true
                            echoTransitioned = true
                            latchedEchoWet = (
                                if (dj.transitionStyle == DjTransitionStyle.EchoWash) {
                                    dj.echoWetMix.coerceAtLeast(0.35f)
                                } else {
                                    dj.echoWetMix
                                }
                                ).coerceIn(0.10f, 0.85f)
                        }
                        val effectiveFrame = if (echoEntered) outFrame.copy(echoWet = latchedEchoWet) else outFrame
                        val newGraph = buildMpvDjLavfi(effectiveFrame, includeEcho = echoEntered)
                        val nowMs = System.currentTimeMillis()
                        val modeChanged = effectiveFrame.filterMode != lastFilterMode
                        if (newGraph != lastFilterGraph &&
                            (modeChanged || echoTransitioned || lastFilterUpdateMs == 0L || nowMs - lastFilterUpdateMs >= 140L)
                        ) {
                            lastFilterGraph = newGraph
                            lastFilterMode = effectiveFrame.filterMode
                            lastFilterUpdateMs = nowMs
                            if (newGraph == null) {
                                sendOutgoingCommand(session, formatMpvCommandJson("af", "clr"))
                            } else {
                                sendOutgoingCommand(session, formatMpvCommandJson("af", "set", "lavfi=[$newGraph]"))
                                if (echoEntered) {
                                    echoLavfiFrozen = true
                                }
                            }
                        }
                    }

                    val targetRate = outFrame.playbackRate.coerceIn(0.2f, 1.5f)
                    if (abs(targetRate - currentRate) >= 0.015f ||
                        outFrame.preservePitch != currentPreservePitch
                    ) {
                        currentRate = targetRate
                        currentPreservePitch = outFrame.preservePitch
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
                    while (sleptMs < stepMs && !session.cancelled && !released.get()) {
                        if (session.paused) {
                            runCatching { Thread.sleep(40L) }
                            continue
                        }
                        val chunk = minOf(25L, stepMs - sleptMs)
                        runCatching { Thread.sleep(chunk) }
                        sleptMs += chunk
                    }
                    if (session.cancelled || released.get()) break
                }
                while (session.paused && !session.cancelled && !released.get()) {
                    runCatching { Thread.sleep(40L) }
                }
                if (!session.cancelled && !released.get() && oldProc.isAlive) {
                    sendOutgoingCommand(session, """{"command":["quit"]}""")
                }
            } finally {
                synchronized(outgoingFadeLock) {
                    if (outgoingFade === session) {
                        outgoingFade = null
                    }
                }
                cleanupOutgoingSession(session)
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
        if (_state.value.status != PlaybackStatus.Ended) {
            pauseOutgoingCrossfade(paused = false)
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
        pauseOutgoingCrossfade(paused = true)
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
        finishOutgoingCrossfade()
        cancelFadeIn()
        fadeInGainFactor = 1f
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
            if (writer != null) {
                sendCommand("stop")
                sendCommand("playlist-clear")
                sendCommand("set_property", "start", "none")
                sendCommand("set_property", "speed", 1.0)
                sendCommand("set_property", "audio-pitch-correction", true)
                if (activeExtraFilter != null) {
                    applyEqLocked()
                }
            }
        }
    }

    override fun seekTo(positionSec: Float) {
        if (released.get()) return
        val clamped = positionSec.coerceAtLeast(0f)
        lastSeekAtMs = System.currentTimeMillis()
        beatResetPending.set(true)
        beatTimeline.reset()
        BassMeterBus.reset()
        _state.update { it.copy(positionSec = clamped) }
        finishOutgoingCrossfade()
        val wasFadingIn = fadeInThread != null || fadeInGainFactor < 0.999f || activeExtraFilter != null
        cancelFadeIn()
        fadeInGainFactor = 1f
        commandExecutor.execute {
            if (released.get()) return@execute
            finishOutgoingCrossfade()
            val shouldRestore = wasFadingIn || fadeInThread != null || fadeInGainFactor < 0.999f || activeExtraFilter != null
            cancelFadeIn()
            fadeInGainFactor = 1f
            if (writer == null) return@execute
            if (shouldRestore) {
                applyGainLocked()
                if (activeExtraFilter != null) {
                    applyEqLocked()
                }
            }
            sendCommand("set_property", "speed", 1.0)
            sendCommand("set_property", "audio-pitch-correction", true)
            sendCommand("seek", clamped.toDouble(), "absolute")
        }
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        if (released.get()) return
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
        }
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        if (released.get()) return
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
        }
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        this.normalizeVolume = enabled
        if (released.get()) return
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            sendCommand("set_property", "replaygain", if (enabled) "track" else "no")
        }
    }

    override fun setEqualizer(settings: AudioEqSettings) {
        this.eqSettings = settings.normalized()
        if (released.get()) return
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyEqLocked(activeExtraFilter)
        }
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        if (released.get()) return
        applyOutgoingGainIfActive()
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
        }
    }

    private fun effectiveGain(factor: Float): Float {
        if (muted) return 0f
        return (loudness.gainFor(volume) * factor).coerceIn(0f, 2.0f)
    }

    private fun applyGainLocked() {
        val gain = effectiveGain(fadeInGainFactor)
        val effectiveMuted = muted || gain <= 0.0001f
        sendCommand("set_property", "volume", 100.0)
        sendCommand("set_property", "mute", effectiveMuted)
        if (!effectiveMuted) {
            val db = (20.0 * log10(gain.toDouble())).coerceAtLeast(-60.0)
            sendCommand("set_property", "volume-gain", db)
        }
    }

    private fun buildMpvDjLavfi(frame: DjDeckDspFrame, includeEcho: Boolean): String? {
        val parts = ArrayList<String>(6)
        val lowCross = (if (frame.lowCrossHz.isFinite()) frame.lowCrossHz else 250f)
            .coerceIn(80f, 1000f).toInt()
        val highCross = (if (frame.highCrossHz.isFinite()) frame.highCrossHz else 3200f)
            .coerceIn((lowCross + 200).toFloat(), 12000f).toInt()
        val poles = if (frame.filterOrder24Db) 2 else 1

        // 1. 3-band EQ / Isolator
        val lowGain = if (frame.lowGain.isFinite()) frame.lowGain else 1f
        if (lowGain <= 0.02f) {
            parts.add("highpass=f=$lowCross:p=$poles")
        } else if (abs(lowGain - 1f) > 0.05f) {
            val db = quantizeDb(gainToDb(lowGain, -24f, 6f), -24f, 6f)
            if (abs(db) >= 0.5f) {
                parts.add(String.format(Locale.US, "bass=f=%d:g=%.1f", lowCross, db))
            }
        }

        val midGain = if (frame.midGain.isFinite()) frame.midGain else 1f
        if (abs(midGain - 1f) > 0.05f) {
            val midCenter = sqrt(lowCross.toDouble() * highCross.toDouble()).toInt().coerceIn(200, 5000)
            val db = quantizeDb(gainToDb(midGain, -24f, 6f), -24f, 6f)
            if (abs(db) >= 0.5f) {
                parts.add(String.format(Locale.US, "equalizer=f=%d:t=o:w=1.8:g=%.1f", midCenter, db))
            }
        }

        val highGain = if (frame.highGain.isFinite()) frame.highGain else 1f
        if (abs(highGain - 1f) > 0.05f) {
            val db = quantizeDb(gainToDb(highGain, -24f, 6f), -24f, 6f)
            if (abs(db) >= 0.5f) {
                parts.add(String.format(Locale.US, "treble=f=%d:g=%.1f", highCross, db))
            }
        }

        // 2. Color FX filter
        val fc = quantizeHz(frame.filterCutoffHz, 20f, 18000f)
        when (frame.filterMode) {
            DjDeckFilterMode.Bypass -> Unit
            DjDeckFilterMode.HighPass -> if (fc > 35) {
                parts.add("highpass=f=$fc:p=$poles")
            }
            DjDeckFilterMode.LowPass -> if (fc < 16500) {
                parts.add("lowpass=f=$fc:p=$poles")
            }
            DjDeckFilterMode.BandPass -> {
                val q = (if (frame.filterQ.isFinite()) frame.filterQ else 1.4f).coerceIn(0.5f, 5f)
                val width = (fc.toFloat() / q).coerceIn(80f, 6000f).toInt()
                parts.add("bandpass=f=$fc:t=h:w=$width")
            }
        }

        // 3. Echo tail (applied once when outgoing enters echo phase)
        if (includeEcho && frame.echoWet.isFinite() && frame.echoWet > 0.05f) {
            val wet = frame.echoWet.coerceIn(0.05f, 0.85f)
            val delayMs = (if (frame.echoDelayMs.isFinite()) frame.echoDelayMs else 320f).coerceIn(80f, 620f).toInt()
            val fb = (if (frame.echoFeedback.isFinite()) frame.echoFeedback else 0.45f).coerceIn(0.05f, 0.75f)
            val d1 = delayMs
            val d2 = (delayMs * 2).coerceAtMost(1800)
            val d3 = (delayMs * 3).coerceAtMost(2400)
            val w1 = wet.coerceIn(0.10f, 0.80f)
            val w2 = (w1 * fb).coerceIn(0.05f, 0.65f)
            val w3 = (w2 * fb).coerceIn(0.02f, 0.50f)
            parts.add(String.format(Locale.US, "aecho=0.85:0.88:%d|%d|%d:%.2f|%.2f|%.2f", d1, d2, d3, w1, w2, w3))
        }

        // 4. Limiter
        val ceiling = (if (frame.limiterCeilingLinear.isFinite()) frame.limiterCeilingLinear else 1f)
            .coerceIn(0.5f, 1f)
        when (frame.limiterMode) {
            DjLimiterMode.Off -> Unit
            DjLimiterMode.SoftTanh -> parts.add(String.format(Locale.US, "asoftclip=type=tanh:output=%.2f", ceiling))
            DjLimiterMode.ClubHard -> {
                parts.add(String.format(Locale.US, "alimiter=limit=%.2f:level=disabled", ceiling))
            }
        }

        return if (parts.isEmpty()) null else parts.joinToString(",")
    }

    private fun gainToDb(gain: Float, minDb: Float, maxDb: Float): Float {
        if (!gain.isFinite() || gain <= 0.0001f) return minDb
        val db = (20.0 * log10(gain.toDouble())).toFloat()
        return if (db.isFinite()) db.coerceIn(minDb, maxDb) else minDb
    }

    private fun quantizeHz(hz: Float, minHz: Float = 20f, maxHz: Float = 18000f): Int {
        val safe = (if (hz.isFinite()) hz else minHz).coerceIn(minHz, maxHz)
        val step = ln(1.12)
        val q = exp(round(ln(safe.toDouble()) / step) * step)
        return q.toInt().coerceIn(minHz.toInt(), maxHz.toInt())
    }

    private fun quantizeDb(db: Float, minDb: Float = -24f, maxDb: Float = 6f): Float {
        val safe = (if (db.isFinite()) db else 0f).coerceIn(minDb, maxDb)
        return (round(safe / 1.5f) * 1.5f).coerceIn(minDb, maxDb)
    }

    private fun applyEqLocked(extraFilter: String? = null) {
        activeExtraFilter = extraFilter
        val eq = eqSettings
        val parts = buildList {
            if (extraFilter != null) {
                add(extraFilter)
            }
            if (eq.enabled) {
                add(String.format(Locale.US, "volume=%.4f", eq.preamp))
                for (i in AudioEq.FREQS.indices) {
                    val g = eq.gains.getOrElse(i) { 0f }
                    if (kotlin.math.abs(g) >= 0.05f) {
                        add(String.format(Locale.US, "equalizer=f=%.0f:t=q:w=%.1f:g=%.2f", AudioEq.FREQS[i], AudioEq.Q, g))
                    }
                }
                add("asoftclip=type=tanh:threshold=0.9:output=1")
            }
        }
        val prefix = parts.joinToString(",")
        val wasBeatCaptureEnabled = beatCaptureEnabled
        beatCaptureEnabled = BassMeterBus.captureEnabled
        val graph = if (beatCaptureEnabled) {
            if (prefix.isEmpty()) MPV_BEAT_TAP_FILTER else "$prefix,$MPV_BEAT_TAP_FILTER"
        } else {
            beatTimeline.reset()
            BassMeterBus.clearPcmTap()
            prefix
        }
        if (!wasBeatCaptureEnabled && beatCaptureEnabled) {
            beatResetPending.set(true)
        }
        if (graph.isEmpty()) sendCommand("af", "clr") else sendCommand("af", "set", "lavfi=[$graph]")
        wakeBeatPacer()
    }

    private fun syncBeatCaptureSetting() {
        if (released.get() || beatCaptureEnabled == BassMeterBus.captureEnabled ||
            !beatFilterUpdateQueued.compareAndSet(false, true)
        ) return
        commandExecutor.execute {
            beatFilterUpdateQueued.set(false)
            if (!released.get() && writer != null && beatCaptureEnabled != BassMeterBus.captureEnabled) {
                applyEqLocked(activeExtraFilter)
            }
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        clearPreload()
        finishOutgoingCrossfade()
        cancelFadeIn()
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

        val sock = Path.of(
            System.getProperty("java.io.tmpdir", "/tmp"),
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
            cmd.add("--ao=alsa,pipewire,pulse")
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
                        if (released.get() || process !== started || !beatCaptureEnabled || !BassMeterBus.captureEnabled) continue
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
                _state.update { it.copy(status = PlaybackStatus.Loading, positionSec = 0f, error = null, buffering = desiredPlaying) }
            }

            "file-loaded" -> {
                if (_state.value.status == PlaybackStatus.Idle) return
                awaitingFileLoaded = false
                if (!expectFlacForCurrent || flacVerified) {
                    val nextStatus = if (desiredPlaying && !mpvPaused) PlaybackStatus.Playing else if (desiredPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                    _state.update { it.copy(status = nextStatus, error = null, buffering = desiredPlaying && pausedForCache) }
                }
            }

            "property-change" -> {
                val name = obj["name"]?.jsonPrimitive?.content ?: return
                val data = obj["data"]
                when (name) {
                    "paused-for-cache" -> {
                        pausedForCache = data?.jsonPrimitive?.booleanOrNull ?: return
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
                            if (beatCaptureEnabled && BassMeterBus.captureEnabled && !mpvPaused && desiredPlaying) {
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
                        } else {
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
                        val fileError = obj["file_error"]?.jsonPrimitive?.content ?: "Ошибка воспроизведения"
                        _state.update { it.copy(status = PlaybackStatus.Error, error = fileError, buffering = false) }
                    }
                    "eof" -> {
                        if (!awaitingFileLoaded) {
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

    private val generation = AtomicLong(0L)
    private val released = AtomicBoolean(false)
    private val pauseLock = ReentrantLock()
    private val pauseCondition = pauseLock.newCondition()

    @Volatile
    private var paused = false

    @Volatile
    private var volume = 0.8f

    @Volatile
    private var loudness = AudioLoudness.Square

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
    private var djSettings: DjMixSettings = DjMixSettings()

    @Volatile
    private var djEnabled: Boolean = false

    private val deckLock = Any()

    private class ActiveFfmpegStream(
        val process: Process,
        val stream: InputStream,
    ) {
        val detached = AtomicBoolean(false)
    }

    private class OutgoingFfmpegDeck(
        val process: Process,
        val stream: InputStream,
        val dsp: DjDspProcessor = DjDspProcessor().apply { prepare(48_000.0, 2) },
    ) {
        private val closed = AtomicBoolean(false)

        fun closeAndDestroy() {
            if (!closed.compareAndSet(false, true)) return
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
        if (released.get()) return
        currentUrl = url
        currentUserAgent = userAgent
        paused = !autoPlay
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        startStream(url, userAgent, startSec = 0f, autoPlay = autoPlay)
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
            djSettings = DjMixSettings(engineVersion = DjEngineVersion.V1),
            seekToSec = 0f,
            outgoingBpm = null,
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
        if (released.get()) return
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
        val preIncomingGainTrim = if (isV2) {
            incomingGainTrim?.takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f)
        } else {
            null
        }
        val initIncomingGainTrim = preIncomingGainTrim ?: 1f
        if (isV2) {
            DjTelemetryBus.resetTrack()
        }

        val gen = generation.incrementAndGet()
        val detachedDeck = synchronized(deckLock) {
            closeOutgoingDeckLocked()
            val prev = activeStream
            if (prev != null && prev.process.isAlive && !paused) {
                prev.detached.set(true)
                activeStream = null
                OutgoingFfmpegDeck(prev.process, prev.stream).also { outgoingDeck = it }
            } else {
                null
            }
        }
        teardownActive(keepOutgoingDeck = detachedDeck != null)
        paused = false
        if (isV2) {
            DjTelemetryBus.onTransitionState(active = true, progress = 0f, style = cleanDj.transitionStyle)
        } else {
            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        }
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cleanStartSec,
            buffering = true,
            playbackInstanceId = gen,
        )

        val thread = Thread({
            runStream(
                gen = gen,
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
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        teardownActive()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = generation.get())
    }

    override fun seekTo(positionSec: Float) {
        if (released.get() || currentUrl.isEmpty()) return
        val target = positionSec.coerceAtLeast(0f)
        val shouldPlay = !paused
        DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
        startStream(currentUrl, currentUserAgent, startSec = target, autoPlay = shouldPlay)
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        this.normalizeVolume = enabled
    }

    override fun setEqualizer(settings: AudioEqSettings) {
        this.eqSettings = settings.normalized()
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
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
    ) {
        val gen = generation.incrementAndGet()
        teardownActive()
        paused = !autoPlay
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = startSec,
            buffering = autoPlay,
            playbackInstanceId = gen,
        )

        val thread = Thread({
            runStream(gen = gen, url = url, userAgent = userAgent, startSec = startSec)
        }, "yawave-ffmpeg-$gen").apply {
            isDaemon = true
        }
        workerThread = thread
        thread.start()
    }

    private fun runStream(
        gen: Long,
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
    ) {
        val sampleRate = 48_000f
        val channels = 2
        val bytesPerFrame = channels * 2
        val format = AudioFormat(sampleRate, 16, channels, true, false)

        var streamHandle: ActiveFfmpegStream? = null
        var line: SourceDataLine? = null
        var activeOutgoing = initialOutgoingDeck
        val fadeInFrames = (fadeInSec * sampleRate).toLong().coerceAtLeast(0L)
        try {
            val cmd = ffmpegAudioCommand(executable, url, userAgent, startSec, normalizeVolume)
            val proc = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val input = proc.inputStream
            streamHandle = ActiveFfmpegStream(proc, input)
            synchronized(deckLock) {
                if (generation.get() != gen || released.get()) {
                    runCatching { input.close() }
                    runCatching { proc.destroyForcibly() }
                    return
                }
                activeStream = streamHandle
            }

            val info = DataLine.Info(SourceDataLine::class.java, format)
            line = (AudioSystem.getLine(info) as SourceDataLine).apply {
                open(format, 16_384)
                if (!paused) start()
            }
            activeLine = line
            labelWindowsAudioSession()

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
            var started = false
            var lastPosEmit = 0L
            var lastTelemetryEmitMs = 0L
            val preIncomingBpm = incomingBpm?.takeIf { it.isFinite() && it > 20f }
            var currentIncomingGainTrim = incomingGainTrim
            var incomingTrimLatched = incomingTrimPreLatched

            while (generation.get() == gen && !released.get()) {
                pauseLock.withLock {
                    while (paused && generation.get() == gen && !released.get()) {
                        pauseCondition.await(200L, TimeUnit.MILLISECONDS)
                    }
                }
                if (generation.get() != gen || released.get()) break

                val read = input.read(buffer)
                if (read <= 0) break
                if (generation.get() != gen || released.get()) break

                if (!started) {
                    started = true
                    _state.update {
                        if (it.playbackInstanceId != gen) it else it.copy(
                            status = if (paused) PlaybackStatus.Paused else PlaybackStatus.Playing,
                            buffering = false,
                        )
                    }
                }

                val aligned = read - (read % bytesPerFrame)
                if (aligned > 0) {
                    val chunkFrames = aligned / bytesPerFrame
                    val curEq = eqSettings
                    eqProcessor.update(curEq)
                    val gain = if (muted) 0f else loudness.gainFor(volume)

                    if (fadeInFrames > 0L && totalFramesWritten < fadeInFrames) {
                        val mixFrames = minOf(chunkFrames.toLong(), fadeInFrames - totalFramesWritten).toInt()
                        val mixBytes = mixFrames * bytesPerFrame
                        val deck = activeOutgoing
                        if (deck != null && !outgoingEof && outBuffer != null) {
                            if (!readFullyOrPad(deck.stream, outBuffer, mixBytes)) {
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
                            if (isV2 && !incomingTrimLatched && activeDjSettings.autoGainMatch &&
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
                            for (f in 0 until mixFrames) {
                                val sIdx0 = f * 2
                                val sIdx1 = sIdx0 + 1
                                var l = inF[sIdx0] + (if (deck != null) outF[sIdx0] else 0f)
                                var r = inF[sIdx1] + (if (deck != null) outF[sIdx1] else 0f)
                                if (isV2) {
                                    l = DjDspProcessor.applyLimiter(l, limMode, limCeil)
                                    r = DjDspProcessor.applyLimiter(r, limMode, limCeil)
                                }
                                bassMeter.processMonoSample(0.5f * (l + r))
                                if (curEq.enabled) {
                                    l = eqProcessor.processSample(l, 0)
                                    r = eqProcessor.processSample(r, 1)
                                }
                                writeS16LeSample(buffer, sIdx0 * 2, l * gain)
                                writeS16LeSample(buffer, sIdx1 * 2, r * gain)
                            }
                        } else {
                            for (f in 0 until mixFrames) {
                                val fp = ((totalFramesWritten + f).toFloat() / fadeInFrames.toFloat()).coerceIn(0f, 1f)
                                val outScale = 1f - fp
                                val inScale = fp
                                val sIdx0 = f * 2
                                val sIdx1 = sIdx0 + 1
                                var l = inF[sIdx0] * inScale + (if (deck != null) outF[sIdx0] * outScale else 0f)
                                var r = inF[sIdx1] * inScale + (if (deck != null) outF[sIdx1] * outScale else 0f)
                                bassMeter.processMonoSample(0.5f * (l + r))
                                if (curEq.enabled) {
                                    l = eqProcessor.processSample(l, 0)
                                    r = eqProcessor.processSample(r, 1)
                                }
                                writeS16LeSample(buffer, sIdx0 * 2, l * gain)
                                writeS16LeSample(buffer, sIdx1 * 2, r * gain)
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
                                bassMeter = bassMeter,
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
                                deckToClose.closeAndDestroy()
                            }
                            activeOutgoing = null
                            if (generation.get() == gen) {
                                DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
                            }
                        }
                    } else {
                        bassMeter.processPcm16Le(buffer, aligned)
                        if (curEq.enabled || gain < 0.999f) {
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
                }

                val now = System.currentTimeMillis()
                if (now - lastPosEmit >= 200L) {
                    lastPosEmit = now
                    val pos = startSec + (totalBytesWritten.toFloat() / (sampleRate * bytesPerFrame))
                    _state.update { if (it.playbackInstanceId != gen) it else it.copy(positionSec = pos, bufferedPositionSec = pos) }
                }
            }

            if (generation.get() == gen && !released.get()) {
                line.drain()
                BassMeterBus.reset()
                val exitCode = runCatching { proc.waitFor() }.getOrDefault(0)
                if (totalBytesWritten == 0L && exitCode != 0) {
                    _state.update { if (it.playbackInstanceId != gen) it else it.copy(status = PlaybackStatus.Error, error = "Ошибка декодирования аудио", buffering = false) }
                } else {
                    val endPos = startSec + (totalBytesWritten.toFloat() / (sampleRate * bytesPerFrame))
                    _state.update { if (it.playbackInstanceId != gen) it else it.copy(status = PlaybackStatus.Ended, positionSec = endPos, buffering = false) }
                }
            }
        } catch (e: Exception) {
            if (generation.get() == gen && !released.get()) {
                _state.update { if (it.playbackInstanceId != gen) it else it.copy(status = PlaybackStatus.Error, error = e.message ?: "Ошибка аудиоплеера", buffering = false) }
            }
        } finally {
            activeOutgoing?.let { deckToClose ->
                synchronized(deckLock) {
                    if (outgoingDeck === deckToClose) outgoingDeck = null
                }
                deckToClose.closeAndDestroy()
            }
            if (fadeInFrames > 0L && generation.get() == gen) {
                DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
            }
            runCatching { line?.stop() }
            runCatching { line?.close() }
            if (streamHandle != null && !streamHandle.detached.get()) {
                runCatching { streamHandle.stream.close() }
                runCatching { streamHandle.process.destroyForcibly() }
            }
            if (activeLine === line) activeLine = null
            synchronized(deckLock) {
                if (activeStream === streamHandle) activeStream = null
            }
        }
    }

    private fun readFullyOrPad(stream: InputStream, dst: ByteArray, length: Int): Boolean {
        var offset = 0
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
        bassMeter: BassMeter,
        eq: AudioEqProcessor,
        eqEnabled: Boolean,
        gain: Float,
    ) {
        var i = startOffset
        while (i + 3 < endOffset) {
            var l = (((buf[i + 1].toInt()) shl 8) or (buf[i].toInt() and 0xFF)) / 32768f
            var r = (((buf[i + 3].toInt()) shl 8) or (buf[i + 2].toInt() and 0xFF)) / 32768f
            bassMeter.processMonoSample(0.5f * (l + r))
            if (eqEnabled) {
                l = eq.processSample(l, 0)
                r = eq.processSample(r, 1)
            }
            writeS16LeSample(buf, i, l * gain)
            writeS16LeSample(buf, i + 2, r * gain)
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
        while (i + 1 < length) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            var sample = ((hi shl 8) or lo) / 32768f
            if (eqEnabled) {
                sample = eq.processSample(sample, ch)
            }
            sample *= gain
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

    private fun teardownActive(keepOutgoingDeck: Boolean = false) {
        BassMeterBus.reset()
        if (!keepOutgoingDeck) {
            DjTelemetryBus.onTransitionState(active = false, progress = 0f, style = null)
            synchronized(deckLock) {
                closeOutgoingDeckLocked()
            }
        }
        pauseLock.withLock {
            pauseCondition.signalAll()
        }
        runCatching { activeLine?.stop() }
        runCatching { activeLine?.flush() }
        runCatching { activeLine?.close() }
        activeLine = null
        val streamHandle = synchronized(deckLock) {
            val cur = activeStream
            activeStream = null
            cur
        }
        if (streamHandle != null && !streamHandle.detached.get()) {
            runCatching { streamHandle.stream.close() }
            runCatching { streamHandle.process.destroyForcibly() }
        }
        workerThread?.interrupt()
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
        if (!hasAnchor || queue.isEmpty()) return 10L
        val elapsedSec = ((nowNanos - anchorWallNanos) / 1_000_000_000.0).coerceIn(0.0, 0.5)
        val effectivePts = anchorPtsSec + elapsedSec + leadSec
        val deltaMs = ((queue.first().ptsSec - effectivePts) * 1000.0).toLong()
        return deltaMs.coerceIn(1L, 12L)
    }
}
