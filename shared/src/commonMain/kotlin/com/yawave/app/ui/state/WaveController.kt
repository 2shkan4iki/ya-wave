package com.yawave.app.ui.state

import com.yawave.app.audio.AudioEq
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.audio.AudioLoudness
import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.LandingParser
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.YnisonApi
import com.yawave.app.network.YnisonPlaying
import com.yawave.app.network.Fmt
import com.yawave.app.network.album
import com.yawave.app.network.artistBrief
import com.yawave.app.network.artistFull
import com.yawave.app.network.artistTracks
import com.yawave.app.network.chartTracks
import com.yawave.app.network.collection
import com.yawave.app.network.collectionTabs
import com.yawave.app.network.createPlaylist
import com.yawave.app.network.deletePlaylist
import com.yawave.app.network.dislike
import com.yawave.app.network.dislikeArtist
import com.yawave.app.network.dislikedArtists
import com.yawave.app.network.dislikedIds
import com.yawave.app.network.history
import com.yawave.app.network.landingBlock
import com.yawave.app.network.landingBlockEntities
import com.yawave.app.network.landingSkeleton
import com.yawave.app.network.like
import com.yawave.app.network.likeEntity
import com.yawave.app.network.likedAlbumIds
import com.yawave.app.network.likedPlaylistKeys
import com.yawave.app.network.addToPlaylist
import com.yawave.app.network.createVibeRoom
import com.yawave.app.network.exitVibeRoom
import com.yawave.app.network.likedArtists
import com.yawave.app.network.likedIds
import com.yawave.app.network.likedTracks
import com.yawave.app.network.likesCover
import com.yawave.app.network.lyricsFor
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.VibeRoom
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WaveSession
import com.yawave.app.network.pin
import com.yawave.app.network.pins
import com.yawave.app.network.playlist
import com.yawave.app.network.playlists
import com.yawave.app.network.search
import com.yawave.app.network.searchHistory
import com.yawave.app.network.searchLanding
import com.yawave.app.network.searchSuggest
import com.yawave.app.network.sendSearchFeedback
import com.yawave.app.network.waveSettings
import com.yawave.app.network.setPlaylistField
import com.yawave.app.network.similarTracks
import com.yawave.app.network.trackCredits
import com.yawave.app.network.trackFullInfo
import com.yawave.app.network.tracks
import com.yawave.app.network.trailer
import com.yawave.app.network.WaveHelpers
import com.yawave.app.network.waveSession
import com.yawave.app.network.waveSettingGroups
import com.yawave.app.network.wheel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

