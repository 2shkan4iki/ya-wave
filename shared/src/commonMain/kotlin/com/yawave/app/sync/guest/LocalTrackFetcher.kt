package com.yawave.app.sync.guest

import com.yawave.app.sync.transport.createLocalLanHttpClient
import com.yawave.app.sync.transport.isLocalLanHost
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
        if (!isLocalLanHost(hostIp)) {
            throw SyncTrackDownloadException("Host address is not a local network address: $hostIp")
        }
        if (!isValidTransferPath(transferPath)) {
            throw SyncTrackDownloadException("Invalid transferPath for track $trackId")
        }
        if (expectedSizeBytes > MAX_TRACK_DOWNLOAD_BYTES) {
            throw SyncTrackDownloadException(
                "Track $trackId exceeds maximum allowed size ($expectedSizeBytes > $MAX_TRACK_DOWNLOAD_BYTES)",
            )
        }

        val targetPath = SyncTempCache.createSessionTrackPath(
            sessionId = sessionId,
            trackId = trackId,
            extension = extension,
        )
        var existingSize = if (SyncTempCache.exists(targetPath)) SyncTempCache.fileSize(targetPath) else 0L
        if (existingSize > MAX_TRACK_DOWNLOAD_BYTES) {
            SyncTempCache.delete(targetPath)
            existingSize = 0L
        }
        if (expectedSizeBytes > 0L && existingSize == expectedSizeBytes) {
            onProgress(1f)
            return targetPath
        }
        if (expectedSizeBytes > 0L && existingSize > expectedSizeBytes) {
            SyncTempCache.delete(targetPath)
            existingSize = 0L
        }

        val (sanitizedPath, extractedQueryToken) = stripTokenFromTransferPath(transferPath)
        val effectiveAuthToken = authToken?.takeIf { it.isNotBlank() } ?: extractedQueryToken
        val formattedHost = if (hostIp.contains(':') && !hostIp.startsWith('[')) "[$hostIp]" else hostIp
        val url = "http://$formattedHost:$port$sanitizedPath"

        var totalBytes = expectedSizeBytes.takeIf { it > 0L } ?: -1L
        var completedBy416 = false

        resolvedClient.prepareGet(url) {
            header(HttpHeaders.AcceptEncoding, "identity")
            if (!effectiveAuthToken.isNullOrBlank()) {
                header("X-Sync-Token", effectiveAuthToken)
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

            if (totalBytes > MAX_TRACK_DOWNLOAD_BYTES) {
                SyncTempCache.delete(targetPath)
                throw SyncTrackDownloadException(
                    "Track $trackId exceeds maximum allowed size ($totalBytes > $MAX_TRACK_DOWNLOAD_BYTES)",
                )
            }

            var lastReportedPercent = -1
            if (totalBytes > 0L && writeOffset > 0L) {
                val fraction = (writeOffset.toFloat() / totalBytes).coerceIn(0f, 1f)
                lastReportedPercent = (fraction * 100f).toInt()
                onProgress(fraction)
            }

            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_CHUNK_SIZE)
            var exceededLimit = false
            try {
                SyncTempCache.openWriter(targetPath, writeOffset).use { writer ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read < 0) break
                        if (read == 0) {
                            if (channel.isClosedForRead) break
                            continue
                        }
                        val nextOffset = writeOffset + read
                        if (nextOffset > MAX_TRACK_DOWNLOAD_BYTES ||
                            (expectedSizeBytes > 0L && nextOffset > expectedSizeBytes)
                        ) {
                            exceededLimit = true
                            throw SyncTrackDownloadException(
                                "Track $trackId download exceeded size limit (received=$nextOffset, expected=$expectedSizeBytes, max=$MAX_TRACK_DOWNLOAD_BYTES)",
                            )
                        }
                        writer.write(buffer, read)
                        writeOffset = nextOffset
                        if (totalBytes > 0L) {
                            val fraction = (writeOffset.toFloat() / totalBytes).coerceIn(0f, 1f)
                            val percent = (fraction * 100f).toInt()
                            if (percent != lastReportedPercent) {
                                lastReportedPercent = percent
                                onProgress(fraction)
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                if (exceededLimit) {
                    SyncTempCache.delete(targetPath)
                }
                throw err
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
        const val MAX_TRACK_DOWNLOAD_BYTES: Long = 250L * 1024L * 1024L
        private const val DOWNLOAD_CHUNK_SIZE = 32 * 1024
        private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

        internal fun isValidTransferPath(transferPath: String): Boolean {
            if (!transferPath.startsWith("/sync/track/")) return false
            if (transferPath.contains("..") ||
                transferPath.contains('@') ||
                transferPath.contains('\\') ||
                transferPath.any { it.isWhitespace() }
            ) {
                return false
            }
            val pathOnly = transferPath.substringBefore('?').substringBefore('#')
            return pathOnly.length > "/sync/track/".length
        }

        internal fun stripTokenFromTransferPath(transferPath: String): Pair<String, String?> {
            val qIdx = transferPath.indexOf('?')
            if (qIdx < 0) return transferPath to null
            val pathPart = transferPath.substring(0, qIdx)
            val queryPart = transferPath.substring(qIdx + 1)
            var extractedToken: String? = null
            val keptParams = mutableListOf<String>()
            for (part in queryPart.split('&')) {
                if (part.isEmpty()) continue
                val eqIdx = part.indexOf('=')
                val key = if (eqIdx >= 0) part.substring(0, eqIdx) else part
                val value = if (eqIdx >= 0) part.substring(eqIdx + 1) else ""
                if (key == "token" && extractedToken == null) {
                    extractedToken = value.takeIf { it.isNotBlank() }
                } else {
                    keptParams += part
                }
            }
            val rebuilt = if (keptParams.isEmpty()) pathPart else "$pathPart?${keptParams.joinToString("&")}"
            return rebuilt to extractedToken
        }
    }
}
