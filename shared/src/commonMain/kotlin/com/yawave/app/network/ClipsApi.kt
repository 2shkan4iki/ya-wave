package com.yawave.app.network

import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.model.Track
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonElement

/**
 * Resolves direct MP4 URLs for music videos and animated track covers.
 * Resolves via `/clips?clip-ids=<id>` and the VH player JSON endpoint.
 */
class ClipsApi(
    private val client: HttpClient = HttpClientFactory.create(),
) {
    companion object {
        const val VH_PLAYER_BASE = "https://frontend.vh.yandex.ru/player"
        const val USER_AGENT = "YaWave/1.0"

        internal fun normalizeVideoUrl(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val withScheme = when {
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("https://") || trimmed.startsWith("http://") -> trimmed
                else -> "https://$trimmed"
            }
            return withScheme
        }

        internal fun isMp4Url(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
            return lower.contains(".mp4")
        }

        internal fun extractMp4FromVh(v: JsonElement): String? {
            val streams = (v.pointer("/content/streams") ?: v.asObj()?.get("streams")).asArr() ?: return null

            fun score(s: JsonElement, idx: Int): Long {
                val h = s.asObj()?.get("height").asLong() ?: 0L
                val w = s.asObj()?.get("width").asLong() ?: 0L
                val br = s.asObj()?.get("bitrate").asLong() ?: 0L
                val res = maxOf(h, w)
                return when {
                    res > 0L -> {
                        val capped = if (res <= 1080L) res * 10_000L else 1080L * 10_000L - (res - 1080L)
                        capped + br.coerceAtMost(9_999L)
                    }
                    br > 0L -> br
                    else -> idx.toLong() + 1L
                }
            }

            var best: Pair<Long, String>? = null
            streams.forEachIndexed { idx, s ->
                val obj = s.asObj()
                val stype = obj?.get("stream_type").asStr() ?: obj?.get("streamType").asStr() ?: ""
                if (stype.equals("mp4", ignoreCase = true)) {
                    val u = normalizeVideoUrl(obj?.get("url").asStr() ?: obj?.get("uri").asStr())
                    if (u != null && (u.startsWith("https://") || u.startsWith("http://"))) {
                        val sc = score(s, idx)
                        val cur = best
                        if (cur == null || sc >= cur.first) {
                            best = sc to u
                        }
                    }
                }
            }
            best?.let { return it.second }

            streams.forEachIndexed { idx, s ->
                val obj = s.asObj()
                val u = normalizeVideoUrl(obj?.get("url").asStr() ?: obj?.get("uri").asStr())
                if (isMp4Url(u)) {
                    val sc = score(s, idx)
                    val cur = best
                    if (cur == null || sc >= cur.first) {
                        best = sc to u!!
                    }
                }
            }
            return best?.second
        }
    }

    private val urlCache = LinkedHashMap<String, String?>()
    private val urlCacheLock = SyncReLock()

    suspend fun resolveVideoUrl(api: YaMusicApi, track: Track): String? {
        val cacheKey = track.id.substringBefore(':').ifBlank { track.id }
        urlCacheLock.withLock {
            if (urlCache.containsKey(cacheKey)) {
                val hit = urlCache.remove(cacheKey)
                urlCache[cacheKey] = hit
                return hit
            }
        }
        val resolved = resolveUncached(api, track)
        urlCacheLock.withLock {
            while (urlCache.size >= 64) {
                val oldest = urlCache.keys.firstOrNull() ?: break
                urlCache.remove(oldest)
            }
            urlCache[cacheKey] = resolved
        }
        return resolved
    }

    private suspend fun resolveUncached(api: YaMusicApi, track: Track): String? {
        val bg = normalizeVideoUrl(track.backgroundVideoUri)
        if (isMp4Url(bg)) {
            return bg
        }
        var clipId = track.clipIds.firstOrNull()
        if (clipId == null && track.id.isNotBlank()) {
            val normalizedId = track.id.substringBefore(':')
            val fullTrack = api.tracks(listOf(track.id)).getOrNull()
                ?.firstOrNull { it.id.substringBefore(':') == normalizedId }
            if (fullTrack != null) {
                val fullBg = normalizeVideoUrl(fullTrack.backgroundVideoUri)
                if (isMp4Url(fullBg)) {
                    return fullBg
                }
                clipId = fullTrack.clipIds.firstOrNull()
            }
        }
        val resolvedClipId = clipId ?: return null
        val playerId = api.clipPlayerId(resolvedClipId).getOrNull() ?: return null
        val resp = runCatching {
            client.get("$VH_PLAYER_BASE/$playerId.json") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                timeout {
                    requestTimeoutMillis = 6_000L
                    connectTimeoutMillis = 4_000L
                }
            }
        }.getOrNull() ?: return null
        if (!resp.status.isSuccess()) return null
        val json = runCatching { HttpClientFactory.json.parseToJsonElement(resp.bodyAsText()) }.getOrNull() ?: return null
        return extractMp4FromVh(json)
    }
}