internal class WaveController(
    private val store: AppStore,
) {
    fun loadWave() {
        store._state.update { it.copy(wave = it.wave.copy(loading = true, error = null)) }
        store.scope.launch {
            store.api.wheel().onSuccess { items ->
                store._state.update { st ->
                    val station = store.activeWaveStation.ifBlank { st.wave.activeStation }
                    val matchedIdx = if (station.isNotBlank()) {
                        items.indexOfFirst { item ->
                            station in item.seeds || item.station() == station || item.seeds.joinToString(",") == station
                        }.takeIf { it >= 0 }
                    } else {
                        null
                    }
                    val matchedName = matchedIdx?.let { items.getOrNull(it)?.name }?.takeIf { it.isNotBlank() }
                    st.copy(
                        wave = st.wave.copy(
                            wheel = items,
                            selectedWheelIndex = matchedIdx ?: st.wave.selectedWheelIndex,
                            loading = false,
                        ),
                        player = if (st.player.isWaveQueue && matchedName != null && (st.player.sourceTitle.isBlank() || st.player.sourceTitle == store.strings.myWave)) {
                            st.player.copy(sourceTitle = matchedName)
                        } else {
                            st.player
                        },
                    )
                }
            }.onFailure { err ->
                store._state.update { it.copy(wave = it.wave.copy(loading = false, error = err.message)) }
            }
        }
        if (store._state.value.wave.settingGroups.isEmpty()) {
            loadWaveSettings()
        }
    }

    fun selectWheelItem(index: Int) {
        val wheel = store._state.value.wave.wheel
        if (index !in wheel.indices) return
        store._state.update { it.copy(wave = it.wave.copy(selectedWheelIndex = index)) }
    }

    fun playWave(
        seedOverride: List<String>? = null,
        titleOverride: String? = null,
        headerOverride: String? = null,
    ) {
        val item = store._state.value.wave.selectedItem
        val seeds = seedOverride?.takeIf { it.isNotEmpty() }
            ?: item?.seeds?.takeIf { it.isNotEmpty() }
            ?: listOf(WAVE)
        val stationKey = seeds.joinToString(",")
        val settings = store._state.value.wave.selectedSettings
            .filter { it.isNotEmpty() && !it.startsWith("activity:") }
        val sessionMode = if (stationKey == WAVE && settings.isNotEmpty()) {
            WaveSession.Tuned(settings)
        } else {
            WaveSession.New
        }
        store._state.update { it.copy(wave = it.wave.copy(loading = true, error = null, activeStation = stationKey)) }
        store.wavePlayJob?.cancel()
        store.waveMoreJob?.cancel()
        val reqGen = ++store.waveGeneration
        store.pendingWaveAdvance = false
        store.pendingWaveFeedbacks.clear()
        store.wavePlayJob = store.scope.launch {
            store.api.waveSession(station = stationKey, session = sessionMode).onSuccess { batch ->
                if (reqGen != store.waveGeneration) return@onSuccess
                store.activeWaveSessionId = batch.session
                store.activeWaveStation = stationKey
                store.pendingWaveFeedbacks.clear()
                store.pendingWaveFeedbacks += WaveHelpers.sessionEvent(
                    kind = "radioStarted",
                    from = "desktop_win-home-playlist_of_the_day-default",
                )
                batch.tracks.firstOrNull()?.let { first ->
                    store.pendingWaveFeedbacks += WaveHelpers.sessionEvent(
                        kind = "trackStarted",
                        track = first.fullId(),
                        batchId = first.batchId.ifEmpty { batch.batchId },
                        from = "desktop_win-home-playlist_of_the_day-default",
                    )
                }
                store._state.update {
                    it.copy(
                        likedTrackIds = if (batch.liked.isNotEmpty()) it.likedTrackIds + batch.liked else it.likedTrackIds,
                        wave = it.wave.copy(
                            sessionId = batch.session,
                            activeStation = stationKey,
                            tracks = batch.tracks,
                            loading = false,
                        ),
                    )
                }
                if (batch.tracks.isNotEmpty()) {
                    store.playQueueInternal(
                        tracks = batch.tracks,
                        startIndex = 0,
                        sourceTitle = titleOverride ?: item?.name ?: store.strings.myWave,
                        sourceHeader = headerOverride ?: store.strings.myWave,
                        sourceTarget = "station:$stationKey",
                        isWave = true,
                    )
                    maybeFetchMoreWaveTracks()
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (reqGen != store.waveGeneration) return@onFailure
                store._state.update { it.copy(wave = it.wave.copy(loading = false, error = err.message)) }
                store.showToast(err.message ?: store.strings.waveStartFailed)
            }
        }
    }

    fun recordWaveFeedback(kind: String, track: Track?, playedSec: Float? = null) {
        if (!store._state.value.player.isWaveQueue || store.activeWaveStation.isEmpty()) return
        val lengthSec = track?.durationMs?.takeIf { it > 0L }?.let { it.toDouble() / 1000.0 }
        store.pendingWaveFeedbacks += WaveHelpers.sessionEvent(
            kind = kind,
            track = track?.fullId(),
            played = playedSec?.toDouble(),
            length = lengthSec,
            batchId = track?.batchId.orEmpty(),
            from = "desktop_win-home-playlist_of_the_day-default",
        )
        if (store.pendingWaveFeedbacks.size > 32) {
            store.pendingWaveFeedbacks.removeAt(0)
        }
    }

    fun remainingWaveTracks(p: PlayerUiState): Int {
        if (p.queue.isEmpty() || p.index < 0) return 0
        if (p.shuffle && store.shuffleOrder.isNotEmpty()) {
            val pos = store.shuffleOrder.indexOf(p.index)
            return if (pos >= 0) (store.shuffleOrder.lastIndex - pos).coerceAtLeast(0) else 0
        }
        return (p.queue.lastIndex - p.index).coerceAtLeast(0)
    }

    fun maybeFetchMoreWaveTracks(advanceOnArrival: Boolean = false) {
        val p = store._state.value.player
        if (!p.isWaveQueue || store.activeWaveStation.isEmpty()) return
        if (advanceOnArrival) {
            store.pendingWaveAdvance = true
        }
        if (!advanceOnArrival && remainingWaveTracks(p) > 2) return
        if (store.waveMoreJob?.isActive == true) return

        val reqGen = store.waveGeneration
        val station = store.activeWaveStation
        val sessionId = store.activeWaveSessionId
        val queueIds = p.queue.drop(p.index.coerceAtLeast(0)).map { it.id }
            .ifEmpty { p.queue.takeLast(5).map { it.id } }
        val feedbacks = store.pendingWaveFeedbacks.toList()
        store.pendingWaveFeedbacks.clear()
        val sessionArg = if (sessionId.isNotEmpty()) WaveSession.Next(sessionId) else WaveSession.New

        store.waveMoreJob = store.scope.launch {
            store.api.waveSession(
                station = station,
                session = sessionArg,
                queue = queueIds,
                feedbacks = feedbacks,
            ).onSuccess { batch ->
                if (reqGen != store.waveGeneration || !store._state.value.player.isWaveQueue) return@onSuccess
                val curPlayer = store._state.value.player
                val upcomingIds = curPlayer.queue
                    .drop(curPlayer.index.coerceAtLeast(0))
                    .mapTo(mutableSetOf()) { it.id }
                val freshTracks = batch.tracks.filter { it.id !in upcomingIds }
                    .ifEmpty { batch.tracks }
                if (freshTracks.isEmpty()) {
                    if (store.pendingWaveAdvance) {
                        store.pendingWaveAdvance = false
                        store._state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    }
                    return@onSuccess
                }
                if (batch.session.isNotEmpty()) {
                    store.activeWaveSessionId = batch.session
                }
                val oldSize = curPlayer.queue.size
                store._state.update { st ->
                    val pl = st.player
                    val updatedQueue = pl.queue + freshTracks
                    if (pl.shuffle && store.shuffleOrder.isNotEmpty()) {
                        store.shuffleOrder = store.shuffleOrder + (oldSize until updatedQueue.size)
                    }
                    st.copy(
                        likedTrackIds = if (batch.liked.isNotEmpty()) st.likedTrackIds + batch.liked else st.likedTrackIds,
                        wave = st.wave.copy(
                            sessionId = store.activeWaveSessionId,
                            tracks = st.wave.tracks + freshTracks,
                        ),
                        player = pl.copy(queue = updatedQueue),
                    )
                }
                if (store.pendingWaveAdvance) {
                    store.pendingWaveAdvance = false
                    store.selectQueueIndex(oldSize)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (reqGen != store.waveGeneration) return@onFailure
                if (store.pendingWaveAdvance) {
                    store.pendingWaveAdvance = false
                    store._state.update { it.copy(player = it.player.copy(isPlaying = false)) }
                    store.showToast(err.message ?: store.strings.waveNextLoadFailed)
                }
            }
        }
    }

    fun loadWaveSettings() {
        if (store._state.value.wave.settingsLoading) return
        store._state.update { it.copy(wave = it.wave.copy(settingsLoading = true, settingsError = null)) }
        store.waveSettingsJob?.cancel()
        store.waveSettingsJob = store.scope.launch {
            store.api.waveSettingGroups().onSuccess { groups ->
                val serverActive = runCatching { store.api.waveSettings() }.getOrDefault(emptyList())
                store._state.update { st ->
                    val currentStation = st.wave.activeStation
                    val synced = buildSet {
                        if (st.wave.selectedSettings.isNotEmpty()) {
                            addAll(st.wave.selectedSettings)
                        } else {
                            addAll(serverActive.filter { it.isNotEmpty() })
                            if (currentStation.startsWith("activity:")) {
                                add(currentStation)
                            }
                        }
                    }
                    st.copy(
                        wave = st.wave.copy(
                            settingGroups = groups,
                            selectedSettings = synced,
                            settingsLoading = false,
                            settingsError = null,
                        ),
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                store._state.update {
                    it.copy(
                        wave = it.wave.copy(
                            settingsLoading = false,
                            settingsError = err.message ?: store.strings.waveSettingsLoadFailed,
                        ),
                    )
                }
            }
        }
    }

    fun selectWaveSettingOption(groupIndex: Int, optionIndex: Int) {
        val groups = store._state.value.wave.settingGroups
        val group = groups.getOrNull(groupIndex) ?: return
        val option = group.options.getOrNull(optionIndex) ?: return
        val isActivity = option.seed.startsWith("activity:")
        var activatedActivity: com.yawave.app.network.model.WaveSettingOption? = null

        store._state.update { st ->
            val next = st.wave.selectedSettings.toMutableSet()
            if (isActivity) {
                val wasSelected = option.seed in next
                next.removeAll { it.startsWith("activity:") }
                if (!wasSelected) {
                    next.add(option.seed)
                    activatedActivity = option
                }
            } else {
                group.options.forEach { opt ->
                    if (opt.seed.isNotEmpty()) next.remove(opt.seed)
                }
                next.removeAll { it.startsWith("activity:") }
                if (!option.any && option.seed.isNotEmpty()) {
                    next.add(option.seed)
                }
            }
            st.copy(wave = st.wave.copy(selectedSettings = next))
        }

        val act = activatedActivity
        if (act != null) {
            playWave(
                seedOverride = listOf(act.seed),
                titleOverride = act.name,
                headerOverride = store.strings.myWave,
            )
        } else {
            playWave(
                seedOverride = listOf(WAVE),
                titleOverride = store.strings.myWave,
                headerOverride = store.strings.myWave,
            )
        }
    }

    fun toggleWaveSetting(seed: String) {
        val groups = store._state.value.wave.settingGroups
        val gIdx = groups.indexOfFirst { g -> g.options.any { it.seed == seed } }
        if (gIdx >= 0) {
            val oIdx = groups[gIdx].options.indexOfFirst { it.seed == seed }
            if (oIdx >= 0) {
                val group = groups[gIdx]
                val option = group.options[oIdx]
                store._state.update { st ->
                    val next = st.wave.selectedSettings.toMutableSet()
                    val wasSelected = seed in next
                    group.options.forEach { if (it.seed.isNotEmpty()) next.remove(it.seed) }
                    if (!wasSelected && !option.any && seed.isNotEmpty()) {
                        next.add(seed)
                    }
                    st.copy(wave = st.wave.copy(selectedSettings = next))
                }
                return
            }
        }
        store._state.update { st ->
            val next = st.wave.selectedSettings.toMutableSet()
            if (seed in next) next.remove(seed) else if (seed.isNotEmpty()) next.add(seed)
            st.copy(wave = st.wave.copy(selectedSettings = next))
        }
    }

    fun clearWaveSettings() {
        store._state.update { it.copy(wave = it.wave.copy(selectedSettings = emptySet())) }
    }

    // ---------- Player ----------
}
