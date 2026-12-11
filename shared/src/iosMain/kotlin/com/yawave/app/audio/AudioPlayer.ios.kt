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
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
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
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerStatusFailed
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.allowsExternalPlayback
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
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
        val gen = ++loadGeneration
        prepareJob?.cancel()
        prepareJob = null
        clearItemObservers()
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
            return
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
        avPlayer.volume = loudness.gainFor(volume)
        avPlayer.muted = muted

        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            if (gen != loadGeneration) return@addObserverForName
            desiredPlaying = false
            positionJob?.cancel()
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
        clearItemObservers()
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
        if (_state.value.status != PlaybackStatus.Idle && _state.value.status != PlaybackStatus.Error) {
            _state.update { it.copy(status = PlaybackStatus.Paused) }
        }
    }

    override fun stop() {
        loadGeneration++
        prepareJob?.cancel()
        prepareJob = null
        wasPlayingBeforeInterruption = false
        desiredPlaying = false
        clearItemObservers()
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
        player?.volume = loudness.gainFor(this.volume)
    }

    override fun setLoudness(loudness: AudioLoudness) {
        this.loudness = loudness
        player?.volume = loudness.gainFor(this.volume)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        player?.muted = muted
    }

    override fun release() {
        loadGeneration++
        prepareJob?.cancel()
        prepareJob = null
        clearItemObservers()
        clearSessionObservers()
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
