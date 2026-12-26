package com.yawave.app.network.ynison

import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import com.yawave.app.ui.state.RepeatMode

data class LocalPlaybackSnapshot(
    val queue: List<Track>,
    val index: Int,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Double = 1.0,
    val shuffle: Boolean = false,
    val shuffleOrder: List<Int> = emptyList(),
    val repeatMode: RepeatMode = RepeatMode.Off,
    val sourceTarget: String = "",
    val isWaveQueue: Boolean = false,
    val activeWaveSessionId: String = "",
    val activeWaveStation: String = "",
    val nextRecommendedTrack: Track? = null,
    val isOfflineWave: Boolean = false,
)

data class WindowedPlayerState(
    val state: YnisonPlayerState,
    val windowToFullIndices: List<Int>,
    val fullQueueSize: Int,
)

data class AdoptedRemoteQueue(
    val trackRefs: List<YnisonTrackPlayable>,
    val currentIndex: Int,
    val liveIndex: Int,
    val repeatMode: RepeatMode,
    val shuffleEnabled: Boolean,
    val shuffleOrder: List<Int>,
    val isWaveQueue: Boolean,
    val waveSessionId: String,
    val waveSeeds: List<String>,
    val nextRecommended: YnisonTrackPlayable?,
    val sourceTarget: String,
    val fallbackMeta: YnisonFallbackMeta,
)

object YnisonQueueMapper {

    fun toYnisonRepeatMode(mode: RepeatMode): YnisonRepeatMode = when (mode) {
        RepeatMode.Off -> YnisonRepeatMode.REPEAT_MODE_NONE_BY_DEFAULT
        RepeatMode.One -> YnisonRepeatMode.REPEAT_MODE_ONE
        RepeatMode.All -> YnisonRepeatMode.REPEAT_MODE_ALL
    }

    fun fromYnisonRepeatMode(mode: YnisonRepeatMode): RepeatMode = when (mode) {
        YnisonRepeatMode.REPEAT_MODE_ONE -> RepeatMode.One
        YnisonRepeatMode.REPEAT_MODE_ALL -> RepeatMode.All
        YnisonRepeatMode.REPEAT_MODE_NONE_BY_DEFAULT -> RepeatMode.Off
    }

