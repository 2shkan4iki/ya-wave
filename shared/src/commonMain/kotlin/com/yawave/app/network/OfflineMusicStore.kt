package com.yawave.app.network

import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class OfflineTrackOwner { Manual, AutoLikes, AutoWave }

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
    val owners: Set<OfflineTrackOwner> = setOf(
        if (isAutoDownloaded) OfflineTrackOwner.AutoWave else OfflineTrackOwner.Manual,
    ),
    val accountUid: String = "",
    val kind: String = "",
    val r128I: Float? = null,
    val r128Tp: Float? = null,
) {
    val hasManualOwnership: Boolean get() = OfflineTrackOwner.Manual in owners
    val hasAutomaticOwnership: Boolean get() = owners.any { it != OfflineTrackOwner.Manual }
    val isAutomaticOnly: Boolean get() = hasAutomaticOwnership && !hasManualOwnership

    fun visibleTo(uid: String): Boolean =
        (accountUid.isBlank() && hasManualOwnership) || (uid.isNotBlank() && accountUid == uid)

    internal fun withOwners(updatedOwners: Set<OfflineTrackOwner>): OfflineTrackMeta = copy(
        owners = updatedOwners,
        isAutoDownloaded = updatedOwners.isNotEmpty() && OfflineTrackOwner.Manual !in updatedOwners,
    )

    internal fun preservingOwners(previous: OfflineTrackMeta?): OfflineTrackMeta {
        if (previous == null || (previous.accountUid.isNotBlank() && previous.accountUid != accountUid)) {
            return withOwners(owners)
        }
        return withOwners(owners + previous.owners)
    }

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
        kind = kind,
        r128I = r128I,
        r128Tp = r128Tp,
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
            kind = track.kind,
            r128I = track.r128I,
            r128Tp = track.r128Tp,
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
    fun albumKey(albumId: String): String = "album-cover-${OfflineIndexCodec.sanitizeTrackId(albumId)}"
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
    val accountUid: String = "",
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
    val accountUid: String = "",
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
    val r128I: Float? = null,
    val r128Tp: Float? = null,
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
            r128I = r128I,
            r128Tp = r128Tp,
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
            r128I = track.r128I,
            r128Tp = track.r128Tp,
        )
    }
}

@Serializable
data class OfflineArtistMeta(
    val id: String,
    val name: String,
    val cover: String? = null,
    val listeners: String = "",
    val description: String = "",
    val popularTrackIds: List<String> = emptyList(),
    val trackIds: List<String> = emptyList(),
    val studioAlbumIds: List<String> = emptyList(),
    val albumIds: List<String> = emptyList(),
    val compilationAlbumIds: List<String> = emptyList(),
    val savedAtMs: Long = 0L,
    val accountUid: String = "",
)

@Serializable
data class OfflineCollectionsIndex(
    val playlists: List<OfflinePlaylistMeta> = emptyList(),
    val albums: List<OfflineAlbumMeta> = emptyList(),
    val artists: List<OfflineArtistMeta> = emptyList(),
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
    val albumCount: Int = 0,
    val isExplicitlySaved: Boolean = false,
)

object OfflineCollectionsStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = SyncReLock()
    private var cachedIndex: OfflineCollectionsIndex? = null

    private inline fun <T> withLock(block: () -> T): T = lock.withLock(block)

    private fun loadUnlocked(): OfflineCollectionsIndex {
        cachedIndex?.let { return it }
        val raw = runCatching { OfflineMusicStore.readCollectionsJson() }.getOrNull()
        val loaded = if (raw.isNullOrBlank()) {
            OfflineCollectionsIndex()
        } else {
            runCatching { json.decodeFromString<OfflineCollectionsIndex>(raw) }
                .getOrDefault(OfflineCollectionsIndex())
        }
        cachedIndex = loaded
        return loaded
    }

    private fun saveUnlocked(index: OfflineCollectionsIndex) {
        cachedIndex = index
        runCatching {
            val encoded = json.encodeToString(index)
            OfflineMusicStore.writeCollectionsJson(encoded)
        }
    }

    internal fun invalidateCache() = withLock {
        cachedIndex = null
    }

    fun load(): OfflineCollectionsIndex = withLock { loadUnlocked() }

    fun load(accountUid: String): OfflineCollectionsIndex = withLock {
        val current = loadUnlocked()
        current.copy(
            playlists = current.playlists.filter { it.accountUid == accountUid },
            albums = current.albums.filter { it.accountUid == accountUid },
            artists = current.artists.filter { it.accountUid == accountUid },
        )
    }

    fun save(index: OfflineCollectionsIndex) = withLock {
        saveUnlocked(index)
    }

    fun upsertPlaylist(meta: OfflinePlaylistMeta, accountUid: String = meta.accountUid) = withLock {
        if (meta.target.isBlank()) return@withLock
        val current = loadUnlocked()
        val updated = current.playlists.filterNot { it.target == meta.target && it.accountUid == accountUid } +
            meta.copy(accountUid = accountUid)
        saveUnlocked(current.copy(playlists = updated))
    }

    fun upsertAlbum(meta: OfflineAlbumMeta, accountUid: String = meta.accountUid) = withLock {
        if (meta.id.isBlank()) return@withLock
        val current = loadUnlocked()
        val updated = current.albums.filterNot { it.id == meta.id && it.accountUid == accountUid } +
            meta.copy(accountUid = accountUid)
        saveUnlocked(current.copy(albums = updated))
    }

    fun upsertArtist(meta: OfflineArtistMeta, accountUid: String = meta.accountUid) = withLock {
        if (meta.id.isBlank()) return@withLock
        val current = loadUnlocked()
        val updated = current.artists.filterNot { it.id == meta.id && it.accountUid == accountUid } +
            meta.copy(accountUid = accountUid)
        saveUnlocked(current.copy(artists = updated))
    }

    fun upsertArtistWithAlbums(
        artistMeta: OfflineArtistMeta,
        albumMetas: List<OfflineAlbumMeta> = emptyList(),
        accountUid: String,
    ) = withLock {
        val current = loadUnlocked()
        var updated = current
        if (artistMeta.id.isNotBlank()) {
            updated = updated.copy(
                artists = updated.artists.filterNot { it.id == artistMeta.id && it.accountUid == accountUid } +
                    artistMeta.copy(accountUid = accountUid),
            )
        }
        if (albumMetas.isNotEmpty()) {
            val validAlbums = albumMetas.filter { it.id.isNotBlank() }
            if (validAlbums.isNotEmpty()) {
                val newAlbumIds = validAlbums.mapTo(HashSet()) { it.id }
                updated = updated.copy(
                    albums = updated.albums.filterNot { it.id in newAlbumIds && it.accountUid == accountUid } +
                        validAlbums.map { it.copy(accountUid = accountUid) },
                )
            }
        }
        if (updated != current) {
            saveUnlocked(updated)
        }
    }

    fun upsertArtistWithAlbumsAndPendingTracks(
        artistMeta: OfflineArtistMeta,
        albumMetas: List<OfflineAlbumMeta> = emptyList(),
        accountUid: String,
        tracks: List<Track>,
        automaticTrackIds: Set<String> = emptySet(),
    ) = withLock {
        val current = loadUnlocked()
        var updated = current
        if (artistMeta.id.isNotBlank()) {
            updated = updated.copy(
                artists = updated.artists.filterNot { it.id == artistMeta.id && it.accountUid == accountUid } +
                    artistMeta.copy(accountUid = accountUid),
            )
        }
        if (albumMetas.isNotEmpty()) {
            val validAlbums = albumMetas.filter { it.id.isNotBlank() }
            if (validAlbums.isNotEmpty()) {
                val newAlbumIds = validAlbums.mapTo(HashSet()) { it.id }
                updated = updated.copy(
                    albums = updated.albums.filterNot { it.id in newAlbumIds && it.accountUid == accountUid } +
                        validAlbums.map { it.copy(accountUid = accountUid) },
                )
            }
        }
        val pending = tracks.filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .map { OfflinePendingTrack.fromTrack(it, automatic = it.id in automaticTrackIds) }
        if (updated.pendingTracks != pending) {
            updated = updated.copy(pendingTracks = pending)
        }
        if (updated != current) {
            saveUnlocked(updated)
        }
    }

    fun removeArtist(artistId: String, accountUid: String) = withLock {
        if (artistId.isBlank()) return@withLock
        val current = loadUnlocked()
        val updated = current.artists.filterNot { it.id == artistId && it.accountUid == accountUid }
        if (updated.size != current.artists.size) {
            saveUnlocked(current.copy(artists = updated))
        }
    }

    fun loadPendingTracks(): List<Track> =
        load().pendingTracks.filter { it.id.isNotBlank() }.map(OfflinePendingTrack::toTrack)

    fun savePendingTracks(tracks: List<Track>, automaticTrackIds: Set<String> = emptySet()) = withLock {
        val current = loadUnlocked()
        val pending = tracks.filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .map { OfflinePendingTrack.fromTrack(it, automatic = it.id in automaticTrackIds) }
        if (current.pendingTracks == pending) return@withLock
        saveUnlocked(current.copy(pendingTracks = pending))
    }

    fun upsertCollection(
        playlistMeta: OfflinePlaylistMeta? = null,
        albumMeta: OfflineAlbumMeta? = null,
        accountUid: String,
    ) = withLock {
        val current = loadUnlocked()
        var updated = current
        if (playlistMeta != null && playlistMeta.target.isNotBlank()) {
            updated = updated.copy(
                playlists = updated.playlists.filterNot { it.target == playlistMeta.target && it.accountUid == accountUid } +
                    playlistMeta.copy(accountUid = accountUid),
            )
        }
        if (albumMeta != null && albumMeta.id.isNotBlank()) {
            updated = updated.copy(
                albums = updated.albums.filterNot { it.id == albumMeta.id && it.accountUid == accountUid } +
                    albumMeta.copy(accountUid = accountUid),
            )
        }
        if (updated != current) {
            saveUnlocked(updated)
        }
    }

    fun upsertCollectionAndPendingTracks(
        playlistMeta: OfflinePlaylistMeta? = null,
        albumMeta: OfflineAlbumMeta? = null,
        accountUid: String,
        tracks: List<Track>,
        automaticTrackIds: Set<String> = emptySet(),
    ) = withLock {
        val current = loadUnlocked()
        var updated = current
        if (playlistMeta != null && playlistMeta.target.isNotBlank()) {
            updated = updated.copy(
                playlists = updated.playlists.filterNot { it.target == playlistMeta.target && it.accountUid == accountUid } +
                    playlistMeta.copy(accountUid = accountUid),
            )
        }
        if (albumMeta != null && albumMeta.id.isNotBlank()) {
            updated = updated.copy(
                albums = updated.albums.filterNot { it.id == albumMeta.id && it.accountUid == accountUid } +
                    albumMeta.copy(accountUid = accountUid),
            )
        }
        val pending = tracks.filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .map { OfflinePendingTrack.fromTrack(it, automatic = it.id in automaticTrackIds) }
        if (updated.pendingTracks != pending) {
            updated = updated.copy(pendingTracks = pending)
        }
        if (updated != current) {
            saveUnlocked(updated)
        }
    }

    fun bindLegacy(accountUid: String) = withLock {
        if (accountUid.isBlank()) return@withLock
        val current = loadUnlocked()
        val scopedPlaylists = current.playlists.filter { it.accountUid.isNotBlank() }
        val scopedAlbums = current.albums.filter { it.accountUid.isNotBlank() }
        val scopedArtists = current.artists.filter { it.accountUid.isNotBlank() }
        val legacyPlaylists = current.playlists.filter { it.accountUid.isBlank() }
        val legacyAlbums = current.albums.filter { it.accountUid.isBlank() }
        val legacyArtists = current.artists.filter { it.accountUid.isBlank() }
        if (legacyPlaylists.isEmpty() && legacyAlbums.isEmpty() && legacyArtists.isEmpty()) return@withLock
        saveUnlocked(current.copy(
            playlists = (scopedPlaylists + legacyPlaylists.map { it.copy(accountUid = accountUid) })
                .distinctBy { OfflineIndexCodec.storageKey(it.target, it.accountUid) },
            albums = (scopedAlbums + legacyAlbums.map { it.copy(accountUid = accountUid) })
                .distinctBy { OfflineIndexCodec.storageKey(it.id, it.accountUid) },
            artists = (scopedArtists + legacyArtists.map { it.copy(accountUid = accountUid) })
                .distinctBy { OfflineIndexCodec.storageKey(it.id, it.accountUid) },
        ))
    }

    fun clear(accountUid: String) = withLock {
        val current = loadUnlocked()
        saveUnlocked(current.copy(
            playlists = current.playlists.filterNot { it.accountUid == accountUid },
            albums = current.albums.filterNot { it.accountUid == accountUid },
            artists = current.artists.filterNot { it.accountUid == accountUid },
        ))
    }

    fun clear() = withLock {
        cachedIndex = null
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
        val localCover = OfflineMusicStore.localAlbumCoverUri(saved.id)
        resultById[saved.id] = saved.copy(
            title = saved.title.ifBlank { firstMeta.albumTitle.ifBlank { firstMeta.title } },
            artists = saved.artists.ifBlank { firstMeta.artists },
            year = saved.year ?: firstMeta.year,
            cover = localCover ?: saved.cover.ifBlank { firstMeta.cover.orEmpty() },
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
            val localCover = OfflineMusicStore.localAlbumCoverUri(albumId)
            resultById[albumId] = OfflineAlbumMeta(
                id = albumId,
                title = primary.albumTitle.ifBlank { primary.title },
                artists = primary.artists,
                year = sorted.firstNotNullOfOrNull { it.year },
                cover = localCover ?: coverMeta.cover.orEmpty(),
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

fun OfflineMusicStore.localTrackCoverPath(trackId: String): String? =
    localTrackCoverUri(trackId)?.let(::fileUriToLocalPath)

internal fun fileUriToLocalPath(uri: String): String? {
    val trimmed = uri.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val rawPath = when {
        trimmed.startsWith("file://localhost/", ignoreCase = true) -> trimmed.substring("file://localhost".length)
        trimmed.startsWith("file://", ignoreCase = true) -> trimmed.substring("file://".length)
        trimmed.startsWith("file:/", ignoreCase = true) -> "/" + trimmed.substring("file:/".length).trimStart('/')
        else -> trimmed
    }
    val decoded = decodePercentEncodedUtf8(rawPath)
    val normalized = if (decoded.length >= 3 && decoded[0] == '/' && decoded[1].isLetter() && decoded[2] == ':') {
        decoded.substring(1)
    } else {
        decoded
    }
    return normalized.takeIf { it.isNotBlank() }
}

private fun decodePercentEncodedUtf8(input: String): String {
    if ('%' !in input) return input
    val bytes = ArrayList<Byte>(input.length)
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '%' && i + 2 < input.length) {
            val hi = input[i + 1].digitToIntOrNull(16)
            val lo = input[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                bytes.add(((hi shl 4) or lo).toByte())
                i += 3
                continue
            }
        }
        for (b in ch.toString().encodeToByteArray()) {
            bytes.add(b)
        }
        i++
    }
    return bytes.toByteArray().decodeToString()
}

fun OfflineMusicStore.localArtistCoverUri(artistId: String): String? =
    artistId.takeIf { it.isNotBlank() }?.let { artworkUri(OfflineArtwork.artistKey(it)) }

fun OfflineMusicStore.localAlbumCoverUri(albumId: String): String? =
    albumId.takeIf { it.isNotBlank() }?.let { artworkUri(OfflineArtwork.albumKey(it)) }

fun buildDownloadedArtists(
    metas: List<OfflineTrackMeta>,
    savedArtists: List<OfflineArtistMeta> = emptyList(),
    downloadedAlbums: List<OfflineAlbumMeta> = emptyList(),
): List<OfflineArtistSummary> {
    if (metas.isEmpty() && savedArtists.isEmpty()) return emptyList()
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

    val metaById = metas.associateBy { it.id }
    val downloadedAlbumIds = downloadedAlbums.mapTo(HashSet()) { it.id }
    val savedById = LinkedHashMap<String, OfflineArtistMeta>()
    for (saved in savedArtists) {
        if (saved.id.isNotBlank()) {
            savedById[saved.id] = saved
        }
    }

    val result = mutableListOf<OfflineArtistSummary>()
    val emittedSavedIds = HashSet<String>()

    for (acc in byKey.values) {
        val saved = acc.id.takeIf { it.isNotBlank() }?.let(savedById::get)
        if (saved != null) {
            emittedSavedIds.add(saved.id)
            val localArtistCover = OfflineMusicStore.localArtistCoverUri(saved.id)
            val resolvedCover = localArtistCover
                ?: saved.cover?.takeIf { it.isNotBlank() }
                ?: acc.fallbackCover
            val savedDownloadedTrackIds = saved.trackIds.filter { it.isNotBlank() && it in metaById.keys }
            val mergedTrackIds = (savedDownloadedTrackIds + acc.trackIds).filter { it.isNotBlank() }.distinct()
            val explicitAlbumIds = (saved.studioAlbumIds + saved.albumIds + saved.compilationAlbumIds)
                .filter { it.isNotBlank() && it in downloadedAlbumIds }
                .distinct()
            val matchingDownloadedAlbums = downloadedAlbums
                .filter { alb -> alb.trackIds.any { it in acc.seenTrackIds } }
                .map { it.id }
            val latest = maxOf(acc.latestSavedAtMs, saved.savedAtMs)
            result += OfflineArtistSummary(
                id = saved.id,
                name = saved.name.ifBlank { acc.name }.ifBlank { saved.id },
                fallbackCover = resolvedCover,
                trackIds = mergedTrackIds,
                totalDurationMs = acc.totalDurationMs,
                latestSavedAtMs = if (latest == Long.MIN_VALUE) 0L else latest,
                albumCount = (explicitAlbumIds + matchingDownloadedAlbums).distinct().size,
                isExplicitlySaved = true,
            )
        } else {
            val matchingDownloadedAlbumsCount = downloadedAlbums.count { alb ->
                alb.trackIds.any { it in acc.seenTrackIds }
            }
            result += OfflineArtistSummary(
                id = acc.id,
                name = acc.name,
                fallbackCover = acc.fallbackCover,
                trackIds = acc.trackIds.toList(),
                totalDurationMs = acc.totalDurationMs,
                latestSavedAtMs = if (acc.latestSavedAtMs == Long.MIN_VALUE) 0L else acc.latestSavedAtMs,
                albumCount = matchingDownloadedAlbumsCount,
                isExplicitlySaved = false,
            )
        }
    }

    for ((artistId, saved) in savedById) {
        if (artistId in emittedSavedIds) continue
        val localArtistCover = OfflineMusicStore.localArtistCoverUri(artistId)
        val resolvedCover = localArtistCover ?: saved.cover?.takeIf { it.isNotBlank() }.orEmpty()
        val downloadedTrackIds = saved.trackIds.filter { it.isNotBlank() && it in metaById.keys }.distinct()
        val downloadedTrackSet = downloadedTrackIds.toHashSet()
        val explicitAlbumIds = (saved.studioAlbumIds + saved.albumIds + saved.compilationAlbumIds)
            .filter { it.isNotBlank() && it in downloadedAlbumIds }
            .distinct()
        val extraDownloadedAlbums = downloadedAlbums
            .filter { it.id !in explicitAlbumIds && it.trackIds.any { tId -> tId in downloadedTrackSet } }
            .map { it.id }
        result += OfflineArtistSummary(
            id = artistId,
            name = saved.name.ifBlank { artistId },
            fallbackCover = resolvedCover,
            trackIds = downloadedTrackIds,
            totalDurationMs = downloadedTrackIds.sumOf { metaById.getValue(it).durationMs.coerceAtLeast(0L) },
            latestSavedAtMs = saved.savedAtMs,
            albumCount = (explicitAlbumIds + extraDownloadedAlbums).distinct().size,
            isExplicitlySaved = true,
        )
    }

    return result.sortedByDescending { it.latestSavedAtMs }
}

internal object OfflineIndexCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(entries: List<OfflineTrackMeta>): String = json.encodeToString(entries)

    fun decode(raw: String): List<OfflineTrackMeta> =
        runCatching { json.decodeFromString<List<OfflineTrackMeta>>(raw) }.getOrDefault(emptyList())

    fun encodeLyrics(lyrics: OfflineLyricsData): String = json.encodeToString(lyrics)

    fun decodeLyrics(raw: String): OfflineLyricsData? =
        runCatching { json.decodeFromString<OfflineLyricsData>(raw) }.getOrNull()

    private val SAFE_TRACK_ID_REGEX = Regex("[^A-Za-z0-9._-]")

    fun sanitizeTrackId(trackId: String): String =
        trackId.trim().replace(SAFE_TRACK_ID_REGEX, "_")

    fun replacementFileName(fileName: String, savedAtMs: Long, version: Int = 1): String {
        val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
        val suffix = if (version <= 1) "-$savedAtMs" else "-$savedAtMs-$version"
        return fileName.substring(0, dot) + suffix + fileName.substring(dot)
    }

    fun fileName(meta: OfflineTrackMeta): String {
        require(meta.id.isNotBlank()) { "Track ID is empty" }
        val requested = meta.fileName.ifBlank { "${sanitizeTrackId(meta.id)}.mp3" }
        return sanitizeTrackId(requested).also {
            require(it.isNotBlank() && it != "." && it != "..") { "Invalid offline file name" }
        }
    }

    fun storageKey(trackId: String, accountUid: String): String = "${accountUid.length}:$accountUid:$trackId"

    fun bindLegacy(entries: List<OfflineTrackMeta>, accountUid: String): List<OfflineTrackMeta> {
        require(accountUid.isNotBlank()) { "Account UID is empty" }
        val migrated = entries.filterNot { it.accountUid.isBlank() && it.hasManualOwnership }
            .associateBy { storageKey(it.id, it.accountUid) }.toMutableMap()
        for (legacy in entries.filter { it.accountUid.isBlank() && it.hasManualOwnership }) {
            val key = storageKey(legacy.id, accountUid)
            val existing = migrated[key]
            migrated[key] = if (existing == null) legacy.copy(accountUid = accountUid)
            else existing.withOwners(existing.owners + legacy.owners)
        }
        return migrated.values.toList()
    }
}

