package com.yawave.app.network

import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.SyncLine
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
    val artistCovers: List<String?> = emptyList(),
    val albumId: String? = null,
    val albumTitle: String = "",
    val cover: String? = null,
    val durationMs: Long = 0L,
    val explicit: Boolean = false,
    val fileName: String = "",
    val formatLabel: String = "OFFLINE",
    val sizeBytes: Long = 0L,
    val savedAtMs: Long = 0L,
    val year: Int? = null,
    val isAutoDownloaded: Boolean = false,
    val lyrics: OfflineLyricsData? = null,
) {
    fun toTrack(): Track = Track(
        id = id,
        title = title,
        artists = artists,
        artistList = artistIds.mapIndexed { idx, aId ->
            Named(
                id = aId,
                name = artistNames.getOrNull(idx).orEmpty(),
                cover = OfflineMusicStore.artworkUri(OfflineArtwork.artistKey(aId))
                    ?: artistCovers.getOrNull(idx),
            )
        },
        albumId = albumId,
        albumTitle = albumTitle,
        cover = OfflineMusicStore.artworkUri(OfflineArtwork.trackKey(id)) ?: cover,
        durationMs = durationMs,
        explicit = explicit,
        year = year,
    )

    companion object {
        fun fromTrack(
            track: Track,
            fileName: String,
            formatLabel: String,
            sizeBytes: Long,
            savedAtMs: Long,
            isAutoDownloaded: Boolean = false,
            lyrics: Lyrics? = null,
        ): OfflineTrackMeta = OfflineTrackMeta(
            id = track.id,
            title = track.title,
            artists = track.artists,
            artistIds = track.artistList.map { it.id },
            artistNames = track.artistList.map { it.name },
            artistCovers = track.artistList.map { it.cover },
            albumId = track.albumId,
            albumTitle = track.albumTitle,
            cover = track.cover,
            durationMs = track.durationMs,
            explicit = track.explicit,
            fileName = fileName,
            formatLabel = formatLabel,
            sizeBytes = sizeBytes,
            savedAtMs = savedAtMs,
            year = track.year,
            isAutoDownloaded = isAutoDownloaded,
            lyrics = lyrics?.let(OfflineLyricsData::fromLyrics),
        )
    }
}

@Serializable
data class OfflineLyricsData(
    val synced: List<OfflineSyncedLine> = emptyList(),
    val source: String = "",
    val text: List<String> = emptyList(),
    val writers: String = "",
) {
    fun toLyrics(): Lyrics = Lyrics(
        synced = synced.map { SyncLine(from = it.from, to = it.to, text = it.text) },
        source = source,
        text = text,
        writers = writers,
    )

    companion object {
        fun fromLyrics(lyrics: Lyrics): OfflineLyricsData = OfflineLyricsData(
            synced = lyrics.synced.map { OfflineSyncedLine(from = it.from, to = it.to, text = it.text) },
            source = lyrics.source,
            text = lyrics.text,
            writers = lyrics.writers,
        )
    }
}

@Serializable
data class OfflineSyncedLine(
    val from: Float,
    val to: Float?,
    val text: String,
)

object OfflineArtwork {
    fun trackKey(trackId: String): String = "track-cover-${OfflineIndexCodec.sanitizeTrackId(trackId)}"
    fun artistKey(artistId: String): String = "artist-avatar-${OfflineIndexCodec.sanitizeTrackId(artistId)}"
}

@Serializable
data class OfflinePlaylistMeta(
    val target: String,
    val title: String,
    val owner: String = "",
    val uid: String = "",
    val kind: String = "",
    val cover: String = "",
    val isLikes: Boolean = false,
    val isCreatedByUser: Boolean = true,
    val trackIds: List<String> = emptyList(),
    val savedAtMs: Long = 0L,
)

@Serializable
data class OfflineAlbumMeta(
    val id: String,
    val title: String,
    val artists: String = "",
    val year: Int? = null,
    val cover: String = "",
    val trackIds: List<String> = emptyList(),
    val savedAtMs: Long = 0L,
)

