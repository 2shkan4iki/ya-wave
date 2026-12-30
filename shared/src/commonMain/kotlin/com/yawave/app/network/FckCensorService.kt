package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.s
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * Uncensored track catalog & audio replacement service backed by FckCensorData (`list_v2.json`).
 * Ported from FckYMusic `yamusic-rs/crates/core/src/censor.rs`.
 */
object FckCensorService {
    internal const val KAJITSY_MIRROR_ORIGIN = "https://censor.kajitsy.xyz"
    internal const val KAJITSY_URL = "$KAJITSY_MIRROR_ORIGIN/list_v2.json"
    private const val JSDELIVR_PREFIX = "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/"
    private const val GITHUB_PREFIX = "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/"
    private const val GITHUB_URL = "${GITHUB_PREFIX}list_v2.json"
    private const val JSDELIVR_URL = "${JSDELIVR_PREFIX}list_v2.json"
    private val MIRRORABLE_PREFIXES = listOf(
        GITHUB_PREFIX,
        "https://raw.githubusercontent.com/Kajitsy/FckCensorData/main/",
        JSDELIVR_PREFIX,
    )
    private const val REFRESH_INTERVAL_MS = 30L * 60L * 1000L
    private const val ERROR_COOLDOWN_MS = 60_000L
    private const val MIRROR_FAILURE_COOLDOWN_MS = 5L * 60L * 1000L

    private val COMPAT_VERSION = Triple(2, 1, 2)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    @Volatile
    private var sharedClient: HttpClient? = null

    fun setSharedClient(client: HttpClient?) {
        sharedClient = client
    }

    private fun defaultClient(): HttpClient = sharedClient ?: plainClient