internal expect val offlineIoDispatcher: CoroutineDispatcher

internal expect object OfflineMusicStorePlatform {
    fun baseDirPath(): String?
    fun ensureDirectory(path: String): Boolean
    fun resolvePath(dir: String, name: String): String
    fun fileExists(path: String): Boolean
    fun isRegularFile(path: String): Boolean
    fun directoryExists(path: String): Boolean
    fun deleteFile(path: String): Boolean
    fun deleteDirRecursively(path: String): Boolean
    fun readIndexText(baseDir: String): String?
    fun writeIndexTextAtomic(baseDir: String, content: String): Boolean
    fun readTextFile(path: String): String?
    fun writeTextFileAtomic(path: String, content: String): Boolean
    fun writeBytesAtomic(path: String, bytes: ByteArray): Boolean
    fun writeTempBytes(path: String, bytes: ByteArray): Long
    fun copyTempFile(sourcePath: String, destPath: String): Long
    fun moveOrCopyTempFile(sourcePath: String, destPath: String): Long
    fun moveAtomic(sourcePath: String, targetPath: String): Boolean
    fun uniqueStagingName(meta: OfflineTrackMeta): String
    fun readableFileUri(path: String): String?
    fun fileUri(path: String): String
    fun listFileNames(dir: String): Set<String>
}

