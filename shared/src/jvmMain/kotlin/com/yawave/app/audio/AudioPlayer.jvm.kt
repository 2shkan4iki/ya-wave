package com.yawave.app.audio

import java.io.BufferedReader
import java.io.BufferedWriter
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
        if (released.get()) return
        clearPreload()
        val myLoadSeq = loadSeq.incrementAndGet()
        finishOutgoingCrossfade()
        cancelFadeIn()
        pausedForCache = false
        val fadeSec = durationSec.coerceIn(0.5f, 12f)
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
            positionSec = 0f,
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
            fadeInGainFactor = 0.01f
            applyGainLocked()
            applyEqLocked(extraFilter = if (djMode) "highpass=f=250" else null)
            sendCommand("set_property", "replaygain", if (normalizeVolume) "track" else "no")
            sendCommand("set_property", "pause", if (expectFlac || !desiredPlaying) true else false)
            sendCommand("playlist-clear")
            sendCommand("loadfile", url, "replace")

            val thread = Thread({
                val steps = (fadeSec * 20f).toInt().coerceIn(10, 240)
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
                        if (released.get() || writer == null || fadeInGen != myFadeGen || fadeInPaused || !desiredPlaying) return@execute
                        applyGainLocked()
                        applyEqLocked()
                    }
                }
            }, "yawave-mpv-fadein-$myFadeGen").apply { isDaemon = true }
            fadeInThread = thread
            thread.start()
        }
    }

    private fun cancelFadeIn() {
        fadeInGen++
        fadeInPaused = false
        fadeInThread?.interrupt()
        fadeInThread = null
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
            val db = 20.0 * kotlin.math.log10(g.toDouble())
            sendOutgoingCommand(session, """{"command":["set_property","volume-gain",$db]}""")
        }
    }

    private fun applyOutgoingGainIfActive() {
        val session = synchronized(outgoingFadeLock) { outgoingFade } ?: return
        applyOutgoingGain(session)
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
                val steps = (fadeSec * 20f).toInt().coerceIn(10, 240)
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
            }
        }
    }

    override fun seekTo(positionSec: Float) {
        if (released.get()) return
        val clamped = positionSec.coerceAtLeast(0f)
        lastSeekAtMs = System.currentTimeMillis()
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
            applyEqLocked()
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
        return (loudness.gainFor(volume) * factor).coerceIn(0f, 1f)
    }

    private fun applyGainLocked() {
        val gain = effectiveGain(fadeInGainFactor)
        val effectiveMuted = muted || gain <= 0.0001f
        sendCommand("set_property", "volume", 100.0)
        sendCommand("set_property", "mute", effectiveMuted)
        if (!effectiveMuted) {
            val db = 20.0 * kotlin.math.log10(gain.toDouble())
            sendCommand("set_property", "volume-gain", db)
        }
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
        beatCaptureEnabled = BassMeterBus.captureEnabled
        val graph = if (beatCaptureEnabled) {
            if (prefix.isEmpty()) MPV_BEAT_TAP_FILTER else "$prefix,$MPV_BEAT_TAP_FILTER"
        } else {
            beatTimeline.reset()
            BassMeterBus.clearPcmTap()
            prefix
        }
        beatResetPending.set(true)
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
    private var activeProcess: Process? = null

    @Volatile
    private var activeLine: SourceDataLine? = null

    @Volatile
    private var workerThread: Thread? = null

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        if (released.get()) return
        currentUrl = url
        currentUserAgent = userAgent
        paused = !autoPlay
        startStream(url, userAgent, startSec = 0f, autoPlay = autoPlay)
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        if (released.get()) return
        currentUrl = url
        currentUserAgent = userAgent
        paused = false
        val fadeSec = durationSec.coerceIn(0.5f, 12f)
        startStream(url, userAgent, startSec = 0f, autoPlay = true, fadeInSec = fadeSec, djMode = djMode)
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
        teardownActive()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = generation.get())
    }

    override fun seekTo(positionSec: Float) {
        if (released.get() || currentUrl.isEmpty()) return
        val target = positionSec.coerceAtLeast(0f)
        val shouldPlay = !paused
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
        teardownActive()
    }

    private fun startStream(
        url: String,
        userAgent: String,
        startSec: Float,
        autoPlay: Boolean,
        fadeInSec: Float = 0f,
        djMode: Boolean = false,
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
            runStream(gen, url, userAgent, startSec, fadeInSec, djMode)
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
    ) {
        val sampleRate = 48_000f
        val channels = 2
        val bytesPerFrame = channels * 2
        val format = AudioFormat(sampleRate, 16, channels, true, false)

        var proc: Process? = null
        var line: SourceDataLine? = null
        try {
            val cmd = ffmpegAudioCommand(executable, url, userAgent, startSec, normalizeVolume)
            proc = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            activeProcess = proc

            val info = DataLine.Info(SourceDataLine::class.java, format)
            line = (AudioSystem.getLine(info) as SourceDataLine).apply {
                open(format, 16_384)
                if (!paused) start()
            }
            activeLine = line
            labelWindowsAudioSession()

            val input = proc.inputStream
            val buffer = ByteArray(4096)
            val eqProcessor = AudioEqProcessor(sampleRate = sampleRate, channels = channels)
            val bassMeter = BassMeter(sampleRate = sampleRate, channels = channels)
            val crossover = if (djMode && fadeInSec > 0f) ThreeBandCrossover(sampleRate.toDouble(), channels) else null
            val fadeInFrames = (fadeInSec * sampleRate).toLong().coerceAtLeast(0L)
            var totalFramesWritten = 0L
            var totalBytesWritten = 0L
            var started = false
            var lastPosEmit = 0L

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
                    bassMeter.processPcm16Le(buffer, aligned)
                }
                val curEq = eqSettings
                eqProcessor.update(curEq)
                val gain = if (muted) 0f else loudness.gainFor(volume)
                val inFade = fadeInFrames > 0L && totalFramesWritten < fadeInFrames
                if (curEq.enabled || gain < 0.999f || inFade) {
                    processPcm16Le(
                        buf = buffer,
                        length = aligned,
                        eq = eqProcessor,
                        eqEnabled = curEq.enabled,
                        gain = gain,
                        crossover = crossover,
                        fadeStartFrame = totalFramesWritten,
                        fadeTotalFrames = fadeInFrames,
                    )
                }
                if (aligned > 0) {
                    line.write(buffer, 0, aligned)
                    totalBytesWritten += aligned
                    totalFramesWritten += (aligned / bytesPerFrame)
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
            runCatching { line?.stop() }
            runCatching { line?.close() }
            runCatching { proc?.destroyForcibly() }
            if (activeLine === line) activeLine = null
            if (activeProcess === proc) activeProcess = null
        }
    }

    private fun processPcm16Le(
        buf: ByteArray,
        length: Int,
        eq: AudioEqProcessor,
        eqEnabled: Boolean,
        gain: Float,
        crossover: ThreeBandCrossover? = null,
        fadeStartFrame: Long = 0L,
        fadeTotalFrames: Long = 0L,
    ) {
        var i = 0
        var ch = 0
        var frameIdx = fadeStartFrame
        while (i + 1 < length) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            var sample = ((hi shl 8) or lo) / 32768f
            if (eqEnabled) {
                sample = eq.processSample(sample, ch)
            }
            if (fadeTotalFrames > 0L && frameIdx < fadeTotalFrames) {
                val p = (frameIdx.toFloat() / fadeTotalFrames.toFloat()).coerceIn(0f, 1f)
                sample = if (crossover != null) {
                    val (loG, midG, hiG) = DjCrossover.incomingGains(p)
                    crossover.process(ch, sample, loG, midG, hiG)
                } else {
                    sample * p
                }
            }
            sample *= gain
            val scaled = (sample * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buf[i] = (scaled and 0xFF).toByte()
            buf[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            if (ch == 1) frameIdx++
            ch = (ch + 1) and 1
            i += 2
        }
    }

    private fun teardownActive() {
        BassMeterBus.reset()
        pauseLock.withLock {
            pauseCondition.signalAll()
        }
        runCatching { activeLine?.stop() }
        runCatching { activeLine?.flush() }
        runCatching { activeLine?.close() }
        activeLine = null
        runCatching { activeProcess?.destroyForcibly() }
        activeProcess = null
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
