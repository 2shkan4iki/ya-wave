package com.yawave.app.offline

import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.OfflineTrackOwner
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
    val apiCooldownUntilMs: Long = 0L,
    val apiCooldownKind: String = "",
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
    private val readBinary: (suspend (String) -> ByteArray?)? = null,
    private val writeBinary: (suspend (String, ByteArray) -> Unit)? = null,
    private val deleteBinary: (suspend (String) -> Unit)? = null,
) : OfflineWaveStore {
    private class PersistedBinaries(
        var program: List<Int>? = null,
        var machineState: List<Int>? = null,
        var serverData: List<Int>? = null,
    )

    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val cache = mutableMapOf<String, OfflineWaveSnapshot>()
    private val persistedBinaries = mutableMapOf<String, PersistedBinaries>()

    private suspend fun readSnapshotLocked(key: String): OfflineWaveSnapshot {
        cache[key]?.let { return it }
        val raw = read(key) ?: return OfflineWaveSnapshot().also { cache[key] = it }
        val base = json.decodeFromString<OfflineWaveSnapshot>(raw).also {
            check(it.schemaVersion == 1) { "Unsupported offline wave snapshot version: ${it.schemaVersion}" }
        }
        val readBin = readBinary
        val hydrated = if (readBin != null) {
            val programBytes = readBin("$key.program.bin")
            val ramBytes = readBin("$key.ram.bin")
            val serverBytes = readBin("$key.server.bin")
            val program = if (programBytes != null) decodeIntListLe(programBytes) else base.program
            val machineState = if (ramBytes != null) decodeIntListLe(ramBytes) else base.machineState
            val serverData = if (serverBytes != null) decodeIntListLe(serverBytes) else base.serverData
            persistedBinaries[key] = PersistedBinaries(
                program = if (programBytes != null) program else if (program.isEmpty()) emptyList() else null,
                machineState = if (ramBytes != null) machineState else if (machineState.isEmpty()) emptyList() else null,
                serverData = if (serverBytes != null) serverData else if (serverData.isEmpty()) emptyList() else null,
            )
            if (programBytes != null || ramBytes != null || serverBytes != null) {
                base.copy(program = program, machineState = machineState, serverData = serverData)
            } else {
                base
            }
        } else {
            base
        }
        cache[key] = hydrated
        return hydrated
    }

    private suspend fun writeSidecarIfChanged(
        fileName: String,
        current: List<Int>,
        last: List<Int>?,
        writeBin: suspend (String, ByteArray) -> Unit,
    ) {
        if (last === current || last == current) return
        if (current.isEmpty()) {
            val deleteBin = deleteBinary
            if (deleteBin != null) deleteBin(fileName) else writeBin(fileName, ByteArray(0))
        } else {
            writeBin(fileName, encodeIntListLe(current))
        }
    }

    private suspend fun writeSnapshotLocked(key: String, snapshot: OfflineWaveSnapshot) {
        val writeBin = writeBinary
        if (writeBin != null) {
            val bin = persistedBinaries.getOrPut(key) { PersistedBinaries() }
            writeSidecarIfChanged("$key.program.bin", snapshot.program, bin.program, writeBin)
            writeSidecarIfChanged("$key.ram.bin", snapshot.machineState, bin.machineState, writeBin)
            writeSidecarIfChanged("$key.server.bin", snapshot.serverData, bin.serverData, writeBin)
            val jsonPayload = if (
                snapshot.program.isEmpty() && snapshot.machineState.isEmpty() && snapshot.serverData.isEmpty()
            ) {
                snapshot
            } else {
                snapshot.copy(program = emptyList(), machineState = emptyList(), serverData = emptyList())
            }
            write(key, json.encodeToString(jsonPayload))
            bin.program = snapshot.program
            bin.machineState = snapshot.machineState
            bin.serverData = snapshot.serverData
        } else {
            write(key, json.encodeToString(snapshot))
        }
        cache[key] = snapshot
    }

    override suspend fun load(uid: String): OfflineWaveSnapshot = mutex.withLock {
        readSnapshotLocked(offlineWaveAccountKey(uid))
    }

    override suspend fun save(uid: String, snapshot: OfflineWaveSnapshot) = mutex.withLock {
        writeSnapshotLocked(offlineWaveAccountKey(uid), snapshot)
    }

    override suspend fun update(uid: String, transform: (OfflineWaveSnapshot) -> OfflineWaveSnapshot): OfflineWaveSnapshot =
        mutex.withLock {
            val key = offlineWaveAccountKey(uid)
            val previous = readSnapshotLocked(key)
            val updated = transform(previous)
            if (updated != previous) writeSnapshotLocked(key, updated)
            updated
        }
}

private fun encodeIntListLe(values: List<Int>): ByteArray {
    val bytes = ByteArray(values.size * 4)
    var offset = 0
    for (i in values.indices) {
        val v = values[i]
        bytes[offset] = (v and 0xff).toByte()
        bytes[offset + 1] = ((v ushr 8) and 0xff).toByte()
        bytes[offset + 2] = ((v ushr 16) and 0xff).toByte()
        bytes[offset + 3] = ((v ushr 24) and 0xff).toByte()
        offset += 4
    }
    return bytes
}

private fun decodeIntListLe(bytes: ByteArray): List<Int> {
    if (bytes.isEmpty() || bytes.size % 4 != 0) return emptyList()
    val count = bytes.size / 4
    val list = ArrayList<Int>(count)
    var offset = 0
    for (i in 0 until count) {
        val v = (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
        list.add(v)
        offset += 4
    }
    return list
}

/** UTF-8 hex preserves account identity and cannot escape the selected storage directory. */
internal fun offlineWaveAccountKey(uid: String): String {
    require(uid.isNotBlank()) { "Offline wave requires a known account UID" }
    return uid.encodeToByteArray().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
