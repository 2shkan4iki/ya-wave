package com.yawave.app.sync.guest

import com.yawave.app.sync.transport.createLocalLanHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class SyncTrackAuthException(message: String) : IllegalStateException(message)

class SyncTrackDownloadException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

class LocalTrackFetcher(
    httpClient: HttpClient? = null,
    private val ownsHttpClient: Boolean = httpClient == null,
) {
    private val resolvedClient: HttpClient = httpClient ?: createLocalLanHttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        }
    }
    private data class ContentRangeHeader(
        val start: Long,
        val endInclusive: Long,
        val total: Long?,
    )

    suspend fun fetchTrack(
        hostIp: String,
        port: Int,
        transferPath: String,
        sessionId: String,
        trackId: String,
        extension: String,
        expectedSizeBytes: Long = -1L,
        authToken: String? = null,
        onProgress: (Float) -> Unit = {},
    ): String {
        val targetPath = SyncTempCache.createSessionTrackPath(
            sessionId = sessionId,
            trackId = trackId,
            extension = extension,
        )
        var existingSize = if (SyncTempCache.exists(targetPath)) SyncTempCache.fileSize(targetPath) else 0L
        if (expectedSizeBytes > 0L && existingSize == expectedSizeBytes) {
            onProgress(1f)
            return targetPath
        }
        if (expectedSizeBytes > 0L && existingSize > expectedSizeBytes) {
            SyncTempCache.delete(targetPath)
            existingSize = 0L
        }

        val normalizedTransferPath = if (transferPath.startsWith('/')) transferPath else "/$transferPath"
        val formattedHost = if (hostIp.contains(':') && !hostIp.startsWith('[')) "[$hostIp]" else hostIp
        val url = "http://$formattedHost:$port$normalizedTransferPath"

        var totalBytes = expectedSizeBytes.takeIf { it > 0L } ?: -1L
        var completedBy416 = false

        resolvedClient.prepareGet(url) {
            header(HttpHeaders.AcceptEncoding, "identity")
            if (!authToken.isNullOrBlank()) {
                header("X-Sync-Token", authToken)
            }
            if (existingSize > 0L) {
                header(HttpHeaders.Range, "bytes=$existingSize-")
            }
        }.execute { response ->
            when (response.status) {
                HttpStatusCode.Unauthorized -> {
                    throw SyncTrackAuthException("Unauthorized (401) while downloading track $trackId from host")
                }
                HttpStatusCode.NotFound -> {
                    throw SyncTrackDownloadException("Track $trackId not found on host (404)")
                }
                HttpStatusCode.RequestedRangeNotSatisfiable -> {
                    if (existingSize > 0L && expectedSizeBytes > 0L && existingSize >= expectedSizeBytes) {
                        completedBy416 = true
                        return@execute
                    }
                    SyncTempCache.delete(targetPath)
                    throw SyncTrackDownloadException("Server rejected range resume (416) for track $trackId")
                }
                HttpStatusCode.OK, HttpStatusCode.PartialContent -> Unit
                else -> {
                    throw SyncTrackDownloadException(
                        "Unexpected HTTP ${response.status.value} while downloading track $trackId",
                    )
                }
            }

            var writeOffset: Long
            if (existingSize > 0L && response.status == HttpStatusCode.PartialContent) {
                val range = parseContentRange(response.headers[HttpHeaders.ContentRange])
                if (range != null) {
                    if (range.start != existingSize) {
                        SyncTempCache.delete(targetPath)
                        throw SyncTrackDownloadException(
                            "Content-Range start mismatch for $trackId: ${range.start} != $existingSize",
                        )
                    }
                    if (range.total != null && totalBytes > 0L && range.total != totalBytes) {
                        SyncTempCache.delete(targetPath)
                        throw SyncTrackDownloadException(
                            "Content-Range total mismatch for $trackId: ${range.total} != $totalBytes",
                        )
                    }
                    if (totalBytes <= 0L && range.total != null && range.total > 0L) {
                        totalBytes = range.total
                    }
                } else if (totalBytes <= 0L) {
                    response.contentLength()?.takeIf { it > 0L }?.let { remaining ->
                        totalBytes = existingSize + remaining
                    }
                }
                writeOffset = existingSize
            } else {
                if (existingSize > 0L) {
                    SyncTempCache.delete(targetPath)
                }
                writeOffset = 0L
                val responseLength = response.contentLength()?.takeIf { it > 0L }
                if (responseLength != null) {
                    totalBytes = responseLength
                }
            }

            var lastReportedPercent = -1
            if (totalBytes > 0L && writeOffset > 0L) {
                val fraction = (writeOffset.toFloat() / totalBytes).coerceIn(0f, 1f)
                lastReportedPercent = (fraction * 100f).toInt()
                onProgress(fraction)
            }

            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_CHUNK_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) break
                if (read == 0) {
                    if (channel.isClosedForRead) break
                    continue
                }
                SyncTempCache.writeChunk(targetPath, writeOffset, buffer, read)
                writeOffset += read
                if (totalBytes > 0L) {
                    val fraction = (writeOffset.toFloat() / totalBytes).coerceIn(0f, 1f)
                    val percent = (fraction * 100f).toInt()
                    if (percent != lastReportedPercent) {
                        lastReportedPercent = percent
                        onProgress(fraction)
                    }
                }
            }

            if (totalBytes > 0L && writeOffset != totalBytes) {
                throw SyncTrackDownloadException(
                    "Incomplete track download for $trackId: $writeOffset/$totalBytes bytes",
                )
            }
            if (writeOffset <= 0L && totalBytes != 0L) {
                throw SyncTrackDownloadException("Downloaded track $trackId is empty")
            }
        }

        if (completedBy416) {
            onProgress(1f)
            return targetPath
        }
        onProgress(1f)
        return targetPath
    }

    fun close() {
        if (ownsHttpClient) {
            resolvedClient.close()
        }
    }

    private fun parseContentRange(headerValue: String?): ContentRangeHeader? {
        if (headerValue.isNullOrBlank()) return null
        val match = CONTENT_RANGE_REGEX.matchEntire(headerValue.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].takeUnless { it == "*" }?.toLongOrNull()
        return ContentRangeHeader(start = start, endInclusive = end, total = total)
    }

    companion object {
        private const val DOWNLOAD_CHUNK_SIZE = 32 * 1024
        private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
    }
}
