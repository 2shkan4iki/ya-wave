package com.yawave.app.network

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.util.concurrent.ConcurrentHashMap

actual object OfflineMusicStore {
    private const val INDEX_FILE = "index.json"
    private const val COLLECTIONS_FILE = "offline_collections.json"
    private val lock = Any()
    private val metaById = ConcurrentHashMap<String, OfflineTrackMeta>()

    @Volatile
    private var loaded = false

    private fun baseDir(): File = File(PlatformAssetStorage.resolveConfigDir(), "offline").apply { mkdirs() }

    private fun tracksDir(): File = File(baseDir(), "tracks").apply { mkdirs() }

    private fun indexFile(): File = File(baseDir(), INDEX_FILE)

    private fun collectionsFile(): File = File(baseDir(), COLLECTIONS_FILE)

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            metaById.clear()
            val idx = indexFile()
            if (idx.isFile) {
                val raw = runCatching { idx.readText() }.getOrNull().orEmpty()
                val tDir = tracksDir()
                for (entry in OfflineIndexCodec.decode(raw)) {
                    if (entry.id.isBlank() || entry.fileName.isBlank()) continue
                    if (File(tDir, entry.fileName).isFile) {
                        metaById[entry.id] = entry
                    }
                }
            }
            loaded = true
        }
    }

    private fun persistIndexLocked() {
        val idx = indexFile()
        val tmp = File(baseDir(), "$INDEX_FILE.tmp")
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        tmp.writeText(OfflineIndexCodec.encode(sorted))
        if (!tmp.renameTo(idx)) {
            idx.writeText(OfflineIndexCodec.encode(sorted))
            tmp.delete()
        }
    }

    actual fun loadIndex(): List<OfflineTrackMeta> {
        ensureLoaded()
        return metaById.values.sortedByDescending { it.savedAtMs }
    }

    actual fun localFilePath(trackId: String): String? {
        ensureLoaded()
        val entry = metaById[trackId] ?: return null
        val file = File(tracksDir(), entry.fileName)
        return if (file.isFile) {
            file.absolutePath
        } else {
            synchronized(lock) {
                metaById.remove(trackId)
                runCatching { persistIndexLocked() }
            }
            null
        }
    }

    actual fun isDownloaded(trackId: String): Boolean = localFilePath(trackId) != null

    actual fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> = runCatching {
        ensureLoaded()
        val tDir = tracksDir()
        val safeName = meta.fileName.ifBlank { "${OfflineIndexCodec.sanitizeTrackId(meta.id)}.mp3" }
        val target = File(tDir, safeName)
        val tmp = File(tDir, "$safeName.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        val updatedMeta = meta.copy(fileName = safeName, sizeBytes = bytes.size.toLong())
        synchronized(lock) {
            val prev = metaById.put(meta.id, updatedMeta)
            if (prev != null && prev.fileName != safeName) {
                runCatching { File(tDir, prev.fileName).delete() }
            }
            persistIndexLocked()
        }
        target.absolutePath
    }

    actual fun removeTrack(trackId: String): Boolean {
        ensureLoaded()
        val tDir = tracksDir()
        return synchronized(lock) {
            val removed = metaById.remove(trackId) ?: return@synchronized false
            runCatching { File(tDir, removed.fileName).delete() }
            runCatching { persistIndexLocked() }
            true
        }
    }

    actual fun clearAll(): Boolean {
        ensureLoaded()
        val tDir = tracksDir()
        return synchronized(lock) {
            val colFile = collectionsFile()
            val colTmp = File(baseDir(), "$COLLECTIONS_FILE.tmp")
            val hadAny = metaById.isNotEmpty() || colFile.isFile
            metaById.values.forEach { entry ->
                runCatching { File(tDir, entry.fileName).delete() }
            }
            metaById.clear()
            runCatching { persistIndexLocked() }
            runCatching { colTmp.delete() }
            runCatching { colFile.delete() }
            hadAny
        }
    }

    actual fun totalSizeBytes(): Long {
        ensureLoaded()
        return metaById.values.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }

    actual fun readCollectionsJson(): String? = synchronized(lock) {
        val file = collectionsFile()
        if (!file.isFile) return@synchronized null
        runCatching { file.readText() }.getOrNull()
    }

    actual fun writeCollectionsJson(raw: String): Boolean = synchronized(lock) {
        runCatching {
            val dir = baseDir()
            val file = collectionsFile()
            val tmp = File(dir, "$COLLECTIONS_FILE.tmp")
            tmp.writeText(raw)
            if (!tmp.renameTo(file)) {
                file.writeText(raw)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    actual fun clearCollectionsJson(): Boolean = synchronized(lock) {
        val file = collectionsFile()
        val tmp = File(baseDir(), "$COLLECTIONS_FILE.tmp")
        runCatching { tmp.delete() }
        if (!file.exists()) false else runCatching { file.delete() }.getOrDefault(false)
    }
}
