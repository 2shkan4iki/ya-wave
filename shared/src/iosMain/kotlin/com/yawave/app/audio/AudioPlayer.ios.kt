@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class,
)

package com.yawave.app.audio

import com.yawave.app.network.OfflineDownloadBridge
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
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
import kotlinx.cinterop.objcPtr
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
import platform.AVFAudio.outputLatency
import platform.AVFAudio.setActive
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVAudioTimePitchAlgorithmSpectral
import platform.AVFoundation.AVAudioTimePitchAlgorithmVarispeed
import platform.AVFoundation.AVKeyValueStatusLoaded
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
import platform.AVFoundation.AVPlayerStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPaused
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.AVURLAssetHTTPUserAgentKey
import platform.AVFoundation.allowsExternalPlayback
import platform.AVFoundation.asset
import platform.AVFoundation.audioMix
import platform.AVFoundation.audioTimePitchAlgorithm
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.cancelLoading
import platform.AVFoundation.cancelPendingPrerolls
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
import platform.AVFoundation.prerollAtRate
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.statusOfValueForKey
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.tracks
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.volume
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.kAudioFormatFlagIsFloat
import platform.CoreAudioTypes.kAudioFormatFlagIsNonInterleaved
import platform.CoreAudioTypes.kAudioFormatFlagIsSignedInteger
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.kCMTimeZero
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.MediaToolbox.MTAudioProcessingTapCallbacks
import platform.MediaToolbox.MTAudioProcessingTapCreate
import platform.MediaToolbox.MTAudioProcessingTapGetSourceAudio
import platform.MediaToolbox.MTAudioProcessingTapGetStorage
import platform.MediaToolbox.MTAudioProcessingTapRef
import platform.MediaToolbox.MTAudioProcessingTapRefVar
import platform.MediaToolbox.kMTAudioProcessingTapCallbacksVersion_0
import platform.MediaToolbox.kMTAudioProcessingTapCreationFlag_PostEffects
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_attr_make_with_qos_class
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_queue_t
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite

actual fun createAudioPlayer(): AudioPlayer = IosAudioPlayer()

private class SerialDispatchQueueDispatcher(
    private val queue: dispatch_queue_t,
) : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatch_async(queue) {
            block.run()
        }
    }
}

