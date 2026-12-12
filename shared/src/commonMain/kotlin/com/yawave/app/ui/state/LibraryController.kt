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
import com.yawave.app.ui.components.isLikesTarget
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

internal class LibraryController(
    private val store: AppStore,
) {
    private var trailerLoadGen: Long = 0L
    private var trailerLoadJob: Job? = null
    fun toggleLike(track: Track) {
        val uid = store._state.value.uid
        val currentlyLiked = track.id in store._state.value.likedTrackIds
        store._state.update { st ->
            val next = st.likedTrackIds.toMutableSet()
            if (currentlyLiked) next.remove(track.id) else next.add(track.id)
            st.copy(likedTrackIds = next)
        }
        if (uid.isNotEmpty()) {
            store.scope.launch {
                store.api.like(uid, track.fullId(), remove = currentlyLiked).onFailure {
                    store._state.update { st ->
                        val revert = st.likedTrackIds.toMutableSet()
                        if (currentlyLiked) revert.add(track.id) else revert.remove(track.id)
                        st.copy(likedTrackIds = revert)
                    }
                }
            }
        }
    }

    fun toggleDislike(track: Track) {
        val uid = store._state.value.uid
        val currentlyDisliked = track.id in store._state.value.dislikedTrackIds
        val wasOnDislikes = store._state.value.listPage.target == "dislikes"
        val previousCachedDislikes = store._state.value.cachedListPages["dislikes"]
        val previousListTracks = store._state.value.listPage.tracks
        store._state.update { st ->
            val next = st.dislikedTrackIds.toMutableSet()
            if (currentlyDisliked) next.remove(track.id) else next.add(track.id)
            val nextListPage = if (currentlyDisliked && st.listPage.target == "dislikes") {
                st.listPage.copy(
                    tracks = st.listPage.tracks.filterNot { it.id == track.id },
                )
            } else {
                st.listPage
            }
            val nextCachedListPages = if (currentlyDisliked) {
                val cachedDislikes = st.cachedListPages["dislikes"]
                if (cachedDislikes != null) {
                    st.cachedListPages + (
                        "dislikes" to cachedDislikes.copy(
                            tracks = cachedDislikes.tracks.filterNot { it.id == track.id },
                        )
                    )
                } else {
                    st.cachedListPages
                }
            } else {
                st.cachedListPages
            }
            st.copy(
                dislikedTrackIds = next,
                listPage = nextListPage,
                cachedListPages = nextCachedListPages,
            )
        }
        if (uid.isNotEmpty()) {
            store.scope.launch {
                store.api.dislike(uid, track.fullId(), remove = currentlyDisliked).onFailure { err ->
                    store._state.update { st ->
                        val revert = st.dislikedTrackIds.toMutableSet()
                        if (currentlyDisliked) revert.add(track.id) else revert.remove(track.id)
                        val revertedListPage = if (currentlyDisliked && wasOnDislikes && st.listPage.target == "dislikes") {
                            st.listPage.copy(tracks = previousListTracks)
                        } else {
                            st.listPage
                        }
                        val revertedCached = if (currentlyDisliked && previousCachedDislikes != null) {
                            st.cachedListPages + ("dislikes" to previousCachedDislikes)
                        } else {
                            st.cachedListPages
                        }
                        st.copy(
                            dislikedTrackIds = revert,
                            listPage = revertedListPage,
                            cachedListPages = revertedCached,
                        )
                    }
                    store.showToast(
                        err.message?.takeIf { it.isNotBlank() }
                            ?: if (currentlyDisliked) store.strings.removeFromDisliked else store.strings.dislike,
                    )
                }
            }
        }
    }

    fun togglePin(target: String) {
        val resolvedTarget = if (target == "likes") {
            val uid = store._state.value.uid
            if (uid.isNotEmpty()) ApiTarget.playlist(uid, "3") else target
        } else {
            target
        }
        val isPinned = store._state.value.pins.any {
            it.target == resolvedTarget || (isLikesTarget(resolvedTarget) && isLikesTarget(it.target))
        }
        store.scope.launch {
            store.api.pin(resolvedTarget, pin = !isPinned).onSuccess {
                store.api.pins().onSuccess { refreshed ->
                    store._state.update { it.copy(pins = refreshed) }
                }
                store.showToast(if (isPinned) store.strings.unpinnedFromSidebar else store.strings.pinnedToSidebar)
            }.onFailure { err ->
                store.showToast(err.message ?: store.strings.pinUpdateFailed)
            }
        }
    }

    fun toggleLikeAlbum(album: Album) {
        val uid = store._state.value.uid
        val currentlyLiked = album.id in store._state.value.likedAlbumIds
        val delta = if (currentlyLiked) -1L else 1L
        store._state.update { st ->
            val nextIds = st.likedAlbumIds.toMutableSet()
            if (currentlyLiked) nextIds.remove(album.id) else nextIds.add(album.id)
            val updatedListPage = if (st.listPage.album?.id == album.id) {
                val curAlbum = st.listPage.album
                st.listPage.copy(album = curAlbum.copy(likes = (curAlbum.likes + delta).coerceAtLeast(0L)))
            } else {
                st.listPage
            }
            st.copy(likedAlbumIds = nextIds, listPage = updatedListPage)
        }
        if (uid.isNotEmpty()) {
            store.scope.launch {
                store.api.likeEntity(uid, "albums", album.id, remove = currentlyLiked).onSuccess {
                    store.showToast(if (currentlyLiked) store.strings.albumRemovedFromCollection else store.strings.albumAddedToCollection)
                }.onFailure { err ->
                    store._state.update { st ->
                        val revertIds = st.likedAlbumIds.toMutableSet()
                        if (currentlyLiked) revertIds.add(album.id) else revertIds.remove(album.id)
                        val revertedListPage = if (st.listPage.album?.id == album.id) {
                            val curAlbum = st.listPage.album
                            st.listPage.copy(album = curAlbum.copy(likes = (curAlbum.likes - delta).coerceAtLeast(0L)))
                        } else {
                            st.listPage
                        }
                        st.copy(likedAlbumIds = revertIds, listPage = revertedListPage)
                    }
                    store.showToast(err.message ?: store.strings.albumLikeUpdateFailed)
                }
            }
        }
    }

    fun toggleLikePlaylist(playlist: Playlist) {
        val uid = store._state.value.uid
        val key = ApiTarget.playlist(playlist.uid, playlist.kind)
        val currentlyLiked = key in store._state.value.likedPlaylistKeys
        val delta = if (currentlyLiked) -1L else 1L
        store._state.update { st ->
            val nextKeys = st.likedPlaylistKeys.toMutableSet()
            if (currentlyLiked) nextKeys.remove(key) else nextKeys.add(key)
            val curPl = st.listPage.playlist
            val updatedListPage = if (curPl != null && curPl.uid == playlist.uid && curPl.kind == playlist.kind) {
                st.listPage.copy(playlist = curPl.copy(likes = (curPl.likes + delta).coerceAtLeast(0L)))
            } else {
                st.listPage
            }
            st.copy(likedPlaylistKeys = nextKeys, listPage = updatedListPage)
        }
        if (uid.isNotEmpty()) {
            store.scope.launch {
                store.api.likeEntity(uid, "playlists", "${playlist.uid}:${playlist.kind}", remove = currentlyLiked).onSuccess {
                    store.showToast(if (currentlyLiked) store.strings.playlistRemovedFromCollection else store.strings.playlistAddedToCollection)
                }.onFailure { err ->
                    store._state.update { st ->
                        val revertKeys = st.likedPlaylistKeys.toMutableSet()
                        if (currentlyLiked) revertKeys.add(key) else revertKeys.remove(key)
                        val curPl = st.listPage.playlist
                        val revertedListPage = if (curPl != null && curPl.uid == playlist.uid && curPl.kind == playlist.kind) {
                            st.listPage.copy(playlist = curPl.copy(likes = (curPl.likes - delta).coerceAtLeast(0L)))
                        } else {
                            st.listPage
                        }
                        st.copy(likedPlaylistKeys = revertKeys, listPage = revertedListPage)
                    }
                    store.showToast(err.message ?: store.strings.playlistLikeUpdateFailed)
                }
            }
        }
    }

    fun toggleLikeArtist(artistId: String, artistName: String = "") {
        if (artistId.isBlank()) return
        val uid = store._state.value.uid
        val currentlyLiked = artistId in store._state.value.likedArtistIds
        val wasDisliked = artistId in store._state.value.dislikedArtistIds
        store._state.update { st ->
            val nextLiked = st.likedArtistIds.toMutableSet()
            val nextDisliked = st.dislikedArtistIds.toMutableSet()
            if (currentlyLiked) {
                nextLiked.remove(artistId)
            } else {
                nextLiked.add(artistId)
                nextDisliked.remove(artistId)
            }
            st.copy(likedArtistIds = nextLiked, dislikedArtistIds = nextDisliked)
        }
        if (uid.isNotEmpty()) {
            store.scope.launch {
                store.api.likeEntity(uid, "artists", artistId, remove = currentlyLiked).onSuccess {
                    val label = artistName.ifBlank { store.strings.artist }
                    store.showToast(if (currentlyLiked) store.strings.artistRemovedFromCollection(label) else store.strings.artistAddedToCollection(label))
                }.onFailure { err ->
                    store._state.update { st ->
                        val revertLiked = st.likedArtistIds.toMutableSet()
                        val revertDisliked = st.dislikedArtistIds.toMutableSet()
                        if (currentlyLiked) revertLiked.add(artistId) else revertLiked.remove(artistId)
                        if (wasDisliked) revertDisliked.add(artistId)
                        st.copy(likedArtistIds = revertLiked, dislikedArtistIds = revertDisliked)
                    }
                    store.showToast(err.message ?: store.strings.artistLikeUpdateFailed)
                }
            }
        }
    }

    fun toggleDislikeArtist(artistId: String, artistName: String = "") {
        if (artistId.isBlank()) return
        val uid = store._state.value.uid
        val currentlyDisliked = artistId in store._state.value.dislikedArtistIds
        val wasLiked = artistId in store._state.value.likedArtistIds
        val previousCachedDislikes = store._state.value.cachedListPages["dislikes"]
        val previousListDislikedArtists = store._state.value.listPage.dislikedArtists
        store._state.update { st ->
            val nextDisliked = st.dislikedArtistIds.toMutableSet()
            val nextLiked = st.likedArtistIds.toMutableSet()
            if (currentlyDisliked) {
                nextDisliked.remove(artistId)
            } else {
                nextDisliked.add(artistId)
                nextLiked.remove(artistId)
            }
            val nextListPage = if (currentlyDisliked && st.listPage.target == "dislikes") {
                st.listPage.copy(
                    dislikedArtists = st.listPage.dislikedArtists.filterNot { it.id == artistId },
                )
            } else {
                st.listPage
            }
            val nextCachedListPages = if (currentlyDisliked) {
                val cachedDislikes = st.cachedListPages["dislikes"]
                if (cachedDislikes != null) {
                    st.cachedListPages + (
                        "dislikes" to cachedDislikes.copy(
                            dislikedArtists = cachedDislikes.dislikedArtists.filterNot { it.id == artistId },
                        )
                    )
                } else {
                    st.cachedListPages
                }
            } else {
                st.cachedListPages
            }
            st.copy(
                dislikedArtistIds = nextDisliked,
                likedArtistIds = nextLiked,
                listPage = nextListPage,
                cachedListPages = nextCachedListPages,
            )
        }
        if (uid.isNotEmpty()) {
            store.scope.launch {
                store.api.dislikeArtist(uid, artistId, remove = currentlyDisliked).onSuccess {
                    val label = artistName.ifBlank { store.strings.artist }
                    store.showToast(if (currentlyDisliked) store.strings.artistUndisliked(label) else store.strings.artistDisliked(label))
                }.onFailure { err ->
                    store._state.update { st ->
                        val revertDisliked = st.dislikedArtistIds.toMutableSet()
                        val revertLiked = st.likedArtistIds.toMutableSet()
                        if (currentlyDisliked) revertDisliked.add(artistId) else revertDisliked.remove(artistId)
                        if (wasLiked) revertLiked.add(artistId)
                        val revertedListPage = if (currentlyDisliked && st.listPage.target == "dislikes") {
                            st.listPage.copy(dislikedArtists = previousListDislikedArtists)
                        } else {
                            st.listPage
                        }
                        val revertedCached = if (currentlyDisliked && previousCachedDislikes != null) {
                            st.cachedListPages + ("dislikes" to previousCachedDislikes)
                        } else {
                            st.cachedListPages
                        }
                        st.copy(
                            dislikedArtistIds = revertDisliked,
                            likedArtistIds = revertLiked,
                            listPage = revertedListPage,
                            cachedListPages = revertedCached,
                        )
                    }
                    store.showToast(err.message ?: store.strings.artistDislikeUpdateFailed)
                }
            }
        }
    }

    fun playTrailer(path: String, fallbackTitle: String = store.strings.trailer) {
        store.scope.launch {
            store.api.trailer(path).onSuccess { (title, tracks) ->
                if (tracks.isNotEmpty()) {
                    store.playQueue(
                        tracks = tracks,
                        startIndex = 0,
                        sourceTitle = title.ifBlank { fallbackTitle },
                        sourceHeader = store.strings.trailer,
                    )
                } else {
                    store.showToast(store.strings.trailerUnavailable)
                }
            }.onFailure {
                store.showToast(store.strings.trailerUnavailable)
            }
        }
    }

    fun openMobileTrailer(
        path: String,
        headerTitle: String,
        entityTitle: String,
        coverUrl: String?,
        fullTracks: List<Track> = emptyList(),
        fullSourceTitle: String = entityTitle,
        fullSourceHeader: String = "",
    ) {
        val gen = ++trailerLoadGen
        trailerLoadJob?.cancel()
        store._state.update {
            it.copy(
                trailerSheet = TrailerSheetUiState(
                    open = true,
                    loading = true,
                    headerTitle = headerTitle,
                    entityTitle = entityTitle,
                    coverUrl = coverUrl,
                    fullTracks = fullTracks,
                    fullSourceTitle = fullSourceTitle,
                    fullSourceHeader = fullSourceHeader,
                ),
            )
        }
        trailerLoadJob = store.scope.launch {
            store.api.trailer(path).onSuccess { (title, tracks) ->
                if (gen != trailerLoadGen || !store._state.value.trailerSheet.open) return@onSuccess
                if (tracks.isNotEmpty()) {
                    val resolvedHeader = headerTitle.ifBlank { title.ifBlank { store.strings.trailer } }
                    val resolvedTitle = entityTitle.ifBlank { title }
                    store._state.update {
                        it.copy(
                            trailerSheet = it.trailerSheet.copy(
                                loading = false,
                                headerTitle = resolvedHeader,
                                tracks = tracks,
                                error = null,
                            ),
                        )
                    }
                    store.playQueueInternal(
                        tracks = tracks,
                        startIndex = 0,
                        sourceTitle = resolvedTitle,
                        sourceHeader = resolvedHeader,
                        isWave = false,
                        trailerMode = true,
                    )
                } else {
                    store._state.update { it.copy(trailerSheet = TrailerSheetUiState()) }
                    store.showToast(store.strings.trailerUnavailable)
                }
            }.onFailure {
                if (gen != trailerLoadGen) return@onFailure
                store._state.update { it.copy(trailerSheet = TrailerSheetUiState()) }
                store.showToast(store.strings.trailerUnavailable)
            }
        }
    }

    fun playTrailerTrack(index: Int) {
        val sheet = store._state.value.trailerSheet
        if (index !in sheet.tracks.indices) return
        val resolvedHeader = sheet.headerTitle.ifBlank { store.strings.trailer }
        val resolvedTitle = sheet.entityTitle.ifBlank { resolvedHeader }
        store.playQueueInternal(
            tracks = sheet.tracks,
            startIndex = index,
            sourceTitle = resolvedTitle,
            sourceHeader = resolvedHeader,
            isWave = false,
            trailerMode = true,
        )
    }

    fun toggleTrailerPlayPause() {
        val st = store._state.value
        val p = st.player
        val sheet = st.trailerSheet
        val trailerLimitSec = TRAILER_PREVIEW_LIMIT_MS / 1000f
        if (p.trailerMode && p.queue.isNotEmpty()) {
            val atTrackEnd = p.positionSec >= trailerLimitSec ||
                (p.durationSec > 0f && p.positionSec >= p.durationSec)
            when {
                !p.isPlaying && p.index == p.queue.lastIndex && atTrackEnd -> playTrailerTrack(0)
                !p.isPlaying && atTrackEnd -> playTrailerTrack(p.index)
                else -> store.togglePlayPause()
            }
        } else if (sheet.tracks.isNotEmpty()) {
            playTrailerTrack(0)
        }
    }

    fun closeTrailerSheet() {
        trailerLoadGen++
        trailerLoadJob?.cancel()
        trailerLoadJob = null
        val p = store._state.value.player
        if (p.trailerMode && p.isPlaying) {
            store.pause()
        }
        store._state.update {
            it.copy(
                trailerSheet = TrailerSheetUiState(),
                player = it.player.copy(trailerMode = false),
            )
        }
    }

    fun listenFullFromTrailer() {
        val sheet = store._state.value.trailerSheet
        val tracksToPlay = sheet.fullTracks.ifEmpty { sheet.tracks }
        val title = sheet.fullSourceTitle.ifBlank { sheet.entityTitle }
        val header = sheet.fullSourceHeader
        trailerLoadGen++
        trailerLoadJob?.cancel()
        trailerLoadJob = null
        if (tracksToPlay.isNotEmpty()) {
            store._state.update {
                it.copy(
                    trailerSheet = TrailerSheetUiState(),
                    player = it.player.copy(trailerMode = false),
                )
            }
            store.playQueue(
                tracks = tracksToPlay,
                startIndex = 0,
                sourceTitle = title,
                sourceHeader = header,
            )
        } else {
            closeTrailerSheet()
        }
    }

    // ---------- Collection ----------

    fun loadCollection() {
        val uid = store._state.value.uid
        if (uid.isEmpty()) return
        store._state.update { it.copy(collection = it.collection.copy(loading = true, error = null)) }
        store.scope.launch {
            store.api.collection(uid).onSuccess { data ->
                store._state.update {
                    it.copy(
                        likesCover = data.likesCover ?: it.likesCover,
                        collection = it.collection.copy(data = data, loading = false),
                    )
                }
            }.onFailure { err ->
                store._state.update { it.copy(collection = it.collection.copy(loading = false, error = err.message)) }
            }
        }
    }

    fun selectCollectionPlaylistTab(index: Int) {
        store._state.update { it.copy(collection = it.collection.copy(selectedPlaylistTab = index)) }
    }

    fun selectCollectionAlbumTab(index: Int) {
        store._state.update { it.copy(collection = it.collection.copy(selectedAlbumTab = index)) }
    }

    fun startTrackWave(track: Track) {
        store.navigate(AppRoute.Wave)
        store.playWave(
            seedOverride = listOf("track:${track.id}"),
            titleOverride = track.title,
            headerOverride = store.strings.myWaveByTrack,
        )
    }

    fun addTrackToPlaylist(track: Track, playlist: Playlist) {
        addTracksToPlaylist(listOf(track), playlist)
    }

    fun addTracksToPlaylist(tracks: List<Track>, playlist: Playlist) {
        val uid = store._state.value.uid
        if (uid.isEmpty() || tracks.isEmpty()) return
        store.scope.launch {
            store.api.addToPlaylist(uid, playlist.kind, tracks).onSuccess {
                store.showToast(store.strings.addedToPlaylist(playlist.title))
                store.refreshUserPlaylists()
                loadCollection()
            }.onFailure { err ->
                store.showToast(err.message ?: store.strings.addToPlaylistFailed)
            }
        }
    }

    fun createNewPlaylist(title: String) {
        val uid = store._state.value.uid
        val clean = title.trim()
        if (uid.isEmpty() || clean.isEmpty()) return
        store.scope.launch {
            store.api.createPlaylist(uid, clean).onSuccess { pl ->
                store.closeModal()
                store.showToast(store.strings.playlistCreated(pl.title))
                store.refreshUserPlaylists()
                loadCollection()
                store.openTarget(ApiTarget.playlist(pl.uid, pl.kind), pl.title)
            }.onFailure { err ->
                store.showToast(err.message ?: store.strings.createPlaylistFailed)
            }
        }
    }

    fun editPlaylist(uid: String, kind: String, title: String, description: String) {
        if (kind == "3") return
        store.scope.launch {
            store.api.setPlaylistField(uid, kind, "name", title.trim())
            store.api.setPlaylistField(uid, kind, "description", description.trim())
            store.closeModal()
            store.showToast(store.strings.playlistUpdated)
            store.refreshUserPlaylists()
            store.loadListPage(ApiTarget.playlist(uid, kind), title.trim())
        }
    }

    fun deleteUserPlaylist(uid: String, kind: String) {
        if (kind == "3") return
        store.scope.launch {
            store.api.deletePlaylist(uid, kind).onSuccess {
                store.closeModal()
                store.showToast(store.strings.playlistDeleted)
                store.refreshUserPlaylists()
                loadCollection()
                store.navigate(AppRoute.Collection)
            }
        }
    }

}