/**
 * Cross-platform local storage for tracks downloaded for offline listening.
 */
object OfflineMusicStore {
    private const val TRACKS_DIR = "tracks"
    private const val ARTWORK_DIR = "artwork"
    private const val LYRICS_DIR = "lyrics"
    internal const val INDEX_FILE = "index.json"
    internal const val COLLECTIONS_FILE = "offline_collections.json"

    private val lock = SyncReLock()
    private val metaById = LinkedHashMap<String, OfflineTrackMeta>()
    private val leases = mutableMapOf<String, Int>()
    private val pendingDeletion = mutableSetOf<String>()
    private var loaded = false
    private var loadedBaseDir: String? = null
    private var cachedIndex: List<OfflineTrackMeta>? = null
    private var artworkCacheBaseDir: String? = null
    private var artworkFileNames: MutableSet<String>? = null

    private fun ensureArtworkCacheLocked(base: String): MutableSet<String> {
        val existing = artworkFileNames
        if (existing != null && artworkCacheBaseDir == base) return existing
        val dir = OfflineMusicStorePlatform.resolvePath(base, ARTWORK_DIR)
        val listed = OfflineMusicStorePlatform.listFileNames(dir).toMutableSet()
        artworkCacheBaseDir = base
        artworkFileNames = listed
        return listed
    }

