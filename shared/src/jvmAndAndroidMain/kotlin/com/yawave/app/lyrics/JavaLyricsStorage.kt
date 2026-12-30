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
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal object JavaLyricsStorage {
    private val downloadClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
                requestTimeoutMillis = 300_000
            }
        }
    }

    fun fileSize(path: String): Long {
        val f = File(path)
        return if (f.isFile) f.length() else -1L
    }

    fun readTextFile(path: String): String? = runCatching {
        val f = File(path)
        if (!f.isFile) return null
        f.readText(Charsets.UTF_8)
    }.getOrNull()

    fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val target = Path.of(path)
        target.parent?.let { Files.createDirectories(it) }
        val tmp = Path.of("$path.tmp")
        Files.writeString(tmp, content, Charsets.UTF_8)
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)

    fun deletePath(path: String): Boolean = runCatching {
        val f = File(path)
        if (!f.exists()) return true
        f.deleteRecursively()
    }.getOrDefault(false)

    fun directorySizeBytes(dirPath: String): Long {
        val root = File(dirPath)
        if (!root.exists()) return 0L
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun downloadFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        val destFile = File(destPath)
        destFile.parentFile?.mkdirs()
        val partFile = File("$destPath.part")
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
                FileOutputStream(partFile).use { fos ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n < 0) break
                        if (n == 0) {
                            if (channel.isClosedForRead) break
                            continue
                        }
                        fos.write(buf, 0, n)
                        downloaded += n
                        if (downloaded - lastReport >= 131_072L || (total > 0L && downloaded >= total)) {
                            lastReport = downloaded
                            onProgress(downloaded, total)
                        }
                    }
                    fos.fd.sync()
                }
                onProgress(downloaded, if (total > 0L) total else downloaded)
                true
            }
            if (ok && partFile.isFile) {
                Files.move(partFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                succeeded = true
            }
            succeeded
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        } finally {
            if (!succeeded) {
                runCatching { partFile.delete() }
            }
        }
    }
}
