@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.audio

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionRouteSharingPolicyLongFormAudio
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMutableAudioMix
import platform.AVFoundation.AVMutableAudioMixInputParameters
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerItemTrack
import platform.AVFoundation.AVPlayerStatusFailed
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.allowsExternalPlayback
import platform.AVFoundation.asset
import platform.AVFoundation.audioMix
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.mediaType
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.tracks
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.volume
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.kAudioFormatFlagIsAlignedHigh
import platform.CoreAudioTypes.kAudioFormatFlagIsFloat
import platform.CoreAudioTypes.kAudioFormatFlagIsNonInterleaved
import platform.CoreAudioTypes.kAudioFormatFlagIsSignedInteger
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.MediaToolbox.MTAudioProcessingTapCallbacks
import platform.MediaToolbox.MTAudioProcessingTapCreate
import platform.MediaToolbox.MTAudioProcessingTapGetSourceAudio
import platform.MediaToolbox.MTAudioProcessingTapGetStorage
import platform.MediaToolbox.MTAudioProcessingTapRef
import platform.MediaToolbox.MTAudioProcessingTapRefVar
import platform.MediaToolbox.kMTAudioProcessingTapCallbacksVersion_0
import platform.MediaToolbox.kMTAudioProcessingTapCreationFlag_PostEffects
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.darwin.NSObjectProtocol

actual fun createAudioPlayer(): AudioPlayer = IosAudioPlayer()

