package com.yawave.app.network

import java.nio.file.Files
import java.nio.file.Paths

actual object PlatformBackgroundFileDownloader {
    actual val isAvailable: Boolean = false

    actual suspend fun downloadToFile(
        taskKey: String,
        url: String,
        headers: Map<String, String>,
        destinationPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): BackgroundFileDownloadResult = BackgroundFileDownloadResult(
        success = false,
        statusCode = 0,
        errorMessage = "Background URLSession downloader is not available on this platform",
    )

    actual fun inspectFile(path: String, maxPrefixBytes: Int): DownloadedFileInspection? {
        val filePath = Paths.get(path)
        if (!Files.isRegularFile(filePath)) return null
        val sizeBytes = runCatching { Files.size(filePath) }.getOrDefault(0L)
        if (sizeBytes <= 0L) return null
        val maxLen = maxPrefixBytes.coerceAtLeast(0).coerceAtMost(sizeBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (maxLen == 0) {
            return DownloadedFileInspection(sizeBytes = sizeBytes, magicPrefix = ByteArray(0))
        }
        val buf = ByteArray(maxLen)
        val readLen = runCatching {
            Files.newInputStream(filePath).use { input ->
                var total = 0
                while (total < maxLen) {
                    val n = input.read(buf, total, maxLen - total)
                    if (n <= 0) break
                    total += n
                }
                total
            }
        }.getOrDefault(0)
        val prefix = if (readLen == buf.size) buf else buf.copyOf(readLen)
        return DownloadedFileInspection(sizeBytes = sizeBytes, magicPrefix = prefix)
    }
}
