package com.yawave.app.network

import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.model.Track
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
                val stype = s.asObj()?.get("stream_type").asStr() ?: ""
                if (stype.equals("mp4", ignoreCase = true)) {
                    val u = s.asObj()?.get("url").asStr()
                    if (u != null && u.startsWith("https://")) {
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
                val u = s.asObj()?.get("url").asStr()
                if (u != null && u.startsWith("https://") && u.contains(".mp4")) {
                    val sc = score(s, idx)
                    val cur = best
                    if (cur == null || sc >= cur.first) {
                        best = sc to u
                    }
                }
            }
            return best?.second
        }
    }

    private val urlCache = mutableMapOf<String, String?>()

    suspend fun resolveVideoUrl(api: YaMusicApi, track: Track): String? {
        if (track.id in urlCache) return urlCache[track.id]
        val resolved = resolveUncached(api, track)
        if (urlCache.size >= 256) urlCache.clear()
        urlCache[track.id] = resolved
        return resolved
    }

    private suspend fun resolveUncached(api: YaMusicApi, track: Track): String? {
        val bg = track.backgroundVideoUri
        if (bg != null && bg.startsWith("https://") && bg.contains(".mp4")) {
            return bg
        }
        val clipId = track.clipIds.firstOrNull() ?: return null
        val playerId = api.clipPlayerId(clipId).getOrNull() ?: return null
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
