package com.yawave.app.lyrics

expect object PlatformLyricsStorage {
    fun modelDirPath(): String
    fun syncedCacheDirPath(): String
    fun fileSize(path: String): Long
    fun readTextFile(path: String): String?
    fun writeTextFile(path: String, content: String): Boolean
    fun deletePath(path: String): Boolean
    fun directorySizeBytes(dirPath: String): Long
    suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean
}
