package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asDouble
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

enum class SloplessApiMode(val key: String) {
    Balance("balance"),
    Paranoid("paranoid"),
    TrackOnly("track_only");

    companion object {
        fun parse(s: String): SloplessApiMode = when (s) {
            "paranoid" -> Paranoid
            "track_only" -> TrackOnly
            else -> Balance
        }
    }
}

enum class SloplessDecision { Nothing, Skip, DislikeAndSkip }

enum class SloplessAutoAction {
    None, Skip, SkipIfNotLiked, Dislike, DislikeIfNotLiked;

    fun decide(isLiked: Boolean): SloplessDecision = when (this) {
        None -> SloplessDecision.Nothing
        Skip -> SloplessDecision.Skip
        SkipIfNotLiked -> if (!isLiked) SloplessDecision.Skip else SloplessDecision.Nothing
        Dislike -> SloplessDecision.DislikeAndSkip
        DislikeIfNotLiked -> if (!isLiked) SloplessDecision.DislikeAndSkip else SloplessDecision.Nothing
    }
}

data class ArtistVerdict(
    val aiRatio: Float,
    val definitivelyClean: Boolean,
    val ok: Boolean,
)

data class TrackVerdict(
    val score: Float,
    val ok: Boolean,
)

/**
 * Slopless API integration for AI-track detection.
 * Requests are sent without Yandex authorization headers.
 */