@Serializable
data class OfflinePendingTrack(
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
    val automatic: Boolean = false,
) {
    fun toTrack(): Track {
        val list = if (artistNames.isNotEmpty()) {
            artistNames.mapIndexed { idx, name ->
                Named(id = artistIds.getOrNull(idx).orEmpty(), name = name)
            }
        } else if (artists.isNotBlank()) {
            artists.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { Named(id = "", name = it) }
        } else {
            emptyList()
        }
        return Track(
            id = id,
            title = title,
            artists = artists,
            artistList = list,
            albumId = albumId,
            albumTitle = albumTitle,
            cover = cover,
            durationMs = durationMs,
            explicit = explicit,
        )
    }

    companion object {
        fun fromTrack(track: Track, automatic: Boolean = false): OfflinePendingTrack = OfflinePendingTrack(
            id = track.id,
            title = track.title,
            artists = track.artists.ifBlank { track.artistList.joinToString(", ") { it.name } },
            artistIds = track.artistList.map { it.id },
            artistNames = track.artistList.map { it.name },
            albumId = track.albumId,
            albumTitle = track.albumTitle,
            cover = track.cover,
            durationMs = track.durationMs,
            explicit = track.explicit,
            automatic = automatic,
        )
    }
}

@Serializable
data class OfflineCollectionsIndex(
    val playlists: List<OfflinePlaylistMeta> = emptyList(),
    val albums: List<OfflineAlbumMeta> = emptyList(),
    val pendingTracks: List<OfflinePendingTrack> = emptyList(),
)

@Serializable
data class OfflineArtistSummary(
    val id: String,
    val name: String,
    val fallbackCover: String,
    val trackIds: List<String>,
    val totalDurationMs: Long,
    val latestSavedAtMs: Long,
)

object OfflineCollectionsStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): OfflineCollectionsIndex {
        val raw = runCatching { OfflineMusicStore.readCollectionsJson() }.getOrNull()
            ?: return OfflineCollectionsIndex()
        if (raw.isBlank()) return OfflineCollectionsIndex()
        return runCatching { json.decodeFromString<OfflineCollectionsIndex>(raw) }
            .getOrDefault(OfflineCollectionsIndex())
    }

    fun save(index: OfflineCollectionsIndex) {
        runCatching {
            val encoded = json.encodeToString(index)
            OfflineMusicStore.writeCollectionsJson(encoded)
        }
    }

    fun upsertPlaylist(meta: OfflinePlaylistMeta) {
        if (meta.target.isBlank()) return
        val current = load()
        val updated = current.playlists.filterNot { it.target == meta.target } + meta
        save(current.copy(playlists = updated))
    }

    fun upsertAlbum(meta: OfflineAlbumMeta) {
        if (meta.id.isBlank()) return
        val current = load()
        val updated = current.albums.filterNot { it.id == meta.id } + meta
        save(current.copy(albums = updated))
    }

    fun loadPendingTracks(): List<Track> =
        load().pendingTracks.filter { it.id.isNotBlank() }.map(OfflinePendingTrack::toTrack)

    fun savePendingTracks(tracks: List<Track>, automaticTrackIds: Set<String> = emptySet()) {
        val current = load()
        val pending = tracks.filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .map { OfflinePendingTrack.fromTrack(it, automatic = it.id in automaticTrackIds) }
        if (current.pendingTracks == pending) return
        save(current.copy(pendingTracks = pending))
    }

    fun clear() {
        runCatching { OfflineMusicStore.clearCollectionsJson() }
    }
}

