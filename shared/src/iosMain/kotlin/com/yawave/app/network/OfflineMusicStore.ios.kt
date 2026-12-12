@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.network

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

actual object OfflineMusicStore {
    private const val INDEX_FILE = "index.json"
    private const val COLLECTIONS_FILE = "offline_collections.json"
    private val metaById = LinkedHashMap<String, OfflineTrackMeta>()
    private var loaded = false

    private val basePath: String? by lazy {
        val docs = NSSearchPathForDirectoriesInDomains(
            NSDocumentDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: return@lazy null
        val dir = "$docs/ya-wave/offline"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = "$dir/tracks",
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        dir
    }

    private fun tracksPath(): String? = basePath?.let { "$it/tracks" }

    private fun indexPath(): String? = basePath?.let { "$it/$INDEX_FILE" }

    private fun collectionsPath(): String? = basePath?.let { "$it/$COLLECTIONS_FILE" }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        metaById.clear()
        val idx = indexPath() ?: return
        val tDir = tracksPath() ?: return
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(idx)) return
        val raw = NSString.stringWithContentsOfFile(idx, encoding = NSUTF8StringEncoding, error = null) ?: return
        for (entry in OfflineIndexCodec.decode(raw)) {
            if (entry.id.isBlank() || entry.fileName.isBlank()) continue
            if (fm.fileExistsAtPath("$tDir/${entry.fileName}")) {
                metaById[entry.id] = entry
            }
        }
    }

    private fun persistIndex() {
        val idx = indexPath() ?: return
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        val encoded = OfflineIndexCodec.encode(sorted)
        (encoded as NSString).writeToFile(idx, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    actual fun loadIndex(): List<OfflineTrackMeta> {
        ensureLoaded()
        return metaById.values.sortedByDescending { it.savedAtMs }
    }

    actual fun localFilePath(trackId: String): String? {
        ensureLoaded()
        val entry = metaById[trackId] ?: return null
        val tDir = tracksPath() ?: return null
        val path = "$tDir/${entry.fileName}"
        return if (NSFileManager.defaultManager.fileExistsAtPath(path)) {
            path
        } else {
            metaById.remove(trackId)
            persistIndex()
            null
        }
    }

    actual fun isDownloaded(trackId: String): Boolean = localFilePath(trackId) != null

    actual fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> = runCatching {
        ensureLoaded()
        val tDir = tracksPath() ?: error("Не удалось открыть директорию офлайн-хранилища")
        val safeName = meta.fileName.ifBlank { "${OfflineIndexCodec.sanitizeTrackId(meta.id)}.mp3" }
        val target = "$tDir/$safeName"
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        val ok = data.writeToFile(target, atomically = true)
        if (!ok) error("Не удалось записать файл $safeName")
        val updatedMeta = meta.copy(fileName = safeName, sizeBytes = bytes.size.toLong())
        val prev = metaById.put(meta.id, updatedMeta)
        if (prev != null && prev.fileName != safeName) {
            NSFileManager.defaultManager.removeItemAtPath("$tDir/${prev.fileName}", error = null)
        }
        persistIndex()
        target
    }

    actual fun removeTrack(trackId: String): Boolean {
        ensureLoaded()
        val tDir = tracksPath() ?: return false
        val removed = metaById.remove(trackId) ?: return false
        NSFileManager.defaultManager.removeItemAtPath("$tDir/${removed.fileName}", error = null)
        persistIndex()
        return true
    }

    actual fun clearAll(): Boolean {
        ensureLoaded()
        val tDir = tracksPath() ?: return false
        val colPath = collectionsPath()
        val fm = NSFileManager.defaultManager
        val hadAny = metaById.isNotEmpty() || (colPath != null && fm.fileExistsAtPath(colPath))
        metaById.values.forEach { entry ->
            fm.removeItemAtPath("$tDir/${entry.fileName}", error = null)
        }
        metaById.clear()
        persistIndex()
        if (colPath != null && fm.fileExistsAtPath(colPath)) {
            fm.removeItemAtPath(colPath, error = null)
        }
        return hadAny
    }

    actual fun totalSizeBytes(): Long {
        ensureLoaded()
        return metaById.values.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }

    actual fun readCollectionsJson(): String? {
        val path = collectionsPath() ?: return null
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return null
        return NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
    }

    actual fun writeCollectionsJson(raw: String): Boolean {
        val path = collectionsPath() ?: return false
        return (raw as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    actual fun clearCollectionsJson(): Boolean {
        val path = collectionsPath() ?: return false
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return false
        return fm.removeItemAtPath(path, error = null)
    }
}
