package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asDouble
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.ui.state.SloplessMode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/**
 * AI-generated music detection client backed by `https://slopless.art/api`.
 * Ported from FckYMusic `yamusic-rs/crates/core/src/slopless.rs`.
 */
object SloplessService {
    private const val BASE_URL = "https://slopless.art/api"
    private const val TRACK_AI_THRESHOLD = 0.5f
    private const val SUCCESS_TTL_MS = 3_600_000L // 1 hour
    private const val ERROR_TTL_MS = 30_000L // 30 seconds
    private const val MAX_CACHE_ENTRIES = 2000

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    data class ArtistVerdict(
        val aiRatio: Float,
        val definitivelyClean: Boolean,
        val ok: Boolean,
        val expiresAtMs: Long,
    )

    data class TrackVerdict(
        val score: Float,
        val ok: Boolean,
        val expiresAtMs: Long,
    )

    @Volatile
    private var artistCache: Map<String, ArtistVerdict> = emptyMap()

    @Volatile
    private var trackCache: Map<String, TrackVerdict> = emptyMap()
    private val plainClient by lazy { HttpClient() }

    private fun evaluate(
        mode: SloplessMode,
        thresholdPercent: Int,
        artists: List<ArtistVerdict>,
        track: TrackVerdict?,
    ): Boolean {
        val threshold = (thresholdPercent.coerceIn(1, 100) / 100f).coerceIn(0.01f, 1.0f)
        val trackIsAi = track != null && track.score > TRACK_AI_THRESHOLD
        return when (mode) {
            SloplessMode.TrackOnly -> trackIsAi
            SloplessMode.Paranoid -> artists.any { it.aiRatio > 0f } || trackIsAi
            SloplessMode.Balanced -> artists.any { it.aiRatio >= threshold } || trackIsAi
        }
    }

    /**
     * Checks if a track is AI-generated using cached/remote verdicts from `slopless.art`.
     * Uses the fast-path from `slopless.rs`: in Balanced/Paranoid modes, checks artists first
     * and skips the track request if an artist already triggers AI or all artists are definitively clean.
     */
    suspend fun checkTrack(
        trackId: String,
        artistIds: List<String>,
        mode: SloplessMode,
        thresholdPercent: Int,
        client: HttpClient = plainClient,
    ): Boolean = runBackground {
        val cleanTrackId = trackId.trim()
        if (cleanTrackId.isEmpty()) return@runBackground false
        val cleanArtistIds = artistIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val artistVerdicts = if (mode == SloplessMode.TrackOnly) {
            emptyList()
        } else {
            cleanArtistIds.map { fetchArtist(it, client) }
        }

        if (mode != SloplessMode.TrackOnly && artistVerdicts.isNotEmpty()) {
            if (evaluate(mode, thresholdPercent, artistVerdicts, null)) {
                return@runBackground true
            }
            if (artistVerdicts.all { it.definitivelyClean }) {
                return@runBackground false
            }
        }

        val trackVerdict = fetchTrack(cleanTrackId, client)
        evaluate(mode, thresholdPercent, artistVerdicts, trackVerdict)
    }

    /**
     * Synchronous cache-only check for immediate UI badge rendering.
     */
    fun cachedIsAi(
        trackId: String,
        artistIds: List<String>,
        mode: SloplessMode,
        thresholdPercent: Int,
    ): Boolean? {
        val now = currentEpochMillis()
        val trackVerdict = trackCache[trackId]?.takeIf { it.expiresAtMs > now }
        if (mode == SloplessMode.TrackOnly) {
            return trackVerdict?.let { it.score > TRACK_AI_THRESHOLD }
        }
        val artists = artistIds.mapNotNull { artistCache[it]?.takeIf { v -> v.expiresAtMs > now } }
        if (artists.isNotEmpty() && evaluate(mode, thresholdPercent, artists, null)) {
            return true
        }
        if (artistIds.isNotEmpty() && artists.size == artistIds.size && artists.all { it.definitivelyClean }) {
            return false
        }
        if (trackVerdict != null) {
            return evaluate(mode, thresholdPercent, artists, trackVerdict)
        }
        return null
    }

