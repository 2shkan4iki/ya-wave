@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.offline

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.FILE
import kotlinx.cinterop.CPointer
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.remove

internal actual suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile {
    val path = NSTemporaryDirectory() + "yawave-reserve-${NSUUID().UUIDString}.part"
    return IosOfflineReserveStagingFile(path, checkNotNull(fopen(path, "wb")) { "Cannot create audio staging file" })
}

private class IosOfflineReserveStagingFile(override val path: String, private var output: CPointer<FILE>?) : OfflineReserveStagingFile {
    override suspend fun append(bytes: ByteArray, length: Int) {
        if (length <= 0) return
        val file = checkNotNull(output)
        bytes.usePinned { pinned -> check(fwrite(pinned.addressOf(0), 1uL, length.toULong(), file) == length.toULong()) }
    }
    override suspend fun close() {
        val file = output ?: return
        output = null
        check(fclose(file) == 0) { "Cannot flush audio staging file" }
    }
    override suspend fun delete() { remove(path) }
}
