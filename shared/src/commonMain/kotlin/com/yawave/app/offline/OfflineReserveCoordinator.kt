package com.yawave.app.offline

import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.network.ApiProtectionException
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.network.RequestClass
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A complete transfer awaiting account, quota and publication checks. */
data class OfflineReserveDownload(val meta: OfflineTrackMeta, val stagedFilePath: String)

interface OfflineReserveCatalog {
    fun loadIndex(): List<OfflineTrackMeta>
    fun isDownloaded(trackId: String): Boolean
    fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean
    fun removeAutomaticOwners(trackId: String): Boolean
    fun importDownload(download: OfflineReserveDownload): Result<Unit>
    fun discardStaged(path: String)
}

class PlatformOfflineReserveCatalog(private val uid: String) : OfflineReserveCatalog {
    override fun loadIndex(): List<OfflineTrackMeta> = OfflineMusicStore.loadIndex(uid)
    override fun isDownloaded(trackId: String): Boolean = OfflineMusicStore.isDownloaded(trackId, uid)
    override fun addOwner(trackId: String, owner: OfflineTrackOwner): Boolean = OfflineMusicStore.addOwner(trackId, owner, uid)
    override fun removeAutomaticOwners(trackId: String): Boolean = OfflineMusicStore.removeAutomaticOwners(trackId, uid)
    override fun importDownload(download: OfflineReserveDownload): Result<Unit> =
        OfflineMusicStore.importTrack(download.meta, download.stagedFilePath, moveSource = true).map { }
    override fun discardStaged(path: String) = deleteOfflineReserveStagedFile(path)
}

internal expect fun deleteOfflineReserveStagedFile(path: String)

data class OfflineReserveRunResult(
    val completed: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
    val likesQuotaReached: Boolean = false,
    val blockedUntilMs: Long? = null,
)

// All process entry points share the catalog and staging directory. Keep transfer, publication
// and eviction together, including when UI and an OS worker construct separate coordinators.
private val offlineReserveRunner = Mutex()

