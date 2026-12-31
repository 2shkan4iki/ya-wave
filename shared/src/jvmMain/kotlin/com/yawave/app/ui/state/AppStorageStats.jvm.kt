package com.yawave.app.ui.state

import com.yawave.app.desktopConfigDir
import com.yawave.app.ui.shell.clearPlatformMediaCaches
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class StorageMeasure(
    val bytes: Long = 0L,
    val files: Int = 0,
) {
    operator fun plus(other: StorageMeasure): StorageMeasure = StorageMeasure(
        bytes = bytes + other.bytes,
        files = files + other.files,
    )
}

private fun defaultJvmConfigRoot(): File = desktopConfigDir().toFile()

private fun defaultJvmCacheRoot(): File {
    val home = System.getProperty("user.home").orEmpty()
    return File(home, ".cache/ya-wave")
}

private fun defaultJvmTmpRoot(): File =
    File(System.getProperty("java.io.tmpdir") ?: ".")

private fun isSymbolicLinkSafe(file: File): Boolean =
    runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)

private fun isReservePartFile(file: File): Boolean =
    file.isFile &&
        !isSymbolicLinkSafe(file) &&
        file.name.startsWith("yawave-reserve-") &&
        file.name.endsWith(".part")

private fun measureFile(file: File): StorageMeasure = runCatching {
    if (!file.exists() || !file.isFile || isSymbolicLinkSafe(file)) {
        StorageMeasure()
    } else {
        StorageMeasure(bytes = file.length().coerceAtLeast(0L), files = 1)
    }
}.getOrDefault(StorageMeasure())

private fun measureDirectory(dir: File): StorageMeasure = runCatching {
    if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir)) {
        return@runCatching StorageMeasure()
    }
    val children = dir.listFiles() ?: return@runCatching StorageMeasure()
    var total = StorageMeasure()
    for (child in children) {
        if (isSymbolicLinkSafe(child)) continue
        total += if (child.isDirectory) {
            measureDirectory(child)
        } else if (child.isFile) {
            StorageMeasure(bytes = child.length().coerceAtLeast(0L), files = 1)
        } else {
            StorageMeasure()
        }
    }
    total
}.getOrDefault(StorageMeasure())

private fun measureMatchingFiles(dir: File, predicate: (File) -> Boolean): StorageMeasure = runCatching {
    if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir)) {
        return@runCatching StorageMeasure()
    }
    val children = dir.listFiles() ?: return@runCatching StorageMeasure()
    var total = StorageMeasure()
    for (child in children) {
        if (predicate(child)) {
            total += measureFile(child)
        }
    }
    total
}.getOrDefault(StorageMeasure())

private fun deleteSingleFile(file: File): Long = runCatching {
    if (!file.exists()) return@runCatching 0L
    if (isSymbolicLinkSafe(file)) {
        file.delete()
        return@runCatching 0L
    }
    if (!file.isFile) return@runCatching 0L
    val size = file.length().coerceAtLeast(0L)
    if (file.delete()) size else 0L
}.getOrDefault(0L)

private fun deleteMatchingFiles(dir: File, predicate: (File) -> Boolean): Long = runCatching {
    if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir)) return@runCatching 0L
    val children = dir.listFiles() ?: return@runCatching 0L
    var freed = 0L
    for (child in children) {
        if (predicate(child)) {
            freed += deleteSingleFile(child)
        }
    }
    freed
}.getOrDefault(0L)

internal fun clearDirectoryContents(
    dir: File,
    skipTopLevel: (File) -> Boolean = { false },
): Long = runCatching {
    if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir)) return@runCatching 0L
    val children = dir.listFiles() ?: return@runCatching 0L
    var freed = 0L
    for (child in children) {
        if (skipTopLevel(child)) continue
        if (isSymbolicLinkSafe(child)) {
            runCatching { child.delete() }
        } else if (child.isDirectory) {
            freed += clearDirectoryContents(child)
            runCatching { child.delete() }
        } else if (child.isFile) {
            freed += deleteSingleFile(child)
        }
    }
    freed
}.getOrDefault(0L)

