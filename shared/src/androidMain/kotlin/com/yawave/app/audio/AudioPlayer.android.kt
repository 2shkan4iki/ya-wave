package com.yawave.app.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.audio.nativeengine.NativeAudioJni

actual fun createAudioPlayer(): AudioPlayer = AndroidAudioPlayer()

/**
 * Android [NativeAudioBackend] implementation backed by `:native-audio` (`libyawave_audio.so`
 * via Oboe + FFmpeg + OkHttp Range streaming).
 */
internal class AndroidNativeAudioBackend(
    private val jni: NativeAudioJni = NativeAudioJni(),
) : NativeAudioBackend {

    override fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    ) {
        jni.load(
            url = url,
            userAgent = userAgent,
            autoPlay = autoPlay,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
            genId = genId,
            retireFadeOutMs = retireFadeOutMs,
        )
    }

    override fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        jni.preloadNext(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun clearPreload() = jni.clearPreload()

    override fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        startPositionSec: Float,
    ) {
        jni.prepareCrossfade(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            startPositionSec = startPositionSec,
        )
    }

    override fun commitCrossfadeIfReady(newGenId: Long): Boolean =
        jni.commitCrossfadeIfReady(newGenId)

    override fun finishCrossfade() = jni.finishCrossfade()

    override fun prepareSyncDeckB(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationGainDb: Float,
        cueInSec: Float,
    ) {
        jni.prepareSyncDeckB(
            url = url,
            userAgent = userAgent,
            expectFlac = expectFlac,
            normalizationDb = normalizationGainDb,
            cueInSec = cueInSec,
        )
    }

    override fun startSyncDeckB(): Boolean = jni.startSyncDeckB()

    override fun completeSyncTransition(newGenId: Long): Boolean =
        jni.completeSyncTransition(newGenId)

    override fun cancelSyncTransition(keepIncoming: Boolean, genId: Long) =
        jni.cancelSyncTransition(keepIncoming, genId)

    override fun play() = jni.play()

    override fun pause() = jni.pause()

    override fun stop() = jni.stop()

    override fun seekTo(positionSec: Float) = jni.seekTo(positionSec)

    override fun setVolume(volume: Float) = jni.setVolume(volume)

    override fun setMuted(muted: Boolean) = jni.setMuted(muted)

    override fun setDuckGain(duckGain: Float) = jni.setDuckGain(duckGain)

    override fun setNormalizeVolume(enabled: Boolean) = jni.setNormalizeEnabled(enabled)

    override fun setTrackNormalizationGainDb(gainDb: Float) = jni.setTrackNormalizationDb(gainDb)

    override fun setPlaybackRate(rate: Float, preservePitch: Boolean) =
        jni.setPlaybackRate(rate, preservePitch)

    override fun setEqualizer(settings: AudioEqSettings) {
        val norm = settings.normalized()
        val gains = FloatArray(10) { i -> norm.gains.getOrElse(i) { 0f } }
        jni.setEqualizer(norm.enabled, norm.preamp, gains)
    }

    override fun setDeckDspFrame(role: NativeDeckRole, frame: DjDeckDspFrame?) {
        if (frame == null) {
            jni.clearDeckDspFrame(role.raw)
            return
        }
        val filterModeRaw = when (frame.filterMode) {
            DjDeckFilterMode.Bypass -> 0
            DjDeckFilterMode.HighPass -> 1
            DjDeckFilterMode.LowPass -> 2
            DjDeckFilterMode.BandPass -> 3
        }
        val limiterModeRaw = when (frame.limiterMode) {
            DjLimiterMode.Off -> 0
            DjLimiterMode.SoftTanh -> 1
            DjLimiterMode.ClubHard -> 2
        }
        jni.setDeckDspFrame(
            role = role.raw,
            enabled = true,
            volume = frame.volume,
            lowGain = frame.lowGain,
            midGain = frame.midGain,
            highGain = frame.highGain,
            lowCrossHz = frame.lowCrossHz,
            highCrossHz = frame.highCrossHz,
            filterOrder24Db = frame.filterOrder24Db,
            filterMode = filterModeRaw,
            filterCutoffHz = frame.filterCutoffHz,
            filterQ = frame.filterQ,
            playbackRate = frame.playbackRate,
            preservePitch = frame.preservePitch,
            echoWet = frame.echoWet,
            echoFeedback = frame.echoFeedback,
            echoDelayMs = frame.echoDelayMs,
            limiterMode = limiterModeRaw,
            limiterCeilingLinear = frame.limiterCeilingLinear,
        )
    }

    override fun setPairHeadroom(headroomLinear: Float) = jni.setPairHeadroom(headroomLinear)

    override fun setBassTapEnabled(enabled: Boolean) = jni.setBassTapEnabled(enabled)

    override fun getSnapshot(): NativeEngineSnapshot {
        val raw = jni.getSnapshot()
        val status = when (raw.statusCode) {
            1 -> PlaybackStatus.Loading
            2 -> PlaybackStatus.Playing
            3 -> PlaybackStatus.Paused
            4 -> PlaybackStatus.Ended
            5 -> PlaybackStatus.Error
            else -> PlaybackStatus.Idle
        }
        return NativeEngineSnapshot(
            status = status,
            buffering = raw.buffering,
            hasAudibleOutput = raw.hasAudibleOutput,
            outgoingActive = raw.outgoingActive,
            preloadReady = raw.preloadReady,
            preloadFailed = raw.preloadFailed,
            activeGenId = raw.activeGenId,
            positionMs = raw.positionMs,
            durationMs = raw.durationMs,
            bufferedMs = raw.bufferedMs,
            playbackRate = raw.playbackRate,
            audioCodec = raw.audioCodec,
            errorMessage = raw.errorMessage,
            preloadCodec = raw.preloadCodec,
            preloadDurationMs = raw.preloadDurationMs,
            preloadError = raw.preloadError,
        )
    }

    override fun exactPositionMs(): Long = jni.exactPositionMs()

    override fun drainBassSamples(maxCount: Int): List<NativeBassSample> {
        if (maxCount <= 0) return emptyList()
        val triples = FloatArray(maxCount * 3)
        val count = jni.drainBassSamples(triples, maxCount)
        if (count <= 0) return emptyList()
        return List(count) { i ->
            val base = i * 3
            NativeBassSample(
                rmsLow = triples[base],
                rmsMid = triples[base + 1],
                dtSec = triples[base + 2],
            )
        }
    }

    override fun estimatedOutputLatencyMs(): Long = jni.estimatedOutputLatencyMs()

    override fun ensureOutputStarted() = jni.ensureOutputStarted()

    override fun allowOutputIdleSleep() = jni.allowOutputIdleSleep()

    override fun release() = jni.release()
}