    private fun ensureLoadedLocked() {
        val base = OfflineMusicStorePlatform.baseDirPath()
        if (loaded && loadedBaseDir == base) return
        loaded = true
        loadedBaseDir = base
        metaById.clear()
        cachedIndex = null
        if (base == null) return
        val raw = OfflineMusicStorePlatform.readIndexText(base) ?: return
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        for (entry in OfflineIndexCodec.decode(raw)) {
            if (entry.id.isBlank() || entry.fileName.isBlank()) continue
            val trackPath = OfflineMusicStorePlatform.resolvePath(tDir, entry.fileName)
            if (OfflineMusicStorePlatform.isRegularFile(trackPath)) {
                metaById[OfflineIndexCodec.storageKey(entry.id, entry.accountUid)] = entry
            }
        }
    }

    private fun persistIndexLocked(baseDir: String): Boolean {
        val sorted = metaById.values.sortedByDescending { it.savedAtMs }
        val indexEntries = sorted.map { entry ->
            val inlineLyrics = entry.lyrics ?: return@map entry
            val sidecarPath = lyricsFilePath(baseDir, entry.id)
            val hasSidecar = OfflineMusicStorePlatform.isRegularFile(sidecarPath) ||
                writeLyricsSidecarLocked(baseDir, entry.id, inlineLyrics)
            if (hasSidecar) entry.copy(lyrics = null) else entry
        }
        val ok = OfflineMusicStorePlatform.writeIndexTextAtomic(baseDir, OfflineIndexCodec.encode(indexEntries))
        cachedIndex = if (ok) sorted else null
        return ok
    }

    private fun lyricsFilePath(baseDir: String, trackId: String): String {
        val dir = OfflineMusicStorePlatform.resolvePath(baseDir, LYRICS_DIR)
        return OfflineMusicStorePlatform.resolvePath(dir, "${OfflineIndexCodec.sanitizeTrackId(trackId)}.json")
    }

    private fun writeLyricsSidecarLocked(baseDir: String, trackId: String, lyrics: OfflineLyricsData): Boolean {
        if (trackId.isBlank()) return false
        val dir = OfflineMusicStorePlatform.resolvePath(baseDir, LYRICS_DIR)
        if (!OfflineMusicStorePlatform.ensureDirectory(dir)) return false
        return OfflineMusicStorePlatform.writeTextFileAtomic(
            lyricsFilePath(baseDir, trackId),
            OfflineIndexCodec.encodeLyrics(lyrics),
        )
    }

    private fun readLyricsSidecarLocked(baseDir: String, trackId: String): OfflineLyricsData? {
        if (trackId.isBlank()) return null
        val raw = OfflineMusicStorePlatform.readTextFile(lyricsFilePath(baseDir, trackId)) ?: return null
        return OfflineIndexCodec.decodeLyrics(raw)
    }

    private fun deleteLyricsSidecarIfUnusedLocked(baseDir: String, trackId: String) {
        if (trackId.isBlank()) return
        if (metaById.values.any { it.id == trackId }) return
        val path = lyricsFilePath(baseDir, trackId)
        OfflineMusicStorePlatform.deleteFile("$path.tmp")
        OfflineMusicStorePlatform.deleteFile(path)
    }

    private fun findUnscopedLocked(trackId: String): OfflineTrackMeta? {
        ensureLoadedLocked()
        return metaById[OfflineIndexCodec.storageKey(trackId, "")]
            ?: metaById.values.singleOrNull { it.id == trackId }
    }

    private fun deleteWhenUnusedLocked(path: String) {
        if ((leases[path] ?: 0) > 0) pendingDeletion += path
        else OfflineMusicStorePlatform.deleteFile(path)
    }

