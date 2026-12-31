package com.yawave.app.ui.state

import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.trimAndroidMemoryCaches
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AndroidStorageMeasure(
    val bytes: Long = 0L,
    val files: Int = 0,
) {
    operator fun plus(other: AndroidStorageMeasure): AndroidStorageMeasure = AndroidStorageMeasure(
        bytes = bytes + other.bytes,
        files = files + other.files,
    )
}

private fun isSymbolicLinkSafe(file: File): Boolean =
    runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)

private fun isAndroidReservePartFile(file: File): Boolean =
    file.isFile &&
        !isSymbolicLinkSafe(file) &&
        file.name.startsWith("reserve-") &&
        file.name.endsWith(".part")

private fun measureFile(file: File): AndroidStorageMeasure = runCatching {
    if (!file.exists() || !file.isFile || isSymbolicLinkSafe(file)) {
        AndroidStorageMeasure()
    } else {
        AndroidStorageMeasure(bytes = file.length().coerceAtLeast(0L), files = 1)
    }
}.getOrDefault(AndroidStorageMeasure())

private fun measureDirectory(
    dir: File,
    skipTopLevel: (File) -> Boolean = { false },
): AndroidStorageMeasure = runCatching {
    if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir)) {
        return@runCatching AndroidStorageMeasure()
    }
    val children = dir.listFiles() ?: return@runCatching AndroidStorageMeasure()
    var total = AndroidStorageMeasure()
    for (child in children) {
        if (isSymbolicLinkSafe(child) || skipTopLevel(child)) continue
        total += if (child.isDirectory) {
            measureDirectory(child)
        } else if (child.isFile) {
            AndroidStorageMeasure(bytes = child.length().coerceAtLeast(0L), files = 1)
        } else {
            AndroidStorageMeasure()
        }
    }
    total
}.getOrDefault(AndroidStorageMeasure())

private fun measureMatchingFiles(dir: File, predicate: (File) -> Boolean): AndroidStorageMeasure = runCatching {
    if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir)) {
        return@runCatching AndroidStorageMeasure()
    }
    val children = dir.listFiles() ?: return@runCatching AndroidStorageMeasure()
    var total = AndroidStorageMeasure()
    for (child in children) {
        if (predicate(child)) {
            total += measureFile(child)
        }
    }
    total
}.getOrDefault(AndroidStorageMeasure())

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

private fun clearDirectoryContents(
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

private fun isSkippedForPhotoCache(child: File): Boolean =
    (child.isDirectory && (child.name == "sfnt" || child.name == "ai-cache" || child.name == "lyrics-sync-cache")) ||
        isAndroidReservePartFile(child)

actual suspend fun scanAppStorageBreakdown(accountUid: String): AppStorageBreakdown =
    withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull()
            ?: return@withContext AppStorageBreakdown(scanned = true)
        val configRoot = File(ctx.filesDir, "ya-wave")
        val cacheRoot = ctx.cacheDir
        val assetsDir = File(cacheRoot, "ya-wave-assets")

        val audio = measureDirectory(File(configRoot, "offline/tracks")) +
            measureDirectory(File(configRoot, "dj-analyze-cache")) +
            measureDirectory(File(cacheRoot, "ya-wave-sync")) +
            measureMatchingFiles(assetsDir, ::isAndroidReservePartFile)

        val photos = measureDirectory(File(configRoot, "offline/artwork")) +
            measureDirectory(assetsDir, ::isSkippedForPhotoCache) +
            measureDirectory(File(cacheRoot, "image_cache")) +
            measureDirectory(File(cacheRoot, "coil3_disk_cache")) +
            measureDirectory(File(cacheRoot, "widget_cache"))

        val text = measureFile(File(configRoot, "offline/index.json")) +
            measureFile(File(configRoot, "offline/offline_collections.json")) +
            measureDirectory(File(configRoot, "offline-wave")) +
            measureFile(File(configRoot, "config.json"))

        val aiModels = measureDirectory(File(configRoot, "models"))

        val other = measureDirectory(File(cacheRoot, "updates"))

        AppStorageBreakdown(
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

actual suspend fun clearPlatformAudioTempCaches(): Long =
    withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull() ?: return@withContext 0L
        val configRoot = File(ctx.filesDir, "ya-wave")
        val cacheRoot = ctx.cacheDir
        val assetsDir = File(cacheRoot, "ya-wave-assets")
        clearDirectoryContents(File(configRoot, "dj-analyze-cache")) +
            clearDirectoryContents(File(cacheRoot, "ya-wave-sync")) +
            deleteMatchingFiles(assetsDir, ::isAndroidReservePartFile)
    }

actual suspend fun clearPlatformPhotoCaches(): Long =
    withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull() ?: return@withContext 0L
        val cacheRoot = ctx.cacheDir
        val assetsDir = File(cacheRoot, "ya-wave-assets")
        val freed = clearDirectoryContents(assetsDir, ::isSkippedForPhotoCache) +
            clearDirectoryContents(File(cacheRoot, "image_cache")) +
            clearDirectoryContents(File(cacheRoot, "coil3_disk_cache")) +
            clearDirectoryContents(File(cacheRoot, "widget_cache"))
        runCatching { trimAndroidMemoryCaches(ctx) }
        freed
    }

actual suspend fun clearPlatformTextAndLogCaches(): Long =
    withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull() ?: return@withContext 0L
        val configRoot = File(ctx.filesDir, "ya-wave")
        clearDirectoryContents(
            File(configRoot, "offline-wave"),
            skipTopLevel = { it.name == "reactions" },
        )
    }

actual suspend fun clearPlatformOtherCaches(): Long =
    withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull() ?: return@withContext 0L
        clearDirectoryContents(File(ctx.cacheDir, "updates"))
    }

actual suspend fun clearPlatformAiModelFiles(): Long =
    withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull() ?: return@withContext 0L
        val configRoot = File(ctx.filesDir, "ya-wave")
        clearDirectoryContents(File(configRoot, "models"))
    }
