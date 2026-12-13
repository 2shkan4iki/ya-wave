package com.yawave.app.network

import com.yawave.app.network.model.Lyrics
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * LRCLIB lyrics API client.
 * Requests are sent without Yandex authorization headers.
 */
class LrclibApi(
    private val client: HttpClient = HttpClientFactory.create(),
) {
    companion object {
        const val MIRROR_API_BASE = "https://censor.kajitsy.xyz/lrclib"
        const val API_BASE = "https://lrclib.net/api"
        val API_BASES: List<String> = listOf(MIRROR_API_BASE, API_BASE)
        const val MAX_CACHE_ENTRIES = 64
        const val REQUEST_TIMEOUT_MS = 3_500L
        const val USER_AGENT = "YaWave/1.0"
    }

    @Volatile
    var enabled: Boolean = true

    @Serializable
    internal data class LrclibItem(
        @SerialName("trackName") val trackName: String = "",
        @SerialName("artistName") val artistName: String = "",
        val duration: Double? = null,
        val instrumental: Boolean = false,
        @SerialName("syncedLyrics") val syncedLyrics: String? = null,
        @SerialName("plainLyrics") val plainLyrics: String? = null,
    )

    private data class CachedLyrics(val synced: String?, val plain: String?)

    private val cache = LinkedHashMap<String, CachedLyrics>()

    private fun nonEmpty(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() }

    private fun toLyrics(synced: String?, plain: String?): Lyrics? {
        val syncedLines = synced?.let(JsonParsers::parseLrc).orEmpty()
        val plainLines = nonEmpty(plain)?.lines().orEmpty()
        if (syncedLines.none { it.text.isNotBlank() } && plainLines.none { it.isNotBlank() }) return null
        return Lyrics(synced = syncedLines, source = "LRCLIB", text = plainLines)
    }

    internal fun scoreCandidate(
        item: LrclibItem,
        title: String,
        primaryArtist: String,
        durationSecs: Double?,
    ): Int {
        if (item.instrumental) return Int.MIN_VALUE
        val hasSynced = !item.syncedLyrics.isNullOrBlank()
        if (!hasSynced && item.plainLyrics.isNullOrBlank()) return Int.MIN_VALUE

        var score = 100
        if (durationSecs != null && item.duration != null) {
            val diff = abs(durationSecs - item.duration)
            when {
                diff <= 3.0 -> score += 30
                diff <= 10.0 -> score += 15
                diff > 30.0 -> score -= 40
            }
        }
        val wantTitle = title.trim().lowercase()
        if (wantTitle.isNotEmpty() && item.trackName.trim().lowercase() == wantTitle) {
            score += 20
        }
        val wantArtist = primaryArtist.trim().lowercase()
        if (wantArtist.isNotEmpty() && item.artistName.lowercase().contains(wantArtist)) {
            score += 20
        }
        return score
    }

    internal fun pickBest(
        items: List<LrclibItem>,
        title: String,
        primaryArtist: String,
        durationSecs: Double?,
    ): LrclibItem? = items
        .map { it to scoreCandidate(it, title, primaryArtist, durationSecs) }
        .filter { it.second > Int.MIN_VALUE }
        .maxWithOrNull(compareBy<Pair<LrclibItem, Int>> { it.second }.thenBy { !it.first.syncedLyrics.isNullOrBlank() })
        ?.first

    private suspend fun getWithFallback(
        path: String,
        configure: io.ktor.client.request.HttpRequestBuilder.() -> Unit,
    ): io.ktor.client.statement.HttpResponse? {
        for (base in API_BASES) {
            if (!enabled) return null
            val resp = runCatching {
                client.get("$base$path") {
                    header(HttpHeaders.UserAgent, USER_AGENT)
                    configure()
                    timeout {
                        requestTimeoutMillis = REQUEST_TIMEOUT_MS
                        connectTimeoutMillis = 3_000L
                    }
                }
            }.getOrNull() ?: continue
            // Fall back to the next mirror only on server/gateway errors or access blocks,
            // not on normal 200/404 responses from LRCLIB itself.
            if (resp.status.value >= 500 || resp.status.value == 403) continue
            return resp
        }
        return null
    }

    private suspend fun queryGet(artist: String, title: String, album: String, durationSecs: Long?): LrclibItem? {
        val resp = getWithFallback("/get") {
            parameter("artist_name", artist)
            parameter("track_name", title)
            if (album.trim().isNotEmpty()) parameter("album_name", album.trim())
            if (durationSecs != null && durationSecs > 0L) parameter("duration", durationSecs.toString())
        } ?: return null
        if (!resp.status.isSuccess()) return null
        val item = runCatching {
            HttpClientFactory.json.decodeFromString<LrclibItem>(resp.bodyAsText())
        }.getOrNull() ?: return null
        if (item.instrumental) return null
        if (nonEmpty(item.syncedLyrics) == null && nonEmpty(item.plainLyrics) == null) return null
        return item
    }

    private suspend fun querySearch(
        params: List<Pair<String, String>>,
        title: String,
        primaryArtist: String,
        durationSecs: Double?,
    ): LrclibItem? {
        val resp = getWithFallback("/search") {
            for ((k, v) in params) parameter(k, v)
        } ?: return null
        if (!resp.status.isSuccess()) return null
        val items = runCatching {
            HttpClientFactory.json.decodeFromString<List<LrclibItem>>(resp.bodyAsText())
        }.getOrNull() ?: return null
        return pickBest(items, title, primaryArtist, durationSecs)
    }

    suspend fun fetch(
        trackId: String,
        title: String,
        artists: String,
        album: String,
        durationMs: Long,
    ): Lyrics? {
        val cleanTitle = title.trim()
        val cleanArtists = artists.trim()
        if (cleanTitle.isEmpty()) return null

        val cacheKey = trackId.ifEmpty { "${cleanArtists.lowercase()}::${cleanTitle.lowercase()}" }
        cache[cacheKey]?.let { hit ->
            cache.remove(cacheKey)
            cache[cacheKey] = hit
            return toLyrics(hit.synced, hit.plain)
        }
        if (!enabled) return null

        val primaryArtist = cleanArtists.substringBefore(',').trim()
        val durationSecs = if (durationMs > 0L) (durationMs + 500L) / 1_000L else null
        val durationDouble = if (durationMs > 0L) durationMs.toDouble() / 1_000.0 else null

        var found = if (cleanArtists.isNotEmpty()) {
            queryGet(primaryArtist, cleanTitle, album, durationSecs)
        } else {
            null
        }
        if (found?.syncedLyrics.isNullOrBlank() && primaryArtist.isNotEmpty()) {
            val searched = querySearch(
                listOf("track_name" to cleanTitle, "artist_name" to primaryArtist),
                cleanTitle,
                primaryArtist,
                durationDouble,
            )
            found = pickBest(listOfNotNull(found, searched), cleanTitle, primaryArtist, durationDouble)
        }
        if (found?.syncedLyrics.isNullOrBlank()) {
            val q = if (primaryArtist.isEmpty()) cleanTitle else "$primaryArtist $cleanTitle"
            val searched = querySearch(listOf("q" to q), cleanTitle, primaryArtist, durationDouble)
            found = pickBest(listOfNotNull(found, searched), cleanTitle, primaryArtist, durationDouble)
        }
        if (found == null && !enabled) return null

        val synced = nonEmpty(found?.syncedLyrics)
            ?.takeIf { JsonParsers.parseLrc(it).any { line -> line.text.isNotBlank() } }
        val entry = CachedLyrics(
            synced = synced,
            plain = if (synced == null) nonEmpty(found?.plainLyrics) else null,
        )
        cache.remove(cacheKey)
        while (cache.size >= MAX_CACHE_ENTRIES) {
            val oldest = cache.keys.firstOrNull() ?: break
            cache.remove(oldest)
        }
        cache[cacheKey] = entry
        return toLyrics(entry.synced, entry.plain)
    }
}