    fun toYnisonState(local: LocalPlaybackSnapshot): WindowedPlayerState {
        val repeatMode = toYnisonRepeatMode(local.repeatMode)
        if (local.queue.isEmpty()) {
            val status = YnisonV2Codec.limitStatus(
                YnisonPlayingStatus(
                    progressMs = 0L,
                    durationMs = 0L,
                    paused = true,
                    playbackSpeed = local.playbackSpeed,
                ),
                isInfiniteOrLocal = true,
            )
            return WindowedPlayerState(
                state = YnisonPlayerState(
                    playingStatus = status,
                    queue = YnisonQueue.EmptyQueue,
                    options = YnisonPlayerOptions(repeatMode = repeatMode, shuffleIndices = null),
                    fallbackMeta = YnisonFallbackMeta(),
                ),
                windowToFullIndices = emptyList(),
                fullQueueSize = 0,
            )
        }

        val safeIndex = local.index.coerceIn(0, local.queue.lastIndex)
        val currentTrack = local.queue[safeIndex]

        val sourceEntries = mutableListOf<YnisonTrackSourceEntry>()
        val sourceKeyMap = LinkedHashMap<YnisonTrackSource, Int>()

        fun keyForSource(source: YnisonTrackSource): Int =
            sourceKeyMap.getOrPut(source) {
                val key = sourceEntries.size
                sourceEntries.add(YnisonTrackSourceEntry(key = key, source = source))
                key
            }

        val primarySource = resolveTrackSource(local, currentTrack)
        val primaryKey = keyForSource(primarySource)

        val fullPlayables = local.queue.map { track ->
            YnisonTrackPlayable(
                track = YnisonTrackRef(id = track.id, albumId = track.albumId),
                batchId = track.batchId.ifBlank { null },
                trackSourceKey = primaryKey,
            )
        }

        val hasWaveEntity = local.isWaveQueue && local.activeWaveSessionId.isNotBlank()

        val fullShuffle = if (local.shuffle) {
            local.shuffleOrder.takeIf { it.isNotEmpty() } ?: local.queue.indices.toList()
        } else {
            null
        }

        val window = YnisonV2Codec.buildQueueWindow(
            fullPlayableList = fullPlayables,
            currentIndex = safeIndex,
            liveIndex = if (hasWaveEntity) safeIndex else null,
            shuffleIndices = fullShuffle,
            hasWaveEntity = hasWaveEntity,
        )

        val waveEntity = if (hasWaveEntity) {
            val seeds = extractWaveSeeds(local)
            val nextRecommended = local.nextRecommendedTrack
                ?.takeIf { next -> window.playableList.none { it.track.id == next.id } }
                ?.let { next ->
                    YnisonTrackPlayable(
                        track = YnisonTrackRef(id = next.id, albumId = next.albumId),
                        batchId = next.batchId.ifBlank { null },
                        trackSourceKey = primaryKey,
                    )
                }
            YnisonWaveEntity(
                sessionId = local.activeWaveSessionId,
                seeds = seeds,
                nextRecommendedPlayable = nextRecommended,
            )
        } else {
            null
        }

        val effectiveDuration = if (local.durationMs > 0L) {
            local.durationMs
        } else {
            currentTrack.durationMs.coerceAtLeast(0L)
        }
        val status = YnisonV2Codec.limitStatus(
            YnisonPlayingStatus(
                progressMs = local.positionMs,
                durationMs = effectiveDuration,
                paused = !local.isPlaying,
                playbackSpeed = local.playbackSpeed,
            ),
        )

        val queue = YnisonQueue.WaveQueue(
            currentPlayableIndex = window.currentPlayableIndex,
            livePlayableIndex = window.livePlayableIndex,
            playableList = window.playableList,
            waveEntity = waveEntity,
            trackSources = sourceEntries,
        )

        val state = YnisonPlayerState(
            playingStatus = status,
            queue = queue,
            options = YnisonPlayerOptions(
                repeatMode = repeatMode,
                shuffleIndices = window.shuffleIndices,
            ),
            fallbackMeta = YnisonFallbackMeta(
                title = currentTrack.title,
                coverUrl = currentTrack.cover,
            ),
        )

        return WindowedPlayerState(
            state = state,
            windowToFullIndices = window.windowToFullIndices,
            fullQueueSize = local.queue.size,
        )
    }

    fun fromYnisonState(state: YnisonPlayerState): AdoptedRemoteQueue? {
        val queue = state.queue as? YnisonQueue.WaveQueue ?: return null
        if (queue.playableList.isEmpty()) return null

        val size = queue.playableList.size
        val currentIndex = queue.currentPlayableIndex.coerceIn(0, size - 1)
        val waveEntity = queue.waveEntity
        val liveIndex = if (waveEntity != null) {
            queue.livePlayableIndex.coerceIn(currentIndex, size - 1)
        } else {
            size
        }

        val rawShuffle = state.options.shuffleIndices
        val validShuffle = rawShuffle != null && isValidPermutation(rawShuffle, size)
        val shuffleOrder = if (validShuffle) rawShuffle!! else emptyList()

        val waveSeedsFromEntity = waveEntity?.seeds
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val waveSource = queue.trackSources
            .firstOrNull { it.source is YnisonTrackSource.WaveSource }
            ?.source as? YnisonTrackSource.WaveSource
        val waveSeeds = when {
            waveSeedsFromEntity.isNotEmpty() -> waveSeedsFromEntity
            waveSource != null -> waveSource.seeds.map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }

        val isWaveQueue = waveEntity != null || waveSource != null
        val sourceTarget = deriveSourceTarget(queue, currentIndex, waveSeeds)

        return AdoptedRemoteQueue(
            trackRefs = queue.playableList,
            currentIndex = currentIndex,
            liveIndex = liveIndex,
            repeatMode = fromYnisonRepeatMode(state.options.repeatMode),
            shuffleEnabled = validShuffle,
            shuffleOrder = shuffleOrder,
            isWaveQueue = isWaveQueue,
            waveSessionId = waveEntity?.sessionId.orEmpty(),
            waveSeeds = waveSeeds,
            nextRecommended = waveEntity?.nextRecommendedPlayable,
            sourceTarget = sourceTarget,
            fallbackMeta = state.fallbackMeta,
        )
    }

