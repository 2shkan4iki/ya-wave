package com.yawave.app.network.ynison

import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlin.math.abs

enum class SyncVerdict {
    IGNORE,
    ADOPT,
    CONFLICT,
    LOST,
}

data class QueueWindowMapping(
    val revision: String,
    val windowToFullIndices: List<Int>,
    val fullQueueSize: Int,
)

class YnisonVersionTracker {

    private data class SentStatusEntry(
        val progressMs: Long,
        val durationMs: Long,
        val paused: Boolean,
        val speed: Double,
        val sentAtMs: Long,
    )

    private val lock = SyncReLock()

    private val ownRevisions = ArrayDeque<String>(RECENT_REVISIONS_CAPACITY)
    private val foreignRevisions = ArrayDeque<String>(RECENT_REVISIONS_CAPACITY)
    private val sentStatuses = ArrayDeque<SentStatusEntry>(SENT_STATUSES_CAPACITY)
    private val windowMappings = ArrayDeque<QueueWindowMapping>(WINDOW_MAPPINGS_CAPACITY)

    private var latestRevision: String = ""
    private var latestTimestampMs: Long = 0L

    private var pendingQueueEditUntilMs: Long = 0L
    private var pendingStatusEditUntilMs: Long = 0L
    private var pendingVolumeEditUntilMs: Long = 0L

    private var lastSentVolume: Double? = null
    private var lastSentVolumeAtMs: Long = 0L

    fun recordOwnRevision(revision: String, timestampMs: Long) {
        if (revision.isBlank()) return
        lock.withLock {
            appendBounded(ownRevisions, revision, RECENT_REVISIONS_CAPACITY)
            if (timestampMs >= latestTimestampMs) {
                latestTimestampMs = timestampMs
                latestRevision = revision
            }
        }
    }

    fun recordForeignRevision(revision: String, timestampMs: Long) {
        if (revision.isBlank()) return
        lock.withLock {
            appendBounded(foreignRevisions, revision, RECENT_REVISIONS_CAPACITY)
            if (timestampMs >= latestTimestampMs) {
                latestTimestampMs = timestampMs
                latestRevision = revision
            }
        }
    }

    fun markPendingQueueEdit(nowMs: Long) {
        lock.withLock {
            pendingQueueEditUntilMs = maxOf(pendingQueueEditUntilMs, nowMs + QUEUE_EDIT_TTL_MS)
        }
    }

    fun markPendingStatusEdit(nowMs: Long) {
        lock.withLock {
            pendingStatusEditUntilMs = maxOf(pendingStatusEditUntilMs, nowMs + STATUS_EDIT_TTL_MS)
        }
    }

    fun markPendingVolumeEdit(nowMs: Long) {
        lock.withLock {
            pendingVolumeEditUntilMs = maxOf(pendingVolumeEditUntilMs, nowMs + VOLUME_EDIT_TTL_MS)
        }
    }

    fun clearPendingEdits() {
        lock.withLock {
            pendingQueueEditUntilMs = 0L
            pendingStatusEditUntilMs = 0L
            pendingVolumeEditUntilMs = 0L
        }
    }

    fun hasPendingQueueEdit(nowMs: Long): Boolean = lock.withLock {
        nowMs < pendingQueueEditUntilMs
    }

    fun hasPendingStatusEdit(nowMs: Long): Boolean = lock.withLock {
        nowMs < pendingStatusEditUntilMs
    }

    fun hasPendingVolumeEdit(nowMs: Long): Boolean = lock.withLock {
        nowMs < pendingVolumeEditUntilMs
    }

    fun recordSentStatus(status: YnisonPlayingStatus, nowMs: Long) {
        lock.withLock {
            pruneSentStatusesLocked(nowMs)
            if (sentStatuses.size >= SENT_STATUSES_CAPACITY) {
                sentStatuses.removeFirst()
            }
            sentStatuses.addLast(
                SentStatusEntry(
                    progressMs = status.progressMs,
                    durationMs = status.durationMs,
                    paused = status.paused,
                    speed = YnisonV2Codec.sanitizeSpeed(status.playbackSpeed),
                    sentAtMs = nowMs,
                ),
            )
        }
    }

    fun isStatusEcho(status: YnisonPlayingStatus, nowMs: Long): Boolean = lock.withLock {
        pruneSentStatusesLocked(nowMs)
        val speed = YnisonV2Codec.sanitizeSpeed(status.playbackSpeed)
        sentStatuses.any { entry ->
            entry.durationMs == status.durationMs &&
                entry.paused == status.paused &&
                abs(entry.speed - speed) <= SPEED_TOLERANCE &&
                abs(entry.progressMs - status.progressMs) <= STATUS_TOLERANCE_MS
        }
    }

