package com.yawave.app.sync.host

import io.ktor.utils.io.ByteReadChannel

interface LocalAudioFileSource {
    val fileSizeBytes: Long
    val contentType: String

    fun openChannel(startOffset: Long, endInclusive: Long): ByteReadChannel

    fun close()
}

expect fun openLocalAudioFileSource(filePath: String, contentType: String): LocalAudioFileSource

fun audioContentTypeForExtension(ext: String): String =
    when (ext.trim().lowercase().removePrefix(".")) {
        "flac" -> "audio/flac"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/mpeg"
    }