    private suspend fun fetchArtist(
        artistId: String,
        client: HttpClient,
    ): ArtistVerdict = runBackground {
        val now = currentEpochMillis()
        mutex.withLock {
            artistCache[artistId]?.takeIf { it.expiresAtMs > now }?.let { return@runBackground it }
        }

        val verdict = try {
            val resp = client.get("$BASE_URL/artist/$artistId")
            when {
                resp.status == HttpStatusCode.NotFound -> ArtistVerdict(
                    aiRatio = 0f,
                    definitivelyClean = false,
                    ok = true,
                    expiresAtMs = currentEpochMillis() + SUCCESS_TTL_MS,
                )
                resp.status.isSuccess() -> {
                    val obj = json.parseToJsonElement(resp.bodyAsText()).asObj()
                    val aiTracks = (obj?.get("aiTracks") ?: obj?.get("ai_tracks")).asLong()?.toInt() ?: 0
                    val totalTracks = (obj?.get("totalTracks") ?: obj?.get("total_tracks")).asLong()?.toInt() ?: 0
                    val parsedRatio = (obj?.get("aiRatio") ?: obj?.get("ai_ratio")).asDouble()?.toFloat()
                    val ratio = (parsedRatio ?: if (totalTracks > 0) aiTracks.toFloat() / totalTracks.toFloat() else 0f)
                        .coerceIn(0f, 1f)
                    val cleanFlag = obj?.get("clean").asBool()
                    val defClean = cleanFlag ?: (totalTracks > 0 && ratio <= 0f)
                    ArtistVerdict(
                        aiRatio = ratio,
                        definitivelyClean = defClean,
                        ok = true,
                        expiresAtMs = currentEpochMillis() + SUCCESS_TTL_MS,
                    )
                }
                else -> ArtistVerdict(0f, false, ok = false, expiresAtMs = currentEpochMillis() + ERROR_TTL_MS)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            ArtistVerdict(0f, false, ok = false, expiresAtMs = currentEpochMillis() + ERROR_TTL_MS)
        }

        mutex.withLock {
            val updated = HashMap(artistCache)
            pruneIfNeeded(updated)
            updated[artistId] = verdict
            artistCache = updated
        }
        verdict
    }

    private suspend fun fetchTrack(
        trackId: String,
        client: HttpClient,
    ): TrackVerdict = runBackground {
        val now = currentEpochMillis()
        mutex.withLock {
            trackCache[trackId]?.takeIf { it.expiresAtMs > now }?.let { return@runBackground it }
        }

        val verdict = try {
            val resp = client.get("$BASE_URL/track/$trackId")
            when {
                resp.status == HttpStatusCode.NotFound -> TrackVerdict(
                    score = 0f,
                    ok = true,
                    expiresAtMs = currentEpochMillis() + SUCCESS_TTL_MS,
                )
                resp.status.isSuccess() -> {
                    val obj = json.parseToJsonElement(resp.bodyAsText()).asObj()
                    val rawScore = (obj?.get("score") ?: obj?.get("aiScore") ?: obj?.get("ai_score")).asDouble()?.toFloat()
                    val isAiFlag = (obj?.get("isAi") ?: obj?.get("is_ai")).asBool()
                    val score = (rawScore ?: if (isAiFlag == true) 1f else 0f).coerceIn(0f, 1f)
                    TrackVerdict(
                        score = score,
                        ok = true,
                        expiresAtMs = currentEpochMillis() + SUCCESS_TTL_MS,
                    )
                }
                else -> TrackVerdict(0f, ok = false, expiresAtMs = currentEpochMillis() + ERROR_TTL_MS)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            TrackVerdict(0f, ok = false, expiresAtMs = currentEpochMillis() + ERROR_TTL_MS)
        }

        mutex.withLock {
            val updated = HashMap(trackCache)
            pruneIfNeeded(updated)
            updated[trackId] = verdict
            trackCache = updated
        }
        verdict
    }

    private fun <V> pruneIfNeeded(map: MutableMap<String, V>) {
        if (map.size < MAX_CACHE_ENTRIES) return
        val dropCount = map.size / 4
        val iter = map.entries.iterator()
        var removed = 0
        while (iter.hasNext() && removed < dropCount) {
            iter.next()
            iter.remove()
            removed++
        }
    }
}
