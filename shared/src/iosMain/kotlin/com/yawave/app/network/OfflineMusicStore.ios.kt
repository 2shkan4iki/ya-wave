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
import platform.Foundation.NSURL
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
        "$docs/ya-wave/offline"
    }

    private fun tracksPath(): String? = basePath?.let { "$it/tracks" }

    private fun artworkPath(): String? = basePath?.let { "$it/artwork" }

    private fun ensureDirectory(path: String): Boolean {
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(path)) return true
        return fm.createDirectoryAtPath(
            path = path,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }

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

    private fun persistIndex(): Boolean {
        val idx = indexPath() ?: return false
        if (!ensureDirectory(basePath ?: return false)) return false
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        val encoded = OfflineIndexCodec.encode(sorted)
        return NSString.create(string = encoded)
            .writeToFile(idx, atomically = true, encoding = NSUTF8StringEncoding, error = null)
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
        check(ensureDirectory(tDir)) { "Не удалось создать директорию офлайн-хранилища" }
        val safeName = meta.fileName.ifBlank { "${OfflineIndexCodec.sanitizeTrackId(meta.id)}.mp3" }
        val previous = metaById[meta.id]
        var storedName = safeName
        if (previous?.fileName == safeName) {
            var version = 1
            do {
                storedName = OfflineIndexCodec.replacementFileName(safeName, meta.savedAtMs, version++)
            } while (NSFileManager.defaultManager.fileExistsAtPath("$tDir/$storedName"))
        }
        val target = "$tDir/$storedName"
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        val ok = data.writeToFile(target, atomically = true)
        if (!ok) error("Не удалось записать файл $safeName")
        val updatedMeta = meta.copy(fileName = storedName, sizeBytes = bytes.size.toLong())
        metaById[meta.id] = updatedMeta
        if (!persistIndex()) {
            if (previous == null) metaById.remove(meta.id) else metaById[meta.id] = previous
            NSFileManager.defaultManager.removeItemAtPath(target, error = null)
            error("Не удалось сохранить индекс офлайн-хранилища")
        }
        if (previous != null && previous.fileName != storedName) {
            NSFileManager.defaultManager.removeItemAtPath("$tDir/${previous.fileName}", error = null)
        }
        target
    }

    actual fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean {
        ensureLoaded()
        val existing = metaById[meta.id] ?: return false
        val target = "${tracksPath() ?: return false}/${existing.fileName}"
        if (!NSFileManager.defaultManager.fileExistsAtPath(target)) return false
        metaById[meta.id] = meta.copy(fileName = existing.fileName, sizeBytes = existing.sizeBytes)
        if (persistIndex()) return true
        metaById[meta.id] = existing
        return false
    }

    actual fun saveArtwork(key: String, bytes: ByteArray): Boolean {
        if (key.isBlank() || bytes.isEmpty()) return false
        val dir = artworkPath() ?: return false
        if (!ensureDirectory(dir)) return false
        val path = "$dir/${OfflineIndexCodec.sanitizeTrackId(key)}.img"
        val data = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        return data.writeToFile(path, atomically = true)
    }

    actual fun artworkUri(key: String): String? {
        if (key.isBlank()) return null
        val path = "${artworkPath() ?: return null}/${OfflineIndexCodec.sanitizeTrackId(key)}.img"
        return if (NSFileManager.defaultManager.fileExistsAtPath(path)) {
            NSURL.fileURLWithPath(path).absoluteString
        } else {
            null
        }
    }

    actual fun removeTrack(trackId: String): Boolean {
        ensureLoaded()
        val tDir = tracksPath() ?: return false
        val removed = metaById.remove(trackId) ?: return false
        if (!persistIndex()) {
            metaById[trackId] = removed
            return false
        }
        NSFileManager.defaultManager.removeItemAtPath("$tDir/${removed.fileName}", error = null)
        return true
    }

    actual fun clearAll(): Boolean {
        ensureLoaded()
        val tDir = tracksPath() ?: return false
        val colPath = collectionsPath()
        val fm = NSFileManager.defaultManager
        val artPath = artworkPath()
        val hadAny = metaById.isNotEmpty() ||
            (colPath != null && fm.fileExistsAtPath(colPath)) ||
            (artPath != null && fm.fileExistsAtPath(artPath))
        val previousEntries = metaById.values.toList()
        metaById.clear()
        if (!persistIndex()) {
            previousEntries.forEach { metaById[it.id] = it }
            return false
        }
        previousEntries.forEach { entry ->
            fm.removeItemAtPath("$tDir/${entry.fileName}", error = null)
        }
        if (colPath != null && fm.fileExistsAtPath(colPath)) {
            fm.removeItemAtPath(colPath, error = null)
        }
        if (artPath != null && fm.fileExistsAtPath(artPath)) {
            fm.removeItemAtPath(artPath, error = null)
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
        if (!ensureDirectory(basePath ?: return false)) return false
        return NSString.create(string = raw)
            .writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    actual fun clearCollectionsJson(): Boolean {
        val path = collectionsPath() ?: return false
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return false
        return fm.removeItemAtPath(path, error = null)
    }
}
