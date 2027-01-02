package com.yawave.app.network

data class BackgroundFileDownloadResult(
    val success: Boolean,
    val statusCode: Int,
    val errorMessage: String?,
)

data class DownloadedFileInspection(
    val sizeBytes: Long,
    val magicPrefix: ByteArray,
)

expect object PlatformBackgroundFileDownloader {
    val isAvailable: Boolean

    suspend fun downloadToFile(
        taskKey: String,
        url: String,
        headers: Map<String, String>,
        destinationPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): BackgroundFileDownloadResult

    fun inspectFile(path: String, maxPrefixBytes: Int = 64): DownloadedFileInspection?
}
