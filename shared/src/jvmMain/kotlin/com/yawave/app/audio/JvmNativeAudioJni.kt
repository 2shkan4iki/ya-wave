package com.yawave.app.audio

import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Snapshot carrier populated by [JvmNativeAudioJni.getSnapshot].
 */
data class JvmNativeSnapshotRaw(
    val statusCode: Int,
    val buffering: Boolean,
    val hasAudibleOutput: Boolean,
    val outgoingActive: Boolean,
    val preloadReady: Boolean,
    val preloadFailed: Boolean,
    val activeGenId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
    val playbackRate: Float,
    val audioCodec: String,
    val errorMessage: String?,
    val preloadCodec: String,
    val preloadDurationMs: Long,
    val preloadError: String?,
)

/**
 * Safe Kotlin JNI handle wrapper for desktop `native-audio-desktop`
 * (`libyawave_audio.so` / `yawave_audio.dll` / `libyawave_audio.dylib`).
 *
 * Uses a [ReentrantReadWriteLock] so concurrent control/poll calls never race with [release]
 * while allowing multiple concurrent read-side JNI calls without blocking each other.
 */
class JvmNativeAudioJni {
    private val lock = ReentrantReadWriteLock()
    private val pollLock = SyncReLock()
    private val pollInts = IntArray(6)
    private val pollLongs = LongArray(5)
    private val pollFloats = FloatArray(1)
    private val pollStrings = arrayOfNulls<String>(4)
    private var handle: Long

    init {
        if (!isAvailable()) {
            throw UnsatisfiedLinkError("Native audio library yawave_audio is not available")
        }
        handle = nativeCreate()
    }

    private inline fun <T> withHandle(defaultValue: T, block: (Long) -> T): T =
        lock.read {
            val h = handle
            if (h == 0L) defaultValue else block(h)
        }

    fun load(
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    ) = withHandle(Unit) { h ->
        nativeLoad(
            h,
            url,
            userAgent,
            autoPlay,
            expectFlac,
            normalizationDb,
            startPositionSec,
            genId,
            retireFadeOutMs,
        )
    }

    fun preloadNext(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    ) = withHandle(Unit) { h ->
        nativePreloadNext(h, url, userAgent, expectFlac, normalizationDb, startPositionSec)
    }

    fun clearPreload() = withHandle(Unit) { h -> nativeClearPreload(h) }

    fun prepareCrossfade(
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    ) = withHandle(Unit) { h ->
        nativePrepareCrossfade(h, url, userAgent, expectFlac, normalizationDb, startPositionSec)
    }

    fun commitCrossfadeIfReady(newGenId: Long): Boolean =
        withHandle(false) { h -> nativeCommitCrossfadeIfReady(h, newGenId) }

    fun finishCrossfade() = withHandle(Unit) { h -> nativeFinishCrossfade(h) }

    fun play() = withHandle(Unit) { h -> nativePlay(h) }

    fun pause() = withHandle(Unit) { h -> nativePause(h) }

    fun stop() = withHandle(Unit) { h -> nativeStop(h) }

    fun seekTo(positionSec: Float) = withHandle(Unit) { h -> nativeSeekTo(h, positionSec) }

    fun setVolume(volume: Float) = withHandle(Unit) { h -> nativeSetVolume(h, volume) }

    fun setMuted(muted: Boolean) = withHandle(Unit) { h -> nativeSetMuted(h, muted) }

    fun setDuckGain(duckGain: Float) = withHandle(Unit) { h -> nativeSetDuckGain(h, duckGain) }

    fun setNormalizeEnabled(enabled: Boolean) =
        withHandle(Unit) { h -> nativeSetNormalizeEnabled(h, enabled) }

    fun setTrackNormalizationDb(gainDb: Float) =
        withHandle(Unit) { h -> nativeSetTrackNormalizationDb(h, gainDb) }

    fun setPlaybackRate(rate: Float, preservePitch: Boolean) =
        withHandle(Unit) { h -> nativeSetPlaybackRate(h, rate, preservePitch) }

