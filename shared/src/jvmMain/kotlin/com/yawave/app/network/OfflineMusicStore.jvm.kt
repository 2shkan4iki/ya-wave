package com.yawave.app.network

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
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

    internal fun baseDir(): Path {
        val home = System.getProperty("user.home") ?: "."
        val configBase = System.getenv("XDG_CONFIG_HOME")
            ?.takeIf { it.isNotBlank() }
            ?: Paths.get(home, ".config").toString()
        return Paths.get(configBase, "yawave", "offline")
    }

    internal fun tracksDir(base: Path = baseDir()): Path = base.resolve("tracks")

    private fun artworkDir(base: Path = baseDir()): Path = base.resolve("artwork")

    private fun indexFile(base: Path = baseDir()): Path = base.resolve(INDEX_FILE)

    private fun collectionsFile(base: Path = baseDir()): Path = base.resolve(COLLECTIONS_FILE)

    private fun ensureLoaded(base: Path = baseDir()) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            reloadLocked(base)
            loaded = true
        }
    }

    private fun reloadLocked(base: Path) {
        metaById.clear()
        cachedIndex = null
        val idx = indexFile(base)
        if (!Files.isRegularFile(idx)) return
        val raw = runCatching { Files.readString(idx) }.getOrNull() ?: return
        val entries = OfflineIndexCodec.decode(raw)
        val tDir = tracksDir(base)
        for (entry in entries) {
            if (entry.id.isBlank() || entry.fileName.isBlank()) continue
            val file = tDir.resolve(entry.fileName)
            if (Files.isRegularFile(file)) {
                metaById[OfflineIndexCodec.storageKey(entry.id, entry.accountUid)] = entry
            }
        }
    }

    private fun persistIndexLocked(base: Path) {
        Files.createDirectories(base)
        val idx = indexFile(base)
        val tmp = base.resolve("$INDEX_FILE.tmp")
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        try {
            Files.writeString(tmp, OfflineIndexCodec.encode(sorted))
            Files.move(tmp, idx, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            cachedIndex = sorted
        } catch (error: Throwable) {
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
            persistIndexLocked(baseDir())
        } catch (_: Throwable) {
            metaById.clear()
            metaById.putAll(previous)
            return@synchronized false
        }
        val retainedFiles = migrated.mapTo(mutableSetOf()) { it.fileName }
        previous.values.map { it.fileName }.distinct().filterNot { it in retainedFiles }
            .forEach { deleteWhenUnused(tracksDir().resolve(it)) }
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
        tracksDir().resolve(entry.fileName).toAbsolutePath().toString()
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
            if (pendingDeletion.remove(path)) runCatching { Files.deleteIfExists(Paths.get(path)) }
        }
    }

    private fun deleteWhenUnused(path: Path) {
        val key = path.toAbsolutePath().toString()
        if ((leases[key] ?: 0) > 0) pendingDeletion += key
        else runCatching { Files.deleteIfExists(path) }
    }

    actual fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> =
        storeTrack(meta) { temporary ->
            Files.write(temporary, bytes)
            bytes.size.toLong()
        }

    actual fun importTrack(meta: OfflineTrackMeta, stagedFilePath: String): Result<String> =
        storeTrack(meta) { temporary ->
            val source = Paths.get(stagedFilePath)
            require(Files.isRegularFile(source) && Files.size(source) > 0L) { "Staging file is missing or empty" }
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING)
            Files.size(temporary)
        }

    private fun storeTrack(meta: OfflineTrackMeta, write: (Path) -> Long): Result<String> = runCatching {
        val base = baseDir()
        val tDir = tracksDir(base)
        Files.createDirectories(tDir)
        val temporary = tDir.resolve(".staging-${UUID.randomUUID()}.tmp")
        try {
            val sizeBytes = write(temporary)
            synchronized(lock) {
                ensureLoaded(base)
                val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
                val previous = metaById[key]
                val requestedName = OfflineIndexCodec.fileName(meta)
                var safeName = requestedName
                var version = 1
                while (Files.exists(tDir.resolve(safeName))) {
                    safeName = OfflineIndexCodec.replacementFileName(requestedName, meta.savedAtMs, version++)
                }
                val target = tDir.resolve(safeName)
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE)
                metaById[key] = meta.preservingOwners(previous).copy(fileName = safeName, sizeBytes = sizeBytes)
                try {
                    persistIndexLocked(base)
                } catch (error: Throwable) {
                    if (previous == null) metaById.remove(key) else metaById[key] = previous
                    cachedIndex = null
                    Files.deleteIfExists(target)
                    throw error
                }
                if (previous != null && previous.fileName != safeName) {
                    deleteWhenUnused(tDir.resolve(previous.fileName))
                }
                target.toAbsolutePath().toString()
            }
        } finally {
            runCatching { Files.deleteIfExists(temporary) }
        }
    }

    actual fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean = synchronized(lock) {
        updateTrackMetadataLocked(meta)
    }

    private fun updateTrackMetadataLocked(meta: OfflineTrackMeta, owners: Set<OfflineTrackOwner>? = null): Boolean {
        ensureLoaded()
        val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
        val existing = metaById[key] ?: return false
        if (!Files.isRegularFile(tracksDir().resolve(existing.fileName))) return false
        metaById[key] = meta.withOwners(owners ?: existing.owners).copy(fileName = existing.fileName, sizeBytes = existing.sizeBytes)
        return runCatching { persistIndexLocked(baseDir()); true }.getOrElse {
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
                persistIndexLocked(baseDir())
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
            val dir = artworkDir()
            Files.createDirectories(dir)
            val target = dir.resolve(OfflineIndexCodec.sanitizeTrackId(key) + ".img")
            val temp = dir.resolve(target.fileName.toString() + ".part")
            Files.write(temp, bytes)
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong()
        }.getOrDefault(false)
    }

    actual fun artworkUri(key: String): String? {
        if (key.isBlank()) return null
        val path = artworkDir().resolve(OfflineIndexCodec.sanitizeTrackId(key) + ".img")
        return path.takeIf { Files.isRegularFile(it) && Files.isReadable(it) }
            ?.toAbsolutePath()
            ?.toUri()
            ?.toString()
    }

    actual fun removeTrack(trackId: String): Boolean = synchronized(lock) {
        val existing = findUnscoped(trackId) ?: return@synchronized false
        removeTrack(trackId, existing.accountUid)
    }

    actual fun removeTrack(trackId: String, accountUid: String): Boolean {
        ensureLoaded()
        val base = baseDir()
        val tDir = tracksDir(base)
        return synchronized(lock) {
            val key = OfflineIndexCodec.storageKey(trackId, accountUid)
            val removed = metaById.remove(key) ?: return@synchronized false
            try {
                persistIndexLocked(base)
            } catch (_: Throwable) {
                metaById[key] = removed
                return@synchronized false
            }
            deleteWhenUnused(tDir.resolve(removed.fileName))
            true
        }
    }

    actual fun clearAll(): Boolean {
        ensureLoaded()
        val base = baseDir()
        val tDir = tracksDir(base)
        val hadAny = synchronized(lock) {
            val colFile = collectionsFile(base)
            val colTmp = base.resolve("$COLLECTIONS_FILE.tmp")
            val artwork = artworkDir(base)
            val hadAny = metaById.isNotEmpty() || Files.isRegularFile(colFile) || Files.isDirectory(artwork)
            val previousEntries = metaById.values.toList()
            metaById.clear()
            try {
                persistIndexLocked(base)
            } catch (_: Throwable) {
                previousEntries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
                return@synchronized null
            }
            previousEntries.forEach { entry -> deleteWhenUnused(tDir.resolve(entry.fileName)) }
            runCatching { Files.deleteIfExists(colTmp) }
            runCatching { Files.deleteIfExists(colFile) }
            runCatching { artwork.toFile().deleteRecursively() }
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
            persistIndexLocked(baseDir())
        } catch (_: Throwable) {
            entries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, accountUid)] = it }
            return@synchronized false
        }
        entries.forEach { deleteWhenUnused(tracksDir().resolve(it.fileName)) }
        true
    }

    actual fun readCollectionsJson(): String? = synchronized(lock) {
        val file = collectionsFile()
        if (!Files.isRegularFile(file)) return@synchronized null
        runCatching { Files.readString(file) }.getOrNull()
    }

    actual fun writeCollectionsJson(raw: String): Boolean = synchronized(lock) {
        runCatching {
            val base = baseDir()
            Files.createDirectories(base)
            val file = collectionsFile(base)
            val tmp = base.resolve("$COLLECTIONS_FILE.tmp")
            Files.writeString(tmp, raw)
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        }.getOrDefault(false)
    }

    actual fun clearCollectionsJson(): Boolean = synchronized(lock) {
        val base = baseDir()
        runCatching { Files.deleteIfExists(base.resolve("$COLLECTIONS_FILE.tmp")) }
        runCatching { Files.deleteIfExists(collectionsFile(base)) }.getOrDefault(false)
    }
}
