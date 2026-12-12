package com.yawave.app.offline

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.OfflineIndexCodec
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal interface OfflineReserveStagingFile {
    val path: String
    suspend fun append(bytes: ByteArray, length: Int)
    suspend fun close()
    suspend fun delete()
}

internal expect suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile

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
): OfflineReserveDownload {
    if (!canContinue()) throw CancellationException("Automatic download policy changed")
    check(!api.offlineMode) { "Offline mode" }
    val stream = api.streamUrl(track.id).getOrThrow()
    currentCoroutineContext().ensureActive()
    val file = withContext(NonCancellable) { stagingFile() }
    var succeeded = false
    try {
        currentCoroutineContext().ensureActive()
        var size = 0L
        val prefix = mutableListOf<Byte>()
        api.client.prepareGet(stream.url) {
            header(HttpHeaders.UserAgent, api.userAgent())
            header(HttpHeaders.AcceptEncoding, "identity")
        }.execute { response ->
            check(response.status.isSuccess()) { "Audio HTTP ${response.status.value}" }
            val contentLength = response.contentLength() ?: -1L
            val channel = response.bodyAsChannel()
            val chunk = ByteArray(32 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!canContinue()) throw CancellationException("Automatic download policy changed")
                val length = channel.readAvailable(chunk, 0, chunk.size)
                if (length < 0) break
                if (length == 0) continue
                if (prefix.size < 32) prefix.addAll(chunk.take(minOf(length, 32 - prefix.size)))
                file.append(chunk, length)
                size += length
                speedLimiter.throttle(length, speedLimitKbps)
                onProgress(if (contentLength > 0) (size.toFloat() / contentLength).coerceIn(0f, 1f) else 0f)
            }
            check(size > 0L && (contentLength <= 0 || size == contentLength)) { "Incomplete audio download" }
        }
        file.close()
        val extension = com.yawave.app.audio.detectAudioFormatFromMagic(prefix.toByteArray())?.extension ?: when {
            stream.format.contains("flac", true) -> "flac"
            stream.format.contains("aac", true) || stream.format.contains("m4a", true) -> "m4a"
            else -> "mp3"
        }
        val metadata = OfflineTrackMeta.fromTrack(
            track, "${OfflineIndexCodec.sanitizeTrackId(track.id)}.$extension", stream.format, size, currentEpochMillis(),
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
