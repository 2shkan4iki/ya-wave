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
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement

/**
 * Resolves direct video URLs (MP4, HLS, or track background video) for music videos and animated track covers.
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

        private fun isHttpUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            return lower.startsWith("https://") || lower.startsWith("http://")
        }

        internal fun isMp4Url(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
            return lower.contains(".mp4")
        }

        internal fun isPlayableVideoUrl(url: String?): Boolean {
            if (!isHttpUrl(url)) return false
            val lower = url!!.lowercase()
            return lower.contains(".mp4") ||
                lower.contains(".m3u8") ||
                lower.contains(".webm") ||
                lower.contains("/video")
        }

        internal fun extractMp4FromVh(v: JsonElement): String? {
            val streams = (v.pointer("/content/streams") ?: v.asObj()?.get("streams")).asArr() ?: return null

            fun shortSidePx(s: JsonElement): Long {
                val h = s.asObj()?.get("height").asLong() ?: 0L
                val w = s.asObj()?.get("width").asLong() ?: 0L
                return if (h > 0L && w > 0L) minOf(h, w) else maxOf(h, w)
            }

            fun score(s: JsonElement, idx: Int): Long {
                val h = s.asObj()?.get("height").asLong() ?: 0L
                val w = s.asObj()?.get("width").asLong() ?: 0L
                val br = s.asObj()?.get("bitrate").asLong() ?: 0L
                val shortSide = shortSidePx(s)
                val longSide = maxOf(h, w)
                return when {
                    shortSide > 0L -> {
                        val capped = if (shortSide <= 1080L) {
                            shortSide * 100_000L + longSide.coerceAtMost(9_999L) * 10L
                        } else {
                            1080L * 100_000L - (shortSide - 1080L) * 100L
                        }
                        capped + br.coerceAtMost(9_999L)
                    }
                    br > 0L -> br
                    else -> idx.toLong() + 1L
                }
            }

            data class ScoredStream(val score: Long, val shortSide: Long, val url: String)

            fun bestMatch(predicate: (stype: String, url: String) -> Boolean): ScoredStream? {
                var best: ScoredStream? = null
                streams.forEachIndexed { idx, s ->
                    val obj = s.asObj()
                    val stype = obj?.get("stream_type").asStr() ?: obj?.get("streamType").asStr() ?: ""
                    val u = normalizeVideoUrl(obj?.get("url").asStr() ?: obj?.get("uri").asStr()) ?: return@forEachIndexed
                    if (isHttpUrl(u) && predicate(stype, u)) {
                        val sc = score(s, idx)
                        val cur = best
                        if (cur == null || sc >= cur.score) {
                            best = ScoredStream(sc, shortSidePx(s), u)
                        }
                    }
                }
                return best
            }

            val bestMp4 = bestMatch { stype, _ -> stype.equals("mp4", ignoreCase = true) }
                ?: bestMatch { _, url -> isMp4Url(url) }
            val bestHls = bestMatch { stype, url ->
                stype.equals("hls", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)
            }
            if (bestMp4 != null && (bestMp4.shortSide == 0L || bestMp4.shortSide >= 720L || bestHls == null)) {
                return bestMp4.url
            }
            return bestHls?.url
                ?: bestMp4?.url
                ?: bestMatch { _, _ -> true }?.url
        }
    }

    private sealed interface ResolveOutcome {
        data class Found(val url: String) : ResolveOutcome
        data object NotFound : ResolveOutcome
        data object TransientFailure : ResolveOutcome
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
        return when (val outcome = resolveUncached(api, track)) {
            is ResolveOutcome.Found -> {
                putCache(cacheKey, outcome.url)
                outcome.url
            }
            ResolveOutcome.NotFound -> {
                putCache(cacheKey, null)
                null
            }
            ResolveOutcome.TransientFailure -> null
        }
    }

    private fun putCache(cacheKey: String, value: String?) {
        urlCacheLock.withLock {
            urlCache.remove(cacheKey)
            while (urlCache.size >= 64) {
                val oldest = urlCache.keys.firstOrNull() ?: break
                urlCache.remove(oldest)
            }
            urlCache[cacheKey] = value
        }
    }

    private suspend fun resolveUncached(api: YaMusicApi, track: Track): ResolveOutcome {
        val bg = normalizeVideoUrl(track.backgroundVideoUri)
        if (isPlayableVideoUrl(bg) || isHttpUrl(bg)) {
            return ResolveOutcome.Found(bg!!)
        }
        var hadTransientFailure = false
        var clipId = track.clipIds.firstOrNull()
        if (clipId == null && track.id.isNotBlank()) {
            val normalizedId = track.id.substringBefore(':')
            val tracksResult = api.tracks(listOf(track.id))
            if (tracksResult.isFailure) {
                val err = tracksResult.exceptionOrNull()
                if (err is CancellationException) throw err
                hadTransientFailure = true
            } else {
                val fullTrack = tracksResult.getOrNull()
                    ?.firstOrNull { it.id.substringBefore(':') == normalizedId }
                if (fullTrack != null) {
                    val fullBg = normalizeVideoUrl(fullTrack.backgroundVideoUri)
                    if (isPlayableVideoUrl(fullBg) || isHttpUrl(fullBg)) {
                        return ResolveOutcome.Found(fullBg!!)
                    }
                    clipId = fullTrack.clipIds.firstOrNull()
                }
            }
        }
        val resolvedClipId = clipId
            ?: return if (hadTransientFailure) ResolveOutcome.TransientFailure else ResolveOutcome.NotFound
        val playerIdResult = api.clipPlayerId(resolvedClipId)
        if (playerIdResult.isFailure) {
            val err = playerIdResult.exceptionOrNull()
            if (err is CancellationException) throw err
            return ResolveOutcome.TransientFailure
        }
        val playerId = playerIdResult.getOrNull() ?: return ResolveOutcome.NotFound
        val resp = try {
            client.get("$VH_PLAYER_BASE/$playerId.json") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                timeout {
                    requestTimeoutMillis = 6_000L
                    connectTimeoutMillis = 4_000L
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return ResolveOutcome.TransientFailure
        }
        if (!resp.status.isSuccess()) return ResolveOutcome.TransientFailure
        val json = try {
            HttpClientFactory.json.parseToJsonElement(resp.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return ResolveOutcome.TransientFailure
        }
        return extractMp4FromVh(json)?.let { ResolveOutcome.Found(it) } ?: ResolveOutcome.NotFound
    }
}
