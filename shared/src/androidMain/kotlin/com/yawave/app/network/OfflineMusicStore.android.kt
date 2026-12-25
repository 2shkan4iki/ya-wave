package com.yawave.app.network

import android.net.Uri
import android.util.AtomicFile
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val offlineIoDispatcher: CoroutineDispatcher = Dispatchers.IO

actual object OfflineMusicStore {
    private const val INDEX_FILE = "index.json"
    private const val COLLECTIONS_FILE = "offline_collections.json"
    private val lock = Any()
    private val metaById = ConcurrentHashMap<String, OfflineTrackMeta>()
    private val leases = mutableMapOf<String, Int>()
    private val pendingDeletion = mutableSetOf<String>()

    @Volatile
    private var loaded = false

    @Volatile
    private var cachedIndex: List<OfflineTrackMeta>? = null

    private fun baseDir(): File = File(PlatformAssetStorage.resolveConfigDir(), "offline").apply { mkdirs() }

    private fun tracksDir(): File = File(baseDir(), "tracks").apply { mkdirs() }

    private fun artworkDir(): File = File(baseDir(), "artwork")

    private fun indexFile(): File = File(baseDir(), INDEX_FILE)

    private fun collectionsFile(): File = File(baseDir(), COLLECTIONS_FILE)

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            metaById.clear()
            cachedIndex = null
            val idx = indexFile()
            val raw = runCatching {
                AtomicFile(idx).openRead().bufferedReader().use { it.readText() }
            }.getOrNull()
            if (raw != null) {
                val tDir = tracksDir()
                for (entry in OfflineIndexCodec.decode(raw)) {
                    if (entry.id.isBlank() || entry.fileName.isBlank()) continue
                    if (File(tDir, entry.fileName).isFile) {
                        metaById[OfflineIndexCodec.storageKey(entry.id, entry.accountUid)] = entry
                    }
                }
            }
            loaded = true
        }
    }

    private fun persistIndexLocked() {
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        val file = AtomicFile(indexFile())
        val output = file.startWrite()
        try {
            output.write(OfflineIndexCodec.encode(sorted).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
            cachedIndex = sorted
        } catch (error: Throwable) {
            file.failWrite(output)
            cachedIndex = null
            throw error
        }
    }

    actual fun loadIndex(): List<OfflineTrackMeta> = synchronized(lock) {
        ensureLoaded()
        cachedIndex ?: metaById.values.sortedByDescending { it.savedAtMs }.also { cachedIndex = it }
    }

    actual fun loadIndex(accountUid: String): List<OfflineTrackMeta> = loadIndex().filter {
        it.accountUid == accountUid && (accountUid.isNotBlank() || it.hasManualOwnership)
    }

    actual fun bindLegacy(accountUid: String): Boolean = synchronized(lock) {
        if (accountUid.isBlank()) return@synchronized false
        ensureLoaded()
        val previous = metaById.toMap()
        val migrated = OfflineIndexCodec.bindLegacy(previous.values.toList(), accountUid)
        metaById.clear()
        migrated.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
        try {
            persistIndexLocked()
        } catch (_: Throwable) {
            metaById.clear()
            metaById.putAll(previous)
            return@synchronized false
        }
        val retainedFiles = migrated.mapTo(mutableSetOf()) { it.fileName }
        previous.values.map { it.fileName }.distinct().filterNot { it in retainedFiles }
            .forEach { deleteWhenUnused(File(tracksDir(), it)) }
        true
    }

    private fun findUnscoped(trackId: String): OfflineTrackMeta? {
        ensureLoaded()
        return metaById[OfflineIndexCodec.storageKey(trackId, "")]
            ?: metaById.values.singleOrNull { it.id == trackId }
    }

    actual fun localFilePath(trackId: String): String? = synchronized(lock) {
        val entry = findUnscoped(trackId) ?: return@synchronized null
        localFilePath(trackId, entry.accountUid)
    }

    actual fun localFilePath(trackId: String, accountUid: String): String? = synchronized(lock) {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@synchronized null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@synchronized null
        File(tracksDir(), entry.fileName).absolutePath
    }

    actual fun trackMeta(trackId: String, accountUid: String): OfflineTrackMeta? = synchronized(lock) {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@synchronized null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@synchronized null
        entry
    }

    actual fun isDownloaded(trackId: String): Boolean = synchronized(lock) {
        val entry = findUnscoped(trackId) ?: return@synchronized false
        entry.accountUid.isNotBlank() || entry.hasManualOwnership
    }
    actual fun isDownloaded(trackId: String, accountUid: String): Boolean = trackMeta(trackId, accountUid) != null

    actual fun acquireTrack(trackId: String): String? = synchronized(lock) {
        val path = localFilePath(trackId) ?: return@synchronized null
        leases[path] = (leases[path] ?: 0) + 1
        path
    }

    actual fun acquireTrack(trackId: String, accountUid: String): String? = synchronized(lock) {
        val path = localFilePath(trackId, accountUid) ?: return@synchronized null
        leases[path] = (leases[path] ?: 0) + 1
        path
    }

    actual fun releaseTrack(path: String): Unit = synchronized(lock) {
        val remaining = (leases[path] ?: return@synchronized) - 1
        if (remaining > 0) leases[path] = remaining else {
            leases.remove(path)
            if (pendingDeletion.remove(path)) runCatching { File(path).delete() }
        }
    }

    private fun deleteWhenUnused(file: File) {
        val key = file.absolutePath
        if ((leases[key] ?: 0) > 0) pendingDeletion += key
        else runCatching { file.delete() }
    }

    actual fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> =
        storeTrack(meta) { temporary ->
            temporary.writeBytes(bytes)
            bytes.size.toLong()
        }

    actual fun importTrack(meta: OfflineTrackMeta, stagedFilePath: String): Result<String> =
        storeTrack(meta) { temporary ->
            val source = File(stagedFilePath)
            require(source.isFile && source.length() > 0L) { "Staging file is missing or empty" }
            source.inputStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
            temporary.length()
        }

    private fun storeTrack(meta: OfflineTrackMeta, write: (File) -> Long): Result<String> = runCatching {
        val tDir = tracksDir()
        val temporary = File(tDir, ".staging-${UUID.randomUUID()}.tmp")
        try {
            val sizeBytes = write(temporary)
            synchronized(lock) {
                ensureLoaded()
                val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
                val previous = metaById[key]
                val requestedName = OfflineIndexCodec.fileName(meta)
                var safeName = requestedName
                var version = 1
                while (File(tDir, safeName).exists()) {
                    safeName = OfflineIndexCodec.replacementFileName(requestedName, meta.savedAtMs, version++)
                }
                val target = File(tDir, safeName)
                check(temporary.renameTo(target)) { "Unable to publish offline audio" }
                metaById[key] = meta.preservingOwners(previous).copy(fileName = safeName, sizeBytes = sizeBytes)
                try {
                    persistIndexLocked()
                } catch (error: Throwable) {
                    if (previous == null) metaById.remove(key) else metaById[key] = previous
                    cachedIndex = null
                    target.delete()
                    throw error
                }
                if (previous != null && previous.fileName != safeName) {
                    deleteWhenUnused(File(tDir, previous.fileName))
                }
                target.absolutePath
            }
        } finally {
            temporary.delete()
        }
    }

    actual fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean = synchronized(lock) {
        updateTrackMetadataLocked(meta)
    }

    private fun updateTrackMetadataLocked(meta: OfflineTrackMeta, owners: Set<OfflineTrackOwner>? = null): Boolean {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
        val existing = metaById[key] ?: return false
        if (!File(tracksDir(), existing.fileName).isFile) return false
        metaById[key] = meta.withOwners(owners ?: existing.owners).copy(fileName = existing.fileName, sizeBytes = existing.sizeBytes)
        return runCatching { persistIndexLocked(); true }.getOrElse {
            metaById[key] = existing
            false
        }
    }

    actual fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean = synchronized(lock) {
        val existing = findUnscoped(trackId) ?: return@synchronized false
        addOwner(trackId, owner, existing.accountUid)
    }

    actual fun addOwner(trackId: String, owner: OfflineTrackOwner, accountUid: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@synchronized false
        if (owner in existing.owners) return@synchronized true
        updateTrackMetadataLocked(existing, existing.owners + owner)
    }

    actual fun addOwnerBatch(trackIds: Set<String>, owner: OfflineTrackOwner, accountUid: String): Boolean {
        if (trackIds.isEmpty()) return true
        return synchronized(lock) {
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
            if (!changed) return@synchronized true
            try {
                persistIndexLocked()
                true
            } catch (_: Throwable) {
                previousEntries.forEach { (key, previous) -> metaById[key] = previous }
                false
            }
        }
    }

    actual fun removeOwner(trackId: String, owner: OfflineTrackOwner): Boolean = synchronized(lock) {
        val existing = findUnscoped(trackId) ?: return@synchronized false
        removeOwner(trackId, owner, existing.accountUid)
    }

    actual fun removeOwner(trackId: String, owner: OfflineTrackOwner, accountUid: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@synchronized false
        val owners = existing.owners - owner
        if (owners.isEmpty()) removeTrack(trackId, accountUid) else updateTrackMetadataLocked(existing, owners)
    }

    actual fun removeAutomaticOwners(trackId: String, accountUid: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@synchronized false
        val owners = existing.owners.filterTo(mutableSetOf()) { it == OfflineTrackOwner.Manual }
        if (owners.isEmpty()) removeTrack(trackId, accountUid) else updateTrackMetadataLocked(existing, owners)
    }

    actual fun saveArtwork(key: String, bytes: ByteArray): Boolean {
        if (key.isBlank() || bytes.isEmpty()) return false
        return runCatching {
            val safeName = "${OfflineIndexCodec.sanitizeTrackId(key)}.img"
            val dir = artworkDir().apply { mkdirs() }
            val target = File(dir, safeName)
            val tmp = File(target.parentFile, "${target.name}.part")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
            target.isFile && target.length() == bytes.size.toLong()
        }.getOrDefault(false)
    }

    actual fun artworkUri(key: String): String? {
        if (key.isBlank()) return null
        val file = File(artworkDir(), "${OfflineIndexCodec.sanitizeTrackId(key)}.img")
        return if (file.isFile && file.canRead()) Uri.fromFile(file).toString() else null
    }

    actual fun removeTrack(trackId: String): Boolean = synchronized(lock) {
        val existing = findUnscoped(trackId) ?: return@synchronized false
        removeTrack(trackId, existing.accountUid)
    }

    actual fun removeTrack(trackId: String, accountUid: String): Boolean {
        ensureLoaded()
        val tDir = tracksDir()
        return synchronized(lock) {
            val key = OfflineIndexCodec.storageKey(trackId, accountUid)
            val removed = metaById.remove(key) ?: return@synchronized false
            try {
                persistIndexLocked()
            } catch (_: Throwable) {
                metaById[key] = removed
                return@synchronized false
            }
            deleteWhenUnused(File(tDir, removed.fileName))
            true
        }
    }

    actual fun clearAll(): Boolean {
        ensureLoaded()
        val tDir = tracksDir()
        val hadAny = synchronized(lock) {
            val colFile = collectionsFile()
            val colTmp = File(baseDir(), "$COLLECTIONS_FILE.tmp")
            val hadAny = metaById.isNotEmpty() || colFile.isFile
            val previousEntries = metaById.values.toList()
            metaById.clear()
            try {
                persistIndexLocked()
            } catch (_: Throwable) {
                previousEntries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
                return@synchronized null
            }
            previousEntries.forEach { entry -> deleteWhenUnused(File(tDir, entry.fileName)) }
            runCatching { colTmp.delete() }
            runCatching { colFile.delete() }
            runCatching { artworkDir().deleteRecursively() }
            hadAny
        } ?: return false
        OfflineCollectionsStore.invalidateCache()
        return hadAny
    }

    actual fun totalSizeBytes(): Long = loadIndex().sumOf { it.sizeBytes.coerceAtLeast(0L) }

    actual fun totalSizeBytes(accountUid: String): Long = loadIndex(accountUid).sumOf { it.sizeBytes.coerceAtLeast(0L) }

    actual fun clearAccount(accountUid: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val entries = metaById.values.filter { it.accountUid == accountUid }
        if (entries.isEmpty()) return@synchronized false
        entries.forEach { metaById.remove(OfflineIndexCodec.storageKey(it.id, accountUid)) }
        try {
            persistIndexLocked()
        } catch (_: Throwable) {
            entries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, accountUid)] = it }
            return@synchronized false
        }
        entries.forEach { deleteWhenUnused(File(tracksDir(), it.fileName)) }
        true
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