    private val plainClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000L
                requestTimeoutMillis = 8_000L
            }
        }
    }

    data class TrackOverride(
        val title: String? = null,
        val durationMs: Long? = null,
        val cover: String? = null,
        val artists: List<Named> = emptyList(),
        val audioSourceId: String? = null,
        val virtual: Boolean = false,
        val hasAudio: Boolean = false,
    )

    data class AlbumOverride(
        val title: String? = null,
        val cover: String? = null,
        val year: Int? = null,
        val kind: String? = null,
        val artists: List<Named> = emptyList(),
        val volumes: List<List<String>> = emptyList(),
        val virtual: Boolean = false,
        val replaceArtistsInAlbumVolumes: Boolean = false,
    )

    internal data class Catalog(
        val remoteAudio: Map<String, String> = emptyMap(),
        val tracks: Map<String, TrackOverride> = emptyMap(),
        val albums: Map<String, AlbumOverride> = emptyMap(),
    )

    @Volatile
    var enabled: Boolean = false

    @Volatile
    private var catalog: Catalog = Catalog()

    @Volatile
    private var lastLoadedAtMs: Long = 0L

    @Volatile
    private var lastErrorAtMs: Long = 0L

    @Volatile
    private var mirrorAvailable: Boolean = true

    @Volatile
    private var mirrorCooldownUntilMs: Long = 0L

    fun reportMirrorFailure() {
        mirrorCooldownUntilMs = currentEpochMillis() + MIRROR_FAILURE_COOLDOWN_MS
    }

    fun isMirrorPreferred(): Boolean =
        mirrorAvailable && currentEpochMillis() >= mirrorCooldownUntilMs

    suspend fun ensureLoaded(client: HttpClient = defaultClient(), force: Boolean = false) {
        if ((!enabled && !force) || HttpClientFactory.offlineMode) return
        val now = currentEpochMillis()
        if (lastLoadedAtMs > 0L && now - lastLoadedAtMs < REFRESH_INTERVAL_MS) return
        if (lastErrorAtMs > 0L && now - lastErrorAtMs < ERROR_COOLDOWN_MS) return

        mutex.withLock {
            if ((!enabled && !force) || HttpClientFactory.offlineMode) return
            val now2 = currentEpochMillis()
            if (lastLoadedAtMs > 0L && now2 - lastLoadedAtMs < REFRESH_INTERVAL_MS) return
            if (lastErrorAtMs > 0L && now2 - lastErrorAtMs < ERROR_COOLDOWN_MS) return

            val fetched = fetchFirstAvailable(client, listOf(KAJITSY_URL, GITHUB_URL, JSDELIVR_URL))
            if (fetched != null) {
                val (loadedUrl, body) = fetched
                val parsed = runCatching { onParseDispatcher { parseListV2(body) } }.getOrNull()
                if (parsed != null) {
                    catalog = parsed
                    mirrorAvailable = loadedUrl == KAJITSY_URL
                    if (mirrorAvailable) {
                        mirrorCooldownUntilMs = 0L
                    }
                    lastLoadedAtMs = currentEpochMillis()
                    lastErrorAtMs = 0L
                    return
                }
            }
            lastErrorAtMs = currentEpochMillis()
        }
    }

    internal fun rewriteToMirror(url: String): String {
        for (prefix in MIRRORABLE_PREFIXES) {
            if (url.startsWith(prefix, ignoreCase = true)) {
                return "$KAJITSY_MIRROR_ORIGIN/${url.substring(prefix.length)}"
            }
        }
        return url
    }

    internal fun candidateUrlsForRemote(remoteUrl: String): List<String> {
        val mirrorPrefix = "$KAJITSY_MIRROR_ORIGIN/"
        val relPath = when {
            remoteUrl.startsWith(mirrorPrefix, ignoreCase = true) ->
                remoteUrl.substring(mirrorPrefix.length)
            else -> MIRRORABLE_PREFIXES.firstNotNullOfOrNull { prefix ->
                if (remoteUrl.startsWith(prefix, ignoreCase = true)) {
                    remoteUrl.substring(prefix.length)
                } else {
                    null
                }
            }
        } ?: return listOf(remoteUrl)

        val cleanRelPath = relPath.trimStart('/')
        val mirrorUrl = "$mirrorPrefix$cleanRelPath"
        val jsdelivrUrl = "$JSDELIVR_PREFIX$cleanRelPath"
        val githubUrl = "$GITHUB_PREFIX$cleanRelPath"
        return if (isMirrorPreferred()) {
            listOf(mirrorUrl, jsdelivrUrl, githubUrl).distinct()
        } else {
            listOf(jsdelivrUrl, githubUrl, mirrorUrl).distinct()
        }
    }

    fun localReplacementPath(trackId: String, allowWhenDisabled: Boolean = false): String? {
        LocalAudioReplacements.localAudioPath(trackId)?.let { return it }
        if (!enabled && !allowWhenDisabled) return null
        val srcId = catalog.tracks[trackId]?.audioSourceId
        if (!srcId.isNullOrBlank() && srcId != trackId) {
            LocalAudioReplacements.localAudioPath(srcId)?.let { return it }
        }
        return null
    }

    fun remoteReplacementUrls(trackId: String, allowWhenDisabled: Boolean = false): List<String> {
        if (!enabled && !allowWhenDisabled) return emptyList()
        val cat = catalog
        val remote = cat.remoteAudio[trackId] ?: run {
            val srcId = cat.tracks[trackId]?.audioSourceId
            if (!srcId.isNullOrBlank() && srcId != trackId) {
                cat.remoteAudio[srcId]
            } else {
                null
            }
        }
        return remote?.let(::candidateUrlsForRemote).orEmpty()
    }

    fun hasRemoteAudio(trackId: String, allowWhenDisabled: Boolean = false): Boolean =
        remoteReplacementUrls(trackId, allowWhenDisabled).isNotEmpty()

    fun replacementUrls(trackId: String): List<String> {
        localReplacementPath(trackId)?.let { return listOf(it) }
        return remoteReplacementUrls(trackId)
    }

    fun replacementUrl(trackId: String): String? =
        replacementUrls(trackId).firstOrNull()

    fun hasAudio(trackId: String): Boolean =
        LocalAudioReplacements.hasLocalAudio(trackId) || replacementUrl(trackId) != null

    fun trackOverride(trackId: String): TrackOverride? {
        val hasLocal = LocalAudioReplacements.hasLocalAudio(trackId)
        if (!enabled && !hasLocal) return null
        val ov = if (enabled) catalog.tracks[trackId] else null
        val hasAudio = hasLocal || (enabled && replacementUrl(trackId) != null)
        if (ov == null && !hasAudio) return null
        return (ov ?: TrackOverride()).copy(hasAudio = hasAudio)
    }

    fun albumOverride(albumId: String): AlbumOverride? {
        if (!enabled) return null
        return catalog.albums[albumId]
    }

    fun isVirtualTrack(trackId: String): Boolean =
        enabled && catalog.tracks[trackId]?.virtual == true

    fun isVirtualAlbum(albumId: String?): Boolean =
        !albumId.isNullOrBlank() && enabled && catalog.albums[albumId]?.virtual == true

    fun syntheticTrack(trackId: String): Track? {
        val ov = trackOverride(trackId) ?: return null
        if (ov.title.isNullOrBlank() && !ov.hasAudio) return null
        val matchedAlbum = if (enabled) {
            catalog.albums.entries.firstOrNull { (_, alb) ->
                alb.volumes.any { vol -> trackId in vol }
            }
        } else {
            null
        }
        val albId = matchedAlbum?.key
        val albOv = matchedAlbum?.value
        val artists = ov.artists.ifEmpty { albOv?.artists.orEmpty() }
        return Track(
            id = trackId,
            albumId = albId,
            title = ov.title ?: trackId,
            artists = artists.joinToString(", ") { it.name },
            artistList = artists,
            durationMs = ov.durationMs ?: 0L,
            cover = ov.cover ?: albOv?.cover,
            albumTitle = albOv?.title ?: "",
            year = albOv?.year,
        )
    }

    internal fun setCatalogForTest(newCatalog: Catalog, useMirror: Boolean = true) {
        catalog = newCatalog
        mirrorAvailable = useMirror
        mirrorCooldownUntilMs = 0L
        lastLoadedAtMs = currentEpochMillis()
        lastErrorAtMs = 0L
    }

    internal fun resetCacheForTest() {
        catalog = Catalog()
        mirrorAvailable = true
        mirrorCooldownUntilMs = 0L
        lastLoadedAtMs = 0L
        lastErrorAtMs = 0L
    }

    private suspend fun fetchFirstAvailable(client: HttpClient, urls: List<String>): Pair<String, String>? {
        for (url in urls) {
            val text = runCatching {
                val resp = client.get(url)
                if (resp.status.isSuccess()) resp.bodyAsText() else null
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (!text.isNullOrBlank()) return url to text
        }
        return null
    }

    internal fun parseListV2(rawJson: String): Catalog {
        val root = json.parseToJsonElement(rawJson).asObj() ?: return Catalog()
        val remoteAudio = HashMap<String, String>()
        val tracks = HashMap<String, TrackOverride>()
        val albums = HashMap<String, AlbumOverride>()

        val sources = root["sources"].asArr()
        if (sources != null) {
            for (srcElem in sources) {
                val src = srcElem.asObj() ?: continue
                if (!matchesSupportedVersions(src["supportedVersions"])) continue

                // Metadata: first matching source wins, later sources fill missing fields
                src["tracks"].asObj()?.forEach { (id, elem) ->
                    val parsed = parseTrackOverride(elem) ?: return@forEach
                    val existing = tracks[id]
                    tracks[id] = if (existing == null) {
                        parsed
                    } else {
                        existing.copy(
                            title = existing.title ?: parsed.title,
                            durationMs = existing.durationMs ?: parsed.durationMs,
                            cover = existing.cover ?: parsed.cover,
                            artists = existing.artists.ifEmpty { parsed.artists },
                            audioSourceId = existing.audioSourceId ?: parsed.audioSourceId,
                            virtual = existing.virtual || parsed.virtual,
                        )
                    }
                }

                // Album metadata & missing track volumes
                src["albums"].asObj()?.forEach { (id, elem) ->
                    val parsed = parseAlbumOverride(elem) ?: return@forEach
                    val existing = albums[id]
                    albums[id] = if (existing == null) {
                        parsed
                    } else {
                        existing.copy(
                            title = existing.title ?: parsed.title,
                            cover = existing.cover ?: parsed.cover,
                            year = existing.year ?: parsed.year,
                            kind = existing.kind ?: parsed.kind,
                            artists = existing.artists.ifEmpty { parsed.artists },
                            volumes = existing.volumes.ifEmpty { parsed.volumes },
                            virtual = existing.virtual || parsed.virtual,
                            replaceArtistsInAlbumVolumes = existing.replaceArtistsInAlbumVolumes || parsed.replaceArtistsInAlbumVolumes,
                        )
                    }
                }

                // Audio storages: later sources override earlier; within a source earlier storages override later (.reversed())
                val storages = src["tracksStorages"].asArr().orEmpty()
                for (storageElem in storages.asReversed()) {
                    val storage = storageElem.asObj() ?: continue
                    val template = storage["urlTemplate"].asStr()

                    storage["trackIds"].asArr().orEmpty().forEach { item ->
                        val itemObj = item.asObj()
                        val idStr = when (item) {
                            is JsonPrimitive -> item.content
                            else -> itemObj?.get("id")?.let(::s)
                        }
                        if (!idStr.isNullOrBlank()) {
                            resolveAudioUrl(idStr, template)?.let { remoteAudio[idStr] = it }
                            val itemDuration = itemObj?.get("durationMs").asLong()
                            if (itemDuration != null && tracks[idStr]?.durationMs == null) {
                                tracks[idStr] = (tracks[idStr] ?: TrackOverride()).copy(durationMs = itemDuration)
                            }
                        }
                    }

                    storage["tracks"].asObj()?.forEach { (id, valElem) ->
                        val rawVal = when (valElem) {
                            is JsonPrimitive -> valElem.content
                            else -> valElem.asObj()?.get("url").asStr()
                        }
                        if (!rawVal.isNullOrBlank()) {
                            resolveAudioUrl(rawVal, template)?.let { remoteAudio[id] = it }
                        }
                    }
                }
            }
        } else {
            // v1 fallback: { "tracks": { id: urlOrObj } }
            root["tracks"].asObj()?.forEach { (id, valElem) ->
                val rawVal = when (valElem) {
                    is JsonPrimitive -> valElem.content
                    else -> valElem.asObj()?.get("url").asStr()
                }
                if (!rawVal.isNullOrBlank()) {
                    resolveAudioUrl(rawVal, null)?.let { remoteAudio[id] = it }
                }
            }
        }

        return Catalog(remoteAudio = remoteAudio, tracks = tracks, albums = albums)
    }

    private fun parseNamedArtists(elem: JsonElement?): List<Named> =
        elem.asArr().orEmpty().mapNotNull { a ->
            val obj = a.asObj() ?: return@mapNotNull null
            val name = obj["name"].asStr()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Named(
                id = s(obj["id"]) ?: "",
                name = name,
                cover = obj.pointer("/cover/uri").asStr(),
                cutout = obj.pointer("/cutoutCover/uri").asStr(),
                various = obj["various"].asBool() ?: false,
            )
        }

    private fun parseTrackOverride(elem: JsonElement): TrackOverride? {
        val obj = elem.asObj() ?: return null
        val fc = obj["__fckCensor"].asObj()
        return TrackOverride(
            title = obj["title"].asStr()?.takeIf { it.isNotBlank() },
            durationMs = obj["durationMs"].asLong(),
            cover = (obj["coverUri"] ?: obj["ogImage"]).asStr()?.takeIf { it.isNotBlank() },
            artists = parseNamedArtists(obj["artists"]),
            audioSourceId = fc?.get("audioSourceId").asStr()?.takeIf { it.isNotBlank() },
            virtual = fc?.get("virtual").asBool() ?: false,
        )
    }

    private fun parseAlbumOverride(elem: JsonElement): AlbumOverride? {
        val obj = elem.asObj() ?: return null
        val fc = obj["__fckCensor"].asObj()
        val volumes = obj["volumes"].asArr().orEmpty().mapNotNull { volElem ->
            val ids = volElem.asArr().orEmpty().mapNotNull { item ->
                when (item) {
                    is JsonPrimitive -> item.content.takeIf { it.isNotBlank() }
                    else -> item.asObj()?.get("id")?.let(::s)?.takeIf { it.isNotBlank() }
                }
            }
            ids.takeIf { it.isNotEmpty() }
        }
        val year = obj["year"].asLong()?.toInt()
            ?: obj["releaseDate"].asStr()?.take(4)?.toIntOrNull()
        return AlbumOverride(
            title = obj["title"].asStr()?.takeIf { it.isNotBlank() },
            cover = (obj["coverUri"] ?: obj["ogImage"]).asStr()?.takeIf { it.isNotBlank() },
            year = year,
            kind = (s(obj["type"]) ?: s(obj["albumType"]))?.takeIf { it.isNotBlank() },
            artists = parseNamedArtists(obj["artists"]),
            volumes = volumes,
            virtual = fc?.get("virtual").asBool() ?: false,
            replaceArtistsInAlbumVolumes = fc?.get("replaceArtistsInAlbumVolumes").asBool() ?: false,
        )
    }

    internal fun resolveAudioUrl(value: String, template: String?): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        var url = if (!trimmed.contains("://") && !template.isNullOrBlank()) {
            template.replace("%%", trimmed)
        } else {
            trimmed
        }
        if (url.startsWith("//")) url = "https:$url"
        if (!url.contains("://")) url = "https://$url"
        if (!url.startsWith("https://", ignoreCase = true)) return null
        val afterScheme = url.substring("https://".length)
        val host = afterScheme.substringBefore('/').substringBefore('?')
        if (host.isBlank() || host.contains('@')) return null
        return url
    }

    internal fun matchesSupportedVersions(elem: JsonElement?): Boolean {
        if (elem == null) return true
        val expressions = when (elem) {
            is JsonPrimitive -> listOf(elem.content)
            else -> elem.asArr().orEmpty().mapNotNull { it.asStr() }
        }.filter { it.isNotBlank() }
        if (expressions.isEmpty()) return true
        return expressions.any { expr ->
            expr.split('&').all { clause -> matchesClause(clause.trim()) }
        }
    }

    private fun matchesClause(clause: String): Boolean {
        if (clause.isEmpty() || clause == "*") return true
        val ops = listOf(">=", "<=", "!=", ">", "<", "=", "^", "~")
        val op = ops.firstOrNull { clause.startsWith(it) } ?: "="
        val verStr = clause.removePrefix(op).trim()
        val parts = verStr.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.isEmpty()) return true
        val target = Triple(parts.getOrElse(0) { 0 }, parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 })
        val cmp = compareVersions(COMPAT_VERSION, target)
        return when (op) {
            ">=" -> cmp >= 0
            "<=" -> cmp <= 0
            "!=" -> cmp != 0
            ">" -> cmp > 0
            "<" -> cmp < 0
            "^" -> cmp >= 0 && COMPAT_VERSION.first == target.first
            "~" -> cmp >= 0 && COMPAT_VERSION.first == target.first && COMPAT_VERSION.second == target.second
            else -> cmp == 0
        }
    }

    private fun compareVersions(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int {
        if (a.first != b.first) return a.first.compareTo(b.first)
        if (a.second != b.second) return a.second.compareTo(b.second)
        return a.third.compareTo(b.third)
    }
}
