package com.yawave.app.audio

import com.yawave.app.network.sharedBaseOkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Pooled OkHttp HTTP-Range client invoked from `native-audio-core`'s `PagedHttpStream`
 * over JNI (`desktop_jni_bridge.cpp`). Supports immediate per-request cancellation by token ID.
 */
object JvmOkHttpRangeStream {
    const val HTTP_OK = 0
    const val HTTP_CANCELLED = 1
    const val HTTP_TRANSIENT_IO = 2
    const val HTTP_FATAL_HTTP = 3

    class RangeResult(
        @JvmField val httpStatus: Int,
        @JvmField val totalLength: Long,
        @JvmField val bytesRead: Long,
        @JvmField val acceptRanges: Boolean,
        @JvmField val errorCode: Int,
        @JvmField val data: ByteArray?,
    )

    private val client: OkHttpClient = sharedBaseOkHttpClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private const val CANCEL_TOMBSTONE_CAPACITY = 256

    private val activeCalls = ConcurrentHashMap<Long, Call>()
    private val cancelLock = Any()
    private val cancelledTokensRing = LongArray(CANCEL_TOMBSTONE_CAPACITY)
    private val cancelledTokensSet = HashSet<Long>(CANCEL_TOMBSTONE_CAPACITY * 2)
    private var cancelledRingPos = 0

    @JvmStatic
    fun cancelRequest(cancelTokenId: Long) {
        val call = synchronized(cancelLock) {
            recordCancelledLocked(cancelTokenId)
            activeCalls.remove(cancelTokenId)
        }
        call?.cancel()
    }

    private fun recordCancelledLocked(cancelTokenId: Long) {
        if (cancelTokenId == 0L || cancelledTokensSet.contains(cancelTokenId)) return
        val evicted = cancelledTokensRing[cancelledRingPos]
        if (evicted != 0L) {
            cancelledTokensSet.remove(evicted)
        }
        cancelledTokensRing[cancelledRingPos] = cancelTokenId
        cancelledTokensSet.add(cancelTokenId)
        cancelledRingPos = (cancelledRingPos + 1) % CANCEL_TOMBSTONE_CAPACITY
    }

    private fun registerCall(cancelTokenId: Long, call: Call): Boolean {
        synchronized(cancelLock) {
            if (cancelTokenId != 0L && cancelledTokensSet.contains(cancelTokenId)) {
                return false
            }
            activeCalls[cancelTokenId] = call
            return true
        }
    }

    @JvmStatic
    fun readRange(
        cancelTokenId: Long,
        url: String,
        userAgent: String,
        offset: Long,
        length: Long,
    ): RangeResult {
        if (offset < 0L || length <= 0L || url.isBlank()) {
            return RangeResult(
                httpStatus = 0,
                totalLength = -1L,
                bytesRead = 0L,
                acceptRanges = false,
                errorCode = HTTP_FATAL_HTTP,
                data = null,
            )
        }

        val endByte = offset + length - 1L
        val requestBuilder = try {
            Request.Builder()
                .url(url)
                .header("Range", "bytes=$offset-$endByte")
        } catch (_: IllegalArgumentException) {
            return RangeResult(
                httpStatus = 0,
                totalLength = -1L,
                bytesRead = 0L,
                acceptRanges = false,
                errorCode = HTTP_FATAL_HTTP,
                data = null,
            )
        }

        if (userAgent.isNotEmpty()) {
            requestBuilder.header("User-Agent", userAgent)
        }

        val call = client.newCall(requestBuilder.build())
        if (!registerCall(cancelTokenId, call)) {
            return RangeResult(
                httpStatus = 0,
                totalLength = -1L,
                bytesRead = 0L,
                acceptRanges = false,
                errorCode = HTTP_CANCELLED,
                data = null,
            )
        }
        try {
            call.execute().use { response ->
                val status = response.code
                val acceptRangesHeader = response.header("Accept-Ranges")
                val acceptRanges = status == 206 ||
                    acceptRangesHeader?.contains("bytes", ignoreCase = true) == true
                val contentRangeTotal = parseContentRangeTotal(response.header("Content-Range"))
                val contentLength = response.header("Content-Length")?.trim()?.toLongOrNull() ?: -1L
                val totalLength = when (status) {
                    206, 416 -> contentRangeTotal
                    200 -> if (contentLength >= 0L) contentLength else -1L
                    else -> -1L
                }

                when (status) {
                    200, 206 -> {
                        if (status == 200 && offset > 0L) {
                            return RangeResult(
                                httpStatus = 200,
                                totalLength = totalLength,
                                bytesRead = 0L,
                                acceptRanges = false,
                                errorCode = HTTP_FATAL_HTTP,
                                data = ByteArray(0),
                            )
                        }
                        val body = response.body ?: return RangeResult(
                            httpStatus = status,
                            totalLength = totalLength,
                            bytesRead = 0L,
                            acceptRanges = acceptRanges,
                            errorCode = HTTP_OK,
                            data = null,
                        )
                        val targetSize = length.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val buffer = ByteArray(targetSize)
                        var totalRead = 0
                        body.byteStream().use { input ->
                            while (totalRead < targetSize) {
                                val read = input.read(buffer, totalRead, targetSize - totalRead)
                                if (read < 0) break
                                if (read > 0) totalRead += read
                            }
                        }
                        return RangeResult(
                            httpStatus = status,
                            totalLength = totalLength,
                            bytesRead = totalRead.toLong(),
                            acceptRanges = acceptRanges,
                            errorCode = HTTP_OK,
                            data = buffer,
                        )
                    }

                    403, 404, 410, 416 -> {
                        return RangeResult(
                            httpStatus = status,
                            totalLength = totalLength,
                            bytesRead = 0L,
                            acceptRanges = acceptRanges,
                            errorCode = HTTP_FATAL_HTTP,
                            data = null,
                        )
                    }

                    408, 429 -> {
                        return RangeResult(
                            httpStatus = status,
                            totalLength = totalLength,
                            bytesRead = 0L,
                            acceptRanges = acceptRanges,
                            errorCode = HTTP_TRANSIENT_IO,
                            data = null,
                        )
                    }

                    in 400..499 -> {
                        return RangeResult(
                            httpStatus = status,
                            totalLength = totalLength,
                            bytesRead = 0L,
                            acceptRanges = acceptRanges,
                            errorCode = HTTP_FATAL_HTTP,
                            data = null,
                        )
                    }

                    else -> {
                        return RangeResult(
                            httpStatus = status,
                            totalLength = totalLength,
                            bytesRead = 0L,
                            acceptRanges = acceptRanges,
                            errorCode = HTTP_TRANSIENT_IO,
                            data = null,
                        )
                    }
                }
            }
        } catch (_: IOException) {
            val code = if (call.isCanceled()) HTTP_CANCELLED else HTTP_TRANSIENT_IO
            return RangeResult(
                httpStatus = 0,
                totalLength = -1L,
                bytesRead = 0L,
                acceptRanges = false,
                errorCode = code,
                data = null,
            )
        } finally {
            activeCalls.remove(cancelTokenId, call)
        }
    }

    private fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slashIndex = header.lastIndexOf('/')
        if (slashIndex < 0 || slashIndex + 1 >= header.length) return -1L
        val totalPart = header.substring(slashIndex + 1).trim()
        if (totalPart == "*" || totalPart.isEmpty()) return -1L
        return totalPart.toLongOrNull() ?: -1L
    }
}
