@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.offline.reactions

import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

private class IosOfflineReactionStorage : OfflineReactionStorage {
    private fun directory(): String {
        val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: error("Cannot locate application support")
        return "$support/ya-wave/offline-wave/reactions"
    }

    override suspend fun load(uid: String): OfflineReactionSnapshot {
        val path = "${directory()}/${OfflineReactionCodec.accountKey(uid)}.json"
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return OfflineReactionSnapshot()
        val raw = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
            ?: error("Cannot read offline reactions")
        return OfflineReactionCodec.decode(raw)
    }

    override suspend fun save(uid: String, snapshot: OfflineReactionSnapshot) {
        val directory = directory()
        val fileManager = NSFileManager.defaultManager
        check(fileManager.fileExistsAtPath(directory) || fileManager.createDirectoryAtPath(
            path = directory, withIntermediateDirectories = true, attributes = null, error = null,
        )) { "Cannot create offline reactions directory" }
        check(NSString.create(string = OfflineReactionCodec.encode(snapshot)).writeToFile(
            "$directory/${OfflineReactionCodec.accountKey(uid)}.json",
            atomically = true, encoding = NSUTF8StringEncoding, error = null,
        )) { "Cannot save offline reactions" }
    }
}

actual fun createOfflineReactionStorage(): OfflineReactionStorage = IosOfflineReactionStorage()
