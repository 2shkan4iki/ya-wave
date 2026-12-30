package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asDouble
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.model.Track
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import com.yawave.app.ui.state.SloplessMode
import kotlin.concurrent.Volatile
import io.ktor.client.HttpClient
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * AI-generated music detection client backed by `https://slopless.art/api`.
 * Ported from FckYMusic `yamusic-rs/crates/core/src/slopless.rs`.
 */
object SloplessService {
    private const val BASE_URL = "https://slopless.art/api"
    private const val TRACK_AI_THRESHOLD = 0.5f
    private const val SUCCESS_TTL_MS = 3_600_000L // 1 hour
    private const val ERROR_TTL_MS = 30_000L // 30 seconds
    private const val MAX_CACHE_ENTRIES = 4000
    private const val TRACK_BATCH_EMIT_SIZE = 4

    private val json = Json { ignoreUnknownKeys = true }
    private val cacheLock = SyncReLock()

    data class ArtistVerdict(
        val aiRatio: Float,
        val definitivelyClean: Boolean,
        val ok: Boolean,
        val expiresAtMs: Long,
        val fetchedAtMs: Long = currentEpochMillis(),
    )

    data class TrackVerdict(
        val score: Float,
        val ok: Boolean,
        val expiresAtMs: Long,
        val fetchedAtMs: Long = currentEpochMillis(),
    )

    private val artistCache = LinkedHashMap<String, ArtistVerdict>()
    private val trackCache = LinkedHashMap<String, TrackVerdict>()
    private val inFlightArtists = HashMap<String, CompletableDeferred<ArtistVerdict>>()
    private val inFlightTracks = HashMap<String, CompletableDeferred<TrackVerdict>>()

    @Volatile
    private var sharedClient: HttpClient? = null

    fun setSharedClient(client: HttpClient?) {
        sharedClient = client
    }

    private fun defaultClient(): HttpClient = sharedClient ?: plainClient

    internal val plainClient: HttpClient by lazy {
        HttpClientFactory.create {
            install(HttpTimeout) {
                requestTimeoutMillis = 6_000L
                connectTimeoutMillis = 4_000L
                socketTimeoutMillis = 6_000L
            }
            install(DefaultRequest) {
                header(HttpHeaders.UserAgent, "YaWave/1.0")
            }
        }
    }

    fun clearCache() = cacheLock.withLock {
        artistCache.clear()
        trackCache.clear()
        inFlightArtists.clear()
        inFlightTracks.clear()
    }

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

