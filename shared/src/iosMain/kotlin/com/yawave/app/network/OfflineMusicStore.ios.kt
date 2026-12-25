@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.network

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

internal actual val offlineIoDispatcher: CoroutineDispatcher = Dispatchers.IO

actual object OfflineMusicStore {
    private const val INDEX_FILE = "index.json"
    private const val COLLECTIONS_FILE = "offline_collections.json"
    private val metaById = LinkedHashMap<String, OfflineTrackMeta>()
    private val leases = mutableMapOf<String, Int>()
    private val pendingDeletion = mutableSetOf<String>()
    private val lock = NSRecursiveLock()
    private var loaded = false
    private var cachedIndex: List<OfflineTrackMeta>? = null

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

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
        cachedIndex = null
        val idx = indexPath() ?: return
        val tDir = tracksPath() ?: return
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(idx)) return
        val raw = NSString.stringWithContentsOfFile(idx, encoding = NSUTF8StringEncoding, error = null) ?: return
        for (entry in OfflineIndexCodec.decode(raw)) {
            if (entry.id.isBlank() || entry.fileName.isBlank()) continue
            if (fm.fileExistsAtPath("$tDir/${entry.fileName}")) {
                metaById[OfflineIndexCodec.storageKey(entry.id, entry.accountUid)] = entry
            }
        }
    }

    private fun persistIndex(): Boolean {
        val idx = indexPath() ?: return false
        if (!ensureDirectory(basePath ?: return false)) return false
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        val encoded = OfflineIndexCodec.encode(sorted)
        val ok = NSString.create(string = encoded)
            .writeToFile(idx, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        cachedIndex = if (ok) sorted else null
        return ok
    }

    actual fun loadIndex(): List<OfflineTrackMeta> = locked {
        ensureLoaded()
        cachedIndex ?: metaById.values.sortedByDescending { it.savedAtMs }.also { cachedIndex = it }
    }

    actual fun loadIndex(accountUid: String): List<OfflineTrackMeta> = loadIndex().filter {
        it.accountUid == accountUid && (accountUid.isNotBlank() || it.hasManualOwnership)
    }

    actual fun bindLegacy(accountUid: String): Boolean = locked {
        if (accountUid.isBlank()) return@locked false
        ensureLoaded()
        val previous = metaById.toMap()
        val migrated = OfflineIndexCodec.bindLegacy(previous.values.toList(), accountUid)
        metaById.clear()
        migrated.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
        if (!persistIndex()) {
            metaById.clear()
            metaById.putAll(previous)
            return@locked false
        }
        val retainedFiles = migrated.mapTo(mutableSetOf()) { it.fileName }
        tracksPath()?.let { directory ->
            previous.values.map { it.fileName }.distinct().filterNot { it in retainedFiles }
                .forEach { deleteWhenUnused("$directory/$it") }
        }
        true
    }

    private fun findUnscoped(trackId: String): OfflineTrackMeta? {
        ensureLoaded()
        return metaById[OfflineIndexCodec.storageKey(trackId, "")]
            ?: metaById.values.singleOrNull { it.id == trackId }
    }

    actual fun localFilePath(trackId: String): String? = locked {
        val entry = findUnscoped(trackId) ?: return@locked null
        localFilePath(trackId, entry.accountUid)
    }

    actual fun localFilePath(trackId: String, accountUid: String): String? = locked {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@locked null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@locked null
        val tDir = tracksPath() ?: return@locked null
        "$tDir/${entry.fileName}"
    }

    actual fun trackMeta(trackId: String, accountUid: String): OfflineTrackMeta? = locked {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@locked null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@locked null
        entry
    }

    actual fun isDownloaded(trackId: String): Boolean = locked {
        val entry = findUnscoped(trackId) ?: return@locked false
        entry.accountUid.isNotBlank() || entry.hasManualOwnership
    }
    actual fun isDownloaded(trackId: String, accountUid: String): Boolean = trackMeta(trackId, accountUid) != null

    actual fun acquireTrack(trackId: String): String? = locked {
        val path = localFilePath(trackId) ?: return@locked null
        leases[path] = (leases[path] ?: 0) + 1
        path
    }

    actual fun acquireTrack(trackId: String, accountUid: String): String? = locked {
        val path = localFilePath(trackId, accountUid) ?: return@locked null
        leases[path] = (leases[path] ?: 0) + 1
        path
    }

    actual fun releaseTrack(path: String): Unit = locked {
        val remaining = (leases[path] ?: return@locked) - 1
        if (remaining > 0) leases[path] = remaining else {
            leases.remove(path)
            if (pendingDeletion.remove(path)) NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    private fun deleteWhenUnused(path: String) {
        if ((leases[path] ?: 0) > 0) pendingDeletion += path
        else NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }

    actual fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> = storeTrack(meta) { path ->
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        check(data.writeToFile(path, atomically = false)) { "Unable to write offline audio" }
        bytes.size.toLong()
    }

    actual fun importTrack(meta: OfflineTrackMeta, stagedFilePath: String): Result<String> = storeTrack(meta) { path ->
        val fm = NSFileManager.defaultManager
        val attributes = fm.attributesOfItemAtPath(stagedFilePath, error = null)
        val sizeBytes = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
        require(sizeBytes > 0L) { "Staging file is missing or empty" }
        check(fm.copyItemAtPath(stagedFilePath, toPath = path, error = null)) { "Unable to copy staging file" }
        sizeBytes
    }

    private fun storeTrack(meta: OfflineTrackMeta, write: (String) -> Long): Result<String> = runCatching {
        val tDir = tracksPath() ?: error("Не удалось открыть директорию офлайн-хранилища")
        check(ensureDirectory(tDir)) { "Не удалось создать директорию офлайн-хранилища" }
        val requestedName = OfflineIndexCodec.fileName(meta)
        val fm = NSFileManager.defaultManager
        val temporary = "$tDir/.stage-${OfflineIndexCodec.sanitizeTrackId(meta.id)}-${meta.savedAtMs}-${NSUUID().UUIDString}.tmp"
        try {
            fm.removeItemAtPath(temporary, error = null)
            val sizeBytes = write(temporary)
            locked {
                ensureLoaded()
                val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
                val previous = metaById[key]
                var storedName = requestedName
                var version = 1
                while (fm.fileExistsAtPath("$tDir/$storedName")) {
                    storedName = OfflineIndexCodec.replacementFileName(requestedName, meta.savedAtMs, version++)
                }
                val target = "$tDir/$storedName"
                check(fm.moveItemAtPath(temporary, toPath = target, error = null)) { "Unable to publish offline audio" }
                metaById[key] = meta.preservingOwners(previous).copy(fileName = storedName, sizeBytes = sizeBytes)
                if (!persistIndex()) {
                    if (previous == null) metaById.remove(key) else metaById[key] = previous
                    fm.removeItemAtPath(target, error = null)
                    error("Не удалось сохранить индекс офлайн-хранилища")
                }
                if (previous != null && previous.fileName != storedName) {
                    deleteWhenUnused("$tDir/${previous.fileName}")
                }
                target
            }
        } finally {
            fm.removeItemAtPath(temporary, error = null)
        }
    }

    actual fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean = locked {
        updateTrackMetadataLocked(meta)
    }

    private fun updateTrackMetadataLocked(meta: OfflineTrackMeta, owners: Set<OfflineTrackOwner>? = null): Boolean {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
        val existing = metaById[key] ?: return false
        val target = "${tracksPath() ?: return false}/${existing.fileName}"
        if (!NSFileManager.defaultManager.fileExistsAtPath(target)) return false
        metaById[key] = meta.withOwners(owners ?: existing.owners).copy(fileName = existing.fileName, sizeBytes = existing.sizeBytes)
        if (persistIndex()) return true
        metaById[key] = existing
        return false
    }

    actual fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean = locked {
        val existing = findUnscoped(trackId) ?: return@locked false
        addOwner(trackId, owner, existing.accountUid)
    }

    actual fun addOwner(trackId: String, owner: OfflineTrackOwner, accountUid: String): Boolean = locked {
        ensureLoaded()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@locked false
        if (owner in existing.owners) return@locked true
        updateTrackMetadataLocked(existing, existing.owners + owner)
    }

    actual fun addOwnerBatch(trackIds: Set<String>, owner: OfflineTrackOwner, accountUid: String): Boolean {
        if (trackIds.isEmpty()) return true
        return locked {
            ensureLoaded()
            var changed = false
            val previousEntries = LinkedHashMap<String, OfflineTrackMeta>()
            for (trackId in trackIds) {
                if (trackId.isBlank()) continue
                val key = OfflineIndexCodec.storageKey(trackId, accountUid)
                val existing = metaById[key] ?: continue
                if (owner in existing.owners) continue
                previousEntries[key] = existing
                metaById[key] = existing.withOwners(existing.owners + owner)
                changed = true
            }
            if (!changed) return@locked true
            if (!persistIndex()) {
                previousEntries.forEach { (key, previous) -> metaById[key] = previous }
                return@locked false
            }
            true
        }
    }

    actual fun removeOwner(trackId: String, owner: OfflineTrackOwner): Boolean = locked {
        val existing = findUnscoped(trackId) ?: return@locked false
        removeOwner(trackId, owner, existing.accountUid)
    }

    actual fun removeOwner(trackId: String, owner: OfflineTrackOwner, accountUid: String): Boolean = locked {
        ensureLoaded()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@locked false
        val owners = existing.owners - owner
        if (owners.isEmpty()) removeTrack(trackId, accountUid) else updateTrackMetadataLocked(existing, owners)
    }

    actual fun removeAutomaticOwners(trackId: String, accountUid: String): Boolean = locked {
        ensureLoaded()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@locked false
        val owners = existing.owners.filterTo(mutableSetOf()) { it == OfflineTrackOwner.Manual }
        if (owners.isEmpty()) removeTrack(trackId, accountUid) else updateTrackMetadataLocked(existing, owners)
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

    actual fun removeTrack(trackId: String): Boolean = locked {
        val existing = findUnscoped(trackId) ?: return@locked false
        removeTrack(trackId, existing.accountUid)
    }

    actual fun removeTrack(trackId: String, accountUid: String): Boolean = locked {
        ensureLoaded()
        val tDir = tracksPath() ?: return@locked false
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val removed = metaById.remove(key) ?: return@locked false
        if (!persistIndex()) {
            metaById[key] = removed
            return@locked false
        }
        deleteWhenUnused("$tDir/${removed.fileName}")
        true
    }

    actual fun clearAll(): Boolean {
        val hadAny = locked {
            ensureLoaded()
            val tDir = tracksPath() ?: return@locked null
            val colPath = collectionsPath()
            val fm = NSFileManager.defaultManager
            val artPath = artworkPath()
            val hadAny = metaById.isNotEmpty() ||
                (colPath != null && fm.fileExistsAtPath(colPath)) ||
                (artPath != null && fm.fileExistsAtPath(artPath))
            val previousEntries = metaById.values.toList()
            metaById.clear()
            if (!persistIndex()) {
                previousEntries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
                return@locked null
            }
            previousEntries.forEach { entry ->
                deleteWhenUnused("$tDir/${entry.fileName}")
            }
            if (colPath != null && fm.fileExistsAtPath(colPath)) {
                fm.removeItemAtPath(colPath, error = null)
            }
            if (artPath != null && fm.fileExistsAtPath(artPath)) {
                fm.removeItemAtPath(artPath, error = null)
            }
            hadAny
        } ?: return false
        OfflineCollectionsStore.invalidateCache()
        return hadAny
    }

    actual fun totalSizeBytes(): Long = locked {
        ensureLoaded()
        metaById.values.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }

    actual fun totalSizeBytes(accountUid: String): Long = loadIndex(accountUid).sumOf { it.sizeBytes.coerceAtLeast(0L) }

    actual fun clearAccount(accountUid: String): Boolean = locked {
        ensureLoaded()
        val entries = metaById.values.filter { it.accountUid == accountUid }
        if (entries.isEmpty()) return@locked false
        entries.forEach { metaById.remove(OfflineIndexCodec.storageKey(it.id, accountUid)) }
        if (!persistIndex()) {
            entries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, accountUid)] = it }
            return@locked false
        }
        tracksPath()?.let { directory -> entries.forEach { deleteWhenUnused("$directory/${it.fileName}") } }
        true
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
