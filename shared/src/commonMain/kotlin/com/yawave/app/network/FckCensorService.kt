package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.Volatile

/**
 * Uncensored track catalog & audio replacement service backed by FckCensorData (`list_v2.json`).
 * Ported from FckYMusic `yamusic-rs/crates/core/src/censor.rs`.
 */
object FckCensorService {
    private const val GITHUB_URL =
        "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/list_v2.json"
    private const val JSDELIVR_URL =
        "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/list_v2.json"
    private const val REFRESH_INTERVAL_MS = 30L * 60L * 1000L
    private const val ERROR_COOLDOWN_MS = 60_000L

    private val COMPAT_VERSION = Triple(2, 1, 2)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val plainClient by lazy { HttpClient() }

    data class TrackOverride(
        val title: String? = null,
        val durationMs: Long? = null,
        val cover: String? = null,
        val audioSourceId: String? = null,
        val hasAudio: Boolean = false,
    )

    internal data class Catalog(
        val remoteAudio: Map<String, String> = emptyMap(),
        val tracks: Map<String, TrackOverride> = emptyMap(),
    )

    @Volatile
    var enabled: Boolean = false

    @Volatile
    private var catalog: Catalog = Catalog()

    @Volatile
    private var lastLoadedAtMs: Long = 0L

    @Volatile
    private var lastErrorAtMs: Long = 0L

    suspend fun ensureLoaded(client: HttpClient = plainClient) {
        if (!enabled) return
        val now = currentEpochMillis()
        if (lastLoadedAtMs > 0L && now - lastLoadedAtMs < REFRESH_INTERVAL_MS) return
        if (lastErrorAtMs > 0L && now - lastErrorAtMs < ERROR_COOLDOWN_MS) return

        mutex.withLock {
            val now2 = currentEpochMillis()
            if (lastLoadedAtMs > 0L && now2 - lastLoadedAtMs < REFRESH_INTERVAL_MS) return
            if (lastErrorAtMs > 0L && now2 - lastErrorAtMs < ERROR_COOLDOWN_MS) return

            val body = fetchFirstAvailable(client, listOf(GITHUB_URL, JSDELIVR_URL))
            if (body != null) {
                val parsed = runCatching { parseListV2(body) }.getOrNull()
                if (parsed != null) {
                    catalog = parsed
                    lastLoadedAtMs = currentEpochMillis()
                    lastErrorAtMs = 0L
                    return
                }
            }
            lastErrorAtMs = currentEpochMillis()
        }
    }

    fun replacementUrl(trackId: String): String? {
        LocalAudioReplacements.localAudioPath(trackId)?.let { return it }
        if (!enabled) return null
        val cat = catalog
        cat.remoteAudio[trackId]?.let { return it }
        val srcId = cat.tracks[trackId]?.audioSourceId
        if (!srcId.isNullOrBlank() && srcId != trackId) {
            LocalAudioReplacements.localAudioPath(srcId)?.let { return it }
            cat.remoteAudio[srcId]?.let { return it }
        }
        return null
    }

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

    private suspend fun fetchFirstAvailable(client: HttpClient, urls: List<String>): String? {
        for (url in urls) {
            val text = runCatching {
                val resp = client.get(url)
                if (resp.status.isSuccess()) resp.bodyAsText() else null
            }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    internal fun parseListV2(rawJson: String): Catalog {
        val root = json.parseToJsonElement(rawJson).asObj() ?: return Catalog()
        val remoteAudio = HashMap<String, String>()
        val tracks = HashMap<String, TrackOverride>()

        val sources = root["sources"].asArr()
        if (sources != null) {
            for (srcElem in sources) {
                val src = srcElem.asObj() ?: continue
                if (!matchesSupportedVersions(src["supportedVersions"])) continue

                // Metadata: first matching source wins
                src["tracks"].asObj()?.forEach { (id, elem) ->
                    if (id !in tracks) {
                        parseTrackOverride(elem)?.let { tracks[id] = it }
                    }
                }

                // Audio storages: later sources override earlier; within a source earlier storages override later (.reversed())
                val storages = src["tracksStorages"].asArr().orEmpty()
                for (storageElem in storages.asReversed()) {
                    val storage = storageElem.asObj() ?: continue
                    val template = storage["urlTemplate"].asStr()

                    storage["trackIds"].asArr().orEmpty().forEach { item ->
                        val idStr = when (item) {
                            is JsonPrimitive -> item.content
                            else -> item.asObj()?.get("id").asStr()
                        }
                        if (!idStr.isNullOrBlank()) {
                            resolveAudioUrl(idStr, template)?.let { remoteAudio[idStr] = it }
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

        return Catalog(remoteAudio = remoteAudio, tracks = tracks)
    }

    private fun parseTrackOverride(elem: JsonElement): TrackOverride? {
        val obj = elem.asObj() ?: return null
        val fc = obj["__fckCensor"].asObj()
        return TrackOverride(
            title = obj["title"].asStr()?.takeIf { it.isNotBlank() },
            durationMs = obj["durationMs"].asLong(),
            cover = (obj["coverUri"] ?: obj["ogImage"]).asStr()?.takeIf { it.isNotBlank() },
            audioSourceId = fc?.get("audioSourceId").asStr()?.takeIf { it.isNotBlank() },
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
