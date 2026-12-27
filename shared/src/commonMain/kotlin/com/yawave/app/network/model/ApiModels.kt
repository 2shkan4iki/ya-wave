package com.yawave.app.network.model

import androidx.compose.runtime.Immutable
import com.yawave.app.network.ApiTarget

const val WAVE: String = "user:onyourwave"
const val WAVE_SHADOWBAN_ERR: String = "Яндекс ограничил «Мою волну» на этом аккаунте"

/** RGB color value. */
@Immutable
data class RgbColor(val r: Int, val g: Int, val b: Int)

/** Yandex image URL template where `%%` is replaced with target dimensions. */
fun pic(uri: String, size: Int): String {
    if (uri.startsWith("file://", ignoreCase = true)) return uri
    if (uri.startsWith("file:/", ignoreCase = true)) {
        return "file:///" + uri.substring(6).trimStart('/')
    }
    if ((uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)) && !uri.contains("%%")) {
        return uri
    }
    val clean = uri.removePrefix("https://").removePrefix("http://").removePrefix("//")

    val resolvedSize = when {
        clean.contains("/get-music-misc/") ->
            listOf(30, 40, 50, 75, 80, 100, 150, 160, 200, 300, 400, 460, 600, 700, 800, 1000)
                .firstOrNull { it >= size } ?: 1000
        clean.contains("/get-yapic/") -> 200
        clean.contains("/get-music-feed-promotion/") -> if (size <= 400) 400 else 800
        else -> listOf(50, 100, 200, 300, 400, 600, 1000).firstOrNull { it >= size } ?: 1000
    }
    return "https://${clean.replace("%%", "${resolvedSize}x$resolvedSize")}"
}

/** Full promo image without square cropping. */
fun picWide(uri: String): String =
    if (uri.contains("/get-music-feed-promotion/")) {
        "https://${uri.removePrefix("https://").removePrefix("http://").replace("%%", "m1000x1000")}"
    } else {
        pic(uri, 1000)
    }

fun formatCutoutUrl(uri: String): String =
    "https://${uri.removePrefix("https://").replace("%%", "orig")}"

@Immutable
data class Named(
    val id: String,
    val name: String,
    val cover: String? = null,
    val cutout: String? = null,
    val various: Boolean = false,
    val decomposed: List<Named> = emptyList(),
)

data class PlaylistSlot(
    val revision: Long,
    val index: Int,
    val album: String? = null,
)

data class Mood(
    val hue: Float,
    val energy: Float,
)

@Immutable
data class Track(
    val playlistSlot: PlaylistSlot? = null,
    val id: String,
    val albumId: String? = null,
    val title: String,
    val version: String = "",
    val artists: String = "",
    val artistList: List<Named> = emptyList(),
    val durationMs: Long = 0L,
    val cover: String? = null,
    val cutout: String? = null,
    val explicit: Boolean = false,
    val lyrics: Boolean = false,
    val best: Boolean = false,
    val color: RgbColor? = null,
    val albumTitle: String = "",
    val year: Int? = null,
    val position: Int? = null,
    val batchId: String = "",
    val mood: Mood? = null,
    val kind: String = "",
    val disk: Int? = null,
    /** Release date in `YYYY-MM-DD` format when present. */
    val pubDate: String? = null,
    val rememberPosition: Boolean = false,
    val streamProgress: Float? = null,
    val backgroundVideoUri: String? = null,
    val clipIds: List<String> = emptyList(),
    val r128I: Float? = null,
    val r128Tp: Float? = null,
    val fadeInStartSec: Float? = null,
    val fadeInStopSec: Float? = null,
    val fadeOutStartSec: Float? = null,
    val fadeOutStopSec: Float? = null,
) {
    fun matches(queryLower: String): Boolean =
        queryLower.isEmpty() || title.lowercase().contains(queryLower) || artists.lowercase().contains(queryLower)

    fun detached(): Track = copy(playlistSlot = null)

    fun isEpisode(): Boolean = kind == "podcast-episode"

    fun isChapter(): Boolean = kind == "audiobook"

    fun isNonMusic(): Boolean = kind == "podcast-episode" || kind == "audiobook" || kind == "fairy-tale"

    /** Composite `trackId:albumId` identifier for likes and wave feedback. */
    fun fullId(): String = if (albumId != null) "$id:$albumId" else id

    fun coverUrl(size: Int): String? = cover?.let { pic(it, size) }

    fun allArtists(): List<Named> {
        val out = mutableListOf<Named>()
        fun push(list: List<Named>) {
            for (a in list) {
                val duplicate = out.any { x ->
                    (a.id.isNotEmpty() && x.id == a.id) || (a.id.isEmpty() && x.name == a.name)
                }
                if (!a.various && !duplicate) {
                    out.add(a)
                }
                push(a.decomposed)
            }
        }
        push(artistList)
        return out
    }

    fun cutoutUrls(maxCount: Int = 3): List<String> {
        if (maxCount <= 0) return emptyList()
        val out = mutableListOf<String>()
        for (a in allArtists()) {
            val uri = a.cutout?.takeIf { it.isNotBlank() } ?: continue
            val url = formatCutoutUrl(uri)
            if (url !in out) {
                out.add(url)
                if (out.size == maxCount) break
            }
        }
        if (out.isNotEmpty()) return out
        val trackCutout = cutout?.takeIf { it.isNotBlank() } ?: return emptyList()
        return listOf(formatCutoutUrl(trackCutout))
    }

    fun cutoutUrl(): String? = cutoutUrls().firstOrNull()
}

