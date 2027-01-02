package com.yawave.app.offline

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.FckCensorService
import com.yawave.app.network.LocalAudioReplacements
import com.yawave.app.network.OfflineIndexCodec
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.PlatformBackgroundFileDownloader
import com.yawave.app.network.RequestClass
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal interface OfflineReserveStagingFile {
    val path: String
    suspend fun append(bytes: ByteArray, length: Int)
    suspend fun close()
    suspend fun delete()
}

internal expect suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile

private val RECOGNIZED_RESERVE_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")

private fun detectReserveAudioExtension(
    magicPrefix: ByteArray,
    formatLabel: String,
    sourcePathOrUrl: String? = null,
): String {
    com.yawave.app.audio.detectAudioFormatFromMagic(magicPrefix)?.extension?.let { return it }
    val pathExt = sourcePathOrUrl
        ?.substringBefore('?')
        ?.substringBefore('#')
        ?.replace('\\', '/')
        ?.substringAfterLast('/')
        ?.substringAfterLast('.', missingDelimiterValue = "")
        ?.lowercase()
        ?.takeIf { it in RECOGNIZED_RESERVE_EXTENSIONS }
    if (pathExt != null) return pathExt
    return when {
        formatLabel.contains("flac", true) -> "flac"
        formatLabel.contains("aac", true) || formatLabel.contains("m4a", true) -> "m4a"
        else -> "mp3"
    }
}