fun buildDownloadedAlbums(
    metas: List<OfflineTrackMeta>,
    savedAlbums: List<OfflineAlbumMeta>,
): List<OfflineAlbumMeta> {
    if (metas.isEmpty()) return emptyList()
    val metaById = metas.associateBy { it.id }
    val resultById = LinkedHashMap<String, OfflineAlbumMeta>()
    val coveredTrackIds = HashSet<String>()

    for (saved in savedAlbums) {
        if (saved.id.isBlank()) continue
        val activeIds = saved.trackIds.filter { it in metaById }.distinct()
        if (activeIds.isEmpty()) continue
        coveredTrackIds.addAll(activeIds)
        val latestMs = activeIds.maxOf { metaById.getValue(it).savedAtMs }
        val firstMeta = metaById.getValue(activeIds.first())
        resultById[saved.id] = saved.copy(
            title = saved.title.ifBlank { firstMeta.albumTitle.ifBlank { firstMeta.title } },
            artists = saved.artists.ifBlank { firstMeta.artists },
            year = saved.year ?: firstMeta.year,
            cover = saved.cover.ifBlank { firstMeta.cover.orEmpty() },
            trackIds = activeIds,
            savedAtMs = latestMs,
        )
    }

    val remainingByAlbum = metas
        .filter { it.id !in coveredTrackIds && !it.albumId.isNullOrBlank() }
        .groupBy { it.albumId!! }

    for ((albumId, group) in remainingByAlbum) {
        val existing = resultById[albumId]
        if (existing != null) {
            val mergedIds = (existing.trackIds + group.map { it.id }).distinct()
            val latestMs = mergedIds.maxOf { metaById.getValue(it).savedAtMs }
            resultById[albumId] = existing.copy(trackIds = mergedIds, savedAtMs = latestMs)
        } else {
            val sorted = group.sortedByDescending { it.savedAtMs }
            val primary = sorted.firstOrNull { it.albumTitle.isNotBlank() } ?: sorted.first()
            val coverMeta = sorted.firstOrNull { !it.cover.isNullOrBlank() } ?: primary
            resultById[albumId] = OfflineAlbumMeta(
                id = albumId,
                title = primary.albumTitle.ifBlank { primary.title },
                artists = primary.artists,
                year = sorted.firstNotNullOfOrNull { it.year },
                cover = coverMeta.cover.orEmpty(),
                trackIds = group.map { it.id },
                savedAtMs = sorted.maxOf { it.savedAtMs },
            )
        }
    }

    return resultById.values.sortedByDescending { it.savedAtMs }
}

fun buildDownloadedPlaylists(
    metas: List<OfflineTrackMeta>,
    savedPlaylists: List<OfflinePlaylistMeta>,
    likedTrackIds: Set<String>,
    likesTitle: String,
): List<OfflinePlaylistMeta> {
    if (metas.isEmpty()) return emptyList()
    val metaById = metas.associateBy { it.id }
    val resultByTarget = LinkedHashMap<String, OfflinePlaylistMeta>()

    for (saved in savedPlaylists) {
        if (saved.target.isBlank()) continue
        val activeIds = saved.trackIds.filter { it in metaById }.distinct()
        if (activeIds.isEmpty()) continue
        val latestMs = activeIds.maxOf { metaById.getValue(it).savedAtMs }
        resultByTarget[saved.target] = saved.copy(
            trackIds = activeIds,
            savedAtMs = latestMs,
        )
    }

    val downloadedLikedMetas = metas.filter { it.id in likedTrackIds }
    if (downloadedLikedMetas.isNotEmpty()) {
        val existingLikes = resultByTarget["likes"]
        val likedIds = if (existingLikes != null) {
            (existingLikes.trackIds + downloadedLikedMetas.map { it.id }).distinct()
        } else {
            downloadedLikedMetas.sortedByDescending { it.savedAtMs }.map { it.id }
        }
        val latestLikedMs = likedIds.maxOf { metaById.getValue(it).savedAtMs }
        val cover = existingLikes?.cover?.takeIf { it.isNotBlank() }
            ?: downloadedLikedMetas.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }.orEmpty()
        resultByTarget["likes"] = (existingLikes ?: OfflinePlaylistMeta(
            target = "likes",
            title = likesTitle,
            kind = "3",
            isLikes = true,
            isCreatedByUser = true,
        )).copy(
            title = existingLikes?.title?.ifBlank { likesTitle } ?: likesTitle,
            cover = cover,
            isLikes = true,
            isCreatedByUser = true,
            trackIds = likedIds,
            savedAtMs = latestLikedMs,
        )
    }

    return resultByTarget.values.sortedByDescending { it.savedAtMs }
}

fun OfflineMusicStore.localTrackCoverUri(trackId: String): String? =
    trackId.takeIf { it.isNotBlank() }?.let { artworkUri(OfflineArtwork.trackKey(it)) }

fun OfflineMusicStore.localArtistCoverUri(artistId: String): String? =
    artistId.takeIf { it.isNotBlank() }?.let { artworkUri(OfflineArtwork.artistKey(it)) }

