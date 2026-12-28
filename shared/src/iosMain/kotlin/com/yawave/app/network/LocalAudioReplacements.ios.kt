@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.network

import com.yawave.app.IosPlatformAppearance
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDataReadingMappedIfSafe
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSLock
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.readDataOfLength
import platform.Foundation.writeData
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeZIP
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import kotlin.concurrent.Volatile

actual object LocalAudioReplacements {
    private val ALLOWED_AUDIO_EXTS = setOf("flac", "mp3", "m4a", "aac", "ogg", "wav")
    private const val LOCAL_JSON = "local.json"
    private const val MAX_TRACK_BYTES = 512L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 8L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 5_000
    private const val MAX_ZIP_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L
    private const val EXPORTED_MARKER_PREFIX = "yawave-ios-exported://"

    private val tracksLock = NSLock()

    @Volatile
    private var localTracks: Map<String, String> = emptyMap()

    @Volatile
    private var scanned = false

    // Retain delegate strongly while UIDocumentPickerViewController is presented.
    private var activePickerDelegate: DocumentPickerDelegate? = null

    @Volatile
    private var pendingExportResult: Pair<String, LocalZipStats>? = null

    private inline fun <T> withTracksLock(block: () -> T): T {
        tracksLock.lock()
        return try {
            block()
        } finally {
            tracksLock.unlock()
        }
    }

    private val baseDirPath: String by lazy {
        val docs = NSSearchPathForDirectoriesInDomains(
            NSDocumentDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: NSTemporaryDirectory().trimEnd('/')
        "$docs/ya-wave/fckcensor"
    }

    private fun tracksDirPath(base: String = baseDirPath): String = "$base/tracks"

    private fun ensureScanned(base: String = baseDirPath) {
        if (scanned) return
        withTracksLock {
            if (!scanned) {
                localTracks = scanTracksDir(base)
                scanned = true
            }
        }
    }

    private fun rescan(base: String = baseDirPath) {
        withTracksLock {
            localTracks = scanTracksDir(base)
            scanned = true
        }
    }

    private fun scanTracksDir(base: String): Map<String, String> {
        val fm = NSFileManager.defaultManager
        val dir = tracksDirPath(base)
        val map = LinkedHashMap<String, String>()
        val items = fm.contentsOfDirectoryAtPath(dir, error = null)
        items?.forEach { raw ->
            val name = raw as? String ?: return@forEach
            val dot = name.lastIndexOf('.')
            if (dot > 0) {
                val id = name.substring(0, dot)
                val ext = name.substring(dot + 1).lowercase()
                if (id.isNotBlank() && ext in ALLOWED_AUDIO_EXTS) {
                    val fullPath = "$dir/$name"
                    if (fm.fileExistsAtPath(fullPath)) {
                        map[id] = fullPath
                    }
                }
            }
        }
        return map
    }

    actual fun localAudioPath(trackId: String): String? {
        ensureScanned()
        val snapshot = localTracks
        val key = when {
            snapshot.containsKey(trackId) -> trackId
            else -> sanitizeTrackId(trackId).takeIf { it.isNotEmpty() && snapshot.containsKey(it) } ?: return null
        }
        val path = snapshot[key] ?: return null
        return if (NSFileManager.defaultManager.fileExistsAtPath(path)) {
            path
        } else {
            withTracksLock {
                if (localTracks[key] == path) {
                    localTracks = localTracks - key
                }
            }
            null
        }
    }

    actual fun readLocalAudioBytes(path: String): ByteArray? {
        if (path.isBlank()) return null
        return runCatching {
            val resolved = resolveFilePath(path) ?: return null
            readFileBytes(resolved)
        }.getOrNull()
    }

    actual suspend fun streamLocalAudio(
        path: String,
        chunkSize: Int,
        onChunk: suspend (ByteArray, Int) -> Boolean,
    ): Long? {
        if (path.isBlank()) return null
        val effectiveChunkSize = chunkSize.coerceAtLeast(1)
        val resolved = runCatching { resolveFilePath(path) }.getOrNull() ?: return null
        val handle = NSFileHandle.fileHandleForReadingAtPath(resolved) ?: return null
        return try {
            val buffer = ByteArray(effectiveChunkSize)
            var total = 0L
            while (true) {
                val readLen = autoreleasepool {
                    runCatching {
                        val data = handle.readDataOfLength(effectiveChunkSize.toULong())
                        val len = minOf(data.length.toInt(), effectiveChunkSize)
                        if (len <= 0) {
                            0
                        } else {
                            val bytesPtr = data.bytes ?: return@runCatching -1
                            buffer.usePinned { pinned ->
                                memcpy(pinned.addressOf(0), bytesPtr, len.toULong())
                            }
                            len
                        }
                    }.getOrDefault(-1)
                }
                if (readLen < 0) return null
                if (readLen == 0) break
                if (!onChunk(buffer, readLen)) return null
                total += readLen.toLong()
            }
            total
        } finally {
            handle.closeFile()
        }
    }

    actual fun hasLocalAudio(trackId: String): Boolean = localAudioPath(trackId) != null

    actual fun hasAnyLocalReplacements(): Boolean {
        val fm = NSFileManager.defaultManager
        val dir = tracksDirPath()
        val items = fm.contentsOfDirectoryAtPath(dir, error = null)
        val hasTrack = items?.any { raw ->
            val name = raw as? String ?: return@any false
            val dot = name.lastIndexOf('.')
            dot > 0 && name.substring(dot + 1).lowercase() in ALLOWED_AUDIO_EXTS
        } == true
        if (hasTrack) return true
        val jsonPath = "$baseDirPath/$LOCAL_JSON"
        return fm.fileExistsAtPath(jsonPath) && fileSize(jsonPath) > 2L
    }

    actual fun replaceTrackAudio(trackId: String, sourcePath: String): Result<String> = runCatching {
        val cleanId = sanitizeTrackId(trackId)
        require(cleanId.isNotEmpty()) { "Некорректный ID трека" }
        require(sourcePath.isNotBlank()) { "Файл не найден" }

        val sourceUrl = if (sourcePath.startsWith("file://")) {
            NSURL.URLWithString(sourcePath)
        } else {
            NSURL.fileURLWithPath(sourcePath)
        }
        val didStartScope = sourceUrl?.startAccessingSecurityScopedResource() == true
        try {
            val resolvedPath = sourceUrl?.path ?: sourcePath
            val fm = NSFileManager.defaultManager
            require(fm.fileExistsAtPath(resolvedPath)) { "Файл не найден" }
            val sizeBytes = fileSize(resolvedPath)
            require(sizeBytes > 0L) { "Файл пуст" }
            require(sizeBytes <= MAX_TRACK_BYTES) { "Аудиофайл превышает допустимый размер" }

            val fileName = resolvedPath.substringAfterLast('/')
            val ext = extractAllowedExt(fileName)
                ?: readFilePrefix(resolvedPath, 16)?.let { sniffAudioExtension(it, it.size) }
            require(ext != null && ext in ALLOWED_AUDIO_EXTS) {
                "Неподдерживаемый формат аудио (поддерживаются FLAC, MP3, M4A, AAC, OGG, WAV)"
            }

            val dir = tracksDirPath()
            ensureDirectory(dir)
            val tmpPath = "$dir/.stage-$cleanId-${NSUUID().UUIDString}.tmp"
            try {
                if (fm.fileExistsAtPath(tmpPath)) {
                    fm.removeItemAtPath(tmpPath, error = null)
                }
                check(fm.copyItemAtPath(resolvedPath, toPath = tmpPath, error = null)) {
                    "Не удалось скопировать аудиофайл"
                }
                removeTrackFilesIn(dir, cleanId)
                val dstPath = "$dir/$cleanId.$ext"
                if (fm.fileExistsAtPath(dstPath)) {
                    fm.removeItemAtPath(dstPath, error = null)
                }
                check(fm.moveItemAtPath(tmpPath, toPath = dstPath, error = null)) {
                    "Не удалось сохранить аудиофайл"
                }
                withTracksLock {
                    localTracks = if (!scanned) {
                        scanTracksDir(baseDirPath) + (cleanId to dstPath)
                    } else {
                        localTracks + (cleanId to dstPath)
                    }
                    scanned = true
                }
                dstPath
            } catch (e: Throwable) {
                runCatching { fm.removeItemAtPath(tmpPath, error = null) }
                throw e
            }
        } finally {
            if (didStartScope) {
                sourceUrl?.stopAccessingSecurityScopedResource()
            }
        }
    }

    actual fun removeLocalAudio(trackId: String): Result<Boolean> = runCatching {
        val cleanId = sanitizeTrackId(trackId)
        val removed = removeTrackFilesIn(tracksDirPath(), cleanId)
        withTracksLock {
            if (localTracks.containsKey(cleanId)) {
                localTracks = localTracks - cleanId
            }
        }
        removed
    }

    private fun removeTrackFilesIn(dir: String, trackId: String): Boolean {
        val fm = NSFileManager.defaultManager
        var any = false
        for (ext in ALLOWED_AUDIO_EXTS) {
            val path = "$dir/$trackId.$ext"
            if (fm.fileExistsAtPath(path) && fm.removeItemAtPath(path, error = null)) {
                any = true
            }
        }
        return any
    }

    actual fun exportLocalZip(dstPath: String): Result<LocalZipStats> = runCatching {
        if (dstPath.startsWith(EXPORTED_MARKER_PREFIX)) {
            val pending = pendingExportResult
            if (pending != null && pending.first == dstPath) {
                pendingExportResult = null
                return@runCatching pending.second
            }
            throw IllegalStateException("Экспорт был отменён")
        }
        val resolved = resolveFilePath(dstPath) ?: throw IllegalArgumentException("Некорректный путь сохранения")
        buildExportZipToPath(resolved)
    }

    private fun buildExportZipToPath(dstPath: String): LocalZipStats {
        val fm = NSFileManager.defaultManager
        val audioFiles = collectAudioFiles(baseDirPath)
        val jsonPath = "$baseDirPath/$LOCAL_JSON"
        val hasJson = fm.fileExistsAtPath(jsonPath) && fileSize(jsonPath) > 2L
        if (audioFiles.isEmpty() && !hasJson) {
            throw IllegalStateException("Нет локальных замен для экспорта")
        }

        val parentDir = dstPath.substringBeforeLast('/', missingDelimiterValue = "")
        if (parentDir.isNotEmpty()) {
            ensureDirectory(parentDir)
        }
        val tmpPath = "$dstPath.tmp"
        if (fm.fileExistsAtPath(tmpPath)) {
            fm.removeItemAtPath(tmpPath, error = null)
        }
        check(fm.createFileAtPath(tmpPath, contents = null, attributes = null)) {
            "Не удалось создать временный архив"
        }

        val handle = NSFileHandle.fileHandleForWritingAtPath(tmpPath)
            ?: throw IllegalStateException("Не удалось открыть архив для записи")
        try {
            val centralEntries = ArrayList<ZipCentralEntry>()
            var offset = 0L

            fun writeBytes(bytes: ByteArray) {
                if (bytes.isEmpty()) return
                autoreleasepool {
                    bytes.usePinned { pinned ->
                        val data = NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
                        handle.writeData(data)
                    }
                }
                offset += bytes.size.toLong()
            }

            fun addStoredEntry(entryName: String, content: ByteArray) {
                val nameBytes = entryName.encodeToByteArray()
                val crc = computeCrc32(content)
                val size = content.size
                val localOffset = offset

                val lfh = ByteArray(30 + nameBytes.size)
                putU32LE(lfh, 0, 0x04034B50u) // Local file header signature
                putU16LE(lfh, 4, 20u) // Version needed (2.0)
                putU16LE(lfh, 6, 0x0800u) // General purpose bit flag (UTF-8)
                putU16LE(lfh, 8, 0u) // Compression method: STORED
                putU16LE(lfh, 10, 0u) // Mod time
                putU16LE(lfh, 12, 0u) // Mod date
                putU32LE(lfh, 14, crc)
                putU32LE(lfh, 18, size.toUInt())
                putU32LE(lfh, 22, size.toUInt())
                putU16LE(lfh, 26, nameBytes.size.toUInt())
                putU16LE(lfh, 28, 0u) // Extra len
                nameBytes.copyInto(lfh, 30)

                writeBytes(lfh)
                writeBytes(content)

                centralEntries += ZipCentralEntry(
                    nameBytes = nameBytes,
                    crc32 = crc,
                    size = size.toUInt(),
                    localHeaderOffset = localOffset.toUInt(),
                )
            }

            if (hasJson) {
                val jsonBytes = readFileBytes(jsonPath)
                    ?: throw IllegalStateException("Не удалось прочитать $LOCAL_JSON")
                addStoredEntry(LOCAL_JSON, jsonBytes)
            }
            for ((name, fullPath) in audioFiles) {
                val bytes = readFileBytes(fullPath)
                    ?: throw IllegalStateException("Не удалось прочитать $name")
                addStoredEntry("tracks/$name", bytes)
            }

            val cdStartOffset = offset
            for (entry in centralEntries) {
                val cdh = ByteArray(46 + entry.nameBytes.size)
                putU32LE(cdh, 0, 0x02014B50u) // Central directory header signature
                putU16LE(cdh, 4, 20u) // Version made by
                putU16LE(cdh, 6, 20u) // Version needed
                putU16LE(cdh, 8, 0x0800u) // UTF-8 flag
                putU16LE(cdh, 10, 0u) // STORED
                putU16LE(cdh, 12, 0u) // Mod time
                putU16LE(cdh, 14, 0u) // Mod date
                putU32LE(cdh, 16, entry.crc32)
                putU32LE(cdh, 20, entry.size)
                putU32LE(cdh, 24, entry.size)
                putU16LE(cdh, 28, entry.nameBytes.size.toUInt())
                putU16LE(cdh, 30, 0u) // Extra len
                putU16LE(cdh, 32, 0u) // Comment len
                putU16LE(cdh, 34, 0u) // Disk number
                putU16LE(cdh, 36, 0u) // Internal attrs
                putU32LE(cdh, 38, 0u) // External attrs
                putU32LE(cdh, 42, entry.localHeaderOffset)
                entry.nameBytes.copyInto(cdh, 46)
                writeBytes(cdh)
            }
            val cdSize = offset - cdStartOffset

            val eocd = ByteArray(22)
            putU32LE(eocd, 0, 0x06054B50u) // EOCD signature
            putU16LE(eocd, 4, 0u) // Disk number
            putU16LE(eocd, 6, 0u) // Start disk
            putU16LE(eocd, 8, centralEntries.size.toUInt())
            putU16LE(eocd, 10, centralEntries.size.toUInt())
            putU32LE(eocd, 12, cdSize.toUInt())
            putU32LE(eocd, 16, cdStartOffset.toUInt())
            putU16LE(eocd, 20, 0u) // Comment length
            writeBytes(eocd)
            handle.closeFile()

            if (fm.fileExistsAtPath(dstPath)) {
                fm.removeItemAtPath(dstPath, error = null)
            }
            check(fm.moveItemAtPath(tmpPath, toPath = dstPath, error = null)) {
                "Не удалось сохранить ZIP-архив"
            }
        } catch (e: Throwable) {
            runCatching { handle.closeFile() }
            runCatching { fm.removeItemAtPath(tmpPath, error = null) }
            throw e
        }

        return LocalZipStats(tracks = audioFiles.size, hasMetadata = hasJson)
    }

    actual fun importLocalZip(srcPath: String): Result<LocalZipStats> = runCatching {
        require(srcPath.isNotBlank()) { "Архив не найден" }
        val sourceUrl = if (srcPath.startsWith("file://")) {
            NSURL.URLWithString(srcPath)
        } else {
            NSURL.fileURLWithPath(srcPath)
        }
        val didStartScope = sourceUrl?.startAccessingSecurityScopedResource() == true
        try {
            val resolved = sourceUrl?.path ?: srcPath
            val zipData = NSData.dataWithContentsOfFile(resolved, NSDataReadingMappedIfSafe, null)
                ?: throw IllegalStateException("Архив не найден")
            val zipSize = zipData.length.toLong()
            if (zipSize > MAX_ZIP_TOTAL_BYTES) {
                throw IllegalStateException("Архив превышает допустимый размер")
            }
            val entries = parseZipCentralDirectory(zipData)
            if (entries.size > MAX_ZIP_ENTRIES) {
                throw IllegalStateException("Архив содержит слишком много файлов (максимум $MAX_ZIP_ENTRIES)")
            }

            val dir = tracksDirPath()
            val importedTrackIds = LinkedHashSet<String>()
            var importedJson = false
            var totalBytes = 0L

            for (entry in entries) {
                if (entry.name.endsWith('/')) continue
                val norm = normalizeZipEntryName(entry.name)
                if (norm == null || norm.startsWith("__MACOSX/") || norm.endsWith("/.DS_Store") || norm == ".DS_Store") {
                    continue
                }

                val effective = when {
                    norm == LOCAL_JSON || norm.startsWith("tracks/") -> norm
                    norm.contains("/tracks/") -> norm.substring(norm.indexOf("/tracks/") + 1)
                    norm.endsWith("/$LOCAL_JSON") -> LOCAL_JSON
                    else -> null
                } ?: continue

                val remainingBytes = MAX_ZIP_TOTAL_BYTES - totalBytes
                autoreleasepool {
                    if (effective == LOCAL_JSON) {
                        ensureDirectory(baseDirPath)
                        val data = extractZipEntryBytes(zipData, entry, MAX_JSON_BYTES, remainingBytes)
                        totalBytes += data.size.toLong()
                        check(writeBytesAtomic("$baseDirPath/$LOCAL_JSON", data)) {
                            "Не удалось записать $LOCAL_JSON"
                        }
                        importedJson = true
                    } else if (effective.startsWith("tracks/")) {
                        val rel = effective.removePrefix("tracks/")
                        if (!rel.contains('/')) {
                            val dot = rel.lastIndexOf('.')
                            if (dot > 0) {
                                val trackId = sanitizeTrackId(rel.substring(0, dot))
                                val ext = rel.substring(dot + 1).lowercase()
                                if (trackId.isNotEmpty() && ext in ALLOWED_AUDIO_EXTS) {
                                    ensureDirectory(dir)
                                    val data = extractZipEntryBytes(zipData, entry, MAX_TRACK_BYTES, remainingBytes)
                                    totalBytes += data.size.toLong()
                                    removeTrackFilesIn(dir, trackId)
                                    val target = "$dir/$trackId.$ext"
                                    check(writeBytesAtomic(target, data)) {
                                        "Не удалось сохранить трек $trackId.$ext"
                                    }
                                    importedTrackIds.add(trackId)
                                }
                            }
                        }
                    }
                }
            }

            if (importedTrackIds.isEmpty() && !importedJson) {
                throw IllegalStateException("В архиве не найдено локальных замен")
            }

            rescan()
            LocalZipStats(tracks = importedTrackIds.size, hasMetadata = importedJson)
        } finally {
            if (didStartScope) {
                sourceUrl?.stopAccessingSecurityScopedResource()
            }
        }
    }

    actual fun pickAudioFileAsync(title: String, onResult: (String?) -> Unit) {
        presentDocumentPicker(
            createPicker = {
                UIDocumentPickerViewController(
                    forOpeningContentTypes = listOf(UTTypeAudio),
                    asCopy = true,
                ).apply {
                    allowsMultipleSelection = false
                }
            },
            onPicked = { urls -> onResult(urls.firstOrNull()?.path) },
            onCancelled = { onResult(null) },
        )
    }

    actual fun pickZipOpenAsync(title: String, onResult: (String?) -> Unit) {
        presentDocumentPicker(
            createPicker = {
                UIDocumentPickerViewController(
                    forOpeningContentTypes = listOf(UTTypeZIP),
                    asCopy = true,
                ).apply {
                    allowsMultipleSelection = false
                }
            },
            onPicked = { urls -> onResult(urls.firstOrNull()?.path) },
            onCancelled = { onResult(null) },
        )
    }

    actual fun pickZipSaveAsync(title: String, defaultFileName: String, onResult: (String?) -> Unit) {
        val safeName = defaultFileName.ifBlank { "fckcensor-local.zip" }.let {
            if (it.lowercase().endsWith(".zip")) it else "$it.zip"
        }
        val tmpDir = "${NSTemporaryDirectory().trimEnd('/')}/yawave-export-${NSUUID().UUIDString}"
        val tmpPath = "$tmpDir/$safeName"

        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            val buildResult = runCatching { buildExportZipToPath(tmpPath) }
            val stats = buildResult.getOrElse {
                runCatching { NSFileManager.defaultManager.removeItemAtPath(tmpDir, error = null) }
                dispatch_async(dispatch_get_main_queue()) {
                    onResult(null)
                }
                return@dispatch_async
            }

            dispatch_async(dispatch_get_main_queue()) {
                val exportUrl = NSURL.fileURLWithPath(tmpPath)
                presentDocumentPicker(
                    createPicker = {
                        UIDocumentPickerViewController(
                            forExportingURLs = listOf(exportUrl),
                            asCopy = true,
                        )
                    },
                    onPicked = {
                        runCatching { NSFileManager.defaultManager.removeItemAtPath(tmpDir, error = null) }
                        val marker = "$EXPORTED_MARKER_PREFIX${NSUUID().UUIDString}"
                        pendingExportResult = marker to stats
                        onResult(marker)
                    },
                    onCancelled = {
                        runCatching { NSFileManager.defaultManager.removeItemAtPath(tmpDir, error = null) }
                        onResult(null)
                    },
                )
            }
        }
    }

    private fun presentDocumentPicker(
        createPicker: () -> UIDocumentPickerViewController,
        onPicked: (List<NSURL>) -> Unit,
        onCancelled: () -> Unit,
    ) {
        dispatch_async(dispatch_get_main_queue()) {
            val presenter = findTopViewController()
            if (presenter == null) {
                onCancelled()
                return@dispatch_async
            }
            val delegate = DocumentPickerDelegate(
                onPicked = { urls ->
                    activePickerDelegate = null
                    onPicked(urls)
                },
                onCancelled = {
                    activePickerDelegate = null
                    onCancelled()
                },
            )
            activePickerDelegate = delegate
            val picker = runCatching { createPicker() }.getOrElse {
                activePickerDelegate = null
                onCancelled()
                return@dispatch_async
            }
            picker.delegate = delegate
            presenter.presentViewController(picker, animated = true, completion = null)
        }
    }

    private fun findTopViewController(): UIViewController? {
        var top = IosPlatformAppearance.rootController
        if (top == null) {
            val scenes = UIApplication.sharedApplication.connectedScenes
            val windowScene = scenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
            val windows = windowScene?.windows ?: emptyList<Any?>()
            val keyWindow = windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
                ?: windows.firstOrNull { it is UIWindow } as? UIWindow
            top = keyWindow?.rootViewController
        }
        var current = top ?: return null
        while (true) {
            val next = current.presentedViewController ?: break
            current = next
        }
        return current
    }

    private class DocumentPickerDelegate(
        private val onPicked: (List<NSURL>) -> Unit,
        private val onCancelled: () -> Unit,
    ) : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(
            controller: UIDocumentPickerViewController,
            didPickDocumentsAtURLs: List<*>,
        ) {
            val urls = didPickDocumentsAtURLs.mapNotNull { it as? NSURL }
            onPicked(urls)
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
            onCancelled()
        }
    }

    private data class ZipCentralEntry(
        val nameBytes: ByteArray,
        val crc32: UInt,
        val size: UInt,
        val localHeaderOffset: UInt,
    )

    private data class ParsedZipEntry(
        val name: String,
        val compressionMethod: Int,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long,
    )

    private fun parseZipCentralDirectory(zipData: NSData): List<ParsedZipEntry> {
        val zipSize = zipData.length.toLong()
        if (zipSize < 22L) throw IllegalStateException("Некорректный ZIP-архив")
        val zipPtr: CPointer<UByteVar> = zipData.bytes?.reinterpret()
            ?: throw IllegalStateException("Некорректный ZIP-архив")

        val minOffset = maxOf(0L, zipSize - 65_557L)
        var eocdPos = -1L
        for (i in (zipSize - 22L) downTo minOffset) {
            if (getU32LE(zipPtr, i) == 0x06054B50u) {
                eocdPos = i
                break
            }
        }
        if (eocdPos < 0L) throw IllegalStateException("Некорректный ZIP-архив")

        val totalEntries = getU16LE(zipPtr, eocdPos + 10L)
        val cdSize = getU32LE(zipPtr, eocdPos + 12L).toLong()
        val cdOffset = getU32LE(zipPtr, eocdPos + 16L).toLong()
        if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > zipSize) {
            throw IllegalStateException("Повреждённый каталог ZIP-архива")
        }

        val entries = ArrayList<ParsedZipEntry>(totalEntries.coerceAtMost(MAX_ZIP_ENTRIES + 1))
        var pos = cdOffset
        val end = cdOffset + cdSize
        while (pos + 46L <= end && entries.size <= MAX_ZIP_ENTRIES) {
            if (getU32LE(zipPtr, pos) != 0x02014B50u) break
            val method = getU16LE(zipPtr, pos + 10L)
            val compSize = getU32LE(zipPtr, pos + 20L).toLong()
            val uncompSize = getU32LE(zipPtr, pos + 24L).toLong()
            val nameLen = getU16LE(zipPtr, pos + 28L)
            val extraLen = getU16LE(zipPtr, pos + 30L)
            val commentLen = getU16LE(zipPtr, pos + 32L)
            val localOffset = getU32LE(zipPtr, pos + 42L).toLong()
            if (pos + 46L + nameLen.toLong() > end) break
            val name = if (nameLen > 0) {
                val nameBytes = ByteArray(nameLen)
                nameBytes.usePinned { pinned ->
                    memcpy(pinned.addressOf(0), zipPtr + (pos + 46L), nameLen.toULong())
                }
                nameBytes.decodeToString()
            } else {
                ""
            }
            entries += ParsedZipEntry(
                name = name,
                compressionMethod = method,
                compressedSize = compSize,
                uncompressedSize = uncompSize,
                localHeaderOffset = localOffset,
            )
            pos += 46L + nameLen.toLong() + extraLen.toLong() + commentLen.toLong()
        }
        return entries
    }

    private fun extractZipEntryBytes(
        zipData: NSData,
        entry: ParsedZipEntry,
        maxEntryBytes: Long,
        maxTotalRemaining: Long,
    ): ByteArray {
        val zipSize = zipData.length.toLong()
        val zipPtr: CPointer<UByteVar> = zipData.bytes?.reinterpret()
            ?: throw IllegalStateException("Повреждённые данные файла в ZIP-архиве")
        val lfhPos = entry.localHeaderOffset
        if (lfhPos < 0L || lfhPos + 30L > zipSize || getU32LE(zipPtr, lfhPos) != 0x04034B50u) {
            throw IllegalStateException("Повреждённый заголовок файла в ZIP-архиве")
        }
        val localNameLen = getU16LE(zipPtr, lfhPos + 26L)
        val localExtraLen = getU16LE(zipPtr, lfhPos + 28L)
        val dataStart = lfhPos + 30L + localNameLen.toLong() + localExtraLen.toLong()
        if (entry.compressedSize < 0L || dataStart < 0L || dataStart + entry.compressedSize > zipSize) {
            throw IllegalStateException("Повреждённые данные файла в ZIP-архиве")
        }

        val limit = minOf(maxEntryBytes, maxTotalRemaining)
        if (entry.uncompressedSize > maxEntryBytes) {
            throw IllegalStateException("Файл в архиве превышает допустимый размер")
        }
        if (entry.uncompressedSize > maxTotalRemaining) {
            throw IllegalStateException("Распакованный архив превышает допустимый размер")
        }

        return when (entry.compressionMethod) {
            0 -> {
                if (entry.compressedSize > limit) {
                    throw IllegalStateException("Файл в архиве превышает допустимый размер")
                }
                val size = entry.compressedSize.toInt()
                if (size == 0) return ByteArray(0)
                val out = ByteArray(size)
                out.usePinned { pinned ->
                    memcpy(pinned.addressOf(0), zipPtr + dataStart, size.toULong())
                }
                out
            }
            8 -> inflateRawDeflate(zipPtr, dataStart, entry.compressedSize, maxEntryBytes, maxTotalRemaining)
            else -> throw IllegalStateException("Неподдерживаемый метод сжатия ZIP (${entry.compressionMethod})")
        }
    }

    private fun inflateRawDeflate(
        src: CPointer<UByteVar>,
        offset: Long,
        length: Long,
        maxEntryBytes: Long,
        maxTotalRemaining: Long,
    ): ByteArray {
        if (length == 0L) return ByteArray(0)
        if (length > UInt.MAX_VALUE.toLong()) {
            throw IllegalStateException("Файл в архиве превышает допустимый размер")
        }
        return memScoped {
            val stream = alloc<z_stream>()
            val initRc = inflateInit2_(
                strm = stream.ptr,
                windowBits = -15,
                version = ZLIB_VERSION,
                stream_size = sizeOf<z_stream>().toInt(),
            )
            if (initRc != Z_OK) {
                throw IllegalStateException("Ошибка инициализации распаковки ZIP")
            }
            try {
                val chunks = ArrayList<ByteArray>()
                var totalOut = 0L
                val outBuf = ByteArray(65_536)
                stream.next_in = (src + offset)?.reinterpret()
                stream.avail_in = length.toUInt()
                outBuf.usePinned { outPin ->
                    while (true) {
                        stream.next_out = outPin.addressOf(0).reinterpret()
                        stream.avail_out = outBuf.size.toUInt()
                        val rc = inflate(stream.ptr, Z_NO_FLUSH)
                        val produced = outBuf.size - stream.avail_out.toInt()
                        if (produced > 0) {
                            totalOut += produced.toLong()
                            if (totalOut > maxEntryBytes) {
                                throw IllegalStateException("Файл в архиве превышает допустимый размер")
                            }
                            if (totalOut > maxTotalRemaining) {
                                throw IllegalStateException("Распакованный архив превышает допустимый размер")
                            }
                            chunks += outBuf.copyOf(produced)
                        }
                        if (rc == Z_STREAM_END) break
                        if (rc != Z_OK) {
                            throw IllegalStateException("Повреждённый сжатый файл в ZIP-архиве")
                        }
                        if (produced == 0 && stream.avail_in == 0u) {
                            throw IllegalStateException("Неполный сжатый файл в ZIP-архиве")
                        }
                    }
                }
                val result = ByteArray(totalOut.toInt())
                var cursor = 0
                for (chunk in chunks) {
                    chunk.copyInto(result, cursor)
                    cursor += chunk.size
                }
                result
            } finally {
                inflateEnd(stream.ptr)
            }
        }
    }

    private fun collectAudioFiles(base: String): List<Pair<String, String>> {
        val fm = NSFileManager.defaultManager
        val dir = tracksDirPath(base)
        val items = fm.contentsOfDirectoryAtPath(dir, error = null) ?: return emptyList()
        val result = ArrayList<Pair<String, String>>()
        items.forEach { raw ->
            val name = raw as? String ?: return@forEach
            val dot = name.lastIndexOf('.')
            if (dot > 0 && name.substring(dot + 1).lowercase() in ALLOWED_AUDIO_EXTS) {
                val fullPath = "$dir/$name"
                if (fm.fileExistsAtPath(fullPath)) {
                    result += name to fullPath
                }
            }
        }
        return result.sortedBy { it.first }
    }

    private fun ensureDirectory(path: String) {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) {
            fm.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
    }

    private fun resolveFilePath(path: String): String? =
        if (path.startsWith("file://")) NSURL.URLWithString(path)?.path else path

    private fun fileSize(path: String): Long {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
        return (attrs?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
    }

    private fun readFileBytes(path: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val len = data.length.toInt()
        if (len <= 0) return ByteArray(0)
        val out = ByteArray(len)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), data.bytes, data.length)
        }
        return out
    }

    private fun readFilePrefix(path: String, maxLen: Int): ByteArray? {
        if (maxLen <= 0) return null
        val handle = NSFileHandle.fileHandleForReadingAtPath(path) ?: return null
        try {
            return autoreleasepool {
                val data = handle.readDataOfLength(maxLen.toULong())
                val len = minOf(data.length.toInt(), maxLen)
                if (len <= 0) return@autoreleasepool null
                val bytesPtr = data.bytes ?: return@autoreleasepool null
                val out = ByteArray(len)
                out.usePinned { pinned ->
                    memcpy(pinned.addressOf(0), bytesPtr, len.toULong())
                }
                out
            }
        } finally {
            handle.closeFile()
        }
    }

    private fun writeBytesAtomic(path: String, bytes: ByteArray): Boolean {
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        return data.writeToFile(path, atomically = true)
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

    private fun sanitizeTrackId(id: String): String =
        id.trim()
            .replace(':', '_')
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }

    private fun normalizeZipEntryName(raw: String): String? {
        val cleaned = raw.replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty() || cleaned.contains("..")) return null
        return cleaned
    }

    private val crcTable: UIntArray by lazy {
        UIntArray(256) { n ->
            var c = n.toUInt()
            repeat(8) {
                c = if ((c and 1u) != 0u) (0xEDB88320u xor (c shr 1)) else (c shr 1)
            }
            c
        }
    }

    private fun computeCrc32(bytes: ByteArray): UInt {
        var crc = 0xFFFFFFFFu
        val table = crcTable
        for (b in bytes) {
            val idx = ((crc xor (b.toInt() and 0xFF).toUInt()) and 0xFFu).toInt()
            crc = table[idx] xor (crc shr 8)
        }
        return crc xor 0xFFFFFFFFu
    }

    private fun putU16LE(buf: ByteArray, offset: Int, value: UInt) {
        buf[offset] = (value and 0xFFu).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFFu).toByte()
    }

    private fun putU32LE(buf: ByteArray, offset: Int, value: UInt) {
        buf[offset] = (value and 0xFFu).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFFu).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFFu).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFFu).toByte()
    }

    private fun getU16LE(ptr: CPointer<UByteVar>, offset: Long): Int =
        ptr[offset].toInt() or (ptr[offset + 1L].toInt() shl 8)

    private fun getU32LE(ptr: CPointer<UByteVar>, offset: Long): UInt =
        ptr[offset].toUInt() or
            (ptr[offset + 1L].toUInt() shl 8) or
            (ptr[offset + 2L].toUInt() shl 16) or
            (ptr[offset + 3L].toUInt() shl 24)
}
