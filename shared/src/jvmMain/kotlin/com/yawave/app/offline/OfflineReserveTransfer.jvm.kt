package com.yawave.app.offline

import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun createOfflineReserveStagingFile(): OfflineReserveStagingFile = withContext(Dispatchers.IO) {
    val path = Files.createTempFile("yawave-reserve-", ".part")
    JvmOfflineReserveStagingFile(path, Files.newOutputStream(path))
}

private class JvmOfflineReserveStagingFile(private val file: Path, private var output: OutputStream?) : OfflineReserveStagingFile {
    override val path: String get() = file.toAbsolutePath().toString()
    override suspend fun append(bytes: ByteArray, length: Int) = withContext(Dispatchers.IO) {
        checkNotNull(output).write(bytes, 0, length)
    }
    override suspend fun close() = withContext(Dispatchers.IO) {
        output?.close()
        output = null
    }
    override suspend fun delete() = withContext(Dispatchers.IO) { Files.deleteIfExists(file); Unit }
}
