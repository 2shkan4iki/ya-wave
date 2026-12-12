package com.yawave.app.offline

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.model.Batch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Captures online wave state and refreshes one account's validated offline program. */
class OfflineWaveProgramSync(
    private val store: OfflineWaveStore,
    private val uid: String,
    private val fetchProgram: suspend (List<String>, List<String>, List<String>) -> Result<List<Int>>,
    private val downloads: () -> List<OfflineTrackMeta>,
    private val canFetch: () -> Boolean = { true },
    private val nowMs: () -> Long = ::currentEpochMillis,
    private val executionDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutex = Mutex()
    private var lastFailureAtMs: Long? = null

    init { require(uid.isNotBlank()) { "Offline wave requires a known account UID" } }

    suspend fun acceptBatch(batch: Batch, isCurrent: () -> Boolean = { true }) = mutex.withLock {
        fun allowed() = canFetch() && isCurrent()
        if (!allowed()) return@withLock
        val context = currentCoroutineContext()
        val guardedStore = object : OfflineWaveStore {
            override suspend fun load(uid: String) = store.load(uid)

            override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) {
                update(uid) { snapshot }
            }

            override suspend fun update(
                uid: String,
                transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot,
            ): OfflineWaveSnapshot {
                val writeContext = currentCoroutineContext()
                return store.update(uid) { snapshot ->
                    writeContext.ensureActive()
                    if (allowed()) transform(snapshot) else snapshot
                }
            }
        }
        guardedStore.update(uid) { snapshot ->
            val data = batch.offlineRecommenderData
            when {
                data != null -> snapshot.copy(
                    serverData = data.toList(),
                    serverDataSessionId = batch.session,
                    serverDataBatchId = batch.batchId,
                )
                snapshot.serverDataSessionId != batch.session -> snapshot.copy(
                    serverData = emptyList(), serverDataSessionId = "", serverDataBatchId = "",
                )
                else -> snapshot
            }
        }
        if (!allowed()) return@withLock
        val snapshot = store.load(uid)
        context.ensureActive()
        if (!allowed()) return@withLock
        val now = nowMs()
        val hasProgram = snapshot.program.isNotEmpty() && !snapshot.programHash.isNullOrBlank()
        if (hasProgram && now - snapshot.programSavedAtMs < REFRESH_INTERVAL_MS) return@withLock
        if (lastFailureAtMs?.let { now - it < FAILURE_COOLDOWN_MS } == true) return@withLock
        val entries = downloads().filter { it.visibleTo(uid) }
        fun ids(owner: OfflineTrackOwner) = entries.asSequence()
            .filter { owner in it.owners }.map { it.id }.distinct().take(MAX_TRACK_IDS).toList()
        try {
            val installed = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                if (!allowed()) return@withTimeoutOrNull false
                val words = fetchProgram(
                    ids(OfflineTrackOwner.AutoLikes), ids(OfflineTrackOwner.AutoWave), ids(OfflineTrackOwner.Manual),
                ).getOrThrow()
                currentCoroutineContext().ensureActive()
                if (!allowed()) return@withTimeoutOrNull false
                TinyMlOfflineRecommender(guardedStore, uid, nowMs = nowMs, executionDispatcher = executionDispatcher).installProgram(words)
                currentCoroutineContext().ensureActive()
                if (!allowed()) return@withTimeoutOrNull false
                guardedStore.update(uid) { current ->
                    if (current.program == words && !current.programHash.isNullOrBlank())
                        current.copy(programSavedAtMs = nowMs())
                    else current
                }
                allowed()
            } ?: false
            if (installed) lastFailureAtMs = null
            else if (allowed()) lastFailureAtMs = nowMs()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (allowed()) lastFailureAtMs = nowMs()
        }
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 86_400_000L
        const val FAILURE_COOLDOWN_MS = 300_000L
        const val FETCH_TIMEOUT_MS = 10_000L
        const val MAX_TRACK_IDS = 10_000
    }
}