@Immutable
data class Artist(
    val id: String,
    val name: String,
    val cover: String? = null,
    val color: RgbColor? = null,
    val tracks: Long = 0L,
    val genres: List<String> = emptyList(),
    val cutout: String? = null,
) {
    fun cutoutUrl(): String? = cutout?.takeIf { it.isNotBlank() }?.let(::formatCutoutUrl)
}

data class AlbumAbout(
    val description: String = "",
    val explicit: Boolean = false,
    val durationSec: Long = 0L,
    val labels: List<Pair<Long?, String>> = emptyList(),
)

@Immutable
data class Album(
    val id: String,
    val title: String,
    val artists: String = "",
    val year: Int? = null,
    val kind: String = "",
    val cover: String? = null,
    val likes: Long = 0L,
    val label: String = "",
    val labelId: Long? = null,
    val artistCover: String? = null,
    val artistList: List<Named> = emptyList(),
    val about: AlbumAbout? = null,
    val explicit: Boolean = false,
    val color: RgbColor? = null,
)

@Immutable
data class Playlist(
    val uid: String = "",
    val kind: String = "",
    val title: String = "",
    val owner: String = "",
    val covers: List<String> = emptyList(),
    val description: String = "",
    val modified: String = "",
    val color: RgbColor? = null,
    val likes: Long = 0L,
    val login: String = "",
    val trackCount: Long = 0L,
    val generated: Boolean = false,
) {
    fun seed(): String = "playlist:${uid}_$kind"
}

data class TopArtist(
    val artist: Artist,
    val seconds: Long,
    val position: Int,
    val progress: String,
)

data class VibeRoom(
    val id: String,
    val name: String,
    val avatars: List<String?>,
    val seeds: List<String>,
) {
    fun station(): String = seeds.joinToString(",")
}

data class UserCollection(
    val likesCount: Long = 0L,
    val likesCover: String? = null,
    val likesPreview: List<Track> = emptyList(),
    val topArtists: List<TopArtist> = emptyList(),
    val playlistTabs: List<Pair<String, List<Playlist>>> = emptyList(),
    val albumTabs: List<Pair<String, List<Album>>> = emptyList(),
    val stash: LBlock? = null,
    val vibeRooms: List<VibeRoom> = emptyList(),
)

