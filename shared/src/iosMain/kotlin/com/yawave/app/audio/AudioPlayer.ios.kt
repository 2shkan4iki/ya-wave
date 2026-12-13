@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.audio

import com.yawave.app.network.OfflineDownloadBridge
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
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
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.allowsExternalPlayback
import platform.AVFoundation.asset
import platform.AVFoundation.audioMix
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.cancelLoading
import platform.AVFoundation.cancelPendingSeeks
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.loadValuesAsynchronouslyForKeys
import platform.AVFoundation.mediaType
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.tracks
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.volume
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.kAudioFormatFlagIsFloat
import platform.CoreAudioTypes.kAudioFormatFlagIsNonInterleaved
import platform.CoreAudioTypes.kAudioFormatFlagIsSignedInteger
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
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
import platform.MediaToolbox.MTAudioProcessingTapCallbacks
import platform.MediaToolbox.MTAudioProcessingTapCreate
import platform.MediaToolbox.MTAudioProcessingTapGetSourceAudio
import platform.MediaToolbox.MTAudioProcessingTapGetStorage
import platform.MediaToolbox.MTAudioProcessingTapRef
import platform.MediaToolbox.MTAudioProcessingTapRefVar
import platform.MediaToolbox.kMTAudioProcessingTapCallbacksVersion_0
import platform.MediaToolbox.kMTAudioProcessingTapCreationFlag_PostEffects
import platform.darwin.NSObjectProtocol

actual fun createAudioPlayer(): AudioPlayer = IosAudioPlayer()