    internal fun isValidPermutation(indices: List<Int>, size: Int): Boolean {
        if (indices.size != size) return false
        val seen = BooleanArray(size)
        for (idx in indices) {
            if (idx !in 0 until size || seen[idx]) return false
            seen[idx] = true
        }
        return true
    }

    private fun resolveTrackSource(local: LocalPlaybackSnapshot, currentTrack: Track): YnisonTrackSource {
        val target = local.sourceTarget.trim()
        if (local.isWaveQueue || target.startsWith("station:")) {
            return YnisonTrackSource.WaveSource(
                seeds = extractWaveSeeds(local),
                sourceType = if (local.isOfflineWave) {
                    YnisonSourceType.OFFLINE
                } else {
                    YnisonSourceType.ONLINE_BY_DEFAULT
                },
            )
        }

        return when {
            target.startsWith("album:") -> {
                val id = target.removePrefix("album:").trim()
                if (id.isNotEmpty()) {
                    YnisonTrackSource.PhonotekaSource(entity = YnisonPhonotekaEntity.Album(id = id))
                } else {
                    fallbackTrackSource(currentTrack)
                }
            }
            target.startsWith("playlist:") -> {
                val id = target.removePrefix("playlist:").trim()
                if (id.isNotEmpty()) {
                    YnisonTrackSource.PhonotekaSource(entity = YnisonPhonotekaEntity.Playlist(id = id))
                } else {
                    fallbackTrackSource(currentTrack)
                }
            }
            target.startsWith("artist:") -> {
                val id = target.removePrefix("artist:").trim()
                if (id.isNotEmpty()) {
                    YnisonTrackSource.PhonotekaSource(entity = YnisonPhonotekaEntity.Artist(id = id))
                } else {
                    fallbackTrackSource(currentTrack)
                }
            }
            target == "likes" -> {
                YnisonTrackSource.PhonotekaSource(
                    entity = YnisonPhonotekaEntity.Playlist(id = "likes"),
                    entityContext = YnisonEntityContext.USER_TRACKS,
                )
            }
            else -> fallbackTrackSource(currentTrack)
        }
    }

    private fun fallbackTrackSource(track: Track): YnisonTrackSource =
        YnisonTrackSource.PhonotekaSource(
            entity = YnisonPhonotekaEntity.SourceTrack(id = track.id, title = track.title),
        )

    private fun extractWaveSeeds(local: LocalPlaybackSnapshot): List<String> {
        val fromStation = local.activeWaveStation
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (fromStation.isNotEmpty()) return fromStation

        val target = local.sourceTarget.trim()
        if (target.startsWith("station:")) {
            val fromTarget = target.removePrefix("station:")
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (fromTarget.isNotEmpty()) return fromTarget
        }
        return listOf(WAVE)
    }

    private fun deriveSourceTarget(
        queue: YnisonQueue.WaveQueue,
        currentIndex: Int,
        waveSeeds: List<String>,
    ): String {
        if (waveSeeds.isNotEmpty()) {
            return "station:${waveSeeds.joinToString(",")}"
        }
        val currentKey = queue.playableList[currentIndex].trackSourceKey
        val source = queue.trackSources.firstOrNull { it.key == currentKey }?.source
            ?: queue.trackSources.firstOrNull()?.source
            ?: return ""

        return when (source) {
            is YnisonTrackSource.WaveSource -> {
                val seeds = source.seeds.map { it.trim() }.filter { it.isNotEmpty() }
                "station:${if (seeds.isNotEmpty()) seeds.joinToString(",") else WAVE}"
            }
            is YnisonTrackSource.PhonotekaSource -> when (val entity = source.entity) {
                is YnisonPhonotekaEntity.Album -> ApiTarget.album(entity.id)
                is YnisonPhonotekaEntity.Artist -> ApiTarget.artist(entity.id)
                is YnisonPhonotekaEntity.Playlist -> {
                    val raw = entity.id.trim()
                    when {
                        raw.isEmpty() -> ""
                        raw == "likes" -> "likes"
                        raw.startsWith("playlist:") -> raw
                        else -> "playlist:$raw"
                    }
                }
                is YnisonPhonotekaEntity.SourceTrack -> ""
            }
        }
    }
}
