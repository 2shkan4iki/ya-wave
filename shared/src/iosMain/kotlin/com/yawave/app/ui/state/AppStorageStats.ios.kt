@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.ui.state

import com.yawave.app.ui.shell.clearPlatformMediaCaches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask

private data class IosStorageMeasure(
    val bytes: Long = 0L,
    val files: Int = 0,
) {
    operator fun plus(other: IosStorageMeasure): IosStorageMeasure = IosStorageMeasure(
        bytes = bytes + other.bytes,
        files = files + other.files,
    )
}

private fun iosSearchDir(directory: NSSearchPathDirectory): String? =
    (NSSearchPathForDirectoriesInDomains(directory, NSUserDomainMask, true)
        .firstOrNull() as? String)
        ?.trimEnd('/')

private fun iosTempDir(): String =
    NSTemporaryDirectory().trimEnd('/')

private fun isReservePartName(name: String): Boolean =
    name.startsWith("yawave-reserve-") && name.endsWith(".part")

private fun isAnimatedTempName(name: String): Boolean =
    name.startsWith("yw_anim_")

private fun measureFile(path: String): IosStorageMeasure = runCatching {
    val fm = NSFileManager.defaultManager
    val attrs = fm.attributesOfItemAtPath(path, error = null) ?: return@runCatching IosStorageMeasure()
    if ((attrs[NSFileType] as? String) != NSFileTypeRegular) return@runCatching IosStorageMeasure()
    val size = (attrs[NSFileSize] as? NSNumber)?.longLongValue?.coerceAtLeast(0L) ?: 0L
    IosStorageMeasure(bytes = size, files = 1)
}.getOrDefault(IosStorageMeasure())

private fun measureDirectory(path: String): IosStorageMeasure = runCatching {
    val fm = NSFileManager.defaultManager
    val dirAttrs = fm.attributesOfItemAtPath(path, error = null) ?: return@runCatching IosStorageMeasure()
    if ((dirAttrs[NSFileType] as? String) != NSFileTypeDirectory) return@runCatching IosStorageMeasure()
    val names = fm.contentsOfDirectoryAtPath(path, error = null)
        ?.mapNotNull { it as? String }
        .orEmpty()
    var total = IosStorageMeasure()
    for (name in names) {
        val childPath = "$path/$name"
        val attrs = fm.attributesOfItemAtPath(childPath, error = null) ?: continue
        when (attrs[NSFileType] as? String) {
            NSFileTypeDirectory -> total += measureDirectory(childPath)
            NSFileTypeRegular -> {
                val size = (attrs[NSFileSize] as? NSNumber)?.longLongValue?.coerceAtLeast(0L) ?: 0L
                total += IosStorageMeasure(bytes = size, files = 1)
            }
        }
    }
    total
}.getOrDefault(IosStorageMeasure())

private fun measureMatchingFiles(dir: String, predicate: (String) -> Boolean): IosStorageMeasure = runCatching {
    val fm = NSFileManager.defaultManager
    val names = fm.contentsOfDirectoryAtPath(dir, error = null)
        ?.mapNotNull { it as? String }
        .orEmpty()
    var total = IosStorageMeasure()
    for (name in names) {
        if (predicate(name)) {
            total += measureFile("$dir/$name")
        }
    }
    total
}.getOrDefault(IosStorageMeasure())

private fun clearDirectoryContents(
    path: String,
    skipTopLevel: (String) -> Boolean = { false },
): Long = runCatching {
    val fm = NSFileManager.defaultManager
    val dirAttrs = fm.attributesOfItemAtPath(path, error = null) ?: return@runCatching 0L
    if ((dirAttrs[NSFileType] as? String) != NSFileTypeDirectory) return@runCatching 0L
    val names = fm.contentsOfDirectoryAtPath(path, error = null)
        ?.mapNotNull { it as? String }
        .orEmpty()
    var freed = 0L
    for (name in names) {
        if (skipTopLevel(name)) continue
        val childPath = "$path/$name"
        val measure = when ((fm.attributesOfItemAtPath(childPath, error = null)?.get(NSFileType)) as? String) {
            NSFileTypeDirectory -> measureDirectory(childPath)
            NSFileTypeRegular -> measureFile(childPath)
            else -> IosStorageMeasure()
        }
        if (fm.removeItemAtPath(childPath, error = null)) {
            freed += measure.bytes
        }
    }
    freed
}.getOrDefault(0L)

private fun clearMatchingFiles(dir: String, predicate: (String) -> Boolean): Long = runCatching {
    val fm = NSFileManager.defaultManager
    val names = fm.contentsOfDirectoryAtPath(dir, error = null)
        ?.mapNotNull { it as? String }
        .orEmpty()
    var freed = 0L
    for (name in names) {
        if (!predicate(name)) continue
        val childPath = "$dir/$name"
        val measure = measureFile(childPath)
        if (measure.files > 0 && fm.removeItemAtPath(childPath, error = null)) {
            freed += measure.bytes
        }
    }
    freed
}.getOrDefault(0L)