internal class IosAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val httpClient by lazy { HttpClient() }
    private var player: AVPlayer? = null
    private var endObserver: NSObjectProtocol? = null
    private var failedObserver: NSObjectProtocol? = null
    private var interruptionObserver: NSObjectProtocol? = null
    private var routeChangeObserver: NSObjectProtocol? = null
    private var positionJob: Job? = null
    private var prepareJob: Job? = null
    private var loadGeneration: Long = 0L
    private var audioTapAttachedGen: Long = -1L
    private var audioTapAttachAttempts: Int = 0
    private var activeTapState: IosAudioTapState? = null
    private var outgoingPlayer: AVPlayer? = null
    private var outgoingTapState: IosAudioTapState? = null
    private var crossfadeJob: Job? = null
    private var incomingFadeFactor: Float = 1f
    private var incomingDjMode: Boolean = false
    private var eqSettings: AudioEqSettings = AudioEqSettings()
    private var currentLoadUrl: String? = null
    private var currentUserAgent: String = ""
    private var currentExpectFlac: Boolean = false
    private var currentDetectedFormat: DetectedAudioFormat? = null
    private var fallbackDownloadAttempted: Boolean = false
    private var lastTempFilePath: String? = null
    private var desiredPlaying: Boolean = false
    private var wasPlayingBeforeInterruption: Boolean = false
    private var volume: Float = 0.8f
    private var loudness: AudioLoudness = AudioLoudness.Square
    private var muted: Boolean = false

    private val streamCacheDir: String? by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(
            NSCachesDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: return@lazy null
        val dir = "$caches/ya-wave-stream-cache"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        dir
    }

    init {
        configureAudioSession()
        registerSessionObservers()
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        cancelOutgoingCrossfade()
        loadInternal(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
        )
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        val prevPlayer = player
        if (prevPlayer == null || prevPlayer.currentItem == null) {
            load(url = url, userAgent = userAgent, autoPlay = true, expectFlac = expectFlac)
            return
        }
        cancelOutgoingCrossfade()
        prepareJob?.cancel()
        prepareJob = null
        clearItemObservers()

        val prevTap = activeTapState
        prevTap?.publishBeat = false
        outgoingPlayer = prevPlayer
        outgoingTapState = prevTap
        player = null
        activeTapState = null

        val fadeSec = durationSec.coerceIn(0.5f, 12f)
        incomingDjMode = djMode
        incomingFadeFactor = 0f
        if (djMode) {
            prevTap?.setCrossoverGains(1f, 1f, 1f)
        }

        val gen = loadInternal(
            url = url,
            userAgent = userAgent,
            autoPlay = true,
            expectFlac = expectFlac,
            probeTimeoutMs = 800L,
        )
        startCrossfadeRamp(gen = gen, fadeSec = fadeSec, djMode = djMode)
    }

    private fun loadInternal(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        probeTimeoutMs: Long = 1_500L,
    ): Long {
        val gen = ++loadGeneration
        prepareJob?.cancel()
        prepareJob = null
        clearItemObservers()
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        wasPlayingBeforeInterruption = false
        desiredPlaying = autoPlay
        currentLoadUrl = url
        currentUserAgent = userAgent
        currentExpectFlac = expectFlac
        currentDetectedFormat = null
        fallbackDownloadAttempted = false

        val isLocalPath = url.startsWith("/") || url.startsWith("file://", ignoreCase = true)
        val nsUrl = if (url.startsWith("/")) {
            NSURL.fileURLWithPath(url)
        } else {
            NSURL.URLWithString(url)
        }
        if (nsUrl == null) {
            _state.value = AudioPlaybackState(status = PlaybackStatus.Error, error = "Некорректная ссылка на аудио")
            return gen
        }

        configureAudioSession()
        _state.value = AudioPlaybackState(status = PlaybackStatus.Loading, positionSec = 0f, durationSec = 0f)

        val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
        if (!isRemote || hasRecognizedAudioExtension(url)) {
            attachAndStartItem(
                gen = gen,
                nsUrl = nsUrl,
                userAgent = if (isRemote) userAgent else "",
                overrideMimeType = null,
                autoPlay = autoPlay,
            )
            return gen
        }

        // Extensionless remote URL (e.g. FckCensorData raw.githubusercontent.com/tracks/<id>
        // served with Content-Type: application/octet-stream). Probe headers & magic bytes so
        // AVURLAsset receives an explicit audio MIME type instead of failing with "Cannot Open".
        player?.pause()
        prepareJob = scope.launch {
            val probed = probeRemoteFormat(url, userAgent, expectFlac, probeTimeoutMs)
            if (gen != loadGeneration) return@launch
            currentDetectedFormat = probed
            attachAndStartItem(
                gen = gen,
                nsUrl = nsUrl,
                userAgent = userAgent,
                overrideMimeType = probed?.mimeType,
                autoPlay = desiredPlaying,
            )
        }
        return gen
    }

    private fun startCrossfadeRamp(gen: Long, fadeSec: Float, djMode: Boolean) {
        crossfadeJob?.cancel()
        crossfadeJob = scope.launch {
            // Wait briefly for the incoming stream item to become ReadyToPlay so we don't fade out into silence.
            var waitedMs = 0L
            while (isActive && gen == loadGeneration && waitedMs < 4_000L) {
                val item = player?.currentItem
                if (item != null && item.status == AVPlayerItemStatusReadyToPlay) {
                    if (!djMode || audioTapAttachedGen == gen || waitedMs >= 400L) {
                        break
                    }
                }
                delay(40L)
                waitedMs += 40L
            }
            if (!isActive || gen != loadGeneration) return@launch

            if (djMode) {
                val (inLo, inMid, inHi) = DjCrossover.incomingGains(0f)
                activeTapState?.setCrossoverGains(inLo, inMid, inHi)
            }

            val stepMs = 40L
            val steps = ((fadeSec * 1000f) / stepMs).toInt().coerceIn(10, 300)
            for (step in 1..steps) {
                if (!isActive || gen != loadGeneration) return@launch
                delay(stepMs)
                if (!isActive || gen != loadGeneration) return@launch

                val p = step.toFloat() / steps.toFloat()
                val baseVol = if (muted) 0f else loudness.gainFor(volume)
                if (djMode) {
                    val (outLo, outMid, outHi) = DjCrossover.outgoingGains(p)
                    val (inLo, inMid, inHi) = DjCrossover.incomingGains(p)
                    val outTap = outgoingTapState
                    if (outTap != null && outTap.isPrepared) {
                        outTap.setCrossoverGains(outLo, outMid, outHi)
                        outgoingPlayer?.volume = baseVol
                    } else {
                        val outFactor = (0.35f * outLo + 0.35f * outMid + 0.30f * outHi).coerceIn(0f, 1f)
                        outgoingPlayer?.volume = baseVol * outFactor
                    }
                    val inTap = activeTapState
                    if (inTap != null && inTap.isPrepared) {
                        inTap.setCrossoverGains(inLo, inMid, inHi)
                        incomingFadeFactor = 1f
                    } else {
                        incomingFadeFactor = (0.35f * inLo + 0.35f * inMid + 0.30f * inHi).coerceIn(0f, 1f)
                    }
                    player?.volume = baseVol * incomingFadeFactor
                } else {
                    val outGain = kotlin.math.cos(p.toDouble() * kotlin.math.PI * 0.5).toFloat().coerceIn(0f, 1f)
                    val inGain = kotlin.math.sin(p.toDouble() * kotlin.math.PI * 0.5).toFloat().coerceIn(0f, 1f)
                    outgoingPlayer?.volume = baseVol * outGain
                    incomingFadeFactor = inGain
                    player?.volume = baseVol * incomingFadeFactor
                }
            }

            if (gen == loadGeneration) {
                activeTapState?.clearCrossover()
                incomingFadeFactor = 1f
                incomingDjMode = false
                player?.volume = if (muted) 0f else loudness.gainFor(volume)
                releaseOutgoingPlayer()
            }
        }
    }

    private fun cancelOutgoingCrossfade() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        incomingFadeFactor = 1f
        incomingDjMode = false
        activeTapState?.clearCrossover()
        releaseOutgoingPlayer()
        player?.volume = if (muted) 0f else loudness.gainFor(volume)
    }

    private fun releaseOutgoingPlayer() {
        outgoingTapState?.isActive = false
        outgoingTapState?.clearCrossover()
        outgoingTapState = null
        outgoingPlayer?.pause()
        outgoingPlayer?.replaceCurrentItemWithPlayerItem(null)
        outgoingPlayer = null
    }

    private fun attachAndStartItem(
        gen: Long,
        nsUrl: NSURL,
        userAgent: String,
        overrideMimeType: String?,
        autoPlay: Boolean,
    ) {
        if (gen != loadGeneration) return
        clearItemObservers()
        configureAudioSession()

        val options = buildMap<Any?, Any?> {
            if (userAgent.isNotBlank()) {
                put("AVURLAssetHTTPHeaderFieldsKey", mapOf("User-Agent" to userAgent))
            }
            if (!overrideMimeType.isNullOrBlank()) {
                put("AVURLAssetOverrideMIMETypeKey", overrideMimeType)
            }
        }
        val item = if (options.isNotEmpty()) {
            val asset = AVURLAsset.URLAssetWithURL(nsUrl, options = options)
            AVPlayerItem.playerItemWithAsset(asset)
        } else {
            AVPlayerItem.playerItemWithURL(nsUrl)
        }

        val avPlayer = player ?: AVPlayer().also {
            it.allowsExternalPlayback = true
            player = it
        }
        avPlayer.replaceCurrentItemWithPlayerItem(item)
        avPlayer.volume = if (muted) 0f else loudness.gainFor(volume) * incomingFadeFactor
        avPlayer.muted = muted

        if (attachBeatAudioTap(item)) {
            audioTapAttachedGen = gen
        } else {
            item.asset.loadValuesAsynchronouslyForKeys(listOf("tracks")) {
                scope.launch {
                    if (gen != loadGeneration || audioTapAttachedGen == gen) return@launch
                    if (player?.currentItem !== item) return@launch
                    if (attachBeatAudioTap(item)) {
                        audioTapAttachedGen = gen
                    }
                }
            }
        }

        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            if (gen != loadGeneration) return@addObserverForName
            desiredPlaying = false
            positionJob?.cancel()
            activeTapState?.isActive = false
            BassMeterBus.reset()
            _state.update { cur ->
                cur.copy(
                    status = PlaybackStatus.Ended,
                    positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                )
            }
        }

        failedObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemFailedToPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            if (gen != loadGeneration) return@addObserverForName
            val nsError = notification?.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError
            val errMsg = nsError?.localizedDescription ?: "Ошибка воспроизведения аудио"
            if (!tryFallbackDownload(gen, errMsg)) {
                reportError(errMsg)
            }
        }

        if (autoPlay) {
            avPlayer.play()
        } else {
            avPlayer.pause()
        }
        startPolling(gen)
    }

    private suspend fun probeRemoteFormat(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        timeoutMs: Long = 1_500L,
    ): DetectedAudioFormat? = withContext(Dispatchers.Default) {
        val fallback = if (expectFlac) {
            DetectedAudioFormat("audio/flac", "flac")
        } else {
            DetectedAudioFormat("audio/mpeg", "mp3")
        }
        val result = withTimeoutOrNull(timeoutMs) {
            runCatching {
                val resp = httpClient.get(url) {
                    header(HttpHeaders.Range, "bytes=0-15")
                    if (userAgent.isNotBlank()) {
                        header(HttpHeaders.UserAgent, userAgent)
                    }
                }
                if (!resp.status.isSuccess()) return@runCatching fallback
                val ct = resp.headers[HttpHeaders.ContentType]
                if (!isGenericBinaryContentType(ct)) {
                    return@runCatching null
                }
                val channel = resp.bodyAsChannel()
                val buf = ByteArray(16)
                var total = 0
                while (total < buf.size) {
                    val n = channel.readAvailable(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                channel.cancel(null)
                val bytes = if (total == buf.size) buf else buf.copyOf(total)
                detectAudioFormatFromMagic(bytes) ?: fallback
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                fallback
            }
        }
        result ?: fallback
    }

    private fun tryFallbackDownload(gen: Long, originalError: String): Boolean {
        if (gen != loadGeneration || fallbackDownloadAttempted) return false
        val remoteUrl = currentLoadUrl ?: return false
        if (!remoteUrl.startsWith("http://", ignoreCase = true) && !remoteUrl.startsWith("https://", ignoreCase = true)) {
            return false
        }

        fallbackDownloadAttempted = true
        clearItemObservers()
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        player?.pause()
        _state.update { it.copy(status = PlaybackStatus.Loading, error = null) }

        val ua = currentUserAgent
        val expectFlac = currentExpectFlac
        val prevFormat = currentDetectedFormat
        prepareJob?.cancel()
        prepareJob = scope.launch {
            val localPath = withContext(Dispatchers.Default) {
                downloadToTempAudioFile(remoteUrl, ua, expectFlac, prevFormat)
            }
            if (gen != loadGeneration) {
                if (localPath != null && localPath != lastTempFilePath) {
                    runCatching { NSFileManager.defaultManager.removeItemAtPath(localPath, error = null) }
                }
                return@launch
            }
            if (localPath != null) {
                val prevPath = lastTempFilePath
                if (prevPath != null && prevPath != localPath) {
                    runCatching { NSFileManager.defaultManager.removeItemAtPath(prevPath, error = null) }
                }
                lastTempFilePath = localPath
                attachAndStartItem(
                    gen = gen,
                    nsUrl = NSURL.fileURLWithPath(localPath),
                    userAgent = "",
                    overrideMimeType = null,
                    autoPlay = desiredPlaying,
                )
            } else {
                reportError(originalError)
            }
        }
        return true
    }

    private suspend fun downloadToTempAudioFile(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        hintedFormat: DetectedAudioFormat?,
    ): String? {
        val dir = streamCacheDir ?: return null
        val bytes = runCatching {
            val resp = httpClient.get(url) {
                if (userAgent.isNotBlank()) {
                    header(HttpHeaders.UserAgent, userAgent)
                }
            }
            if (!resp.status.isSuccess()) return@runCatching null
            resp.readRawBytes()
        }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null

        val fmt = detectAudioFormatFromMagic(bytes)
            ?: hintedFormat
            ?: if (expectFlac) DetectedAudioFormat("audio/flac", "flac") else DetectedAudioFormat("audio/mpeg", "mp3")
        val fileName = "stream_${url.hashCode().toUInt().toString(16)}.${fmt.extension}"
        val targetPath = "$dir/$fileName"

        val nsData = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        if (!nsData.writeToFile(targetPath, atomically = true)) return null
        return targetPath
    }

    override fun play() {
        val avPlayer = player
        val item = avPlayer?.currentItem
        if (avPlayer == null || item == null) {
            if (prepareJob?.isActive == true) {
                wasPlayingBeforeInterruption = false
                desiredPlaying = true
                _state.update { it.copy(status = PlaybackStatus.Loading, error = null) }
            }
            return
        }
        if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
            reportError(item.error?.localizedDescription ?: avPlayer.error?.localizedDescription ?: "Ошибка воспроизведения аудио")
            return
        }
        wasPlayingBeforeInterruption = false
        desiredPlaying = true
        configureAudioSession()
        if (_state.value.status == PlaybackStatus.Ended) {
            avPlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
        }
        avPlayer.play()
        activeTapState?.isActive = true
        val nextStatus = if (item.status == AVPlayerItemStatusReadyToPlay) {
            PlaybackStatus.Playing
        } else {
            PlaybackStatus.Loading
        }
        _state.update { it.copy(status = nextStatus, error = null) }
        startPolling(loadGeneration)
    }

    override fun pause() {
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        player?.pause()
        positionJob?.cancel()
        activeTapState?.isActive = false
        BassMeterBus.reset()
        if (_state.value.status != PlaybackStatus.Idle && _state.value.status != PlaybackStatus.Error) {
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }
    }

    override fun stop() {
        loadGeneration++
        prepareJob?.cancel()
        prepareJob = null
        cancelOutgoingCrossfade()
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        clearItemObservers()
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle)
    }

    override fun seekTo(positionSec: Float) {
        if (!positionSec.isFinite()) return
        val clamped = positionSec.coerceAtLeast(0f)
        _state.update { cur ->
            val nextStatus = if (cur.status == PlaybackStatus.Ended && (cur.durationSec <= 0f || clamped < cur.durationSec)) {
                PlaybackStatus.Paused
            } else {
                cur.status
            }
            cur.copy(status = nextStatus, positionSec = clamped)
        }
        player?.seekToTime(CMTimeMakeWithSeconds(clamped.toDouble(), 1000))
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        player?.volume = if (muted) 0f else loudness.gainFor(this.volume) * incomingFadeFactor
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        player?.volume = if (muted) 0f else loudness.gainFor(this.volume) * incomingFadeFactor
    }

    override fun setEqualizer(settings: AudioEqSettings) {
        val normalized = settings.normalized()
        this.eqSettings = normalized
        activeTapState?.updateEq(normalized)
        outgoingTapState?.updateEq(normalized)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        player?.muted = muted
        outgoingPlayer?.muted = muted
        player?.volume = if (muted) 0f else loudness.gainFor(this.volume) * incomingFadeFactor
    }

    override fun release() {
        loadGeneration++
        prepareJob?.cancel()
        prepareJob = null
        cancelOutgoingCrossfade()
        clearItemObservers()
        clearSessionObservers()
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        player = null
        lastTempFilePath?.let { path ->
            runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
        }
        lastTempFilePath = null
        runCatching { httpClient.close() }
        deactivateAudioSession()
        scope.cancel()
    }

    private fun configureAudioSession() {
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            session.setCategory(
                category = AVAudioSessionCategoryPlayback,
                mode = AVAudioSessionModeDefault,
                routeSharingPolicy = AVAudioSessionRouteSharingPolicyLongFormAudio,
                options = 0uL,
                error = errorPtr.ptr,
            )
            session.setActive(true, error = errorPtr.ptr)
        }
    }

    private fun deactivateAudioSession() {
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            session.setActive(
                false,
                withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = errorPtr.ptr,
            )
        }
    }

    private fun registerSessionObservers() {
        val center = NSNotificationCenter.defaultCenter
        val session = AVAudioSession.sharedInstance()

        interruptionObserver = center.addObserverForName(
            name = AVAudioSessionInterruptionNotification,
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val typeValue = userInfo[AVAudioSessionInterruptionTypeKey].toULongOrNull()
                ?: return@addObserverForName
            when (typeValue) {
                AVAudioSessionInterruptionTypeBegan -> {
                    val wasActive = desiredPlaying || _state.value.status == PlaybackStatus.Playing
                    wasPlayingBeforeInterruption = wasActive
                    if (wasActive) {
                        desiredPlaying = false
                        player?.pause()
                        positionJob?.cancel()
                        BassMeterBus.reset()
                        _state.update { it.copy(status = PlaybackStatus.Paused) }
                    }
                }
                AVAudioSessionInterruptionTypeEnded -> {
                    val optionsValue = userInfo[AVAudioSessionInterruptionOptionKey].toULongOrNull()
                        ?: 0uL
                    val shouldResume = (optionsValue and AVAudioSessionInterruptionOptionShouldResume) != 0uL
                    val resume = wasPlayingBeforeInterruption && shouldResume
                    wasPlayingBeforeInterruption = false
                    if (resume) {
                        play()
                    }
                }
            }
        }

        routeChangeObserver = center.addObserverForName(
            name = AVAudioSessionRouteChangeNotification,
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val reason = userInfo[AVAudioSessionRouteChangeReasonKey].toULongOrNull()
                ?: return@addObserverForName
            if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                wasPlayingBeforeInterruption = false
                if (desiredPlaying || _state.value.status == PlaybackStatus.Playing) {
                    pause()
                }
            }
        }
    }

    private fun reportError(message: String) {
        desiredPlaying = false
        wasPlayingBeforeInterruption = false
        positionJob?.cancel()
        _state.update {
            it.copy(
                status = PlaybackStatus.Error,
                error = message,
            )
        }
    }

    private fun startPolling(gen: Long) {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive && gen == loadGeneration) {
                delay(250L)
                if (gen != loadGeneration) break
                val avPlayer = player ?: break
                val item = avPlayer.currentItem ?: break

                if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
                    val errMsg = item.error?.localizedDescription
                        ?: avPlayer.error?.localizedDescription
                        ?: "Не удалось загрузить аудио"
                    if (!tryFallbackDownload(gen, errMsg)) {
                        reportError(errMsg)
                    }
                    break
                }

                val pos = CMTimeGetSeconds(avPlayer.currentTime())
                val dur = CMTimeGetSeconds(item.duration)
                val safePos = if (pos.isFinite() && pos >= 0.0) pos.toFloat() else _state.value.positionSec
                val safeDur = if (dur.isFinite() && dur > 0.0) dur.toFloat() else _state.value.durationSec

                if (item.status == AVPlayerItemStatusReadyToPlay) {
                    if (audioTapAttachedGen != gen && audioTapAttachAttempts < 12) {
                        audioTapAttachAttempts++
                        if (attachBeatAudioTap(item)) {
                            audioTapAttachedGen = gen
                        }
                    }
                    val nextStatus = if (desiredPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                    _state.update {
                        it.copy(
                            status = nextStatus,
                            positionSec = safePos,
                            durationSec = safeDur,
                            error = null,
                        )
                    }
                    if (!desiredPlaying) {
                        break
                    }
                } else {
                    _state.update { it.copy(positionSec = safePos, durationSec = safeDur) }
                }
            }
        }
    }

    private fun clearItemObservers() {
        positionJob?.cancel()
        positionJob = null
        val center = NSNotificationCenter.defaultCenter
        endObserver?.let { center.removeObserver(it) }
        endObserver = null
        failedObserver?.let { center.removeObserver(it) }
        failedObserver = null
        audioTapAttachedGen = -1L
        audioTapAttachAttempts = 0
    }

    private fun attachBeatAudioTap(item: AVPlayerItem): Boolean {
        val assetTrack = item.asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack
        val itemTrack = if (assetTrack == null) {
            item.tracks
                .mapNotNull { (it as? AVPlayerItemTrack)?.assetTrack }
                .firstOrNull { it.mediaType == AVMediaTypeAudio }
        } else {
            null
        }
        val audioTrack = assetTrack ?: itemTrack ?: return false
        val tapState = IosAudioTapState(initialEq = eqSettings).apply {
            isActive = desiredPlaying
            publishBeat = true
            if (incomingDjMode) {
                val (lo, mid, hi) = DjCrossover.incomingGains(0f)
                setCrossoverGains(lo, mid, hi)
            }
        }
        val tapStateRef = StableRef.create(tapState)
        var tapRef: MTAudioProcessingTapRef? = null
        val created = memScoped {
            val callbacks = alloc<MTAudioProcessingTapCallbacks>().apply {
                version = kMTAudioProcessingTapCallbacksVersion_0
                clientInfo = tapStateRef.asCPointer()
                init = staticCFunction { _, clientInfo, tapStorageOut ->
                    if (tapStorageOut != null) {
                        tapStorageOut.pointed.value = clientInfo
                    }
                }
                finalize = staticCFunction { tap ->
                    val storage = MTAudioProcessingTapGetStorage(tap)
                    storage?.asStableRef<IosAudioTapState>()?.dispose()
                }
                prepare = staticCFunction { tap, _, processingFormat ->
                    val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosAudioTapState>()?.get()
                        ?: return@staticCFunction
                    val desc = processingFormat?.pointed ?: return@staticCFunction
                    state.onPrepare(
                        sampleRate = desc.mSampleRate,
                        channels = desc.mChannelsPerFrame.toInt(),
                        formatFlags = desc.mFormatFlags,
                        bitsPerChannel = desc.mBitsPerChannel.toInt(),
                        bytesPerFrame = desc.mBytesPerFrame.toInt(),
                    )
                }
                unprepare = staticCFunction { tap ->
                    val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosAudioTapState>()?.get()
                    state?.onUnprepare()
                }
                process = staticCFunction { tap, numberFrames, _, bufferListInOut, numberFramesOut, flagsOut ->
                    val status = MTAudioProcessingTapGetSourceAudio(
                        tap,
                        numberFrames,
                        bufferListInOut,
                        flagsOut,
                        null,
                        numberFramesOut,
                    )
                    if (status != 0) return@staticCFunction
                    val frames = numberFramesOut?.pointed?.value?.toInt() ?: 0
                    if (frames <= 0 || bufferListInOut == null) return@staticCFunction
                    val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosAudioTapState>()?.get()
                        ?: return@staticCFunction
                    state.processAudioBuffers(bufferListInOut, frames)
                }
            }
            val tapOut = alloc<MTAudioProcessingTapRefVar>()
            val status = MTAudioProcessingTapCreate(
                kCFAllocatorDefault,
                callbacks.ptr,
                kMTAudioProcessingTapCreationFlag_PostEffects,
                tapOut.ptr,
            )
            if (status == 0 && tapOut.value != null) {
                tapRef = tapOut.value
                true
            } else {
                false
            }
        }
        if (!created || tapRef == null) {
            tapStateRef.dispose()
            return false
        }
        val params = AVMutableAudioMixInputParameters.audioMixInputParametersWithTrack(audioTrack)
        params.setAudioTapProcessor(tapRef)
        CFRelease(tapRef)
        val mix = AVMutableAudioMix.audioMix()
        mix.setInputParameters(listOf(params))
        item.audioMix = mix
        activeTapState?.isActive = false
        activeTapState = tapState
        return true
    }

    private fun clearSessionObservers() {
        val center = NSNotificationCenter.defaultCenter
        interruptionObserver?.let { center.removeObserver(it) }
        interruptionObserver = null
        routeChangeObserver?.let { center.removeObserver(it) }
        routeChangeObserver = null
    }

    /**
     * Kotlin/Native bridges NSNumber values inside NSDictionary (e.g. notification.userInfo)
     * to Kotlin Number types (Long/Int/etc.) rather than NSNumber, so handle both forms.
     */
    private fun Any?.toULongOrNull(): ULong? = when (this) {
        is ULong -> this
        is Long -> toULong()
        is Int -> toULong()
        is UInt -> toULong()
        is Number -> toLong().toULong()
        is NSNumber -> unsignedLongValue
        else -> null
    }
}

