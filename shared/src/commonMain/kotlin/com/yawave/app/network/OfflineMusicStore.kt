package com.yawave.app.network

import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class OfflineTrackMeta(
    val id: String,
    val title: String,
    val artists: String = "",
    val artistIds: List<String> = emptyList(),
    val artistNames: List<String> = emptyList(),
    val albumId: String? = null,
    val albumTitle: String = "",
    val cover: String? = null,
    val durationMs: Long = 0L,
    val explicit: Boolean = false,
    val fileName: String = "",
    val formatLabel: String = "OFFLINE",
    val sizeBytes: Long = 0L,
    val savedAtMs: Long = 0L,
) {
    fun toTrack(): Track = Track(
        id = id,
        title = title,
        artists = artists,
        artistList = artistIds.mapIndexed { idx, aId ->
            Named(id = aId, name = artistNames.getOrNull(idx).orEmpty())
        },
        albumId = albumId,
        albumTitle = albumTitle,
        cover = cover,
        durationMs = durationMs,
        explicit = explicit,
    )

    companion object {
        fun fromTrack(
            track: Track,
            fileName: String,
            formatLabel: String,
            sizeBytes: Long,
            savedAtMs: Long,
        ): OfflineTrackMeta = OfflineTrackMeta(
            id = track.id,
            title = track.title,
            artists = track.artists,
            artistIds = track.artistList.map { it.id },
            artistNames = track.artistList.map { it.name },
            albumId = track.albumId,
            albumTitle = track.albumTitle,
            cover = track.cover,
            durationMs = track.durationMs,
            explicit = track.explicit,
            fileName = fileName,
            formatLabel = formatLabel,
            sizeBytes = sizeBytes,
            savedAtMs = savedAtMs,
        )
    }
}

internal object OfflineIndexCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(entries: List<OfflineTrackMeta>): String = json.encodeToString(entries)

    fun decode(raw: String): List<OfflineTrackMeta> =
        runCatching { json.decodeFromString<List<OfflineTrackMeta>>(raw) }.getOrDefault(emptyList())

    private val SAFE_TRACK_ID_REGEX = Regex("[^A-Za-z0-9._-]")

    fun sanitizeTrackId(trackId: String): String =
        trackId.trim().replace(SAFE_TRACK_ID_REGEX, "_")
}

/**
 * Cross-platform local storage for tracks downloaded for offline listening.
 */
expect object OfflineMusicStore {
    fun loadIndex(): List<OfflineTrackMeta>
    fun localFilePath(trackId: String): String?
    fun isDownloaded(trackId: String): Boolean
    fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String>
    fun removeTrack(trackId: String): Boolean
    fun clearAll(): Boolean
    fun totalSizeBytes(): Long
}