actual suspend fun scanAppStorageBreakdown(accountUid: String): AppStorageBreakdown =
    withContext(Dispatchers.IO) {
        val docs = iosSearchDir(NSDocumentDirectory)
        val caches = iosSearchDir(NSCachesDirectory)
        val appSupport = iosSearchDir(NSApplicationSupportDirectory)
        val tmp = iosTempDir()

        var audio = IosStorageMeasure()
        var photos = IosStorageMeasure()
        var text = IosStorageMeasure()
        var aiModels = IosStorageMeasure()

        if (docs != null) {
            val offlineBase = "$docs/ya-wave/offline"
            audio += measureDirectory("$offlineBase/tracks")
            photos += measureDirectory("$offlineBase/artwork")
            text += measureFile("$offlineBase/index.json")
            text += measureFile("$offlineBase/offline_collections.json")
        }

        if (caches != null) {
            audio += measureDirectory("$caches/ya-wave-stream-cache")
            audio += measureDirectory("$caches/ya-wave-dj-analyze")
            photos += measureDirectory("$caches/ya-wave-assets")
            photos += measureDirectory("$caches/ya-wave-animated-artwork")
            photos += measureDirectory("$caches/ya-wave-nowplaying-covers")
        }

        if (appSupport != null) {
            text += measureDirectory("$appSupport/ya-wave/offline-wave")
            aiModels += measureDirectory("$appSupport/ya-wave/models")
        }

        if (tmp.isNotEmpty()) {
            audio += measureDirectory("$tmp/yawave-sync")
            audio += measureMatchingFiles(tmp, ::isReservePartName)
            photos += measureMatchingFiles(tmp, ::isAnimatedTempName)
        }

        AppStorageBreakdown(
            audioBytes = audio.bytes,
            audioFileCount = audio.files,
            photoBytes = photos.bytes,
            photoFileCount = photos.files,
            textBytes = text.bytes,
            textFileCount = text.files,
            otherBytes = 0L,
            otherFileCount = 0,
            scanned = true,
            loading = false,
            aiModelBytes = aiModels.bytes,
            aiModelFileCount = aiModels.files,
        )
    }

actual suspend fun clearPlatformAudioTempCaches(): Long =
    withContext(Dispatchers.IO) {
        val caches = iosSearchDir(NSCachesDirectory)
        val tmp = iosTempDir()
        var freed = 0L
        if (caches != null) {
            freed += clearDirectoryContents("$caches/ya-wave-stream-cache")
            freed += clearDirectoryContents("$caches/ya-wave-dj-analyze")
        }
        if (tmp.isNotEmpty()) {
            freed += clearDirectoryContents("$tmp/yawave-sync")
            freed += clearMatchingFiles(tmp, ::isReservePartName)
        }
        freed
    }

actual suspend fun clearPlatformPhotoCaches(): Long =
    withContext(Dispatchers.IO) {
        val caches = iosSearchDir(NSCachesDirectory)
        val tmp = iosTempDir()
        var freed = 0L
        if (caches != null) {
            freed += clearDirectoryContents("$caches/ya-wave-assets")
        }
        if (tmp.isNotEmpty()) {
            freed += clearMatchingFiles(tmp, ::isAnimatedTempName)
        }
        val mediaCacheBefore = if (caches != null) {
            measureDirectory("$caches/ya-wave-animated-artwork").bytes +
                measureDirectory("$caches/ya-wave-nowplaying-covers").bytes
        } else {
            0L
        }
        runCatching { clearPlatformMediaCaches() }
        val mediaCacheAfter = if (caches != null) {
            measureDirectory("$caches/ya-wave-animated-artwork").bytes +
                measureDirectory("$caches/ya-wave-nowplaying-covers").bytes
        } else {
            0L
        }
        freed + (mediaCacheBefore - mediaCacheAfter).coerceAtLeast(0L)
    }

actual suspend fun clearPlatformTextAndLogCaches(): Long =
    withContext(Dispatchers.IO) {
        val appSupport = iosSearchDir(NSApplicationSupportDirectory) ?: return@withContext 0L
        clearDirectoryContents(
            "$appSupport/ya-wave/offline-wave",
            skipTopLevel = { it == "reactions" },
        )
    }

actual suspend fun clearPlatformOtherCaches(): Long = 0L

actual suspend fun clearPlatformAiModelFiles(): Long =
    withContext(Dispatchers.IO) {
        val appSupport = iosSearchDir(NSApplicationSupportDirectory) ?: return@withContext 0L
        clearDirectoryContents("$appSupport/ya-wave/models")
    }
