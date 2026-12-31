package com.yawave.app.ai

/**
 * Storage root & binary/text file helpers shared by all on-device AI models and caches.
 */
expect object PlatformAiStorage {
    fun modelsRootDirPath(): String
    fun aiCacheRootDirPath(): String
    fun fileSize(path: String): Long
    fun readTextFile(path: String): String?
    fun writeTextFile(path: String, content: String): Boolean
    fun writeBinaryFile(path: String, bytes: ByteArray): Boolean
    fun deletePath(path: String): Boolean
    fun directorySizeBytes(dirPath: String): Long
    suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean
}