internal fun scanJvmStorageDirectories(
    configRoot: File,
    cacheRoot: File,
    tmpRoot: File,
): AppStorageBreakdown {
    val audio = measureDirectory(File(configRoot, "offline/tracks")) +
        measureDirectory(File(configRoot, "fckcensor")) +
        measureDirectory(File(tmpRoot, "yawave-sync")) +
        measureMatchingFiles(tmpRoot, ::isReservePartFile)

    val photos = measureDirectory(File(configRoot, "offline/artwork")) +
        measureDirectory(File(cacheRoot, "assets")) +
        measureDirectory(File(cacheRoot, "image_cache")) +
        measureDirectory(File(tmpRoot, "coil3_disk_cache"))

    val text = measureFile(File(configRoot, "offline/index.json")) +
        measureFile(File(configRoot, "offline/offline_collections.json")) +
        measureDirectory(File(configRoot, "offline-wave")) +
        measureFile(File(configRoot, "config.json")) +
        measureFile(File(configRoot, "errors.log"))

    val aiModels = measureDirectory(File(configRoot, "models"))

    val other = measureDirectory(File(tmpRoot, "yawave-updates"))

    return AppStorageBreakdown(
        audioBytes = audio.bytes,
        audioFileCount = audio.files,
        photoBytes = photos.bytes,
        photoFileCount = photos.files,
        textBytes = text.bytes,
        textFileCount = text.files,
        otherBytes = other.bytes,
        otherFileCount = other.files,
        scanned = true,
        loading = false,
        aiModelBytes = aiModels.bytes,
        aiModelFileCount = aiModels.files,
    )
}

internal fun clearJvmAudioTempCaches(tmpRoot: File): Long =
    clearDirectoryContents(File(tmpRoot, "yawave-sync")) +
        deleteMatchingFiles(tmpRoot, ::isReservePartFile)

internal fun clearJvmPhotoCaches(cacheRoot: File, tmpRoot: File): Long =
    clearDirectoryContents(File(cacheRoot, "assets")) +
        clearDirectoryContents(File(cacheRoot, "image_cache")) +
        clearDirectoryContents(File(tmpRoot, "coil3_disk_cache"))

internal fun clearJvmTextAndLogCaches(configRoot: File): Long =
    clearDirectoryContents(
        File(configRoot, "offline-wave"),
        skipTopLevel = { it.name == "reactions" },
    ) +
        deleteSingleFile(File(configRoot, "errors.log"))

internal fun clearJvmOtherCaches(tmpRoot: File): Long =
    clearDirectoryContents(File(tmpRoot, "yawave-updates"))

internal fun clearJvmAiModelFiles(configRoot: File): Long =
    clearDirectoryContents(File(configRoot, "models"))

actual suspend fun scanAppStorageBreakdown(accountUid: String): AppStorageBreakdown =
    withContext(Dispatchers.IO) {
        scanJvmStorageDirectories(
            configRoot = defaultJvmConfigRoot(),
            cacheRoot = defaultJvmCacheRoot(),
            tmpRoot = defaultJvmTmpRoot(),
        )
    }

actual suspend fun clearPlatformAudioTempCaches(): Long =
    withContext(Dispatchers.IO) {
        clearJvmAudioTempCaches(defaultJvmTmpRoot())
    }

actual suspend fun clearPlatformPhotoCaches(): Long =
    withContext(Dispatchers.IO) {
        val freed = clearJvmPhotoCaches(
            cacheRoot = defaultJvmCacheRoot(),
            tmpRoot = defaultJvmTmpRoot(),
        )
        runCatching { clearPlatformMediaCaches() }
        freed
    }

actual suspend fun clearPlatformTextAndLogCaches(): Long =
    withContext(Dispatchers.IO) {
        clearJvmTextAndLogCaches(defaultJvmConfigRoot())
    }

actual suspend fun clearPlatformOtherCaches(): Long =
    withContext(Dispatchers.IO) {
        clearJvmOtherCaches(defaultJvmTmpRoot())
    }

actual suspend fun clearPlatformAiModelFiles(): Long =
    withContext(Dispatchers.IO) {
        clearJvmAiModelFiles(defaultJvmConfigRoot())
    }
