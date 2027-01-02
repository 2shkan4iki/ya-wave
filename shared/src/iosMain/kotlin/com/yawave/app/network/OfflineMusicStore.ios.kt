@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.network

import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

internal actual val offlineIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual object OfflineMusicStorePlatform {
    private val basePath: String? by lazy {
        val docs = NSSearchPathForDirectoriesInDomains(
            NSDocumentDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: return@lazy null
        "$docs/ya-wave/offline"
    }

    actual fun baseDirPath(): String? = basePath

    actual fun ensureDirectory(path: String): Boolean {
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(path)) return true
        return fm.createDirectoryAtPath(
            path = path,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }

    actual fun resolvePath(dir: String, name: String): String = "$dir/$name"

    actual fun fileExists(path: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path)

    actual fun isRegularFile(path: String): Boolean = memScoped {
        val isDir = alloc<BooleanVar>()
        NSFileManager.defaultManager.fileExistsAtPath(path, isDirectory = isDir.ptr) && !isDir.value
    }

    actual fun directoryExists(path: String): Boolean = memScoped {
        val isDir = alloc<BooleanVar>()
        NSFileManager.defaultManager.fileExistsAtPath(path, isDirectory = isDir.ptr) && isDir.value
    }

    actual fun deleteFile(path: String): Boolean {
        val fm = NSFileManager.defaultManager
        return fm.fileExistsAtPath(path) && fm.removeItemAtPath(path, error = null)
    }

    actual fun deleteDirRecursively(path: String): Boolean = deleteFile(path)

    actual fun readIndexText(baseDir: String): String? = readTextFile("$baseDir/${OfflineMusicStore.INDEX_FILE}")

    actual fun writeIndexTextAtomic(baseDir: String, content: String): Boolean {
        if (!ensureDirectory(baseDir)) return false
        return writeTextFileAtomic("$baseDir/${OfflineMusicStore.INDEX_FILE}", content)
    }

    actual fun readTextFile(path: String): String? {
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return null
        return NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
    }

    actual fun writeTextFileAtomic(path: String, content: String): Boolean =
        NSString.create(string = content)
            .writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)

    actual fun writeBytesAtomic(path: String, bytes: ByteArray): Boolean {
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        return data.writeToFile(path, atomically = true)
    }

    actual fun writeTempBytes(path: String, bytes: ByteArray): Long {
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        check(data.writeToFile(path, atomically = false)) { "Unable to write offline audio" }
        return bytes.size.toLong()
    }

    actual fun copyTempFile(sourcePath: String, destPath: String): Long {
        val fm = NSFileManager.defaultManager
        val attributes = fm.attributesOfItemAtPath(sourcePath, error = null)
        val sizeBytes = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
        require(sizeBytes > 0L) { "Staging file is missing or empty" }
        if (fm.fileExistsAtPath(destPath)) {
            fm.removeItemAtPath(destPath, error = null)
        }
        check(fm.copyItemAtPath(sourcePath, toPath = destPath, error = null)) { "Unable to copy staging file" }
        return sizeBytes
    }

    actual fun moveOrCopyTempFile(sourcePath: String, destPath: String): Long {
        val fm = NSFileManager.defaultManager
        val attributes = fm.attributesOfItemAtPath(sourcePath, error = null)
        val sizeBytes = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
        require(sizeBytes > 0L) { "Staging file is missing or empty" }
        if (fm.fileExistsAtPath(destPath)) {
            fm.removeItemAtPath(destPath, error = null)
        }
        if (fm.moveItemAtPath(sourcePath, toPath = destPath, error = null)) {
            return sizeBytes
        }
        check(fm.copyItemAtPath(sourcePath, toPath = destPath, error = null)) { "Unable to copy staging file" }
        return sizeBytes
    }

    actual fun moveAtomic(sourcePath: String, targetPath: String): Boolean {
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(targetPath)) {
            fm.removeItemAtPath(targetPath, error = null)
        }
        return fm.moveItemAtPath(sourcePath, toPath = targetPath, error = null)
    }

    actual fun uniqueStagingName(meta: OfflineTrackMeta): String =
        ".stage-${OfflineIndexCodec.sanitizeTrackId(meta.id)}-${meta.savedAtMs}-${NSUUID().UUIDString}.tmp"

    actual fun readableFileUri(path: String): String? =
        if (NSFileManager.defaultManager.fileExistsAtPath(path)) {
            NSURL.fileURLWithPath(path).absoluteString
        } else {
            null
        }

    actual fun fileUri(path: String): String =
        NSURL.fileURLWithPath(path).absoluteString ?: "file://$path"

    actual fun listFileNames(dir: String): Set<String> =
        (NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, error = null) as? List<*>)
            ?.mapNotNull { it as? String }
            ?.toHashSet()
            ?: emptySet()
}