    fun loadIndex(): List<OfflineTrackMeta> = lock.withLock {
        ensureLoadedLocked()
        cachedIndex ?: metaById.values.sortedByDescending { it.savedAtMs }.also { cachedIndex = it }
    }

    fun loadIndex(accountUid: String): List<OfflineTrackMeta> = loadIndex().filter {
        it.accountUid == accountUid && (accountUid.isNotBlank() || it.hasManualOwnership)
    }

    /** Claims legacy manual files once, after the authenticated UID becomes known; blank UIDs are ignored. */
    fun bindLegacy(accountUid: String): Boolean = lock.withLock {
        if (accountUid.isBlank()) return@withLock false
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return@withLock false
        val previous = metaById.toMap()
        val migrated = OfflineIndexCodec.bindLegacy(previous.values.toList(), accountUid)
        metaById.clear()
        migrated.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
        if (!persistIndexLocked(base)) {
            metaById.clear()
            metaById.putAll(previous)
            return@withLock false
        }
        val retainedFiles = migrated.mapTo(mutableSetOf()) { it.fileName }
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        previous.values.map { it.fileName }.distinct().filterNot { it in retainedFiles }
            .forEach { deleteWhenUnusedLocked(OfflineMusicStorePlatform.resolvePath(tDir, it)) }
        true
    }

    fun localFilePath(trackId: String): String? = lock.withLock {
        val entry = findUnscopedLocked(trackId) ?: return@withLock null
        localFilePath(trackId, entry.accountUid)
    }

    fun localFilePath(trackId: String, accountUid: String): String? = lock.withLock {
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return@withLock null
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@withLock null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@withLock null
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        OfflineMusicStorePlatform.resolvePath(tDir, entry.fileName)
    }

    fun trackMeta(trackId: String, accountUid: String = ""): OfflineTrackMeta? = lock.withLock {
        ensureLoadedLocked()
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@withLock null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@withLock null
        entry
    }

    fun trackLyrics(trackId: String, accountUid: String = ""): OfflineLyricsData? = lock.withLock {
        if (trackId.isBlank()) return@withLock null
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return@withLock null
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val entry = metaById[key] ?: return@withLock null
        if (accountUid.isBlank() && !entry.hasManualOwnership) return@withLock null
        entry.lyrics ?: readLyricsSidecarLocked(base, trackId)
    }

    fun updateTrackLyrics(trackId: String, lyrics: OfflineLyricsData?, accountUid: String = ""): Boolean = lock.withLock {
        if (trackId.isBlank()) return@withLock false
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return@withLock false
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val existing = metaById[key] ?: return@withLock false
        val ok = if (lyrics != null) {
            writeLyricsSidecarLocked(base, trackId, lyrics)
        } else {
            if (metaById.values.none { it.id == trackId && it.accountUid != accountUid }) {
                val path = lyricsFilePath(base, trackId)
                OfflineMusicStorePlatform.deleteFile("$path.tmp")
                OfflineMusicStorePlatform.deleteFile(path)
            }
            true
        }
        if (ok) {
            metaById[key] = existing.copy(lyrics = lyrics)
            cachedIndex = null
        }
        ok
    }

    /** Retains the audio file until releaseTrack is called, including during cache eviction. */
    fun acquireTrack(trackId: String): String? = lock.withLock {
        val path = localFilePath(trackId) ?: return@withLock null
        leases[path] = (leases[path] ?: 0) + 1
        path
    }

    fun acquireTrack(trackId: String, accountUid: String): String? = lock.withLock {
        val path = localFilePath(trackId, accountUid) ?: return@withLock null
        leases[path] = (leases[path] ?: 0) + 1
        path
    }

    fun releaseTrack(path: String): Unit = lock.withLock {
        val remaining = (leases[path] ?: return@withLock) - 1
        if (remaining > 0) leases[path] = remaining else {
            leases.remove(path)
            if (pendingDeletion.remove(path)) OfflineMusicStorePlatform.deleteFile(path)
        }
    }

    fun isDownloaded(trackId: String): Boolean = lock.withLock {
        val entry = findUnscopedLocked(trackId) ?: return@withLock false
        entry.accountUid.isNotBlank() || entry.hasManualOwnership
    }

    fun isDownloaded(trackId: String, accountUid: String): Boolean = trackMeta(trackId, accountUid) != null

    fun saveTrack(meta: OfflineTrackMeta, bytes: ByteArray): Result<String> =
        storeTrack(meta) { temporary -> OfflineMusicStorePlatform.writeTempBytes(temporary, bytes) }

    /** Imports a completed staging file without loading the complete audio into memory. */
    fun importTrack(
        meta: OfflineTrackMeta,
        stagedFilePath: String,
        moveSource: Boolean = false,
    ): Result<String> = storeTrack(meta) { temporary ->
        if (moveSource) {
            OfflineMusicStorePlatform.moveOrCopyTempFile(stagedFilePath, temporary)
        } else {
            OfflineMusicStorePlatform.copyTempFile(stagedFilePath, temporary)
        }
    }