internal class IosAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()
    override val supportsPlaybackRateControl: Boolean = true
    override val supportsSyncDualDeck: Boolean = true

    private companion object {
        private const val MAX_FALLBACK_DOWNLOAD_BYTES = 25L * 1024L * 1024L
        private const val FALLBACK_BUFFER_SIZE = 16_384
        private const val READY_TIMEOUT_MS = 30_000L
        private const val PRELOAD_READY_TIMEOUT_MS = 25_000L
        private const val SYNC_DECK_READY_TIMEOUT_MS = 25_000L
        private const val MANUAL_SWITCH_FADEOUT_MS = 180L
        private const val INTERRUPTED_CROSSFADE_FADEOUT_MS = 120L
        private const val QOS_USER_INITIATED: UInt = 0x19u // QOS_CLASS_USER_INITIATED
    }

    private val avQueue: dispatch_queue_t = dispatch_queue_create(
        "com.yawave.audio.avplayer",
        dispatch_queue_attr_make_with_qos_class(
            attr = null, // DISPATCH_QUEUE_SERIAL
            qos_class = QOS_USER_INITIATED,
            relative_priority = 0,
        ),
    )
    private val avDispatcher: CoroutineDispatcher = SerialDispatchQueueDispatcher(avQueue)
    private val scope = CoroutineScope(SupervisorJob() + avDispatcher)
    private val httpClientLazy = lazy {
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                requestTimeoutMillis = 10_000
                socketTimeoutMillis = 8_000
            }
        }
    }
    private val httpClient: HttpClient
        get() = httpClientLazy.value

    private data class RetiringDeck(
        val player: AVPlayer,
        val tapState: IosBeatTapState?,
        val tempFilePath: String?,
        var job: Job? = null,
    )

    private val retiringDecks = mutableListOf<RetiringDeck>()

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var player: AVPlayer? = null
    private var outgoingPlayer: AVPlayer? = null
    private var fadeJob: Job? = null
    private var fadeDurationMs = 0L
    private var fadeElapsedMs = 0L
    private var fadeDjMode = false
    private var djMixEnabled = false
    private var activeDjSettings: DjMixSettings = DjMixSettings()
    private var fadeDjSettings: DjMixSettings = DjMixSettings()
    private var fadeQuantizedSwapPoint: Float? = null
    private var fadeOutgoingBpm: Float? = null
    private var fadeIncomingBpm: Float? = null
    private var fadeIncomingGainTrim: Float = 1f
    private var incomingTrimLatched: Boolean = false
    private var pendingCueInSec: Float = 0f
    private var loadingCuePositionSec: Float = 0f
    private var currentPlaybackRate: Float = 1f
    private var lastIncomingRate: Float = 1f
    private var lastIncomingPreservePitch: Boolean = false
    private var lastIncomingRateUpdateMark: TimeMark? = null
    private var lastOutgoingRate: Float = 1f
    private var lastOutgoingPreservePitch: Boolean = false
    private var lastOutgoingRateUpdateMark: TimeMark? = null
    private var syncPlaybackRate: Float = 1f
    private var syncPreservePitch: Boolean = false
    private var incomingGain = 1f
    private var outgoingGain = 1f
    private var endObserver: NSObjectProtocol? = null
    private var failedObserver: NSObjectProtocol? = null
    private var interruptionObserver: NSObjectProtocol? = null
    private var routeChangeObserver: NSObjectProtocol? = null
    private var positionJob: Job? = null
    private var prepareJob: Job? = null
    private val loadGenerationAtomic = AtomicLong(0L)
    private val loadGeneration: Long
        get() = loadGenerationAtomic.load()
    private var avQueueStatus: PlaybackStatus = PlaybackStatus.Idle
    private var crossfadeGateWaiting: Boolean = false

    private fun isAvPlayerActivelyPlaying(avPlayer: AVPlayer): Boolean =
        avPlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying && avPlayer.rate > 0f
    private var playbackStartedGen: Long = -1L
    private var pendingSeekGen: Long = -1L
    private data class PendingSeekState(
        val seq: Long,
        val targetMs: Long,
        val mark: TimeMark,
    )

    @Volatile
    private var pendingSeek: PendingSeekState? = null
    private val pendingSeekSeqGen = AtomicLong(0L)

    private data class PositionSnapshot(
        val positionMs: Long,
        val mark: TimeSource.Monotonic.ValueTimeMark,
        val rate: Float,
        val isPlaying: Boolean,
    )

    @Volatile
    private var positionSnapshot: PositionSnapshot? = null
    private var cueInAppliedGen: Long = -1L
    private var audioTapAttachedGen: Long = -1L
    private var audioTapAttemptedGen: Long = -1L
    private var tapDisabledForGen: Long = -1L
    private var tapFreeRetryAttemptedForGen: Long = -1L
    private var stalledPlayRetryGen: Long = -1L
    private var lastProbeSucceededForGen: Long = -1L
    private var directStreamOfflineBypassUntil: TimeMark? = null
    private var activeTapState: IosBeatTapState? = null
    private var incomingTapState: IosBeatTapState? = null
    private var outgoingTapState: IosBeatTapState? = null
    private var syncDeckBPlayer: AVPlayer? = null
    private var syncDeckBItem: AVPlayerItem? = null
    private var syncDeckBTapState: IosBeatTapState? = null
    private var syncDeckBGen: Long = 0L
    private var syncDeckBPrepared: Boolean = false
    private var syncDeckBPendingStart: Boolean = false
    private var syncDeckBPrepareJob: Job? = null
    private var syncDeckBPollJob: Job? = null
    private var syncDeckBCueInSec: Float = 0f
    private var syncDeckBUrl: String? = null
    private var syncDeckBDetectedFormat: DetectedAudioFormat? = null
    private var syncTransitionActive: Boolean = false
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
    private var preloadedTapState: IosBeatTapState? = null
    private var preloadedTracksResolved: Boolean = false
    private var preloadedPrerollStarted: Boolean = false
    private var preloadedDetectedFormat: DetectedAudioFormat? = null
    private var preloadJob: Job? = null
    private var preloadReadyJob: Job? = null
    private var audioSessionConfigured = false
    private var audioSessionActive = false

    private data class ProbeResult(
        val format: DetectedAudioFormat?,
        val httpSucceeded: Boolean,
    )
    private var desiredPlaying: Boolean = false
    private var wasPlayingBeforeInterruption: Boolean = false
    private var volume: Float = 0.8f
    private var normalizeVolume: Boolean = false
    private var activeNormGainDb: Float = 0f
    private var outgoingNormGainDb: Float = 0f
    private var preloadedNormGainDb: Float = 0f
    private var syncDeckBNormGainDb: Float = 0f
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
        runOnAvQueue {
            configureAudioSession()
            registerSessionObservers()
        }
    }

    override fun setDjSettings(settings: DjMixSettings, enabled: Boolean) {
        if (released) return
        val clean = settings.sanitized()
        runOnAvQueue {
            activeDjSettings = clean
            djMixEnabled = enabled
        }
    }

    override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
        loadInternal(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = null,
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
        loadInternal(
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
        loadInternal(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationGainDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    private fun loadInternal(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float?,
        startPositionSec: Float,
    ) {
        if (released) return
        val cue = if (startPositionSec.isFinite() && startPositionSec > 0f) startPositionSec else 0f
        val gen = loadGenerationAtomic.incrementAndFetch()
        // Publish the new playbackInstanceId synchronously BEFORE dispatching onto avQueue so
        // AppStore reads the matching expectedAudioInstance immediately after load() returns.
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cue,
            buffering = autoPlay,
            playbackInstanceId = gen,
            playbackRate = 1f,
        )
        runOnAvQueue {
            if (gen != loadGeneration) return@runOnAvQueue
            executeLoadOnAvQueue(
                gen = gen,
                url = url,
                userAgent = userAgent,
                autoPlay = autoPlay,
                expectFlac = expectFlac,
                normalizationGainDb = normalizationGainDb,
                cue = cue,
            )
        }
    }

    private fun executeLoadOnAvQueue(
        gen: Long,
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float?,
        cue: Float,
    ) {
        if (gen != loadGeneration) return
        pendingCueInSec = cue
        cueInAppliedGen = -1L
        syncPlaybackRate = 1f
        syncPreservePitch = false
        currentPlaybackRate = 1f
        lastIncomingRate = 1f
        lastIncomingPreservePitch = false
        lastIncomingRateUpdateMark = null

        val resolvedNormDb = when {
            normalizationGainDb != null && normalizationGainDb.isFinite() -> normalizationGainDb
            preloadedUrl == url -> preloadedNormGainDb
            else -> 0f
        }

        // Smoothly fade out any currently audible deck(s) instead of abruptly cutting off
        // on manual track switches or rapid skips.
        if (outgoingPlayer != null) {
            val outGain = volumeToGain(volume) * outgoingGain * normLinearFor(outgoingNormGainDb)
            retireCurrentOutgoing(durationMs = INTERRUPTED_CROSSFADE_FADEOUT_MS, initialGain = outGain)
        }
        val activePlayer = player
        if (activePlayer != null && activePlayer.currentItem != null && avQueueStatus == PlaybackStatus.Playing) {
            val activeEffectiveGain = volumeToGain(volume) * incomingGain * normLinearFor(activeNormGainDb)
            val oldTap = activeTapState
            val oldTemp = lastTempFilePath
            clearItemObservers()
            player = null
            activeTapState = null
            incomingTapState = null
            lastTempFilePath = null
            BassMeterBus.reset()
            retireDeckSmoothly(
                deckPlayer = activePlayer,
                deckTapState = oldTap,
                deckTempPath = oldTemp,
                durationMs = MANUAL_SWITCH_FADEOUT_MS,
                initialGain = activeEffectiveGain,
            )
        }

        activeNormGainDb = resolvedNormDb
        beginLoad(gen = gen, url = url, userAgent = userAgent, autoPlay = autoPlay, expectFlac = expectFlac, preserveOutgoing = false)
    }

    override fun crossfadeTo(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        durationSec: Float,
        djMode: Boolean,
    ) {
        crossfadeToInternal(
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
            normalizationGainDb = null,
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
        crossfadeToInternal(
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
        crossfadeToInternal(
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
            normalizationGainDb = null,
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
        crossfadeToInternal(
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
            normalizationGainDb = null,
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
        crossfadeToInternal(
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
            normalizationGainDb = normalizationGainDb,
        )
    }

    private fun crossfadeToInternal(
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
        normalizationGainDb: Float?,
    ) {
        if (released) return
        val cue = if (seekToSec.isFinite() && seekToSec > 0f) seekToSec else 0f
        val gen = loadGenerationAtomic.incrementAndFetch()
        // Publish the new playbackInstanceId synchronously BEFORE dispatching onto avQueue so
        // AppStore reads the matching expectedAudioInstance immediately after crossfadeTo() returns.
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = cue,
            buffering = true,
            playbackInstanceId = gen,
            playbackRate = 1f,
        )
        runOnAvQueue {
            if (gen != loadGeneration) return@runOnAvQueue
            val status = avQueueStatus
            val hasValidDuration = durationSec.isFinite() && durationSec > 0f
            val resolvedNormDb = when {
                normalizationGainDb != null && normalizationGainDb.isFinite() -> normalizationGainDb
                preloadedUrl == url -> preloadedNormGainDb
                else -> 0f
            }

            // Rapid skip while previous track is STILL audibly playing as outgoingPlayer
            // and the prior incoming track is still Loading: keep outgoingPlayer alive and
            // simply replace the pending incoming load with the new URL!
            if (status == PlaybackStatus.Loading && outgoingPlayer != null && hasValidDuration) {
                fadeJob?.cancel()
                fadeJob = null
                prepareJob?.cancel()
                prepareJob = null
                clearItemObservers()
                player?.let { abandoned ->
                    abandoned.pause()
                    abandoned.currentItem?.let(::evictPlayerItem)
                    abandoned.replaceCurrentItemWithPlayerItem(null)
                }
                player = null
                incomingTapState?.let {
                    it.clearDjFrame(smooth = false)
                    it.isActive = false
                }
                incomingTapState = null
                activeTapState = null
                deleteTempFile(lastTempFilePath)
                lastTempFilePath = null

                val cleanSettings = djSettings.sanitized()
                fadeDjSettings = cleanSettings
                fadeIncomingBpm = incomingBpm?.takeIf { it.isFinite() && it > 20f }
                fadeQuantizedSwapPoint = DjMixEvaluator.resolveQuantizedSwapPoint(
                    settings = cleanSettings,
                    beatPhase01 = DjTelemetryBus.beatPhase01,
                    beatConfidence = DjTelemetryBus.bpmConfidence,
                )
                if (normalizeVolume) {
                    fadeIncomingGainTrim = 1f
                    incomingTrimLatched = true
                } else if (incomingGainTrim != null && incomingGainTrim.isFinite()) {
                    fadeIncomingGainTrim = incomingGainTrim.coerceIn(0.5f, 2.0f)
                    incomingTrimLatched = true
                } else {
                    fadeIncomingGainTrim = 1f
                    incomingTrimLatched = false
                }
                pendingCueInSec = if (seekToSec.isFinite() && seekToSec > 0f) seekToSec else 0f
                cueInAppliedGen = -1L
                currentPlaybackRate = 1f
                lastIncomingRate = 1f
                lastIncomingPreservePitch = false
                lastIncomingRateUpdateMark = null
                activeNormGainDb = resolvedNormDb
                fadeDurationMs = (durationSec.coerceIn(0.5f, 35f) * 1000f).toLong()
                fadeElapsedMs = 0L
                fadeDjMode = djMode
                incomingGain = 0f
                outgoingGain = 1f
                outgoingPlayer?.let { out ->
                    applyDeckGain(out, outgoingTapState, volumeToGain(volume) * normLinearFor(outgoingNormGainDb))
                }
                beginLoad(gen = gen, url = url, userAgent = userAgent, autoPlay = true, expectFlac = expectFlac, preserveOutgoing = true)
                return@runOnAvQueue
            }

            val current = player
            if (current == null || status != PlaybackStatus.Playing || !hasValidDuration) {
                executeLoadOnAvQueue(
                    gen = gen,
                    url = url,
                    userAgent = userAgent,
                    autoPlay = true,
                    expectFlac = expectFlac,
                    normalizationGainDb = normalizationGainDb,
                    cue = cue,
                )
                return@runOnAvQueue
            }

            // If a crossfade is already running while incoming is Playing, smoothly ramp
            // the old outgoingPlayer to 0f over 120ms instead of abruptly pausing it.
            if (outgoingPlayer != null) {
                val outGain = volumeToGain(volume) * outgoingGain * normLinearFor(outgoingNormGainDb)
                retireCurrentOutgoing(durationMs = INTERRUPTED_CROSSFADE_FADEOUT_MS, initialGain = outGain)
            }
            releaseSyncDeckBOnly()
            syncTransitionActive = false
            DjTelemetryBus.snapshotOutgoingTelemetry()
            val cleanSettings = djSettings.sanitized()
            fadeDjSettings = cleanSettings
            fadeOutgoingBpm = outgoingBpm?.takeIf { it.isFinite() && it > 20f } ?: DjTelemetryBus.lastOutgoingBpm
            fadeIncomingBpm = incomingBpm?.takeIf { it.isFinite() && it > 20f }
            fadeQuantizedSwapPoint = DjMixEvaluator.resolveQuantizedSwapPoint(
                settings = cleanSettings,
                beatPhase01 = DjTelemetryBus.beatPhase01,
                beatConfidence = DjTelemetryBus.bpmConfidence,
            )
            if (normalizeVolume) {
                fadeIncomingGainTrim = 1f
                incomingTrimLatched = true
            } else if (incomingGainTrim != null && incomingGainTrim.isFinite()) {
                fadeIncomingGainTrim = incomingGainTrim.coerceIn(0.5f, 2.0f)
                incomingTrimLatched = true
            } else {
                fadeIncomingGainTrim = 1f
                incomingTrimLatched = false
            }
            pendingCueInSec = if (seekToSec.isFinite() && seekToSec > 0f) seekToSec else 0f
            cueInAppliedGen = -1L
            currentPlaybackRate = 1f
            lastIncomingRate = 1f
            lastIncomingPreservePitch = false
            lastIncomingRateUpdateMark = null
            lastOutgoingRate = 1f
            lastOutgoingPreservePitch = false
            lastOutgoingRateUpdateMark = null
            DjTelemetryBus.resetTrack()
            outgoingPlayer = current
            outgoingTempFilePath = lastTempFilePath
            lastTempFilePath = null
            outgoingTapState = activeTapState
            outgoingTapState?.isActive = false
            activeTapState = null
            incomingTapState = null
            outgoingNormGainDb = activeNormGainDb
            activeNormGainDb = resolvedNormDb
            fadeDurationMs = (durationSec.coerceIn(0.5f, 35f) * 1000f).toLong()
            fadeElapsedMs = 0L
            fadeDjMode = djMode
            incomingGain = 0f
            outgoingGain = 1f
            player = null
            // Never hot-swap outgoingItem.audioMix mid-playback; if outgoingTapState is null,
            // applyCrossfadeProgress falls back cleanly to scalar AVPlayer.volume fade.
            beginLoad(gen = gen, url = url, userAgent = userAgent, autoPlay = true, expectFlac = expectFlac, preserveOutgoing = true)
        }
    }

    private fun beginLoad(
        gen: Long,
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        preserveOutgoing: Boolean,
    ) {
        if (gen != loadGeneration) return
        if (!preserveOutgoing) {
            finishCrossfade()
            releaseSyncDeckBOnly()
            syncTransitionActive = false
        }
        crossfadeGateWaiting = false
        playbackStartedGen = -1L
        pendingSeekGen = -1L
        pendingSeekSeqGen.incrementAndFetch()
        pendingSeek = null
        cueInAppliedGen = -1L
        tapDisabledForGen = -1L
        tapFreeRetryAttemptedForGen = -1L
        stalledPlayRetryGen = -1L
        lastProbeSucceededForGen = -1L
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

        val candidateItem = if (preloadedUrl == url) preloadedItem else null
        val candidatePlayer = if (candidateItem != null) preloadPlayer else null
        val canPromotePreload = candidateItem != null &&
            candidatePlayer != null &&
            candidateItem.status != AVPlayerItemStatusFailed
        val readyPreloadedItem = if (canPromotePreload) candidateItem else null
        val readyPreloadedPlayer = if (canPromotePreload) candidatePlayer else null
        val readyPreloadedTapState = if (canPromotePreload) preloadedTapState else null
        val readyPreloadedFormat = if (canPromotePreload) preloadedDetectedFormat else null
        if (canPromotePreload) {
            preloadedUrl = null
            preloadedItem = null
            preloadPlayer = null
            preloadedTapState = null
            preloadedTracksResolved = false
            preloadedPrerollStarted = false
            preloadedDetectedFormat = null
            preloadedNormGainDb = 0f
            preloadJob?.cancel()
            preloadJob = null
            preloadReadyJob?.cancel()
            preloadReadyJob = null
        } else {
            clearPreloadInternal()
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
        loadingCuePositionSec = pendingCueInSec.coerceAtLeast(0f)
        currentPlaybackRate = 1f
        updatePositionSnapshot(
            positionMs = (loadingCuePositionSec * 1000f).toLong(),
            rate = 1f,
            isPlaying = false,
        )
        avQueueStatus = PlaybackStatus.Loading
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Loading,
            positionSec = loadingCuePositionSec,
            buffering = autoPlay,
            playbackInstanceId = gen,
            playbackRate = 1f,
        )

        if (readyPreloadedItem != null && readyPreloadedPlayer != null) {
            currentDetectedFormat = readyPreloadedFormat
            readyPreloadedItem.preferredForwardBufferDuration = 15.0
            attachAndStartItem(
                gen = gen,
                nsUrl = nsUrl,
                userAgent = "",
                overrideMimeType = null,
                autoPlay = autoPlay,
                readyItem = readyPreloadedItem,
                readyPlayer = readyPreloadedPlayer,
                readyTapState = readyPreloadedTapState,
            )
            return
        }

        val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
        if (isRemote && !expectFlac && directStreamOfflineBypassUntil?.let { it.elapsedNow() < 5.minutes } == true) {
            player?.pause()
            if (!preserveOutgoing) {
                player?.currentItem?.let(::evictPlayerItem)
                player?.replaceCurrentItemWithPlayerItem(null)
            }
            if (tryFallbackDownload(gen, "Не удалось загрузить аудио")) {
                return
            }
        }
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
        // Keep current player running until probeRemoteFormat resolves so there is no dead-silence gap.
        prepareJob = scope.launch {
            val probed = probeRemoteFormat(url, userAgent, expectFlac)
            if (gen != loadGeneration) return@launch
            if (probed.httpSucceeded) {
                lastProbeSucceededForGen = gen
            }
            currentDetectedFormat = probed.format
            attachAndStartItem(
                gen = gen,
                nsUrl = nsUrl,
                userAgent = userAgent,
                overrideMimeType = probed.format?.mimeType,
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
                put(AVURLAssetHTTPUserAgentKey, userAgent)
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
        val useSpectralPitch = (djMixEnabled && activeDjSettings.keyLock) ||
            (fadeDjMode && fadeDjSettings.keyLock) ||
            syncPreservePitch
        item.audioTimePitchAlgorithm = if (useSpectralPitch) {
            AVAudioTimePitchAlgorithmSpectral
        } else {
            AVAudioTimePitchAlgorithmVarispeed
        }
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
        readyTapState: IosBeatTapState? = null,
    ) {
        if (gen != loadGeneration) {
            readyTapState?.isActive = false
            readyPlayer?.pause()
            readyPlayer?.replaceCurrentItemWithPlayerItem(null)
            readyItem?.let(::evictPlayerItem)
            return
        }
        clearItemObservers()
        if (autoPlay || desiredPlaying) {
            configureAudioSession()
        }

        val isLocalFile = nsUrl.scheme?.equals("file", ignoreCase = true) == true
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
            if (!isLocalFile) {
                readyPlayer.cancelPendingPrerolls()
            }
            readyPlayer.automaticallyWaitsToMinimizeStalling = !isLocalFile
            if (readyPlayer.rate != 0f) {
                readyPlayer.pause()
            }
            player = readyPlayer
            avPlayer = readyPlayer
            item = readyItem
            if (readyTapState != null) {
                activeTapState?.isActive = false
                activeTapState = readyTapState
                if (outgoingPlayer != null) {
                    incomingTapState = readyTapState
                }
                audioTapAttachedGen = gen
                audioTapAttemptedGen = gen
            } else if (item.audioMix != null) {
                audioTapAttachedGen = gen
                audioTapAttemptedGen = gen
            }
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
            avPlayer.automaticallyWaitsToMinimizeStalling = !isLocalFile
            avPlayer.pause()
            avPlayer.currentItem?.let { oldItem ->
                if (!sameObjC(oldItem, item)) {
                    evictPlayerItem(oldItem)
                }
            }
            avPlayer.replaceCurrentItemWithPlayerItem(item)
        }
        if (outgoingPlayer != null) {
            applyCrossfadeProgress(currentCrossfadeProgress())
        } else {
            applyActivePlayerGain()
        }
        avPlayer.muted = muted

        observePlayerItem(item, gen)

        if (needsAudioTap() && item.audioMix == null && tapDisabledForGen != gen) {
            if (item.asset.statusOfValueForKey("tracks", null) == AVKeyValueStatusLoaded ||
                item.status == AVPlayerItemStatusReadyToPlay
            ) {
                tryAttachOptionalAudioTap(item, gen)
            } else {
                item.asset.loadValuesAsynchronouslyForKeys(listOf("tracks")) {
                    runOnAvQueue {
                        if (gen == loadGeneration &&
                            playbackStartedGen != gen &&
                            sameObjC(player?.currentItem, item) &&
                            item.audioMix == null &&
                            tapDisabledForGen != gen
                        ) {
                            tryAttachOptionalAudioTap(item, gen)
                        }
                    }
                }
            }
        }

        if (autoPlay && item.status == AVPlayerItemStatusReadyToPlay) {
            startReadyPlayer(avPlayer, item, gen)
        } else if (!autoPlay) {
            avPlayer.pause()
        }
        startPolling(gen)
    }

    private suspend fun probeRemoteFormat(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
    ): ProbeResult = withContext(Dispatchers.Default) {
        val fallback = if (expectFlac) {
            null
        } else {
            DetectedAudioFormat("audio/mpeg", "mp3")
        }
        try {
            httpClient.prepareGet(url) {
                header(HttpHeaders.Range, "bytes=0-15")
                if (userAgent.isNotBlank()) {
                    header(HttpHeaders.UserAgent, userAgent)
                }
            }.execute { resp ->
                if (!resp.status.isSuccess()) return@execute ProbeResult(format = null, httpSucceeded = false)
                val ct = resp.headers[HttpHeaders.ContentType]
                if (!isGenericBinaryContentType(ct)) {
                    return@execute ProbeResult(format = null, httpSucceeded = true)
                }
                val channel = resp.bodyAsChannel()
                val buf = ByteArray(16)
                var total = 0
                while (total < buf.size) {
                    coroutineContext.ensureActive()
                    val n = channel.readAvailable(buf, total, buf.size - total)
                    if (n < 0) break
                    if (n == 0) {
                        if (channel.isClosedForRead) break
                        continue
                    }
                    total += n
                }
                channel.cancel(null)
                if (total <= 0) return@execute ProbeResult(format = null, httpSucceeded = true)
                val bytes = if (total == buf.size) buf else buf.copyOf(total)
                ProbeResult(format = detectAudioFormatFromMagic(bytes) ?: fallback, httpSucceeded = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ProbeResult(format = null, httpSucceeded = false)
        }
    }

    private fun tryFallbackDownload(gen: Long, originalError: String): Boolean {
        if (gen != loadGeneration || fallbackDownloadAttempted) return false
        if (currentExpectFlac) return false
        val remoteUrl = currentLoadUrl ?: return false
        if (!remoteUrl.startsWith("http://", ignoreCase = true) && !remoteUrl.startsWith("https://", ignoreCase = true)) {
            return false
        }

        val resumeSec = currentPlayerPositionSec()
        if (resumeSec > 0f) {
            pendingCueInSec = resumeSec
            loadingCuePositionSec = resumeSec
            cueInAppliedGen = -1L
        }
        fallbackDownloadAttempted = true
        finishCrossfade(immediate = true)
        clearItemObservers()
        incomingTapState?.let {
            it.clearDjFrame()
            it.isActive = false
        }
        incomingTapState = null
        activeTapState?.isActive = false
        activeTapState = null
        BassMeterBus.reset()
        player?.currentItem?.audioMix = null
        player?.pause()
        avQueueStatus = PlaybackStatus.Loading
        _state.update {
            it.copy(
                status = PlaybackStatus.Loading,
                positionSec = if (resumeSec > 0f) resumeSec else it.positionSec,
                error = null,
                playbackRate = 1f,
            )
        }

        val ua = currentUserAgent
        val prevFormat = currentDetectedFormat
        prepareJob?.cancel()
        prepareJob = scope.launch {
            val localPath = withContext(Dispatchers.Default) {
                downloadToTempAudioFile(remoteUrl, ua, prevFormat)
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
                directStreamOfflineBypassUntil = null
                reportError(originalError)
            }
        }
        return true
    }

    private suspend fun downloadToTempAudioFile(
        url: String,
        userAgent: String,
        hintedFormat: DetectedAudioFormat?,
    ): String? {
        val dir = streamCacheDir ?: return null
        var createdPath: String? = null
        var succeeded = false
        try {
            val resultPath = httpClient.prepareGet(url) {
                if (userAgent.isNotBlank()) {
                    header(HttpHeaders.UserAgent, userAgent)
                }
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = 30_000
                    socketTimeoutMillis = 15_000
                }
            }.execute { resp ->
                if (!resp.status.isSuccess()) return@execute null
                val expectedLen = resp.contentLength()
                if (expectedLen != null && expectedLen > MAX_FALLBACK_DOWNLOAD_BYTES) {
                    return@execute null
                }

                val channel = resp.bodyAsChannel()
                val chunk = ByteArray(FALLBACK_BUFFER_SIZE)
                var firstLen = 0
                while (firstLen < 16) {
                    coroutineContext.ensureActive()
                    val n = channel.readAvailable(chunk, firstLen, chunk.size - firstLen)
                    if (n < 0) break
                    if (n == 0) {
                        if (channel.isClosedForRead) break
                        continue
                    }
                    firstLen += n
                }
                if (firstLen <= 0) {
                    channel.cancel(null)
                    return@execute null
                }

                val magicSlice = if (firstLen >= 16) chunk.copyOf(16) else chunk.copyOf(firstLen)
                val fmt = detectAudioFormatFromMagic(magicSlice)
                    ?: hintedFormat
                    ?: DetectedAudioFormat("audio/mpeg", "mp3")
                val nonce = NSUUID().UUIDString.lowercase().take(8)
                val fileName = "stream_${url.hashCode().toUInt().toString(16)}_$nonce.${fmt.extension}"
                val targetPath = "$dir/$fileName"
                createdPath = targetPath

                val file = fopen(targetPath, "wb") ?: run {
                    channel.cancel(null)
                    return@execute null
                }
                var fileClosed = false
                try {
                    if (!writeBytes(file, chunk, firstLen)) {
                        channel.cancel(null)
                        return@execute null
                    }
                    var totalBytes = firstLen.toLong()
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = channel.readAvailable(chunk, 0, chunk.size)
                        if (n < 0) break
                        if (n == 0) {
                            if (channel.isClosedForRead) break
                            continue
                        }
                        totalBytes += n.toLong()
                        if (totalBytes > MAX_FALLBACK_DOWNLOAD_BYTES) {
                            channel.cancel(null)
                            return@execute null
                        }
                        if (!writeBytes(file, chunk, n)) {
                            channel.cancel(null)
                            return@execute null
                        }
                    }
                    if (fclose(file) != 0) return@execute null
                    fileClosed = true
                    targetPath
                } finally {
                    if (!fileClosed) {
                        runCatching { fclose(file) }
                    }
                }
            }
            succeeded = resultPath != null
            return resultPath
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return null
        } finally {
            if (!succeeded) {
                deleteTempFile(createdPath)
            }
        }
    }

    private fun writeBytes(file: CPointer<FILE>, bytes: ByteArray, length: Int): Boolean {
        if (length <= 0) return true
        return bytes.usePinned { pinned ->
            fwrite(pinned.addressOf(0), 1uL, length.toULong(), file) == length.toULong()
        }
    }

    private fun startCrossfade(startSeekSec: Double = 0.0) {
        val incoming = player ?: return
        val outgoing = outgoingPlayer ?: return
        if (fadeJob?.isActive == true) return
        fadeJob?.cancel()
        val elapsedBeforeStart = fadeElapsedMs
        if (elapsedBeforeStart == 0L) {
            // Mark gate waiting synchronously BEFORE launching fadeJob so finishStart() and
            // startPolling() keep buffering=true (holding Now Playing clock at startSeekSec)
            // until incoming actually renders decoded audio and begins fading in.
            crossfadeGateWaiting = true
        }
        fadeJob = scope.launch {
            try {
                if (elapsedBeforeStart == 0L) {
                    // Hold outgoing at full volume until incoming has actually decoded/processed
                    // its first PCM frame or advanced past startSeekSec (bounded safety timeout).
                    applyCrossfadeProgress(0f)
                    val gateStartedAt = TimeSource.Monotonic.markNow()
                    while (isActive && sameObjC(player, incoming) && sameObjC(outgoingPlayer, outgoing)) {
                        val tapProcessed = incomingTapState?.hasProcessedAudio == true
                        val curSec = CMTimeGetSeconds(incoming.currentTime())
                        val hasAdvanced = curSec.isFinite() && curSec > startSeekSec + 0.015
                        if (tapProcessed || hasAdvanced || gateStartedAt.elapsedNow().inWholeMilliseconds >= 3_500L) {
                            break
                        }
                        fadeElapsedMs = 0L
                        delay(16L)
                    }
                    crossfadeGateWaiting = false
                    if (isActive && sameObjC(player, incoming) && desiredPlaying) {
                        val liveSec = CMTimeGetSeconds(incoming.currentTime())
                            .takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
                            ?: startSeekSec.toFloat().coerceAtLeast(0f)
                        val actuallyPlaying = isAvPlayerActivelyPlaying(incoming)
                        val liveRate = if (actuallyPlaying) incoming.rate.also { currentPlaybackRate = it } else currentPlaybackRate
                        _state.update {
                            if (it.playbackInstanceId != loadGeneration) it else it.copy(
                                status = PlaybackStatus.Playing,
                                positionSec = liveSec,
                                buffering = !actuallyPlaying,
                                playbackRate = liveRate,
                            )
                        }
                        updatePositionSnapshot(
                            positionMs = (liveSec * 1000f).toLong(),
                            rate = liveRate,
                            isPlaying = actuallyPlaying,
                        )
                    }
                }
                val startedAt = TimeSource.Monotonic.markNow()
                while (isActive && sameObjC(player, incoming) && sameObjC(outgoingPlayer, outgoing)) {
                    fadeElapsedMs = elapsedBeforeStart + startedAt.elapsedNow().inWholeMilliseconds
                    val progress = (fadeElapsedMs.toFloat() / fadeDurationMs).coerceIn(0f, 1f)
                    applyCrossfadeProgress(progress)
                    if (progress >= 1f) {
                        finishCrossfade()
                        return@launch
                    }
                    delay(25L)
                }
            } finally {
                if (sameObjC(player, incoming)) {
                    crossfadeGateWaiting = false
                }
            }
        }
    }

    private fun applyCrossfadeProgress(progress: Float) {
        val incoming = player ?: return
        val outgoing = outgoingPlayer ?: return
        val baseVolume = volumeToGain(volume)
        val inNorm = normLinearFor(activeNormGainDb)
        val outNorm = normLinearFor(outgoingNormGainDb)
        if (!fadeDjMode) {
            val angle = progress.coerceIn(0f, 1f).toDouble() * (PI / 2.0)
            incomingGain = sin(angle).toFloat()
            outgoingGain = cos(angle).toFloat()
            val headroom = crossfadePairHeadroom(outgoingGain, incomingGain)
            applyDeckGain(incoming, incomingTapState, baseVolume * incomingGain * headroom * inNorm)
            applyDeckGain(outgoing, outgoingTapState, baseVolume * outgoingGain * headroom * outNorm)
            return
        }

        val liveIncomingBpm = DjTelemetryBus.detectedBpm.takeIf { it.isFinite() && it > 20f && DjTelemetryBus.bpmConfidence >= 0.30f }
        if (normalizeVolume) {
            fadeIncomingGainTrim = 1f
            incomingTrimLatched = true
        } else if (!incomingTrimLatched && fadeDjSettings.autoGainMatch && fadeDjSettings.engineVersion == DjEngineVersion.V2) {
            val outRms = DjTelemetryBus.lastOutgoingRms
            val inRms = DjTelemetryBus.recentRms
            if (outRms != null && outRms > 1e-4f && inRms > 1e-4f) {
                fadeIncomingGainTrim = DjMixEvaluator.computeAutoGainTrim(outRms, inRms)
                incomingTrimLatched = true
            }
        }
        val pair = DjMixEvaluator.evaluate(
            settings = fadeDjSettings,
            progress = progress,
            outgoingBpm = fadeOutgoingBpm,
            incomingBpm = fadeIncomingBpm ?: liveIncomingBpm,
            quantizedSwapPoint = fadeQuantizedSwapPoint,
            incomingGainTrim = fadeIncomingGainTrim,
        )
        incomingTapState?.setDjFrame(pair.incoming)
        outgoingTapState?.setDjFrame(pair.outgoing)
        if (fadeDjSettings.engineVersion == DjEngineVersion.V2) {
            DjTelemetryBus.onTransitionState(
                active = true,
                progress = progress,
                style = fadeDjSettings.transitionStyle,
            )
        }
        incomingGain = pair.incoming.volume
        outgoingGain = pair.outgoing.volume
        val inTapActive = incomingTapState?.canProcessDjBands == true
        val outTapActive = outgoingTapState?.canProcessDjBands == true
        val incomingPlayerGain = if (inTapActive) 1f else pair.incoming.weightedScalarGain()
        val outgoingPlayerGain = if (outTapActive) 1f else pair.outgoing.weightedScalarGain()
        val effectiveInGain = if (inTapActive) pair.incoming.volume else incomingPlayerGain
        val effectiveOutGain = if (outTapActive) pair.outgoing.volume else outgoingPlayerGain
        val headroom = crossfadePairHeadroom(effectiveOutGain, effectiveInGain)
        applyDeckGain(incoming, incomingTapState, baseVolume * incomingPlayerGain * headroom * inNorm)
        applyDeckGain(outgoing, outgoingTapState, baseVolume * outgoingPlayerGain * headroom * outNorm)
        if (fadeDjSettings.engineVersion == DjEngineVersion.V2) {
            applyPlayerRateAndPitch(incoming, pair.incoming.playbackRate, pair.incoming.preservePitch, isIncoming = true)
            applyPlayerRateAndPitch(outgoing, pair.outgoing.playbackRate, pair.outgoing.preservePitch, isIncoming = false)
        }
    }

    private fun applyPlayerRateAndPitch(
        avPlayer: AVPlayer,
        rate: Float,
        preservePitch: Boolean,
        isIncoming: Boolean,
        minDelta: Float = 0.015f,
        minIntervalMs: Long = 100L,
        forcePitchAlgorithm: Boolean = false,
    ) {
        val targetRate = rate.coerceIn(0.2f, 2.0f)
        val prevRate = if (isIncoming) lastIncomingRate else lastOutgoingRate
        val prevPreserve = if (isIncoming) lastIncomingPreservePitch else lastOutgoingPreservePitch
        val rateDiffersFromCached = abs(targetRate - prevRate) >= minDelta
        val rateDiffersFromPlayer = avPlayer.rate > 0f && abs(targetRate - avPlayer.rate) >= minDelta
        val effectiveUnity = abs(targetRate - 1f) < 0.0005f && abs(prevRate - 1f) < 0.0005f
        if (!forcePitchAlgorithm && !rateDiffersFromCached && !rateDiffersFromPlayer && (effectiveUnity || preservePitch == prevPreserve)) {
            return
        }

        val pitchChanged = preservePitch != prevPreserve
        val item = avPlayer.currentItem
        val targetAlg = if (preservePitch) {
            AVAudioTimePitchAlgorithmSpectral
        } else {
            AVAudioTimePitchAlgorithmVarispeed
        }
        if (item != null && avPlayer.rate == 0f &&
            (forcePitchAlgorithm || (!effectiveUnity && (pitchChanged || item.audioTimePitchAlgorithm != targetAlg)))
        ) {
            if (item.audioTimePitchAlgorithm != targetAlg) {
                item.audioTimePitchAlgorithm = targetAlg
            }
            if (isIncoming) {
                lastIncomingPreservePitch = preservePitch
            } else {
                lastOutgoingPreservePitch = preservePitch
            }
        }
        if (avPlayer.rate > 0f && (rateDiffersFromCached || rateDiffersFromPlayer)) {
            val prevMark = if (isIncoming) lastIncomingRateUpdateMark else lastOutgoingRateUpdateMark
            if (!pitchChanged && minIntervalMs > 0L && prevMark != null && prevMark.elapsedNow().inWholeMilliseconds < minIntervalMs) {
                return
            }
            avPlayer.rate = targetRate
            val nowMark = TimeSource.Monotonic.markNow()
            if (isIncoming) {
                lastIncomingRate = targetRate
                lastIncomingRateUpdateMark = nowMark
                if (abs(currentPlaybackRate - targetRate) >= 0.0005f) {
                    currentPlaybackRate = targetRate
                    _state.update { it.copy(playbackRate = targetRate) }
                }
                val sec = CMTimeGetSeconds(avPlayer.currentTime())
                val posMs = if (sec.isFinite() && sec >= 0.0) {
                    (sec * 1000.0).toLong()
                } else {
                    positionSnapshot?.positionMs ?: 0L
                }
                updatePositionSnapshot(
                    positionMs = posMs,
                    rate = targetRate,
                    isPlaying = desiredPlaying && playbackStartedGen == loadGeneration,
                )
            } else {
                lastOutgoingRate = targetRate
                lastOutgoingRateUpdateMark = nowMark
            }
        }
    }

    private fun startReadyPlayer(avPlayer: AVPlayer, item: AVPlayerItem, gen: Long) {
        if (gen != loadGeneration || !sameObjC(player, avPlayer) || !sameObjC(avPlayer.currentItem, item)) return
        if (playbackStartedGen == gen || pendingSeekGen == gen) return
        tryAttachOptionalAudioTap(item, gen)
        activeTapState?.isActive = desiredPlaying && BassMeterBus.isCaptureActive()

        fun finishStart(startSeekSec: Double) {
            if (gen != loadGeneration || !desiredPlaying || !sameObjC(player, avPlayer) || !sameObjC(avPlayer.currentItem, item)) return
            if (playbackStartedGen == gen) return
            if (outgoingPlayer != null && fadeDjMode) {
                applyCrossfadeProgress(currentCrossfadeProgress())
            }
            avPlayer.play()
            playbackStartedGen = gen
            loadingCuePositionSec = 0f
            if (outgoingPlayer != null && fadeDjMode) {
                applyCrossfadeProgress(currentCrossfadeProgress())
            } else if (outgoingPlayer == null && abs(syncPlaybackRate - 1f) >= 0.001f) {
                applyPlayerRateAndPitch(
                    avPlayer = avPlayer,
                    rate = syncPlaybackRate,
                    preservePitch = syncPreservePitch,
                    isIncoming = true,
                    minDelta = 0.001f,
                    minIntervalMs = 0L,
                    forcePitchAlgorithm = false,
                )
            } else {
                currentPlaybackRate = 1f
            }
            startCrossfade(startSeekSec)
            val snapMs = if (startSeekSec > 0.0) {
                (startSeekSec * 1000.0).toLong()
            } else {
                val sec = CMTimeGetSeconds(avPlayer.currentTime())
                if (sec.isFinite() && sec >= 0.0) (sec * 1000.0).toLong() else (_state.value.positionSec * 1000f).toLong()
            }
            val snapRate = if (avPlayer.rate > 0f) avPlayer.rate else currentPlaybackRate
            val actuallyPlaying = isAvPlayerActivelyPlaying(avPlayer) && !crossfadeGateWaiting
            updatePositionSnapshot(positionMs = snapMs, rate = snapRate, isPlaying = actuallyPlaying)
            avQueueStatus = PlaybackStatus.Playing
            _state.update {
                if (it.playbackInstanceId != gen) it else it.copy(
                    status = PlaybackStatus.Playing,
                    positionSec = if (startSeekSec > 0.0) startSeekSec.toFloat() else it.positionSec,
                    error = null,
                    buffering = !actuallyPlaying,
                    playbackRate = currentPlaybackRate,
                )
            }
        }

        val cue = if (cueInAppliedGen != gen) pendingCueInSec else 0f
        pendingCueInSec = 0f
        cueInAppliedGen = gen
        if (!cue.isFinite() || cue <= 0.05f) {
            finishStart(0.0)
            return
        }
        val durSec = CMTimeGetSeconds(item.duration)
        val activeFadeDurSec = if (outgoingPlayer != null) fadeDurationMs / 1000.0 else 0.0
        val clamped = if (durSec.isFinite() && durSec > 0.0) {
            val maxCue = (durSec - activeFadeDurSec - 1.0).coerceAtLeast(0.0)
            cue.toDouble().coerceIn(0.0, maxCue)
        } else {
            cue.coerceIn(0f, 86_400f).toDouble()
        }
        if (clamped <= 0.05) {
            finishStart(0.0)
            return
        }
        pendingSeekGen = gen
        avPlayer.seekToTime(
            CMTimeMakeWithSeconds(clamped, 1000),
            toleranceBefore = kCMTimeZero.readValue(),
            toleranceAfter = kCMTimeZero.readValue(),
            completionHandler = { finished ->
                scope.launch {
                    if (pendingSeekGen == gen) {
                        pendingSeekGen = -1L
                    }
                    if (finished && gen == loadGeneration && desiredPlaying &&
                        sameObjC(player, avPlayer) && sameObjC(avPlayer.currentItem, item)
                    ) {
                        finishStart(clamped)
                    }
                }
            },
        )
    }

    private fun currentCrossfadeProgress(): Float =
        if (fadeDurationMs <= 0L) 0f else (fadeElapsedMs.toFloat() / fadeDurationMs).coerceIn(0f, 1f)

    private fun currentPlayerPositionSec(): Float {
        val avPlayer = player ?: return 0f
        if (avPlayer.currentItem == null) return 0f
        val sec = CMTimeGetSeconds(avPlayer.currentTime())
        return if (sec.isFinite() && sec > 0.15) sec.toFloat() else 0f
    }

    private fun retireCurrentOutgoing(durationMs: Long, initialGain: Float) {
        fadeJob?.cancel()
        fadeJob = null
        val outgoing = outgoingPlayer ?: return
        val outTap = outgoingTapState
        val outTemp = outgoingTempFilePath
        outgoingPlayer = null
        outgoingTapState = null
        outgoingTempFilePath = null
        outgoingNormGainDb = 0f
        if (outTap != null && activeTapState === outTap) {
            activeTapState = incomingTapState
        }
        incomingTapState?.clearDjFrame(smooth = true)
        incomingTapState = null
        incomingGain = 1f
        outgoingGain = 1f
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = false
        lastOutgoingRateUpdateMark = null
        fadeIncomingBpm = null
        DjTelemetryBus.onTransitionState(false, 0f, null)
        retireDeckSmoothly(
            deckPlayer = outgoing,
            deckTapState = outTap,
            deckTempPath = outTemp,
            durationMs = durationMs,
            initialGain = initialGain,
        )
    }

    private fun retireDeckSmoothly(
        deckPlayer: AVPlayer,
        deckTapState: IosBeatTapState?,
        deckTempPath: String?,
        durationMs: Long,
        initialGain: Float,
    ) {
        deckTapState?.isActive = false
        val startGain = if (initialGain.isFinite()) initialGain.coerceAtLeast(0f) else 0f
        if (deckPlayer.currentItem == null || startGain <= 0.001f || durationMs <= 0L) {
            deckTapState?.clearDjFrame(smooth = false)
            deckTapState?.residualBoostGain = 1f
            deckPlayer.volume = 0f
            deckPlayer.pause()
            deckPlayer.currentItem?.let(::evictPlayerItem)
            deckPlayer.replaceCurrentItemWithPlayerItem(null)
            deleteTempFile(deckTempPath)
            return
        }
        val entry = RetiringDeck(
            player = deckPlayer,
            tapState = deckTapState,
            tempFilePath = deckTempPath,
        )
        retiringDecks.add(entry)
        entry.job = scope.launch {
            try {
                val startedAt = TimeSource.Monotonic.markNow()
                var declickRequested = false
                while (isActive) {
                    val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds
                    val progress = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val curve = cos(progress.toDouble() * (PI / 2.0)).toFloat().coerceIn(0f, 1f)
                    val gain = startGain * curve
                    applyDeckGain(deckPlayer, deckTapState, gain)
                    if (!declickRequested && progress >= 0.85f) {
                        declickRequested = true
                        deckTapState?.requestDeclickFadeOut()
                    }
                    if (progress >= 1f) break
                    delay(16L)
                }
            } finally {
                retiringDecks.remove(entry)
                deckTapState?.clearDjFrame(smooth = false)
                deckTapState?.residualBoostGain = 1f
                deckPlayer.volume = 0f
                deckPlayer.pause()
                deckPlayer.currentItem?.let(::evictPlayerItem)
                deckPlayer.replaceCurrentItemWithPlayerItem(null)
                deleteTempFile(deckTempPath)
            }
        }
    }

    private fun cancelAllRetiringDecks() {
        val snapshot = retiringDecks.toList()
        retiringDecks.clear()
        for (entry in snapshot) {
            entry.job?.cancel()
            entry.tapState?.clearDjFrame(smooth = false)
            entry.tapState?.residualBoostGain = 1f
            entry.tapState?.isActive = false
            entry.player.volume = 0f
            entry.player.pause()
            entry.player.currentItem?.let(::evictPlayerItem)
            entry.player.replaceCurrentItemWithPlayerItem(null)
            deleteTempFile(entry.tempFilePath)
        }
    }

    private fun finishCrossfade(immediate: Boolean = false) {
        fadeJob?.cancel()
        fadeJob = null
        crossfadeGateWaiting = false
        incomingTapState?.clearDjFrame(smooth = true)
        val outTap = outgoingTapState
        val outTemp = outgoingTempFilePath
        val outgoing = outgoingPlayer
        val outEffectiveGain = volumeToGain(volume) * outgoingGain * normLinearFor(outgoingNormGainDb)
        outgoingNormGainDb = 0f
        if (outTap != null && activeTapState === outTap) {
            activeTapState = incomingTapState
        }
        incomingTapState = null
        outgoingTapState = null
        outgoingPlayer = null
        outgoingTempFilePath = null
        if (outgoing != null) {
            if (!immediate && outEffectiveGain > 0.01f && outgoing.rate > 0f) {
                retireDeckSmoothly(
                    deckPlayer = outgoing,
                    deckTapState = outTap,
                    deckTempPath = outTemp,
                    durationMs = INTERRUPTED_CROSSFADE_FADEOUT_MS,
                    initialGain = outEffectiveGain,
                )
            } else {
                outTap?.clearDjFrame(smooth = false)
                outTap?.residualBoostGain = 1f
                outTap?.isActive = false
                outgoing.volume = 0f
                outgoing.pause()
                outgoing.currentItem?.let(::evictPlayerItem)
                outgoing.replaceCurrentItemWithPlayerItem(null)
                deleteTempFile(outTemp)
            }
        } else {
            outTap?.clearDjFrame(smooth = false)
            outTap?.residualBoostGain = 1f
            outTap?.isActive = false
            deleteTempFile(outTemp)
        }
        incomingGain = 1f
        outgoingGain = 1f
        lastIncomingRate = 1f
        lastIncomingPreservePitch = false
        lastIncomingRateUpdateMark = null
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = false
        lastOutgoingRateUpdateMark = null
        fadeIncomingBpm = null
        player?.let { current ->
            val hasCustomSyncRate = abs(syncPlaybackRate - 1f) >= 0.001f
            val targetRate = if (hasCustomSyncRate) syncPlaybackRate else 1f
            if (hasCustomSyncRate) {
                if (current.rate > 0f && abs(current.rate - syncPlaybackRate) >= 0.001f) {
                    current.rate = syncPlaybackRate
                }
                lastIncomingRate = syncPlaybackRate
                lastIncomingPreservePitch = syncPreservePitch
            } else {
                if (current.rate > 0f && abs(current.rate - 1f) >= 0.001f) {
                    current.rate = 1f
                }
            }
            if (abs(currentPlaybackRate - targetRate) >= 0.0005f) {
                currentPlaybackRate = targetRate
                _state.update { it.copy(playbackRate = targetRate) }
            }
            applyDeckGain(current, activeTapState, volumeToGain(volume) * normLinearFor(activeNormGainDb))
            val sec = CMTimeGetSeconds(current.currentTime())
            val posMs = if (sec.isFinite() && sec >= 0.0) {
                (sec * 1000.0).toLong()
            } else {
                positionSnapshot?.positionMs ?: 0L
            }
            updatePositionSnapshot(
                positionMs = posMs,
                rate = targetRate,
                isPlaying = desiredPlaying && playbackStartedGen == loadGeneration && current.rate > 0f,
            )
        } ?: run {
            currentPlaybackRate = 1f
            positionSnapshot = null
        }
        DjTelemetryBus.onTransitionState(false, 0f, null)
    }

    override fun play() {
        if (released) return
        runOnAvQueue {
            if (prepareJob?.isActive == true) {
                wasPlayingBeforeInterruption = false
                desiredPlaying = true
                OfflineDownloadBridge.isMusicPlaying = true
                configureAudioSession()
                outgoingPlayer?.play()
                _state.update { it.copy(status = PlaybackStatus.Loading, error = null, buffering = true) }
                return@runOnAvQueue
            }
            val avPlayer = player
            val item = avPlayer?.currentItem
            if (avPlayer == null || item == null) return@runOnAvQueue
            if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
                logPlayerError("AVPlayerItem failed (play)", item.error ?: avPlayer.error)
                if (tryRetryWithoutAudioTap(item, loadGeneration)) return@runOnAvQueue
                reportError(item.error?.localizedDescription ?: avPlayer.error?.localizedDescription ?: "Ошибка воспроизведения аудио")
                return@runOnAvQueue
            }
            wasPlayingBeforeInterruption = false
            desiredPlaying = true
            OfflineDownloadBridge.isMusicPlaying = true
            configureAudioSession()
            outgoingPlayer?.play()
            if (syncTransitionActive && syncDeckBPrepared) {
                syncDeckBPlayer?.play()
            }
            if (avQueueStatus == PlaybackStatus.Ended) {
                avPlayer.seekToTime(
                    CMTimeMakeWithSeconds(0.0, 1000),
                    toleranceBefore = kCMTimeZero.readValue(),
                    toleranceAfter = kCMTimeZero.readValue(),
                )
            }
            val itemReady = item.status == AVPlayerItemStatusReadyToPlay
            if (itemReady) {
                startReadyPlayer(avPlayer, item, loadGeneration)
                if (playbackStartedGen == loadGeneration && outgoingPlayer == null &&
                    abs(syncPlaybackRate - 1f) >= 0.001f
                ) {
                    applyPlayerRateAndPitch(
                        avPlayer = avPlayer,
                        rate = syncPlaybackRate,
                        preservePitch = syncPreservePitch,
                        isIncoming = true,
                        minDelta = 0.001f,
                        minIntervalMs = 0L,
                        forcePitchAlgorithm = false,
                    )
                }
            }
            val nextStatus = if (itemReady && playbackStartedGen == loadGeneration) {
                PlaybackStatus.Playing
            } else {
                PlaybackStatus.Loading
            }
            val actuallyPlaying = nextStatus == PlaybackStatus.Playing &&
                isAvPlayerActivelyPlaying(avPlayer) &&
                !crossfadeGateWaiting
            avQueueStatus = nextStatus
            _state.update {
                it.copy(
                    status = nextStatus,
                    error = null,
                    buffering = desiredPlaying && !actuallyPlaying,
                    playbackRate = currentPlaybackRate,
                )
            }
            val playSec = CMTimeGetSeconds(avPlayer.currentTime())
            val playPosMs = if (playSec.isFinite() && playSec >= 0.0) {
                (playSec * 1000.0).toLong()
            } else {
                (_state.value.positionSec * 1000f).toLong()
            }
            updatePositionSnapshot(
                positionMs = playPosMs,
                rate = if (avPlayer.rate > 0f) avPlayer.rate else currentPlaybackRate,
                isPlaying = actuallyPlaying,
            )
            startPolling(loadGeneration)
        }
    }

    override fun pause() {
        if (released) return
        runOnAvQueue {
            wasPlayingBeforeInterruption = false
            desiredPlaying = false
            playbackStartedGen = -1L
            stalledPlayRetryGen = -1L
            OfflineDownloadBridge.isMusicPlaying = false
            cancelAllRetiringDecks()
            player?.pause()
            fadeJob?.cancel()
            fadeJob = null
            crossfadeGateWaiting = false
            outgoingPlayer?.pause()
            if (syncTransitionActive && syncDeckBPrepared) {
                syncDeckBPlayer?.pause()
            }
            currentPlaybackRate = 1f
            lastIncomingRate = 1f
            lastIncomingRateUpdateMark = null
            lastOutgoingRate = 1f
            lastOutgoingRateUpdateMark = null
            positionJob?.cancel()
            activeTapState?.isActive = false
            BassMeterBus.reset()
            if (avQueueStatus != PlaybackStatus.Idle && avQueueStatus != PlaybackStatus.Error) {
                avQueueStatus = PlaybackStatus.Paused
                _state.update { it.copy(status = PlaybackStatus.Paused, buffering = false, playbackRate = 1f) }
            }
            val pauseSec = player?.let { CMTimeGetSeconds(it.currentTime()) }
            val pausePosMs = if (pauseSec != null && pauseSec.isFinite() && pauseSec >= 0.0) {
                (pauseSec * 1000.0).toLong()
            } else {
                (_state.value.positionSec * 1000f).toLong()
            }
            updatePositionSnapshot(positionMs = pausePosMs, rate = 1f, isPlaying = false)
        }
    }

    override fun stop() {
        if (released) return
        val gen = loadGenerationAtomic.incrementAndFetch()
        pendingSeekSeqGen.incrementAndFetch()
        pendingSeek = null
        positionSnapshot = null
        _state.value = AudioPlaybackState(
            status = PlaybackStatus.Idle,
            playbackInstanceId = gen,
            playbackRate = 1f,
        )
        runOnAvQueue {
            if (gen != loadGeneration) return@runOnAvQueue
            pendingCueInSec = 0f
            loadingCuePositionSec = 0f
            syncPlaybackRate = 1f
            syncPreservePitch = false
            currentPlaybackRate = 1f
            cancelAllRetiringDecks()
            finishCrossfade(immediate = true)
            releaseSyncDeckBOnly()
            syncTransitionActive = false
            clearPreloadInternal()
            playbackStartedGen = -1L
            pendingSeekGen = -1L
            pendingSeekSeqGen.incrementAndFetch()
            pendingSeek = null
            cueInAppliedGen = -1L
            tapDisabledForGen = -1L
            tapFreeRetryAttemptedForGen = -1L
            stalledPlayRetryGen = -1L
            lastProbeSucceededForGen = -1L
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
            positionSnapshot = null
            avQueueStatus = PlaybackStatus.Idle
            _state.value = AudioPlaybackState(
                status = PlaybackStatus.Idle,
                playbackInstanceId = gen,
                playbackRate = 1f,
            )
        }
    }

    override fun seekTo(positionSec: Float) {
        if (released) return
        if (!positionSec.isFinite()) return
        val clamped = positionSec.coerceAtLeast(0f)
        val targetMs = (clamped * 1000f).toLong()
        val seekSeq = pendingSeekSeqGen.incrementAndFetch()
        pendingSeek = PendingSeekState(
            seq = seekSeq,
            targetMs = targetMs,
            mark = TimeSource.Monotonic.markNow(),
        )
        runOnAvQueue {
            finishCrossfade()
            pendingCueInSec = 0f
            loadingCuePositionSec = 0f
            cueInAppliedGen = loadGeneration
            _state.update { cur ->
                val nextStatus = if (cur.status == PlaybackStatus.Ended && (cur.durationSec <= 0f || clamped < cur.durationSec)) {
                    avQueueStatus = PlaybackStatus.Paused
                    PlaybackStatus.Paused
                } else {
                    cur.status
                }
                cur.copy(status = nextStatus, positionSec = clamped)
            }
            updatePositionSnapshot(
                positionMs = targetMs,
                rate = currentPlaybackRate,
                isPlaying = desiredPlaying && playbackStartedGen == loadGeneration && (player?.rate ?: 0f) > 0f,
            )
            val avPlayer = player
            if (avPlayer == null) {
                if (pendingSeek?.seq == seekSeq) {
                    pendingSeek = null
                }
                return@runOnAvQueue
            }
            avPlayer.seekToTime(
                CMTimeMakeWithSeconds(clamped.toDouble(), 1000),
                toleranceBefore = kCMTimeZero.readValue(),
                toleranceAfter = kCMTimeZero.readValue(),
                completionHandler = { _ ->
                    if (pendingSeek?.seq == seekSeq) {
                        pendingSeek = null
                    }
                },
            )
        }
    }

    private fun normLinearFor(gainDb: Float): Float =
        if (normalizeVolume) dbToLinearGain(gainDb) else 1f

    private fun applyDeckGain(avPlayer: AVPlayer, tapState: IosBeatTapState?, targetGain: Float) {
        val safeTarget = if (targetGain.isFinite()) targetGain.coerceAtLeast(0f) else 0f
        if (safeTarget <= 1f) {
            avPlayer.volume = safeTarget
            tapState?.residualBoostGain = 1f
        } else {
            avPlayer.volume = 1f
            tapState?.residualBoostGain = safeTarget.coerceAtMost(2.0f)
        }
    }

    private fun applyActivePlayerGain() {
        val current = player ?: return
        applyDeckGain(current, activeTapState, volumeToGain(volume) * incomingGain * normLinearFor(activeNormGainDb))
    }

    override fun setVolume(volume: Float) {
        if (released) return
        val clamped = volume.coerceIn(0f, 1f)
        runOnAvQueue {
            this.volume = clamped
            if (syncTransitionActive) return@runOnAvQueue
            if (outgoingPlayer != null) {
                applyCrossfadeProgress(currentCrossfadeProgress())
            } else {
                applyActivePlayerGain()
            }
        }
    }

    override fun setNormalizeVolume(enabled: Boolean) {
        if (released) return
        runOnAvQueue {
            this.normalizeVolume = enabled
            if (syncTransitionActive) return@runOnAvQueue
            if (outgoingPlayer != null) {
                applyCrossfadeProgress(currentCrossfadeProgress())
            } else {
                applyActivePlayerGain()
            }
        }
    }

    override fun setTrackNormalizationGainDb(gainDb: Float) {
        if (released) return
        val safeDb = if (gainDb.isFinite()) gainDb else 0f
        runOnAvQueue {
            this.activeNormGainDb = safeDb
            if (syncTransitionActive) return@runOnAvQueue
            if (outgoingPlayer != null) {
                applyCrossfadeProgress(currentCrossfadeProgress())
            } else {
                applyActivePlayerGain()
            }
        }
    }

    override fun setMuted(muted: Boolean) {
        if (released) return
        runOnAvQueue {
            this.muted = muted
            player?.muted = muted
            outgoingPlayer?.muted = muted
            syncDeckBPlayer?.muted = muted
            for (entry in retiringDecks) {
                entry.player.muted = muted
            }
        }
    }

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) {
        if (released) return
        val clamped = if (rate.isFinite()) rate.coerceIn(0.5f, 2.0f) else 1f
        runOnAvQueue {
            syncPlaybackRate = clamped
            syncPreservePitch = preservePitch
            if (outgoingPlayer != null || fadeJob?.isActive == true) return@runOnAvQueue
            val avPlayer = player ?: return@runOnAvQueue
            if (avPlayer.currentItem == null) return@runOnAvQueue
            val isResetToNormal = abs(clamped - 1f) < 0.0005f &&
                (abs(lastIncomingRate - 1f) >= 0.0005f || (avPlayer.rate > 0f && abs(avPlayer.rate - 1f) >= 0.0005f))
            applyPlayerRateAndPitch(
                avPlayer = avPlayer,
                rate = clamped,
                preservePitch = preservePitch,
                isIncoming = true,
                minDelta = if (isResetToNormal) 0.0005f else 0.002f,
                minIntervalMs = if (isResetToNormal) 0L else 250L,
                forcePitchAlgorithm = false,
            )
        }
    }

    private fun updatePositionSnapshot(
        positionMs: Long,
        rate: Float = currentPlaybackRate,
        isPlaying: Boolean = desiredPlaying && playbackStartedGen == loadGeneration,
    ) {
        val safeMs = positionMs.coerceAtLeast(0L)
        val safeRate = if (rate.isFinite() && rate > 0f) rate else 1f
        positionSnapshot = PositionSnapshot(
            positionMs = safeMs,
            mark = TimeSource.Monotonic.markNow(),
            rate = safeRate,
            isPlaying = isPlaying,
        )
    }

    override fun exactPositionMs(): Long {
        val pending = pendingSeek
        if (pending != null && pending.mark.elapsedNow().inWholeMilliseconds < 600L) {
            return pending.targetMs.coerceAtLeast(0L)
        }
        val snap = positionSnapshot
        if (snap != null) {
            val extrapolated = if (snap.isPlaying) {
                snap.positionMs + (snap.mark.elapsedNow().inWholeMilliseconds * snap.rate.toDouble()).toLong()
            } else {
                snap.positionMs
            }
            return extrapolated.coerceAtLeast(0L)
        }
        return (state.value.positionSec * 1000f).toLong().coerceAtLeast(0L)
    }

    override fun estimatedOutputLatencyMs(): Long {
        val latencySec = AVAudioSession.sharedInstance().outputLatency
        return if (latencySec.isFinite() && latencySec > 0.0) (latencySec * 1000.0).toLong() else 0L
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean) {
        preloadNext(url = url, userAgent = userAgent, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun preloadNext(url: String, userAgent: String, expectFlac: Boolean, normalizationGainDb: Float) {
        if (released || url.isBlank()) return
        runOnAvQueue {
            if (url == currentLoadUrl || url == preloadedUrl) return@runOnAvQueue
            clearPreloadInternal()
            preloadedNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f

            val isLocalPath = url.startsWith("/") || url.startsWith("file://", ignoreCase = true)
            val nsUrl = if (url.startsWith("/")) {
                NSURL.fileURLWithPath(url)
            } else {
                NSURL.URLWithString(url)
            } ?: return@runOnAvQueue

            val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
            preloadedUrl = url
            if (!isRemote || hasRecognizedAudioExtension(url)) {
                preloadedDetectedFormat = null
                preparePreloadedItem(
                    createPlayerItem(
                        nsUrl = nsUrl,
                        userAgent = if (isRemote) userAgent else "",
                        overrideMimeType = null,
                        forwardBufferDurationSec = 10.0,
                    ),
                    isLocalFile = isLocalPath,
                )
                return@runOnAvQueue
            }

            preloadJob = scope.launch {
                val probed = probeRemoteFormat(url, userAgent, expectFlac)
                if (!isActive || preloadedUrl != url) return@launch
                preloadedDetectedFormat = probed.format
                preparePreloadedItem(
                    createPlayerItem(
                        nsUrl = nsUrl,
                        userAgent = userAgent,
                        overrideMimeType = probed.format?.mimeType,
                        forwardBufferDurationSec = 10.0,
                    ),
                    isLocalFile = false,
                )
                preloadJob = null
            }
        }
    }

    private fun preparePreloadedItem(item: AVPlayerItem, isLocalFile: Boolean) {
        preloadReadyJob?.cancel()
        preloadReadyJob = null
        preloadedTapState?.isActive = false
        preloadedTapState = null
        preloadedTracksResolved = false
        preloadedPrerollStarted = false
        preloadPlayer?.let { oldPreload ->
            oldPreload.pause()
            oldPreload.currentItem?.let(::evictPlayerItem)
            oldPreload.replaceCurrentItemWithPlayerItem(null)
        }
        item.preferredForwardBufferDuration = 10.0
        val warmPlayer = AVPlayer().also {
            it.allowsExternalPlayback = true
            it.muted = true
            // Must be false to safely call prerollAtRate(1.0f) without NSInvalidArgumentException.
            it.automaticallyWaitsToMinimizeStalling = false
            it.pause()
        }
        warmPlayer.replaceCurrentItemWithPlayerItem(item)
        warmPlayer.pause()
        preloadPlayer = warmPlayer
        preloadedItem = item

        // Attach audioMix BEFORE calling prerollAtRate(1.0f) so preroll is never invalidated
        // by a late audioMix mutation (which would cause a double-start on track promotion).
        item.asset.loadValuesAsynchronouslyForKeys(listOf("playable", "duration", "tracks")) {
            runOnAvQueue {
                if (!sameObjC(preloadedItem, item) || !sameObjC(preloadPlayer, warmPlayer)) return@runOnAvQueue
                preloadedTracksResolved = true
                if (preloadedTapState == null && item.audioMix == null && needsAudioTap()) {
                    preloadedTapState = createAndAttachAudioTap(item, initiallyActive = false)
                }
                if (!preloadedPrerollStarted &&
                    item.status == AVPlayerItemStatusReadyToPlay &&
                    warmPlayer.status == AVPlayerStatusReadyToPlay &&
                    warmPlayer.rate == 0f
                ) {
                    preloadedPrerollStarted = true
                    preloadReadyJob?.cancel()
                    preloadReadyJob = null
                    warmPlayer.prerollAtRate(1.0f, completionHandler = null)
                }
            }
        }

        preloadReadyJob = scope.launch {
            val deadlineMark = TimeSource.Monotonic.markNow()
            while (isActive && sameObjC(preloadPlayer, warmPlayer) && sameObjC(preloadedItem, item)) {
                if (item.status == AVPlayerItemStatusFailed || warmPlayer.status == AVPlayerStatusFailed) {
                    break
                }
                val elapsedMs = deadlineMark.elapsedNow().inWholeMilliseconds
                if (item.status == AVPlayerItemStatusReadyToPlay &&
                    warmPlayer.status == AVPlayerStatusReadyToPlay
                ) {
                    val tapReady = !needsAudioTap() ||
                        item.audioMix != null ||
                        preloadedTracksResolved ||
                        elapsedMs >= 1_500L
                    if (tapReady) {
                        if (preloadedTapState == null && item.audioMix == null && needsAudioTap()) {
                            preloadedTapState = createAndAttachAudioTap(item, initiallyActive = false)
                        }
                        if (!preloadedPrerollStarted && warmPlayer.rate == 0f) {
                            preloadedPrerollStarted = true
                            preloadReadyJob = null
                            warmPlayer.prerollAtRate(1.0f, completionHandler = null)
                        }
                        break
                    }
                }
                if (elapsedMs >= PRELOAD_READY_TIMEOUT_MS) {
                    break
                }
                delay(if (elapsedMs < 2_000L) 50L else 150L)
            }
        }
    }

    override fun clearPreload() {
        runOnAvQueue {
            clearPreloadInternal()
        }
    }

    private fun clearPreloadInternal() {
        preloadJob?.cancel()
        preloadJob = null
        preloadReadyJob?.cancel()
        preloadReadyJob = null
        preloadedTapState?.isActive = false
        preloadedTapState = null
        preloadedTracksResolved = false
        preloadedPrerollStarted = false
        preloadedNormGainDb = 0f
        preloadPlayer?.pause()
        preloadPlayer?.replaceCurrentItemWithPlayerItem(null)
        preloadedItem?.let(::evictPlayerItem)
        preloadPlayer = null
        preloadedUrl = null
        preloadedItem = null
        preloadedDetectedFormat = null
    }

    override fun release() {
        if (released) return
        released = true
        loadGenerationAtomic.incrementAndFetch()
        dispatch_async(avQueue) {
            cancelAllRetiringDecks()
            finishCrossfade(immediate = true)
            releaseSyncDeckBOnly()
            syncTransitionActive = false
            clearPreloadInternal()
            avQueueStatus = PlaybackStatus.Idle
            playbackStartedGen = -1L
            pendingSeekGen = -1L
            pendingSeekSeqGen.incrementAndFetch()
            pendingSeek = null
            positionSnapshot = null
            cueInAppliedGen = -1L
            loadingCuePositionSec = 0f
            currentPlaybackRate = 1f
            tapDisabledForGen = -1L
            tapFreeRetryAttemptedForGen = -1L
            stalledPlayRetryGen = -1L
            lastProbeSucceededForGen = -1L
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
            if (httpClientLazy.isInitialized()) {
                runCatching { httpClientLazy.value.close() }
            }
            deactivateAudioSession()
            scope.cancel()
        }
    }

    private fun evictPlayerItem(item: AVPlayerItem) {
        item.audioMix = null
        item.cancelPendingSeeks()
        (item.asset as? AVURLAsset)?.cancelLoading()
    }

    private inline fun runOnAvQueue(crossinline block: () -> Unit) {
        if (released) return
        dispatch_async(avQueue) {
            if (released) return@dispatch_async
            block()
        }
    }

    private fun sameObjC(a: NSObject?, b: NSObject?): Boolean = when {
        a == null && b == null -> true
        a == null || b == null -> false
        else -> a.objcPtr() == b.objcPtr()
    }

    private fun logPlayerError(context: String, nsError: NSError?) {
        val text = if (nsError == null) {
            "[IosAudioPlayer] $context: unknown error"
        } else {
            "[IosAudioPlayer] $context: domain=${nsError.domain} code=${nsError.code} desc=${nsError.localizedDescription}"
        }
        NSLog(text.replace("%", "%%"))
    }

    private fun maybeActivateDirectStreamOfflineBypass(gen: Long, nsError: NSError?) {
        if (nsError == null || lastProbeSucceededForGen != gen) return
        if (nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorNotConnectedToInternet) {
            directStreamOfflineBypassUntil = TimeSource.Monotonic.markNow()
        }
    }

    private fun deleteTempFile(path: String?) {
        if (path == null) return
        runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
    }

    private fun configureAudioSession(force: Boolean = false) {
        if (!force && audioSessionConfigured && audioSessionActive) return
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            if (force || !audioSessionConfigured) {
                val ok = session.setCategory(
                    category = AVAudioSessionCategoryPlayback,
                    mode = AVAudioSessionModeDefault,
                    routeSharingPolicy = AVAudioSessionRouteSharingPolicyLongFormAudio,
                    options = 0uL,
                    error = errorPtr.ptr,
                )
                if (ok && errorPtr.value == null) {
                    audioSessionConfigured = true
                } else {
                    logPlayerError("AVAudioSession setCategory(LongFormAudio) failed", errorPtr.value)
                    errorPtr.value = null
                    val fallbackOk = session.setCategory(
                        AVAudioSessionCategoryPlayback,
                        error = errorPtr.ptr,
                    )
                    if (fallbackOk && errorPtr.value == null) {
                        audioSessionConfigured = true
                    } else {
                        logPlayerError("AVAudioSession setCategory(Playback) fallback failed", errorPtr.value)
                    }
                }
            }
            if (force || !audioSessionActive) {
                errorPtr.value = null
                val activeOk = session.setActive(true, error = errorPtr.ptr)
                if (activeOk && errorPtr.value == null) {
                    audioSessionActive = true
                } else {
                    logPlayerError("AVAudioSession setActive(true) failed", errorPtr.value)
                }
            }
        }
    }

    private fun deactivateAudioSession() {
        // Keep the audio session active while offline track downloads are in progress
        // so iOS does not suspend the background download keep-alive.
        if (com.yawave.app.network.OfflineDownloadBridge.isDownloadActive ||
            com.yawave.app.sync.lifecycle.PlatformSyncSessionKeeper.hasActiveSession
        ) return
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            session.setActive(
                false,
                withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = errorPtr.ptr,
            )
        }
        audioSessionActive = false
    }

    private fun registerSessionObservers() {
        val center = NSNotificationCenter.defaultCenter
        val session = AVAudioSession.sharedInstance()

        interruptionObserver = center.addObserverForName(
            name = AVAudioSessionInterruptionNotification,
            `object` = session,
            queue = null,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val typeValue = userInfo[AVAudioSessionInterruptionTypeKey].toULongOrNull()
                ?: return@addObserverForName
            val optionsValue = userInfo[AVAudioSessionInterruptionOptionKey].toULongOrNull() ?: 0uL
            runOnAvQueue {
                when (typeValue) {
                    AVAudioSessionInterruptionTypeBegan -> {
                        audioSessionActive = false
                        audioSessionConfigured = false
                        val wasActive = desiredPlaying || avQueueStatus == PlaybackStatus.Playing
                        wasPlayingBeforeInterruption = wasActive
                        playbackStartedGen = -1L
                        if (wasActive) {
                            desiredPlaying = false
                            OfflineDownloadBridge.isMusicPlaying = false
                            cancelAllRetiringDecks()
                            player?.pause()
                            fadeJob?.cancel()
                            fadeJob = null
                            outgoingPlayer?.pause()
                            currentPlaybackRate = 1f
                            lastIncomingRate = 1f
                            lastOutgoingRate = 1f
                            positionJob?.cancel()
                            activeTapState?.isActive = false
                            BassMeterBus.reset()
                            avQueueStatus = PlaybackStatus.Paused
                            _state.update { it.copy(status = PlaybackStatus.Paused, playbackRate = 1f) }
                            updatePositionSnapshot(
                                positionMs = (_state.value.positionSec * 1000f).toLong(),
                                rate = 1f,
                                isPlaying = false,
                            )
                        }
                    }
                    AVAudioSessionInterruptionTypeEnded -> {
                        val shouldResume = (optionsValue and AVAudioSessionInterruptionOptionShouldResume) != 0uL
                        val resume = wasPlayingBeforeInterruption && shouldResume
                        wasPlayingBeforeInterruption = false
                        if (resume) {
                            play()
                        }
                    }
                }
            }
        }

        routeChangeObserver = center.addObserverForName(
            name = AVAudioSessionRouteChangeNotification,
            `object` = session,
            queue = null,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val reason = userInfo[AVAudioSessionRouteChangeReasonKey].toULongOrNull()
                ?: return@addObserverForName
            if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                runOnAvQueue {
                    wasPlayingBeforeInterruption = false
                    if (desiredPlaying || avQueueStatus == PlaybackStatus.Playing) {
                        pause()
                    }
                }
            }
        }
    }

    private fun reportError(message: String) {
        cancelAllRetiringDecks()
        finishCrossfade(immediate = true)
        playbackStartedGen = -1L
        loadingCuePositionSec = 0f
        currentPlaybackRate = 1f
        desiredPlaying = false
        wasPlayingBeforeInterruption = false
        OfflineDownloadBridge.isMusicPlaying = false
        positionJob?.cancel()
        clearItemObservers()
        player?.currentItem?.audioMix = null
        player?.pause()
        activeTapState?.isActive = false
        avQueueStatus = PlaybackStatus.Error
        _state.update {
            it.copy(
                status = PlaybackStatus.Error,
                error = message,
                buffering = false,
                playbackInstanceId = loadGeneration,
                playbackRate = 1f,
            )
        }
        updatePositionSnapshot(
            positionMs = (_state.value.positionSec * 1000f).toLong(),
            rate = 1f,
            isPlaying = false,
        )
    }

    private fun observePlayerItem(item: AVPlayerItem, gen: Long) {
        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = null,
        ) { _ ->
            runOnAvQueue {
                if (gen != loadGeneration) return@runOnAvQueue
                finishCrossfade(immediate = true)
                playbackStartedGen = -1L
                loadingCuePositionSec = 0f
                currentPlaybackRate = 1f
                desiredPlaying = false
                OfflineDownloadBridge.isMusicPlaying = false
                positionJob?.cancel()
                activeTapState?.isActive = false
                BassMeterBus.reset()
                avQueueStatus = PlaybackStatus.Ended
                _state.update { cur ->
                    cur.copy(
                        status = PlaybackStatus.Ended,
                        buffering = false,
                        positionSec = if (cur.durationSec > 0f) cur.durationSec else cur.positionSec,
                        playbackRate = 1f,
                    )
                }
                updatePositionSnapshot(
                    positionMs = (_state.value.positionSec * 1000f).toLong(),
                    rate = 1f,
                    isPlaying = false,
                )
            }
        }
        failedObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemFailedToPlayToEndTimeNotification,
            `object` = item,
            queue = null,
        ) { notification ->
            val nsError = notification?.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError
            runOnAvQueue {
                if (gen != loadGeneration) return@runOnAvQueue
                logPlayerError("AVPlayerItem failed to play to end", nsError)
                val errMsg = nsError?.localizedDescription ?: "Ошибка воспроизведения аудио"
                if (tryRetryWithoutAudioTap(item, gen)) return@runOnAvQueue
                maybeActivateDirectStreamOfflineBypass(gen, nsError)
                if (!tryFallbackDownload(gen, errMsg)) {
                    reportError(errMsg)
                }
            }
        }
    }

    private fun startPolling(gen: Long) {
        positionJob?.cancel()
        positionJob = scope.launch {
            val pollStartMark = TimeSource.Monotonic.markNow()
            var stalledSinceMark: TimeMark? = null
            var firstTick = true
            while (isActive && gen == loadGeneration) {
                if (!firstTick || playbackStartedGen == gen) {
                    val pollDelayMs = when {
                        playbackStartedGen == gen && !_state.value.buffering && !crossfadeGateWaiting -> 250L
                        pollStartMark.elapsedNow().inWholeMilliseconds < 5_000L -> 50L
                        else -> 200L
                    }
                    delay(pollDelayMs)
                }
                firstTick = false
                if (gen != loadGeneration) break
                val avPlayer = player ?: break
                val item = avPlayer.currentItem ?: break

                if (item.status == AVPlayerItemStatusFailed || avPlayer.status == AVPlayerStatusFailed) {
                    val nsError = item.error ?: avPlayer.error
                    logPlayerError("AVPlayerItem failed (polling)", nsError)
                    val errMsg = nsError?.localizedDescription ?: "Не удалось загрузить аудио"
                    if (tryRetryWithoutAudioTap(item, gen)) break
                    maybeActivateDirectStreamOfflineBypass(gen, nsError)
                    if (!tryFallbackDownload(gen, errMsg)) {
                        reportError(errMsg)
                    }
                    break
                }

                val pos = CMTimeGetSeconds(avPlayer.currentTime())
                val dur = CMTimeGetSeconds(item.duration)
                val rawPos = if (pos.isFinite() && pos >= 0.0) pos.toFloat() else _state.value.positionSec
                val safePos = if (playbackStartedGen != gen && loadingCuePositionSec > 0.05f && rawPos < 0.05f) {
                    loadingCuePositionSec
                } else {
                    rawPos
                }
                val safeDur = if (dur.isFinite() && dur > 0.0) dur.toFloat() else _state.value.durationSec

                if (item.status == AVPlayerItemStatusReadyToPlay) {
                    activeTapState?.isActive = desiredPlaying && BassMeterBus.isCaptureActive()
                    if (desiredPlaying && playbackStartedGen != gen && pendingSeekGen != gen) {
                        startReadyPlayer(avPlayer, item, gen)
                    }
                    val nextStatus = when {
                        !desiredPlaying -> PlaybackStatus.Paused
                        playbackStartedGen == gen -> PlaybackStatus.Playing
                        else -> PlaybackStatus.Loading
                    }
                    val liveRate = if (nextStatus == PlaybackStatus.Playing && avPlayer.rate > 0f) {
                        avPlayer.rate.also { currentPlaybackRate = it }
                    } else if (nextStatus == PlaybackStatus.Playing) {
                        currentPlaybackRate
                    } else {
                        1f
                    }
                    val actuallyPlaying = nextStatus == PlaybackStatus.Playing &&
                        isAvPlayerActivelyPlaying(avPlayer) &&
                        !crossfadeGateWaiting
                    val isBufferingNow = desiredPlaying && !actuallyPlaying
                    avQueueStatus = nextStatus
                    _state.update {
                        it.copy(
                            status = nextStatus,
                            positionSec = safePos,
                            durationSec = safeDur,
                            error = null,
                            buffering = isBufferingNow,
                            playbackInstanceId = gen,
                            bufferedPositionSec = maxOf(it.bufferedPositionSec, safePos),
                            playbackRate = liveRate,
                        )
                    }
                    updatePositionSnapshot(
                        positionMs = (safePos * 1000f).toLong(),
                        rate = liveRate,
                        isPlaying = actuallyPlaying,
                    )
                    if (!desiredPlaying) {
                        break
                    }
                    if (playbackStartedGen == gen &&
                        avPlayer.timeControlStatus == AVPlayerTimeControlStatusPaused &&
                        avPlayer.rate == 0f
                    ) {
                        val mark = stalledSinceMark ?: TimeSource.Monotonic.markNow().also { stalledSinceMark = it }
                        val stalledMs = mark.elapsedNow().inWholeMilliseconds
                        if (stalledPlayRetryGen != gen) {
                            if (stalledMs >= 1_000L) {
                                stalledPlayRetryGen = gen
                                stalledSinceMark = TimeSource.Monotonic.markNow()
                                configureAudioSession(force = true)
                                avPlayer.play()
                            }
                        } else if (stalledMs >= 1_500L && item.audioMix != null) {
                            if (tryRetryWithoutAudioTap(item, gen)) break
                        }
                    } else {
                        stalledSinceMark = null
                    }
                } else {
                    stalledSinceMark = null
                    if (desiredPlaying && pollStartMark.elapsedNow().inWholeMilliseconds >= READY_TIMEOUT_MS) {
                        val errMsg = "Таймаут загрузки аудио"
                        if (!tryFallbackDownload(gen, errMsg)) {
                            reportError(errMsg)
                        }
                        break
                    }
                    _state.update {
                        it.copy(
                            positionSec = safePos,
                            durationSec = safeDur,
                            buffering = desiredPlaying,
                            playbackInstanceId = gen,
                            playbackRate = 1f,
                        )
                    }
                    updatePositionSnapshot(
                        positionMs = (safePos * 1000f).toLong(),
                        rate = 1f,
                        isPlaying = false,
                    )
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

    override fun prepareSyncDeckB(url: String, cueInSec: Float, expectFlac: Boolean) {
        prepareSyncDeckB(url = url, cueInSec = cueInSec, expectFlac = expectFlac, normalizationGainDb = 0f)
    }

    override fun prepareSyncDeckB(
        url: String,
        cueInSec: Float,
        expectFlac: Boolean,
        normalizationGainDb: Float,
    ) {
        if (released || url.isBlank()) return
        runOnAvQueue {
            releaseSyncDeckBOnly()
            syncDeckBNormGainDb = if (normalizationGainDb.isFinite()) normalizationGainDb else 0f
            syncTransitionActive = false
            val gen = ++syncDeckBGen
            syncDeckBUrl = url
            syncDeckBCueInSec = if (cueInSec.isFinite() && cueInSec > 0f) cueInSec else 0f
            lastIncomingRate = 1f
            lastIncomingPreservePitch = false
            lastIncomingRateUpdateMark = null
            lastOutgoingRate = 1f
            lastOutgoingPreservePitch = false
            lastOutgoingRateUpdateMark = null

            val isLocalPath = url.startsWith("/") || url.startsWith("file://", ignoreCase = true)
            val nsUrl = if (url.startsWith("/")) {
                NSURL.fileURLWithPath(url)
            } else {
                NSURL.URLWithString(url)
            } ?: return@runOnAvQueue

            val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
            if (!isRemote || hasRecognizedAudioExtension(url)) {
                setupSyncDeckBItem(gen, nsUrl, userAgent = "", overrideMimeType = null)
                return@runOnAvQueue
            }

            syncDeckBPrepareJob = scope.launch {
                val probed = probeRemoteFormat(url, "", expectFlac)
                if (gen != syncDeckBGen) return@launch
                syncDeckBDetectedFormat = probed.format
                setupSyncDeckBItem(gen, nsUrl, userAgent = "", overrideMimeType = probed.format?.mimeType)
            }
        }
    }

    private fun setupSyncDeckBItem(
        gen: Long,
        nsUrl: NSURL,
        userAgent: String,
        overrideMimeType: String?,
    ) {
        if (gen != syncDeckBGen) return
        val item = createPlayerItem(
            nsUrl = nsUrl,
            userAgent = userAgent,
            overrideMimeType = overrideMimeType,
            forwardBufferDurationSec = 15.0,
        )
        item.asset.loadValuesAsynchronouslyForKeys(listOf("playable", "duration", "tracks"), completionHandler = null)
        val isLocalFile = nsUrl.scheme?.equals("file", ignoreCase = true) == true
        val deckB = AVPlayer().apply {
            allowsExternalPlayback = true
            automaticallyWaitsToMinimizeStalling = !isLocalFile
            volume = 0f
            muted = this@IosAudioPlayer.muted
            pause()
        }
        deckB.replaceCurrentItemWithPlayerItem(item)
        deckB.pause()
        syncDeckBPlayer = deckB
        syncDeckBItem = item
        syncDeckBTapState = createAndAttachAudioTap(item, initiallyActive = false)

        syncDeckBPollJob?.cancel()
        syncDeckBPollJob = scope.launch {
            val deadlineMark = TimeSource.Monotonic.markNow()
            while (isActive && gen == syncDeckBGen && sameObjC(syncDeckBPlayer, deckB)) {
                val curItem = deckB.currentItem ?: break
                if (curItem.status == AVPlayerItemStatusFailed || deckB.status == AVPlayerStatusFailed) {
                    logPlayerError("Sync Deck B AVPlayerItem failed", curItem.error ?: deckB.error)
                    break
                }
                if (curItem.status == AVPlayerItemStatusReadyToPlay) {
                    if (syncDeckBTapState == null) {
                        syncDeckBTapState = createAndAttachAudioTap(curItem, initiallyActive = false)
                    }
                    val cue = syncDeckBCueInSec
                    if (cue > 0.05f) {
                        val durSec = CMTimeGetSeconds(curItem.duration)
                        val clamped = if (durSec.isFinite() && durSec > 0.0) {
                            cue.toDouble().coerceIn(0.0, (durSec - 1.0).coerceAtLeast(0.0))
                        } else {
                            cue.coerceIn(0f, 360f).toDouble()
                        }
                        if (clamped > 0.05) {
                            deckB.seekToTime(
                                CMTimeMakeWithSeconds(clamped, 1000),
                                toleranceBefore = kCMTimeZero.readValue(),
                                toleranceAfter = kCMTimeZero.readValue(),
                                completionHandler = {
                                    scope.launch {
                                        if (gen != syncDeckBGen || !sameObjC(syncDeckBPlayer, deckB)) return@launch
                                        syncDeckBPrepared = true
                                        if (syncDeckBPendingStart) {
                                            startSyncDeckBNow(deckB, gen)
                                        }
                                    }
                                },
                            )
                            break
                        }
                    }
                    syncDeckBPrepared = true
                    if (syncDeckBPendingStart) {
                        startSyncDeckBNow(deckB, gen)
                    }
                    break
                }
                val elapsedMs = deadlineMark.elapsedNow().inWholeMilliseconds
                if (elapsedMs >= SYNC_DECK_READY_TIMEOUT_MS) {
                    break
                }
                delay(if (elapsedMs < 2_000L) 25L else 100L)
            }
        }
    }

    override fun startSyncDeckB() {
        if (released) return
        runOnAvQueue {
            val deckB = syncDeckBPlayer ?: return@runOnAvQueue
            syncDeckBPendingStart = true
            syncTransitionActive = true
            if (syncDeckBPrepared) {
                startSyncDeckBNow(deckB, syncDeckBGen)
            }
        }
    }

    private fun startSyncDeckBNow(deckB: AVPlayer, gen: Long) {
        if (gen != syncDeckBGen || !sameObjC(syncDeckBPlayer, deckB) || !syncDeckBPrepared) return
        syncDeckBPendingStart = false
        syncTransitionActive = true
        configureAudioSession()
        deckB.volume = 0f
        deckB.muted = muted
        deckB.play()
    }

    override fun applySyncTransitionFrame(
        outgoing: DjDeckDspFrame,
        incoming: DjDeckDspFrame,
        outgoingRateMultiplier: Float,
        incomingRateMultiplier: Float,
        incomingGainTrim: Float,
    ) {
        if (released) return
        runOnAvQueue {
            syncTransitionActive = true
            val safeTrim = if (incomingGainTrim.isFinite()) incomingGainTrim.coerceIn(0.5f, 2.0f) else 1f
            val baseVolume = if (muted) 0f else volumeToGain(volume)
            val outNorm = normLinearFor(activeNormGainDb)
            val inNorm = normLinearFor(syncDeckBNormGainDb)

            activeTapState?.setDjFrame(outgoing)
            syncDeckBTapState?.setDjFrame(incoming)

            val outTapActive = activeTapState?.canProcessDjBands == true
            val inTapActive = syncDeckBTapState?.canProcessDjBands == true
            val outPlayerGain = if (outTapActive) 1f else outgoing.weightedScalarGain()
            val inPlayerGain = (if (inTapActive) 1f else incoming.weightedScalarGain()) * safeTrim
            val effectiveOutGain = if (outTapActive) outgoing.volume else outPlayerGain
            val effectiveInGain = if (inTapActive) incoming.volume * safeTrim else inPlayerGain
            val headroom = crossfadePairHeadroom(effectiveOutGain, effectiveInGain)

            val deckA = player
            if (deckA != null) {
                applyDeckGain(deckA, activeTapState, baseVolume * outPlayerGain * headroom * outNorm)
                val outMult = if (outgoingRateMultiplier.isFinite()) outgoingRateMultiplier else 1f
                applyPlayerRateAndPitch(
                    avPlayer = deckA,
                    rate = (outgoing.playbackRate * outMult).coerceIn(0.5f, 2.0f),
                    preservePitch = outgoing.preservePitch,
                    isIncoming = false,
                )
            }

            val deckB = syncDeckBPlayer
            if (deckB != null && syncDeckBPrepared) {
                applyDeckGain(deckB, syncDeckBTapState, baseVolume * inPlayerGain * headroom * inNorm)
                val inMult = if (incomingRateMultiplier.isFinite()) incomingRateMultiplier else 1f
                applyPlayerRateAndPitch(
                    avPlayer = deckB,
                    rate = (incoming.playbackRate * inMult).coerceIn(0.5f, 2.0f),
                    preservePitch = incoming.preservePitch,
                    isIncoming = true,
                )
            }
        }
    }

    override fun completeSyncTransition() {
        if (released) return
        runOnAvQueue {
            syncTransitionActive = false
            syncDeckBPendingStart = false
            syncDeckBPrepareJob?.cancel()
            syncDeckBPrepareJob = null
            syncDeckBPollJob?.cancel()
            syncDeckBPollJob = null
            val newDeck = syncDeckBPlayer
            val newItem = syncDeckBItem
            val newTap = syncDeckBTapState
            val newUrl = syncDeckBUrl
            val newFmt = syncDeckBDetectedFormat
            val newNormDb = syncDeckBNormGainDb
            val newPrepared = syncDeckBPrepared
            syncDeckBGen++
            syncDeckBPlayer = null
            syncDeckBItem = null
            syncDeckBTapState = null
            syncDeckBNormGainDb = 0f
            syncDeckBPrepared = false
            syncDeckBUrl = null
            syncDeckBDetectedFormat = null

            if (newDeck == null || newItem == null) {
                restoreDeckAAfterSyncCancel()
                return@runOnAvQueue
            }

            clearItemObservers()
            prepareJob?.cancel()
            prepareJob = null
            activeTapState?.clearDjFrame(smooth = false)
            activeTapState?.isActive = false
            activeTapState = null
            player?.pause()
            player?.currentItem?.let(::evictPlayerItem)
            player?.replaceCurrentItemWithPlayerItem(null)
            deleteTempFile(lastTempFilePath)
            lastTempFilePath = null

            val gen = loadGenerationAtomic.incrementAndFetch()
            player = newDeck
            activeTapState = newTap
            newTap?.clearDjFrame(smooth = true)
            newTap?.isActive = desiredPlaying && BassMeterBus.isCaptureActive()
            currentLoadUrl = newUrl
            currentUserAgent = ""
            currentDetectedFormat = newFmt
            playbackStartedGen = if (newPrepared) gen else -1L
            pendingSeekGen = -1L
            cueInAppliedGen = gen
            loadingCuePositionSec = 0f
            audioTapAttachedGen = if (newTap != null) gen else -1L
            audioTapAttemptedGen = if (newTap != null) gen else -1L
            syncPlaybackRate = 1f
            syncPreservePitch = false
            currentPlaybackRate = 1f
            lastIncomingRate = 1f
            lastIncomingPreservePitch = false
            lastIncomingRateUpdateMark = null
            lastOutgoingRate = 1f
            lastOutgoingPreservePitch = false
            lastOutgoingRateUpdateMark = null

            if (newDeck.rate > 0f && abs(newDeck.rate - 1f) >= 0.001f) {
                newDeck.rate = 1f
            }
            activeNormGainDb = newNormDb
            applyDeckGain(newDeck, activeTapState, volumeToGain(volume) * normLinearFor(activeNormGainDb))
            newDeck.muted = muted
            if (desiredPlaying && newPrepared && newDeck.rate == 0f) {
                newDeck.play()
            }

            observePlayerItem(newItem, gen)
            val pos = CMTimeGetSeconds(newDeck.currentTime())
            val dur = CMTimeGetSeconds(newItem.duration)
            val syncStatus = when {
                !desiredPlaying -> PlaybackStatus.Paused
                newPrepared -> PlaybackStatus.Playing
                else -> PlaybackStatus.Loading
            }
            avQueueStatus = syncStatus
            _state.value = AudioPlaybackState(
                status = syncStatus,
                positionSec = if (pos.isFinite() && pos >= 0.0) pos.toFloat() else 0f,
                durationSec = if (dur.isFinite() && dur > 0.0) dur.toFloat() else 0f,
                buffering = desiredPlaying && !newPrepared,
                playbackInstanceId = gen,
                playbackRate = 1f,
            )
            updatePositionSnapshot(
                positionMs = (_state.value.positionSec * 1000f).toLong(),
                rate = 1f,
                isPlaying = desiredPlaying && newPrepared && newDeck.rate > 0f,
            )
            startPolling(gen)
        }
    }

    override fun cancelSyncTransition(keepIncoming: Boolean) {
        if (released) return
        runOnAvQueue {
            if (keepIncoming) {
                completeSyncTransition()
                return@runOnAvQueue
            }
            syncTransitionActive = false
            releaseSyncDeckBOnly()
            restoreDeckAAfterSyncCancel()
        }
    }

    private fun restoreDeckAAfterSyncCancel() {
        activeTapState?.clearDjFrame(smooth = false)
        syncPlaybackRate = 1f
        syncPreservePitch = false
        currentPlaybackRate = 1f
        lastIncomingRate = 1f
        lastIncomingPreservePitch = false
        lastIncomingRateUpdateMark = null
        lastOutgoingRate = 1f
        lastOutgoingPreservePitch = false
        lastOutgoingRateUpdateMark = null
        player?.let { p ->
            if (p.rate > 0f && abs(p.rate - 1f) >= 0.001f) {
                p.rate = 1f
            }
            applyDeckGain(p, activeTapState, volumeToGain(volume) * normLinearFor(activeNormGainDb))
            p.muted = muted
        }
        _state.update { it.copy(playbackRate = 1f) }
    }

    private fun releaseSyncDeckBOnly() {
        syncDeckBGen++
        syncDeckBPrepared = false
        syncDeckBPendingStart = false
        syncDeckBPrepareJob?.cancel()
        syncDeckBPrepareJob = null
        syncDeckBPollJob?.cancel()
        syncDeckBPollJob = null
        syncDeckBTapState?.clearDjFrame(smooth = false)
        syncDeckBTapState?.residualBoostGain = 1f
        syncDeckBTapState?.isActive = false
        syncDeckBTapState = null
        syncDeckBNormGainDb = 0f
        val oldDeckB = syncDeckBPlayer
        syncDeckBPlayer = null
        syncDeckBItem = null
        syncDeckBUrl = null
        syncDeckBDetectedFormat = null
        oldDeckB?.pause()
        oldDeckB?.currentItem?.let(::evictPlayerItem)
        oldDeckB?.replaceCurrentItemWithPlayerItem(null)
    }

    private fun attachBeatAudioTap(item: AVPlayerItem): Boolean {
        val tapState = createAndAttachAudioTap(
            item = item,
            initiallyActive = BassMeterBus.isCaptureActive() && desiredPlaying,
        ) ?: return false
        val isOutgoingTap = sameObjC(item, outgoingPlayer?.currentItem)
        val isIncomingTap = outgoingPlayer != null && sameObjC(item, player?.currentItem)
        if (isOutgoingTap) {
            outgoingTapState = tapState
            tapState.isActive = false
        } else {
            activeTapState?.isActive = false
            activeTapState = tapState
            if (isIncomingTap) incomingTapState = tapState
        }
        if (isIncomingTap || isOutgoingTap) {
            if (!fadeDjMode) {
                tapState.clearDjFrame()
            }
            applyCrossfadeProgress(currentCrossfadeProgress())
        } else {
            applyActivePlayerGain()
        }
        return true
    }

    private fun createAndAttachAudioTap(item: AVPlayerItem, initiallyActive: Boolean): IosBeatTapState? {
        val assetTrack = if (item.asset.statusOfValueForKey("tracks", null) == AVKeyValueStatusLoaded) {
            item.asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack
        } else {
            null
        }
        val itemTrack = if (assetTrack == null) {
            item.tracks
                .mapNotNull { (it as? AVPlayerItemTrack)?.assetTrack }
                .firstOrNull { it.mediaType == AVMediaTypeAudio }
        } else {
            null
        }
        val audioTrack = assetTrack ?: itemTrack ?: return null
        val tapState = IosBeatTapState().apply {
            isActive = initiallyActive
        }
        val tapStateRef = StableRef.create(tapState)
        var tapRef: MTAudioProcessingTapRef? = null
        val created = memScoped {
            val callbacks = alloc<MTAudioProcessingTapCallbacks>().apply {
                version = kMTAudioProcessingTapCallbacksVersion_0
                clientInfo = tapStateRef.asCPointer()
                init = staticCFunction { _, clientInfo, tapStorageOut ->
                    try {
                        if (tapStorageOut != null) {
                            tapStorageOut.pointed.value = clientInfo
                        }
                    } catch (_: Throwable) {
                    }
                }
                finalize = staticCFunction { tap ->
                    try {
                        val storage = MTAudioProcessingTapGetStorage(tap)
                        storage?.asStableRef<IosBeatTapState>()?.dispose()
                    } catch (_: Throwable) {
                    }
                }
                prepare = staticCFunction { tap, maxFrames, processingFormat ->
                    try {
                        val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosBeatTapState>()?.get()
                            ?: return@staticCFunction
                        val desc = processingFormat?.pointed ?: return@staticCFunction
                        state.onPrepare(
                            sampleRate = desc.mSampleRate,
                            channels = desc.mChannelsPerFrame.toInt(),
                            formatFlags = desc.mFormatFlags,
                            bitsPerChannel = desc.mBitsPerChannel.toInt(),
                            maxFrames = maxFrames.toInt(),
                        )
                    } catch (_: Throwable) {
                    }
                }
                unprepare = staticCFunction { tap ->
                    try {
                        val state = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosBeatTapState>()?.get()
                        state?.onUnprepare()
                    } catch (_: Throwable) {
                    }
                }
                process = staticCFunction { tap, numberFrames, _, bufferListInOut, numberFramesOut, flagsOut ->
                    try {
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
                    } catch (_: Throwable) {
                    }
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
            return null
        }
        val params = AVMutableAudioMixInputParameters.audioMixInputParametersWithTrack(audioTrack)
        params.setAudioTapProcessor(tapRef)
        CFRelease(tapRef)
        val mix = AVMutableAudioMix.audioMix()
        mix.setInputParameters(listOf(params))
        item.audioMix = mix
        return tapState
    }

    private fun tryRetryWithoutAudioTap(item: AVPlayerItem, gen: Long): Boolean {
        if (gen != loadGeneration) return false
        if (item.audioMix == null) return false
        if (tapFreeRetryAttemptedForGen == gen) return false

        val localTemp = lastTempFilePath
        val url = currentLoadUrl
        val targetNsUrl: NSURL
        val targetUa: String
        val targetMime: String?
        if (localTemp != null) {
            targetNsUrl = NSURL.fileURLWithPath(localTemp)
            targetUa = ""
            targetMime = null
        } else if (url != null) {
            val isLocalPath = url.startsWith("/") || url.startsWith("file://", ignoreCase = true)
            targetNsUrl = if (url.startsWith("/")) {
                NSURL.fileURLWithPath(url)
            } else {
                NSURL.URLWithString(url)
            } ?: return false
            val isRemote = !isLocalPath && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
            targetUa = if (isRemote) currentUserAgent else ""
            targetMime = currentDetectedFormat?.mimeType
        } else {
            return false
        }

        val resumeSec = currentPlayerPositionSec()
        if (resumeSec > 0f) {
            pendingCueInSec = resumeSec
            loadingCuePositionSec = resumeSec
            cueInAppliedGen = -1L
        }
        tapFreeRetryAttemptedForGen = gen
        tapDisabledForGen = gen
        playbackStartedGen = -1L
        pendingSeekGen = -1L
        stalledPlayRetryGen = -1L
        item.audioMix = null
        activeTapState?.isActive = false
        activeTapState = null
        incomingTapState?.let {
            it.clearDjFrame()
            it.isActive = false
        }
        incomingTapState = null
        BassMeterBus.reset()
        clearItemObservers()
        player?.pause()
        avQueueStatus = PlaybackStatus.Loading
        _state.update {
            it.copy(
                status = PlaybackStatus.Loading,
                positionSec = if (resumeSec > 0f) resumeSec else it.positionSec,
                error = null,
                buffering = desiredPlaying,
                playbackRate = 1f,
            )
        }

        attachAndStartItem(
            gen = gen,
            nsUrl = targetNsUrl,
            userAgent = targetUa,
            overrideMimeType = targetMime,
            autoPlay = desiredPlaying,
        )
        return true
    }

    private fun needsAudioTap(): Boolean =
        BassMeterBus.captureEnabled || djMixEnabled || normalizeVolume ||
            (fadeDjMode && outgoingPlayer != null) || syncDeckBPlayer != null || syncTransitionActive

    private fun tryAttachOptionalAudioTap(item: AVPlayerItem, gen: Long) {
        if (tapDisabledForGen == gen) return
        // Never hot-swap audioMix on an already-playing item.
        if (playbackStartedGen == gen) return
        if (item.audioMix != null) {
            audioTapAttachedGen = gen
            audioTapAttemptedGen = gen
            return
        }
        if (!needsAudioTap() || audioTapAttemptedGen == gen) return
        val tracksAvailable = item.asset.statusOfValueForKey("tracks", null) == AVKeyValueStatusLoaded ||
            item.status == AVPlayerItemStatusReadyToPlay ||
            item.tracks.isNotEmpty()
        if (!tracksAvailable) return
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
    private var currentFrame: DjDeckDspFrame? = null
    @kotlin.concurrent.Volatile
    private var pendingDspReset: Boolean = false
    @kotlin.concurrent.Volatile
    private var frameGen: Int = 0
    @kotlin.concurrent.Volatile
    private var rampOutForGen: Int = -1
    private var lastObservedGen: Int = 0
    private var bypassRampActive: Boolean = false
    private var bypassRampDoneFrames: Int = 0
    private var bypassRampTotalFrames: Int = 1
    @kotlin.concurrent.Volatile
    var canProcessDjBands: Boolean = false
        private set
    @kotlin.concurrent.Volatile
    var hasProcessedAudio: Boolean = false
        private set
    @kotlin.concurrent.Volatile
    var residualBoostGain: Float = 1f
    @kotlin.concurrent.Volatile
    var targetTapFadeGain: Float = 1f
    private var smoothedBoostGain: Float = 1f
    private var smoothedTapFadeGain: Float = 0f
    private var boostSmoothCoeff: Float = 0.00283f
    private var fadeInStep: Float = 1f / 529f
    private var fadeOutStep: Float = 1f / 882f
    private val djDsp: DjDspProcessor = DjDspProcessor()
    private val djPairScratch: FloatArray = FloatArray(2)
    private var djLeftScratch: FloatArray = FloatArray(4096)
    private var djRightScratch: FloatArray = FloatArray(4096)
    private var djInterleavedScratch: FloatArray = FloatArray(8192)
    private val nonInterleaved1Ch: Array<FloatArray> = arrayOf(djLeftScratch)
    private val nonInterleaved2Ch: Array<FloatArray> = arrayOf(djLeftScratch, djRightScratch)

    fun onPrepare(
        sampleRate: Double,
        channels: Int,
        formatFlags: UInt,
        bitsPerChannel: Int,
        maxFrames: Int,
    ) {
        val sr = if (!sampleRate.isFinite() || sampleRate < 8_000.0) 44_100.0 else sampleRate
        val safeChannels = channels.coerceAtLeast(1)
        val safeMaxFrames = maxOf(4096, maxFrames)
        val neededInterleaved = maxOf(8192, safeMaxFrames * maxOf(2, safeChannels))
        if (djLeftScratch.size < safeMaxFrames) {
            djLeftScratch = FloatArray(safeMaxFrames)
            nonInterleaved1Ch[0] = djLeftScratch
            nonInterleaved2Ch[0] = djLeftScratch
        }
        if (djRightScratch.size < safeMaxFrames) {
            djRightScratch = FloatArray(safeMaxFrames)
            nonInterleaved2Ch[1] = djRightScratch
        }
        if (djInterleavedScratch.size < neededInterleaved) {
            djInterleavedScratch = FloatArray(neededInterleaved)
        }
        this.sampleRate = sr
        this.channels = safeChannels
        this.isFloat = (formatFlags and kAudioFormatFlagIsFloat) != 0u && bitsPerChannel == 32
        this.isNonInterleaved = (formatFlags and kAudioFormatFlagIsNonInterleaved) != 0u
        this.isSignedInt16 = (formatFlags and kAudioFormatFlagIsSignedInteger) != 0u && bitsPerChannel == 16
        this.bassMeter = BassMeter(sampleRate = sr.toFloat(), channels = this.channels)
        this.djDsp.prepare(sr, this.channels)
        this.pendingDspReset = false
        this.canProcessDjBands = this.isFloat || this.isSignedInt16
        this.boostSmoothCoeff = (1.0 - exp(-1.0 / (sr * 0.008))).toFloat().coerceIn(0.0001f, 1f)
        this.fadeInStep = (1.0 / (sr * 0.012)).toFloat().coerceIn(0.0001f, 1f)
        this.fadeOutStep = (1.0 / (sr * 0.020)).toFloat().coerceIn(0.0001f, 1f)
        this.smoothedBoostGain = residualBoostGain.coerceIn(1f, 2f)
        this.smoothedTapFadeGain = 0f
        this.targetTapFadeGain = 1f
        this.hasProcessedAudio = false
    }

    fun onUnprepare() {
        hasProcessedAudio = false
        if (isActive) BassMeterBus.reset()
    }

    fun requestDeclickFadeOut() {
        targetTapFadeGain = 0f
    }

    fun setDjFrame(frame: DjDeckDspFrame?) {
        currentFrame = frame
        djDsp.setFrame(frame)
        rampOutForGen = -1
        frameGen = frameGen + 1
    }

    fun clearDjFrame(smooth: Boolean = false) {
        val frame = currentFrame
        if (!smooth || frame == null || !canProcessDjBands) {
            currentFrame = null
            djDsp.setFrame(null)
            pendingDspReset = true
            rampOutForGen = -1
            frameGen = frameGen + 1
            return
        }
        val unity = frame.copy(
            volume = 1f,
            lowGain = 1f,
            midGain = 1f,
            highGain = 1f,
            filterMode = DjDeckFilterMode.Bypass,
            echoWet = 0f,
            echoFeedback = 0f,
            limiterMode = DjLimiterMode.Off,
        )
        currentFrame = unity
        djDsp.setFrame(unity)
        val nextGen = frameGen + 1
        rampOutForGen = nextGen
        frameGen = nextGen
    }

    private inline fun nextFrameGain(
        targetBoost: Float,
        targetFade: Float,
        needBoost: Boolean,
        needFade: Boolean,
    ): Float {
        if (needBoost) {
            smoothedBoostGain += (targetBoost - smoothedBoostGain) * boostSmoothCoeff
        } else {
            smoothedBoostGain = 1f
        }
        if (needFade) {
            smoothedTapFadeGain = if (smoothedTapFadeGain < targetFade) {
                (smoothedTapFadeGain + fadeInStep).coerceAtMost(targetFade)
            } else {
                (smoothedTapFadeGain - fadeOutStep).coerceAtLeast(targetFade)
            }
        } else {
            smoothedTapFadeGain = 1f
        }
        return smoothedBoostGain * smoothedTapFadeGain
    }

    fun processAudioBuffers(bufferListPtr: CPointer<AudioBufferList>, frames: Int) {
        if (frames <= 0) return
        if (!hasProcessedAudio) {
            hasProcessedAudio = true
        }
        val meterActive = isActive && BassMeterBus.isCaptureActive()
        val gen = frameGen
        if (gen != lastObservedGen) {
            lastObservedGen = gen
            bypassRampDoneFrames = 0
            val wantRamp = (rampOutForGen == gen)
            bypassRampActive = wantRamp
            if (wantRamp) {
                bypassRampTotalFrames = (sampleRate * 0.04).toInt().coerceAtLeast(1)
            }
        }
        val processDj = currentFrame != null && canProcessDjBands
        val targetBoost = residualBoostGain.coerceIn(1f, 2f)
        val targetFade = targetTapFadeGain.coerceIn(0f, 1f)
        val needBoost = (targetBoost > 1.0005f || smoothedBoostGain > 1.0005f) && canProcessDjBands
        val needFade = (targetFade < 0.9995f || smoothedTapFadeGain < 0.9995f) && canProcessDjBands
        val applyGain = needBoost || needFade
        if (!meterActive && !processDj && !applyGain) return
        if (processDj && pendingDspReset) {
            pendingDspReset = false
            djDsp.reset()
        }
        val list = bufferListPtr.pointed
        val numBuffers = list.mNumberBuffers.toInt()
        if (numBuffers <= 0) return

        val rampingOut = processDj && bypassRampActive
        val rampTotal = bypassRampTotalFrames.coerceAtLeast(1)

        if (isFloat) {
            if (isNonInterleaved) {
                val ptr0 = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return
                val ptr1 = if (numBuffers >= 2 && channels >= 2) {
                    list.mBuffers[1].mData?.reinterpret<FloatVar>()
                } else {
                    null
                }
                val maxChunk = minOf(djLeftScratch.size, djRightScratch.size)
                var offset = 0
                while (offset < frames) {
                    val chunk = minOf(maxChunk, frames - offset)
                    for (i in 0 until chunk) {
                        djLeftScratch[i] = ptr0[offset + i]
                    }
                    if (ptr1 != null) {
                        for (i in 0 until chunk) {
                            djRightScratch[i] = ptr1[offset + i]
                        }
                    }
                    // Meter dry incoming/active PCM before djDsp modifies buffers in-place
                    if (meterActive) {
                        bassMeter.processFloatBuffer(
                            djLeftScratch,
                            if (ptr1 != null) djRightScratch else null,
                            chunk,
                        )
                    }
                    if (processDj) {
                        if (ptr1 != null) {
                            djDsp.processNonInterleaved(nonInterleaved2Ch, chunk)
                            if (rampingOut) {
                                val baseFrame = bypassRampDoneFrames + offset
                                for (i in 0 until chunk) {
                                    val dryMix = ((baseFrame + i).toFloat() / rampTotal).coerceIn(0f, 1f)
                                    val wetMix = 1f - dryMix
                                    val idx = offset + i
                                    var s0 = djLeftScratch[i] * wetMix + ptr0[idx] * dryMix
                                    var s1 = djRightScratch[i] * wetMix + ptr1[idx] * dryMix
                                    if (applyGain) {
                                        val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                        s0 = if (needBoost) softLimitBoost(s0 * g) else s0 * g
                                        s1 = if (needBoost) softLimitBoost(s1 * g) else s1 * g
                                    }
                                    ptr0[idx] = s0
                                    ptr1[idx] = s1
                                }
                            } else if (applyGain) {
                                for (i in 0 until chunk) {
                                    val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                    val s0 = djLeftScratch[i] * g
                                    val s1 = djRightScratch[i] * g
                                    ptr0[offset + i] = if (needBoost) softLimitBoost(s0) else s0
                                    ptr1[offset + i] = if (needBoost) softLimitBoost(s1) else s1
                                }
                            } else {
                                for (i in 0 until chunk) {
                                    ptr0[offset + i] = djLeftScratch[i]
                                    ptr1[offset + i] = djRightScratch[i]
                                }
                            }
                        } else {
                            djDsp.processNonInterleaved(nonInterleaved1Ch, chunk)
                            if (rampingOut) {
                                val baseFrame = bypassRampDoneFrames + offset
                                for (i in 0 until chunk) {
                                    val dryMix = ((baseFrame + i).toFloat() / rampTotal).coerceIn(0f, 1f)
                                    val wetMix = 1f - dryMix
                                    val idx = offset + i
                                    var s0 = djLeftScratch[i] * wetMix + ptr0[idx] * dryMix
                                    if (applyGain) {
                                        val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                        s0 = if (needBoost) softLimitBoost(s0 * g) else s0 * g
                                    }
                                    ptr0[idx] = s0
                                }
                            } else if (applyGain) {
                                for (i in 0 until chunk) {
                                    val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                    val s0 = djLeftScratch[i] * g
                                    ptr0[offset + i] = if (needBoost) softLimitBoost(s0) else s0
                                }
                            } else {
                                for (i in 0 until chunk) {
                                    ptr0[offset + i] = djLeftScratch[i]
                                }
                            }
                        }
                    } else if (applyGain) {
                        if (ptr1 != null) {
                            for (i in 0 until chunk) {
                                val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                val s0 = djLeftScratch[i] * g
                                val s1 = djRightScratch[i] * g
                                ptr0[offset + i] = if (needBoost) softLimitBoost(s0) else s0
                                ptr1[offset + i] = if (needBoost) softLimitBoost(s1) else s1
                            }
                        } else {
                            for (i in 0 until chunk) {
                                val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                val s0 = djLeftScratch[i] * g
                                ptr0[offset + i] = if (needBoost) softLimitBoost(s0) else s0
                            }
                        }
                    }
                    offset += chunk
                }
            } else {
                val chCount = list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels).coerceAtLeast(1)
                if (djInterleavedScratch.size < chCount) return
                val ptr = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return
                val maxChunkFrames = djInterleavedScratch.size / chCount
                var frameOffset = 0
                while (frameOffset < frames) {
                    val chunkFrames = minOf(maxChunkFrames, frames - frameOffset)
                    val sampleOffset = frameOffset * chCount
                    val chunkSamples = chunkFrames * chCount
                    for (i in 0 until chunkSamples) {
                        djInterleavedScratch[i] = ptr[sampleOffset + i]
                    }
                    // Meter dry incoming/active PCM before djDsp modifies buffers in-place
                    if (meterActive) {
                        bassMeter.processInterleavedFloat(djInterleavedScratch, chunkFrames, chCount)
                    }
                    if (processDj) {
                        djDsp.processInterleaved(djInterleavedScratch, chunkFrames, chCount)
                        if (rampingOut) {
                            val baseFrame = bypassRampDoneFrames + frameOffset
                            for (f in 0 until chunkFrames) {
                                val dryMix = ((baseFrame + f).toFloat() / rampTotal).coerceIn(0f, 1f)
                                val wetMix = 1f - dryMix
                                val g = if (applyGain) nextFrameGain(targetBoost, targetFade, needBoost, needFade) else 1f
                                val localBase = f * chCount
                                val ptrBase = sampleOffset + localBase
                                for (c in 0 until chCount) {
                                    var s = djInterleavedScratch[localBase + c] * wetMix + ptr[ptrBase + c] * dryMix
                                    if (applyGain) {
                                        s = if (needBoost) softLimitBoost(s * g) else s * g
                                    }
                                    ptr[ptrBase + c] = s
                                }
                            }
                        } else if (applyGain) {
                            for (f in 0 until chunkFrames) {
                                val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                val localBase = f * chCount
                                val ptrBase = sampleOffset + localBase
                                for (c in 0 until chCount) {
                                    val s = djInterleavedScratch[localBase + c] * g
                                    ptr[ptrBase + c] = if (needBoost) softLimitBoost(s) else s
                                }
                            }
                        } else {
                            for (i in 0 until chunkSamples) {
                                ptr[sampleOffset + i] = djInterleavedScratch[i]
                            }
                        }
                    } else if (applyGain) {
                        for (f in 0 until chunkFrames) {
                            val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                            val localBase = f * chCount
                            val ptrBase = sampleOffset + localBase
                            for (c in 0 until chCount) {
                                val s = djInterleavedScratch[localBase + c] * g
                                ptr[ptrBase + c] = if (needBoost) softLimitBoost(s) else s
                            }
                        }
                    }
                    frameOffset += chunkFrames
                }
            }
        } else if (isSignedInt16) {
            val chCount = if (isNonInterleaved) 1 else list.mBuffers[0].mNumberChannels.toInt().coerceAtLeast(channels).coerceAtLeast(1)
            val ptr0 = list.mBuffers[0].mData?.reinterpret<ShortVar>() ?: return
            val ptr1 = if (isNonInterleaved && numBuffers >= 2 && channels >= 2) {
                list.mBuffers[1].mData?.reinterpret<ShortVar>()
            } else {
                null
            }
            val maxChunk = djLeftScratch.size
            var frameOffset = 0
            while (frameOffset < frames) {
                val chunk = minOf(maxChunk, frames - frameOffset)
                // Meter dry incoming/active PCM before djDsp modifies buffers in-place
                if (meterActive) {
                    if (isNonInterleaved) {
                        for (i in 0 until chunk) {
                            val pos = frameOffset + i
                            val s0 = ptr0[pos] / 32768f
                            djLeftScratch[i] = if (ptr1 != null) 0.5f * (s0 + ptr1[pos] / 32768f) else s0
                        }
                    } else {
                        var idx = frameOffset * chCount
                        for (i in 0 until chunk) {
                            val s0 = ptr0[idx] / 32768f
                            djLeftScratch[i] = if (chCount >= 2) 0.5f * (s0 + ptr0[idx + 1] / 32768f) else s0
                            idx += chCount
                        }
                    }
                    bassMeter.processFloatBuffer(djLeftScratch, null, chunk)
                }
                if (processDj) {
                    val baseFrame = bypassRampDoneFrames + frameOffset
                    if (isNonInterleaved) {
                        for (i in 0 until chunk) {
                            val pos = frameOffset + i
                            val s0 = ptr0[pos] / 32768f
                            val s1 = if (ptr1 != null) ptr1[pos] / 32768f else s0
                            djDsp.processSamplePair(s0, s1, djPairScratch)
                            if (rampingOut) {
                                val dryMix = ((baseFrame + i).toFloat() / rampTotal).coerceIn(0f, 1f)
                                val wetMix = 1f - dryMix
                                var o0 = djPairScratch[0] * wetMix + s0 * dryMix
                                var o1 = djPairScratch[1] * wetMix + s1 * dryMix
                                if (applyGain) {
                                    val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                    o0 = if (needBoost) softLimitBoost(o0 * g) else o0 * g
                                    o1 = if (needBoost) softLimitBoost(o1 * g) else o1 * g
                                }
                                ptr0[pos] = floatToInt16(o0)
                                if (ptr1 != null) {
                                    ptr1[pos] = floatToInt16(o1)
                                }
                            } else if (applyGain) {
                                val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                val o0 = djPairScratch[0] * g
                                val o1 = djPairScratch[1] * g
                                ptr0[pos] = floatToInt16(if (needBoost) softLimitBoost(o0) else o0)
                                if (ptr1 != null) {
                                    ptr1[pos] = floatToInt16(if (needBoost) softLimitBoost(o1) else o1)
                                }
                            } else {
                                ptr0[pos] = floatToInt16(djPairScratch[0])
                                if (ptr1 != null) {
                                    ptr1[pos] = floatToInt16(djPairScratch[1])
                                }
                            }
                        }
                    } else {
                        var idx = frameOffset * chCount
                        for (i in 0 until chunk) {
                            val s0 = ptr0[idx] / 32768f
                            val s1 = if (chCount >= 2) ptr0[idx + 1] / 32768f else s0
                            djDsp.processSamplePair(s0, s1, djPairScratch)
                            if (rampingOut) {
                                val dryMix = ((baseFrame + i).toFloat() / rampTotal).coerceIn(0f, 1f)
                                val wetMix = 1f - dryMix
                                var o0 = djPairScratch[0] * wetMix + s0 * dryMix
                                var o1 = djPairScratch[1] * wetMix + s1 * dryMix
                                if (applyGain) {
                                    val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                    o0 = if (needBoost) softLimitBoost(o0 * g) else o0 * g
                                    o1 = if (needBoost) softLimitBoost(o1 * g) else o1 * g
                                }
                                ptr0[idx] = floatToInt16(o0)
                                if (chCount >= 2) {
                                    ptr0[idx + 1] = floatToInt16(o1)
                                }
                            } else if (applyGain) {
                                val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                                val o0 = djPairScratch[0] * g
                                val o1 = djPairScratch[1] * g
                                ptr0[idx] = floatToInt16(if (needBoost) softLimitBoost(o0) else o0)
                                if (chCount >= 2) {
                                    ptr0[idx + 1] = floatToInt16(if (needBoost) softLimitBoost(o1) else o1)
                                }
                            } else {
                                ptr0[idx] = floatToInt16(djPairScratch[0])
                                if (chCount >= 2) {
                                    ptr0[idx + 1] = floatToInt16(djPairScratch[1])
                                }
                            }
                            idx += chCount
                        }
                    }
                } else if (applyGain) {
                    if (isNonInterleaved) {
                        for (i in 0 until chunk) {
                            val pos = frameOffset + i
                            val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                            val o0 = (ptr0[pos] / 32768f) * g
                            ptr0[pos] = floatToInt16(if (needBoost) softLimitBoost(o0) else o0)
                            if (ptr1 != null) {
                                val o1 = (ptr1[pos] / 32768f) * g
                                ptr1[pos] = floatToInt16(if (needBoost) softLimitBoost(o1) else o1)
                            }
                        }
                    } else {
                        for (f in 0 until chunk) {
                            val g = nextFrameGain(targetBoost, targetFade, needBoost, needFade)
                            val baseIdx = (frameOffset + f) * chCount
                            for (c in 0 until chCount) {
                                val idx = baseIdx + c
                                val o = (ptr0[idx] / 32768f) * g
                                ptr0[idx] = floatToInt16(if (needBoost) softLimitBoost(o) else o)
                            }
                        }
                    }
                }
                frameOffset += chunk
            }
        }
        if (rampingOut) {
            bypassRampDoneFrames += frames
            if (bypassRampDoneFrames >= rampTotal) {
                bypassRampActive = false
                bypassRampDoneFrames = 0
                if (frameGen == gen) {
                    currentFrame = null
                    djDsp.setFrame(null)
                    pendingDspReset = true
                }
            }
        }
    }

    private fun softLimitBoost(sample: Float): Float {
        if (!sample.isFinite()) return 0f
        return tanh(sample.toDouble()).toFloat()
    }

    private fun floatToInt16(sample: Float): Short {
        val safe = (if (sample.isFinite()) sample else 0f).coerceIn(-1f, 1f)
        return (safe * 32768f).roundToInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }
}