internal class IosAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val httpClient by lazy { HttpClient() }
    private var player: AVPlayer? = null
    private var outgoingPlayer: AVPlayer? = null
    private var fadeJob: Job? = null
    private var fadeDurationMs = 0L
    private var fadeElapsedMs = 0L
    private var fadeDjMode = false
    private var incomingGain = 1f
    private var outgoingGain = 1f
    private var endObserver: NSObjectProtocol? = null
    private var failedObserver: NSObjectProtocol? = null
    private var interruptionObserver: NSObjectProtocol? = null
    private var routeChangeObserver: NSObjectProtocol? = null
    private var positionJob: Job? = null
    private var prepareJob: Job? = null
    private var loadGeneration: Long = 0L
    private var playbackStartedGen: Long = -1L
    private var audioTapAttachedGen: Long = -1L
    private var audioTapAttemptedGen: Long = -1L
    private var activeTapState: IosBeatTapState? = null
    private var incomingTapState: IosBeatTapState? = null
    private var outgoingTapState: IosBeatTapState? = null
    private var currentLoadUrl: String? = null
    private var currentUserAgent: String = ""
    private var currentExpectFlac: Boolean = false
    private var currentDetectedFormat: DetectedAudioFormat? = null
    private var fallbackDownloadAttempted: Boolean = false
    private var lastTempFilePath: String? = null
    private var outgoingTempFilePath: String? = null
    private var preloadedUrl: String? = null
    private var preloadedItem: AVPlayerItem? = null
    private var preloadPlayer: AVPlayer? = null
    private var preloadJob: Job? = null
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
        beginLoad(url, userAgent, autoPlay, expectFlac, preserveOutgoing = false)
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        val current = player
        if (current == null || _state.value.status != PlaybackStatus.Playing ||
            !durationSec.isFinite() || durationSec <= 0f
        ) {
            load(url, userAgent, autoPlay = true, expectFlac = expectFlac)
            return
        }
        finishCrossfade()
        outgoingPlayer = current
        outgoingTempFilePath = lastTempFilePath
        lastTempFilePath = null
        outgoingTapState = activeTapState
        if (djMode && outgoingTapState == null) {
            current.currentItem?.let(::attachBeatAudioTap)
        }
        incomingTapState = null
        fadeDurationMs = (durationSec.coerceIn(0.5f, 12f) * 1000f).toLong()
        fadeElapsedMs = 0L
        fadeDjMode = djMode
        incomingGain = 0f
        outgoingGain = 1f
        player = null
        beginLoad(url, userAgent, autoPlay = true, expectFlac = expectFlac, preserveOutgoing = true)
    }

    private fun beginLoad(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        preserveOutgoing: Boolean,
    ) {
        if (!preserveOutgoing) finishCrossfade()
        val gen = ++loadGeneration
        playbackStartedGen = -1L
        prepareJob?.cancel()
        prepareJob = null
        clearItemObservers()
        if (!preserveOutgoing) {
            activeTapState?.isActive = false
            activeTapState = null
            incomingTapState = null
            outgoingTapState = null
            BassMeterBus.reset()
        }
        wasPlayingBeforeInterruption = false
        desiredPlaying = autoPlay
        currentLoadUrl = url
        currentUserAgent = userAgent
        currentExpectFlac = expectFlac
        currentDetectedFormat = null
        fallbackDownloadAttempted = false

        val readyPreloadedItem = if (preloadedUrl == url) preloadedItem else null
        val readyPreloadedPlayer = if (readyPreloadedItem != null) preloadPlayer else null
        if (readyPreloadedItem != null && readyPreloadedPlayer != null) {
            preloadedUrl = null
            preloadedItem = null
            preloadPlayer = null
            preloadJob?.cancel()
            preloadJob = null
        } else {
            clearPreload()
        }
        if (!preserveOutgoing) {
            deleteTempFile(lastTempFilePath)
            lastTempFilePath = null
        }

        val isLocalPath = url.startsWith("/") || url.startsWith("file://", ignoreCase = true)
        val nsUrl = if (url.startsWith("/")) {
            NSURL.fileURLWithPath(url)
        } else {
            NSURL.URLWithString(url)
        }
        if (nsUrl == null) {
            readyPreloadedPlayer?.pause()
            readyPreloadedPlayer?.replaceCurrentItemWithPlayerItem(null)
            readyPreloadedItem?.let(::evictPlayerItem)
            reportError("Некорректная ссылка на аудио")
            return
        }

        OfflineDownloadBridge.isMusicPlaying = autoPlay
        if (autoPlay) {
            configureAudioSession()
        }
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            buffering = autoPlay,
            playbackInstanceId = gen,
        )

        if (readyPreloadedItem != null && readyPreloadedPlayer != null) {
            readyPreloadedItem.preferredForwardBufferDuration = 15.0
            attachAndStartItem(
                gen = gen,
                nsUrl = nsUrl,
                userAgent = "",
                overrideMimeType = null,
                autoPlay = autoPlay,
                readyItem = readyPreloadedItem,
                readyPlayer = readyPreloadedPlayer,
            )
            return
        }

        val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
        if (!isRemote || hasRecognizedAudioExtension(url)) {
            attachAndStartItem(
                gen = gen,
                nsUrl = nsUrl,
                userAgent = if (isRemote) userAgent else "",
                overrideMimeType = null,
                autoPlay = autoPlay,
            )
            return
        }

        // Extensionless remote URL (e.g. FckCensorData raw.githubusercontent.com/tracks/<id>
        // served with Content-Type: application/octet-stream). Probe headers & magic bytes so
        // AVURLAsset receives an explicit audio MIME type instead of failing with "Cannot Open".
        player?.pause()
        prepareJob = scope.launch {
            val probed = probeRemoteFormat(url, userAgent, expectFlac)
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
    }

    private fun createPlayerItem(
        nsUrl: NSURL,
        userAgent: String,
        overrideMimeType: String?,
        forwardBufferDurationSec: Double,
    ): AVPlayerItem {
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
        item.preferredForwardBufferDuration = forwardBufferDurationSec
        return item
    }

    private fun attachAndStartItem(
        gen: Long,
        nsUrl: NSURL,
        userAgent: String,
        overrideMimeType: String?,
        autoPlay: Boolean,
        readyItem: AVPlayerItem? = null,
        readyPlayer: AVPlayer? = null,
    ) {
        if (gen != loadGeneration) {
            readyPlayer?.pause()
            readyPlayer?.replaceCurrentItemWithPlayerItem(null)
            readyItem?.let(::evictPlayerItem)
            return
        }
        clearItemObservers()
        if (autoPlay || desiredPlaying) {
            configureAudioSession()
        }

        val avPlayer: AVPlayer
        val item: AVPlayerItem
        if (readyPlayer != null && readyItem != null) {
            // Promote the preloaded AVPlayer directly: AVFoundation throws
            // NSInvalidArgumentException if an AVPlayerItem is attached to a second AVPlayer.
            player?.let { oldPlayer ->
                oldPlayer.pause()
                oldPlayer.currentItem?.let(::evictPlayerItem)
                oldPlayer.replaceCurrentItemWithPlayerItem(null)
            }
            readyPlayer.allowsExternalPlayback = true
            readyPlayer.pause()
            player = readyPlayer
            avPlayer = readyPlayer
            item = readyItem
        } else {
            item = readyItem ?: createPlayerItem(
                nsUrl = nsUrl,
                userAgent = userAgent,
                overrideMimeType = overrideMimeType,
                forwardBufferDurationSec = 15.0,
            )
            avPlayer = player ?: AVPlayer().also {
                it.allowsExternalPlayback = true
                player = it
            }
            avPlayer.pause()
            avPlayer.currentItem?.let { oldItem ->
                if (oldItem !== item) {
                    evictPlayerItem(oldItem)
                }
            }
            avPlayer.replaceCurrentItemWithPlayerItem(item)
        }
        avPlayer.volume = loudness.gainFor(volume) * incomingGain
        avPlayer.muted = muted

        observePlayerItem(item, gen)

        if (autoPlay && item.status == AVPlayerItemStatusReadyToPlay) {
            tryAttachOptionalAudioTap(item, gen)
            activeTapState?.isActive = BassMeterBus.captureEnabled
            avPlayer.play()
            playbackStartedGen = gen
            startCrossfade()
        } else if (!autoPlay) {
            avPlayer.pause()
        }
        startPolling(gen)
    }

    private suspend fun probeRemoteFormat(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
    ): DetectedAudioFormat? = withContext(Dispatchers.Default) {
        val fallback = if (expectFlac) {
            DetectedAudioFormat("audio/flac", "flac")
        } else {
            DetectedAudioFormat("audio/mpeg", "mp3")
        }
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
        }.getOrDefault(fallback)
    }

    private fun tryFallbackDownload(gen: Long, originalError: String): Boolean {
        if (gen != loadGeneration || fallbackDownloadAttempted) return false
        val remoteUrl = currentLoadUrl ?: return false
        if (!remoteUrl.startsWith("http://", ignoreCase = true) && !remoteUrl.startsWith("https://", ignoreCase = true)) {
            return false
        }

        fallbackDownloadAttempted = true
        finishCrossfade()
        clearItemObservers()
        incomingTapState?.let {
            it.disableDjBands()
            it.isActive = false
        }
        incomingTapState = null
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

    private fun startCrossfade() {
        val incoming = player ?: return
        val outgoing = outgoingPlayer ?: return
        if (fadeJob?.isActive == true) return
        fadeJob?.cancel()
        val elapsedBeforeStart = fadeElapsedMs
        val startedAt = TimeSource.Monotonic.markNow()
        fadeJob = scope.launch {
            while (isActive && player === incoming && outgoingPlayer === outgoing) {
                fadeElapsedMs = elapsedBeforeStart + startedAt.elapsedNow().inWholeMilliseconds
                val progress = (fadeElapsedMs.toFloat() / fadeDurationMs).coerceIn(0f, 1f)
                applyCrossfadeProgress(progress)
                if (progress >= 1f) {
                    finishCrossfade()
                    return@launch
                }
                delay(25L)
            }
        }
    }

    private fun applyCrossfadeProgress(progress: Float) {
        val incoming = player ?: return
        val outgoing = outgoingPlayer ?: return
        if (!fadeDjMode) {
            incomingGain = progress
            outgoingGain = 1f - progress
        } else {
            val incomingBands = DjCrossover.incomingGains(progress)
            val outgoingBands = DjCrossover.outgoingGains(progress)
            incomingGain = DjCrossover.incomingWeightedGain(progress)
            outgoingGain = DjCrossover.outgoingWeightedGain(progress)
            incomingTapState?.setDjBandGains(incomingBands.first, incomingBands.second, incomingBands.third)
            outgoingTapState?.setDjBandGains(outgoingBands.first, outgoingBands.second, outgoingBands.third)
        }
        val baseVolume = loudness.gainFor(volume)
        val incomingPlayerGain = if (fadeDjMode && incomingTapState?.canProcessDjBands == true) 1f else incomingGain
        val outgoingPlayerGain = if (fadeDjMode && outgoingTapState?.canProcessDjBands == true) 1f else outgoingGain
        incoming.volume = baseVolume * incomingPlayerGain
        outgoing.volume = baseVolume * outgoingPlayerGain
    }

    private fun currentCrossfadeProgress(): Float =
        if (fadeDurationMs <= 0L) 0f else (fadeElapsedMs.toFloat() / fadeDurationMs).coerceIn(0f, 1f)

    private fun finishCrossfade() {
        fadeJob?.cancel()
        fadeJob = null
        incomingTapState?.disableDjBands()
        outgoingTapState?.disableDjBands()
        outgoingTapState?.isActive = false
        if (outgoingTapState != null && activeTapState === outgoingTapState) {
            activeTapState = incomingTapState
        }
        incomingTapState = null
        outgoingTapState = null
        val outgoing = outgoingPlayer
        outgoingPlayer = null
        outgoing?.pause()
        outgoing?.currentItem?.let(::evictPlayerItem)
        outgoing?.replaceCurrentItemWithPlayerItem(null)
        deleteTempFile(outgoingTempFilePath)
        outgoingTempFilePath = null
        incomingGain = 1f
        outgoingGain = 1f
        player?.volume = loudness.gainFor(volume)
    }

    override fun play() {
        val avPlayer = player
        val item = avPlayer?.currentItem
        if (avPlayer == null || item == null) {
            if (prepareJob?.isActive == true) {
                wasPlayingBeforeInterruption = false
                desiredPlaying = true
                OfflineDownloadBridge.isMusicPlaying = true
                configureAudioSession()
                outgoingPlayer?.play()
                _state.update { it.copy(status = PlaybackStatus.Loading, error = null, buffering = true) }
            }
            return
        }
        if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
            reportError(item.error?.localizedDescription ?: avPlayer.error?.localizedDescription ?: "Ошибка воспроизведения аудио")
            return
        }
        wasPlayingBeforeInterruption = false
        desiredPlaying = true
        OfflineDownloadBridge.isMusicPlaying = true
        configureAudioSession()
        outgoingPlayer?.play()
        if (_state.value.status == PlaybackStatus.Ended) {
            avPlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
        }
        val itemReady = item.status == AVPlayerItemStatusReadyToPlay
        if (itemReady) {
            tryAttachOptionalAudioTap(item, loadGeneration)
            avPlayer.play()
            playbackStartedGen = loadGeneration
            activeTapState?.isActive = BassMeterBus.captureEnabled
            startCrossfade()
        }
        val nextStatus = if (itemReady) {
            PlaybackStatus.Playing
        } else {
            PlaybackStatus.Loading
        }
        _state.update {
            it.copy(
                status = nextStatus,
                error = null,
                buffering = avPlayer.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate,
            )
        }
        startPolling(loadGeneration)
    }

    override fun pause() {
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        OfflineDownloadBridge.isMusicPlaying = false
        player?.pause()
        fadeJob?.cancel()
        fadeJob = null
        outgoingPlayer?.pause()
        positionJob?.cancel()
        activeTapState?.isActive = false
        BassMeterBus.reset()
        if (_state.value.status != PlaybackStatus.Idle && _state.value.status != PlaybackStatus.Error) {
            _state.update { it.copy(status = PlaybackStatus.Paused, buffering = false) }
        }
    }

    override fun stop() {
        finishCrossfade()
        clearPreload()
        loadGeneration++
        prepareJob?.cancel()
        prepareJob = null
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        OfflineDownloadBridge.isMusicPlaying = false
        clearItemObservers()
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        player?.pause()
        player?.currentItem?.let(::evictPlayerItem)
        player?.replaceCurrentItemWithPlayerItem(null)
        deleteTempFile(lastTempFilePath)
        lastTempFilePath = null
        deleteTempFile(outgoingTempFilePath)
        outgoingTempFilePath = null
        _state.value = AudioPlaybackState(status = PlaybackStatus.Idle, playbackInstanceId = loadGeneration)
    }

    override fun seekTo(positionSec: Float) {
        if (!positionSec.isFinite()) return
        finishCrossfade()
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
        if (outgoingPlayer != null) {
            applyCrossfadeProgress(currentCrossfadeProgress())
        } else {
            player?.volume = loudness.gainFor(this.volume)
        }
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        if (outgoingPlayer != null) {
            applyCrossfadeProgress(currentCrossfadeProgress())
        } else {
            player?.volume = loudness.gainFor(this.volume)
        }
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        player?.muted = muted
        outgoingPlayer?.muted = muted
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean) {
        if (url.isBlank() || url == currentLoadUrl || url == preloadedUrl) return
        clearPreload()

        val isLocalPath = url.startsWith("/") || url.startsWith("file://", ignoreCase = true)
        val nsUrl = if (url.startsWith("/")) {
            NSURL.fileURLWithPath(url)
        } else {
            NSURL.URLWithString(url)
        } ?: return

        val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
        preloadedUrl = url
        if (!isRemote || hasRecognizedAudioExtension(url)) {
            preparePreloadedItem(
                createPlayerItem(
                    nsUrl = nsUrl,
                    userAgent = if (isRemote) userAgent else "",
                    overrideMimeType = null,
                    forwardBufferDurationSec = 10.0,
                ),
            )
            return
        }

        preloadJob = scope.launch {
            val probed = probeRemoteFormat(url, userAgent, expectFlac)
            if (!isActive || preloadedUrl != url) return@launch
            preparePreloadedItem(
                createPlayerItem(
                    nsUrl = nsUrl,
                    userAgent = userAgent,
                    overrideMimeType = probed?.mimeType,
                    forwardBufferDurationSec = 10.0,
                ),
            )
            preloadJob = null
        }
    }

    private fun preparePreloadedItem(item: AVPlayerItem) {
        preloadPlayer?.let { oldPreload ->
            oldPreload.pause()
            oldPreload.currentItem?.let(::evictPlayerItem)
            oldPreload.replaceCurrentItemWithPlayerItem(null)
        }
        item.preferredForwardBufferDuration = 10.0
        item.asset.loadValuesAsynchronouslyForKeys(listOf("playable", "duration"), completionHandler = null)
        val warmPlayer = AVPlayer().also {
            it.allowsExternalPlayback = true
            it.muted = true
            it.automaticallyWaitsToMinimizeStalling = true
            it.pause()
        }
        warmPlayer.replaceCurrentItemWithPlayerItem(item)
        warmPlayer.pause()
        preloadPlayer = warmPlayer
        preloadedItem = item
    }

    override fun clearPreload() {
        preloadJob?.cancel()
        preloadJob = null
        preloadPlayer?.pause()
        preloadPlayer?.replaceCurrentItemWithPlayerItem(null)
        preloadedItem?.let(::evictPlayerItem)
        preloadPlayer = null
        preloadedUrl = null
        preloadedItem = null
    }

    override fun release() {
        finishCrossfade()
        clearPreload()
        loadGeneration++
        prepareJob?.cancel()
        prepareJob = null
        OfflineDownloadBridge.isMusicPlaying = false
        clearItemObservers()
        clearSessionObservers()
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        player?.pause()
        player?.currentItem?.let(::evictPlayerItem)
        player?.replaceCurrentItemWithPlayerItem(null)
        player = null
        deleteTempFile(lastTempFilePath)
        lastTempFilePath = null
        deleteTempFile(outgoingTempFilePath)
        outgoingTempFilePath = null
        runCatching { httpClient.close() }
        deactivateAudioSession()
        scope.cancel()
    }

    private fun evictPlayerItem(item: AVPlayerItem) {
        item.cancelPendingSeeks()
        (item.asset as? AVURLAsset)?.cancelLoading()
    }

    private fun deleteTempFile(path: String?) {
        if (path == null) return
        runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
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
        // Keep the audio session active while offline track downloads are in progress
        // so iOS does not suspend the background download keep-alive.
        if (com.yawave.app.network.OfflineDownloadBridge.isDownloadActive) return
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
                        OfflineDownloadBridge.isMusicPlaying = false
                        player?.pause()
                        fadeJob?.cancel()
                        fadeJob = null
                        outgoingPlayer?.pause()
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
        finishCrossfade()
        desiredPlaying = false
        wasPlayingBeforeInterruption = false
        OfflineDownloadBridge.isMusicPlaying = false
        positionJob?.cancel()
        clearItemObservers()
        player?.pause()
        activeTapState?.isActive = false
        _state.update {
            it.copy(
                status = PlaybackStatus.Error,
                error = message,
                buffering = false,
                playbackInstanceId = loadGeneration,
            )
        }
    }

    private fun observePlayerItem(item: AVPlayerItem, gen: Long) {
        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            if (gen != loadGeneration) return@addObserverForName
            finishCrossfade()
            desiredPlaying = false
            OfflineDownloadBridge.isMusicPlaying = false
            positionJob?.cancel()
            activeTapState?.isActive = false
            BassMeterBus.reset()
            _state.update { cur ->
                cur.copy(
                    status = PlaybackStatus.Ended,
                    buffering = false,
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
    }

    private fun startPolling(gen: Long) {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive && gen == loadGeneration) {
                delay(if (playbackStartedGen == gen) 250L else 50L)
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
                    // Pulse settings can change while this item is already playing.
                    tryAttachOptionalAudioTap(item, gen)
                    activeTapState?.isActive = desiredPlaying && BassMeterBus.captureEnabled
                    if (desiredPlaying && playbackStartedGen != gen) {
                        avPlayer.play()
                        playbackStartedGen = gen
                        startCrossfade()
                    }
                    val nextStatus = when {
                        !desiredPlaying -> PlaybackStatus.Paused
                        playbackStartedGen == gen -> PlaybackStatus.Playing
                        else -> PlaybackStatus.Loading
                    }
                    _state.update {
                        it.copy(
                            status = nextStatus,
                            positionSec = safePos,
                            durationSec = safeDur,
                            error = null,
                            buffering = desiredPlaying && avPlayer.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate,
                            playbackInstanceId = gen,
                            bufferedPositionSec = maxOf(it.bufferedPositionSec, safePos),
                        )
                    }
                    if (!desiredPlaying) {
                        break
                    }
                } else {
                    _state.update {
                        it.copy(positionSec = safePos, durationSec = safeDur, buffering = desiredPlaying, playbackInstanceId = gen)
                    }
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
        audioTapAttemptedGen = -1L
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
        val tapState = IosBeatTapState().apply {
            isActive = BassMeterBus.captureEnabled && desiredPlaying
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
                    storage?.asStableRef<IosBeatTapState>()?.dispose()
                }
                prepare = staticCFunction { tap, _, processingFormat ->
                    val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosBeatTapState>()?.get()
                        ?: return@staticCFunction
                    val desc = processingFormat?.pointed ?: return@staticCFunction
                    state.onPrepare(
                        sampleRate = desc.mSampleRate,
                        channels = desc.mChannelsPerFrame.toInt(),
                        formatFlags = desc.mFormatFlags,
                        bitsPerChannel = desc.mBitsPerChannel.toInt(),
                    )
                }
                unprepare = staticCFunction { tap ->
                    val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosBeatTapState>()?.get()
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
                    val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosBeatTapState>()?.get()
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
        val isOutgoingTap = item === outgoingPlayer?.currentItem
        val isIncomingTap = outgoingPlayer != null && item === player?.currentItem
        if (isOutgoingTap) {
            outgoingTapState = tapState
            tapState.isActive = false
        } else {
            activeTapState?.isActive = false
            activeTapState = tapState
            if (isIncomingTap) incomingTapState = tapState
        }
        if (isIncomingTap || isOutgoingTap) {
            if (fadeDjMode) {
                applyCrossfadeProgress(currentCrossfadeProgress())
            } else {
                tapState.disableDjBands()
            }
        }
        return true
    }

    private fun tryAttachOptionalAudioTap(item: AVPlayerItem, gen: Long) {
        val needsTap = BassMeterBus.captureEnabled || (fadeDjMode && outgoingPlayer != null)
        if (!needsTap || audioTapAttemptedGen == gen) return
        audioTapAttemptedGen = gen
        if (attachBeatAudioTap(item)) audioTapAttachedGen = gen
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

private class IosBeatTapState {
    @kotlin.concurrent.Volatile
    var isActive: Boolean = true
    private var sampleRate: Double = 44_100.0
    private var channels: Int = 2
    private var isFloat: Boolean = true
    private var isNonInterleaved: Boolean = true
    private var isSignedInt16: Boolean = false
    private var bassMeter: BassMeter = BassMeter(sampleRate = 44_100f, channels = 2)
    @kotlin.concurrent.Volatile
    private var djBandsEnabled: Boolean = false
    @kotlin.concurrent.Volatile
    var canProcessDjBands: Boolean = false
        private set
    @kotlin.concurrent.Volatile
    private var lowGain: Float = 1f
    @kotlin.concurrent.Volatile
    private var midGain: Float = 1f
    @kotlin.concurrent.Volatile
    private var highGain: Float = 1f
    private var crossover: ThreeBandCrossover = ThreeBandCrossover()
    private var ch0Scratch: FloatArray = FloatArray(2048)
    private var ch1Scratch: FloatArray = FloatArray(2048)
    private var interleavedScratch: FloatArray = FloatArray(4096)

    fun onPrepare(sampleRate: Double, channels: Int, formatFlags: UInt, bitsPerChannel: Int) {
        val sr = if (sampleRate < 8_000.0) 44_100.0 else sampleRate
        this.sampleRate = sr
        this.channels = channels.coerceAtLeast(1)
        this.isFloat = (formatFlags and kAudioFormatFlagIsFloat) != 0u && bitsPerChannel == 32
        this.isNonInterleaved = (formatFlags and kAudioFormatFlagIsNonInterleaved) != 0u
        this.isSignedInt16 = (formatFlags and kAudioFormatFlagIsSignedInteger) != 0u && bitsPerChannel == 16
        this.bassMeter = BassMeter(sampleRate = sr.toFloat(), channels = this.channels)
        this.crossover = ThreeBandCrossover(sampleRate = sr, channels = this.channels)
        this.canProcessDjBands = this.isFloat || this.isSignedInt16
    }

    fun onUnprepare() {
        if (isActive) BassMeterBus.reset()
    }

    fun setDjBandGains(low: Float, mid: Float, high: Float) {
        lowGain = low
        midGain = mid
        highGain = high
        djBandsEnabled = true
    }

    fun disableDjBands() {
        djBandsEnabled = false
        lowGain = 1f
        midGain = 1f
        highGain = 1f
    }

    fun processAudioBuffers(bufferListPtr: CPointer<AudioBufferList>, frames: Int) {
        val meterActive = isActive && BassMeterBus.captureEnabled
        val processDjBands = djBandsEnabled && canProcessDjBands
        if (!meterActive && !processDjBands) return
        val list = bufferListPtr.pointed
        val numBuffers = list.mNumberBuffers.toInt()
        if (numBuffers <= 0 || frames <= 0) return
        val filter = crossover
        val bandLow = lowGain
        val bandMid = midGain
        val bandHigh = highGain

        if (isFloat) {
            if (isNonInterleaved) {
                val ptr0 = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return
                if (processDjBands) {
                    for (channel in 0 until minOf(numBuffers, channels)) {
                        val channelPtr = list.mBuffers[channel].mData?.reinterpret<FloatVar>() ?: continue
                        for (i in 0 until frames) {
                            channelPtr[i] = filter.process(channel, channelPtr[i], bandLow, bandMid, bandHigh)
                        }
                    }
                }
                if (!meterActive) return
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
            } else {
                val chCount = list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels)
                val totalSamples = frames * chCount
                val ptr = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return
                if (processDjBands) {
                    for (i in 0 until totalSamples) {
                        val channel = i % chCount
                        ptr[i] = filter.process(channel, ptr[i], bandLow, bandMid, bandHigh)
                    }
                }
                if (!meterActive) return
                if (interleavedScratch.size < totalSamples) {
                    interleavedScratch = FloatArray(totalSamples)
                }
                for (i in 0 until totalSamples) {
                    interleavedScratch[i] = ptr[i]
                }
                bassMeter.processInterleavedFloat(interleavedScratch, frames, chCount)
            }
        } else if (isSignedInt16) {
            val chCount = if (isNonInterleaved) 1 else list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels)
            val ptr0 = list.mBuffers[0].mData?.reinterpret<ShortVar>() ?: return
            if (processDjBands) {
                if (isNonInterleaved) {
                    for (channel in 0 until minOf(numBuffers, channels)) {
                        val channelPtr = list.mBuffers[channel].mData?.reinterpret<ShortVar>() ?: continue
                        for (i in 0 until frames) {
                            val sample = channelPtr[i] / 32768f
                            val processed = filter.process(channel, sample, bandLow, bandMid, bandHigh)
                            channelPtr[i] = (processed.coerceIn(-1f, 1f) * 32768f).roundToInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                } else {
                    val totalSamples = frames * chCount
                    for (i in 0 until totalSamples) {
                        val channel = i % chCount
                        val sample = ptr0[i] / 32768f
                        val processed = filter.process(channel, sample, bandLow, bandMid, bandHigh)
                        ptr0[i] = (processed.coerceIn(-1f, 1f) * 32768f).roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                }
            }
            if (!meterActive) return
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
    }
}