    private fun storeTrack(meta: OfflineTrackMeta, stage: (String) -> Long): Result<String> = runCatching {
        val base = OfflineMusicStorePlatform.baseDirPath()
            ?: error("Не удалось открыть директорию офлайн-хранилища")
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        check(OfflineMusicStorePlatform.ensureDirectory(tDir)) {
            "Не удалось создать директорию офлайн-хранилища"
        }
        val requestedName = OfflineIndexCodec.fileName(meta)
        val temporary = OfflineMusicStorePlatform.resolvePath(
            tDir,
            OfflineMusicStorePlatform.uniqueStagingName(meta),
        )
        try {
            OfflineMusicStorePlatform.deleteFile(temporary)
            val sizeBytes = stage(temporary)
            lock.withLock {
                ensureLoadedLocked()
                check(loadedBaseDir == base) { "Offline storage directory changed during write" }
                val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
                val previous = metaById[key]
                var storedName = requestedName
                var version = 1
                while (OfflineMusicStorePlatform.fileExists(OfflineMusicStorePlatform.resolvePath(tDir, storedName))) {
                    storedName = OfflineIndexCodec.replacementFileName(requestedName, meta.savedAtMs, version++)
                }
                val target = OfflineMusicStorePlatform.resolvePath(tDir, storedName)
                check(OfflineMusicStorePlatform.moveAtomic(temporary, target)) {
                    "Unable to publish offline audio"
                }
                val wroteLyricsSidecar = meta.lyrics?.let { writeLyricsSidecarLocked(base, meta.id, it) } == true
                metaById[key] = meta.preservingOwners(previous).copy(fileName = storedName, sizeBytes = sizeBytes)
                if (!persistIndexLocked(base)) {
                    if (previous == null) metaById.remove(key) else metaById[key] = previous
                    cachedIndex = null
                    OfflineMusicStorePlatform.deleteFile(target)
                    if (wroteLyricsSidecar && previous == null) {
                        deleteLyricsSidecarIfUnusedLocked(base, meta.id)
                    }
                    error("Не удалось сохранить индекс офлайн-хранилища")
                }
                if (previous != null && previous.fileName != storedName) {
                    deleteWhenUnusedLocked(OfflineMusicStorePlatform.resolvePath(tDir, previous.fileName))
                }
                target
            }
        } finally {
            OfflineMusicStorePlatform.deleteFile(temporary)
        }
    }

    /** Updates track details while preserving the current ownership set and published audio file. */
    fun updateTrackMetadata(meta: OfflineTrackMeta): Boolean = lock.withLock {
        updateTrackMetadataLocked(meta)
    }

    private fun updateTrackMetadataLocked(
        meta: OfflineTrackMeta,
        owners: Set<OfflineTrackOwner>? = null,
    ): Boolean {
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return false
        val key = OfflineIndexCodec.storageKey(meta.id, meta.accountUid)
        val existing = metaById[key] ?: return false
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        if (!OfflineMusicStorePlatform.isRegularFile(OfflineMusicStorePlatform.resolvePath(tDir, existing.fileName))) {
            return false
        }
        val updatedLyrics = meta.lyrics ?: existing.lyrics
        metaById[key] = meta.withOwners(owners ?: existing.owners)
            .copy(fileName = existing.fileName, sizeBytes = existing.sizeBytes, lyrics = updatedLyrics)
        if (persistIndexLocked(base)) {
            meta.lyrics?.let { writeLyricsSidecarLocked(base, meta.id, it) }
            return true
        }
        metaById[key] = existing
        return false
    }

    fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean = lock.withLock {
        val existing = findUnscopedLocked(trackId) ?: return@withLock false
        addOwner(trackId, owner, existing.accountUid)
    }

    fun addOwner(trackId: String, owner: OfflineTrackOwner, accountUid: String): Boolean = lock.withLock {
        ensureLoadedLocked()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@withLock false
        if (owner in existing.owners) return@withLock true
        updateTrackMetadataLocked(existing, existing.owners + owner)
    }

    fun addOwnerBatch(trackIds: Set<String>, owner: OfflineTrackOwner, accountUid: String): Boolean {
        if (trackIds.isEmpty()) return true
        return lock.withLock {
            ensureLoadedLocked()
            val base = loadedBaseDir ?: return@withLock false
            var changed = false
            val previousEntries = LinkedHashMap<String, OfflineTrackMeta>()
            for (trackId in trackIds) {
                if (trackId.isBlank()) continue
                val key = OfflineIndexCodec.storageKey(trackId, accountUid)
                val existing = metaById[key] ?: continue
                if (owner in existing.owners) continue
                previousEntries[key] = existing
                metaById[key] = existing.withOwners(existing.owners + owner)
                changed = true
            }
            if (!changed) return@withLock true
            if (!persistIndexLocked(base)) {
                previousEntries.forEach { (key, previous) -> metaById[key] = previous }
                return@withLock false
            }
            true
        }
    }

    fun removeOwner(trackId: String, owner: OfflineTrackOwner): Boolean = lock.withLock {
        val existing = findUnscopedLocked(trackId) ?: return@withLock false
        removeOwner(trackId, owner, existing.accountUid)
    }

    fun removeOwner(trackId: String, owner: OfflineTrackOwner, accountUid: String): Boolean = lock.withLock {
        ensureLoadedLocked()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@withLock false
        val owners = existing.owners - owner
        if (owners.isEmpty()) removeTrack(trackId, accountUid) else updateTrackMetadataLocked(existing, owners)
    }

    fun removeAutomaticOwners(trackId: String, accountUid: String): Boolean = lock.withLock {
        ensureLoadedLocked()
        val existing = metaById[OfflineIndexCodec.storageKey(trackId, accountUid)] ?: return@withLock false
        val owners = existing.owners.filterTo(mutableSetOf()) { it == OfflineTrackOwner.Manual }
        if (owners.isEmpty()) removeTrack(trackId, accountUid) else updateTrackMetadataLocked(existing, owners)
    }

    fun saveArtwork(key: String, bytes: ByteArray): Boolean {
        if (key.isBlank() || bytes.isEmpty()) return false
        val base = OfflineMusicStorePlatform.baseDirPath() ?: return false
        val dir = OfflineMusicStorePlatform.resolvePath(base, ARTWORK_DIR)
        if (!OfflineMusicStorePlatform.ensureDirectory(dir)) return false
        val fileName = "${OfflineIndexCodec.sanitizeTrackId(key)}.img"
        val target = OfflineMusicStorePlatform.resolvePath(dir, fileName)
        val ok = OfflineMusicStorePlatform.writeBytesAtomic(target, bytes)
        if (ok) {
            lock.withLock {
                if (artworkCacheBaseDir == base) {
                    artworkFileNames?.add(fileName)
                }
            }
        }
        return ok
    }

