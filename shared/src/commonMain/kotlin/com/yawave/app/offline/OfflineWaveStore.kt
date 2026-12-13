package com.yawave.app.offline

import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.OfflineTrackMeta
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val OFFLINE_RESERVE_UNLIMITED: Long = Long.MAX_VALUE

@Serializable
data class OfflineWaveSettings(
    val autoWaveEnabled: Boolean = false,
    val autoLikesEnabled: Boolean = false,
    val quotaBytes: Long = 1_000_000_000L,
) {
    init { require(quotaBytes > 0L) }
}

@Serializable
enum class OfflineWaveFeedbackType(val wireCode: Int) {
    Started(2), Finished(3), Skipped(4), Liked(5), Disliked(6), Unliked(7), Undisliked(8),
}

/** Local journal input; rotor session feedback is sent separately. */
@Serializable
data class OfflineWaveFeedback(
    val eventId: String,
    val timestampSeconds: Long,
    val trackId: String,
    val type: OfflineWaveFeedbackType,
    val playedSeconds: Float = 0f,
    val totalPlayedMs: Long? = null,
) {
    init {
        require(eventId.isNotBlank())
        require(trackId.isNotBlank())
        require(playedSeconds.isFinite() && playedSeconds >= 0f)
        require(totalPlayedMs == null || totalPlayedMs >= 0L)
    }
}

@Serializable
data class OfflineWaveShuffleState(
    val remainingIds: List<String> = emptyList(),
    val candidateIds: List<String> = emptyList(),
    val lastTrackId: String? = null,
)

@Serializable
data class OfflineWaveDownloadJob(
    val trackId: String,
    val owner: OfflineTrackOwner,
    val attempts: Int = 0,
    val retryAfterMs: Long = 0L,
    val track: OfflineTrackMeta? = null,
)

@Serializable
data class OfflineWaveSnapshot(
    val schemaVersion: Int = 1,
    val settings: OfflineWaveSettings = OfflineWaveSettings(),
    val shuffle: OfflineWaveShuffleState = OfflineWaveShuffleState(),
    val ownership: Map<String, Set<OfflineTrackOwner>> = emptyMap(),
    val feedback: List<OfflineWaveFeedback> = emptyList(),
    val downloadJobs: List<OfflineWaveDownloadJob> = emptyList(),
    val program: List<Int> = emptyList(),
    val programSavedAtMs: Long = 0L,
    val programHash: String? = null,
    val machineState: List<Int> = emptyList(),
    val machineStateProgramHash: String? = null,
    val appliedFeedbackEventId: String? = null,
    val serverData: List<Int> = emptyList(),
    val serverDataSessionId: String = "",
    val serverDataBatchId: String = "",
) {
    fun withFeedback(event: OfflineWaveFeedback): OfflineWaveSnapshot =
        if (feedback.any { it.eventId == event.eventId }) this
        else copy(feedback = (feedback + event).takeLast(256))
}

interface OfflineWaveStore {
    suspend fun load(uid: String): OfflineWaveSnapshot
    suspend fun save(uid: String, snapshot: OfflineWaveSnapshot)

    /** Serializes read/modify/publish so independent runtime writers retain each other's fields. */
    suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot
}

expect fun createOfflineWaveStore(): OfflineWaveStore

class InMemoryOfflineWaveStore : OfflineWaveStore {
    private val values = mutableMapOf<String, String>()
    private val delegate = JsonOfflineWaveStore(
        read = { values[it] },
        write = { key, value -> values[key] = value },
    )

    override suspend fun load(uid: String): OfflineWaveSnapshot = delegate.load(uid)
    override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = delegate.save(uid, snapshot)
    override suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot =
        delegate.update(uid, transform)
}

internal class JsonOfflineWaveStore(
    private val read: suspend (String) -> String?,
    private val write: suspend (String, String) -> Unit,
) : OfflineWaveStore {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private suspend fun readSnapshot(uid: String): OfflineWaveSnapshot {
        val raw = read(offlineWaveAccountKey(uid)) ?: return OfflineWaveSnapshot()
        return json.decodeFromString<OfflineWaveSnapshot>(raw).also {
            check(it.schemaVersion == 1) { "Unsupported offline wave snapshot version: ${it.schemaVersion}" }
        }
    }

    override suspend fun load(uid: String): OfflineWaveSnapshot = mutex.withLock { readSnapshot(uid) }

    override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = mutex.withLock {
        write(offlineWaveAccountKey(uid), json.encodeToString(snapshot))
    }

    override suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot =
        mutex.withLock {
            val previous = readSnapshot(uid)
            val updated = transform(previous)
            if (updated != previous) write(offlineWaveAccountKey(uid), json.encodeToString(updated))
            updated
        }
}

/** UTF-8 hex preserves account identity and cannot escape the selected storage directory. */
internal fun offlineWaveAccountKey(uid: String): String {
    require(uid.isNotBlank()) { "Offline wave requires a known account UID" }
    return uid.encodeToByteArray().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