    fun setEqualizer(enabled: Boolean, preamp: Float, gainsDb: FloatArray) =
        withHandle(Unit) { h -> nativeSetEqualizer(h, enabled, preamp, gainsDb) }

    fun setDeckDspFrame(
        role: Int,
        enabled: Boolean,
        volume: Float,
        lowGain: Float,
        midGain: Float,
        highGain: Float,
        lowCrossHz: Float,
        highCrossHz: Float,
        filterOrder24Db: Boolean,
        filterMode: Int,
        filterCutoffHz: Float,
        filterQ: Float,
        playbackRate: Float,
        preservePitch: Boolean,
        echoWet: Float,
        echoFeedback: Float,
        echoDelayMs: Float,
        limiterMode: Int,
        limiterCeilingLinear: Float,
    ) = withHandle(Unit) { h ->
        nativeSetDeckDspFrame(
            h,
            role,
            enabled,
            volume,
            lowGain,
            midGain,
            highGain,
            lowCrossHz,
            highCrossHz,
            filterOrder24Db,
            filterMode,
            filterCutoffHz,
            filterQ,
            playbackRate,
            preservePitch,
            echoWet,
            echoFeedback,
            echoDelayMs,
            limiterMode,
            limiterCeilingLinear,
        )
    }

    fun clearDeckDspFrame(role: Int) = withHandle(Unit) { h -> nativeClearDeckDspFrame(h, role) }

    fun setPairHeadroom(headroomLinear: Float) =
        withHandle(Unit) { h -> nativeSetPairHeadroom(h, headroomLinear) }

    fun setBassTapEnabled(enabled: Boolean) =
        withHandle(Unit) { h -> nativeSetBassTapEnabled(h, enabled) }

    fun setKaraokeStem(instWavPath: String?, vocalLevel: Float) =
        withHandle(Unit) { h -> nativeSetKaraokeStem(h, instWavPath, vocalLevel) }

    fun setKaraokeVocalLevel(vocalLevel: Float) =
        withHandle(Unit) { h -> nativeSetKaraokeVocalLevel(h, vocalLevel) }

    fun getSnapshot(): JvmNativeSnapshotRaw = withHandle(EMPTY_SNAPSHOT) { h ->
        pollLock.withLock {
            try {
                nativeGetSnapshot(h, pollInts, pollLongs, pollFloats, pollStrings)
                JvmNativeSnapshotRaw(
                    statusCode = pollInts[0],
                    buffering = pollInts[1] != 0,
                    hasAudibleOutput = pollInts[2] != 0,
                    outgoingActive = pollInts[3] != 0,
                    preloadReady = pollInts[4] != 0,
                    preloadFailed = pollInts[5] != 0,
                    activeGenId = pollLongs[0],
                    positionMs = pollLongs[1],
                    durationMs = pollLongs[2],
                    bufferedMs = pollLongs[3],
                    playbackRate = pollFloats[0],
                    audioCodec = pollStrings[0].orEmpty(),
                    errorMessage = pollStrings[1],
                    preloadCodec = pollStrings[2].orEmpty(),
                    preloadDurationMs = pollLongs[4],
                    preloadError = pollStrings[3],
                )
            } finally {
                pollStrings[0] = null
                pollStrings[1] = null
                pollStrings[2] = null
                pollStrings[3] = null
            }
        }
    }

    fun exactPositionMs(): Long = withHandle(0L) { h -> nativeExactPositionMs(h) }

    fun drainBassSamples(outTriples: FloatArray, maxCount: Int): Int =
        withHandle(0) { h -> nativeDrainBassSamples(h, outTriples, maxCount) }

    fun ensureOutputStarted() = withHandle(Unit) { h -> nativeEnsureOutputStarted(h) }

    fun allowOutputIdleSleep() = withHandle(Unit) { h -> nativeAllowOutputIdleSleep(h) }

    fun estimatedOutputLatencyMs(): Long =
        withHandle(0L) { h -> nativeEstimatedOutputLatencyMs(h) }

