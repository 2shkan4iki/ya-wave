package com.yawave.app.ai

import com.yawave.app.desktopConfigDir

actual object PlatformAiStorage {
    actual fun modelsRootDirPath(): String =
        desktopConfigDir().resolve("models").toAbsolutePath().toString()

    actual fun aiCacheRootDirPath(): String =
        desktopConfigDir().resolve("ai-cache").toAbsolutePath().toString()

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
