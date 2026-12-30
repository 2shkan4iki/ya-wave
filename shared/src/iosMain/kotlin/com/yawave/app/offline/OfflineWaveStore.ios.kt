@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.offline

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

private class IosOfflineWaveStore : OfflineWaveStore {
    private val directory: String by lazy {
        val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: error("Application Support directory is unavailable")
        "$support/ya-wave/offline-wave"
    }

    private val delegate = JsonOfflineWaveStore(
        read = { key ->
            withContext(Dispatchers.IO) {
                val path = "$directory/$key.json"
                if (NSFileManager.defaultManager.fileExistsAtPath(path)) {
                    NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
                        ?: error("Cannot read offline wave state")
                } else null
            }
        },
        write = { key, payload ->
            withContext(Dispatchers.IO) {
                check(NSFileManager.defaultManager.createDirectoryAtPath(
                    path = directory,
                    withIntermediateDirectories = true,
                    attributes = null,
                    error = null,
                )) { "Cannot create offline wave storage" }
                check(NSString.create(string = payload).writeToFile(
                    "$directory/$key.json",
                    atomically = true,
                    encoding = NSUTF8StringEncoding,
                    error = null,
                )) { "Cannot publish offline wave state" }
            }
        },
        readBinary = { name ->
            withContext(Dispatchers.IO) {
                val path = "$directory/$name"
                val data = NSData.dataWithContentsOfFile(path) ?: return@withContext null
                val length = data.length.toInt()
                if (length <= 0) ByteArray(0) else ByteArray(length).also { out ->
                    out.usePinned { pinned ->
                        memcpy(pinned.addressOf(0), data.bytes, data.length)
                    }
                }
            }
        },
        writeBinary = { name, bytes ->
            withContext(Dispatchers.IO) {
                check(NSFileManager.defaultManager.createDirectoryAtPath(
                    path = directory,
                    withIntermediateDirectories = true,
                    attributes = null,
                    error = null,
                )) { "Cannot create offline wave storage" }
                val data = if (bytes.isEmpty()) {
                    NSData()
                } else {
                    bytes.usePinned { pinned ->
                        NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
                    }
                }
                check(data.writeToFile("$directory/$name", atomically = true)) {
                    "Cannot publish offline wave binary state"
                }
            }
        },
        deleteBinary = { name ->
            withContext(Dispatchers.IO) {
                NSFileManager.defaultManager.removeItemAtPath("$directory/$name", error = null)
            }
        },
    )

    override suspend fun load(uid: String): OfflineWaveSnapshot = delegate.load(uid)
    override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = delegate.save(uid, snapshot)
    override suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot =
        delegate.update(uid, transform)
}

private val iosOfflineWaveStore: OfflineWaveStore by lazy { IosOfflineWaveStore() }

actual fun createOfflineWaveStore(): OfflineWaveStore = iosOfflineWaveStore

internal actual fun deleteOfflineReserveStagedFile(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path, error = null)
}
