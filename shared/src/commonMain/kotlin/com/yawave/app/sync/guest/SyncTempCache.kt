package com.yawave.app.sync.guest

interface SyncTempWriter : AutoCloseable {
    fun write(bytes: ByteArray, length: Int)
    override fun close()
}

expect object SyncTempCache {
    fun createSessionTrackPath(sessionId: String, trackId: String, extension: String): String
    fun openWriter(path: String, startOffset: Long = 0L): SyncTempWriter
    fun writeChunk(path: String, offset: Long, bytes: ByteArray, length: Int)
    fun fileSize(path: String): Long
    fun exists(path: String): Boolean
    fun delete(path: String)
    fun clearSession(sessionId: String)
    fun clearAll()
}

internal object SyncTempCachePaths {
    private val UNSAFE_SEGMENT = Regex("[^A-Za-z0-9._-]")

    fun sanitizeSegment(raw: String, fallback: String): String {
        val cleaned = raw.trim().replace(UNSAFE_SEGMENT, "_")
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") fallback else cleaned
    }

    fun sanitizeExtension(raw: String): String {
        val cleaned = raw.trim().removePrefix(".").lowercase().replace(UNSAFE_SEGMENT, "")
        return cleaned.ifBlank { "mp3" }
    }
}
