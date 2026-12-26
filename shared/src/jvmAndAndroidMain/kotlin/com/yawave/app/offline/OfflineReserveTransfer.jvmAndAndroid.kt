package com.yawave.app.offline

import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun createJavaOfflineReserveStagingFile(
    prefix: String,
    directory: Path? = null,
): OfflineReserveStagingFile = withContext(Dispatchers.IO) {
    val path = if (directory != null) {
        Files.createTempFile(directory, prefix, ".part")
    } else {
        Files.createTempFile(prefix, ".part")
    }
    JavaOfflineReserveStagingFile(path, Files.newOutputStream(path))
}

private class JavaOfflineReserveStagingFile(
    private val file: Path,
    private var output: OutputStream?,
) : OfflineReserveStagingFile {
    override val path: String get() = file.toAbsolutePath().toString()
    override suspend fun append(bytes: ByteArray, length: Int) = withContext(Dispatchers.IO) {
        checkNotNull(output).write(bytes, 0, length)
    }
    override suspend fun close() = withContext(Dispatchers.IO) {
        output?.close()
        output = null
    }
    override suspend fun delete() = withContext(Dispatchers.IO) {
        Files.deleteIfExists(file)
        Unit
    }
}