    private fun evaluateArtist(
        mode: SloplessMode,
        thresholdPercent: Int,
        verdict: ArtistVerdict?,
    ): Boolean {
        if (verdict == null || !verdict.ok) return false
        val threshold = (thresholdPercent.coerceIn(1, 100) / 100f).coerceIn(0.01f, 1.0f)
        return when (mode) {
            SloplessMode.TrackOnly -> false
            SloplessMode.Paranoid -> verdict.aiRatio > 0f
            SloplessMode.Balanced -> verdict.aiRatio >= threshold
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
        client: HttpClient = defaultClient(),
    ): Boolean {
        if (HttpClientFactory.offlineMode) {
            return cachedIsAi(trackId, artistIds, mode, thresholdPercent) == true
        }
        val cleanTrackId = trackId.trim()
        if (cleanTrackId.isEmpty()) return false
        val cleanArtistIds = artistIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val artistVerdicts = if (mode == SloplessMode.TrackOnly) {
            emptyList()
        } else {
            cleanArtistIds.map { fetchArtist(it, client) }
        }

        if (mode != SloplessMode.TrackOnly && artistVerdicts.isNotEmpty()) {
            if (evaluate(mode, thresholdPercent, artistVerdicts, null)) {
                return true
            }
            if (artistVerdicts.all { it.definitivelyClean }) {
                return false
            }
        }

        val trackVerdict = fetchTrack(cleanTrackId, client)
        return evaluate(mode, thresholdPercent, artistVerdicts, trackVerdict)
    }

    /**
     * Artist-first batch evaluation for track lists.
     * Evaluates cached verdicts immediately, fetches distinct uncached artists first with bounded
     * concurrency, skips `/track/{id}` for AI or definitively-clean artists, and fetches remaining
     * indeterminate tracks in parallel while emitting newly discovered AI track IDs in coalesced batches.
     */
    suspend fun checkTracks(
        tracks: List<Track>,
        mode: SloplessMode,
        thresholdPercent: Int,
        client: HttpClient = defaultClient(),
        maxConcurrency: Int = 4,
        onAiTracksDetected: (Set<String>) -> Unit,
    ) {
        if (tracks.isEmpty()) return

        data class PreparedTrack(val id: String, val artistIds: List<String>)

        val uniqueTracks = LinkedHashMap<String, PreparedTrack>(tracks.size)
        for (track in tracks) {
            val cleanId = track.id.trim()
            if (cleanId.isEmpty() || cleanId in uniqueTracks) continue
            val cleanArtistIds = track.artistList.map { it.id.trim() }.filter { it.isNotEmpty() }.distinct()
            uniqueTracks[cleanId] = PreparedTrack(cleanId, cleanArtistIds)
        }
        if (uniqueTracks.isEmpty()) return

        // 1. Immediate cache-only evaluation
        val (cachedAiHits, unresolved) = cacheLock.withLock {
            val hits = LinkedHashSet<String>()
            val pending = ArrayList<PreparedTrack>()
            val now = currentEpochMillis()
            for (item in uniqueTracks.values) {
                when (cachedIsAiLocked(item.id, item.artistIds, mode, thresholdPercent, now)) {
                    true -> hits.add(item.id)
                    false -> Unit
                    null -> pending.add(item)
                }
            }
            hits to pending
        }
        if (cachedAiHits.isNotEmpty()) {
            onAiTracksDetected(cachedAiHits)
        }
        if (unresolved.isEmpty()) return

        // 2. Respect offline mode after reporting cached verdicts
        if (HttpClientFactory.offlineMode) return

        val concurrency = maxConcurrency.coerceAtLeast(1)

        // 3. In Balanced/Paranoid mode, fetch all distinct uncached artists first
        val stillUnresolved = if (mode != SloplessMode.TrackOnly) {
            val now = currentEpochMillis()
            val uncachedArtistIds = cacheLock.withLock {
                unresolved.asSequence()
                    .flatMap { it.artistIds.asSequence() }
                    .distinct()
                    .filter { artistId -> artistCache[artistId]?.let { it.expiresAtMs > now } != true }
                    .toList()
            }

            if (uncachedArtistIds.isNotEmpty()) {
                val artistSemaphore = Semaphore(concurrency)
                coroutineScope {
                    uncachedArtistIds.map { artistId ->
                        async {
                            artistSemaphore.withPermit {
                                fetchArtist(artistId, client)
                            }
                        }
                    }.awaitAll()
                }
            }

            // 4. Re-evaluate unresolved tracks with freshly fetched artist verdicts
            val (artistAiHits, remaining) = cacheLock.withLock {
                val hits = LinkedHashSet<String>()
                val pending = ArrayList<PreparedTrack>()
                val evalNow = currentEpochMillis()
                for (item in unresolved) {
                    when (cachedIsAiLocked(item.id, item.artistIds, mode, thresholdPercent, evalNow)) {
                        true -> hits.add(item.id)
                        false -> Unit
                        null -> pending.add(item)
                    }
                }
                hits to pending
            }
            if (artistAiHits.isNotEmpty()) {
                onAiTracksDetected(artistAiHits)
            }
            remaining
        } else {
            unresolved
        }

        if (stillUnresolved.isEmpty()) return

        // 5. Fetch remaining indeterminate tracks with bounded concurrency and coalesced batch emission
        val trackSemaphore = Semaphore(concurrency)
        val emitMutex = Mutex()
        val pendingEmit = LinkedHashSet<String>()

        coroutineScope {
            stillUnresolved.map { item ->
                async {
                    trackSemaphore.withPermit {
                        val trackVerdict = fetchTrack(item.id, client)
                        val artistVerdicts = if (mode == SloplessMode.TrackOnly) {
                            emptyList()
                        } else {
                            val now = currentEpochMillis()
                            cacheLock.withLock {
                                item.artistIds.mapNotNull { getFreshLocked(artistCache, it, now) { v -> v.expiresAtMs } }
                            }
                        }
                        if (evaluate(mode, thresholdPercent, artistVerdicts, trackVerdict)) {
                            val batchToEmit = emitMutex.withLock {
                                pendingEmit.add(item.id)
                                if (pendingEmit.size >= TRACK_BATCH_EMIT_SIZE) {
                                    pendingEmit.toSet().also { pendingEmit.clear() }
                                } else {
                                    null
                                }
                            }
                            if (batchToEmit != null) {
                                onAiTracksDetected(batchToEmit)
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        val finalBatch = emitMutex.withLock {
            if (pendingEmit.isNotEmpty()) pendingEmit.toSet().also { pendingEmit.clear() } else null
        }
        if (finalBatch != null) {
            onAiTracksDetected(finalBatch)
        }
    }

    /**
     * Evaluates the given artist IDs against currently cached verdicts within TTL for the given mode & threshold.
     */
    fun evaluateCachedAiArtistIds(
        artistIds: Collection<String>,
        mode: SloplessMode,
        thresholdPercent: Int,
    ): Set<String> {
        if (mode == SloplessMode.TrackOnly || artistIds.isEmpty()) return emptySet()
        val now = currentEpochMillis()
        val result = LinkedHashSet<String>()
        cacheLock.withLock {
            for (rawId in artistIds) {
                val cleanId = rawId.trim()
                if (cleanId.isEmpty()) continue
                val verdict = getFreshLocked(artistCache, cleanId, now) { it.expiresAtMs }
                if (evaluateArtist(mode, thresholdPercent, verdict)) {
                    result.add(cleanId)
                }
            }
        }
        return result
    }

    /**
     * Checks a batch of artist IDs against `slopless.art`, emitting cached AI hits immediately
     * and fetching uncached artists concurrently with bounded concurrency.
     */
    suspend fun checkArtists(
        artistIds: Collection<String>,
        mode: SloplessMode,
        thresholdPercent: Int,
        client: HttpClient = defaultClient(),
        maxConcurrency: Int = 4,
        onAiArtistsDetected: ((Set<String>) -> Unit)? = null,
    ): Set<String> {
        if (mode == SloplessMode.TrackOnly || artistIds.isEmpty()) return emptySet()

        val uniqueIds = LinkedHashSet<String>(artistIds.size)
        for (rawId in artistIds) {
            val cleanId = rawId.trim()
            if (cleanId.isNotEmpty()) uniqueIds.add(cleanId)
        }
        if (uniqueIds.isEmpty()) return emptySet()

        val now = currentEpochMillis()
        val (cachedAiHits, uncachedIds) = cacheLock.withLock {
            val hits = LinkedHashSet<String>()
            val missing = ArrayList<String>()
            for (id in uniqueIds) {
                val verdict = getFreshLocked(artistCache, id, now) { it.expiresAtMs }
                if (verdict != null) {
                    if (evaluateArtist(mode, thresholdPercent, verdict)) {
                        hits.add(id)
                    }
                } else {
                    missing.add(id)
                }
            }
            hits to missing
        }

        val detected = LinkedHashSet<String>(cachedAiHits)
        if (cachedAiHits.isNotEmpty()) {
            onAiArtistsDetected?.invoke(cachedAiHits)
        }
        if (uncachedIds.isEmpty() || HttpClientFactory.offlineMode) {
            return detected
        }

        val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
        val fetchedPairs = coroutineScope {
            uncachedIds.map { artistId ->
                async {
                    semaphore.withPermit {
                        artistId to fetchArtist(artistId, client)
                    }
                }
            }.awaitAll()
        }

        val newlyDetected = LinkedHashSet<String>()
        for ((artistId, verdict) in fetchedPairs) {
            if (evaluateArtist(mode, thresholdPercent, verdict)) {
                newlyDetected.add(artistId)
            }
        }
        if (newlyDetected.isNotEmpty()) {
            detected.addAll(newlyDetected)
            onAiArtistsDetected?.invoke(newlyDetected)
        }
        return detected
    }

    /**
     * Re-evaluates all given tracks against currently cached verdicts for the given mode & threshold.
     */
    fun evaluateCachedAiTrackIds(
        tracks: Collection<Track>,
        mode: SloplessMode,
        thresholdPercent: Int,
    ): Set<String> {
        if (tracks.isEmpty()) return emptySet()
        val now = currentEpochMillis()
        val result = LinkedHashSet<String>()
        cacheLock.withLock {
            for (track in tracks) {
                val cleanId = track.id.trim()
                if (cleanId.isEmpty()) continue
                val artistIds = track.artistList.map { it.id.trim() }.filter { it.isNotEmpty() }.distinct()
                if (cachedIsAiLocked(cleanId, artistIds, mode, thresholdPercent, now) == true) {
                    result.add(cleanId)
                }
            }
        }
        return result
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
        val cleanTrackId = trackId.trim()
        if (cleanTrackId.isEmpty()) return false
        val cleanArtistIds = artistIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val now = currentEpochMillis()
        return cacheLock.withLock {
            cachedIsAiLocked(cleanTrackId, cleanArtistIds, mode, thresholdPercent, now)
        }
    }

    private fun cachedIsAiLocked(
        cleanTrackId: String,
        cleanArtistIds: List<String>,
        mode: SloplessMode,
        thresholdPercent: Int,
        now: Long,
    ): Boolean? {
        val trackVerdict = getFreshLocked(trackCache, cleanTrackId, now) { it.expiresAtMs }
        if (mode == SloplessMode.TrackOnly) {
            return trackVerdict?.let { it.score > TRACK_AI_THRESHOLD }
        }
        val artists = cleanArtistIds.mapNotNull { getFreshLocked(artistCache, it, now) { v -> v.expiresAtMs } }
        if (artists.isNotEmpty() && evaluate(mode, thresholdPercent, artists, null)) {
            return true
        }
        if (cleanArtistIds.isNotEmpty() && artists.size == cleanArtistIds.size && artists.all { it.definitivelyClean }) {
            return false
        }
        if (trackVerdict != null) {
            if (evaluate(mode, thresholdPercent, artists, trackVerdict)) {
                return true
            }
            return if (artists.size == cleanArtistIds.size) false else null
        }
        return null
    }

    private suspend fun fetchArtist(artistId: String, client: HttpClient): ArtistVerdict {
        while (true) {
            val now = currentEpochMillis()
            var existing: CompletableDeferred<ArtistVerdict>? = null
            var created: CompletableDeferred<ArtistVerdict>? = null
            cacheLock.withLock {
                getFreshLocked(artistCache, artistId, now) { it.expiresAtMs }?.let { return it }
                existing = inFlightArtists[artistId]
                if (existing == null) {
                    created = CompletableDeferred<ArtistVerdict>().also { inFlightArtists[artistId] = it }
                }
            }
            if (existing != null) {
                try {
                    return existing.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            val deferred = created!!
            try {
                val verdict = executeArtistRequest(artistId, client)
                cacheLock.withLock {
                    putCacheLocked(artistCache, artistId, verdict, currentEpochMillis()) { it.expiresAtMs }
                    if (inFlightArtists[artistId] === deferred) {
                        inFlightArtists.remove(artistId)
                    }
                }
                deferred.complete(verdict)
                return verdict
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    cacheLock.withLock {
                        if (inFlightArtists[artistId] === deferred) {
                            inFlightArtists.remove(artistId)
                        }
                    }
                }
                if (t is CancellationException) {
                    deferred.cancel(t)
                } else {
                    deferred.completeExceptionally(t)
                }
                throw t
            }
        }
    }

    private suspend fun executeArtistRequest(artistId: String, client: HttpClient): ArtistVerdict {
        return try {
            val resp = client.get("$BASE_URL/artist/$artistId") {
                header(HttpHeaders.UserAgent, "YaWave/1.0")
            }
            val now = currentEpochMillis()
            when {
                resp.status == HttpStatusCode.NotFound -> ArtistVerdict(
                    aiRatio = 0f,
                    definitivelyClean = false,
                    ok = true,
                    expiresAtMs = now + SUCCESS_TTL_MS,
                    fetchedAtMs = now,
                )
                resp.status.isSuccess() -> {
                    val bodyText = resp.bodyAsText()
                    val obj = onParseDispatcher { json.parseToJsonElement(bodyText).asObj() }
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
                        expiresAtMs = now + SUCCESS_TTL_MS,
                        fetchedAtMs = now,
                    )
                }
                else -> ArtistVerdict(
                    aiRatio = 0f,
                    definitivelyClean = false,
                    ok = false,
                    expiresAtMs = now + ERROR_TTL_MS,
                    fetchedAtMs = now,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            val now = currentEpochMillis()
            ArtistVerdict(
                aiRatio = 0f,
                definitivelyClean = false,
                ok = false,
                expiresAtMs = now + ERROR_TTL_MS,
                fetchedAtMs = now,
            )
        }
    }

    private suspend fun fetchTrack(trackId: String, client: HttpClient): TrackVerdict {
        while (true) {
            val now = currentEpochMillis()
            var existing: CompletableDeferred<TrackVerdict>? = null
            var created: CompletableDeferred<TrackVerdict>? = null
            cacheLock.withLock {
                getFreshLocked(trackCache, trackId, now) { it.expiresAtMs }?.let { return it }
                existing = inFlightTracks[trackId]
                if (existing == null) {
                    created = CompletableDeferred<TrackVerdict>().also { inFlightTracks[trackId] = it }
                }
            }
            if (existing != null) {
                try {
                    return existing.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            val deferred = created!!
            try {
                val verdict = executeTrackRequest(trackId, client)
                cacheLock.withLock {
                    putCacheLocked(trackCache, trackId, verdict, currentEpochMillis()) { it.expiresAtMs }
                    if (inFlightTracks[trackId] === deferred) {
                        inFlightTracks.remove(trackId)
                    }
                }
                deferred.complete(verdict)
                return verdict
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    cacheLock.withLock {
                        if (inFlightTracks[trackId] === deferred) {
                            inFlightTracks.remove(trackId)
                        }
                    }
                }
                if (t is CancellationException) {
                    deferred.cancel(t)
                } else {
                    deferred.completeExceptionally(t)
                }
                throw t
            }
        }
    }

    private suspend fun executeTrackRequest(trackId: String, client: HttpClient): TrackVerdict {
        return try {
            val resp = client.get("$BASE_URL/track/$trackId") {
                header(HttpHeaders.UserAgent, "YaWave/1.0")
            }
            val now = currentEpochMillis()
            when {
                resp.status == HttpStatusCode.NotFound -> TrackVerdict(
                    score = 0f,
                    ok = true,
                    expiresAtMs = now + SUCCESS_TTL_MS,
                    fetchedAtMs = now,
                )
                resp.status.isSuccess() -> {
                    val bodyText = resp.bodyAsText()
                    val obj = onParseDispatcher { json.parseToJsonElement(bodyText).asObj() }
                    val rawScore = (obj?.get("score") ?: obj?.get("aiScore") ?: obj?.get("ai_score")).asDouble()?.toFloat()
                    val isAiFlag = (obj?.get("isAi") ?: obj?.get("is_ai")).asBool()
                    val score = (rawScore ?: if (isAiFlag == true) 1f else 0f).coerceIn(0f, 1f)
                    TrackVerdict(
                        score = score,
                        ok = true,
                        expiresAtMs = now + SUCCESS_TTL_MS,
                        fetchedAtMs = now,
                    )
                }
                else -> TrackVerdict(
                    score = 0f,
                    ok = false,
                    expiresAtMs = now + ERROR_TTL_MS,
                    fetchedAtMs = now,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            val now = currentEpochMillis()
            TrackVerdict(
                score = 0f,
                ok = false,
                expiresAtMs = now + ERROR_TTL_MS,
                fetchedAtMs = now,
            )
        }
    }

    private fun <V> getFreshLocked(
        map: LinkedHashMap<String, V>,
        key: String,
        nowMs: Long,
        expiresAt: (V) -> Long,
    ): V? {
        val value = map[key] ?: return null
        if (expiresAt(value) <= nowMs) {
            map.remove(key)
            return null
        }
        map.remove(key)
        map[key] = value
        return value
    }

    private fun <V> putCacheLocked(
        map: LinkedHashMap<String, V>,
        key: String,
        value: V,
        nowMs: Long,
        expiresAt: (V) -> Long,
    ) {
        map.remove(key)
        pruneIfNeeded(map, nowMs, expiresAt)
        map[key] = value
    }

    private fun <V> pruneIfNeeded(
        map: LinkedHashMap<String, V>,
        nowMs: Long,
        expiresAt: (V) -> Long,
    ) {
        if (map.size < MAX_CACHE_ENTRIES) return
        // Evict expired entries first
        val expiredIter = map.entries.iterator()
        while (expiredIter.hasNext()) {
            if (expiresAt(expiredIter.next().value) <= nowMs) {
                expiredIter.remove()
            }
        }
        if (map.size < MAX_CACHE_ENTRIES) return
        // Evict least-recently-used entries from the head of LinkedHashMap in O(1) per entry
        val dropCount = (map.size / 4).coerceAtLeast(1)
        val lruIter = map.entries.iterator()
        var dropped = 0
        while (dropped < dropCount && lruIter.hasNext()) {
            lruIter.next()
            lruIter.remove()
            dropped++
        }
    }
}