/**
 * Thin Android [AudioPlayer] wrapper delegating playback orchestration to [NativeAudioPlayer]
 * while managing Android [AudioManager] AudioFocus and `ACTION_AUDIO_BECOMING_NOISY`.
 */
internal class AndroidAudioPlayer private constructor(
    private val lifecycle: AndroidAudioLifecycleController,
    private val delegate: NativeAudioPlayer,
) : AudioPlayer by delegate {

    constructor(
        contextProvider: () -> Context? = PlatformAssetStorage::contextOrNull,
        backend: NativeAudioBackend = AndroidNativeAudioBackend(),
    ) : this(
        lifecycle = AndroidAudioLifecycleController(contextProvider),
        backend = backend,
    )

    private constructor(
        lifecycle: AndroidAudioLifecycleController,
        backend: NativeAudioBackend,
    ) : this(
        lifecycle = lifecycle,
        delegate = NativeAudioPlayer(backend = backend, lifecycleHook = lifecycle),
    )

    init {
        lifecycle.attach(delegate)
    }
}

private class AndroidAudioLifecycleController(
    private val contextProvider: () -> Context?,
) : NativeAudioLifecycleHook {

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    @Volatile
    private var player: NativeAudioPlayer? = null

    @Volatile
    private var released: Boolean = false

    private var hasAudioFocus: Boolean = false
    private var resumeOnFocusGain: Boolean = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var noisyReceiverRegistered: Boolean = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (released) return
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                player?.pauseForSystemEvent()
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        handleAudioFocusChange(focusChange)
    }

    fun attach(nativePlayer: NativeAudioPlayer) {
        player = nativePlayer
    }

    override fun onWillStartPlayback(): Boolean {
        if (released) return false
        return when (requestAudioFocus()) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                synchronized(lock) { resumeOnFocusGain = false }
                true
            }

            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                synchronized(lock) { resumeOnFocusGain = true }
                false
            }

            else -> false
        }
    }

    override fun onPlaybackStateChanged(
        isPlaying: Boolean,
        isAudible: Boolean,
        status: PlaybackStatus,
    ) {
        if (released) return
        if (isPlaying || isAudible) {
            registerBecomingNoisyReceiver()
        } else {
            unregisterBecomingNoisyReceiver()
        }
        if (status == PlaybackStatus.Idle ||
            status == PlaybackStatus.Ended ||
            status == PlaybackStatus.Error
        ) {
            val shouldAbandon = synchronized(lock) { !resumeOnFocusGain }
            if (shouldAbandon) {
                abandonAudioFocus()
            }
        }
    }

    override fun onReleased() {
        released = true
        unregisterBecomingNoisyReceiver()
        abandonAudioFocus()
        player = null
    }

    private fun audioManager(): AudioManager? =
        contextProvider()?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun requestAudioFocus(): Int = synchronized(lock) {
        if (hasAudioFocus) {
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val manager = audioManager() ?: run {
            hasAudioFocus = true
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(audioFocusChangeListener, mainHandler)
                .build()
                .also { audioFocusRequest = it }
            manager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        result
    }

    private fun abandonAudioFocus() {
        val requestToAbandon: AudioFocusRequest?
        synchronized(lock) {
            hasAudioFocus = false
            resumeOnFocusGain = false
            requestToAbandon = audioFocusRequest
            audioFocusRequest = null
        }
        player?.setDuckGain(1f)
        val manager = audioManager() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            requestToAbandon?.let { manager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        if (released) return
        val activePlayer = player ?: return
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                activePlayer.setDuckGain(DUCK_GAIN)
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldResume = synchronized(lock) {
                    hasAudioFocus = true
                    val r = resumeOnFocusGain
                    resumeOnFocusGain = false
                    r
                }
                activePlayer.setDuckGain(1f)
                if (shouldResume) {
                    activePlayer.resumeFromSystemEvent()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val wasActive = activePlayer.isPlayingOrLoading()
                synchronized(lock) {
                    hasAudioFocus = false
                    if (wasActive) {
                        resumeOnFocusGain = true
                    }
                }
                if (wasActive) {
                    activePlayer.pauseForSystemEvent()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                synchronized(lock) {
                    hasAudioFocus = false
                    resumeOnFocusGain = false
                }
                activePlayer.setDuckGain(1f)
                if (activePlayer.state.value.status != PlaybackStatus.Ended) {
                    activePlayer.pauseForSystemEvent()
                }
                abandonAudioFocus()
            }
        }
    }

    private fun registerBecomingNoisyReceiver() {
        val ctx = contextProvider()?.applicationContext ?: return
        synchronized(lock) {
            if (noisyReceiverRegistered || released) return
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(becomingNoisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    ctx.registerReceiver(becomingNoisyReceiver, filter)
                }
                noisyReceiverRegistered = true
            }
        }
    }

    private fun unregisterBecomingNoisyReceiver() {
        val ctx = contextProvider()?.applicationContext ?: return
        synchronized(lock) {
            if (!noisyReceiverRegistered) return
            noisyReceiverRegistered = false
            runCatching { ctx.unregisterReceiver(becomingNoisyReceiver) }
        }
    }

    private companion object {
        const val DUCK_GAIN = 0.25f
    }
}
