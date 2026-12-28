package com.yawave.app.network

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.Volatile

/**
 * Bridge registered by [com.yawave.app.MainActivity] so shared UI can launch Android SAF
 * document pickers (`OpenDocument` / `CreateDocument`) for local audio replacements.
 */
object AndroidLocalAudioPickerBridge {
    interface Host {
        fun launchPickAudio(): Boolean
        fun launchPickZipOpen(): Boolean
        fun launchPickZipSave(defaultFileName: String): Boolean
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile
    private var host: Host? = null

    private var pendingAudioPickCallback: ((String?) -> Unit)? = null
    private var pendingZipOpenCallback: ((String?) -> Unit)? = null
    private var pendingZipSaveCallback: ((String?) -> Unit)? = null

    fun register(host: Host) {
        synchronized(lock) {
            this.host = host
        }
    }

    fun unregister(host: Host, cancelPending: Boolean = true) {
        val toCancel: List<((String?) -> Unit)?>
        synchronized(lock) {
            if (this.host !== host) return
            this.host = null
            toCancel = if (cancelPending) {
                val list = listOf(pendingAudioPickCallback, pendingZipOpenCallback, pendingZipSaveCallback)
                pendingAudioPickCallback = null
                pendingZipOpenCallback = null
                pendingZipSaveCallback = null
                list
            } else {
                emptyList()
            }
        }
        toCancel.forEach { it?.invoke(null) }
    }

    fun dispatchAudioPickResult(uri: String?) {
        val callback = synchronized(lock) {
            pendingAudioPickCallback.also { pendingAudioPickCallback = null }
        }
        callback?.invoke(uri)
    }

    fun dispatchZipOpenResult(uri: String?) {
        val callback = synchronized(lock) {
            pendingZipOpenCallback.also { pendingZipOpenCallback = null }
        }
        callback?.invoke(uri)
    }

    fun dispatchZipSaveResult(uri: String?) {
        val callback = synchronized(lock) {
            pendingZipSaveCallback.also { pendingZipSaveCallback = null }
        }
        callback?.invoke(uri)
    }

    internal fun pickAudio(onResult: (String?) -> Unit) {
        runOnMain {
            val activeHost = host
            if (activeHost == null) {
                onResult(null)
                return@runOnMain
            }
            val previous = synchronized(lock) {
                pendingAudioPickCallback.also { pendingAudioPickCallback = onResult }
            }
            previous?.invoke(null)
            val launched = runCatching { activeHost.launchPickAudio() }.getOrDefault(false)
            if (!launched) {
                val cleared = synchronized(lock) {
                    if (pendingAudioPickCallback === onResult) {
                        pendingAudioPickCallback = null
                        true
                    } else {
                        false
                    }
                }
                if (cleared) onResult(null)
            }
        }
    }

    internal fun pickZipOpen(onResult: (String?) -> Unit) {
        runOnMain {
            val activeHost = host
            if (activeHost == null) {
                onResult(null)
                return@runOnMain
            }
            val previous = synchronized(lock) {
                pendingZipOpenCallback.also { pendingZipOpenCallback = onResult }
            }
            previous?.invoke(null)
            val launched = runCatching { activeHost.launchPickZipOpen() }.getOrDefault(false)
            if (!launched) {
                val cleared = synchronized(lock) {
                    if (pendingZipOpenCallback === onResult) {
                        pendingZipOpenCallback = null
                        true
                    } else {
                        false
                    }
                }
                if (cleared) onResult(null)
            }
        }
    }

