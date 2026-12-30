@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.lyrics

import com.yawave.app.network.HttpClientFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import kotlin.coroutines.coroutineContext

actual object PlatformLyricsStorage {
    private val downloadClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
                requestTimeoutMillis = 300_000
            }
        }
    }

    private fun resolveSubdir(searchDir: ULong, subPath: String, excludeFromBackup: Boolean): String {
        val base = NSSearchPathForDirectoriesInDomains(searchDir, NSUserDomainMask, true)
            .firstOrNull() as? String ?: "/tmp"
        val dir = "$base/$subPath"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        if (excludeFromBackup) {
            runCatching {
                val url = NSURL.fileURLWithPath(dir)
                url.setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
            }
        }
        return dir
    }

    actual fun modelDirPath(): String =
        resolveSubdir(NSApplicationSupportDirectory, "ya-wave/models/tinyasr-en-ru-uk", excludeFromBackup = true)

    actual fun syncedCacheDirPath(): String =
        resolveSubdir(NSCachesDirectory, "ya-wave-lyrics-sync", excludeFromBackup = true)

    actual fun fileSize(path: String): Long {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return -1L
        val attrs = fm.attributesOfItemAtPath(path, error = null) ?: return -1L
        return (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: -1L
    }

    actual fun readTextFile(path: String): String? = runCatching {
        NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
    }.getOrNull()

    actual fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val parent = path.substringBeforeLast('/', missingDelimiterValue = "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(
                path = parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        @Suppress("CAST_NEVER_SUCCEEDS")
        (content as NSString).writeToFile(
            path = path,
            atomically = true,
            encoding = NSUTF8StringEncoding,
            error = null,
        )
    }.getOrDefault(false)

    actual fun deletePath(path: String): Boolean = runCatching {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return true
        fm.removeItemAtPath(path, error = null)
    }.getOrDefault(false)

    actual fun directorySizeBytes(dirPath: String): Long {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(dirPath)) return 0L
        val enumerator = fm.enumeratorAtPath(dirPath) ?: return 0L
        var total = 0L
        while (true) {
            val rel = enumerator.nextObject() as? String ?: break
            val full = "$dirPath/$rel"
            val sz = fileSize(full)
            if (sz > 0L) total += sz
        }
        return total
    }

    actual suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        val parent = destPath.substringBeforeLast('/', missingDelimiterValue = "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(
                path = parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        val partPath = "$destPath.part"
        var succeeded = false
        try {
            val ok = downloadClient.prepareGet(url) {
                header(HttpHeaders.UserAgent, "YaWave/1.0")
            }.execute { resp ->
                if (!resp.status.isSuccess()) return@execute false
                val total = resp.contentLength() ?: -1L
                val channel = resp.bodyAsChannel()
                val buf = ByteArray(65_536)
                var downloaded = 0L
                var lastReport = 0L
                val file = fopen(partPath, "wb") ?: return@execute false
                var closed = false
                try {
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n < 0) break
                        if (n == 0) {
                            if (channel.isClosedForRead) break
                            continue
                        }
                        if (!writeBytes(file, buf, n)) return@execute false
                        downloaded += n
                        if (downloaded - lastReport >= 131_072L || (total > 0L && downloaded >= total)) {
                            lastReport = downloaded
                            onProgress(downloaded, total)
                        }
                    }
                    if (fclose(file) != 0) return@execute false
                    closed = true
                    onProgress(downloaded, if (total > 0L) total else downloaded)
                    true
                } finally {
                    if (!closed) runCatching { fclose(file) }
                }
            }
            if (ok) {
                val fm = NSFileManager.defaultManager
                if (fm.fileExistsAtPath(destPath)) {
                    fm.removeItemAtPath(destPath, error = null)
                }
                succeeded = fm.moveItemAtPath(partPath, toPath = destPath, error = null)
            }
            succeeded
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        } finally {
            if (!succeeded) {
                runCatching { NSFileManager.defaultManager.removeItemAtPath(partPath, error = null) }
            }
        }
    }

    private fun writeBytes(file: CPointer<FILE>, bytes: ByteArray, length: Int): Boolean {
        if (length <= 0) return true
        return bytes.usePinned { pinned ->
            fwrite(pinned.addressOf(0), 1uL, length.toULong(), file) == length.toULong()
        }
    }
}
