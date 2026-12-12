package com.yawave.app.network

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile

actual object OfflineMusicStore {
    private const val INDEX_FILE = "index.json"
    private const val COLLECTIONS_FILE = "offline_collections.json"
    private val lock = Any()
    private val metaById = ConcurrentHashMap<String, OfflineTrackMeta>()

    @Volatile
    private var loaded = false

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
        val idx = indexFile(base)
        if (!Files.isRegularFile(idx)) return
        val raw = runCatching { Files.readString(idx) }.getOrNull() ?: return
        val entries = OfflineIndexCodec.decode(raw)
        val tDir = tracksDir(base)
        for (entry in entries) {
            if (entry.id.isBlank() || entry.fileName.isBlank()) continue
            val file = tDir.resolve(entry.fileName)
            if (Files.isRegularFile(file)) {
                metaById[entry.id] = entry
            }
        }
    }

    private fun persistIndexLocked(base: Path) {
        Files.createDirectories(base)
        val idx = indexFile(base)
        val tmp = base.resolve("$INDEX_FILE.tmp")
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        Files.writeString(tmp, OfflineIndexCodec.encode(sorted))
        Files.move(tmp, idx, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    actual fun loadIndex(): List<OfflineTrackMeta> {
        ensureLoaded()
        return metaById.values.sortedByDescending { it.savedAtMs }
    }

    actual fun localFilePath(trackId: String): String? {
        ensureLoaded()
        val entry = metaById[trackId] ?: return null
        val path = tracksDir().resolve(entry.fileName)
        return if (Files.isRegularFile(path)) {
            path.toAbsolutePath().toString()
        } else {
            synchronized(lock) {
                metaById.remove(trackId)
                runCatching { persistIndexLocked(baseDir()) }
            }
            null
        }
    }

    actual fun isDownloaded(trackId: String): Boolean = localFilePath(trackId) != null

    actual fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> = runCatching {
        ensureLoaded()
        val base = baseDir()
        val tDir = tracksDir(base)
        Files.createDirectories(tDir)
        val safeName = meta.fileName.ifBlank { "${OfflineIndexCodec.sanitizeTrackId(meta.id)}.mp3" }
        val target = tDir.resolve(safeName)
        val tmp = tDir.resolve("$safeName.tmp")
        Files.write(tmp, bytes)
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        val updatedMeta = meta.copy(fileName = safeName, sizeBytes = bytes.size.toLong())
        synchronized(lock) {
            val previous = metaById.put(meta.id, updatedMeta)
            try {
                persistIndexLocked(base)
            } catch (error: Throwable) {
                if (previous == null) metaById.remove(meta.id) else metaById[meta.id] = previous
                runCatching { Files.deleteIfExists(target) }
                throw error
            }
            if (previous != null && previous.fileName != safeName) {
                runCatching { Files.deleteIfExists(tDir.resolve(previous.fileName)) }
            }
        }
        target.toAbsolutePath().toString()
    }

    actual fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean = synchronized(lock) {
        ensureLoaded()
        val existing = metaById[meta.id] ?: return@synchronized false
        if (!Files.isRegularFile(tracksDir().resolve(existing.fileName))) return@synchronized false
        metaById[meta.id] = meta.copy(fileName = existing.fileName, sizeBytes = existing.sizeBytes)
        runCatching { persistIndexLocked(baseDir()); true }.getOrDefault(false)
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

    actual fun removeTrack(trackId: String): Boolean {
        ensureLoaded()
        val base = baseDir()
        val tDir = tracksDir(base)
        return synchronized(lock) {
            val removed = metaById.remove(trackId) ?: return@synchronized false
            runCatching { Files.deleteIfExists(tDir.resolve(removed.fileName)) }
            runCatching { persistIndexLocked(base) }
            true
        }
    }

    actual fun clearAll(): Boolean {
        ensureLoaded()
        val base = baseDir()
        val tDir = tracksDir(base)
        return synchronized(lock) {
            val colFile = collectionsFile(base)
            val colTmp = base.resolve("$COLLECTIONS_FILE.tmp")
            val artwork = artworkDir(base)
            val hadAny = metaById.isNotEmpty() || Files.isRegularFile(colFile) || Files.isDirectory(artwork)
            metaById.values.forEach { entry ->
                runCatching { Files.deleteIfExists(tDir.resolve(entry.fileName)) }
            }
            metaById.clear()
            runCatching { persistIndexLocked(base) }
            runCatching { Files.deleteIfExists(colTmp) }
            runCatching { Files.deleteIfExists(colFile) }
            runCatching { artwork.toFile().deleteRecursively() }
            hadAny
        }
    }

    actual fun totalSizeBytes(): Long {
        ensureLoaded()
        return metaById.values.sumOf { it.sizeBytes.coerceAtLeast(0L) }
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