    internal fun pickZipSave(defaultFileName: String, onResult: (String?) -> Unit) {
        runOnMain {
            val activeHost = host
            if (activeHost == null) {
                onResult(null)
                return@runOnMain
            }
            val previous = synchronized(lock) {
                pendingZipSaveCallback.also { pendingZipSaveCallback = onResult }
            }
            previous?.invoke(null)
            val launched = runCatching { activeHost.launchPickZipSave(defaultFileName) }.getOrDefault(false)
            if (!launched) {
                val cleared = synchronized(lock) {
                    if (pendingZipSaveCallback === onResult) {
                        pendingZipSaveCallback = null
                        true
                    } else {
                        false
                    }
                }
                if (cleared) onResult(null)
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}

actual object LocalAudioReplacements {
    private val ALLOWED_AUDIO_EXTS = setOf("flac", "mp3", "m4a", "aac", "ogg", "wav")
    private const val LOCAL_JSON = "local.json"
    private const val MAX_TRACK_BYTES = 512L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 8L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 5_000
    private const val MAX_ZIP_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L

    private val localTracks = ConcurrentHashMap<String, File>()

    @Volatile
    private var scanned = false

    internal fun baseDir(): File = File(PlatformAssetStorage.resolveConfigDir(), "fckcensor")

    internal fun tracksDir(base: File = baseDir()): File = File(base, "tracks")

    private fun ensureScanned(base: File = baseDir()) {
        if (scanned) return
        rescan(base)
    }

    internal fun rescan(base: File = baseDir()) {
        val map = HashMap<String, File>()
        val dir = tracksDir(base)
        if (dir.isDirectory) {
            runCatching {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile) {
                        val name = file.name
                        val dot = name.lastIndexOf('.')
                        if (dot > 0) {
                            val id = name.substring(0, dot)
                            val ext = name.substring(dot + 1).lowercase()
                            if (id.isNotBlank() && ext in ALLOWED_AUDIO_EXTS) {
                                map[id] = file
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
        val file = localTracks[key] ?: return null
        return if (file.isFile) {
            file.absolutePath
        } else {
            localTracks.remove(key)
            null
        }
    }

    actual fun readLocalAudioBytes(path: String): ByteArray? {
        if (path.isBlank()) return null
        return runCatching {
            if (isContentUri(path)) {
                openContentInputStream(path).use { it.readBytes() }
            } else {
                val file = File(path)
                if (file.isFile) file.readBytes() else null
            }
        }.getOrNull()
    }

    actual suspend fun streamLocalAudio(
        path: String,
        chunkSize: Int,
        onChunk: suspend (ByteArray, Int) -> Boolean,
    ): Long? {
        if (path.isBlank()) return null
        val effectiveChunkSize = chunkSize.coerceAtLeast(1)
        val input = runCatching {
            if (isContentUri(path)) {
                openContentInputStream(path)
            } else {
                val file = File(path)
                if (file.isFile) file.inputStream() else null
            }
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

    internal fun hasAnyLocalReplacementsIn(base: File): Boolean {
        val dir = tracksDir(base)
        val hasTrack = dir.isDirectory && runCatching {
            dir.listFiles()?.any { file ->
                if (!file.isFile) return@any false
                val name = file.name
                val dot = name.lastIndexOf('.')
                dot > 0 && name.substring(dot + 1).lowercase() in ALLOWED_AUDIO_EXTS
            } == true
        }.getOrDefault(false)
        if (hasTrack) return true
        val jsonFile = File(base, LOCAL_JSON)
        return jsonFile.isFile && runCatching { jsonFile.length() > 2L }.getOrDefault(false)
    }

    actual fun replaceTrackAudio(trackId: String, sourcePath: String): Result<String> = runCatching {
        val cleanId = sanitizeTrackId(trackId)
        require(cleanId.isNotEmpty()) { "Некорректный ID трека" }
        require(sourcePath.isNotBlank()) { "Файл не найден" }

        val dir = tracksDir()
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IllegalStateException("Не удалось создать папку для локальных треков")
        }

        val tmpFile = File(dir, ".stage-$cleanId-${System.nanoTime()}.tmp")
        var resolvedExt: String? = null
        val header = ByteArray(16)
        var headerLen = 0

        try {
            val inputStream: InputStream = if (isContentUri(sourcePath)) {
                val resolver = requireContentResolver()
                val uri = Uri.parse(sourcePath)
                resolvedExt = resolveContentAudioExtension(resolver, uri)
                resolver.openInputStream(uri) ?: throw IllegalStateException("Не удалось открыть выбранный файл")
            } else {
                val src = File(sourcePath)
                require(src.isFile) { "Файл не найден" }
                resolvedExt = extractAllowedExt(src.name)
                src.inputStream()
            }

            var totalBytes = 0L
            BufferedInputStream(inputStream).use { input ->
                BufferedOutputStream(tmpFile.outputStream()).use { output ->
                    val buf = ByteArray(16_384)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (headerLen < header.size && n > 0) {
                            val toCopy = minOf(header.size - headerLen, n)
                            System.arraycopy(buf, 0, header, headerLen, toCopy)
                            headerLen += toCopy
                        }
                        totalBytes += n
                        if (totalBytes > MAX_TRACK_BYTES) {
                            throw IllegalStateException("Аудиофайл превышает допустимый размер")
                        }
                        output.write(buf, 0, n)
                    }
                }
            }

            require(totalBytes > 0L) { "Файл пуст" }

            val ext = resolvedExt ?: sniffAudioExtension(header, headerLen)
            require(ext != null && ext in ALLOWED_AUDIO_EXTS) {
                "Неподдерживаемый формат аудио (поддерживаются FLAC, MP3, M4A, AAC, OGG, WAV)"
            }

            removeTrackFilesIn(dir, cleanId)
            val dst = File(dir, "$cleanId.$ext")
            moveOrCopy(tmpFile, dst)
            localTracks[cleanId] = dst
            scanned = true
            dst.absolutePath
        } catch (e: Throwable) {
            runCatching { tmpFile.delete() }
            throw e
        }
    }

    actual fun removeLocalAudio(trackId: String): Result<Boolean> = runCatching {
        val cleanId = sanitizeTrackId(trackId)
        val removed = removeTrackFilesIn(tracksDir(), cleanId)
        localTracks.remove(cleanId)
        removed
    }

    private fun removeTrackFilesIn(dir: File, trackId: String): Boolean {
        if (!dir.isDirectory) return false
        var any = false
        for (ext in ALLOWED_AUDIO_EXTS) {
            val file = File(dir, "$trackId.$ext")
            if (file.exists() && file.delete()) {
                any = true
            }
        }
        return any
    }

    actual fun exportLocalZip(dstPath: String): Result<LocalZipStats> = runCatching {
        val base = baseDir()
        val audioFiles = collectAudioFiles(base)
        val jsonFile = File(base, LOCAL_JSON)
        val hasJson = jsonFile.isFile && jsonFile.length() > 2L
        if (audioFiles.isEmpty() && !hasJson) {
            throw IllegalStateException("Нет локальных замен для экспорта")
        }

        if (isContentUri(dstPath)) {
            val out = openContentOutputStream(dstPath)
            writeZipToStream(out, jsonFile.takeIf { hasJson }, audioFiles)
        } else {
            val dst = File(dstPath)
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, "${dst.name}.tmp")
            try {
                writeZipToStream(tmp.outputStream(), jsonFile.takeIf { hasJson }, audioFiles)
                moveOrCopy(tmp, dst)
            } catch (e: Throwable) {
                runCatching { tmp.delete() }
                throw e
            }
        }
        LocalZipStats(tracks = audioFiles.size, hasMetadata = hasJson)
    }

    private fun writeZipToStream(
        rawOut: OutputStream,
        jsonFile: File?,
        audioFiles: List<Pair<String, File>>,
    ) {
        ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
            if (jsonFile != null) {
                zos.putNextEntry(ZipEntry(LOCAL_JSON))
                jsonFile.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
            for ((name, file) in audioFiles) {
                zos.putNextEntry(ZipEntry("tracks/$name"))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    actual fun importLocalZip(srcPath: String): Result<LocalZipStats> = runCatching {
        require(srcPath.isNotBlank()) { "Архив не найден" }
        val inputStream: InputStream = if (isContentUri(srcPath)) {
            openContentInputStream(srcPath)
        } else {
            val src = File(srcPath)
            require(src.isFile) { "Архив не найден" }
            src.inputStream()
        }

        val base = baseDir()
        val dir = tracksDir(base)
        val importedTrackIds = LinkedHashSet<String>()
        var importedJson = false
        var entryCount = 0
        var totalBytes = 0L

        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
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
                    base.mkdirs()
                    val bytes = readBounded(zis, MAX_JSON_BYTES, remainingBytes)
                    totalBytes += bytes.size.toLong()
                    File(base, LOCAL_JSON).writeBytes(bytes)
                    importedJson = true
                } else if (effective != null && effective.startsWith("tracks/")) {
                    val rel = effective.removePrefix("tracks/")
                    if (!rel.contains('/')) {
                        val dot = rel.lastIndexOf('.')
                        if (dot > 0) {
                            val trackId = sanitizeTrackId(rel.substring(0, dot))
                            val ext = rel.substring(dot + 1).lowercase()
                            if (trackId.isNotEmpty() && ext in ALLOWED_AUDIO_EXTS) {
                                dir.mkdirs()
                                removeTrackFilesIn(dir, trackId)
                                val target = File(dir, "$trackId.$ext")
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

        rescan(base)
        LocalZipStats(tracks = importedTrackIds.size, hasMetadata = importedJson)
    }

    actual fun pickAudioFileAsync(title: String, onResult: (String?) -> Unit) {
        AndroidLocalAudioPickerBridge.pickAudio(onResult)
    }

    actual fun pickZipSaveAsync(title: String, defaultFileName: String, onResult: (String?) -> Unit) {
        AndroidLocalAudioPickerBridge.pickZipSave(defaultFileName, onResult)
    }

    actual fun pickZipOpenAsync(title: String, onResult: (String?) -> Unit) {
        AndroidLocalAudioPickerBridge.pickZipOpen(onResult)
    }

    private fun collectAudioFiles(base: File): List<Pair<String, File>> {
        val dir = tracksDir(base)
        if (!dir.isDirectory) return emptyList()
        val result = ArrayList<Pair<String, File>>()
        dir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val name = file.name
                val dot = name.lastIndexOf('.')
                if (dot > 0 && name.substring(dot + 1).lowercase() in ALLOWED_AUDIO_EXTS) {
                    result.add(name to file)
                }
            }
        }
        return result.sortedBy { it.first }
    }

    private fun isContentUri(path: String): Boolean = path.startsWith("content://")

    private fun requireContentResolver(): ContentResolver =
        PlatformAssetStorage.contextOrNull()?.contentResolver
            ?: throw IllegalStateException("Контекст приложения недоступен")

    private fun openContentInputStream(uriString: String): InputStream {
        val resolver = requireContentResolver()
        val uri = Uri.parse(uriString)
        return resolver.openInputStream(uri)
            ?: throw IllegalStateException("Не удалось открыть выбранный файл")
    }

    private fun openContentOutputStream(uriString: String): OutputStream {
        val resolver = requireContentResolver()
        val uri = Uri.parse(uriString)
        return resolver.openOutputStream(uri, "wt")
            ?: resolver.openOutputStream(uri)
            ?: throw IllegalStateException("Не удалось открыть файл для записи")
    }

    private fun resolveContentAudioExtension(resolver: ContentResolver, uri: Uri): String? {
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
        extractAllowedExt(displayName)?.let { return it }

        val mime = runCatching { resolver.getType(uri) }.getOrNull()?.lowercase()?.trim()
        if (!mime.isNullOrEmpty()) {
            val mapped = when (mime) {
                "audio/flac", "audio/x-flac" -> "flac"
                "audio/mpeg", "audio/mp3" -> "mp3"
                "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
                "audio/aac", "audio/aacp", "audio/x-aac" -> "aac"
                "audio/ogg", "application/ogg", "audio/opus", "audio/vorbis" -> "ogg"
                "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "wav"
                else -> normalizeMimeExtension(MimeTypeMap.getSingleton().getExtensionFromMimeType(mime))
            }
            if (mapped != null && mapped in ALLOWED_AUDIO_EXTS) return mapped
        }
        return null
    }

    private fun normalizeMimeExtension(ext: String?): String? = when (ext?.lowercase()) {
        "mpga", "mp2", "mp3" -> "mp3"
        "oga", "ogg", "opus" -> "ogg"
        "m4a", "mp4" -> "m4a"
        "aac" -> "aac"
        "flac" -> "flac"
        "wav" -> "wav"
        else -> null
    }

    private fun extractAllowedExt(fileName: String?): String? {
        if (fileName.isNullOrBlank()) return null
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot >= fileName.lastIndex) return null
        val ext = fileName.substring(dot + 1).lowercase()
        return ext.takeIf { it in ALLOWED_AUDIO_EXTS }
    }

    private fun sniffAudioExtension(bytes: ByteArray, length: Int): String? {
        if (length >= 4 &&
            bytes[0] == 'f'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() &&
            bytes[3] == 'C'.code.toByte()
        ) {
            return "flac"
        }
        if (length >= 4 &&
            bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
        ) {
            return "ogg"
        }
        if (length >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            return "wav"
        }
        if (length >= 8 &&
            bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte()
        ) {
            return "m4a"
        }
        if (length >= 3 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) {
            return "mp3"
        }
        if (length >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                return if (b1 == 0xF1 || b1 == 0xF9) "aac" else "mp3"
            }
        }
        return null
    }

    private fun moveOrCopy(src: File, dst: File) {
        if (dst.exists()) {
            dst.delete()
        }
        if (!src.renameTo(dst)) {
            src.inputStream().use { input ->
                dst.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            src.delete()
        }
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
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8_192)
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

    private fun copyBounded(input: ZipInputStream, dst: File, maxEntryBytes: Long, maxTotalRemaining: Long): Long {
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        try {
            var total = 0L
            BufferedOutputStream(tmp.outputStream()).use { out ->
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
            moveOrCopy(tmp, dst)
            return total
        } catch (e: Throwable) {
            runCatching { tmp.delete() }
            throw e
        }
    }
}