    fun recordSentVolume(volume: Double, nowMs: Long) {
        lock.withLock {
            lastSentVolume = volume.coerceIn(0.0, 1.0)
            lastSentVolumeAtMs = nowMs
        }
    }

    fun isVolumeEcho(volume: Double, nowMs: Long): Boolean = lock.withLock {
        val last = lastSentVolume ?: return@withLock false
        val ageMs = nowMs - lastSentVolumeAtMs
        ageMs in 0L..VOLUME_EDIT_TTL_MS && abs(last - volume) <= VOLUME_TOLERANCE
    }

    fun recordWindowMapping(mapping: QueueWindowMapping) {
        if (mapping.revision.isBlank()) return
        lock.withLock {
            val existingIndex = windowMappings.indexOfFirst { it.revision == mapping.revision }
            if (existingIndex >= 0) {
                windowMappings.removeAt(existingIndex)
            } else if (windowMappings.size >= WINDOW_MAPPINGS_CAPACITY) {
                windowMappings.removeFirst()
            }
            windowMappings.addLast(mapping)
        }
    }

    fun windowForRevision(revision: String): QueueWindowMapping? {
        if (revision.isBlank()) return null
        return lock.withLock {
            windowMappings.lastOrNull { it.revision == revision }
        }
    }

    fun latestWindowMapping(): QueueWindowMapping? = lock.withLock {
        windowMappings.lastOrNull()
    }

    fun judgeIncomingState(version: YnisonStateVersion?, nowMs: Long): SyncVerdict {
        if (version == null || version.revision.isBlank()) {
            return SyncVerdict.ADOPT
        }
        return lock.withLock {
            val rev = version.revision
            if (rev in ownRevisions || rev in foreignRevisions) {
                return@withLock SyncVerdict.IGNORE
            }

            val pendingQueue = nowMs < pendingQueueEditUntilMs
            val incomingTs = version.actionTimestampMs

            if (pendingQueue) {
                return@withLock if (incomingTs > 0L && latestTimestampMs > 0L && incomingTs > latestTimestampMs) {
                    appendBounded(foreignRevisions, rev, RECENT_REVISIONS_CAPACITY)
                    latestTimestampMs = incomingTs
                    latestRevision = rev
                    pendingQueueEditUntilMs = 0L
                    SyncVerdict.LOST
                } else {
                    SyncVerdict.CONFLICT
                }
            }

            if (incomingTs > 0L && latestTimestampMs > 0L && incomingTs < latestTimestampMs) {
                return@withLock SyncVerdict.IGNORE
            }

            appendBounded(foreignRevisions, rev, RECENT_REVISIONS_CAPACITY)
            if (incomingTs >= latestTimestampMs) {
                latestTimestampMs = incomingTs
                latestRevision = rev
            }
            SyncVerdict.ADOPT
        }
    }

    fun reset() {
        lock.withLock {
            ownRevisions.clear()
            foreignRevisions.clear()
            sentStatuses.clear()
            windowMappings.clear()
            latestRevision = ""
            latestTimestampMs = 0L
            pendingQueueEditUntilMs = 0L
            pendingStatusEditUntilMs = 0L
            pendingVolumeEditUntilMs = 0L
            lastSentVolume = null
            lastSentVolumeAtMs = 0L
        }
    }

    private fun pruneSentStatusesLocked(nowMs: Long) {
        while (sentStatuses.isNotEmpty() && nowMs - sentStatuses.first().sentAtMs > SENT_STATUS_TTL_MS) {
            sentStatuses.removeFirst()
        }
    }

    private fun appendBounded(deque: ArrayDeque<String>, value: String, capacity: Int) {
        if (value in deque) return
        if (deque.size >= capacity) {
            deque.removeFirst()
        }
        deque.addLast(value)
    }

    companion object {
        const val RECENT_REVISIONS_CAPACITY = 64
        const val SENT_STATUSES_CAPACITY = 512
        const val WINDOW_MAPPINGS_CAPACITY = 16
        const val QUEUE_EDIT_TTL_MS = 30_000L
        const val STATUS_EDIT_TTL_MS = 5_000L
        const val VOLUME_EDIT_TTL_MS = 5_000L
        const val SENT_STATUS_TTL_MS = 10_000L
        const val STATUS_TOLERANCE_MS = 1L
        const val VOLUME_TOLERANCE = 1e-4
        const val SPEED_TOLERANCE = 1e-4
    }
}