fun buildDownloadedArtists(metas: List<OfflineTrackMeta>): List<OfflineArtistSummary> {
    if (metas.isEmpty()) return emptyList()
    class ArtistAcc(
        val id: String,
        var name: String,
        var fallbackCover: String,
        val trackIds: MutableList<String> = mutableListOf(),
        val seenTrackIds: MutableSet<String> = HashSet(),
        var totalDurationMs: Long = 0L,
        var latestSavedAtMs: Long = Long.MIN_VALUE,
    )
    val byKey = LinkedHashMap<String, ArtistAcc>()
    for (meta in metas) {
        val pairs: List<Pair<String, String>> = if (meta.artistIds.isNotEmpty() || meta.artistNames.isNotEmpty()) {
            val count = maxOf(meta.artistIds.size, meta.artistNames.size)
            (0 until count).mapNotNull { idx ->
                val aId = meta.artistIds.getOrNull(idx)?.trim().orEmpty()
                val aName = meta.artistNames.getOrNull(idx)?.trim().orEmpty()
                if (aId.isEmpty() && aName.isEmpty()) null else aId to aName
            }
        } else {
            meta.artists.split(',')
                .mapNotNull { part -> part.trim().takeIf { it.isNotEmpty() }?.let { "" to it } }
        }
        val localTrackCover = OfflineMusicStore.localTrackCoverUri(meta.id)
        val trackCover = localTrackCover ?: meta.cover?.takeIf { it.isNotBlank() }.orEmpty()
        for ((idx, pair) in pairs.withIndex()) {
            val (rawId, rawName) = pair
            val key = if (rawId.isNotEmpty()) "id:$rawId" else "name:${rawName.lowercase()}"
            val localArtistCover = OfflineMusicStore.localArtistCoverUri(rawId)
            val resolvedCover = localArtistCover
                ?: meta.artistCovers.getOrNull(idx)?.takeIf { it.isNotBlank() }
                ?: trackCover
            val acc = byKey.getOrPut(key) {
                ArtistAcc(
                    id = rawId,
                    name = rawName.ifBlank { rawId },
                    fallbackCover = resolvedCover,
                )
            }
            if (acc.name.isBlank() && rawName.isNotBlank()) acc.name = rawName
            if (localArtistCover != null && !acc.fallbackCover.startsWith("file:", ignoreCase = true)) {
                acc.fallbackCover = localArtistCover
            } else if (acc.fallbackCover.isBlank() && resolvedCover.isNotBlank()) {
                acc.fallbackCover = resolvedCover
            }
            if (acc.seenTrackIds.add(meta.id)) {
                acc.trackIds.add(meta.id)
                acc.totalDurationMs += meta.durationMs.coerceAtLeast(0L)
            }
            if (meta.savedAtMs > acc.latestSavedAtMs) {
                acc.latestSavedAtMs = meta.savedAtMs
            }
        }
    }
    return byKey.values
        .map { acc ->
            OfflineArtistSummary(
                id = acc.id,
                name = acc.name,
                fallbackCover = acc.fallbackCover,
                trackIds = acc.trackIds.toList(),
                totalDurationMs = acc.totalDurationMs,
                latestSavedAtMs = if (acc.latestSavedAtMs == Long.MIN_VALUE) 0L else acc.latestSavedAtMs,
            )
        }
        .sortedByDescending { it.latestSavedAtMs }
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

    fun replacementFileName(fileName: String, savedAtMs: Long, version: Int = 1): String {
        val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
        val suffix = if (version <= 1) "-$savedAtMs" else "-$savedAtMs-$version"
        return fileName.substring(0, dot) + suffix + fileName.substring(dot)
    }
}

/**
 * Cross-platform local storage for tracks downloaded for offline listening.
 */
expect object OfflineMusicStore {
    fun loadIndex(): List<OfflineTrackMeta>
    fun localFilePath(trackId: String): String?
    fun isDownloaded(trackId: String): Boolean
    fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String>
    fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean
    fun saveArtwork(key: String, bytes: ByteArray): Boolean
    fun artworkUri(key: String): String?
    fun removeTrack(trackId: String): Boolean
    fun clearAll(): Boolean
    fun totalSizeBytes(): Long
    fun readCollectionsJson(): String?
    fun writeCollectionsJson(raw: String): Boolean
    fun clearCollectionsJson(): Boolean
}
