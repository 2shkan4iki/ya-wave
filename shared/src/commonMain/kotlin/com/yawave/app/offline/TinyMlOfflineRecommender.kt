package com.yawave.app.offline

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.model.Track
import com.yawave.app.offline.tinyml.TinyMlEnvironment
import com.yawave.app.offline.tinyml.TinyMlFeedback
import com.yawave.app.offline.tinyml.TinyMlFeedbackType
import com.yawave.app.offline.tinyml.TinyMlPlayedTrack
import com.yawave.app.offline.tinyml.TinyMlProgram
import com.yawave.app.offline.tinyml.TinyMlSeed
import com.yawave.app.offline.tinyml.TinyMlVm
import com.yawave.app.offline.tinyml.TinyMlWave
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One account's serialized TinyML session, with the download-only shuffle as its fallback. */
class TinyMlOfflineRecommender(
    private val store: OfflineWaveStore,
    private val uid: String,
    private val fallback: OfflineWaveRecommender = ShuffleOfflineRecommender(store, uid),
    private val nowMs: () -> Long = ::currentEpochMillis,
    private val seeds: () -> List<TinyMlSeed> = { listOf(TinyMlSeed("user", "onyourwave")) },
    private val onBatch: (sessionId: String?, batchId: String) -> Unit = { _, _ -> },
    private val executionDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : OfflineWaveRecommender {
    private val mutex = Mutex()
    private var runtime: Runtime? = null
    private var invocationContext: CoroutineContext? = null
    private var lastVerifiedProgram: List<Int>? = null
    private var lastVerifiedProgramHash: String? = null

    init { require(uid.isNotBlank()) { "Offline wave requires a known account UID" } }

    /** A replacement becomes visible only after its header, entry targets and initialization validate. */
    suspend fun installProgram(words: List<Int>) = mutex.withLock {
        val replacement = words.toList()
        withContext(executionDispatcher) {
            invocationContext = currentCoroutineContext()
            try {
                val program = validateProgram(replacement)
                newVm(program)
                val hash = programHash(replacement)
                lastVerifiedProgram = replacement
                lastVerifiedProgramHash = hash
                currentCoroutineContext().ensureActive()
                store.update(uid) { snapshot ->
                    if (snapshot.program == replacement && snapshot.programHash == hash) snapshot
                    else snapshot.copy(
                        program = replacement, programHash = hash, programSavedAtMs = nowMs(),
                        machineState = emptyList(), machineStateProgramHash = null, appliedFeedbackEventId = null,
                    )
                }
                runtime = null
            } finally {
                invocationContext = null
            }
        }
    }

    override suspend fun next(candidates: List<Track>, excludedIds: Set<String>): Track? = mutex.withLock {
        val snapshot = try {
            store.load(uid)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (snapshot == null || snapshot.program.isEmpty()) {
            runtime = null
            return@withLock fallback.next(candidates, excludedIds)
        }
        val result = withContext(executionDispatcher) {
            invocationContext = currentCoroutineContext()
            try {
                recommend(snapshot, candidates, excludedIds)
            } catch (cancelled: CancellationException) {
                runtime = null
                throw cancelled
            } catch (_: Exception) {
                runtime = null
                null
            } finally {
                invocationContext = null
            }
        }
        currentCoroutineContext().ensureActive()
        if (result != null) {
            onBatch(result.sessionId, result.batchId)
            result.track.copy(batchId = result.batchId)
        } else fallback.next(candidates, excludedIds)
    }

    private suspend fun recommend(
        snapshot: OfflineWaveSnapshot, candidates: List<Track>, excludedIds: Set<String>,
    ): Recommendation? {
        val byId = candidates.asSequence().filter { it.id !in excludedIds }
            .mapNotNull { track -> track.id.toIntOrNull()?.let { it to track } }
            .distinctBy { it.first }.toMap()
        if (byId.isEmpty()) return null
        val hash = verifiedProgramHash(snapshot.program)
        if (hash != snapshot.programHash) { runtime = null; return null }
        var active = runtime?.takeIf { it.matches(snapshot, hash) }
        val isStart = active == null
        var sessionId: String? = null
        val batchId: String
        val selected: Track
        if (active == null) {
            val program = validateProgram(snapshot.program)
            val restored = snapshot.machineState.takeIf { ram ->
                snapshot.machineStateProgramHash == hash && ram.size == program.ramSize &&
                    (0 until program.ioBufferAddress).all { ram[it] == snapshot.program[it] }
            }
            val vm = newVm(program, restored?.toIntArray())
            val started = TinyMlWave(vm).start(
                serverData = snapshot.serverData.takeIf { it.isNotEmpty() }?.toIntArray(),
                played = snapshot.feedback.asSequence()
                    .filter { it.type == OfflineWaveFeedbackType.Finished || it.type == OfflineWaveFeedbackType.Skipped }
                    .mapNotNull { event -> event.trackId.toIntOrNull()?.let { id ->
                        TinyMlPlayedTrack(id, byId[id]?.artistList?.firstOrNull()?.id?.toIntOrNull())
                    } }.toList().takeLast(256),
                seeds = seeds(), downloads = byId.keys.toIntArray(),
            )
            selected = byId[started.tracks[0]] ?: return reject()
            if (started.tracks[1] !in byId) return reject()
            active = Runtime(hash, vm, started.tracks[0], started.tracks[1],
                queuedBatchId = started.batchId,
                downloadIds = byId.keys,
                serverData = snapshot.serverData,
                serverDataSessionId = snapshot.serverDataSessionId,
                serverDataBatchId = snapshot.serverDataBatchId,
                appliedFeedbackEventId = if (restored != null) snapshot.appliedFeedbackEventId else null)
            sessionId = started.sessionId
            batchId = started.batchId
        } else {
            if (active.downloadIds != byId.keys) {
                TinyMlWave(active.vm).updateDownloads(byId.keys.toIntArray())
                active.downloadIds = byId.keys
            }
            selected = byId[active.queuedId] ?: return reject()
            val pending = pendingFeedback(snapshot.feedback, active.appliedFeedbackEventId)
            val result = TinyMlWave(active.vm).next(active.lastId, active.queuedId, pending.map { it.toTinyMl() })
            if (result.track !in byId) return reject()
            batchId = active.queuedBatchId
            active.lastId = active.queuedId
            active.queuedId = result.track
            active.queuedBatchId = result.batchId
            active.appliedFeedbackEventId = pending.lastOrNull()?.eventId ?: active.appliedFeedbackEventId
        }
        currentCoroutineContext().ensureActive()
        val ram = active.vm.snapshotRam().toList()
        var committed = false
        store.update(uid) { current ->
            if (current.programHash != hash || current.program != snapshot.program ||
                current.machineState != snapshot.machineState ||
                current.machineStateProgramHash != snapshot.machineStateProgramHash ||
                current.appliedFeedbackEventId != snapshot.appliedFeedbackEventId ||
                current.serverData != snapshot.serverData ||
                current.serverDataSessionId != snapshot.serverDataSessionId ||
                current.serverDataBatchId != snapshot.serverDataBatchId) current
            else {
                committed = true
                current.copy(machineState = ram, machineStateProgramHash = hash,
                    appliedFeedbackEventId = active.appliedFeedbackEventId)
            }
        }
        if (!committed) return reject()
        active.savedRam = ram
        runtime = active
        return Recommendation(selected, if (isStart) sessionId else null, batchId)
    }

    private fun reject(): Recommendation? { runtime = null; return null }

    private fun newVm(program: TinyMlProgram, ram: IntArray? = null) = TinyMlVm(
        program, ram, TinyMlEnvironment(checkCancelled = { invocationContext?.ensureActive() }),
        initialRandomState = nowMs(),
    )

    private fun validateProgram(words: List<Int>): TinyMlProgram {
        require(words.size <= MAX_PROGRAM_WORDS) { "TinyML program exceeds memory budget" }
        val parsed = TinyMlProgram.parse(words.toIntArray())
        require(parsed.ramSize <= MAX_RAM_WORDS) { "TinyML RAM exceeds memory budget" }
        require(parsed.entryCount >= 4) { "TinyML wave requires four entry points" }
        require((0..3).all { parsed.entryPoints[it] in parsed.codeStart until parsed.codeFinish }) {
            "TinyML wave entry is outside code"
        }
        return parsed
    }

    private fun verifiedProgramHash(words: List<Int>): String {
        if (words === lastVerifiedProgram) {
            lastVerifiedProgramHash?.let { return it }
        }
        return programHash(words).also { hash ->
            lastVerifiedProgram = words
            lastVerifiedProgramHash = hash
        }
    }

    private fun programHash(words: List<Int>): String {
        require(words.size <= MAX_PROGRAM_WORDS) { "TinyML program exceeds memory budget" }
        val bytes = ByteArray(words.size * 4)
        words.forEachIndexed { index, word ->
            repeat(4) { shift -> bytes[index * 4 + shift] = (word ushr (shift * 8)).toByte() }
        }
        return ApiCrypto.sha256(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun pendingFeedback(events: List<OfflineWaveFeedback>, appliedId: String?): List<OfflineWaveFeedback> {
        val index = if (appliedId != null) events.indexOfLast { it.eventId == appliedId } else -1
        return events.drop(index + 1).takeLast(256)
    }

    private fun OfflineWaveFeedback.toTinyMl(): TinyMlFeedback {
        val id = requireNotNull(trackId.toIntOrNull()) { "TinyML feedback ID exceeds Int32" }
        val millis = when (type) {
            OfflineWaveFeedbackType.Finished, OfflineWaveFeedbackType.Skipped, OfflineWaveFeedbackType.Disliked ->
                totalPlayedMs ?: (playedSeconds.toDouble() * 1000).let {
                    require(it < Long.MAX_VALUE.toDouble()) { "TinyML feedback duration exceeds Int64" }
                    it.toLong()
                }
            else -> 0L
        }
        return TinyMlFeedback(timestampSeconds, id, TinyMlFeedbackType.entries.first { it.code == type.wireCode }, millis)
    }

    private class Runtime(
        val hash: String, val vm: TinyMlVm, var lastId: Int, var queuedId: Int,
        var queuedBatchId: String,
        var downloadIds: Set<Int>,
        val serverData: List<Int>, val serverDataSessionId: String, val serverDataBatchId: String,
        var savedRam: List<Int> = emptyList(), var appliedFeedbackEventId: String? = null,
    ) {
        fun matches(snapshot: OfflineWaveSnapshot, programHash: String) = hash == programHash &&
            snapshot.machineStateProgramHash == hash && snapshot.machineState == savedRam &&
            snapshot.appliedFeedbackEventId == appliedFeedbackEventId &&
            snapshot.serverData == serverData && snapshot.serverDataSessionId == serverDataSessionId &&
            snapshot.serverDataBatchId == serverDataBatchId
    }

    private data class Recommendation(val track: Track, val sessionId: String?, val batchId: String)

    private companion object {
        const val MAX_PROGRAM_WORDS = 1_048_576
        const val MAX_RAM_WORDS = 1_048_576
    }
}
