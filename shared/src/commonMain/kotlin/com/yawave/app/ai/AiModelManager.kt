package com.yawave.app.ai

import androidx.compose.runtime.Immutable
import com.yawave.app.lyrics.LyricsModelManager
import com.yawave.app.lyrics.LyricsModelState
import com.yawave.app.lyrics.PlatformTinyAsrEngine
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AiModelId(val dirName: String) {
    LyricsSync("tinyasr-en-ru-uk"),
    DjMixAi("dj-mix-ai"),
    Karaoke("karaoke-spleeter-2stems"),
}

@Immutable
sealed interface AiModelState {
    data object Unsupported : AiModelState
    data object NotDownloaded : AiModelState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AiModelState
    data class Ready(val sizeBytes: Long) : AiModelState
    data class Error(val message: String) : AiModelState
}

internal data class AiModelFileSpec(
    val filename: String,
    val url: String,
    val expectedBytes: Long,
    val minBytes: Long,
)

internal data class AiModelSpec(
    val id: AiModelId,
    val files: List<AiModelFileSpec>,
    val sessionIds: List<String>,
) {
    val estimatedTotalBytes: Long get() = files.sumOf { it.expectedBytes }
}

/**
 * Unified on-demand model manager for every on-device ONNX Runtime 1.32.0 model in YaWave:
 * - [AiModelId.LyricsSync] (TinyASR `en-ru-uk` INT8, ~71 MB)
 * - [AiModelId.DjMixAi] (Beat This! small0 + logmel + S-KEY, ~15 MB)
 * - [AiModelId.Karaoke] (Spleeter 2-stems FP16, ~38 MB)
 */
object AiModelManager {
    private const val HF_TINYASR = "https://huggingface.co/istupakov/tinyasr-onnx/resolve/main/en-ru-uk"
    private const val HF_BEAT_THIS = "https://huggingface.co/nilsbc/beat-this-onnx/resolve/main"
    private const val HF_SKEY = "https://huggingface.co/musetric/skey-onnx/resolve/main"
    private const val HF_SPLEETER = "https://huggingface.co/ADI98211/spleeter-2stems-onnx-fp16/resolve/main"

    const val SESSION_DJ_LOGMEL = "dj_beatthis_logmel"
    const val SESSION_DJ_BEAT_THIS = "dj_beatthis_small0"
    const val SESSION_DJ_SKEY = "dj_skey"
    const val SESSION_KARAOKE_ACC = "karaoke_spleeter_acc"
    const val SESSION_KARAOKE_VOC = "karaoke_spleeter_voc"

