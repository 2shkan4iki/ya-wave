package com.yawave.app.audio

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
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

actual fun createAudioPlayer(): AudioPlayer {
    val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
    if (!isWindows && isExecutableAvailable("mpv")) {
        return MpvAudioPlayer()
    }
    if (isExecutableAvailable("ffmpeg")) {
        return FfmpegAudioPlayer()
    }
    return UnavailableAudioPlayer()
}

private fun isExecutableAvailable(name: String): Boolean {
    val candidates = mutableListOf(name)
    if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
        candidates.add("$name.exe")
    }
    val pathEnv = System.getenv("PATH").orEmpty()
    for (dir in pathEnv.split(File.pathSeparatorChar)) {
        if (dir.isBlank()) continue
        for (bin in candidates) {
            val f = File(dir, bin)
            if (f.isFile && f.canExecute()) return true
        }
    }
    val extraDirs = listOf("/usr/bin", "/usr/local/bin", "/opt/homebrew/bin")
    for (dir in extraDirs) {
        for (bin in candidates) {
            val f = File(dir, bin)
            if (f.isFile && f.canExecute()) return true
        }
    }
    return false
}

/**
 * Audio player backed by `mpv` over a Unix JSON IPC socket.
 * Supports FLAC, MP4-wrapped FLAC, MP3, AAC, HE-AAC, instant seeking, and smooth volume.
 */