private class IosAudioTapState(
    initialEq: AudioEqSettings = AudioEqSettings(),
) {
    @kotlin.concurrent.Volatile
    var isActive: Boolean = true
    @kotlin.concurrent.Volatile
    var publishBeat: Boolean = true
    @kotlin.concurrent.Volatile
    var isPrepared: Boolean = false
        private set
    private val initialNormalizedEq: AudioEqSettings = initialEq.normalized()
    @kotlin.concurrent.Volatile
    private var pendingEqSettings: AudioEqSettings = initialNormalizedEq
    private var appliedEqSettings: AudioEqSettings = initialNormalizedEq
    @kotlin.concurrent.Volatile
    private var crossoverActive: Boolean = false
    @kotlin.concurrent.Volatile
    private var crossLowGain: Float = 1f
    @kotlin.concurrent.Volatile
    private var crossMidGain: Float = 1f
    @kotlin.concurrent.Volatile
    private var crossHighGain: Float = 1f

    private var sampleRate: Double = 44_100.0
    private var channels: Int = 2
    private var isFloat: Boolean = true
    private var isNonInterleaved: Boolean = true
    private var isSignedInt16: Boolean = false
    private var isSignedInt24Packed: Boolean = false
    private var isSignedInt32: Boolean = false
    private var int32MaxScale: Double = 2_147_483_648.0
    private var int32MaxClip: Long = Int.MAX_VALUE.toLong()
    private var int32MinClip: Long = Int.MIN_VALUE.toLong()
    private var bassMeter: BassMeter = BassMeter(sampleRate = 44_100f, channels = 2)
    private var eqProcessor: AudioEqProcessor = AudioEqProcessor(sampleRate = 44_100f, channels = 2).apply {
        update(initialNormalizedEq)
    }
    private var crossover: ThreeBandCrossover = ThreeBandCrossover(sampleRate = 44_100.0, channels = 2)
    private var ch0Scratch: FloatArray = FloatArray(2048)
    private var ch1Scratch: FloatArray = FloatArray(2048)
    private var interleavedScratch: FloatArray = FloatArray(4096)

    fun updateEq(settings: AudioEqSettings) {
        pendingEqSettings = settings.normalized()
    }

    fun setCrossoverGains(low: Float, mid: Float, high: Float) {
        crossLowGain = low.coerceIn(0f, 1.25f)
        crossMidGain = mid.coerceIn(0f, 1.25f)
        crossHighGain = high.coerceIn(0f, 1.25f)
        crossoverActive = true
    }

    fun clearCrossover() {
        crossoverActive = false
        crossLowGain = 1f
        crossMidGain = 1f
        crossHighGain = 1f
    }

    fun onPrepare(
        sampleRate: Double,
        channels: Int,
        formatFlags: UInt,
        bitsPerChannel: Int,
        bytesPerFrame: Int,
    ) {
        val sr = if (sampleRate < 8_000.0) 44_100.0 else sampleRate
        val ch = channels.coerceAtLeast(1)
        this.sampleRate = sr
        this.channels = ch
        this.isFloat = (formatFlags and kAudioFormatFlagIsFloat) != 0u
        this.isNonInterleaved = (formatFlags and kAudioFormatFlagIsNonInterleaved) != 0u
        val isSignedInt = (formatFlags and kAudioFormatFlagIsSignedInteger) != 0u
        val rawBytesPerSample = if (isNonInterleaved) bytesPerFrame else (bytesPerFrame / ch)
        val bytesPerSample = if (rawBytesPerSample > 0) rawBytesPerSample else (bitsPerChannel + 7) / 8
        this.isSignedInt16 = isSignedInt && bitsPerChannel == 16
        this.isSignedInt24Packed = isSignedInt && bitsPerChannel == 24 && bytesPerSample == 3
        this.isSignedInt32 = isSignedInt && (bitsPerChannel == 32 || (bitsPerChannel == 24 && bytesPerSample == 4))
        val isLowAligned24In32 = bitsPerChannel == 24 && (formatFlags and kAudioFormatFlagIsAlignedHigh) == 0u
        this.int32MaxScale = if (isLowAligned24In32) 8_388_608.0 else 2_147_483_648.0
        this.int32MaxClip = if (isLowAligned24In32) 8_388_607L else Int.MAX_VALUE.toLong()
        this.int32MinClip = if (isLowAligned24In32) -8_388_608L else Int.MIN_VALUE.toLong()
        this.bassMeter = BassMeter(sampleRate = sr.toFloat(), channels = ch)
        val currentEq = pendingEqSettings
        this.eqProcessor = AudioEqProcessor(sampleRate = sr.toFloat(), channels = ch).apply {
            update(currentEq)
        }
        this.appliedEqSettings = currentEq
        this.crossover = ThreeBandCrossover(sampleRate = sr, channels = ch)
        this.isPrepared = true
    }

    fun onUnprepare() {
        isPrepared = false
        if (publishBeat) {
            BassMeterBus.reset()
        }
    }

    fun processAudioBuffers(bufferListPtr: CPointer<AudioBufferList>, frames: Int) {
        if (!isActive) return
        val list = bufferListPtr.pointed
        val numBuffers = list.mNumberBuffers.toInt()
        if (numBuffers <= 0 || frames <= 0) return

        val eq = pendingEqSettings
        if (eq !== appliedEqSettings && eq != appliedEqSettings) {
            eqProcessor.update(eq)
            appliedEqSettings = eq
        }
        val applyEq = eq.enabled
        val applyCross = crossoverActive
        val loG = crossLowGain
        val midG = crossMidGain
        val hiG = crossHighGain
        val modifySamples = applyEq || applyCross

        if (isFloat) {
            if (isNonInterleaved) {
                if (modifySamples) {
                    for (b in 0 until numBuffers) {
                        val ptr = list.mBuffers[b].mData?.reinterpret<FloatVar>() ?: continue
                        val ch = b.coerceAtMost(channels - 1)
                        for (i in 0 until frames) {
                            var s = ptr[i]
                            if (applyEq) s = eqProcessor.processSample(s, ch)
                            if (applyCross) s = crossover.process(ch, s, loG, midG, hiG)
                            ptr[i] = s
                        }
                    }
                }
                if (publishBeat) {
                    val ptr0 = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return
                    if (ch0Scratch.size < frames) ch0Scratch = FloatArray(frames)
                    for (i in 0 until frames) {
                        ch0Scratch[i] = ptr0[i]
                    }
                    val ch1 = if (numBuffers >= 2) {
                        val ptr1 = list.mBuffers[1].mData?.reinterpret<FloatVar>()
                        if (ptr1 != null) {
                            if (ch1Scratch.size < frames) ch1Scratch = FloatArray(frames)
                            for (i in 0 until frames) {
                                ch1Scratch[i] = ptr1[i]
                            }
                            ch1Scratch
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    bassMeter.processFloatBuffer(ch0Scratch, ch1, frames)
                }
            } else {
                val chCount = list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels)
                val totalSamples = frames * chCount
                val ptr = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return
                if (publishBeat && interleavedScratch.size < totalSamples) {
                    interleavedScratch = FloatArray(totalSamples)
                }
                if (modifySamples) {
                    var idx = 0
                    for (f in 0 until frames) {
                        for (c in 0 until chCount) {
                            var s = ptr[idx]
                            if (applyEq) s = eqProcessor.processSample(s, c)
                            if (applyCross) s = crossover.process(c, s, loG, midG, hiG)
                            ptr[idx] = s
                            if (publishBeat) {
                                interleavedScratch[idx] = s
                            }
                            idx++
                        }
                    }
                } else if (publishBeat) {
                    for (i in 0 until totalSamples) {
                        interleavedScratch[i] = ptr[i]
                    }
                }
                if (publishBeat) {
                    bassMeter.processInterleavedFloat(interleavedScratch, frames, chCount)
                }
            }
        } else if (isSignedInt16) {
            val chCount = if (isNonInterleaved) 1 else list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels)
            if (modifySamples) {
                if (isNonInterleaved) {
                    for (b in 0 until numBuffers) {
                        val ptr = list.mBuffers[b].mData?.reinterpret<ShortVar>() ?: continue
                        val ch = b.coerceAtMost(channels - 1)
                        for (i in 0 until frames) {
                            var s = ptr[i] / 32768f
                            if (applyEq) s = eqProcessor.processSample(s, ch)
                            if (applyCross) s = crossover.process(ch, s, loG, midG, hiG)
                            val q = (s * 32767f).toInt().coerceIn(-32768, 32767)
                            ptr[i] = q.toShort()
                        }
                    }
                } else {
                    val ptr = list.mBuffers[0].mData?.reinterpret<ShortVar>() ?: return
                    var idx = 0
                    for (f in 0 until frames) {
                        for (c in 0 until chCount) {
                            var s = ptr[idx] / 32768f
                            if (applyEq) s = eqProcessor.processSample(s, c)
                            if (applyCross) s = crossover.process(c, s, loG, midG, hiG)
                            val q = (s * 32767f).toInt().coerceIn(-32768, 32767)
                            ptr[idx] = q.toShort()
                            idx++
                        }
                    }
                }
            }
            if (publishBeat) {
                val ptr0 = list.mBuffers[0].mData?.reinterpret<ShortVar>() ?: return
                if (ch0Scratch.size < frames) ch0Scratch = FloatArray(frames)
                if (isNonInterleaved) {
                    val ptr1 = if (numBuffers >= 2) list.mBuffers[1].mData?.reinterpret<ShortVar>() else null
                    for (i in 0 until frames) {
                        val s0 = ptr0[i] / 32768f
                        ch0Scratch[i] = if (ptr1 != null) 0.5f * (s0 + ptr1[i] / 32768f) else s0
                    }
                } else {
                    var idx = 0
                    for (i in 0 until frames) {
                        val s0 = ptr0[idx] / 32768f
                        ch0Scratch[i] = if (chCount >= 2) 0.5f * (s0 + ptr0[idx + 1] / 32768f) else s0
                        idx += chCount
                    }
                }
                bassMeter.processFloatBuffer(ch0Scratch, null, frames)
            }
        } else if (isSignedInt32) {
            val chCount = if (isNonInterleaved) 1 else list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels)
            val scale = int32MaxScale
            val maxClip = int32MaxClip
            val minClip = int32MinClip
            val clipScale = maxClip.toDouble()
            if (modifySamples) {
                if (isNonInterleaved) {
                    for (b in 0 until numBuffers) {
                        val ptr = list.mBuffers[b].mData?.reinterpret<IntVar>() ?: continue
                        val ch = b.coerceAtMost(channels - 1)
                        for (i in 0 until frames) {
                            var s = (ptr[i].toDouble() / scale).toFloat()
                            if (applyEq) s = eqProcessor.processSample(s, ch)
                            if (applyCross) s = crossover.process(ch, s, loG, midG, hiG)
                            val q = (s.coerceIn(-1f, 1f).toDouble() * clipScale).toLong()
                                .coerceIn(minClip, maxClip).toInt()
                            ptr[i] = q
                        }
                    }
                } else {
                    val ptr = list.mBuffers[0].mData?.reinterpret<IntVar>() ?: return
                    var idx = 0
                    for (f in 0 until frames) {
                        for (c in 0 until chCount) {
                            var s = (ptr[idx].toDouble() / scale).toFloat()
                            if (applyEq) s = eqProcessor.processSample(s, c)
                            if (applyCross) s = crossover.process(c, s, loG, midG, hiG)
                            val q = (s.coerceIn(-1f, 1f).toDouble() * clipScale).toLong()
                                .coerceIn(minClip, maxClip).toInt()
                            ptr[idx] = q
                            idx++
                        }
                    }
                }
            }
            if (publishBeat) {
                val ptr0 = list.mBuffers[0].mData?.reinterpret<IntVar>() ?: return
                if (ch0Scratch.size < frames) ch0Scratch = FloatArray(frames)
                if (isNonInterleaved) {
                    val ptr1 = if (numBuffers >= 2) list.mBuffers[1].mData?.reinterpret<IntVar>() else null
                    for (i in 0 until frames) {
                        val s0 = (ptr0[i].toDouble() / scale).toFloat()
                        ch0Scratch[i] = if (ptr1 != null) {
                            0.5f * (s0 + (ptr1[i].toDouble() / scale).toFloat())
                        } else {
                            s0
                        }
                    }
                } else {
                    var idx = 0
                    for (i in 0 until frames) {
                        val s0 = (ptr0[idx].toDouble() / scale).toFloat()
                        ch0Scratch[i] = if (chCount >= 2) {
                            0.5f * (s0 + (ptr0[idx + 1].toDouble() / scale).toFloat())
                        } else {
                            s0
                        }
                        idx += chCount
                    }
                }
                bassMeter.processFloatBuffer(ch0Scratch, null, frames)
            }
        } else if (isSignedInt24Packed) {
            val chCount = if (isNonInterleaved) 1 else list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels)
            if (modifySamples) {
                if (isNonInterleaved) {
                    for (b in 0 until numBuffers) {
                        val ptr = list.mBuffers[b].mData?.reinterpret<ByteVar>() ?: continue
                        val ch = b.coerceAtMost(channels - 1)
                        var byteIdx = 0
                        for (i in 0 until frames) {
                            var s = readInt24Le(ptr, byteIdx) / 8_388_608f
                            if (applyEq) s = eqProcessor.processSample(s, ch)
                            if (applyCross) s = crossover.process(ch, s, loG, midG, hiG)
                            val q = (s.coerceIn(-1f, 1f) * 8_388_607f).toInt().coerceIn(-8_388_608, 8_388_607)
                            writeInt24Le(ptr, byteIdx, q)
                            byteIdx += 3
                        }
                    }
                } else {
                    val ptr = list.mBuffers[0].mData?.reinterpret<ByteVar>() ?: return
                    var byteIdx = 0
                    for (f in 0 until frames) {
                        for (c in 0 until chCount) {
                            var s = readInt24Le(ptr, byteIdx) / 8_388_608f
                            if (applyEq) s = eqProcessor.processSample(s, c)
                            if (applyCross) s = crossover.process(c, s, loG, midG, hiG)
                            val q = (s.coerceIn(-1f, 1f) * 8_388_607f).toInt().coerceIn(-8_388_608, 8_388_607)
                            writeInt24Le(ptr, byteIdx, q)
                            byteIdx += 3
                        }
                    }
                }
            }
            if (publishBeat) {
                val ptr0 = list.mBuffers[0].mData?.reinterpret<ByteVar>() ?: return
                if (ch0Scratch.size < frames) ch0Scratch = FloatArray(frames)
                if (isNonInterleaved) {
                    val ptr1 = if (numBuffers >= 2) list.mBuffers[1].mData?.reinterpret<ByteVar>() else null
                    var byteIdx = 0
                    for (i in 0 until frames) {
                        val s0 = readInt24Le(ptr0, byteIdx) / 8_388_608f
                        ch0Scratch[i] = if (ptr1 != null) {
                            0.5f * (s0 + readInt24Le(ptr1, byteIdx) / 8_388_608f)
                        } else {
                            s0
                        }
                        byteIdx += 3
                    }
                } else {
                    val frameStride = chCount * 3
                    var byteIdx = 0
                    for (i in 0 until frames) {
                        val s0 = readInt24Le(ptr0, byteIdx) / 8_388_608f
                        ch0Scratch[i] = if (chCount >= 2) {
                            0.5f * (s0 + readInt24Le(ptr0, byteIdx + 3) / 8_388_608f)
                        } else {
                            s0
                        }
                        byteIdx += frameStride
                    }
                }
                bassMeter.processFloatBuffer(ch0Scratch, null, frames)
            }
        }
    }

    private fun readInt24Le(ptr: CPointer<ByteVar>, byteIdx: Int): Int {
        val b0 = ptr[byteIdx].toInt() and 0xFF
        val b1 = ptr[byteIdx + 1].toInt() and 0xFF
        val b2 = ptr[byteIdx + 2].toInt()
        return (b2 shl 16) or (b1 shl 8) or b0
    }

    private fun writeInt24Le(ptr: CPointer<ByteVar>, byteIdx: Int, value: Int) {
        ptr[byteIdx] = (value and 0xFF).toByte()
        ptr[byteIdx + 1] = ((value ushr 8) and 0xFF).toByte()
        ptr[byteIdx + 2] = ((value ushr 16) and 0xFF).toByte()
    }
}