    internal val SPECS: Map<AiModelId, AiModelSpec> = mapOf(
        AiModelId.LyricsSync to AiModelSpec(
            id = AiModelId.LyricsSync,
            files = listOf(
                AiModelFileSpec("config.json", "$HF_TINYASR/config.json", 438L, 100L),
                AiModelFileSpec("tokens.json", "$HF_TINYASR/tokens.json", 39_800L, 10_000L),
                AiModelFileSpec("decoder.int8.onnx", "$HF_TINYASR/decoder.int8.onnx", 4_278_000L, 1_000_000L),
                AiModelFileSpec("joiner.int8.onnx", "$HF_TINYASR/joiner.int8.onnx", 1_625_000L, 500_000L),
                AiModelFileSpec("encoder.int8.onnx", "$HF_TINYASR/encoder.int8.onnx", 68_510_000L, 30_000_000L),
            ),
            sessionIds = emptyList(),
        ),
        AiModelId.DjMixAi to AiModelSpec(
            id = AiModelId.DjMixAi,
            files = listOf(
                AiModelFileSpec("skey.onnx", "$HF_SKEY/skey.onnx", 335_000L, 100_000L),
                AiModelFileSpec("logmel.onnx", "$HF_BEAT_THIS/logmel.onnx", 4_468_830L, 1_000_000L),
                AiModelFileSpec("beat_this_small0.onnx", "$HF_BEAT_THIS/beat_this_small0.onnx", 10_555_642L, 5_000_000L),
            ),
            sessionIds = listOf(SESSION_DJ_LOGMEL, SESSION_DJ_BEAT_THIS, SESSION_DJ_SKEY),
        ),
        AiModelId.Karaoke to AiModelSpec(
            id = AiModelId.Karaoke,
            files = listOf(
                AiModelFileSpec("accompaniment.fp16.onnx", "$HF_SPLEETER/accompaniment.fp16.onnx", 19_680_000L, 10_000_000L),
                AiModelFileSpec("vocals.fp16.onnx", "$HF_SPLEETER/vocals.fp16.onnx", 19_680_000L, 10_000_000L),
            ),
            sessionIds = listOf(SESSION_KARAOKE_ACC, SESSION_KARAOKE_VOC),
        ),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<AiModelId, AiModelState>>(
        AiModelId.entries.associateWith { AiModelState.NotDownloaded },
    )
    val states: StateFlow<Map<AiModelId, AiModelState>> = _states.asStateFlow()

    private val jobsLock = SyncReLock()
    private val downloadJobs = mutableMapOf<AiModelId, Job>()

    init {
        // Keep LyricsSync mirrored into unified AI model states
        scope.launch {
            LyricsModelManager.state.collect { ls ->
                val mapped = when (ls) {
                    LyricsModelState.Unsupported -> AiModelState.Unsupported
                    LyricsModelState.NotDownloaded -> AiModelState.NotDownloaded
                    is LyricsModelState.Downloading -> AiModelState.Downloading(ls.progress, ls.downloadedBytes, ls.totalBytes)
                    is LyricsModelState.Ready -> AiModelState.Ready(ls.sizeBytes)
                    is LyricsModelState.Error -> AiModelState.Error(ls.message)
                }
                _states.update { it + (AiModelId.LyricsSync to mapped) }
            }
        }
    }

    val isRuntimeSupported: Boolean
        get() = PlatformOnnxRuntime.isRuntimeSupported || PlatformTinyAsrEngine.isRuntimeSupported

    fun isModelSupported(id: AiModelId): Boolean = when (id) {
        AiModelId.LyricsSync -> PlatformTinyAsrEngine.isRuntimeSupported
        else -> PlatformOnnxRuntime.isRuntimeSupported
    }

    fun estimatedTotalBytes(id: AiModelId): Long = SPECS.getValue(id).estimatedTotalBytes

    fun modelDirPath(id: AiModelId): String =
        PlatformAiStorage.modelsRootDirPath().trimEnd('/', '\\') + "/" + id.dirName

    fun modelFilePath(id: AiModelId, filename: String): String =
        modelDirPath(id) + "/" + filename

    fun cacheDirPath(subdir: String): String =
        PlatformAiStorage.aiCacheRootDirPath().trimEnd('/', '\\') + "/" + subdir

    fun isModelReady(id: AiModelId): Boolean {
        if (id == AiModelId.LyricsSync) return LyricsModelManager.isModelReady()
        if (!PlatformOnnxRuntime.isRuntimeSupported) return false
        val spec = SPECS.getValue(id)
        return spec.files.all { fileSpec ->
            PlatformAiStorage.fileSize(modelFilePath(id, fileSpec.filename)) >= fileSpec.minBytes
        }
    }

    fun installedModelBytes(id: AiModelId): Long {
        if (id == AiModelId.LyricsSync) return LyricsModelManager.installedModelBytes()
        if (!isModelReady(id)) return 0L
        val spec = SPECS.getValue(id)
        return spec.files.sumOf { fileSpec ->
            PlatformAiStorage.fileSize(modelFilePath(id, fileSpec.filename)).coerceAtLeast(0L)
        }
    }

    fun totalInstalledModelsBytes(): Long = AiModelId.entries.sumOf { installedModelBytes(it) }

    fun readyModelCount(): Int = AiModelId.entries.count { isModelReady(it) }

    fun totalAiCacheBytes(): Long {
        return LyricsModelManager.syncedCacheSizeBytes() +
            PlatformAiStorage.directorySizeBytes(PlatformAiStorage.aiCacheRootDirPath())
    }

    fun clearAllAiCaches(): Long {
        val syncedFreed = LyricsModelManager.clearSyncedLyricsCache()
        val aiCacheDir = PlatformAiStorage.aiCacheRootDirPath()
        val otherFreed = PlatformAiStorage.directorySizeBytes(aiCacheDir)
        PlatformAiStorage.deletePath(aiCacheDir)
        return syncedFreed + otherFreed
    }

    fun clearCacheSubdir(subdir: String): Long {
        val dir = cacheDirPath(subdir)
        val before = PlatformAiStorage.directorySizeBytes(dir)
        PlatformAiStorage.deletePath(dir)
        return before
    }

    fun refreshState(id: AiModelId) {
        if (id == AiModelId.LyricsSync) {
            LyricsModelManager.refreshState()
            return
        }
        val current = _states.value[id]
        if (current is AiModelState.Downloading) return
        val next = when {
            !PlatformOnnxRuntime.isRuntimeSupported -> AiModelState.Unsupported
            isModelReady(id) -> AiModelState.Ready(installedModelBytes(id))
            else -> AiModelState.NotDownloaded
        }
        _states.update { it + (id to next) }
    }

    fun refreshAll() {
        LyricsModelManager.refreshState()
        for (id in AiModelId.entries) {
            if (id != AiModelId.LyricsSync) refreshState(id)
        }
    }

    fun startDownload(id: AiModelId, onComplete: ((Boolean) -> Unit)? = null) {
        if (id == AiModelId.LyricsSync) {
            LyricsModelManager.startDownload(onComplete)
            return
        }
        if (!PlatformOnnxRuntime.isRuntimeSupported) {
            _states.update { it + (id to AiModelState.Unsupported) }
            onComplete?.invoke(false)
            return
        }
        if (isModelReady(id)) {
            _states.update { it + (id to AiModelState.Ready(installedModelBytes(id))) }
            onComplete?.invoke(true)
            return
        }
        jobsLock.withLock {
            if (downloadJobs[id]?.isActive == true) return
            downloadJobs[id] = scope.launch {
                try {
                    val ok = downloadBlocking(id)
                    onComplete?.invoke(ok)
                } finally {
                    val self = coroutineContext[Job]
                    jobsLock.withLock {
                        if (downloadJobs[id] === self) {
                            downloadJobs.remove(id)
                        }
                    }
                }
            }
        }
    }

    fun cancelDownload(id: AiModelId) {
        if (id == AiModelId.LyricsSync) {
            LyricsModelManager.cancelDownload()
            return
        }
        val job = jobsLock.withLock { downloadJobs.remove(id) }
        job?.cancel()
        refreshState(id)
    }

    suspend fun downloadBlocking(id: AiModelId): Boolean {
        if (id == AiModelId.LyricsSync) {
            return LyricsModelManager.downloadModelBlocking()
        }
        if (!PlatformOnnxRuntime.isRuntimeSupported) {
            _states.update { it + (id to AiModelState.Unsupported) }
            return false
        }
        if (isModelReady(id)) {
            _states.update { it + (id to AiModelState.Ready(installedModelBytes(id))) }
            return true
        }
        val spec = SPECS.getValue(id)
        return withContext(Dispatchers.IO) {
            try {
                var completedPriorBytes = 0L
                val totalEstimate = spec.estimatedTotalBytes.coerceAtLeast(1L)
                _states.update { it + (id to AiModelState.Downloading(0f, 0L, totalEstimate)) }

                for (fileSpec in spec.files) {
                    val dest = modelFilePath(id, fileSpec.filename)
                    val existing = PlatformAiStorage.fileSize(dest)
                    if (existing >= fileSpec.minBytes) {
                        completedPriorBytes += existing
                        val frac = (completedPriorBytes.toDouble() / totalEstimate.toDouble()).toFloat().coerceIn(0f, 0.99f)
                        _states.update { it + (id to AiModelState.Downloading(frac, completedPriorBytes, totalEstimate)) }
                        continue
                    }

                    val ok = PlatformAiStorage.downloadFile(fileSpec.url, dest) { fileDone, fileTotal ->
                        val effectiveTotal = if (fileTotal > 0L) {
                            (totalEstimate - fileSpec.expectedBytes + fileTotal).coerceAtLeast(1L)
                        } else {
                            totalEstimate
                        }
                        val overallDone = completedPriorBytes + fileDone
                        val frac = (overallDone.toDouble() / effectiveTotal.toDouble()).toFloat().coerceIn(0f, 0.99f)
                        _states.update { it + (id to AiModelState.Downloading(frac, overallDone, effectiveTotal)) }
                    }
                    val actualSize = PlatformAiStorage.fileSize(dest)
                    if (!ok || actualSize < fileSpec.minBytes) {
                        PlatformAiStorage.deletePath(dest)
                        _states.update { it + (id to AiModelState.Error("Failed to download ${fileSpec.filename}")) }
                        return@withContext false
                    }
                    completedPriorBytes += actualSize
                }

                _states.update { it + (id to AiModelState.Ready(installedModelBytes(id))) }
                true
            } catch (e: CancellationException) {
                refreshState(id)
                throw e
            } catch (t: Throwable) {
                _states.update { it + (id to AiModelState.Error(t.message ?: "Download failed")) }
                false
            }
        }
    }

    suspend fun deleteModel(id: AiModelId): Long = withContext(Dispatchers.IO) {
        if (id == AiModelId.LyricsSync) {
            return@withContext LyricsModelManager.deleteModel()
        }
        val job = jobsLock.withLock { downloadJobs.remove(id) }
        job?.cancel()
        val spec = SPECS.getValue(id)
        for (sid in spec.sessionIds) {
            PlatformOnnxRuntime.releaseSession(sid)
        }
        val dir = modelDirPath(id)
        val before = PlatformAiStorage.directorySizeBytes(dir)
        PlatformAiStorage.deletePath(dir)
        _states.update {
            it + (
                id to if (PlatformOnnxRuntime.isRuntimeSupported) {
                    AiModelState.NotDownloaded
                } else {
                    AiModelState.Unsupported
                }
            )
        }
        before
    }
}
