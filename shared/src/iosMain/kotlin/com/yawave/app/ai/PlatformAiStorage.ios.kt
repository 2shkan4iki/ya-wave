@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.ai

import com.yawave.app.lyrics.PlatformLyricsStorage
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite

actual object PlatformAiStorage {
    private fun resolveSubdir(searchDir: ULong, subPath: String, excludeFromBackup: Boolean): String {
        val base = NSSearchPathForDirectoriesInDomains(searchDir, NSUserDomainMask, true)
            .firstOrNull() as? String ?: "/tmp"
        val dir = "$base/$subPath"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        if (excludeFromBackup) {
            runCatching {
                val url = NSURL.fileURLWithPath(dir)
                url.setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
            }
        }
        return dir
    }

    actual fun modelsRootDirPath(): String =
        resolveSubdir(NSApplicationSupportDirectory, "ya-wave/models", excludeFromBackup = true)

    actual fun aiCacheRootDirPath(): String =
        resolveSubdir(NSCachesDirectory, "ya-wave-ai-cache", excludeFromBackup = true)

    actual fun fileSize(path: String): Long = PlatformLyricsStorage.fileSize(path)
    actual fun readTextFile(path: String): String? = PlatformLyricsStorage.readTextFile(path)
    actual fun writeTextFile(path: String, content: String): Boolean = PlatformLyricsStorage.writeTextFile(path, content)
    actual fun deletePath(path: String): Boolean = PlatformLyricsStorage.deletePath(path)
    actual fun directorySizeBytes(dirPath: String): Long = PlatformLyricsStorage.directorySizeBytes(dirPath)

    actual fun writeBinaryFile(path: String, bytes: ByteArray): Boolean = runCatching {
        val parent = path.substringBeforeLast('/', missingDelimiterValue = "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(
                path = parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        val tmp = "$path.tmp"
        var moved = false
        try {
            val f = fopen(tmp, "wb") ?: return false
            var closed = false
            try {
                if (bytes.isNotEmpty()) {
                    val written = bytes.usePinned { pinned ->
                        fwrite(pinned.addressOf(0), 1uL, bytes.size.toULong(), f)
                    }
                    if (written != bytes.size.toULong()) return false
                }
                if (fclose(f) != 0) return false
                closed = true
            } finally {
                if (!closed) runCatching { fclose(f) }
            }
            val fm = NSFileManager.defaultManager
            if (fm.fileExistsAtPath(path)) {
                fm.removeItemAtPath(path, error = null)
            }
            moved = fm.moveItemAtPath(tmp, toPath = path, error = null)
            moved
        } finally {
            if (!moved) {
                runCatching { NSFileManager.defaultManager.removeItemAtPath(tmp, error = null) }
            }
        }
    }.getOrDefault(false)

    actual suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean = PlatformLyricsStorage.downloadFile(url, destPath, onProgress)
}
