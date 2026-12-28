package com.yawave.app.network

import com.yawave.app.desktopConfigDir
import java.awt.FileDialog
import java.awt.Frame
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.Volatile

actual object LocalAudioReplacements {
    private val ALLOWED_AUDIO_EXTS = setOf("flac", "mp3", "m4a", "aac", "ogg", "wav")
    private const val LOCAL_JSON = "local.json"
    private const val MAX_TRACK_BYTES = 512L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 8L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 5_000
    private const val MAX_ZIP_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L

    private val localTracks = ConcurrentHashMap<String, Path>()

    @Volatile
    private var scanned = false

    internal fun baseDir(): Path = desktopConfigDir().resolve("fckcensor")

    internal fun tracksDir(base: Path = baseDir()): Path = base.resolve("tracks")

    private fun ensureScanned(base: Path = baseDir()) {
        if (scanned) return
        rescan(base)
    }

    internal fun rescan(base: Path = baseDir()) {
        val map = HashMap<String, Path>()
        val dir = tracksDir(base)
        if (Files.isDirectory(dir)) {
            runCatching {
                Files.list(dir).use { stream ->
                    stream.forEach { path ->
                        if (Files.isRegularFile(path)) {
                            val name = path.fileName.toString()
                            val dot = name.lastIndexOf('.')
                            if (dot > 0) {
                                val id = name.substring(0, dot)
                                val ext = name.substring(dot + 1).lowercase()
                                if (id.isNotBlank() && ext in ALLOWED_AUDIO_EXTS) {
                                    map[id] = path
                                }
                            }
                        }
                    }
                }
            }
        }
        localTracks.clear()
        localTracks.putAll(map)
        scanned = true
    }

    actual fun localAudioPath(trackId: String): String? {
        ensureScanned()
        val key = when {
            localTracks.containsKey(trackId) -> trackId
            else -> sanitizeTrackId(trackId).takeIf { it.isNotEmpty() && localTracks.containsKey(it) } ?: return null
        }
        val p = localTracks[key] ?: return null
        return if (Files.isRegularFile(p)) p.toAbsolutePath().toString() else {
            localTracks.remove(key)
            null
        }
    }

    actual fun readLocalAudioBytes(path: String): ByteArray? {
        if (path.isBlank()) return null
        return runCatching { Files.readAllBytes(Path.of(path)) }.getOrNull()
    }

    actual suspend fun streamLocalAudio(
        path: String,
        chunkSize: Int,
        onChunk: suspend (ByteArray, Int) -> Boolean,
    ): Long? {
        if (path.isBlank()) return null
        val effectiveChunkSize = chunkSize.coerceAtLeast(1)
        val input = runCatching {
            val filePath = Path.of(path)
            if (Files.isRegularFile(filePath)) Files.newInputStream(filePath) else null
        }.getOrNull() ?: return null
        return input.use { stream ->
            val buffer = ByteArray(effectiveChunkSize)
            var total = 0L
            while (true) {
                val n = try {
                    stream.read(buffer)
                } catch (_: Throwable) {
                    return null
                }
                if (n < 0) break
                if (n == 0) continue
                if (!onChunk(buffer, n)) return null
                total += n.toLong()
            }
            total
        }
    }

    actual fun hasLocalAudio(trackId: String): Boolean = localAudioPath(trackId) != null

    actual fun hasAnyLocalReplacements(): Boolean = hasAnyLocalReplacementsIn(baseDir())

    internal fun hasAnyLocalReplacementsIn(base: Path): Boolean {
        val dir = tracksDir(base)
        val hasTrack = Files.isDirectory(dir) && runCatching {
            Files.list(dir).use { stream ->
                stream.anyMatch { p ->
                    if (!Files.isRegularFile(p)) return@anyMatch false
                    val name = p.fileName.toString()
                    val dot = name.lastIndexOf('.')
                    dot > 0 && name.substring(dot + 1).lowercase() in ALLOWED_AUDIO_EXTS
                }
            }
        }.getOrDefault(false)
        if (hasTrack) return true
        val jsonPath = base.resolve(LOCAL_JSON)
        return Files.isRegularFile(jsonPath) && runCatching { Files.size(jsonPath) > 2L }.getOrDefault(false)
    }

    actual fun replaceTrackAudio(trackId: String, sourcePath: String): Result<String> =
        replaceTrackAudioIn(baseDir(), trackId, Paths.get(sourcePath))

    internal fun replaceTrackAudioIn(base: Path, trackId: String, src: Path): Result<String> = runCatching {
        val cleanId = sanitizeTrackId(trackId)
        require(cleanId.isNotEmpty()) { "Некорректный ID трека" }
        require(Files.isRegularFile(src)) { "Файл не найден" }
        val fileName = src.fileName.toString()
        val dot = fileName.lastIndexOf('.')
        val ext = if (dot > 0) fileName.substring(dot + 1).lowercase() else ""
        require(ext in ALLOWED_AUDIO_EXTS) { "Неподдерживаемый формат аудио (поддерживаются FLAC, MP3, M4A, AAC, OGG, WAV)" }

        val dir = tracksDir(base)
        Files.createDirectories(dir)
        removeTrackFilesIn(dir, cleanId)
        val dst = dir.resolve("$cleanId.$ext")
        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING)
        if (base == baseDir()) {
            localTracks[cleanId] = dst
            scanned = true
        }
        dst.toAbsolutePath().toString()
    }

    actual fun removeLocalAudio(trackId: String): Result<Boolean> =
        removeLocalAudioIn(baseDir(), trackId)

    internal fun removeLocalAudioIn(base: Path, trackId: String): Result<Boolean> = runCatching {
        val cleanId = sanitizeTrackId(trackId)
        val removed = removeTrackFilesIn(tracksDir(base), cleanId)
        if (base == baseDir()) {
            localTracks.remove(cleanId)
        }
        removed
    }

    private fun removeTrackFilesIn(dir: Path, trackId: String): Boolean {
        if (!Files.isDirectory(dir)) return false
        var any = false
        for (ext in ALLOWED_AUDIO_EXTS) {
            val f = dir.resolve("$trackId.$ext")
            if (Files.deleteIfExists(f)) any = true
        }
        return any
    }

    actual fun exportLocalZip(dstPath: String): Result<LocalZipStats> =
        exportLocalZipFrom(baseDir(), Paths.get(dstPath))

    internal fun exportLocalZipFrom(base: Path, dst: Path): Result<LocalZipStats> = runCatching {
        val audioFiles = collectAudioFiles(base)
        val jsonPath = base.resolve(LOCAL_JSON)
        val hasJson = Files.isRegularFile(jsonPath) && Files.size(jsonPath) > 2L
        if (audioFiles.isEmpty() && !hasJson) {
            throw IllegalStateException("Нет локальных замен для экспорта")
        }

        dst.parent?.let { Files.createDirectories(it) }
        val tmp = dst.resolveSibling("${dst.fileName}.tmp")
        try {
            ZipOutputStream(BufferedOutputStream(Files.newOutputStream(tmp))).use { zos ->
                if (hasJson) {
                    zos.putNextEntry(ZipEntry(LOCAL_JSON))
                    Files.copy(jsonPath, zos)
                    zos.closeEntry()
                }
                for ((name, filePath) in audioFiles) {
                    val entry = ZipEntry("tracks/$name")
                    zos.putNextEntry(entry)
                    Files.copy(filePath, zos)
                    zos.closeEntry()
                }
            }
            Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
        LocalZipStats(tracks = audioFiles.size, hasMetadata = hasJson)
    }

    actual fun importLocalZip(srcPath: String): Result<LocalZipStats> =
        importLocalZipInto(baseDir(), Paths.get(srcPath))

    internal fun importLocalZipInto(base: Path, src: Path): Result<LocalZipStats> = runCatching {
        require(Files.isRegularFile(src)) { "Архив не найден" }

        val dir = tracksDir(base)
        val importedTrackIds = LinkedHashSet<String>()
        var importedJson = false
        var entryCount = 0
        var totalBytes = 0L

        ZipInputStream(BufferedInputStream(Files.newInputStream(src))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw IllegalStateException("Архив содержит слишком много файлов (максимум $MAX_ZIP_ENTRIES)")
                }
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val norm = normalizeZipEntryName(entry.name)
                if (norm == null || norm.startsWith("__MACOSX/") || norm.endsWith("/.DS_Store") || norm == ".DS_Store") {
                    zis.closeEntry()
                    continue
                }

                // Support both root layout (`tracks/123.mp3`, `local.json`) and single wrapper folder (`prefix/tracks/123.mp3`)
                val effective = when {
                    norm == LOCAL_JSON || norm.startsWith("tracks/") -> norm
                    norm.contains("/tracks/") -> norm.substring(norm.indexOf("/tracks/") + 1)
                    norm.endsWith("/$LOCAL_JSON") -> LOCAL_JSON
                    else -> null
                }

                val remainingBytes = MAX_ZIP_TOTAL_BYTES - totalBytes
                if (effective == LOCAL_JSON) {
                    Files.createDirectories(base)
                    val bytes = readBounded(zis, MAX_JSON_BYTES, remainingBytes)
                    totalBytes += bytes.size.toLong()
                    Files.write(base.resolve(LOCAL_JSON), bytes)
                    importedJson = true
                } else if (effective != null && effective.startsWith("tracks/")) {
                    val rel = effective.removePrefix("tracks/")
                    if (!rel.contains('/')) {
                        val dot = rel.lastIndexOf('.')
                        if (dot > 0) {
                            val trackId = sanitizeTrackId(rel.substring(0, dot))
                            val ext = rel.substring(dot + 1).lowercase()
                            if (trackId.isNotEmpty() && ext in ALLOWED_AUDIO_EXTS) {
                                Files.createDirectories(dir)
                                removeTrackFilesIn(dir, trackId)
                                val target = dir.resolve("$trackId.$ext")
                                totalBytes += copyBounded(zis, target, MAX_TRACK_BYTES, remainingBytes)
                                importedTrackIds.add(trackId)
                            }
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        if (importedTrackIds.isEmpty() && !importedJson) {
            throw IllegalStateException("В архиве не найдено локальных замен")
        }

        if (base == baseDir()) {
            rescan(base)
        }
        LocalZipStats(tracks = importedTrackIds.size, hasMetadata = importedJson)
    }

    private fun collectAudioFiles(base: Path): List<Pair<String, Path>> {
        val dir = tracksDir(base)
        if (!Files.isDirectory(dir)) return emptyList()
        val result = ArrayList<Pair<String, Path>>()
        Files.list(dir).use { stream ->
            stream.forEach { p ->
                if (Files.isRegularFile(p)) {
                    val name = p.fileName.toString()
                    val dot = name.lastIndexOf('.')
                    if (dot > 0 && name.substring(dot + 1).lowercase() in ALLOWED_AUDIO_EXTS) {
                        result.add(name to p)
                    }
                }
            }
        }
        return result.sortedBy { it.first }
    }

    private fun sanitizeTrackId(id: String): String =
        id.trim()
            .replace(':', '_')
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }

    private fun normalizeZipEntryName(raw: String): String? {
        val cleaned = raw.replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty() || cleaned.contains("..")) return null
        return cleaned
    }

    private fun readBounded(input: ZipInputStream, maxEntryBytes: Long, maxTotalRemaining: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxEntryBytes) throw IllegalStateException("Файл в архиве превышает допустимый размер")
            if (total > maxTotalRemaining) throw IllegalStateException("Распакованный архив превышает допустимый размер")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun copyBounded(input: ZipInputStream, dst: Path, maxEntryBytes: Long, maxTotalRemaining: Long): Long {
        val tmp = dst.resolveSibling("${dst.fileName}.tmp")
        try {
            var total = 0L
            BufferedOutputStream(Files.newOutputStream(tmp)).use { out ->
                val buf = ByteArray(16_384)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxEntryBytes) throw IllegalStateException("Аудиофайл в архиве превышает допустимый размер")
                    if (total > maxTotalRemaining) throw IllegalStateException("Распакованный архив превышает допустимый размер")
                    out.write(buf, 0, n)
                }
            }
            Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING)
            return total
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
    }

    actual fun pickAudioFileAsync(title: String, onResult: (String?) -> Unit) {
        Thread({
            val picked = pickFileNative(
                title = title,
                save = false,
                defaultFileName = null,
                extensions = listOf("flac", "mp3", "m4a", "aac", "ogg", "wav"),
                filterLabel = "Audio files",
            )
            onResult(picked)
        }, "yawave-pick-audio").apply { isDaemon = true }.start()
    }

    actual fun pickZipSaveAsync(title: String, defaultFileName: String, onResult: (String?) -> Unit) {
        Thread({
            val picked = pickFileNative(
                title = title,
                save = true,
                defaultFileName = defaultFileName,
                extensions = listOf("zip"),
                filterLabel = "ZIP archive",
            )?.let { path ->
                if (path.lowercase().endsWith(".zip")) path else "$path.zip"
            }
            onResult(picked)
        }, "yawave-pick-zip-save").apply { isDaemon = true }.start()
    }

    actual fun pickZipOpenAsync(title: String, onResult: (String?) -> Unit) {
        Thread({
            val picked = pickFileNative(
                title = title,
                save = false,
                defaultFileName = null,
                extensions = listOf("zip"),
                filterLabel = "ZIP archive",
            )
            onResult(picked)
        }, "yawave-pick-zip-open").apply { isDaemon = true }.start()
    }

    private fun pickFileNative(
        title: String,
        save: Boolean,
        defaultFileName: String?,
        extensions: List<String>,
        filterLabel: String,
    ): String? {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        if (os.contains("linux")) {
            pickWithZenity(title, save, defaultFileName, extensions, filterLabel)?.let { return it }
            pickWithKdialog(title, save, defaultFileName, extensions, filterLabel)?.let { return it }
        }
        return runCatching {
            val mode = if (save) FileDialog.SAVE else FileDialog.LOAD
            val dialog = FileDialog(null as Frame?, title, mode)
            if (defaultFileName != null) {
                dialog.file = defaultFileName
            }
            dialog.setFilenameFilter { _, name ->
                val lower = name.lowercase()
                extensions.any { ext -> lower.endsWith(".$ext") }
            }
            dialog.isVisible = true
            val dir = dialog.directory
            val file = dialog.file
            dialog.dispose()
            if (dir != null && file != null) File(dir, file).absolutePath else null
        }.getOrNull()
    }

    private fun pickWithZenity(
        title: String,
        save: Boolean,
        defaultFileName: String?,
        extensions: List<String>,
        filterLabel: String,
    ): String? {
        if (!hasBinary("zenity")) return null
        val cmd = mutableListOf("zenity", "--file-selection", "--title=$title")
        if (save) {
            cmd += "--save"
            cmd += "--confirm-overwrite"
            if (defaultFileName != null) {
                val home = System.getProperty("user.home") ?: "."
                cmd += "--filename=${Paths.get(home, defaultFileName)}"
            }
        }
        val patterns = extensions.joinToString(" ") { "*.$it" }
        cmd += "--file-filter=$filterLabel | $patterns"
        return runDialogProcess(cmd)
    }

    private fun pickWithKdialog(
        title: String,
        save: Boolean,
        defaultFileName: String?,
        extensions: List<String>,
        filterLabel: String,
    ): String? {
        if (!hasBinary("kdialog")) return null
        val home = System.getProperty("user.home") ?: "."
        val start = if (defaultFileName != null) Paths.get(home, defaultFileName).toString() else home
        val patterns = extensions.joinToString(" ") { "*.$it" }
        val cmd = if (save) {
            listOf("kdialog", "--title", title, "--getsavefilename", start, "$filterLabel ($patterns)")
        } else {
            listOf("kdialog", "--title", title, "--getopenfilename", start, "$filterLabel ($patterns)")
        }
        return runDialogProcess(cmd)
    }

    private fun runDialogProcess(cmd: List<String>): String? = runCatching {
        val proc = ProcessBuilder(cmd).redirectErrorStream(false).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        val code = proc.waitFor()
        if (code == 0 && out.isNotEmpty()) out else null
    }.getOrNull()

    private fun hasBinary(name: String): Boolean {
        val pathEnv = System.getenv("PATH").orEmpty()
        return pathEnv.split(File.pathSeparator).any { dir ->
            dir.isNotBlank() && File(dir, name).let { it.isFile && it.canExecute() }
        }
    }
}