    fun artworkUri(key: String): String? {
        if (key.isBlank()) return null
        val base = OfflineMusicStorePlatform.baseDirPath() ?: return null
        val fileName = "${OfflineIndexCodec.sanitizeTrackId(key)}.img"
        val exists = lock.withLock {
            fileName in ensureArtworkCacheLocked(base)
        }
        if (!exists) return null
        val dir = OfflineMusicStorePlatform.resolvePath(base, ARTWORK_DIR)
        val path = OfflineMusicStorePlatform.resolvePath(dir, fileName)
        return OfflineMusicStorePlatform.fileUri(path)
    }

    fun removeTrack(trackId: String): Boolean = lock.withLock {
        val existing = findUnscopedLocked(trackId) ?: return@withLock false
        removeTrack(trackId, existing.accountUid)
    }

    fun removeTrack(trackId: String, accountUid: String): Boolean = lock.withLock {
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return@withLock false
        val key = OfflineIndexCodec.storageKey(trackId, accountUid)
        val removed = metaById.remove(key) ?: return@withLock false
        if (!persistIndexLocked(base)) {
            metaById[key] = removed
            return@withLock false
        }
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        deleteWhenUnusedLocked(OfflineMusicStorePlatform.resolvePath(tDir, removed.fileName))
        deleteLyricsSidecarIfUnusedLocked(base, removed.id)
        true
    }

    fun clearAll(): Boolean {
        val hadAny = lock.withLock {
            ensureLoadedLocked()
            val base = loadedBaseDir ?: return@withLock null
            val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
            val colFile = OfflineMusicStorePlatform.resolvePath(base, COLLECTIONS_FILE)
            val artDir = OfflineMusicStorePlatform.resolvePath(base, ARTWORK_DIR)
            val lyricsDir = OfflineMusicStorePlatform.resolvePath(base, LYRICS_DIR)
            val hadAny = metaById.isNotEmpty() ||
                OfflineMusicStorePlatform.isRegularFile(colFile) ||
                OfflineMusicStorePlatform.directoryExists(artDir) ||
                OfflineMusicStorePlatform.directoryExists(lyricsDir)
            val previousEntries = metaById.values.toList()
            metaById.clear()
            if (!persistIndexLocked(base)) {
                previousEntries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, it.accountUid)] = it }
                return@withLock null
            }
            previousEntries.forEach { entry ->
                deleteWhenUnusedLocked(OfflineMusicStorePlatform.resolvePath(tDir, entry.fileName))
            }
            OfflineMusicStorePlatform.deleteFile("$colFile.tmp")
            OfflineMusicStorePlatform.deleteFile(colFile)
            OfflineMusicStorePlatform.deleteDirRecursively(artDir)
            OfflineMusicStorePlatform.deleteDirRecursively(lyricsDir)
            artworkFileNames = null
            artworkCacheBaseDir = null
            hadAny
        } ?: return false
        OfflineCollectionsStore.invalidateCache()
        return hadAny
    }

    fun clearAccount(accountUid: String): Boolean = lock.withLock {
        ensureLoadedLocked()
        val base = loadedBaseDir ?: return@withLock false
        val entries = metaById.values.filter { it.accountUid == accountUid }
        if (entries.isEmpty()) return@withLock false
        entries.forEach { metaById.remove(OfflineIndexCodec.storageKey(it.id, accountUid)) }
        if (!persistIndexLocked(base)) {
            entries.forEach { metaById[OfflineIndexCodec.storageKey(it.id, accountUid)] = it }
            return@withLock false
        }
        val tDir = OfflineMusicStorePlatform.resolvePath(base, TRACKS_DIR)
        entries.forEach {
            deleteWhenUnusedLocked(OfflineMusicStorePlatform.resolvePath(tDir, it.fileName))
            deleteLyricsSidecarIfUnusedLocked(base, it.id)
        }
        true
    }

    fun isPlausibleAudioFileSize(bytes: Long, durationMs: Long): Boolean {
        if (bytes <= 0L) return false
        return when {
            durationMs >= 60_000L -> bytes >= (durationMs / 1_000L) * 3_000L
            durationMs >= 15_000L -> bytes >= 32_768L
            else -> true
        }
    }

    fun totalSizeBytes(): Long = loadIndex().sumOf { it.sizeBytes.coerceAtLeast(0L) }

    fun totalSizeBytes(accountUid: String): Long = loadIndex(accountUid).sumOf { it.sizeBytes.coerceAtLeast(0L) }

    fun readCollectionsJson(): String? = lock.withLock {
        val base = OfflineMusicStorePlatform.baseDirPath() ?: return@withLock null
        val file = OfflineMusicStorePlatform.resolvePath(base, COLLECTIONS_FILE)
        OfflineMusicStorePlatform.readTextFile(file)
    }

    fun writeCollectionsJson(raw: String): Boolean = lock.withLock {
        val base = OfflineMusicStorePlatform.baseDirPath() ?: return@withLock false
        if (!OfflineMusicStorePlatform.ensureDirectory(base)) return@withLock false
        val file = OfflineMusicStorePlatform.resolvePath(base, COLLECTIONS_FILE)
        OfflineMusicStorePlatform.writeTextFileAtomic(file, raw)
    }

    fun clearCollectionsJson(): Boolean = lock.withLock {
        val base = OfflineMusicStorePlatform.baseDirPath() ?: return@withLock false
        val file = OfflineMusicStorePlatform.resolvePath(base, COLLECTIONS_FILE)
        OfflineMusicStorePlatform.deleteFile("$file.tmp")
        OfflineMusicStorePlatform.deleteFile(file)
    }
}
