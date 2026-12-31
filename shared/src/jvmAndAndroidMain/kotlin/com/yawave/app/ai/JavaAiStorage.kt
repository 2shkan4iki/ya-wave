package com.yawave.app.ai

import com.yawave.app.lyrics.JavaLyricsStorage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal object JavaAiStorage {
    fun fileSize(path: String): Long = JavaLyricsStorage.fileSize(path)
    fun readTextFile(path: String): String? = JavaLyricsStorage.readTextFile(path)
    fun writeTextFile(path: String, content: String): Boolean = JavaLyricsStorage.writeTextFile(path, content)
    fun deletePath(path: String): Boolean = JavaLyricsStorage.deletePath(path)
    fun directorySizeBytes(dirPath: String): Long = JavaLyricsStorage.directorySizeBytes(dirPath)

    fun writeBinaryFile(path: String, bytes: ByteArray): Boolean = runCatching {
        val target = Path.of(path)
        target.parent?.let { Files.createDirectories(it) }
        val tmp = Path.of("$path.tmp")
        Files.write(tmp, bytes)
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)

    suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean = JavaLyricsStorage.downloadFile(url, destPath, onProgress)
}