/** Durable automatic reserve scheduler shared by UI and platform background entry points. */
class OfflineReserveCoordinator(
    private val uid: String,
    private val store: OfflineWaveStore,
    private val downloader: suspend (Track, OfflineTrackOwner) -> OfflineReserveDownload,
    private val catalog: OfflineReserveCatalog = PlatformOfflineReserveCatalog(uid),
    private val nowMs: () -> Long = { currentEpochSeconds() * 1_000L },
    private val isAccountActive: () -> Boolean = { true },
    private val canRun: () -> Boolean = { true },
    private val protectionGuard: ApiProtectionGuard? = null,
) {
    @Volatile private var generation = 0L
    @Volatile private var activeTransfer: Deferred<OfflineReserveDownload>? = null

    init { require(uid.isNotBlank()) { "Automatic reserve requires a known account UID" } }

    suspend fun offerTracks(tracks: List<Track>, owner: OfflineTrackOwner): Int {
        require(owner != OfflineTrackOwner.Manual) { "Manual downloads use the foreground download queue" }
        if (!isAccountActive()) return 0
        var added = 0
        store.update(uid) { snapshot ->
            if (!snapshot.settings.enabled(owner) || !isAccountActive()) return@update snapshot
            val jobs = snapshot.downloadJobs.toMutableList()
            val local = catalog.loadIndex().filter { it.visibleTo(uid) && catalog.isDownloaded(it.id) }.associateBy { it.id }
            tracks.asSequence().filter { it.id.isNotBlank() && !it.isNonMusic() }.distinctBy { it.id }.forEach { track ->
                if (local[track.id]?.owners?.contains(owner) != true && jobs.none { it.trackId == track.id && it.owner == owner }) {
                    jobs += OfflineWaveDownloadJob(
                        trackId = track.id, owner = owner,
                        track = OfflineTrackMeta.fromTrack(track, "", "OFFLINE", 0L, nowMs()).copy(
                            accountUid = uid, owners = setOf(owner), isAutoDownloaded = true,
                        ),
                    )
                    added++
                }
            }
            snapshot.copy(downloadJobs = jobs)
        }
        return added
    }

    /** Cancels a current transfer; durable jobs remain available to a later invocation. */
    fun cancel() {
        generation++
        activeTransfer?.cancel()
    }

    /** Applies a smaller user quota even when no new recommendation needs downloading. */
    suspend fun trimToQuota(): Int = offlineReserveRunner.withLock {
        if (!isAccountActive()) return@withLock 0
        val currentGeneration = generation
        val victims = evictionCandidates(0L, store.load(uid).settings.quotaBytes)
        val removed = mutableSetOf<String>()
        for (victim in victims) {
            if (generation != currentGeneration || !isAccountActive()) break
            check(catalog.removeAutomaticOwners(victim.id) || !catalog.isDownloaded(victim.id)) {
                "Cannot resize automatic reserve"
            }
            removed += victim.id
        }
        if (removed.isNotEmpty()) store.update(uid) { it.copy(ownership = it.ownership - removed) }
        removed.size
    }

    suspend fun runPending(): OfflineReserveRunResult = offlineReserveRunner.withLock {
        val currentGeneration = generation
        var result = OfflineReserveRunResult()
        val attempted = mutableSetOf<Pair<String, OfflineTrackOwner>>()
        while (isAccountActive() && canRun() && generation == currentGeneration) {
            val now = nowMs()
            val snapshot = store.update(uid) { state ->
                state.copy(downloadJobs = state.downloadJobs.filter { state.settings.enabled(it.owner) && it.track != null })
            }
            if (snapshot.apiCooldownUntilMs > now) {
                result = result.copy(blockedUntilMs = snapshot.apiCooldownUntilMs)
                break
            }
            if (protectionGuard?.isBlocked(RequestClass.BackgroundAuto) == true) {
                val guardUntil = protectionGuard.state.value.blockedUntilEpochMs.takeIf { it > now }
                result = result.copy(blockedUntilMs = guardUntil)
                break
            }
            val job = snapshot.downloadJobs.firstOrNull {
                it.retryAfterMs <= now && (it.trackId to it.owner) !in attempted
            } ?: break
            attempted += job.trackId to job.owner
            var staged: OfflineReserveDownload? = null
            val removedIds = mutableSetOf<String>()
            try {
                val initialIndex = catalog.loadIndex()
                val indexed = initialIndex.firstOrNull { it.id == job.trackId }
                check(indexed == null || indexed.visibleTo(uid)) { "Track belongs to another account cache" }
                val existing = indexed?.takeIf { it.visibleTo(uid) }
                var victims: List<OfflineTrackMeta> = emptyList()
                if (existing != null && catalog.isDownloaded(job.trackId)) {
                    if (!valid(currentGeneration)) return@withLock result.copy(cancelled = true)
                    check(catalog.addOwner(job.trackId, job.owner)) { "Cannot retain downloaded track" }
                    victims = evictionCandidates(0L, store.load(uid).settings.quotaBytes, initialIndex)
                } else {
                    if (job.owner == OfflineTrackOwner.AutoLikes &&
                        (result.likesQuotaReached || automaticReserveSize(initialIndex) >= snapshot.settings.quotaBytes)) {
                        removeLikesJobs()
                        result = result.copy(likesQuotaReached = true)
                        continue
                    }
                    val completed = supervisorScope {
                        val transfer = async {
                            downloader(requireNotNull(job.track).reserveTrack(), job.owner).also { staged = it }
                        }
                        activeTransfer = transfer
                        try { transfer.await() } finally { activeTransfer = null }
                    }
                    if (!valid(currentGeneration)) return@withLock result.copy(cancelled = true)
                    val current = store.load(uid)
                    if (current.downloadJobs.none { it.matches(job) }) continue
                    val settings = current.settings
                    if (!settings.enabled(job.owner)) { removeJob(job); continue }
                    require(completed.meta.id == job.trackId) { "Download returned another track" }
                    require(completed.meta.accountUid.isBlank() || completed.meta.accountUid == uid) { "Download belongs to another account" }
                    val postDownloadIndex = catalog.loadIndex()
                    check(postDownloadIndex.none { it.id == job.trackId && !it.visibleTo(uid) }) {
                        "Track belongs to another account cache"
                    }
                    val download = completed.copy(meta = completed.meta.copy(
                        accountUid = uid, owners = setOf(job.owner), isAutoDownloaded = true,
                    ))
                    if (job.owner == OfflineTrackOwner.AutoLikes) {
                        require(download.meta.sizeBytes >= 0L) { "Invalid automatic download size" }
                        if (download.meta.sizeBytes > (settings.quotaBytes - automaticReserveSize(postDownloadIndex)).coerceAtLeast(0L)) {
                            removeLikesJobs()
                            result = result.copy(likesQuotaReached = true)
                            continue
                        }
                        victims = emptyList()
                    } else {
                        victims = evictionCandidates(download.meta.sizeBytes, settings.quotaBytes, postDownloadIndex)
                    }
                    if (!valid(currentGeneration)) return@withLock result.copy(cancelled = true)
                    catalog.importDownload(download).getOrThrow()
                }
                // Reconcile quota on retries too, after an earlier import succeeded but eviction failed.
                for (victim in victims) {
                    if (!valid(currentGeneration)) return@withLock result.copy(cancelled = true)
                    check(catalog.removeAutomaticOwners(victim.id) || !catalog.isDownloaded(victim.id)) {
                        "Cannot rotate automatic reserve"
                    }
                    removedIds += victim.id
                }
                if (!valid(currentGeneration)) return@withLock result.copy(cancelled = true)
                val owners = catalog.loadIndex().firstOrNull { it.id == job.trackId && it.visibleTo(uid) }?.owners
                    ?: setOf(job.owner)
                store.update(uid) { state ->
                    state.copy(
                        downloadJobs = state.downloadJobs.filterNot { it.matches(job) },
                        ownership = (state.ownership - removedIds) + (job.trackId to owners),
                    )
                }
                result = result.copy(completed = result.completed + 1)
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                return@withLock result.copy(cancelled = true)
            } catch (err: ApiProtectionException) {
                val failedAt = nowMs()
                val cooldownUntil = err.retryAtEpochMs ?: 0L
                val cooldownKind = protectionGuard?.state?.value?.activeEvent
                    ?.takeIf { it != ProtectionEventKind.None }
                    ?: inferProtectionEventKind(err)
                store.update(uid) { state ->
                    val persistedUntil = if (cooldownUntil > 0L) {
                        maxOf(state.apiCooldownUntilMs, cooldownUntil)
                    } else {
                        state.apiCooldownUntilMs
                    }
                    val persistedKind = if (
                        cooldownUntil > 0L &&
                        cooldownUntil >= state.apiCooldownUntilMs &&
                        cooldownKind != ProtectionEventKind.None
                    ) {
                        cooldownKind.name
                    } else {
                        state.apiCooldownKind
                    }
                    state.copy(
                        apiCooldownUntilMs = persistedUntil,
                        apiCooldownKind = persistedKind,
                        downloadJobs = state.downloadJobs.map { queued ->
                            if (!queued.matches(job)) queued else queued.copy(
                                attempts = queued.attempts + 1,
                                retryAfterMs = maxOf(failedAt + retryDelayMs(queued.attempts), cooldownUntil),
                            )
                        },
                    )
                }
                result = result.copy(
                    failed = result.failed + 1,
                    blockedUntilMs = cooldownUntil.takeIf { it > 0L },
                )
                break
            } catch (_: Exception) {
                store.update(uid) { state ->
                    state.copy(downloadJobs = state.downloadJobs.map { queued ->
                        if (!queued.matches(job)) queued else queued.copy(
                            attempts = queued.attempts + 1,
                            retryAfterMs = nowMs() + retryDelayMs(queued.attempts),
                        )
                    })
                }
                result = result.copy(failed = result.failed + 1)
            } finally {
                staged?.let { runCatching { catalog.discardStaged(it.stagedFilePath) } }
            }
        }
        result.copy(cancelled = generation != currentGeneration || !isAccountActive())
    }

    private fun valid(expectedGeneration: Long): Boolean =
        generation == expectedGeneration && isAccountActive() && canRun()

    private fun evictionCandidates(
        incomingBytes: Long,
        quota: Long,
        index: List<OfflineTrackMeta> = catalog.loadIndex(),
    ): List<OfflineTrackMeta> {
        require(incomingBytes >= 0 && incomingBytes <= quota) { "Track exceeds the automatic reserve quota" }
        val automatic = index.filter { it.accountUid == uid && it.isAutomaticOnly }
        var size = automatic.sumOf { it.sizeBytes.coerceAtLeast(0L) } + incomingBytes
        val victims = mutableListOf<OfflineTrackMeta>()
        for (candidate in automatic.sortedBy { it.savedAtMs }) {
            if (size <= quota) break
            victims += candidate
            size -= candidate.sizeBytes.coerceAtLeast(0L)
        }
        check(size <= quota) { "Automatic reserve has insufficient reclaimable space" }
        return victims
    }

    private fun automaticReserveSize(index: List<OfflineTrackMeta> = catalog.loadIndex()): Long = index
        .filter { it.accountUid == uid && it.isAutomaticOnly }
        .sumOf { it.sizeBytes.coerceAtLeast(0L) }

    private suspend fun removeLikesJobs() {
        store.update(uid) { state ->
            state.copy(downloadJobs = state.downloadJobs.filterNot { it.owner == OfflineTrackOwner.AutoLikes })
        }
    }

    private suspend fun removeJob(job: OfflineWaveDownloadJob) {
        store.update(uid) { state -> state.copy(downloadJobs = state.downloadJobs.filterNot { it.matches(job) }) }
    }

    private fun retryDelayMs(attempts: Int): Long = 30_000L * (1L shl attempts.coerceIn(0, 7))
}

