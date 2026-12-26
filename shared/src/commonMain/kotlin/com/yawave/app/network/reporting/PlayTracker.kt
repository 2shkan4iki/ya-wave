package com.yawave.app.network.reporting

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.model.Track
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import kotlin.math.abs
import kotlin.random.Random

/** Reason why a tracked play ended or flushed. */
enum class PlayChangeReason(val wireName: String) {
    FINISH("finish"),
    SKIP("skip"),
    BACK_SKIP("back_skip"),
    OTHER_TRACK("other_track"),
    IN_PROGRESS("in_progress"),
}

/** Playback context attached to reported play events. */
data class PlayContext(
    val context: String = "various",
    val contextItem: String? = null,
    val radioSessionId: String? = null,
    val from: String = "yawave",
    val isLivePlayableIndex: Boolean = false,
) {
    companion object {
        fun fromSourceTarget(
            sourceTarget: String,
            isWaveQueue: Boolean,
            waveSessionId: String = "",
            waveStation: String = "",
            isLivePlayableIndex: Boolean = false,
        ): PlayContext {
            if (isWaveQueue) {
                return PlayContext(
                    context = "radio",
                    contextItem = waveStation.trim().ifEmpty { "user:onyourwave" },
                    radioSessionId = waveSessionId.trim().ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
            }
            val target = sourceTarget.trim()
            return when {
                target.startsWith("album:") -> PlayContext(
                    context = "album",
                    contextItem = target.removePrefix("album:").trim().ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
                target.startsWith("artist-tracks:") -> PlayContext(
                    context = "artist",
                    contextItem = target.removePrefix("artist-tracks:").substringBefore(':').trim().ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
                target.startsWith("artist-familiar:") -> PlayContext(
                    context = "artist",
                    contextItem = target.removePrefix("artist-familiar:").substringBefore(':').trim().ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
                target.startsWith("artist:") -> PlayContext(
                    context = "artist",
                    contextItem = target.removePrefix("artist:").substringBefore(':').trim().ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
                target.startsWith("playlist:") -> PlayContext(
                    context = "playlist",
                    contextItem = target.removePrefix("playlist:").trim().ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
                else -> PlayContext(
                    context = "various",
                    contextItem = target.ifEmpty { null },
                    isLivePlayableIndex = isLivePlayableIndex,
                )
            }
        }
    }
}

/** Immutable snapshot of the currently tracked play session. */
data class TrackedPlaySnapshot(
    val playId: String,
    val trackId: String,
    val albumId: String?,
    val batchId: String?,
    val context: PlayContext,
    val startTimestampMs: Long,
    val startPositionMs: Long,
    val lastPositionMs: Long,
    val durationMs: Long,
    val playedMs: Double,
    val startedEmitted: Boolean,
    val isPaused: Boolean,
    val wasPaused: Boolean,
    val wasSeeked: Boolean,
    val isRepeated: Boolean,
    val rememberPosition: Boolean,
    val speed: Double,
    val lastProgressReportMs: Long,
)

/** Events emitted by [PlayTracker] for downstream delivery. */
sealed interface TrackedPlayEmission {
    data class PlayStarted(val payload: PlayEventPayload) : TrackedPlayEmission
    data class PlayEnded(val payload: PlayEventPayload) : TrackedPlayEmission
    data class StreamProgress(
        val trackId: String,
        val positionSec: Long,
        val trackLengthSec: Long,
        val finished: Boolean,
        val timestampIso: String,
    ) : TrackedPlayEmission
}

/**
 * Tracks active track playback to produce `/plays` start/end events and periodic
 * `/streams/progress/save-current` updates for tracks with `rememberPosition == true`.
 *
 * Mirrors `MarshalX/yandex-music-api` `_reports/play_tracker.py` & `tracked_play.py`.
 * Does not emit Rotor session feedback (handled separately by `WaveController`).
 */
class PlayTracker(
    private val clockMs: () -> Long = ::currentEpochMillis,
    private val idGenerator: () -> String = ::generatePlayId,
) {
    private class ActivePlay(
        val playId: String,
        val track: Track,
        val context: PlayContext,
        val fromCache: Boolean,
        val navigationId: String?,
        val playbackActionId: String?,
        val isRepeated: Boolean,
        var startTimestampMs: Long,
        var startPositionMs: Long,
        var lastPositionMs: Long,
        var lastWallMs: Long,
        var durationMs: Long,
        var playedMs: Double,
        var startedEmitted: Boolean,
        var isPaused: Boolean,
        var wasPaused: Boolean,
        var wasSeeked: Boolean,
        var speed: Double,
        var lastProgressReportWallMs: Long,
    )

    private val lock = SyncReLock()
    private var active: ActivePlay? = null

    fun snapshot(): TrackedPlaySnapshot? = lock.withLock {
        active?.let { a ->
            TrackedPlaySnapshot(
                playId = a.playId,
                trackId = a.track.id,
                albumId = a.track.albumId?.takeIf { it.isNotBlank() },
                batchId = a.track.batchId.ifBlank { null },
                context = a.context,
                startTimestampMs = a.startTimestampMs,
                startPositionMs = a.startPositionMs,
                lastPositionMs = a.lastPositionMs,
                durationMs = a.durationMs,
                playedMs = a.playedMs,
                startedEmitted = a.startedEmitted,
                isPaused = a.isPaused,
                wasPaused = a.wasPaused,
                wasSeeked = a.wasSeeked,
                isRepeated = a.isRepeated,
                rememberPosition = a.track.rememberPosition,
                speed = a.speed,
                lastProgressReportMs = a.lastProgressReportWallMs,
            )
        }
    }

    fun reset() {
        lock.withLock {
            active = null
        }
    }

    fun onTrackStarted(
        track: Track,
        positionMs: Long = 0L,
        paused: Boolean = false,
        speed: Double = 1.0,
        context: PlayContext = PlayContext(),
        isRepeated: Boolean = false,
        fromCache: Boolean = false,
        navigationId: String? = null,
        playbackActionId: String? = null,
    ): List<TrackedPlayEmission> = lock.withLock {
        val emissions = mutableListOf<TrackedPlayEmission>()
        active?.let { previous ->
            if (previous.startedEmitted) {
                emissions.addAll(onTrackEnded(PlayChangeReason.OTHER_TRACK, previous.lastPositionMs))
            } else {
                active = null
            }
        }

        val now = clockMs()
        val safePos = positionMs.coerceAtLeast(0L)
        val safeSpeed = normalizeSpeed(speed, 1.0)
        val newPlay = ActivePlay(
            playId = idGenerator(),
            track = track,
            context = context,
            fromCache = fromCache,
            navigationId = navigationId,
            playbackActionId = playbackActionId,
            isRepeated = isRepeated,
            startTimestampMs = now,
            startPositionMs = safePos,
            lastPositionMs = safePos,
            lastWallMs = now,
            durationMs = track.durationMs.coerceAtLeast(0L),
            playedMs = 0.0,
            startedEmitted = !paused,
            isPaused = paused,
            wasPaused = paused,
            wasSeeked = false,
            speed = safeSpeed,
            lastProgressReportWallMs = now,
        )
        active = newPlay

        if (!paused) {
            emissions.add(
                TrackedPlayEmission.PlayStarted(
                    buildPlayPayload(newPlay, changeReason = null, endPositionMs = safePos, nowMs = now),
                ),
            )
        }
        emissions
    }

    fun onProgress(
        positionMs: Long,
        durationMs: Long = -1L,
        paused: Boolean = false,
        speed: Double = 1.0,
    ): List<TrackedPlayEmission> = lock.withLock {
        val current = active ?: return@withLock emptyList()
        val now = clockMs()
        val pos = positionMs.coerceAtLeast(0L)
        if (durationMs > 0L) {
            current.durationMs = durationMs
        }
        val safeSpeed = normalizeSpeed(speed, current.speed)

        if (!current.startedEmitted) {
            current.lastPositionMs = pos
            current.lastWallMs = now
            current.speed = safeSpeed
            current.isPaused = paused
            if (paused) {
                current.wasPaused = true
                return@withLock emptyList()
            }
            current.startedEmitted = true
            current.startTimestampMs = now
            current.startPositionMs = pos
            current.lastProgressReportWallMs = now
            return@withLock listOf(
                TrackedPlayEmission.PlayStarted(
                    buildPlayPayload(current, changeReason = null, endPositionMs = pos, nowMs = now),
                ),
            )
        }

        val wallDeltaMs = (now - current.lastWallMs).coerceAtLeast(0L)
        val trackDeltaMs = pos - current.lastPositionMs

        if (paused) {
            current.wasPaused = true
            current.isPaused = true
        } else if (!current.isPaused) {
            val expectedDeltaMs = wallDeltaMs * safeSpeed
            val deviationMs = abs(expectedDeltaMs - trackDeltaMs.toDouble())
            when {
                trackDeltaMs < 0L -> {
                    current.wasSeeked = true
                }
                deviationMs > SEEK_TOLERANCE_MS -> {
                    // Track didn't move => buffering stall; jumped => seek.
                    if (trackDeltaMs != 0L) {
                        current.wasSeeked = true
                    }
                }
                trackDeltaMs > 0L -> {
                    current.playedMs += trackDeltaMs.toDouble() / safeSpeed
                }
            }
        } else {
            current.isPaused = false
        }

        current.lastPositionMs = pos
        current.lastWallMs = now
        current.speed = safeSpeed

        val emissions = mutableListOf<TrackedPlayEmission>()
        if (!paused &&
            current.track.rememberPosition &&
            current.durationMs >= MIN_PROGRESS_TRACK_DURATION_MS &&
            now - current.lastProgressReportWallMs >= STREAM_PROGRESS_INTERVAL_MS
        ) {
            current.lastProgressReportWallMs = now
            emissions.add(buildStreamProgress(current, pos, now))
        }
        emissions
    }

    fun onPausedChanged(paused: Boolean, positionMs: Long): List<TrackedPlayEmission> = lock.withLock {
        val current = active ?: return@withLock emptyList()
        val now = clockMs()
        val pos = positionMs.coerceAtLeast(0L)

        if (paused) {
            val wasAlreadyPaused = current.isPaused
            current.isPaused = true
            current.wasPaused = true
            current.lastPositionMs = pos
            current.lastWallMs = now
            if (!wasAlreadyPaused &&
                current.startedEmitted &&
                current.track.rememberPosition &&
                current.durationMs >= MIN_PROGRESS_TRACK_DURATION_MS
            ) {
                current.lastProgressReportWallMs = now
                return@withLock listOf(buildStreamProgress(current, pos, now))
            }
            return@withLock emptyList()
        }

        current.isPaused = false
        current.lastPositionMs = pos
        current.lastWallMs = now
        if (!current.startedEmitted) {
            current.startedEmitted = true
            current.startTimestampMs = now
            current.startPositionMs = pos
            current.lastProgressReportWallMs = now
            return@withLock listOf(
                TrackedPlayEmission.PlayStarted(
                    buildPlayPayload(current, changeReason = null, endPositionMs = pos, nowMs = now),
                ),
            )
        }
        emptyList()
    }

    fun onTrackEnded(reason: PlayChangeReason, positionMs: Long): List<TrackedPlayEmission> = lock.withLock {
        val current = active ?: return@withLock emptyList()
        active = null
        if (!current.startedEmitted) return@withLock emptyList()

        val now = clockMs()
        val pos = positionMs.coerceAtLeast(0L)
        val resolvedReason = if (
            reason == PlayChangeReason.IN_PROGRESS &&
            current.durationMs > 0L &&
            current.durationMs - pos <= FINISH_TOLERANCE_MS
        ) {
            PlayChangeReason.FINISH
        } else {
            reason
        }

        val emissions = mutableListOf<TrackedPlayEmission>(
            TrackedPlayEmission.PlayEnded(
                buildPlayPayload(current, changeReason = resolvedReason.wireName, endPositionMs = pos, nowMs = now),
            ),
        )
        if (current.track.rememberPosition && current.durationMs >= MIN_PROGRESS_TRACK_DURATION_MS) {
            emissions.add(buildStreamProgress(current, pos, now))
        }
        emissions
    }

    fun onInterrupted(positionMs: Long): List<TrackedPlayEmission> =
        onTrackEnded(PlayChangeReason.IN_PROGRESS, positionMs)

    private fun buildPlayPayload(
        play: ActivePlay,
        changeReason: String?,
        endPositionMs: Long,
        nowMs: Long,
    ): PlayEventPayload {
        val playlistId = if (play.context.context == "playlist" && play.context.contextItem?.contains(':') == true) {
            play.context.contextItem
        } else {
            null
        }
        return PlayEventPayload(
            from = play.context.from,
            playId = play.playId,
            trackId = play.track.id,
            albumId = play.track.albumId?.takeIf { it.isNotBlank() },
            playlistId = playlistId,
            timestampIso = ApiCrypto.isoNow(nowMs),
            startTimestampIso = ApiCrypto.isoNow(play.startTimestampMs),
            totalPlayedSeconds = if (changeReason == null) 0.0 else play.playedMs / 1_000.0,
            startPositionSeconds = play.startPositionMs / 1_000.0,
            endPositionSeconds = endPositionMs / 1_000.0,
            trackLengthSeconds = play.durationMs.coerceAtLeast(0L) / 1_000.0,
            changeReason = changeReason,
            context = play.context.context,
            contextItem = play.context.contextItem,
            radioSessionId = play.context.radioSessionId,
            batchId = play.track.batchId.ifBlank { null },
            navigationId = play.navigationId,
            playbackActionId = play.playbackActionId,
            fromCache = play.fromCache,
            seek = play.wasSeeked,
            pause = play.wasPaused,
            isRepeated = play.isRepeated,
            isLivePlayableIndex = play.context.isLivePlayableIndex,
        )
    }

    private fun buildStreamProgress(
        play: ActivePlay,
        positionMs: Long,
        nowMs: Long,
    ): TrackedPlayEmission.StreamProgress {
        val lengthSec = (play.durationMs / 1_000L).coerceAtLeast(1L)
        val rawPositionSec = (positionMs / 1_000L).coerceAtLeast(0L)
        val finished = rawPositionSec >= lengthSec
        return TrackedPlayEmission.StreamProgress(
            trackId = play.track.id,
            positionSec = rawPositionSec.coerceAtMost(lengthSec),
            trackLengthSec = lengthSec,
            finished = finished,
            timestampIso = ApiCrypto.isoNow(nowMs),
        )
    }

    private fun normalizeSpeed(speed: Double, fallback: Double): Double =
        if (speed.isFinite() && speed > 0.0) speed else fallback

    companion object {
        const val SEEK_TOLERANCE_MS: Long = 2_000L
        const val FINISH_TOLERANCE_MS: Long = 2_000L
        const val STREAM_PROGRESS_INTERVAL_MS: Long = 30_000L
        const val MIN_PROGRESS_TRACK_DURATION_MS: Long = 1_000L
    }
}

/** Generate a UUID-v4-formatted play identifier without JVM-only dependencies. */
internal fun generatePlayId(): String {
    val bytes = Random.nextBytes(16)
    bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
    val hex = buildString(32) {
        for (b in bytes) {
            val v = b.toInt() and 0xff
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0f])
        }
    }
    return buildString(36) {
        append(hex, 0, 8)
        append('-')
        append(hex, 8, 12)
        append('-')
        append(hex, 12, 16)
        append('-')
        append(hex, 16, 20)
        append('-')
        append(hex, 20, 32)
    }
}

private const val HEX_CHARS = "0123456789abcdef"