class SloplessApi(
    private val client: HttpClient = HttpClientFactory.create(),
) {
    companion object {
        const val API_BASE = "https://slopless.art/api"
        const val SUCCESS_TTL_MS = 3_600_000L
        const val ERROR_TTL_MS = 30_000L
        const val MAX_CACHE_ENTRIES = 2000
        const val REQUEST_TIMEOUT_MS = 5_000L
        const val TRACK_AI_THRESHOLD = 0.5f
        const val USER_AGENT = "YaWave/1.0"

        fun evaluate(
            mode: SloplessApiMode,
            artistThreshold: Float,
            artists: List<ArtistVerdict>,
            track: TrackVerdict?,
        ): Boolean {
            val thr = artistThreshold.coerceIn(0.01f, 1.0f)
            return when (mode) {
                SloplessApiMode.TrackOnly -> track != null && track.score > TRACK_AI_THRESHOLD
                SloplessApiMode.Paranoid ->
                    artists.any { it.aiRatio > 0f } || (track != null && track.score > TRACK_AI_THRESHOLD)
                SloplessApiMode.Balance ->
                    artists.any { it.aiRatio >= thr } || (track != null && track.score > TRACK_AI_THRESHOLD)
            }
        }
    }

    private data class CacheEntry<T>(val value: T, val expiresAtMs: Long)

    private val artistCache = mutableMapOf<String, CacheEntry<ArtistVerdict>>()
    private val trackCache = mutableMapOf<String, CacheEntry<TrackVerdict>>()
    private val whitelist = mutableSetOf<String>()

    fun setWhitelist(ids: Collection<String>) {
        whitelist.clear()
        ids.filter { it.isNotEmpty() }.forEach(whitelist::add)
    }

    fun isWhitelisted(trackId: String): Boolean = trackId.isNotEmpty() && trackId in whitelist

    fun clearCache() {
        artistCache.clear()
        trackCache.clear()
    }

    private fun <T> trimCache(map: MutableMap<String, CacheEntry<T>>, nowMs: Long) {
        if (map.size < MAX_CACHE_ENTRIES) return
        map.entries.removeAll { it.value.expiresAtMs <= nowMs }
        if (map.size >= MAX_CACHE_ENTRIES) {
            val keys = map.keys.take(map.size / 4)
            keys.forEach(map::remove)
        }
    }

    suspend fun artistVerdict(artistId: String): ArtistVerdict {
        if (artistId.isEmpty()) return ArtistVerdict(0f, false, ok = true)
        val now = currentEpochMillis()
        artistCache[artistId]?.takeIf { it.expiresAtMs > now }?.let { return it.value }

        val verdict = fetchArtist(artistId)
        val ttl = if (verdict.ok) SUCCESS_TTL_MS else ERROR_TTL_MS
        trimCache(artistCache, now)
        artistCache[artistId] = CacheEntry(verdict, now + ttl)
        return verdict
    }

    suspend fun trackVerdict(trackId: String): TrackVerdict {
        if (trackId.isEmpty()) return TrackVerdict(0f, ok = true)
        val now = currentEpochMillis()
        trackCache[trackId]?.takeIf { it.expiresAtMs > now }?.let { return it.value }

        val verdict = fetchTrack(trackId)
        val ttl = if (verdict.ok) SUCCESS_TTL_MS else ERROR_TTL_MS
        trimCache(trackCache, now)
        trackCache[trackId] = CacheEntry(verdict, now + ttl)
        return verdict
    }

    suspend fun checkTrack(
        trackId: String,
        artistIds: List<String>,
        mode: SloplessApiMode = SloplessApiMode.Balance,
        artistThreshold: Float = 0.10f,
    ): Boolean {
        if (trackId.isEmpty() || isWhitelisted(trackId)) return false
        if (mode == SloplessApiMode.TrackOnly) {
            return evaluate(mode, artistThreshold, emptyList(), trackVerdict(trackId))
        }
        val artistVerdicts = artistIds.map { artistVerdict(it) }
        if (evaluate(mode, artistThreshold, artistVerdicts, null)) return true
        if (artistVerdicts.isNotEmpty() && artistVerdicts.all { it.definitivelyClean }) return false
        return evaluate(mode, artistThreshold, artistVerdicts, trackVerdict(trackId))
    }

    private suspend fun fetchArtist(artistId: String): ArtistVerdict {
        val resp = runCatching {
            client.get("$API_BASE/artist/$artistId") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                timeout {
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    connectTimeoutMillis = 4_000L
                }
            }
        }.getOrNull() ?: return ArtistVerdict(0f, false, ok = false)
        if (resp.status.value == 404) return ArtistVerdict(0f, false, ok = true)
        if (!resp.status.isSuccess()) return ArtistVerdict(0f, false, ok = false)
        val obj = runCatching { HttpClientFactory.json.parseToJsonElement(resp.bodyAsText()).asObj() }.getOrNull()
            ?: return ArtistVerdict(0f, false, ok = false)
        val aiRatioRaw = (obj["aiRatio"] ?: obj["ai_ratio"]).asDouble()?.toFloat()
        val aiTracks = (obj["aiTracks"] ?: obj["ai_tracks"]).asLong() ?: 0L
        val totalTracks = (obj["totalTracks"] ?: obj["total_tracks"]).asLong() ?: 0L
        val ratio = aiRatioRaw ?: if (totalTracks > 0L) aiTracks.toFloat() / totalTracks.toFloat() else 0f
        val clean = obj["clean"].asBool() ?: (totalTracks > 0L && ratio <= 0f)
        return ArtistVerdict(ratio.coerceIn(0f, 1f), clean, ok = true)
    }

    private suspend fun fetchTrack(trackId: String): TrackVerdict {
        val resp = runCatching {
            client.get("$API_BASE/track/$trackId") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                timeout {
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    connectTimeoutMillis = 4_000L
                }
            }
        }.getOrNull() ?: return TrackVerdict(0f, ok = false)
        if (resp.status.value == 404) return TrackVerdict(0f, ok = true)
        if (!resp.status.isSuccess()) return TrackVerdict(0f, ok = false)
        val obj = runCatching { HttpClientFactory.json.parseToJsonElement(resp.bodyAsText()).asObj() }.getOrNull()
            ?: return TrackVerdict(0f, ok = false)
        val score = (obj["score"] ?: obj["aiScore"] ?: obj["ai_score"]).asDouble()?.toFloat()
            ?: if ((obj["isAi"] ?: obj["is_ai"]).asBool() == true) 1f else 0f
        return TrackVerdict(score.coerceIn(0f, 1f), ok = true)
    }
}
