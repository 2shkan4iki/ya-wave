package com.yawave.app.ai

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File

actual object PlatformAiStorage {
    actual fun modelsRootDirPath(): String =
        File(PlatformAssetStorage.resolveConfigDir(), "models").absolutePath

    actual fun aiCacheRootDirPath(): String =
        File(PlatformAssetStorage.resolveCacheDir(), "ai-cache").absolutePath

    actual fun fileSize(path: String): Long = JavaAiStorage.fileSize(path)
    actual fun readTextFile(path: String): String? = JavaAiStorage.readTextFile(path)
    actual fun writeTextFile(path: String, content: String): Boolean = JavaAiStorage.writeTextFile(path, content)
    actual fun writeBinaryFile(path: String, bytes: ByteArray): Boolean = JavaAiStorage.writeBinaryFile(path, bytes)
    actual fun deletePath(path: String): Boolean = JavaAiStorage.deletePath(path)
    actual fun directorySizeBytes(dirPath: String): Long = JavaAiStorage.directorySizeBytes(dirPath)
    actual suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean = JavaAiStorage.downloadFile(url, destPath, onProgress)
}
