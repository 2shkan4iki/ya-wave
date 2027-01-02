@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class,
)

package com.yawave.app.network

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread

interface IosBackgroundDownloadCallback {
    fun onProgress(downloadedBytes: Long, totalBytes: Long)
    fun onComplete(success: Boolean, statusCode: Int, errorMessage: String?)
}

interface IosBackgroundDownloadHandler {
    fun enqueue(
        taskKey: String,
        url: String,
        headers: Map<String, String>,
        destinationPath: String,
        callback: IosBackgroundDownloadCallback,
    )

    fun cancel(taskKey: String)
    fun cancelAll()
}

object IosBackgroundDownloadBridge {
    @Volatile
    private var handler: IosBackgroundDownloadHandler? = null

    fun register(handler: IosBackgroundDownloadHandler?) {
        this.handler = handler
    }

    internal fun currentHandler(): IosBackgroundDownloadHandler? = handler

    fun cancel(taskKey: String) {
        handler?.cancel(taskKey)
    }

    fun cancelAll() {
        handler?.cancelAll()
    }
}

actual object PlatformBackgroundFileDownloader {
    actual val isAvailable: Boolean
        get() = IosBackgroundDownloadBridge.currentHandler() != null

    actual suspend fun downloadToFile(
        taskKey: String,
        url: String,
        headers: Map<String, String>,
        destinationPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): BackgroundFileDownloadResult {
        val handler = IosBackgroundDownloadBridge.currentHandler()
            ?: return BackgroundFileDownloadResult(
                success = false,
                statusCode = 0,
                errorMessage = "iOS background download bridge is not installed",
            )
        return suspendCancellableCoroutine { cont ->
            val resumed = AtomicBoolean(false)
            val callback = object : IosBackgroundDownloadCallback {
                override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                    if (!resumed.load() && cont.isActive) {
                        onProgress(downloadedBytes, totalBytes)
                    }
                }

                override fun onComplete(success: Boolean, statusCode: Int, errorMessage: String?) {
                    if (resumed.compareAndSet(expectedValue = false, newValue = true) && cont.isActive) {
                        cont.resume(
                            BackgroundFileDownloadResult(
                                success = success,
                                statusCode = statusCode,
                                errorMessage = errorMessage,
                            ),
                        )
                    }
                }
            }
            cont.invokeOnCancellation {
                resumed.store(true)
                handler.cancel(taskKey)
            }
            if (!resumed.load()) {
                handler.enqueue(
                    taskKey = taskKey,
                    url = url,
                    headers = headers,
                    destinationPath = destinationPath,
                    callback = callback,
                )
                if (resumed.load()) {
                    handler.cancel(taskKey)
                }
            }
        }
    }

    actual fun inspectFile(path: String, maxPrefixBytes: Int): DownloadedFileInspection? {
        val fm = NSFileManager.defaultManager
        val attrs = fm.attributesOfItemAtPath(path, error = null) ?: return null
        val sizeBytes = (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
        if (sizeBytes <= 0L) return null
        val maxLen = maxPrefixBytes.coerceAtLeast(0).coerceAtMost(sizeBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (maxLen == 0) {
            return DownloadedFileInspection(sizeBytes = sizeBytes, magicPrefix = ByteArray(0))
        }
        val file = fopen(path, "rb") ?: return null
        return try {
            val buf = ByteArray(maxLen)
            val readLen = buf.usePinned { pinned ->
                fread(pinned.addressOf(0), 1uL, maxLen.toULong(), file).toInt()
            }.coerceIn(0, maxLen)
            val prefix = if (readLen == buf.size) buf else buf.copyOf(readLen)
            DownloadedFileInspection(sizeBytes = sizeBytes, magicPrefix = prefix)
        } finally {
            fclose(file)
        }
    }
}
