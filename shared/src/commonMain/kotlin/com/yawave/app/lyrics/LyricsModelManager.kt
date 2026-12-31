package com.yawave.app.lyrics

import androidx.compose.runtime.Immutable
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.isMeaningfulLyricLine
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Immutable
sealed interface LyricsModelState {
    data object Unsupported : LyricsModelState
    data object NotDownloaded : LyricsModelState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : LyricsModelState
    data class Ready(val sizeBytes: Long) : LyricsModelState
    data class Error(val message: String) : LyricsModelState
}

/**
 * Manages on-demand downloading, verification, and cleanup of the TinyASR (`en-ru-uk`, INT8, ~71 MB)
 * ONNX model, plus disk caching of AI-synced lyrics (`SyncLine` JSON) per track.
 */
object LyricsModelManager {
    private const val HF_BASE = "https://huggingface.co/istupakov/tinyasr-onnx/resolve/main/en-ru-uk"

    internal data class ModelFileSpec(
        val filename: String,
        val expectedBytes: Long,
        val minBytes: Long,
    )

    internal val MODEL_FILES: List<ModelFileSpec> = listOf(
        ModelFileSpec("config.json", expectedBytes = 438L, minBytes = 100L),
        ModelFileSpec("tokens.json", expectedBytes = 39_800L, minBytes = 10_000L),
        ModelFileSpec("decoder.int8.onnx", expectedBytes = 4_278_000L, minBytes = 1_000_000L),
        ModelFileSpec("joiner.int8.onnx", expectedBytes = 1_625_000L, minBytes = 500_000L),
        ModelFileSpec("encoder.int8.onnx", expectedBytes = 68_510_000L, minBytes = 30_000_000L),
    )

    val ESTIMATED_TOTAL_BYTES: Long = MODEL_FILES.sumOf { it.expectedBytes }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<LyricsModelState>(LyricsModelState.NotDownloaded)
    val state: StateFlow<LyricsModelState> = _state.asStateFlow()

    private val jobLock = SyncReLock()
    private var downloadJob: Job? = null

    fun modelFilePath(filename: String): String =
        PlatformLyricsStorage.modelDirPath().trimEnd('/', '\\') + "/" + filename

    fun isModelReady(): Boolean {
        if (!PlatformTinyAsrEngine.isRuntimeSupported) return false
        return MODEL_FILES.all { spec ->
            PlatformLyricsStorage.fileSize(modelFilePath(spec.filename)) >= spec.minBytes
        }
    }

    fun installedModelBytes(): Long {
        if (!isModelReady()) return 0L
        return MODEL_FILES.sumOf { spec ->
            PlatformLyricsStorage.fileSize(modelFilePath(spec.filename)).coerceAtLeast(0L)
        }
    }

    fun refreshState() {
        val current = _state.value
        if (current is LyricsModelState.Downloading) return
        _state.value = when {
            !PlatformTinyAsrEngine.isRuntimeSupported -> LyricsModelState.Unsupported
            isModelReady() -> LyricsModelState.Ready(installedModelBytes())
            else -> LyricsModelState.NotDownloaded
        }
    }

    fun startDownload(onComplete: ((Boolean) -> Unit)? = null) {
        if (!PlatformTinyAsrEngine.isRuntimeSupported) {
            _state.value = LyricsModelState.Unsupported
            onComplete?.invoke(false)
            return
        }
        if (isModelReady()) {
            _state.value = LyricsModelState.Ready(installedModelBytes())
            onComplete?.invoke(true)
            return
        }
        jobLock.withLock {
            if (downloadJob?.isActive == true) return
            downloadJob = scope.launch {
                try {
                    val ok = downloadModelBlocking()
                    onComplete?.invoke(ok)
                } finally {
                    val self = coroutineContext[Job]
                    jobLock.withLock {
                        if (downloadJob === self) {
                            downloadJob = null
                        }
                    }
                }
            }
        }
    }

    fun cancelDownload() {
        val job = jobLock.withLock {
            val prev = downloadJob
            downloadJob = null
            prev
        }
        job?.cancel()
        refreshState()
    }

    suspend fun downloadModelBlocking(): Boolean {
        if (!PlatformTinyAsrEngine.isRuntimeSupported) {
            _state.value = LyricsModelState.Unsupported
            return false
        }
        if (isModelReady()) {
            _state.value = LyricsModelState.Ready(installedModelBytes())
            return true
        }
        return withContext(Dispatchers.IO) {
            try {
                var completedPriorBytes = 0L
                val totalEstimate = ESTIMATED_TOTAL_BYTES
                _state.value = LyricsModelState.Downloading(0f, 0L, totalEstimate)

                for (spec in MODEL_FILES) {
                    val dest = modelFilePath(spec.filename)
                    val existing = PlatformLyricsStorage.fileSize(dest)
                    if (existing >= spec.minBytes) {
                        completedPriorBytes += existing
                        val frac = (completedPriorBytes.toDouble() / totalEstimate.toDouble()).toFloat().coerceIn(0f, 0.99f)
                        _state.value = LyricsModelState.Downloading(frac, completedPriorBytes, totalEstimate)
                        continue
                    }

                    val url = "$HF_BASE/${spec.filename}"
                    val ok = PlatformLyricsStorage.downloadFile(url, dest) { fileDone, fileTotal ->
                        val effectiveTotal = if (fileTotal > 0L) {
                            (totalEstimate - spec.expectedBytes + fileTotal).coerceAtLeast(1L)
                        } else {
                            totalEstimate
                        }
                        val overallDone = completedPriorBytes + fileDone
                        val frac = (overallDone.toDouble() / effectiveTotal.toDouble()).toFloat().coerceIn(0f, 0.99f)
                        _state.value = LyricsModelState.Downloading(frac, overallDone, effectiveTotal)
                    }
                    val actualSize = PlatformLyricsStorage.fileSize(dest)
                    if (!ok || actualSize < spec.minBytes) {
                        PlatformLyricsStorage.deletePath(dest)
                        _state.value = LyricsModelState.Error("Failed to download ${spec.filename}")
                        return@withContext false
                    }
                    completedPriorBytes += actualSize
                }

                val totalInstalled = installedModelBytes()
                _state.value = LyricsModelState.Ready(totalInstalled)
                true
            } catch (e: CancellationException) {
                refreshState()
                throw e
            } catch (t: Throwable) {
                _state.value = LyricsModelState.Error(t.message ?: "Download failed")
                false
            }
        }
    }