internal class MpvAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val commandExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "yawave-mpv-cmd").apply { isDaemon = true }
    }
    private val released = AtomicBoolean(false)
    private val requestId = AtomicInteger(1)

    @Volatile
    private var volume: Float = 0.8f

    @Volatile
    private var loudness: AudioLoudness = AudioLoudness.Square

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

    private val shutdownHook = Thread {
        runCatching { destroyProcess() }
    }

    init {
        runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        if (released.get()) return
        desiredPlaying = autoPlay
        awaitingFileLoaded = true
        expectFlacForCurrent = expectFlac
        flacVerified = !expectFlac
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = 0f,
            durationSec = 0f,
            audioCodec = "",
        )
        commandExecutor.execute {
            if (released.get()) return@execute
            if (!ensureStarted()) {
                _state.value = AudioPlaybackState(
                    status = PlaybackStatus.Error,
                    error = "Не удалось запустить аудиодвижок mpv",
                )
                return@execute
            }
            if (userAgent.isNotEmpty()) {
                sendCommand("set_property", "user-agent", userAgent)
            }
            applyGainLocked()
            applyEqLocked()
            // Keep paused while expecting FLAC until the actual codec is verified
            sendCommand("set_property", "pause", if (expectFlac) true else !autoPlay)
            sendCommand("loadfile", url, "replace")
        }
    }

    override fun play() {
        if (released.get()) return
        desiredPlaying = true
        commandExecutor.execute {
            if (released.get()) return@execute
            if (writer == null) return@execute
            if (_state.value.status == PlaybackStatus.Ended) {
                sendCommand("seek", 0.0, "absolute")
            }
            sendCommand("set_property", "pause", false)
            _state.update { cur ->
                if (cur.status == PlaybackStatus.Paused || cur.status == PlaybackStatus.Ended) {
                    cur.copy(status = PlaybackStatus.Playing)
                } else {
                    cur
                }
            }
        }
    }

    override fun pause() {
        if (released.get()) return
        desiredPlaying = false
        commandExecutor.execute {
            if (released.get()) return@execute
            if (writer == null) return@execute
            sendCommand("set_property", "pause", true)
            _state.update { cur ->
                if (cur.status == PlaybackStatus.Playing) {
                    cur.copy(status = PlaybackStatus.Paused)
                } else {
                    cur
                }
            }
        }
    }

    override fun stop() {
        if (released.get()) return
        desiredPlaying = false
        awaitingFileLoaded = false
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
        commandExecutor.execute {
            if (released.get()) return@execute
            if (writer != null) {
                sendCommand("stop")
            }
        }
    }

    override fun seekTo(positionSec: Float) {
        if (released.get()) return
        val clamped = positionSec.coerceAtLeast(0f)
        lastSeekAtMs = System.currentTimeMillis()
        _state.update { it.copy(positionSec = clamped) }
        commandExecutor.execute {
            if (released.get()) return@execute
            if (writer == null) return@execute
            sendCommand("seek", clamped.toDouble(), "absolute")
        }
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        if (released.get()) return
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
        }
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        if (released.get()) return
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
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
        commandExecutor.execute {
            if (released.get() || writer == null) return@execute
            applyGainLocked()
        }
    }

    private fun applyGainLocked() {
        val gain = loudness.gainFor(volume)
        val effectiveMuted = muted || gain <= 0.0001f
        sendCommand("set_property", "volume", 100.0)
        sendCommand("set_property", "mute", effectiveMuted)
        if (!effectiveMuted) {
            sendCommand("set_property", "volume-gain", loudness.gainDbFor(volume))
        }
    }

    private fun applyEqLocked() {
        val eq = eqSettings
        if (!eq.enabled) {
            sendCommand("af", "clr", "")
            return
        }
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
        sendCommand("af", "set", "lavfi=[${parts.joinToString(",")}]")
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        commandExecutor.execute {
            runCatching { sendCommand("quit") }
            destroyProcess()
        }
        commandExecutor.shutdown()
    }

    private fun ensureStarted(): Boolean {
        val p = process
        if (p != null && p.isAlive && writer != null) {
            return true
        }
        destroyProcess()

        val sock = Path.of(
            System.getProperty("java.io.tmpdir", "/tmp"),
            "yawave-mpv-${UUID.randomUUID()}.sock",
        )
        runCatching { Files.deleteIfExists(sock) }
        socketPath = sock

        val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
        val cmd = mutableListOf(
            "mpv",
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
            "--demuxer-max-bytes=64MiB",
            "--input-ipc-server=$sock",
        )
        if (isLinux) {
            cmd.add("--ao=alsa,pipewire,pulse")
        }
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        val started = runCatching { pb.start() }.getOrNull() ?: return false
        process = started

        // Drain stdout/stderr so process buffer never blocks
        Thread({
            runCatching {
                started.inputStream.bufferedReader().use { r ->
                    while (r.readLine() != null) {
                        // discard mpv terminal output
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

        channel = sockChannel
        writer = BufferedWriter(OutputStreamWriter(Channels.newOutputStream(sockChannel), StandardCharsets.UTF_8))

        val reader = BufferedReader(InputStreamReader(Channels.newInputStream(sockChannel), StandardCharsets.UTF_8))
        readerThread = Thread({
            readIpcLoop(reader)
        }, "yawave-mpv-ipc").apply {
            isDaemon = true
            start()
        }

        sendCommand("observe_property", 1, "time-pos")
        sendCommand("observe_property", 2, "duration")
        sendCommand("observe_property", 3, "pause")
        sendCommand("observe_property", 4, "eof-reached")
        sendCommand("observe_property", 5, "audio-codec-name")
        applyGainLocked()
        applyEqLocked()
        return true
    }

    private fun readIpcLoop(reader: BufferedReader) {
        try {
            while (!released.get()) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                handleEvent(obj)
            }
        } catch (_: Exception) {
            // Socket closed on stop/release
        }
    }

    private fun handleEvent(obj: JsonObject) {
        val event = obj["event"]?.jsonPrimitive?.content ?: return
        when (event) {
            "start-file" -> {
                _state.update { it.copy(status = PlaybackStatus.Loading, positionSec = 0f, error = null) }
            }

            "file-loaded" -> {
                awaitingFileLoaded = false
                if (!expectFlacForCurrent || flacVerified) {
                    val nextStatus = if (desiredPlaying && !mpvPaused) PlaybackStatus.Playing else if (desiredPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                    _state.update { it.copy(status = nextStatus, error = null) }
                }
            }

            "property-change" -> {
                val name = obj["name"]?.jsonPrimitive?.content ?: return
                val data = obj["data"]
                when (name) {
                    "audio-codec-name" -> {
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
                                        if (!released.get() && writer != null) {
                                            sendCommand("set_property", "pause", false)
                                        }
                                    }
                                }
                            } else {
                                awaitingFileLoaded = false
                                expectFlacForCurrent = false
                                commandExecutor.execute {
                                    if (!released.get() && writer != null) {
                                        sendCommand("stop")
                                    }
                                }
                                _state.value = AudioPlaybackState(
                                    status = PlaybackStatus.Error,
                                    audioCodec = codec,
                                    error = "Вместо FLAC получен кодек $codec",
                                )
                            }
                        } else {
                            _state.update { it.copy(audioCodec = codec) }
                        }
                    }

                    "time-pos" -> {
                        if (awaitingFileLoaded) return
                        if (System.currentTimeMillis() - lastSeekAtMs < 180L) return
                        val sec = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: return
                        if (sec >= 0f) {
                            _state.update { cur ->
                                cur.copy(positionSec = sec)
                            }
                        }
                    }

                    "duration" -> {
                        val dur = data?.jsonPrimitive?.doubleOrNull?.toFloat() ?: return
                        if (dur > 0f) {
                            _state.update { cur -> cur.copy(durationSec = dur) }
                        }
                    }

                    "pause" -> {
                        val paused = data?.jsonPrimitive?.booleanOrNull ?: return
                        mpvPaused = paused
                        if (awaitingFileLoaded) return
                        _state.update { cur ->
                            if (cur.status == PlaybackStatus.Ended || cur.status == PlaybackStatus.Idle || cur.status == PlaybackStatus.Error) {
                                cur
                            } else {
                                cur.copy(status = if (paused) PlaybackStatus.Paused else PlaybackStatus.Playing)
                            }
                        }
                    }

                    "eof-reached" -> {
                        val eof = data?.jsonPrimitive?.booleanOrNull ?: return
                        if (awaitingFileLoaded) return
                        if (eof) {
                            _state.update { cur ->
                                cur.copy(
                                    status = PlaybackStatus.Ended,
                                    positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                                )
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
                val reason = obj["reason"]?.jsonPrimitive?.content ?: return
                when (reason) {
                    "error" -> {
                        awaitingFileLoaded = false
                        val fileError = obj["file_error"]?.jsonPrimitive?.content ?: "Ошибка воспроизведения"
                        _state.update { it.copy(status = PlaybackStatus.Error, error = fileError) }
                    }
                    "eof" -> {
                        if (!awaitingFileLoaded) {
                            _state.update { cur ->
                                cur.copy(
                                    status = PlaybackStatus.Ended,
                                    positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                                )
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
}

/**
 * Fallback audio player backed by `ffmpeg` and `javax.sound.sampled.SourceDataLine`.
 */
internal class FfmpegAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val generation = AtomicLong(0L)
    private val released = AtomicBoolean(false)
    private val pauseLock = Object()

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

    override fun play() {
        if (released.get()) return
        if (_state.value.status == PlaybackStatus.Ended && currentUrl.isNotEmpty()) {
            startStream(currentUrl, currentUserAgent, startSec = 0f, autoPlay = true)
            return
        }
        synchronized(pauseLock) {
            paused = false
            activeLine?.start()
            pauseLock.notifyAll()
        }
        _state.update { if (it.status == PlaybackStatus.Paused) it.copy(status = PlaybackStatus.Playing) else it }
    }

    override fun pause() {
        if (released.get()) return
        synchronized(pauseLock) {
            paused = true
            activeLine?.stop()
        }
        _state.update { if (it.status == PlaybackStatus.Playing) it.copy(status = PlaybackStatus.Paused) else it }
    }

    override fun stop() {
        generation.incrementAndGet()
        teardownActive()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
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

    private fun startStream(url: String, userAgent: String, startSec: Float, autoPlay: Boolean) {
        val gen = generation.incrementAndGet()
        teardownActive()
        paused = !autoPlay
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = startSec,
        )

        val thread = Thread({
            runStream(gen, url, userAgent, startSec)
        }, "yawave-ffmpeg-$gen").apply {
            isDaemon = true
        }
        workerThread = thread
        thread.start()
    }

    private fun runStream(gen: Long, url: String, userAgent: String, startSec: Float) {
        val sampleRate = 48_000f
        val channels = 2
        val bytesPerFrame = channels * 2
        val format = AudioFormat(sampleRate, 16, channels, true, false)

        var proc: Process? = null
        var line: SourceDataLine? = null
        try {
            val cmd = mutableListOf("ffmpeg", "-nostdin", "-loglevel", "error")
            if (userAgent.isNotEmpty()) {
                cmd += listOf("-user_agent", userAgent)
            }
            if (startSec > 0.05f) {
                cmd += listOf("-ss", startSec.toString())
            }
            cmd += listOf(
                "-i", url,
                "-af", "aresample=resampler=soxr:precision=28",
                "-f", "s16le",
                "-acodec", "pcm_s16le",
                "-ar", "48000",
                "-ac", "2",
                "pipe:1",
            )
            proc = ProcessBuilder(cmd).start()
            activeProcess = proc

            val info = DataLine.Info(SourceDataLine::class.java, format)
            line = (AudioSystem.getLine(info) as SourceDataLine).apply {
                open(format, 65_536)
                if (!paused) start()
            }
            activeLine = line

            val input = proc.inputStream
            val buffer = ByteArray(4096)
            val eqProcessor = AudioEqProcessor(sampleRate = sampleRate, channels = channels)
            var totalBytesWritten = 0L
            var started = false
            var lastPosEmit = 0L

            while (generation.get() == gen && !released.get()) {
                synchronized(pauseLock) {
                    while (paused && generation.get() == gen && !released.get()) {
                        pauseLock.wait(200L)
                    }
                }
                if (generation.get() != gen || released.get()) break

                val read = input.read(buffer)
                if (read <= 0) break

                if (!started) {
                    started = true
                    _state.update {
                        it.copy(status = if (paused) PlaybackStatus.Paused else PlaybackStatus.Playing)
                    }
                }

                val curEq = eqSettings
                eqProcessor.update(curEq)
                val gain = if (muted) 0f else loudness.gainFor(volume)
                if (curEq.enabled || gain < 0.999f) {
                    processPcm16Le(buffer, read, eqProcessor, curEq.enabled, gain)
                }

                val aligned = read - (read % bytesPerFrame)
                if (aligned > 0) {
                    line.write(buffer, 0, aligned)
                    totalBytesWritten += aligned
                }

                val now = System.currentTimeMillis()
                if (now - lastPosEmit >= 200L) {
                    lastPosEmit = now
                    val pos = startSec + (totalBytesWritten.toFloat() / (sampleRate * bytesPerFrame))
                    _state.update { it.copy(positionSec = pos) }
                }
            }

            if (generation.get() == gen && !released.get()) {
                line.drain()
                val exitCode = runCatching { proc.waitFor() }.getOrDefault(0)
                if (totalBytesWritten == 0L && exitCode != 0) {
                    _state.update { it.copy(status = PlaybackStatus.Error, error = "Ошибка декодирования аудио") }
                } else {
                    val endPos = startSec + (totalBytesWritten.toFloat() / (sampleRate * bytesPerFrame))
                    _state.update { it.copy(status = PlaybackStatus.Ended, positionSec = endPos) }
                }
            }
        } catch (e: Exception) {
            if (generation.get() == gen && !released.get()) {
                _state.update { it.copy(status = PlaybackStatus.Error, error = e.message ?: "Ошибка аудиоплеера") }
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

    private fun teardownActive() {
        synchronized(pauseLock) {
            pauseLock.notifyAll()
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

private class UnavailableAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Error,
            error = "Не найден системный аудиодвижок mpv или ffmpeg",
        )
    }

    override fun play() = Unit
    override fun pause() = Unit
    override fun stop() {
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
    }
    override fun seekTo(positionSec: Float) = Unit
    override fun setVolume(volume: Float) = Unit
    override fun setMuted(muted: Boolean) = Unit
    override fun release() = Unit
}