@Immutable
data class WheelItem(
    val name: String,
    val description: String = "",
    val cover: String? = null,
    val round: Boolean = false,
    val controlAccent: Boolean = false,
    val entityType: String? = null,
    val seeds: List<String> = emptyList(),
    val color: RgbColor? = null,
) {
    fun station(): String? {
        val seed = seeds.firstOrNull()?.takeIf { it != WAVE } ?: return null
        val idx = seed.indexOf(':')
        if (idx > 0 && seed.substring(0, idx) == "artist-tracks") {
            return ApiTarget.artist(seed.substring(idx + 1))
        }
        return seed
    }

    fun isDefaultWave(): Boolean = seeds.isEmpty() || seeds == listOf(WAVE)

    /**
     * Whether this wheel item uses a flat monochrome Yandex Wave preset icon (such as
     * "Back to familiar", "Shake up My Wave", or other control-accent presets) rather
     * than an entity photo cover.
     */
    fun isPresetIcon(): Boolean {
        if (round) return false
        if (entityType?.lowercase() in PHOTO_ENTITY_TYPES) return false
        val coverLower = cover?.lowercase().orEmpty()
        if (PHOTO_COVER_PATH_MARKERS.any { coverLower.contains(it) }) return false
        if (seeds.any { it.equals("diversity:favorite", ignoreCase = true) || it.equals("settingDiversity:favorite", ignoreCase = true) }) {
            return false
        }
        if (seeds.any { it != WAVE && ENTITY_SEED_PREFIXES.any { prefix -> it.startsWith(prefix) } }) {
            return false
        }
        return controlAccent || isDefaultWave() || seeds.any { it.equals("diversity:reshuffle", ignoreCase = true) }
    }

    companion object {
        private val PHOTO_ENTITY_TYPES = setOf(
            "artist",
            "album",
            "playlist",
            "track",
            "podcast",
            "audiobook",
            "clip",
            "user",
        )
        private val PHOTO_COVER_PATH_MARKERS = listOf(
            "/get-music-content/",
            "/get-music-user-playlist/",
            "/get-yapic/",
        )
        private val ENTITY_SEED_PREFIXES = listOf(
            "artist:",
            "artist-tracks:",
            "album:",
            "playlist:",
            "track:",
            "podcast:",
            "audiobook:",
            "multivibe:",
            "user:",
        )
    }
}

@Immutable
data class Pin(
    val title: String,
    val subtitle: String,
    val cover: String? = null,
    val round: Boolean = false,
    val target: String,
)

data class SearchResult(
    val tracks: List<Track> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val searchRequestId: String = "",
)

data class SyncLine(
    val from: Float,
    val to: Float?,
    val text: String,
)

data class Lyrics(
    val synced: List<SyncLine> = emptyList(),
    val source: String = "",
    val text: List<String> = emptyList(),
    val writers: String = "",
)

/** Returns true when a lyric line has real text (letters or digits), rejecting `"..."` / `"…"` / punctuation-only placeholders. */
fun isMeaningfulLyricLine(text: String): Boolean = text.any { it.isLetterOrDigit() }

fun Lyrics?.hasMeaningfulSyncedLyrics(): Boolean =
    this?.synced.orEmpty().any { isMeaningfulLyricLine(it.text) }

fun Lyrics?.hasMeaningfulContent(): Boolean =
    hasMeaningfulSyncedLyrics() || this?.text.orEmpty().any { isMeaningfulLyricLine(it) }

data class TrackInfo(
    val shortDescription: String = "",
    val albumId: String? = null,
    val albumTitle: String = "",
)

sealed interface WaveSession {
    data object New : WaveSession
    data class Tuned(val settings: List<String>) : WaveSession
    data class Next(val id: String) : WaveSession
    data class Clone(val id: String) : WaveSession
}

data class WaveSettingOption(
    val name: String,
    val seed: String,
    val image: String? = null,
    val any: Boolean = false,
)

data class WaveSettingGroup(
    val name: String,
    val options: List<WaveSettingOption>,
)

data class Batch(
    val tracks: List<Track>,
    val liked: List<String>,
    val batchId: String,
    val session: String,
    val offlineRecommenderData: List<Int>? = null,
)

data class Account(
    val uid: String,
    val login: String,
    val hasPlus: Boolean,
)

@Immutable
data class Card(
    val title: String = "",
    val subtitle: String = "",
    val year: String = "",
    val likes: Long? = null,
    val covers: List<String> = emptyList(),
    val round: Boolean = false,
    val explicit: Boolean = false,
    val target: String = "",
    val kind: String = "",
    val lines: Pair<String, String> = "" to "",
)

data class RadioStation(
    val id: String,
    val name: String,
    val icon: String? = null,
    val color: RgbColor? = null,
    val parent: String? = null,
) {
    fun kind(): String = id.substringBefore(':', "")
}

@Immutable
data class ChartTrack(
    val track: Track,
    val position: Int,
    val progress: String,
)

data class SearchLanding(
    val suggestions: List<String> = emptyList(),
    val mixes: List<Card> = emptyList(),
    val missed: List<Card> = emptyList(),
    val newPlaylists: List<Card> = emptyList(),
    val chart: List<ChartTrack> = emptyList(),
    val history: List<Card> = emptyList(),
)

