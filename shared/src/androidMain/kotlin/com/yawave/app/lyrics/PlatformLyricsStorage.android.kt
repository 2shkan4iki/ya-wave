package com.yawave.app.lyrics

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File

actual object PlatformLyricsStorage {
    actual fun modelDirPath(): String =
        File(PlatformAssetStorage.resolveConfigDir(), "models/tinyasr-en-ru-uk").absolutePath

    actual fun syncedCacheDirPath(): String =
        File(PlatformAssetStorage.resolveCacheDir(), "lyrics-sync-cache").absolutePath

    actual fun fileSize(path: String): Long = JavaLyricsStorage.fileSize(path)

    actual fun readTextFile(path: String): String? = JavaLyricsStorage.readTextFile(path)

    actual fun writeTextFile(path: String, content: String): Boolean = JavaLyricsStorage.writeTextFile(path, content)

    actual fun deletePath(path: String): Boolean = JavaLyricsStorage.deletePath(path)

    actual fun directorySizeBytes(dirPath: String): Long = JavaLyricsStorage.directorySizeBytes(dirPath)

    actual suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean = JavaLyricsStorage.downloadFile(url, destPath, onProgress)
}