private fun inferProtectionEventKind(err: ApiProtectionException): ProtectionEventKind = when (err) {
    is ApiProtectionException.RateLimited -> ProtectionEventKind.RateLimited
    is ApiProtectionException.CaptchaRequired -> ProtectionEventKind.CaptchaRequired
    is ApiProtectionException.AccessRestricted -> ProtectionEventKind.AccessRestricted
    is ApiProtectionException.WaveShadowbanned -> ProtectionEventKind.WaveShadowbanned
    is ApiProtectionException.CooldownActive -> err.kind
    is ApiProtectionException.Unauthorized,
    is ApiProtectionException.SubscriptionRequired,
    is ApiProtectionException.UnavailableForLegalReasons,
    is ApiProtectionException.AdSubstituted,
    -> ProtectionEventKind.None
}

private fun OfflineWaveSettings.enabled(owner: OfflineTrackOwner): Boolean = when (owner) {
    OfflineTrackOwner.AutoWave -> autoWaveEnabled
    OfflineTrackOwner.AutoLikes -> autoLikesEnabled
    OfflineTrackOwner.Manual -> false
}

private fun OfflineWaveDownloadJob.matches(other: OfflineWaveDownloadJob): Boolean =
    trackId == other.trackId && owner == other.owner

// Job restoration uses serialized metadata directly; resolving artwork must not initialize the audio catalog.
private fun OfflineTrackMeta.reserveTrack(): Track = Track(
    id = id, title = title, artists = artists, albumId = albumId, albumTitle = albumTitle,
    artistList = artistIds.mapIndexed { index, artistId ->
        Named(artistId, artistNames.getOrNull(index).orEmpty(), cover = artistCovers.getOrNull(index))
    },
    durationMs = durationMs, cover = cover, explicit = explicit, year = year,
)