    suspend fun deleteModel(): Long = withContext(Dispatchers.IO) {
        val job = jobLock.withLock {
            val prev = downloadJob
            downloadJob = null
            prev
        }
        job?.cancel()
        PlatformTinyAsrEngine.releaseSessions()
        val before = PlatformLyricsStorage.directorySizeBytes(PlatformLyricsStorage.modelDirPath())
        PlatformLyricsStorage.deletePath(PlatformLyricsStorage.modelDirPath())
        _state.value = if (PlatformTinyAsrEngine.isRuntimeSupported) {
            LyricsModelState.NotDownloaded
        } else {
            LyricsModelState.Unsupported
        }
        before
    }

    // ---------- Local synced-lyrics disk cache ----------

    @Serializable
    private data class CachedSyncedPayload(
        val plainHash: String,
        val source: String = "AI Sync",
        val lines: List<CachedSyncLine> = emptyList(),
    )

    @Serializable
    private data class CachedSyncLine(
        val from: Float,
        val to: Float? = null,
        val text: String,
    )

    private fun cacheFilePath(trackId: String): String {
        val safe = buildString(trackId.length.coerceAtMost(80)) {
            for (ch in trackId) {
                if (length >= 80) break
                append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
            }
        }.ifEmpty { "track" }
        return PlatformLyricsStorage.syncedCacheDirPath().trimEnd('/', '\\') + "/$safe.json"
    }

    internal fun computePlainHash(plainLines: List<String>): String {
        // Simple stable 64-bit FNV-1a hex hash over normalized meaningful lines
        var hash = -3750763034362895579L // 0xcbf29ce484222325
        val prime = 1099511628211L
        for (line in plainLines) {
            val trimmed = line.trim()
            if (!isMeaningfulLyricLine(trimmed)) continue
            for (ch in trimmed) {
                hash = (hash xor ch.code.toLong()) * prime
            }
            hash = (hash xor 10L) * prime
        }
        return hash.toULong().toString(16)
    }

    fun loadCachedSyncedLyrics(trackId: String, plainLines: List<String>, writers: String = ""): Lyrics? {
        if (trackId.isBlank() || plainLines.isEmpty()) return null
        val raw = PlatformLyricsStorage.readTextFile(cacheFilePath(trackId)) ?: return null
        val payload = runCatching {
            HttpClientFactory.json.decodeFromString<CachedSyncedPayload>(raw)
        }.getOrNull() ?: return null
        if (payload.plainHash != computePlainHash(plainLines) || payload.lines.isEmpty()) return null
        val synced = payload.lines.mapIndexed { idx, line ->
            val nextFrom = payload.lines.getOrNull(idx + 1)?.from
            val continuousTo = when {
                nextFrom != null && nextFrom > line.from -> nextFrom
                else -> line.to
            }
            SyncLine(from = line.from, to = continuousTo, text = line.text)
        }
        return Lyrics(
            synced = synced,
            source = payload.source,
            text = plainLines,
            writers = writers,
        )
    }

    fun saveCachedSyncedLyrics(trackId: String, plainLines: List<String>, synced: List<SyncLine>, source: String = "AI Sync") {
        if (trackId.isBlank() || synced.isEmpty()) return
        val payload = CachedSyncedPayload(
            plainHash = computePlainHash(plainLines),
            source = source,
            lines = synced.map { CachedSyncLine(from = it.from, to = it.to, text = it.text) },
        )
        val encoded = runCatching {
            HttpClientFactory.json.encodeToString(CachedSyncedPayload.serializer(), payload)
        }.getOrNull() ?: return
        PlatformLyricsStorage.writeTextFile(cacheFilePath(trackId), encoded)
    }

    fun clearSyncedLyricsCache(): Long {
        val dir = PlatformLyricsStorage.syncedCacheDirPath()
        val before = PlatformLyricsStorage.directorySizeBytes(dir)
        PlatformLyricsStorage.deletePath(dir)
        return before
    }

    fun syncedCacheSizeBytes(): Long =
        PlatformLyricsStorage.directorySizeBytes(PlatformLyricsStorage.syncedCacheDirPath())
}