data class ArtistLink(
    val title: String = "",
    val href: String = "",
    val type: String = "",
    val socialNetwork: String = "",
)

data class ArtistDonation(
    val goal: String = "",
    val tipUrl: String = "",
)

data class ArtistFull(
    val id: String = "",
    val name: String = "",
    val cover: String? = null,
    val color: RgbColor? = null,
    val listeners: Long? = null,
    val popular: List<Track> = emptyList(),
    val familiarTracks: Long = 0L,
    val familiarAlbums: Long = 0L,
    val studio: List<Card> = emptyList(),
    val albums: List<Card> = emptyList(),
    val playlists: List<Card> = emptyList(),
    val compilations: List<Card> = emptyList(),
    val similar: List<Card> = emptyList(),
    val release: Card? = null,
    val description: String = "",
    val links: List<ArtistLink> = emptyList(),
    val donations: List<ArtistDonation> = emptyList(),
    val bannerCovers: List<String> = emptyList(),
)

data class ArtistFamiliarData(
    val collectionTracks: List<Track> = emptyList(),
    val collectionAlbums: List<Album> = emptyList(),
    val waveTracks: List<Track> = emptyList(),
)

// ---------- Landing models ----------

data class BlockDef(
    val id: String,
    val kind: String,
    val title: String,
    val desc: String,
    val uri: String? = null,
    val more: Boolean = false,
    val moreTarget: String? = null,
    val text: String = "",
    val lines: Int = 0,
)

data class LandingTab(
    val title: String,
    val subtitle: String = "",
    val covers: List<String> = emptyList(),
    val blocks: List<BlockDef> = emptyList(),
    val id: String = "",
)

data class Skeleton(
    val title: String = "",
    val head: List<BlockDef> = emptyList(),
    val tabs: List<LandingTab> = emptyList(),
    val selected: Int = 0,
    val inline: Map<String, LBlock> = emptyMap(),
)

@Immutable
data class LCard(
    val title: String = "",
    val subtitle: String = "",
    val sub2: String = "",
    val extra: String = "",
    val covers: List<String> = emptyList(),
    val round: Boolean = false,
    val explicit: Boolean = false,
    val likes: Long? = null,
    val bg: RgbColor? = null,
    val bg2: RgbColor? = null,
    val fg: RgbColor? = null,
    val date: Triple<String, String, String>? = null,
    val pos: Int = 0,
    val trend: Int = 0,
    val target: String = "",
    val kind: String = "",
)

data class Banner(
    val title: String = "",
    val subtitle: String = "",
    val button: String = "",
    val image: String? = null,
    val buttonBg: RgbColor? = null,
    val buttonFg: RgbColor? = null,
    val text: RgbColor? = null,
    val url: String = "",
    val ad: Boolean = false,
)

@Immutable
data class LBlock(
    val cards: List<LCard> = emptyList(),
    val tabs: List<Triple<String, String?, List<LCard>>> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val chart: List<Pair<Int, Int>> = emptyList(),
    val playlist: Playlist? = null,
    val cover: String? = null,
    val target: String? = null,
    val banner: Banner? = null,
)

// ---------- History models ----------

enum class HistoryKind {
    Wave, Album, Playlist, Artist, Other
}

data class HistoryGroup(
    val kind: HistoryKind = HistoryKind.Other,
    val target: String = "",
    val title: String = "",
    val subtitle: String = "",
    val cover: String? = null,
    val bg: RgbColor? = null,
    val tracks: List<Track> = emptyList(),
)

data class HistoryDay(
    val date: String,
    val groups: List<HistoryGroup>,
)

// ---------- Upload & Stream models ----------

enum class UploadResult {
    Sent,
    TooManyFiles,
}

sealed interface StreamAgain {
    data class Variant(val codec: String, val bitrate: Long, val preview: Boolean) : StreamAgain
    data class File(val quality: String, val codec: String) : StreamAgain
    data class Direct(val url: String) : StreamAgain
}

data class StreamUrl(
    val url: String,
    val format: String,
    internal val again: StreamAgain,
) {
    fun expectsFlac(): Boolean {
        val codec = when (again) {
            is StreamAgain.Variant -> again.codec
            is StreamAgain.File -> again.codec
            is StreamAgain.Direct -> return false
        }
        return codec.equals("flac", ignoreCase = true) || codec.equals("flac-mp4", ignoreCase = true)
    }

    fun isDirect(): Boolean = again is StreamAgain.Direct
}
