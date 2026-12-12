package com.yawave.app.offline

import com.yawave.app.ui.assets.PlatformAssetStorage
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile = withContext(Dispatchers.IO) {
    val file = File.createTempFile("reserve-", ".part", PlatformAssetStorage.resolveCacheDir())
    AndroidOfflineReserveStagingFile(file, file.outputStream())
}

private class AndroidOfflineReserveStagingFile(private val file: File, private var output: OutputStream?) : OfflineReserveStagingFile {
    override val path: String get() = file.absolutePath
    override suspend fun append(bytes: ByteArray, length: Int) = withContext(Dispatchers.IO) {
        checkNotNull(output).write(bytes, 0, length)
    }
    override suspend fun close() = withContext(Dispatchers.IO) {
        output?.close()
        output = null
    }
    override suspend fun delete() = withContext(Dispatchers.IO) { file.delete(); Unit }
}