/** Streams one complete audio file to staging with bounded memory; publication is coordinator-owned. */
internal suspend fun downloadOfflineReserveTrack(
    api: YaMusicApi,
    uid: String,
    track: Track,
    owner: OfflineTrackOwner,
    speedLimitKbps: () -> Int,
    speedLimiter: DownloadSpeedLimiter,
    onProgress: (Float) -> Unit,
    stagingFile: suspend () -> OfflineReserveStagingFile = ::createOfflineReserveStagingFile,
    canContinue: () -> Boolean = { true },
    uncensoredTracks: Boolean = FckCensorService.enabled,
): OfflineReserveDownload {
    if (!canContinue()) throw CancellationException("Automatic download policy changed")
    check(!api.offlineMode) { "Offline mode" }

    suspend fun tryCopyLocalReplacement(path: String): OfflineReserveDownload? {
        currentCoroutineContext().ensureActive()
        if (!canContinue()) throw CancellationException("Automatic download policy changed")
        var file: OfflineReserveStagingFile? = null
        var succeeded = false
        val magicPrefix = ByteArray(32)
        var prefixLen = 0
        try {
            val totalBytes = LocalAudioReplacements.streamLocalAudio(path) { chunk, length ->
                currentCoroutineContext().ensureActive()
                if (!canContinue()) throw CancellationException("Automatic download policy changed")
                val target = file ?: withContext(NonCancellable) { stagingFile() }.also { file = it }
                if (prefixLen < magicPrefix.size && length > 0) {
                    val toCopy = minOf(magicPrefix.size - prefixLen, length)
                    chunk.copyInto(magicPrefix, destinationOffset = prefixLen, startIndex = 0, endIndex = toCopy)
                    prefixLen += toCopy
                }
                target.append(chunk, length)
                true
            } ?: return null
            if (totalBytes <= 0L) return null
            val staged = file ?: return null
            onProgress(1f)
            staged.close()
            val extension = detectReserveAudioExtension(magicPrefix.copyOf(prefixLen), "LOCAL", path)
            val metadata = OfflineTrackMeta.fromTrack(
                track, "${OfflineIndexCodec.sanitizeTrackId(track.id)}.$extension", "LOCAL", totalBytes, currentEpochMillis(),
                isAutoDownloaded = true,
            ).copy(accountUid = uid, owners = setOf(owner))
            succeeded = true
            return OfflineReserveDownload(metadata, staged.path)
        } finally {
            file?.let { staged ->
                withContext(NonCancellable) {
                    try { staged.close() } finally { if (!succeeded) staged.delete() }
                }
            }
        }
    }

    var localPath = FckCensorService.localReplacementPath(track.id, allowWhenDisabled = uncensoredTracks)
    localPath?.let { tryCopyLocalReplacement(it) }?.let { return it }

    api.protectionGuard.acquire(RequestClass.BackgroundAuto)
    if (uncensoredTracks) {
        runCatching { FckCensorService.ensureLoaded(api.client, force = true) }
            .onFailure { if (it is CancellationException) throw it }
        localPath = FckCensorService.localReplacementPath(track.id, allowWhenDisabled = true)
        localPath?.let { tryCopyLocalReplacement(it) }?.let { return it }
    }

    val (candidateUrls, formatLabel) = run {
        val uncensoredUrls = if (uncensoredTracks) {
            FckCensorService.remoteReplacementUrls(track.id, allowWhenDisabled = true)
        } else {
            emptyList()
        }
        if (uncensoredUrls.isNotEmpty()) {
            uncensoredUrls to "UNCENSORED"
        } else {
            val stream = api.streamUrl(track.id).getOrThrow()
            listOf(stream.url) to stream.format
        }
    }

    currentCoroutineContext().ensureActive()
    var file = withContext(NonCancellable) { stagingFile() }
    var succeeded = false
    try {
        currentCoroutineContext().ensureActive()
        var size = 0L
        var expectedTotalLength = -1L
        val prefix = mutableListOf<Byte>()
        val chunk = ByteArray(32 * 1024)
        var lastError: Throwable? = null
        var completed = false
        var completedUrl: String? = null

        if (PlatformBackgroundFileDownloader.isAvailable) {
            // Release any open FILE* handle before URLSession moves the downloaded file to file.path.
            file.close()
            val headers = mapOf(
                HttpHeaders.UserAgent to api.userAgent(),
                HttpHeaders.AcceptEncoding to "identity",
            )
            for ((urlIdx, currentUrl) in candidateUrls.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (!canContinue()) throw CancellationException("Automatic download policy changed")
                check(!api.offlineMode) { "Offline mode" }
                val taskKey = "reserve-${OfflineIndexCodec.sanitizeTrackId(track.id)}-${currentEpochMillis()}-$urlIdx"
                val bgResult = PlatformBackgroundFileDownloader.downloadToFile(
                    taskKey = taskKey,
                    url = currentUrl,
                    headers = headers,
                    destinationPath = file.path,
                    onProgress = { downloadedBytes, totalBytes ->
                        onProgress(if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f)
                    },
                )
                if (bgResult.success) {
                    val inspected = PlatformBackgroundFileDownloader.inspectFile(file.path, maxPrefixBytes = 32)
                    if (inspected != null && inspected.sizeBytes > 0L) {
                        size = inspected.sizeBytes
                        prefix.clear()
                        inspected.magicPrefix.forEach { prefix.add(it) }
                        completed = true
                        completedUrl = currentUrl
                        break
                    }
                    lastError = IllegalStateException("Empty downloaded file")
                } else {
                    val code = bgResult.statusCode
                    if (code == 429 || code == 403 || code == 401) {
                        throw api.protectionGuard.classifyAndRecordHttpFailure(
                            code,
                            Headers.Empty,
                            bgResult.errorMessage.orEmpty(),
                            null,
                        )
                    }
                    if (currentUrl.startsWith(FckCensorService.KAJITSY_MIRROR_ORIGIN, ignoreCase = true) && code !in 400..499) {
                        FckCensorService.reportMirrorFailure()
                    }
                    lastError = IllegalStateException(
                        bgResult.errorMessage?.takeIf { it.isNotBlank() }
                            ?: if (code != 0) "Audio HTTP $code" else "Incomplete audio download",
                    )
                }
            }
        } else {
            suspend fun resetStagingFile() {
                withContext(NonCancellable) {
                    val previous = file
                    val next = stagingFile()
                    if (next === previous) {
                        error("Staging file factory returned an already-open instance")
                    }
                    file = next
                    try {
                        previous.close()
                    } finally {
                        previous.delete()
                    }
                }
                size = 0L
                expectedTotalLength = -1L
                prefix.clear()
            }

            for (currentUrl in candidateUrls) {
                var urlAttempt = 0
                var consecutiveZeroProgress = 0
                var nonRetryableStatus = false

                while (urlAttempt <= YaMusicApi.DOWNLOAD_MAX_RETRIES_PER_URL) {
                    currentCoroutineContext().ensureActive()
                    if (!canContinue()) throw CancellationException("Automatic download policy changed")
                    check(!api.offlineMode) { "Offline mode" }
                    if (urlAttempt > 0) {
                        delay(if (urlAttempt == 1) 300L else 700L)
                    }
                    urlAttempt++
                    var bytesReadThisAttempt = 0L

                    try {
                        var completedBy416 = false
                        api.client.prepareGet(currentUrl) {
                            header(HttpHeaders.UserAgent, api.userAgent())
                            header(HttpHeaders.AcceptEncoding, "identity")
                            if (size > 0L) {
                                header(HttpHeaders.Range, "bytes=$size-")
                            }
                            timeout {
                                connectTimeoutMillis = YaMusicApi.DOWNLOAD_CONNECT_TIMEOUT_MS
                                socketTimeoutMillis = YaMusicApi.DOWNLOAD_SOCKET_TIMEOUT_MS
                                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                            }
                        }.execute { response ->
                            if (response.status == HttpStatusCode.RequestedRangeNotSatisfiable) {
                                if (size > 0L && expectedTotalLength > 0L && size >= expectedTotalLength) {
                                    completedBy416 = true
                                    return@execute
                                }
                                if (size > 0L) {
                                    nonRetryableStatus = true
                                    resetStagingFile()
                                    error("Audio HTTP 416")
                                }
                            }
                            if (!response.status.isSuccess()) {
                                val code = response.status.value
                                if (code == 429 || code == 403 || code == 401) {
                                    nonRetryableStatus = true
                                    val errBody = runCatching { response.bodyAsText().take(2048) }.getOrDefault("")
                                    throw api.protectionGuard.classifyAndRecordHttpFailure(
                                        code,
                                        response.headers,
                                        errBody,
                                        response.contentType()?.toString(),
                                    )
                                }
                                if (code in 400..499 && code != 408) {
                                    nonRetryableStatus = true
                                }
                                error("Audio HTTP $code")
                            }
                            if (size > 0L) {
                                if (response.status == HttpStatusCode.PartialContent) {
                                    val range = YaMusicApi.parseContentRange(response.headers[HttpHeaders.ContentRange])
                                    if (range != null) {
                                        if (range.total > 0L && expectedTotalLength > 0L && range.total != expectedTotalLength) {
                                            nonRetryableStatus = true
                                            resetStagingFile()
                                            error("Audio Content-Range total mismatch: ${range.total} != $expectedTotalLength")
                                        }
                                        if (range.start != size) {
                                            nonRetryableStatus = true
                                            resetStagingFile()
                                            error("Audio Content-Range start mismatch: ${range.start} != $size")
                                        }
                                        if (expectedTotalLength <= 0L && range.total > 0L) {
                                            expectedTotalLength = range.total
                                        }
                                    } else if (expectedTotalLength <= 0L) {
                                        response.contentLength()?.takeIf { it > 0L }?.let { rem ->
                                            expectedTotalLength = size + rem
                                        }
                                    }
                                } else if (response.status == HttpStatusCode.OK) {
                                    // Server ignored Range (returned 200 OK): restart cleanly from byte 0.
                                    resetStagingFile()
                                    expectedTotalLength = response.contentLength() ?: -1L
                                } else {
                                    nonRetryableStatus = true
                                    error("Incomplete audio download: server ignored Range (HTTP ${response.status.value})")
                                }
                            } else {
                                expectedTotalLength = response.contentLength() ?: -1L
                            }

                            val channel = response.bodyAsChannel()
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (!canContinue()) throw CancellationException("Automatic download policy changed")
                                val length = channel.readAvailable(chunk, 0, chunk.size)
                                if (length < 0) break
                                if (length == 0) {
                                    if (channel.isClosedForRead) break
                                    continue
                                }
                                if (prefix.size < 32) prefix.addAll(chunk.take(minOf(length, 32 - prefix.size)))
                                file.append(chunk, length)
                                size += length
                                bytesReadThisAttempt += length
                                speedLimiter.throttle(length, speedLimitKbps)
                                onProgress(if (expectedTotalLength > 0L) (size.toFloat() / expectedTotalLength).coerceIn(0f, 1f) else 0f)
                            }
                        }
                        check(completedBy416 || (size > 0L && (expectedTotalLength <= 0L || size == expectedTotalLength))) {
                            "Incomplete audio download: $size/$expectedTotalLength"
                        }
                        completed = true
                        completedUrl = currentUrl
                        break
                    } catch (err: Throwable) {
                        if (err is CancellationException || err is ApiProtectionException) throw err
                        if (api.offlineMode) throw err
                        lastError = err
                        if (nonRetryableStatus) {
                            break
                        }
                        if (bytesReadThisAttempt > 0L) {
                            consecutiveZeroProgress = 0
                        } else {
                            consecutiveZeroProgress++
                        }
                        if (consecutiveZeroProgress >= 2) {
                            break
                        }
                    }
                }
                if (completed) break
                if (currentUrl.startsWith(FckCensorService.KAJITSY_MIRROR_ORIGIN, ignoreCase = true) && !nonRetryableStatus) {
                    FckCensorService.reportMirrorFailure()
                }
            }
        }
        if (!completed) {
            throw lastError ?: IllegalStateException("Incomplete audio download")
        }

        if (!OfflineMusicStore.isPlausibleAudioFileSize(size, track.durationMs)) {
            error("Audio file too small for track duration: $size bytes for ${track.durationMs} ms")
        }

        file.close()
        val extension = detectReserveAudioExtension(prefix.toByteArray(), formatLabel, completedUrl ?: candidateUrls.firstOrNull())
        val metadata = OfflineTrackMeta.fromTrack(
            track, "${OfflineIndexCodec.sanitizeTrackId(track.id)}.$extension", formatLabel, size, currentEpochMillis(),
            isAutoDownloaded = true,
        ).copy(accountUid = uid, owners = setOf(owner))
        succeeded = true
        return OfflineReserveDownload(metadata, file.path)
    } finally {
        withContext(NonCancellable) {
            try { file.close() } finally { if (!succeeded) file.delete() }
        }
    }
}
