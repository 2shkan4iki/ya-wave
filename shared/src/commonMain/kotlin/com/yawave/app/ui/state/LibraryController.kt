package com.yawave.app.ui.state

import com.yawave.app.network.ApiTarget
import com.yawave.app.network.FckCensorService
import com.yawave.app.network.addToPlaylist
import com.yawave.app.network.album
import com.yawave.app.network.collection
import com.yawave.app.network.createPlaylist
import com.yawave.app.network.deletePlaylist
import com.yawave.app.network.dislike
import com.yawave.app.network.dislikeArtist
import com.yawave.app.network.dislikedArtists
import com.yawave.app.network.like
import com.yawave.app.network.likeEntity
import com.yawave.app.network.likedAlbumIds
import com.yawave.app.network.likedPlaylistKeys
import com.yawave.app.network.likesCover
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.network.pin
import com.yawave.app.network.pins
import com.yawave.app.network.playlist
import com.yawave.app.network.playlists
import com.yawave.app.network.setPlaylistField
import com.yawave.app.network.tracks
import com.yawave.app.network.trailer
import com.yawave.app.offline.reactions.isPermanentTrackRejection
import com.yawave.app.ui.components.isLikesTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LibraryController(
    private val store: AppStore,
) {
    private var trailerLoadGen: Long = 0L
    private var trailerLoadJob: Job? = null
    private val reactionToggleGenerations = mutableMapOf<String, Long>()

    private fun toggleOptimisticSetReaction(
        generationKey: String,
        applyOptimistic: (AppUiState) -> AppUiState,
        beforeRemote: () -> Boolean,
        remoteCall: suspend () -> Result<*>,
        onRemoteSuccess: suspend () -> Unit = {},
        shouldRevertOnFailure: (Throwable) -> Boolean = { true },
        revertState: (AppUiState) -> AppUiState,
        onReverted: () -> Unit = {},
        failureToast: ((Throwable) -> String)? = null,
    ) {
        val gen = (reactionToggleGenerations[generationKey] ?: 0L) + 1L
        reactionToggleGenerations[generationKey] = gen
        store._state.update(applyOptimistic)
        if (!beforeRemote()) return
        store.scope.launch {
            try {
                remoteCall().onSuccess {
                    onRemoteSuccess()
                }.onFailure { err ->
                    if (!shouldRevertOnFailure(err)) return@onFailure
                    if (reactionToggleGenerations[generationKey] != gen) return@onFailure
                    store._state.update(revertState)
                    onReverted()
                    failureToast?.let { store.showToast(it(err)) }
                }
            } finally {
                if (reactionToggleGenerations[generationKey] == gen) {
                    reactionToggleGenerations.remove(generationKey)
                }
            }
        }
    }

    fun toggleLike(track: Track) {
        store.reactionEditGeneration++
        val uid = store._state.value.uid
        val currentlyLiked = track.id in store._state.value.likedTrackIds
        val desiredLiked = !currentlyLiked
        toggleOptimisticSetReaction(
            generationKey = "track:${track.id}",
            applyOptimistic = { st ->
                val next = st.likedTrackIds.toMutableSet()
                if (currentlyLiked) next.remove(track.id) else next.add(track.id)
                val nextListPage = when {
                    !currentlyLiked && store.offlineReactions != null && st.listPage.target == "likes" ->
                        st.listPage.copy(tracks = st.listPage.tracks.filterNot { it.id == track.id })
                    else -> st.listPage
                }
                val updatedListPage = if (nextListPage.target == "likes" || (isLikesTarget(nextListPage.target) && nextListPage.playlist?.uid == uid)) {
                    updateLikesPageTracks(nextListPage, track, desiredLiked)
                } else {
                    nextListPage
                }
                var updatedCached = if (!currentlyLiked && store.offlineReactions != null) {
                    st.cachedListPages["dislikes"]?.let { page ->
                        st.cachedListPages + ("dislikes" to page.copy(tracks = page.tracks.filterNot { it.id == track.id }))
                    } ?: st.cachedListPages
                } else {
                    st.cachedListPages
                }
                updatedCached["likes"]?.let { likesPage ->
                    updatedCached = updatedCached + ("likes" to updateLikesPageTracks(likesPage, track, desiredLiked))
                }
                st.copy(
                    likedTrackIds = next,
                    dislikedTrackIds = if (!currentlyLiked && store.offlineReactions != null) {
                        st.dislikedTrackIds - track.id
                    } else st.dislikedTrackIds,
                    listPage = updatedListPage,
                    cachedListPages = updatedCached,
                )
            },
            beforeRemote = {
                store.rebuildDownloadedPlaylistsForLikes()
                store.recordWaveFeedback(if (currentlyLiked) "unlike" else "like", track)
                if (persistTrackReaction(track)) return@toggleOptimisticSetReaction false
                if (desiredLiked) {
                    store.onTrackLikedForAutoDownload(track)
                }
                uid.isNotEmpty() && !FckCensorService.isVirtualTrack(track.id)
            },
            remoteCall = { store.api.like(uid, track.fullId(), remove = currentlyLiked) },
            shouldRevertOnFailure = { err -> !(!currentlyLiked && isPermanentTrackRejection(err)) },
            revertState = { st ->
                val revert = st.likedTrackIds.toMutableSet()
                if (currentlyLiked) revert.add(track.id) else revert.remove(track.id)
                st.copy(likedTrackIds = revert)
            },
            onReverted = { store.rebuildDownloadedPlaylistsForLikes() },
        )
    }

    private fun updateLikesPageTracks(
        page: ListPageUiState,
        track: Track,
        liked: Boolean,
    ): ListPageUiState {
        val nextTracks = if (liked) {
            if (page.tracks.any { it.id == track.id }) page.tracks else listOf(track) + page.tracks
        } else {
            page.tracks.filterNot { it.id == track.id }
        }
        return page.copy(
            tracks = nextTracks,
            subtitle = if (page.target == "likes") store.strings.tracksCount(nextTracks.size) else page.subtitle,
        )
    }

    fun toggleDislike(track: Track) {
        store.reactionEditGeneration++
        val uid = store._state.value.uid
        val currentlyDisliked = track.id in store._state.value.dislikedTrackIds
        val wasOnDislikes = store._state.value.listPage.target == "dislikes"
        val previousCachedDislikes = store._state.value.cachedListPages["dislikes"]
        val previousListTracks = store._state.value.listPage.tracks
        toggleOptimisticSetReaction(
            generationKey = "track:${track.id}",
            applyOptimistic = { st ->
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
                    likedTrackIds = if (!currentlyDisliked && store.offlineReactions != null) {
                        st.likedTrackIds - track.id
                    } else st.likedTrackIds,
                    listPage = nextListPage,
                    cachedListPages = nextCachedListPages,
                )
            },
            beforeRemote = {
                if (store.offlineReactions != null) store.rebuildDownloadedPlaylistsForLikes()
                store.recordWaveFeedback(if (currentlyDisliked) "undislike" else "dislike", track)
                if (persistTrackReaction(track)) return@toggleOptimisticSetReaction false
                uid.isNotEmpty()
            },
            remoteCall = { store.api.dislike(uid, track.fullId(), remove = currentlyDisliked) },
            revertState = { st ->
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
            },
            failureToast = { err ->
                err.message?.takeIf { it.isNotBlank() }
                    ?: if (currentlyDisliked) store.strings.removeFromDisliked else store.strings.dislike
            },
        )
    }

    private fun persistTrackReaction(track: Track): Boolean {
        val reactions = store.offlineReactions ?: return false
        val state = store._state.value
        val desiredLiked = track.id in state.likedTrackIds
        val editGeneration = store.reactionEditGeneration
        store.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val snapshot = withContext(NonCancellable) {
                    reactions.record(
                        trackId = track.id,
                        trackFullId = track.fullId(),
                        liked = desiredLiked,
                        disliked = track.id in state.dislikedTrackIds,
                        baseLikedIds = state.likedTrackIds,
                        baseDislikedIds = state.dislikedTrackIds,
                        track = track,
                    )
                }
                currentCoroutineContext().ensureActive()
                if (editGeneration == store.reactionEditGeneration) {
                    store._state.update { it.copy(
                        likedTrackIds = snapshot.likedIds,
                        dislikedTrackIds = snapshot.dislikedIds,
                    ) }
                    store.rebuildDownloadedPlaylistsForLikes()
                    store.offlineReserve?.offerLikes(snapshot.likedIds)
                    if (desiredLiked && track.id in snapshot.likedIds) {
                        store.onTrackLikedForAutoDownload(track)
                    }
                }
                if (!store._state.value.offlineMode && store._state.value.networkAvailable) reactions.sync(store.api)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                store.showToast(error.message ?: store.strings.like)
            }
        }
        return true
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
        toggleOptimisticSetReaction(
            generationKey = "album:${album.id}",
            applyOptimistic = { st ->
                val nextIds = st.likedAlbumIds.toMutableSet()
                if (currentlyLiked) nextIds.remove(album.id) else nextIds.add(album.id)
                val updatedListPage = if (st.listPage.album?.id == album.id) {
                    val curAlbum = st.listPage.album
                    st.listPage.copy(album = curAlbum.copy(likes = (curAlbum.likes + delta).coerceAtLeast(0L)))
                } else {
                    st.listPage
                }
                st.copy(likedAlbumIds = nextIds, listPage = updatedListPage)
            },
            beforeRemote = { uid.isNotEmpty() },
            remoteCall = { store.api.likeEntity(uid, "albums", album.id, remove = currentlyLiked) },
            onRemoteSuccess = {
                store.showToast(if (currentlyLiked) store.strings.albumRemovedFromCollection else store.strings.albumAddedToCollection)
            },
            revertState = { st ->
                val revertIds = st.likedAlbumIds.toMutableSet()
                if (currentlyLiked) revertIds.add(album.id) else revertIds.remove(album.id)
                val revertedListPage = if (st.listPage.album?.id == album.id) {
                    val curAlbum = st.listPage.album
                    st.listPage.copy(album = curAlbum.copy(likes = (curAlbum.likes - delta).coerceAtLeast(0L)))
                } else {
                    st.listPage
                }
                st.copy(likedAlbumIds = revertIds, listPage = revertedListPage)
            },
            failureToast = { err -> err.message ?: store.strings.albumLikeUpdateFailed },
        )
    }

    fun toggleLikePlaylist(playlist: Playlist) {
        val uid = store._state.value.uid
        val key = ApiTarget.playlist(playlist.uid, playlist.kind)
        val currentlyLiked = key in store._state.value.likedPlaylistKeys
        val delta = if (currentlyLiked) -1L else 1L
        toggleOptimisticSetReaction(
            generationKey = "playlist:$key",
            applyOptimistic = { st ->
                val nextKeys = st.likedPlaylistKeys.toMutableSet()
                if (currentlyLiked) nextKeys.remove(key) else nextKeys.add(key)
                val curPl = st.listPage.playlist
                val updatedListPage = if (curPl != null && curPl.uid == playlist.uid && curPl.kind == playlist.kind) {
                    st.listPage.copy(playlist = curPl.copy(likes = (curPl.likes + delta).coerceAtLeast(0L)))
                } else {
                    st.listPage
                }
                st.copy(likedPlaylistKeys = nextKeys, listPage = updatedListPage)
            },
            beforeRemote = { uid.isNotEmpty() },
            remoteCall = { store.api.likeEntity(uid, "playlists", "${playlist.uid}:${playlist.kind}", remove = currentlyLiked) },
            onRemoteSuccess = {
                store.showToast(if (currentlyLiked) store.strings.playlistRemovedFromCollection else store.strings.playlistAddedToCollection)
            },
            revertState = { st ->
                val revertKeys = st.likedPlaylistKeys.toMutableSet()
                if (currentlyLiked) revertKeys.add(key) else revertKeys.remove(key)
                val curPl = st.listPage.playlist
                val revertedListPage = if (curPl != null && curPl.uid == playlist.uid && curPl.kind == playlist.kind) {
                    st.listPage.copy(playlist = curPl.copy(likes = (curPl.likes - delta).coerceAtLeast(0L)))
                } else {
                    st.listPage
                }
                st.copy(likedPlaylistKeys = revertKeys, listPage = revertedListPage)
            },
            failureToast = { err -> err.message ?: store.strings.playlistLikeUpdateFailed },
        )
    }

    fun toggleLikeArtist(artistId: String, artistName: String = "") {
        if (artistId.isBlank()) return
        if (store._state.value.offlineMode || !store._state.value.networkAvailable) {
            store.showToast(store.strings.artistLikeUpdateFailed)
            return
        }
        val uid = store._state.value.uid
        val currentlyLiked = artistId in store._state.value.likedArtistIds
        val wasDisliked = artistId in store._state.value.dislikedArtistIds
        toggleOptimisticSetReaction(
            generationKey = "artist:$artistId",
            applyOptimistic = { st ->
                val nextLiked = st.likedArtistIds.toMutableSet()
                val nextDisliked = st.dislikedArtistIds.toMutableSet()
                if (currentlyLiked) {
                    nextLiked.remove(artistId)
                } else {
                    nextLiked.add(artistId)
                    nextDisliked.remove(artistId)
                }
                st.copy(likedArtistIds = nextLiked, dislikedArtistIds = nextDisliked)
            },
            beforeRemote = { uid.isNotEmpty() },
            remoteCall = { store.api.likeEntity(uid, "artists", artistId, remove = currentlyLiked) },
            onRemoteSuccess = {
                store.offlineReactions?.merge(serverDislikedArtistIds = store._state.value.dislikedArtistIds)
                val label = artistName.ifBlank { store.strings.artist }
                store.showToast(if (currentlyLiked) store.strings.artistRemovedFromCollection(label) else store.strings.artistAddedToCollection(label))
            },
            revertState = { st ->
                val revertLiked = st.likedArtistIds.toMutableSet()
                val revertDisliked = st.dislikedArtistIds.toMutableSet()
                if (currentlyLiked) revertLiked.add(artistId) else revertLiked.remove(artistId)
                if (wasDisliked) revertDisliked.add(artistId)
                st.copy(likedArtistIds = revertLiked, dislikedArtistIds = revertDisliked)
            },
            failureToast = { err -> err.message ?: store.strings.artistLikeUpdateFailed },
        )
    }

    fun toggleDislikeArtist(artistId: String, artistName: String = "") {
        if (artistId.isBlank()) return
        if (store._state.value.offlineMode || !store._state.value.networkAvailable) {
            store.showToast(store.strings.artistDislikeUpdateFailed)
            return
        }
        val uid = store._state.value.uid
        val currentlyDisliked = artistId in store._state.value.dislikedArtistIds
        val wasLiked = artistId in store._state.value.likedArtistIds
        val previousCachedDislikes = store._state.value.cachedListPages["dislikes"]
        val previousListDislikedArtists = store._state.value.listPage.dislikedArtists
        toggleOptimisticSetReaction(
            generationKey = "artist:$artistId",
            applyOptimistic = { st ->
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
            },
            beforeRemote = { uid.isNotEmpty() },
            remoteCall = { store.api.dislikeArtist(uid, artistId, remove = currentlyDisliked) },
            onRemoteSuccess = {
                store.offlineReactions?.merge(serverDislikedArtistIds = store._state.value.dislikedArtistIds)
                val label = artistName.ifBlank { store.strings.artist }
                store.showToast(if (currentlyDisliked) store.strings.artistUndisliked(label) else store.strings.artistDisliked(label))
            },
            revertState = { st ->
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
            },
            failureToast = { err -> err.message ?: store.strings.artistDislikeUpdateFailed },
        )
    }

    fun playTrailer(path: String, fallbackTitle: String = store.strings.trailer) {
        val pauseGeneration = store.playbackPauseGeneration
        store.scope.launch {
            store.api.trailer(path).onSuccess { (title, tracks) ->
                if (pauseGeneration != store.playbackPauseGeneration) return@onSuccess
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
        val pauseGeneration = store.playbackPauseGeneration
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
                    if (pauseGeneration != store.playbackPauseGeneration) return@onSuccess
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
            val posSec = store.playbackPositionSec.value
            val atTrackEnd = posSec >= trailerLimitSec ||
                (p.durationSec > 0f && posSec >= p.durationSec)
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
        val targetUid = playlist.uid.ifBlank { uid }
        val playlistKey = "$targetUid:${playlist.kind}"
        val playlistTarget = ApiTarget.playlist(targetUid, playlist.kind)
        val addToEnd = store._state.value.addToEnd
        val (virtualTracks, remoteTracks) = tracks.partition { FckCensorService.isVirtualTrack(it.id) }
        store.scope.launch {
            if (remoteTracks.isEmpty()) {
                store.offlineReactions?.addLocalPlaylistTracks(playlistKey, virtualTracks, addToEnd)
                updatePlaylistPageTracks(playlistTarget, virtualTracks, addToEnd)
                store.showToast(store.strings.addedToPlaylist(playlist.title))
                return@launch
            }
            store.api.addToPlaylist(uid, playlist.kind, remoteTracks).onSuccess {
                if (virtualTracks.isNotEmpty()) {
                    store.offlineReactions?.addLocalPlaylistTracks(playlistKey, virtualTracks, addToEnd)
                }
                updatePlaylistPageTracks(playlistTarget, tracks, addToEnd)
                store.showToast(store.strings.addedToPlaylist(playlist.title))
                store.refreshUserPlaylists()
                loadCollection()
            }.onFailure { err ->
                if (isPermanentTrackRejection(err)) {
                    val localFallback = if (remoteTracks.size in 2..25) {
                        val rejected = mutableListOf<Track>()
                        for (t in remoteTracks) {
                            store.api.addToPlaylist(uid, playlist.kind, listOf(t)).onFailure { itemErr ->
                                if (isPermanentTrackRejection(itemErr)) {
                                    rejected += t
                                } else {
                                    store.showToast(itemErr.message ?: store.strings.addToPlaylistFailed)
                                    return@launch
                                }
                            }
                        }
                        rejected
                    } else {
                        remoteTracks
                    }
                    val allLocal = localFallback + virtualTracks
                    store.offlineReactions?.addLocalPlaylistTracks(playlistKey, allLocal, addToEnd)
                    updatePlaylistPageTracks(playlistTarget, tracks, addToEnd)
                    store.showToast(store.strings.addedToPlaylist(playlist.title))
                    store.refreshUserPlaylists()
                    loadCollection()
                } else {
                    store.showToast(err.message ?: store.strings.addToPlaylistFailed)
                }
            }
        }
    }

    private fun updatePlaylistPageTracks(
        playlistTarget: String,
        added: List<Track>,
        addToEnd: Boolean,
    ) {
        if (added.isEmpty()) return
        fun merge(existing: List<Track>): List<Track> {
            val existingIds = existing.mapTo(HashSet()) { it.id }
            val unique = added.filter { it.id.isNotBlank() && existingIds.add(it.id) }
            if (unique.isEmpty()) return existing
            return if (addToEnd) existing + unique else unique + existing
        }
        store._state.update { st ->
            val nextListPage = if (st.listPage.target == playlistTarget) {
                st.listPage.copy(tracks = merge(st.listPage.tracks))
            } else {
                st.listPage
            }
            val nextCached = st.cachedListPages[playlistTarget]?.let { cached ->
                st.cachedListPages + (playlistTarget to cached.copy(tracks = merge(cached.tracks)))
            } ?: st.cachedListPages
            st.copy(listPage = nextListPage, cachedListPages = nextCached)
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
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        store.scope.launch {
            val titleResult = store.api.setPlaylistField(uid, kind, "name", cleanTitle)
            val descResult = store.api.setPlaylistField(uid, kind, "description", cleanDescription)
            val error = titleResult.exceptionOrNull() ?: descResult.exceptionOrNull()
            if (error != null) {
                store.showToast(error.message ?: store.strings.loadingError)
                return@launch
            }
            store.closeModal()
            store.showToast(store.strings.playlistUpdated)
            store.refreshUserPlaylists()
            store.loadListPage(ApiTarget.playlist(uid, kind), cleanTitle)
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
            }.onFailure { err ->
                store.showToast(err.message ?: store.strings.loadingError)
            }
        }
    }

}