    fun release() {
        val oldHandle = lock.write {
            val h = handle
            handle = 0L
            h
        }
        if (oldHandle != 0L) {
            nativeDestroy(oldHandle)
        }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeLoad(
        handle: Long,
        url: String,
        userAgent: String,
        autoPlay: Boolean,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
        genId: Long,
        retireFadeOutMs: Float,
    )

    private external fun nativePreloadNext(
        handle: Long,
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    )

    private external fun nativeClearPreload(handle: Long)
    private external fun nativePrepareCrossfade(
        handle: Long,
        url: String,
        userAgent: String,
        expectFlac: Boolean,
        normalizationDb: Float,
        startPositionSec: Float,
    )

    private external fun nativeCommitCrossfadeIfReady(handle: Long, newGenId: Long): Boolean
    private external fun nativeFinishCrossfade(handle: Long)

    private external fun nativePlay(handle: Long)
    private external fun nativePause(handle: Long)
    private external fun nativeStop(handle: Long)
    private external fun nativeSeekTo(handle: Long, positionSec: Float)
    private external fun nativeSetVolume(handle: Long, volume: Float)
    private external fun nativeSetMuted(handle: Long, muted: Boolean)
    private external fun nativeSetDuckGain(handle: Long, duckGain: Float)
    private external fun nativeSetNormalizeEnabled(handle: Long, enabled: Boolean)
    private external fun nativeSetTrackNormalizationDb(handle: Long, gainDb: Float)
    private external fun nativeSetPlaybackRate(handle: Long, rate: Float, preservePitch: Boolean)
    private external fun nativeSetEqualizer(
        handle: Long,
        enabled: Boolean,
        preamp: Float,
        gainsDb: FloatArray,
    )

    private external fun nativeSetDeckDspFrame(
        handle: Long,
        role: Int,
        enabled: Boolean,
        volume: Float,
        lowGain: Float,
        midGain: Float,
        highGain: Float,
        lowCrossHz: Float,
        highCrossHz: Float,
        filterOrder24Db: Boolean,
        filterMode: Int,
        filterCutoffHz: Float,
        filterQ: Float,
        playbackRate: Float,
        preservePitch: Boolean,
        echoWet: Float,
        echoFeedback: Float,
        echoDelayMs: Float,
        limiterMode: Int,
        limiterCeilingLinear: Float,
    )

    private external fun nativeClearDeckDspFrame(handle: Long, role: Int)
    private external fun nativeSetPairHeadroom(handle: Long, headroomLinear: Float)
    private external fun nativeSetBassTapEnabled(handle: Long, enabled: Boolean)
    private external fun nativeSetKaraokeStem(
        handle: Long,
        instWavPath: String?,
        vocalLevel: Float,
    )
    private external fun nativeSetKaraokeVocalLevel(handle: Long, vocalLevel: Float)
    private external fun nativeGetSnapshot(
        handle: Long,
        intFields: IntArray,
        longFields: LongArray,
        floatFields: FloatArray,
        stringFields: Array<String?>,
    )

    private external fun nativeExactPositionMs(handle: Long): Long
    private external fun nativeDrainBassSamples(
        handle: Long,
        outTriples: FloatArray,
        maxCount: Int,
    ): Int

    private external fun nativeEnsureOutputStarted(handle: Long)
    private external fun nativeAllowOutputIdleSleep(handle: Long)
    private external fun nativeEstimatedOutputLatencyMs(handle: Long): Long

    companion object {
        private data class LoadState(
            val available: Boolean,
            val loadedPath: String?,
        )

        private val loadStateLazy = lazy { loadNativeLibraryOnce() }
        private val loadState: LoadState by loadStateLazy

        fun isAvailable(): Boolean = loadState.available

        fun loadedLibraryPath(): String? = loadState.loadedPath

        fun trimNativeMemory() {
            if (!loadStateLazy.isInitialized() || !loadState.available) return
            runCatching { nativeMallocTrim() }
        }

        fun createCancelToken(): Long {
            if (!isAvailable()) return 0L
            return nativeCreateCancelToken()
        }

        fun cancelToken(token: Long) {
            if (token != 0L && isAvailable()) {
                nativeCancelToken(token)
            }
        }

        fun destroyCancelToken(token: Long) {
            if (token != 0L && isAvailable()) {
                nativeDestroyCancelToken(token)
            }
        }

        fun analyzeTrackMono8k(
            url: String,
            userAgent: String,
            targetSampleRate: Int,
            callback: JvmNativePcmCallback,
            cancelToken: Long = 0L,
        ): Int {
            if (!isAvailable()) return -1
            return nativeAnalyzeTrackMono8k(url, userAgent, targetSampleRate, callback, cancelToken)
        }

        fun analyzeTrackStereoS16le(
            url: String,
            userAgent: String,
            targetSampleRate: Int,
            callback: JvmNativePcmCallback,
            cancelToken: Long = 0L,
        ): Int {
            if (!isAvailable()) return -1
            return nativeAnalyzeTrackStereoS16le(url, userAgent, targetSampleRate, callback, cancelToken)
        }

        @JvmStatic
        private external fun nativeMallocTrim()

        @JvmStatic
        private external fun nativeCreateCancelToken(): Long

        @JvmStatic
        private external fun nativeCancelToken(token: Long)

        @JvmStatic
        private external fun nativeDestroyCancelToken(token: Long)

        @JvmStatic
        private external fun nativeAnalyzeTrackMono8k(
            url: String,
            userAgent: String,
            targetSampleRate: Int,
            callback: JvmNativePcmCallback,
            cancelToken: Long,
        ): Int

        @JvmStatic
        private external fun nativeAnalyzeTrackStereoS16le(
            url: String,
            userAgent: String,
            targetSampleRate: Int,
            callback: JvmNativePcmCallback,
            cancelToken: Long,
        ): Int

        private fun loadNativeLibraryOnce(): LoadState {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            val osArch = System.getProperty("os.arch").orEmpty().lowercase()
            val isArm64 = osArch == "aarch64" || osArch == "arm64"

            val (libFileName, targetDir) = when {
                osName.startsWith("windows") -> "yawave_audio.dll" to "windows-x86_64"
                osName.contains("mac") || osName.contains("darwin") ->
                    "libyawave_audio.dylib" to if (isArm64) "macos-arm64" else "macos-x86_64"
                else -> "libyawave_audio.so" to if (isArm64) "linux-arm64" else "linux-x86_64"
            }

            val candidates = buildList<File> {
                System.getProperty("yawave.nativeAudioLibPath")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { add(File(it)) }

                System.getProperty("compose.application.resources.dir")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { add(File(it, "audio/$libFileName")) }

                windowsLauncher
                    ?.parentFile
                    ?.resolve("app/resources/audio/$libFileName")
                    ?.let { add(it) }

                var dir: File? = File(System.getProperty("user.dir").orEmpty().ifBlank { "." }).absoluteFile
                for (depth in 0..4) {
                    val cur = dir ?: break
                    add(File(cur, "third_party/native-audio-desktop/$targetDir/$libFileName"))
                    dir = cur.parentFile
                }
            }

            for (candidate in candidates) {
                if (candidate.isFile) {
                    val path = runCatching { candidate.canonicalPath }.getOrElse { candidate.absolutePath }
                    val loaded = runCatching { System.load(path) }.isSuccess
                    if (loaded) {
                        return LoadState(available = true, loadedPath = path)
                    }
                }
            }

            if (runCatching { System.loadLibrary("yawave_audio") }.isSuccess) {
                return LoadState(available = true, loadedPath = "java.library.path:yawave_audio")
            }

            return LoadState(available = false, loadedPath = null)
        }

        private val EMPTY_SNAPSHOT = JvmNativeSnapshotRaw(
            statusCode = 0,
            buffering = false,
            hasAudibleOutput = false,
            outgoingActive = false,
            preloadReady = false,
            preloadFailed = false,
            activeGenId = 0L,
            positionMs = 0L,
            durationMs = 0L,
            bufferedMs = 0L,
            playbackRate = 1f,
            audioCodec = "",
            errorMessage = null,
            preloadCodec = "",
            preloadDurationMs = 0L,
            preloadError = null,
        )
    }
}
