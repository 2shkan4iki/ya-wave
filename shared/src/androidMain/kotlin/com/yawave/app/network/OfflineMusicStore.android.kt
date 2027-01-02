package com.yawave.app.network

import android.net.Uri
import android.util.AtomicFile
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val offlineIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual object OfflineMusicStorePlatform {
    actual fun baseDirPath(): String? = File(PlatformAssetStorage.resolveConfigDir(), "offline").absolutePath

    actual fun ensureDirectory(path: String): Boolean = File(path).let { it.isDirectory || it.mkdirs() }

    actual fun resolvePath(dir: String, name: String): String = File(dir, name).absolutePath

    actual fun fileExists(path: String): Boolean = File(path).exists()

    actual fun isRegularFile(path: String): Boolean = File(path).isFile

    actual fun directoryExists(path: String): Boolean = File(path).isDirectory

    actual fun deleteFile(path: String): Boolean =
        File(path).let { it.exists() && runCatching { it.delete() }.getOrDefault(false) }

    actual fun deleteDirRecursively(path: String): Boolean =
        runCatching { File(path).deleteRecursively() }.getOrDefault(false)

    actual fun readIndexText(baseDir: String): String? = runCatching {
        AtomicFile(File(baseDir, OfflineMusicStore.INDEX_FILE)).openRead().bufferedReader().use { it.readText() }
    }.getOrNull()

    actual fun writeIndexTextAtomic(baseDir: String, content: String): Boolean {
        val dir = File(baseDir)
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val file = AtomicFile(File(dir, OfflineMusicStore.INDEX_FILE))
        val output = runCatching { file.startWrite() }.getOrNull() ?: return false
        return try {
            output.write(content.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
            true
        } catch (_: Throwable) {
            file.failWrite(output)
            false
        }
    }

    actual fun readTextFile(path: String): String? {
        val file = File(path)
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()
    }

    actual fun writeTextFileAtomic(path: String, content: String): Boolean = runCatching {
        val file = File(path)
        file.parentFile?.mkdirs()
        val tmp = File("$path.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(file)) {
            file.writeText(content)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    actual fun writeBytesAtomic(path: String, bytes: ByteArray): Boolean = runCatching {
        val target = File(path)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.part")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        target.isFile && target.length() == bytes.size.toLong()
    }.getOrDefault(false)

    actual fun writeTempBytes(path: String, bytes: ByteArray): Long {
        File(path).writeBytes(bytes)
        return bytes.size.toLong()
    }

    actual fun copyTempFile(sourcePath: String, destPath: String): Long {
        val source = File(sourcePath)
        require(source.isFile && source.length() > 0L) { "Staging file is missing or empty" }
        val destination = File(destPath)
        source.inputStream().use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
        return destination.length()
    }

    actual fun moveOrCopyTempFile(sourcePath: String, destPath: String): Long {
        val source = File(sourcePath)
        require(source.isFile && source.length() > 0L) { "Staging file is missing or empty" }
        val destination = File(destPath)
        if (source.renameTo(destination) && destination.isFile) {
            return destination.length()
        }
        source.inputStream().use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
        return destination.length()
    }

    actual fun moveAtomic(sourcePath: String, targetPath: String): Boolean =
        File(sourcePath).renameTo(File(targetPath))

    actual fun uniqueStagingName(meta: OfflineTrackMeta): String = ".staging-${UUID.randomUUID()}.tmp"

    actual fun readableFileUri(path: String): String? {
        val file = File(path)
        return if (file.isFile && file.canRead()) Uri.fromFile(file).toString() else null
    }

    actual fun fileUri(path: String): String = Uri.fromFile(File(path)).toString()

    actual fun listFileNames(dir: String): Set<String> =
        File(dir).list()?.toHashSet() ?: emptySet()
}
