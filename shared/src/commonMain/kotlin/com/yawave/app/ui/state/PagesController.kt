package com.yawave.app.ui.state

import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.LandingParser
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.album
import com.yawave.app.network.artistBrief
import com.yawave.app.network.artistFamiliar
import com.yawave.app.network.artistFamiliarDetailed
import com.yawave.app.network.artistFull
import com.yawave.app.network.artistTracks
import com.yawave.app.network.chartTracks
import com.yawave.app.network.collection
import com.yawave.app.network.collectionTabs
import com.yawave.app.network.dislikedArtists
import com.yawave.app.network.dislikedIds
import com.yawave.app.network.history
import com.yawave.app.network.landingBlock
import com.yawave.app.network.landingBlockEntities
import com.yawave.app.network.landingSkeleton
import com.yawave.app.network.likedArtists
import com.yawave.app.network.likedClips
import com.yawave.app.network.likedTracks
import com.yawave.app.network.likesCover
import com.yawave.app.network.localAlbumCoverUri
import com.yawave.app.network.localArtistCoverUri
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.LandingTab
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.SearchResult
import com.yawave.app.network.model.Track
import com.yawave.app.network.newReleases
import com.yawave.app.network.playlist
import com.yawave.app.network.playlistByUuid
import com.yawave.app.network.playlists
import com.yawave.app.network.search
import com.yawave.app.network.searchHistory
import com.yawave.app.network.searchLanding
import com.yawave.app.network.searchSuggest
import com.yawave.app.network.sendSearchFeedback
import com.yawave.app.network.tracks
import com.yawave.app.ui.components.isLikesTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal fun <K, V> Map<K, V>.putBounded(key: K, value: V, maxEntries: Int = 3): Map<K, V> {
    if (size <= maxEntries && entries.lastOrNull()?.let { it.key == key && it.value == value } == true) {
        return this
    }
    val next = LinkedHashMap<K, V>(size + 1)
    for ((k, v) in this) {
        if (k != key) next[k] = v
    }
    next[key] = value
    while (next.size > maxEntries) {
        val oldest = next.keys.firstOrNull() ?: break
        next.remove(oldest)
    }
    return next
}

internal class PagesController(
    private val store: AppStore,
) {
    private var searchLandingBeforeOffline: com.yawave.app.network.model.SearchLanding? = null
    private var chartBeforeOffline: List<com.yawave.app.network.model.ChartTrack>? = null
    private var searchLandingJob: Job? = null
    private var searchHistoryJob: Job? = null
    private var myArtistsJob: Job? = null
    private var searchJob: Job? = null
    private var lastSearchFeedbackJob: Job? = null
    private var listJob: Job? = null
    private var artistJob: Job? = null
    private var artistFamiliarJob: Job? = null
    private var pendingNonMusicTabQuery: String? = null
    private val landingJobs = mutableMapOf<String, Job>()
    private val landingBlockSemaphore = Semaphore(4)
    private val inFlightLandingBlocks = mutableSetOf<Pair<String, String>>()

    fun loadSearchLanding() {
        searchLandingJob?.cancel()
        if (store._state.value.offlineMode) {
            searchLandingBeforeOffline = searchLandingBeforeOffline ?: store._state.value.search.landing
            store._state.update { st ->
                val downloadedIds = st.downloadedTrackIds
                st.copy(
                    search = st.search.copy(
                        landing = st.search.landing?.copy(chart = st.search.landing.chart.filter { it.track.id in downloadedIds }),
                        historyTracks = st.search.historyTracks.filter { it.id in downloadedIds },
                        result = st.search.result?.copy(tracks = st.search.result.tracks.filter { it.id in downloadedIds }),
                        suggestions = emptyList(),
                        loading = false,
                        historyLoading = false,
                        error = null,
                    ),
                )
            }
            loadSearchHistory()
            return
        }
        store._state.update { it.copy(search = it.search.copy(loading = true, error = null)) }
        searchLandingJob = store.scope.launch {
            withContext(Dispatchers.Default) { store.api.searchLanding() }.onSuccess { landing ->
                store._state.update { it.copy(search = it.search.copy(landing = landing, loading = false)) }
            }.onFailure { err ->
                store._state.update { it.copy(search = it.search.copy(loading = false, error = err.message)) }
            }
        }
        loadSearchHistory()
    }

    fun loadSearchHistory() {
        searchHistoryJob?.cancel()
        if (store._state.value.offlineMode) {
            store._state.update { st ->
                val downloadedIds = st.downloadedTrackIds
                st.copy(search = st.search.copy(
                    historyTracks = st.search.historyTracks.filter { it.id in downloadedIds },
                    historyLoading = false,
                ))
            }
            return
        }
        val uid = store._state.value.uid
        if (uid.isEmpty()) return
        store._state.update { it.copy(search = it.search.copy(historyLoading = true)) }
        searchHistoryJob = store.scope.launch {
            lastSearchFeedbackJob?.join()
            withContext(Dispatchers.Default) { store.api.searchHistory(uid) }.onSuccess { (tracks, cards) ->
                store._state.update {
                    it.copy(
                        search = it.search.copy(
                            historyTracks = tracks,
                            historyCards = cards,
                            historyLoading = false,
                        ),
                    )
                }
            }.onFailure {
                store._state.update { it.copy(search = it.search.copy(historyLoading = false)) }
            }
        }
    }

    fun refreshCurrentRouteAfterReconnect() {
        store._state.update { st ->
            st.copy(
                search = st.search.copy(landing = searchLandingBeforeOffline ?: st.search.landing),
                chart = st.chart.copy(tracks = chartBeforeOffline ?: st.chart.tracks),
            )
        }
        searchLandingBeforeOffline = null
        chartBeforeOffline = null
        when (val route = store._state.value.route) {
            AppRoute.Wave -> store.refreshWaveAfterReconnect()
            AppRoute.Search -> {
                loadSearchLanding()
                store._state.value.search.query.takeIf { it.isNotBlank() }?.let(::updateSearchQuery)
            }
            AppRoute.Trends -> loadLanding("main", forceRefresh = true)
            AppRoute.Concerts -> loadLanding("concerts", forceRefresh = true)
            AppRoute.NonMusic -> loadLanding("non_music", forceRefresh = true)
            AppRoute.Collection -> store.loadCollection()
            is AppRoute.CollectionSection -> store.loadCollectionSection(route.block, route.title)
            is AppRoute.ListPage -> loadListPage(route.target, route.title)
            is AppRoute.Artist -> loadArtist(route.id)
            is AppRoute.ArtistFamiliar -> loadArtistFamiliar(route.artistId, route.artistName)
            AppRoute.Artists -> {
                store.loadCollection()
                loadMyArtists()
            }
            AppRoute.Chart -> loadChart(forceRefresh = true)
            AppRoute.History -> loadHistory()
            is AppRoute.Landing -> loadLanding(route.skeletonId, forceRefresh = true)
            is AppRoute.Offline -> store.refreshOfflineDownloads()
            AppRoute.Settings, is AppRoute.SettingsDetail, is AppRoute.Grid, AppRoute.SyncRoom -> Unit
        }
    }

    fun recordSearchClick(
        blockType: String,
        rawId: String,
        clickType: String = "navigate",
        blockPosition: Int = 0,
        position: Int = 0,
        track: Track? = null,
        card: Card? = null,
    ) {
        val searchState = store._state.value.search
        val query = searchState.query.trim()
        val requestId = searchState.result?.searchRequestId.orEmpty()
        if (track != null || card != null) {
            store._state.update { st ->
                val cur = st.search
                val nextTracks = if (track != null) {
                    (listOf(track) + cur.historyTracks.filterNot { it.id == track.id }).take(50)
                } else {
                    cur.historyTracks
                }
                val nextCards = if (card != null) {
                    (listOf(card) + cur.historyCards.filterNot { it.target == card.target }).take(50)
                } else {
                    cur.historyCards
                }
                st.copy(search = cur.copy(historyTracks = nextTracks, historyCards = nextCards))
            }
        }
        if (rawId.isNotBlank() && query.isNotBlank() && !store._state.value.offlineMode) {
            val entityId = if (rawId.startsWith("$blockType:")) rawId else "$blockType:$rawId"
            lastSearchFeedbackJob = store.scope.launch {
                store.api.sendSearchFeedback(
                    blockType = blockType,
                    entityId = entityId,
                    query = query,
                    searchRequestId = requestId,
                    clickType = clickType,
                    blockPosition = blockPosition,
                    position = position,
                )
            }
        }
    }

    fun selectSearchTab(index: Int) {
        store._state.update { it.copy(search = it.search.copy(selectedTab = index)) }
        if (index == 1) {
            loadSearchHistory()
        }
    }

    fun updateSearchQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.startsWith("yawave-sync://", ignoreCase = true)) {
            searchJob?.cancel()
            store._state.update { it.copy(search = it.search.copy(query = "", result = null, suggestions = emptyList(), loading = false)) }
            store.openTarget(trimmed)
            return
        }
        if (
            trimmed.startsWith("https://music.yandex.", ignoreCase = true) ||
            trimmed.startsWith("http://music.yandex.", ignoreCase = true) ||
            trimmed.startsWith("https://www.music.yandex.", ignoreCase = true) ||
            trimmed.startsWith("https://m.music.yandex.", ignoreCase = true) ||
            trimmed.startsWith("yandexmusic://", ignoreCase = true) ||
            trimmed.startsWith("music.yandex.", ignoreCase = true)
        ) {
            val mapped = LandingParser.webTarget(trimmed)
            if (mapped.isNotEmpty() && !mapped.startsWith("url:")) {
                searchJob?.cancel()
                store._state.update { it.copy(search = it.search.copy(query = "", result = null, suggestions = emptyList(), loading = false)) }
                store.openTarget(mapped)
                return
            }
        }
        store._state.update { it.copy(search = it.search.copy(query = query)) }
        searchJob?.cancel()
        if (trimmed.isEmpty()) {
            store._state.update { it.copy(search = it.search.copy(result = null, suggestions = emptyList(), loading = false)) }
            return
        }
        if (store._state.value.offlineMode) {
            store._state.update { st ->
                val query = trimmed.lowercase()
                val downloadedMatches = st.downloadedTracks.filter { track ->
                    track.title.contains(query, ignoreCase = true) ||
                        track.artists.contains(query, ignoreCase = true) ||
                        track.albumTitle.contains(query, ignoreCase = true)
                }
                st.copy(
                    search = st.search.copy(
                        result = SearchResult(tracks = downloadedMatches),
                        suggestions = emptyList(),
                        loading = false,
                        error = null,
                    ),
                )
            }
            return
        }
        searchJob = store.scope.launch {
            delay(250L)
            store.api.searchSuggest(trimmed).onSuccess { (_, suggests) ->
                store._state.update { it.copy(search = it.search.copy(suggestions = suggests)) }
            }
            store._state.update { it.copy(search = it.search.copy(loading = true)) }
            store.api.search(trimmed).onSuccess { res ->
                store._state.update { it.copy(search = it.search.copy(result = res, loading = false)) }
            }.onFailure { err ->
                store._state.update { it.copy(search = it.search.copy(loading = false, error = err.message)) }
            }
        }
    }

    // ---------- ListPage ----------

    fun updateListFilter(query: String) {
        store._state.update { it.copy(listPage = it.listPage.copy(filterQuery = query)) }
    }

    fun loadListPage(target: String, fallbackTitle: String) {
        listJob?.cancel()
        val state = store._state.value
        val cached = state.cachedListPages[target]
        val isOffline = state.offlineMode
        val isLikes = isLikesTarget(target)
        val initialCovers = if (isLikes) listOfNotNull(state.resolvedLikesCover) else emptyList()
        store._state.update {
            if (cached != null && !isOffline) {
                it.copy(
                    listPage = cached.copy(loading = false, error = null, filterQuery = ""),
                    cachedListPages = it.cachedListPages.putBounded(target, cached),
                )
            } else {
                it.copy(
                    listPage = ListPageUiState(
                        target = target,
                        title = fallbackTitle,
                        covers = initialCovers,
                        loading = true,
                    ),
                )
            }
        }
        if (isOffline) {
            listJob = store.scope.launch { loadOfflineListPage(target, fallbackTitle, cached) }
            return
        }
        val uid = store._state.value.uid
        listJob = store.scope.launch {
            when {
                target == "offline" -> {
                    store.refreshOfflineDownloads()
                    val st = store._state.value
                    val loaded = ListPageUiState(
                        target = "offline",
                        title = store.strings.offlineDownloads,
                        subtitle = store.formatOfflineSubtitle(st.downloadedTracks.size, st.offlineSizeBytes),
                        tracks = st.downloadedTracks,
                        loading = false,
                        error = null,
                    )
                    store._state.update {
                        it.copy(
                            listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                            cachedListPages = it.cachedListPages.putBounded("offline", loaded),
                        )
                    }
                }

                target == "likes" -> {
                    if (uid.isEmpty()) {
                        if (tryLoadOfflineLikesListPage(target)) return@launch
                        setListError(store.strings.authRequired, target)
                        return@launch
                    }
                    val coverDeferred = async {
                        store._state.value.resolvedLikesCover ?: store.api.likesCover(uid)
                    }
                    val tracksResult = store.api.likedTracks(uid)
                    val likesCover = coverDeferred.await()
                    if (likesCover != null) {
                        store._state.update { it.copy(likesCover = likesCover) }
                    }
                    tracksResult.onSuccess { remoteTracks ->
                        if (store._state.value.listPage.target != target) return@onSuccess
                        val tracks = mergeUniqueTracks(
                            remoteTracks,
                            store.offlineReactions?.localLikedTracks().orEmpty(),
                            append = false,
                        )
                        store._state.update {
                            val resolvedCover = likesCover ?: it.resolvedLikesCover
                            val loaded = ListPageUiState(
                                target = target,
                                title = store.strings.likesTitle,
                                subtitle = store.strings.tracksCount(tracks.size),
                                covers = listOfNotNull(resolvedCover),
                                tracks = tracks,
                            )
                            it.copy(
                                likesCover = resolvedCover ?: it.likesCover,
                                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                                cachedListPages = it.cachedListPages.putBounded(target, loaded),
                            )
                        }
                    }.onFailure { err ->
                        if (!tryLoadOfflineLikesListPage(target)) {
                            setListError(err.message, target)
                        }
                    }
                }

                target == "dislikes" -> {
                    if (uid.isEmpty()) {
                        setListError(store.strings.authRequired, target)
                        return@launch
                    }
                    val tracksDeferred = async {
                        store.api.dislikedIds(uid).map { ids ->
                            if (ids.isEmpty()) emptyList() else store.api.tracks(ids.take(100)).getOrDefault(emptyList())
                        }
                    }
                    val artistsDeferred = async { store.api.dislikedArtists(uid) }
                    val tracksRes = tracksDeferred.await()
                    val artistsRes = artistsDeferred.await()
                    if (tracksRes.isFailure && artistsRes.isFailure) {
                        setListError(
                            tracksRes.exceptionOrNull()?.message ?: artistsRes.exceptionOrNull()?.message,
                            target,
                        )
                        return@launch
                    }
                    val loadedTracks = tracksRes.getOrDefault(emptyList())
                    val loadedArtists = artistsRes.getOrDefault(emptyList())
                    if (store._state.value.listPage.target != target) return@launch
                    store._state.update {
                        val loaded = ListPageUiState(
                            target = target,
                            title = store.strings.dislikesTitle,
                            subtitle = store.strings.tracksCount(loadedTracks.size),
                            tracks = loadedTracks,
                            dislikedArtists = loadedArtists,
                        )
                        it.copy(
                            listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                            cachedListPages = it.cachedListPages.putBounded(target, loaded),
                        )
                    }
                }

                target.startsWith("album:") -> {
                    val id = target.removePrefix("album:")
                    store.api.album(id).onSuccess { (alb, tracks) ->
                        if (store._state.value.listPage.target != target) return@onSuccess
                        store._state.update {
                            val loaded = ListPageUiState(
                                target = target,
                                title = alb.title,
                                subtitle = listOfNotNull(alb.artists.takeIf { s -> s.isNotEmpty() }, alb.year?.toString()).joinToString(" • "),
                                covers = listOfNotNull(alb.cover),
                                tracks = tracks,
                                album = alb,
                            )
                            it.copy(
                                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                                cachedListPages = it.cachedListPages.putBounded(target, loaded),
                            )
                        }
                    }.onFailure { err ->
                        if (!tryLoadOfflineAlbumListPage(target, id, fallbackTitle)) {
                            setListError(err.message, target)
                        }
                    }
                }

                target.startsWith("playlist:") -> {
                    val parts = target.removePrefix("playlist:").split(":")
                    if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        val pUid = parts[0]
                        val pKind = parts[1]
                        store.api.playlist(pUid, pKind).onSuccess { (pl, remoteTracks) ->
                            if (store._state.value.listPage.target != target) return@onSuccess
                            val isLikesPlaylist = pKind == "3" || pl.kind == "3"
                            val tracks = if (isLikesPlaylist && pUid == uid) {
                                mergeUniqueTracks(
                                    remoteTracks,
                                    store.offlineReactions?.localLikedTracks().orEmpty(),
                                    append = false,
                                )
                            } else {
                                mergeUniqueTracks(
                                    remoteTracks,
                                    store.offlineReactions?.localPlaylistTracks("$pUid:$pKind").orEmpty(),
                                    append = store._state.value.addToEnd,
                                )
                            }
                            store._state.update {
                                val resolvedCovers = if (isLikesPlaylist) {
                                    listOfNotNull(
                                        pl.covers.firstOrNull { c -> c.isNotBlank() }
                                            ?: it.resolvedLikesCover,
                                    )
                                } else {
                                    pl.covers
                                }
                                val loaded = ListPageUiState(
                                    target = target,
                                    title = pl.title,
                                    subtitle = pl.description.ifEmpty { pl.owner },
                                    covers = resolvedCovers,
                                    tracks = tracks,
                                    playlist = pl,
                                    isOwnPlaylist = pUid == uid && !pl.generated && pKind != "3" && pl.kind != "3",
                                )
                                it.copy(
                                    likesCover = if (isLikesPlaylist && pUid == uid) {
                                        resolvedCovers.firstOrNull() ?: it.likesCover
                                    } else {
                                        it.likesCover
                                    },
                                    listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                                    cachedListPages = it.cachedListPages.putBounded(target, loaded),
                                )
                            }
                        }.onFailure { err ->
                            if (!tryLoadOfflinePlaylistListPage(target, pUid, pKind, fallbackTitle, uid)) {
                                setListError(err.message, target)
                            }
                        }
                    } else {
                        setListError(store.strings.invalidPlaylistAddress(target), target)
                    }
                }

                target.startsWith("playlist-uuid:") -> {
                    val uuid = target.removePrefix("playlist-uuid:").trim()
                    if (uuid.isNotBlank()) {
                        store.api.playlistByUuid(uuid).onSuccess { (pl, remoteTracks) ->
                            if (store._state.value.listPage.target != target) return@onSuccess
                            val resolvedTarget = if (pl.uid.isNotBlank() && pl.kind.isNotBlank()) {
                                ApiTarget.playlist(pl.uid, pl.kind)
                            } else {
                                target
                            }
                            val tracks = if (pl.uid.isNotBlank() && pl.kind.isNotBlank()) {
                                val isLikesPlaylist = pl.kind == "3"
                                if (isLikesPlaylist && pl.uid == uid) {
                                    mergeUniqueTracks(
                                        remoteTracks,
                                        store.offlineReactions?.localLikedTracks().orEmpty(),
                                        append = false,
                                    )
                                } else {
                                    mergeUniqueTracks(
                                        remoteTracks,
                                        store.offlineReactions?.localPlaylistTracks("${pl.uid}:${pl.kind}").orEmpty(),
                                        append = store._state.value.addToEnd,
                                    )
                                }
                            } else {
                                remoteTracks
                            }
                            store._state.update {
                                val loaded = ListPageUiState(
                                    target = resolvedTarget,
                                    title = pl.title,
                                    subtitle = pl.description.ifEmpty { pl.owner },
                                    covers = pl.covers,
                                    tracks = tracks,
                                    playlist = pl,
                                    isOwnPlaylist = pl.uid == uid && !pl.generated && pl.kind != "3",
                                )
                                it.copy(
                                    listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                                    cachedListPages = it.cachedListPages
                                        .putBounded(target, loaded)
                                        .putBounded(resolvedTarget, loaded),
                                )
                            }
                        }.onFailure { setListError(it.message, target) }
                    } else {
                        setListError(store.strings.invalidPlaylistAddress(target), target)
                    }
                }

                target.startsWith("artist-tracks:") -> {
                    val id = target.removePrefix("artist-tracks:")
                    val cachedArtist = (store._state.value.artistPage.data?.takeIf { it.id == id }
                        ?: store._state.value.cachedArtistPages[id]?.data)
                    val artistInfo = if (cachedArtist?.cover != null && cachedArtist.name.isNotBlank()) {
                        cachedArtist.name to cachedArtist.cover
                    } else {
                        store.api.artistBrief(id).getOrNull()?.first?.let { it.name to it.cover }
                    }
                    store.api.artistTracks(id).onSuccess { tracks ->
                        if (store._state.value.listPage.target != target) return@onSuccess
                        val resolvedTitle = fallbackTitle.ifBlank { artistInfo?.first.orEmpty() }.ifBlank { store.strings.artistTracksTitle }
                        val resolvedCover = artistInfo?.second?.takeIf { it.isNotBlank() }
                            ?: tracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
                        store._state.update {
                            val loaded = ListPageUiState(
                                target = target,
                                title = resolvedTitle,
                                subtitle = Fmt.tracksWord(tracks.size.toLong()),
                                covers = listOfNotNull(resolvedCover),
                                tracks = tracks,
                            )
                            it.copy(
                                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                                cachedListPages = it.cachedListPages.putBounded(target, loaded),
                            )
                        }
                    }.onFailure { err ->
                        if (!tryLoadOfflineArtistTracksListPage(target, id.trim(), fallbackTitle)) {
                            setListError(err.message, target)
                        }
                    }
                }

                target.startsWith("artist-familiar:") -> {
                    val id = target.removePrefix("artist-familiar:")
                    val cachedArtist = (store._state.value.artistPage.data?.takeIf { it.id == id }
                        ?: store._state.value.cachedArtistPages[id]?.data)
                    val artistInfo = if (cachedArtist?.cover != null && cachedArtist.name.isNotBlank()) {
                        cachedArtist.name to cachedArtist.cover
                    } else {
                        store.api.artistBrief(id).getOrNull()?.first?.let { it.name to it.cover }
                    }
                    store.api.artistFamiliar(id).onSuccess { tracks ->
                        if (store._state.value.listPage.target != target) return@onSuccess
                        val resolvedTitle = fallbackTitle.ifBlank { artistInfo?.first.orEmpty() }.ifBlank { store.strings.familiarToYou }
                        val resolvedCover = artistInfo?.second?.takeIf { it.isNotBlank() }
                            ?: tracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
                        store._state.update {
                            val loaded = ListPageUiState(
                                target = target,
                                title = resolvedTitle,
                                subtitle = Fmt.tracksWord(tracks.size.toLong()),
                                covers = listOfNotNull(resolvedCover),
                                tracks = tracks,
                            )
                            it.copy(
                                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                                cachedListPages = it.cachedListPages.putBounded(target, loaded),
                            )
                        }
                    }.onFailure { setListError(it.message, target) }
                }

                else -> setListError(store.strings.unknownList(target), target)
            }
        }
    }

    private fun loadOfflineListPage(target: String, fallbackTitle: String, cached: ListPageUiState?) {
        store.refreshOfflineDownloads()
        val loaded = when {
            target == "offline" -> {
                val st = store._state.value
                val page = ListPageUiState(
                    target = target,
                    title = store.strings.offlineDownloads,
                    subtitle = store.formatOfflineSubtitle(st.downloadedTracks.size, st.offlineSizeBytes),
                    tracks = st.downloadedTracks,
                )
                store._state.update {
                    it.copy(
                        listPage = page.copy(filterQuery = it.listPage.filterQuery),
                        cachedListPages = it.cachedListPages.putBounded(target, page),
                    )
                }
                true
            }
            target == "likes" -> tryLoadOfflineLikesListPage(target)
            target.startsWith("album:") -> tryLoadOfflineAlbumListPage(
                target,
                target.removePrefix("album:"),
                fallbackTitle,
            )
            target.startsWith("playlist:") -> {
                val parts = target.removePrefix("playlist:").split(":")
                parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank() &&
                    tryLoadOfflinePlaylistListPage(target, parts[0], parts[1], fallbackTitle, store._state.value.uid)
            }
            target.startsWith("playlist-uuid:") -> {
                val saved = store._state.value.downloadedPlaylists.firstOrNull { it.target == target }
                saved != null && saved.uid.isNotBlank() && saved.kind.isNotBlank() &&
                    tryLoadOfflinePlaylistListPage(target, saved.uid, saved.kind, fallbackTitle, store._state.value.uid)
            }
            target.startsWith("artist-tracks:") -> tryLoadOfflineArtistTracksListPage(
                target = target,
                artistId = target.removePrefix("artist-tracks:").trim(),
                fallbackTitle = fallbackTitle,
            )
            else -> false
        }
        if (!loaded && cached != null) {
            if (tryLoadCachedOfflineListPage(target, cached)) return
        }
        if (!loaded) setListError(store.strings.loadingError, target)
    }

    private fun tryLoadCachedOfflineListPage(target: String, cached: ListPageUiState): Boolean {
        val st = store._state.value
        val downloadedIds = st.downloadedTracks.mapTo(HashSet()) { it.id }
        val tracks = cached.tracks.filter { it.id in downloadedIds }
        if (tracks.isEmpty()) return false
        val loaded = cached.copy(
            target = target,
            tracks = tracks,
            dislikedArtists = emptyList(),
            loading = false,
            error = null,
        )
        store._state.update {
            if (it.listPage.target != target) return@update it
            it.copy(
                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                cachedListPages = it.cachedListPages.putBounded(target, loaded),
            )
        }
        return true
    }

    private fun tryLoadOfflineLikesListPage(target: String): Boolean {
        val st = store._state.value
        val byId = st.downloadedTracks.associateBy { it.id }
        val offlinePl = st.downloadedPlaylists.firstOrNull { it.target == "likes" }
            ?: st.downloadedPlaylists.firstOrNull { it.isLikes }
        val offlineTracks = offlinePl?.trackIds?.mapNotNull { byId[it] }?.takeIf { it.isNotEmpty() }
            ?: st.downloadedTracks.filter { it.id in st.likedTrackIds }
        if (offlineTracks.isEmpty()) return false
        if (st.listPage.target != target) return true
        val cover = offlinePl?.cover?.takeIf { it.isNotBlank() }
            ?: st.resolvedLikesCover
            ?: offlineTracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
        val loaded = ListPageUiState(
            target = target,
            title = offlinePl?.title?.ifBlank { store.strings.likesTitle } ?: store.strings.likesTitle,
            subtitle = store.strings.tracksCount(offlineTracks.size),
            covers = listOfNotNull(cover),
            tracks = offlineTracks,
        )
        store._state.update {
            if (it.listPage.target != target) return@update it
            it.copy(
                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                cachedListPages = it.cachedListPages.putBounded(target, loaded),
            )
        }
        return true
    }

    private fun tryLoadOfflineAlbumListPage(
        target: String,
        albumId: String,
        fallbackTitle: String,
    ): Boolean {
        val st = store._state.value
        val offlineAlb = st.downloadedAlbums.firstOrNull { it.id == albumId }
        val byId = st.downloadedTracks.associateBy { it.id }
        val offlineTracks = offlineAlb?.trackIds?.mapNotNull { byId[it] }?.takeIf { it.isNotEmpty() }
            ?: st.downloadedTracks.filter { it.albumId == albumId }
        if (offlineTracks.isEmpty()) return false
        if (st.listPage.target != target) return true
        val firstTrack = offlineTracks.first()
        val albTitle = offlineAlb?.title?.ifBlank { firstTrack.albumTitle }
            ?: firstTrack.albumTitle.ifBlank { fallbackTitle }.ifBlank { store.strings.album }
        val albArtists = offlineAlb?.artists?.ifBlank { firstTrack.artists } ?: firstTrack.artists
        val albYear = offlineAlb?.year ?: offlineTracks.firstNotNullOfOrNull { it.year }
        val albCover = offlineAlb?.cover?.takeIf { it.isNotBlank() }
            ?: offlineTracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
        val alb = Album(
            id = albumId,
            title = albTitle,
            artists = albArtists,
            year = albYear,
            cover = albCover,
        )
        val loaded = ListPageUiState(
            target = target,
            title = alb.title,
            subtitle = listOfNotNull(alb.artists.takeIf { s -> s.isNotEmpty() }, alb.year?.toString()).joinToString(" • "),
            covers = listOfNotNull(alb.cover),
            tracks = offlineTracks,
            album = alb,
        )
        store._state.update {
            if (it.listPage.target != target) return@update it
            it.copy(
                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                cachedListPages = it.cachedListPages.putBounded(target, loaded),
            )
        }
        return true
    }

    private fun tryLoadOfflinePlaylistListPage(
        target: String,
        pUid: String,
        pKind: String,
        fallbackTitle: String,
        currentUid: String,
    ): Boolean {
        val st = store._state.value
        val offlinePl = st.downloadedPlaylists.firstOrNull { it.target == target }
            ?: if (pKind == "3") {
                st.downloadedPlaylists.firstOrNull { it.target == "likes" }
                    ?: st.downloadedPlaylists.firstOrNull { it.isLikes }
            } else {
                null
            }
        val byId = st.downloadedTracks.associateBy { it.id }
        val offlineTracks = offlinePl?.trackIds?.mapNotNull { byId[it] }.orEmpty()
        if (offlineTracks.isEmpty()) return false
        if (st.listPage.target != target) return true
        val cover = offlinePl?.cover?.takeIf { it.isNotBlank() }
            ?: offlineTracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
        val pl = Playlist(
            uid = offlinePl?.uid?.ifBlank { pUid } ?: pUid,
            kind = offlinePl?.kind?.ifBlank { pKind } ?: pKind,
            title = offlinePl?.title?.ifBlank { fallbackTitle }.orEmpty().ifBlank { store.strings.playlist },
            covers = listOfNotNull(cover),
            trackCount = offlineTracks.size.toLong(),
        )
        val isLikesPlaylist = pKind == "3" || pl.kind == "3" || offlinePl?.isLikes == true
        val loaded = ListPageUiState(
            target = target,
            title = pl.title,
            subtitle = store.strings.tracksCount(offlineTracks.size),
            covers = pl.covers,
            tracks = offlineTracks,
            playlist = pl,
            isOwnPlaylist = (offlinePl?.isCreatedByUser ?: (pUid == currentUid)) && !isLikesPlaylist,
        )
        store._state.update {
            if (it.listPage.target != target) return@update it
            it.copy(
                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                cachedListPages = it.cachedListPages.putBounded(target, loaded),
            )
        }
        return true
    }

    private fun setListError(msg: String?, expectedTarget: String? = null) {
        store._state.update {
            if (expectedTarget != null && it.listPage.target != expectedTarget) return@update it
            val hasContent = it.listPage.tracks.isNotEmpty() || it.listPage.dislikedArtists.isNotEmpty()
            it.copy(
                listPage = it.listPage.copy(
                    loading = false,
                    error = if (hasContent) null else (msg ?: store.strings.loadingError),
                ),
            )
        }
    }

    // ---------- Artist & MyArtists ----------

    private fun offlineArtistTracks(state: AppUiState, artistId: String): List<Track> {
        val tracksById = state.downloadedTracks.associateBy { it.id }
        val savedMeta = state.downloadedArtistMetas.firstOrNull { it.id == artistId }
        val summary = state.downloadedArtists.firstOrNull { it.id == artistId }
        val orderedIds = (savedMeta?.trackIds.orEmpty() + summary?.trackIds.orEmpty()).distinct()
        val fromIds = orderedIds.mapNotNull(tracksById::get)
        if (fromIds.isNotEmpty()) return fromIds
        return state.downloadedTracks.filter { track ->
            track.artistList.any { it.id == artistId }
        }
    }

    private fun tryLoadOfflineArtistTracksListPage(
        target: String,
        artistId: String,
        fallbackTitle: String,
    ): Boolean {
        val st = store._state.value
        val tracks = offlineArtistTracks(st, artistId)
        if (tracks.isEmpty()) return false
        if (st.listPage.target != target) return true
        val savedMeta = st.downloadedArtistMetas.firstOrNull { it.id == artistId }
        val summary = st.downloadedArtists.firstOrNull { it.id == artistId }
        val resolvedTitle = savedMeta?.name?.takeIf { it.isNotBlank() }
            ?: summary?.name?.takeIf { it.isNotBlank() }
            ?: fallbackTitle.ifBlank { store.strings.artistTracksTitle }
        val resolvedCover = OfflineMusicStore.localArtistCoverUri(artistId)
            ?: savedMeta?.cover?.takeIf { it.isNotBlank() }
            ?: summary?.fallbackCover?.takeIf { it.isNotBlank() }
            ?: tracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
        val loaded = ListPageUiState(
            target = target,
            title = resolvedTitle,
            subtitle = Fmt.tracksWord(tracks.size.toLong()),
            covers = listOfNotNull(resolvedCover),
            tracks = tracks,
        )
        store._state.update {
            if (it.listPage.target != target) return@update it
            it.copy(
                listPage = loaded.copy(filterQuery = it.listPage.filterQuery),
                cachedListPages = it.cachedListPages.putBounded(target, loaded),
            )
        }
        return true
    }

    fun playArtist(artistId: String, artistName: String = "") {
        if (artistId.isBlank()) return
        val state = store._state.value
        if (state.offlineMode) {
            val tracks = offlineArtistTracks(state, artistId)
            if (tracks.isNotEmpty()) {
                val name = artistName.ifBlank { state.downloadedArtists.firstOrNull { it.id == artistId }?.name.orEmpty() }
                store.playQueue(
                    tracks = tracks,
                    startIndex = 0,
                    sourceTitle = name.ifBlank { store.strings.artist },
                    sourceHeader = store.strings.artist,
                    sourceTarget = "artist-tracks:$artistId",
                )
            } else {
                store.showToast(store.strings.artistTracksNotFound)
            }
            return
        }
        val pauseGeneration = store.playbackPauseGeneration
        store.scope.launch {
            store.api.artistTracks(artistId).onSuccess { tracks ->
                if (pauseGeneration != store.playbackPauseGeneration) return@onSuccess
                if (tracks.isNotEmpty()) {
                    store.playQueue(
                        tracks = tracks,
                        startIndex = 0,
                        sourceTitle = artistName.ifBlank { store.strings.artist },
                        sourceHeader = store.strings.artist,
                        sourceTarget = "artist-tracks:$artistId",
                    )
                } else {
                    store.showToast(store.strings.artistTracksNotFound)
                }
            }.onFailure { err ->
                store.showToast(err.message ?: store.strings.artistTracksLoadFailed)
            }
        }
    }

    private fun reconstructOfflineArtist(
        state: AppUiState,
        id: String,
        cached: ArtistPageUiState?,
    ): ArtistFull? {
        val savedMeta = state.downloadedArtistMetas.firstOrNull { it.id == id }
        val downloadedArtist = state.downloadedArtists.firstOrNull { it.id == id }
        val downloadedTracks = offlineArtistTracks(state, id)
        val cachedData = cached?.data
        if (savedMeta == null && downloadedArtist == null && cachedData == null && downloadedTracks.isEmpty()) {
            return null
        }

        val downloadedIds = state.downloadedTracks.mapTo(HashSet()) { it.id }
        val tracksById = state.downloadedTracks.associateBy { it.id }
        val albumsById = state.downloadedAlbums.associateBy { it.id }

        val localArtistCover = OfflineMusicStore.localArtistCoverUri(id)
        val artistCover = localArtistCover
            ?: savedMeta?.cover?.takeIf { it.isNotBlank() }
            ?: cachedData?.cover?.takeIf { it.isNotBlank() }
            ?: downloadedArtist?.fallbackCover?.takeIf { it.isNotBlank() }
        val name = savedMeta?.name?.takeIf { it.isNotBlank() }
            ?: cachedData?.name?.takeIf { it.isNotBlank() }
            ?: downloadedArtist?.name?.takeIf { it.isNotBlank() }
            ?: id
        val listeners = savedMeta?.listeners?.toLongOrNull() ?: cachedData?.listeners
        val description = savedMeta?.description?.takeIf { it.isNotBlank() }
            ?: cachedData?.description.orEmpty()

        val popular = when {
            savedMeta != null && savedMeta.popularTrackIds.isNotEmpty() -> {
                savedMeta.popularTrackIds.mapNotNull(tracksById::get)
                    .ifEmpty { downloadedTracks.take(12) }
            }
            cachedData != null && cachedData.popular.isNotEmpty() -> {
                cachedData.popular.filter { it.id in downloadedIds }
                    .ifEmpty { downloadedTracks.take(12) }
            }
            else -> downloadedTracks.take(12)
        }

        fun OfflineAlbumMeta.toOfflineCard(): Card {
            val albumCover = OfflineMusicStore.localAlbumCoverUri(this.id)
                ?: this.cover.takeIf { it.isNotBlank() }
            return Card(
                title = title,
                subtitle = year?.toString() ?: artists,
                year = year?.toString().orEmpty(),
                covers = listOfNotNull(albumCover),
                target = ApiTarget.album(this.id),
            )
        }

        val downloadedArtistTrackIds = downloadedTracks.mapTo(HashSet()) { it.id }
        val artistMatchingAlbums = state.downloadedAlbums.filter { alb ->
            alb.trackIds.any { it in downloadedArtistTrackIds }
        }

        val studioCards: List<Card>
        val albumCards: List<Card>
        val compilationCards: List<Card>

        if (savedMeta != null) {
            val mappedStudio = savedMeta.studioAlbumIds.mapNotNull { albumsById[it]?.toOfflineCard() }
            val mappedAlbums = savedMeta.albumIds.mapNotNull { albumsById[it]?.toOfflineCard() }
            val mappedCompilations = savedMeta.compilationAlbumIds.mapNotNull { albumsById[it]?.toOfflineCard() }
            val mappedIds = (savedMeta.studioAlbumIds + savedMeta.albumIds + savedMeta.compilationAlbumIds).toHashSet()
            val extraAlbums = artistMatchingAlbums
                .filter { it.id !in mappedIds }
                .map { it.toOfflineCard() }
            studioCards = mappedStudio
            albumCards = mappedAlbums + extraAlbums
            compilationCards = mappedCompilations
        } else {
            studioCards = cachedData?.studio?.filter { card ->
                card.target.startsWith("album:") && card.target.removePrefix("album:") in albumsById
            }.orEmpty()
            val cachedAlbums = cachedData?.albums?.filter { card ->
                card.target.startsWith("album:") && card.target.removePrefix("album:") in albumsById
            }.orEmpty()
            compilationCards = cachedData?.compilations?.filter { card ->
                card.target.startsWith("album:") && card.target.removePrefix("album:") in albumsById
            }.orEmpty()
            val existingTargets = (studioCards + cachedAlbums + compilationCards).mapTo(HashSet()) { it.target }
            albumCards = cachedAlbums + artistMatchingAlbums
                .map { it.toOfflineCard() }
                .filter { it.target !in existingTargets }
        }

        val releaseCard = cachedData?.release?.takeIf { card ->
            card.target.startsWith("album:") && card.target.removePrefix("album:") in albumsById
        }

        return (cachedData ?: ArtistFull(id = id, name = name)).copy(
            id = id,
            name = name,
            cover = artistCover,
            listeners = listeners,
            description = description,
            popular = popular,
            studio = studioCards,
            albums = albumCards,
            compilations = compilationCards,
            release = releaseCard,
        )
    }

    fun loadArtist(id: String) {
        artistJob?.cancel()
        val current = store._state.value
        val existingCached = current.cachedArtistPages[id]?.takeIf { it.data != null }
            ?: current.artistPage.takeIf { it.id == id && it.data != null }
        val offlineArtist = reconstructOfflineArtist(current, id, existingCached)
        val cached = existingCached
            ?: offlineArtist?.let { ArtistPageUiState(id = id, data = it) }
        if (current.offlineMode) {
            val page = offlineArtist?.let {
                ArtistPageUiState(
                    id = id,
                    data = it,
                    loading = false,
                    error = null,
                )
            } ?: ArtistPageUiState(id = id, error = store.strings.loadingError)
            store._state.update { st ->
                st.copy(
                    artistPage = page,
                    cachedArtistPages = if (offlineArtist != null) st.cachedArtistPages.putBounded(id, page) else st.cachedArtistPages,
                )
            }
            return
        }
        store._state.update {
            if (cached != null) {
                it.copy(
                    artistPage = cached.copy(loading = false, error = null),
                    cachedArtistPages = it.cachedArtistPages.putBounded(id, cached),
                )
            } else {
                it.copy(artistPage = ArtistPageUiState(id = id, loading = true))
            }
        }
        artistJob = store.scope.launch {
            store.api.artistFull(id).onSuccess { full ->
                val loaded = ArtistPageUiState(id = id, data = full)
                store._state.update {
                    val nextCached = it.cachedArtistPages.putBounded(id, loaded)
                    if (it.artistPage.id != id) {
                        it.copy(cachedArtistPages = nextCached)
                    } else {
                        it.copy(artistPage = loaded, cachedArtistPages = nextCached)
                    }
                }
            }.onFailure { err ->
                store._state.update {
                    if (it.artistPage.id != id) return@update it
                    val fallback = it.artistPage.data ?: reconstructOfflineArtist(it, id, it.cachedArtistPages[id])
                    if (fallback != null) {
                        it.copy(artistPage = it.artistPage.copy(data = fallback, loading = false, error = null))
                    } else {
                        it.copy(artistPage = ArtistPageUiState(id = id, error = err.message))
                    }
                }
            }
        }
    }

    fun loadArtistFamiliar(artistId: String, artistName: String = "") {
        artistFamiliarJob?.cancel()
        val current = store._state.value
        val downloadedArtist = current.downloadedArtists.firstOrNull { it.id == artistId }
        val downloadedTracks = offlineArtistTracks(current, artistId)
        val cached = current.cachedArtistFamiliar[artistId] ?: current.artistFamiliar.takeIf {
            it.artistId == artistId && (it.collectionTracks.isNotEmpty() || it.collectionAlbums.isNotEmpty() || it.waveTracks.isNotEmpty())
        } ?: downloadedArtist?.takeIf { downloadedTracks.isNotEmpty() }?.let { artist ->
            ArtistFamiliarUiState(
                artistId = artistId,
                artistName = artist.name,
                collectionTracks = downloadedTracks,
            )
        }
        val resolvedName = artistName.ifBlank { cached?.artistName.orEmpty() }
        if (current.offlineMode) {
            val downloadedIds = current.downloadedTracks.mapTo(HashSet()) { it.id }
            val page = cached?.copy(
                artistName = resolvedName,
                collectionTracks = cached.collectionTracks.filter { it.id in downloadedIds },
                waveTracks = cached.waveTracks.filter { it.id in downloadedIds },
                loading = false,
                error = null,
            )
                ?: ArtistFamiliarUiState(
                    artistId = artistId,
                    artistName = resolvedName,
                    error = store.strings.loadingError,
                )
            store._state.update { st ->
                st.copy(
                    artistFamiliar = page,
                    cachedArtistFamiliar = if (cached != null) st.cachedArtistFamiliar.putBounded(artistId, page) else st.cachedArtistFamiliar,
                )
            }
            return
        }
        store._state.update {
            if (cached != null) {
                val hydrated = cached.copy(artistName = resolvedName, loading = false, error = null)
                it.copy(
                    artistFamiliar = hydrated,
                    cachedArtistFamiliar = it.cachedArtistFamiliar.putBounded(artistId, hydrated),
                )
            } else {
                it.copy(
                    artistFamiliar = ArtistFamiliarUiState(
                        artistId = artistId,
                        artistName = resolvedName,
                        loading = true,
                    ),
                )
            }
        }
        artistFamiliarJob = store.scope.launch {
            store.api.artistFamiliarDetailed(artistId).onSuccess { data ->
                val loaded = ArtistFamiliarUiState(
                    artistId = artistId,
                    artistName = resolvedName,
                    loading = false,
                    error = null,
                    collectionTracks = data.collectionTracks,
                    collectionAlbums = data.collectionAlbums,
                    waveTracks = data.waveTracks,
                )
                store._state.update {
                    val nextCached = it.cachedArtistFamiliar.putBounded(artistId, loaded)
                    if (it.artistFamiliar.artistId != artistId) {
                        it.copy(cachedArtistFamiliar = nextCached)
                    } else {
                        it.copy(artistFamiliar = loaded, cachedArtistFamiliar = nextCached)
                    }
                }
            }.onFailure { err ->
                store._state.update { st ->
                    if (st.artistFamiliar.artistId != artistId) return@update st
                    val cur = st.artistFamiliar
                    val hasContent = cur.collectionTracks.isNotEmpty() ||
                        cur.collectionAlbums.isNotEmpty() ||
                        cur.waveTracks.isNotEmpty()
                    st.copy(
                        artistFamiliar = cur.copy(
                            loading = false,
                            error = if (hasContent) null else (err.message ?: store.strings.loadingError),
                        ),
                    )
                }
            }
        }
    }

    fun loadMyArtists() {
        myArtistsJob?.cancel()
        if (store._state.value.offlineMode) {
            store._state.update { st ->
                val artists = st.downloadedArtists.map { summary ->
                    val localCover = OfflineMusicStore.localArtistCoverUri(summary.id)
                    com.yawave.app.network.model.Artist(
                        id = summary.id,
                        name = summary.name,
                        cover = localCover ?: summary.fallbackCover.takeIf { it.isNotBlank() },
                    )
                }
                st.copy(myArtists = st.myArtists.copy(artists = artists, loading = false, error = null))
            }
            return
        }
        val uid = store._state.value.uid
        if (uid.isEmpty()) return
        store._state.update { it.copy(myArtists = it.myArtists.copy(loading = true, error = null)) }
        myArtistsJob = store.scope.launch {
            store.api.likedArtists(uid).onSuccess { list ->
                store._state.update { it.copy(myArtists = MyArtistsUiState(artists = list)) }
            }.onFailure { err ->
                store._state.update { it.copy(myArtists = MyArtistsUiState(error = err.message)) }
            }
        }
    }

    // ---------- Landings, Chart, History ----------

    fun loadLanding(skeletonId: String, forceRefresh: Boolean = false) {
        val existing = store._state.value.landings[skeletonId]
        if (store._state.value.offlineMode) {
            landingJobs.remove(skeletonId)?.cancel()
            val hasCachedContent = existing?.skeleton != null || !existing?.blocks.isNullOrEmpty()
            val page = existing?.copy(
                loading = false,
                error = if (hasCachedContent) null else store.strings.loadingError,
            ) ?: LandingPageUiState(
                skeletonId = skeletonId,
                error = store.strings.loadingError,
            )
            store._state.update { st -> st.copy(landings = st.landings.putBounded(skeletonId, page, maxEntries = 3)) }
            return
        }
        if ((!forceRefresh && existing?.skeleton != null) || (!forceRefresh && existing?.loading == true)) return
        landingJobs.remove(skeletonId)?.cancel()
        store._state.update {
            it.copy(landings = it.landings.putBounded(skeletonId, LandingPageUiState(skeletonId = skeletonId, loading = true), maxEntries = 3))
        }
        val job = store.scope.launch {
            val selfJob = coroutineContext[Job]
            try {
                if (skeletonId == "concerts") {
                    val skeleton = com.yawave.app.network.model.Skeleton(
                        title = store.strings.navConcerts,
                        head = listOf(
                            com.yawave.app.network.model.BlockDef(
                                id = "CONCERTS_BIG",
                                kind = "CONCERTS_BIG",
                                title = store.strings.topForYou,
                                desc = "",
                                uri = "/concerts/feed",
                            ),
                            com.yawave.app.network.model.BlockDef(
                                id = "CONCERTS_GRID",
                                kind = "CONCERTS_GRID",
                                title = store.strings.concertsForYou,
                                desc = "",
                                uri = "/concerts/feed",
                            ),
                        ),
                    )
                    store.api.landingBlock("CONCERTS_BIG", "/concerts/feed").onSuccess { feed ->
                        val blocks = mapOf(
                            "CONCERTS_BIG" to feed.copy(cards = feed.cards.take(5)),
                            "CONCERTS_GRID" to feed.copy(cards = feed.cards.drop(5)),
                        )
                        store._state.update {
                            it.copy(
                                landings = it.landings.putBounded(
                                    skeletonId,
                                    LandingPageUiState(
                                        skeletonId = skeletonId,
                                        skeleton = skeleton,
                                        blocks = blocks,
                                        loading = false,
                                    ),
                                    maxEntries = 3,
                                ),
                            )
                        }
                    }.onFailure { err ->
                        store._state.update {
                            it.copy(
                                landings = it.landings.putBounded(
                                    skeletonId,
                                    LandingPageUiState(
                                        skeletonId = skeletonId,
                                        loading = false,
                                        error = err.message,
                                    ),
                                    maxEntries = 3,
                                ),
                            )
                        }
                    }
                    return@launch
                }
                if (skeletonId.startsWith("nm-category:")) {
                    val catId = skeletonId.removePrefix("nm-category:")
                    val blockId = "nm_cat_$catId"
                    val skeleton = com.yawave.app.network.model.Skeleton(
                        title = (store._state.value.route as? AppRoute.Landing)?.title?.ifBlank { store.strings.categoryFallback } ?: store.strings.categoryFallback,
                        head = listOf(
                            com.yawave.app.network.model.BlockDef(
                                id = blockId,
                                kind = "NON_MUSIC_CATEGORY",
                                title = (store._state.value.route as? AppRoute.Landing)?.title.orEmpty(),
                                desc = "",
                                uri = "/non-music/category/$catId/albums",
                            ),
                        ),
                    )
                    store.api.landingBlock("NON_MUSIC_CATEGORY", "/non-music/category/$catId/albums").onSuccess { loaded ->
                        store._state.update {
                            it.copy(
                                landings = it.landings.putBounded(
                                    skeletonId,
                                    LandingPageUiState(
                                        skeletonId = skeletonId,
                                        skeleton = skeleton,
                                        blocks = mapOf(blockId to loaded),
                                        loading = false,
                                    ),
                                    maxEntries = 3,
                                ),
                            )
                        }
                    }.onFailure { err ->
                        store._state.update {
                            it.copy(
                                landings = it.landings.putBounded(
                                    skeletonId,
                                    LandingPageUiState(
                                        skeletonId = skeletonId,
                                        loading = false,
                                        error = err.message,
                                    ),
                                    maxEntries = 3,
                                ),
                            )
                        }
                    }
                    return@launch
                }
                val skeletonResult = if (skeletonId.startsWith("tag:")) {
                    val tagId = skeletonId.removePrefix("tag:")
                    store.api.landingSkeleton("metatag_$tagId").recoverCatching {
                        store.api.landingSkeleton(tagId).getOrThrow()
                    }
                } else {
                    store.api.landingSkeleton(skeletonId)
                }
                skeletonResult.onSuccess { skeleton ->
                    val initialBlocks = skeleton.inline
                    val pendingQuery = if (skeletonId == "non_music") {
                        pendingNonMusicTabQuery?.also { pendingNonMusicTabQuery = null }
                    } else {
                        null
                    }
                    val initialSelectedTab = if (pendingQuery != null && skeleton.tabs.isNotEmpty()) {
                        findLandingTabIndex(skeleton.tabs, pendingQuery)
                    } else {
                        skeleton.selected.coerceAtLeast(0)
                    }
                    store._state.update {
                        it.copy(
                            landings = it.landings.putBounded(
                                skeletonId,
                                LandingPageUiState(
                                    skeletonId = skeletonId,
                                    skeleton = skeleton,
                                    blocks = initialBlocks,
                                    selectedTab = initialSelectedTab,
                                    loading = false,
                                ),
                                maxEntries = 3,
                            ),
                        )
                    }
                    val selectedTabBlocks = skeleton.tabs.getOrNull(initialSelectedTab)?.blocks.orEmpty()
                    loadLandingBlocks(skeletonId, skeleton.head + selectedTabBlocks)
                }.onFailure { err ->
                    if (skeletonId == "non_music") {
                        pendingNonMusicTabQuery = null
                    }
                    store._state.update {
                        it.copy(
                            landings = it.landings.putBounded(
                                skeletonId,
                                LandingPageUiState(
                                    skeletonId = skeletonId,
                                    loading = false,
                                    error = err.message,
                                ),
                                maxEntries = 3,
                            ),
                        )
                    }
                }
            } finally {
                if (landingJobs[skeletonId] === selfJob) {
                    landingJobs.remove(skeletonId)
                }
            }
        }
        if (job.isActive) {
            landingJobs[skeletonId] = job
        }
    }

    private fun loadLandingBlocks(skeletonId: String, defs: List<BlockDef>) {
        val currentBlocks = store._state.value.landings[skeletonId]?.blocks.orEmpty()
        for (def in defs) {
            if (def.id in currentBlocks) continue
            val key = skeletonId to def.id
            if (!inFlightLandingBlocks.add(key)) continue
            store.scope.launch {
                try {
                    val loaded = landingBlockSemaphore.withPermit {
                        when {
                            !def.uri.isNullOrBlank() -> store.api.landingBlock(def.kind, def.uri).getOrNull()
                            else -> store.api.landingBlockEntities(def.kind, def.id).getOrNull()
                        }
                    }
                    if (loaded != null) {
                        store._state.update { st ->
                            val cur = st.landings[skeletonId] ?: return@update st
                            st.copy(
                                landings = st.landings.putBounded(
                                    skeletonId,
                                    cur.copy(blocks = cur.blocks + (def.id to loaded)),
                                    maxEntries = 3,
                                ),
                            )
                        }
                    }
                } finally {
                    inFlightLandingBlocks.remove(key)
                }
            }
        }
    }

    fun selectLandingTab(skeletonId: String, tabIndex: Int) {
        if (skeletonId == "non_music") {
            pendingNonMusicTabQuery = null
        }
        store._state.update { st ->
            val cur = st.landings[skeletonId] ?: return@update st
            st.copy(landings = st.landings.putBounded(skeletonId, cur.copy(selectedTab = tabIndex), maxEntries = 3))
        }
        val landing = store._state.value.landings[skeletonId] ?: return
        val skeleton = landing.skeleton ?: return
        val tabBlocks = skeleton.tabs.getOrNull(tabIndex)?.blocks.orEmpty()
        if (tabBlocks.isNotEmpty()) {
            loadLandingBlocks(skeletonId, tabBlocks)
        }
    }

    fun openNonMusicPodcasts() {
        val tabs = store._state.value.landings["non_music"]?.skeleton?.tabs.orEmpty()
        if (tabs.isNotEmpty()) {
            pendingNonMusicTabQuery = null
            selectLandingTab("non_music", findLandingTabIndex(tabs, "подкаст"))
        } else {
            pendingNonMusicTabQuery = "подкаст"
        }
        store.navigate(AppRoute.NonMusic)
    }

    private fun findLandingTabIndex(tabs: List<LandingTab>, query: String): Int {
        if (tabs.isEmpty()) return 0
        val idx = tabs.indexOfFirst { tab ->
            tab.title.contains(query, ignoreCase = true) ||
                tab.title.contains("podcast", ignoreCase = true) ||
                tab.id.contains(query, ignoreCase = true) ||
                tab.id.contains("podcast", ignoreCase = true)
        }
        return when {
            idx >= 0 -> idx
            tabs.size > 1 -> 1
            else -> 0
        }
    }

    fun loadCollectionSection(block: String, title: String) {
        val existing = store._state.value.collectionSection
        if (existing.block == block && existing.loading && !store._state.value.offlineMode) return
        val resolvedTitle = if (block == "new-releases") title.ifBlank { "Новые релизы" } else title
        val isCustomSection = block == "liked-clips" || block == "new-releases" || block.startsWith("block:")
        val cached = store._state.value.cachedCollectionSections[block]?.takeIf {
            it.tabs.isNotEmpty() || isCustomSection
        }
        val fallbackTabs: List<Pair<String, List<Card>>> = if (isCustomSection) {
            emptyList()
        } else {
            store._state.value.collection.data?.let { col ->
                if (block.startsWith("albums")) {
                    col.albumTabs.map { (tabTitle, albums) ->
                        tabTitle to albums.map { alb ->
                            Card(
                                title = alb.title,
                                subtitle = alb.artists,
                                year = alb.year?.toString().orEmpty(),
                                covers = listOfNotNull(alb.cover),
                                target = ApiTarget.album(alb.id),
                                kind = alb.kind,
                            )
                        }
                    }
                } else {
                    col.playlistTabs.map { (tabTitle, playlists) ->
                        tabTitle to playlists.map { pl ->
                            Card(
                                title = pl.title,
                                subtitle = pl.owner,
                                covers = pl.covers,
                                target = ApiTarget.playlist(pl.uid, pl.kind),
                                kind = "playlist",
                                lines = pl.description to if (pl.trackCount > 0) com.yawave.app.network.Fmt.tracksWord(pl.trackCount) else "",
                            )
                        }
                    }
                }
            }.orEmpty()
        }
        store._state.update {
            if (cached != null) {
                val hydrated = cached.copy(
                    title = resolvedTitle.ifBlank { cached.title },
                    loading = false,
                    error = null,
                )
                it.copy(
                    collectionSection = hydrated,
                    cachedCollectionSections = it.cachedCollectionSections.putBounded(block, hydrated),
                )
            } else {
                it.copy(
                    collectionSection = CollectionSectionUiState(
                        block = block,
                        title = resolvedTitle,
                        tabs = fallbackTabs,
                        selectedTab = 0,
                        loading = true,
                        error = null,
                    ),
                )
            }
        }
        if (store._state.value.offlineMode) {
            store._state.update { st ->
                if (st.collectionSection.block != block) return@update st
                val section = st.collectionSection
                val loaded = section.copy(
                    loading = false,
                    error = if (cached == null && section.tabs.isEmpty()) store.strings.loadingError else null,
                )
                val nextCached = if (cached != null || section.tabs.isNotEmpty()) {
                    st.cachedCollectionSections.putBounded(block, loaded)
                } else {
                    st.cachedCollectionSections
                }
                st.copy(collectionSection = loaded, cachedCollectionSections = nextCached)
            }
            return
        }
        store.scope.launch {
            val result = when (block) {
                "liked-clips" -> {
                    val uid = store._state.value.uid
                    if (uid.isEmpty()) {
                        Result.success(emptyList())
                    } else {
                        store.api.likedClips(uid).map { clips ->
                            if (clips.isEmpty()) emptyList() else listOf(title.ifBlank { store.strings.clipsTitle } to clips)
                        }
                    }
                }
                "new-releases" -> {
                    store.api.newReleases().map { cards ->
                        if (cards.isEmpty()) emptyList() else listOf(resolvedTitle to cards)
                    }
                }
                else -> if (block.startsWith("block:")) {
                    val blockId = block.removePrefix("block:")
                    store.api.landingBlockEntities("DEFAULT", blockId).map { lblock ->
                        val cards = lblock.cards.map { c ->
                            Card(
                                title = c.title,
                                subtitle = c.subtitle,
                                covers = c.covers,
                                round = c.round,
                                explicit = c.explicit,
                                target = c.target,
                                kind = c.kind,
                            )
                        }
                        if (cards.isEmpty()) emptyList() else listOf(resolvedTitle to cards)
                    }
                } else {
                    store.api.collectionTabs(block)
                }
            }
            result.onSuccess { loadedTabs ->
                store._state.update { st ->
                    val currentOrCached = if (st.collectionSection.block == block) {
                        st.collectionSection
                    } else {
                        st.cachedCollectionSections[block] ?: CollectionSectionUiState(block = block, title = resolvedTitle)
                    }
                    val updated = currentOrCached.copy(
                        tabs = if (loadedTabs.isNotEmpty() || isCustomSection) loadedTabs else currentOrCached.tabs,
                        loading = false,
                        error = null,
                    )
                    val nextCached = st.cachedCollectionSections.putBounded(block, updated)
                    if (st.collectionSection.block != block) {
                        st.copy(cachedCollectionSections = nextCached)
                    } else {
                        st.copy(collectionSection = updated, cachedCollectionSections = nextCached)
                    }
                }
            }.onFailure { err ->
                store._state.update { st ->
                    if (st.collectionSection.block != block) return@update st
                    st.copy(
                        collectionSection = st.collectionSection.copy(
                            loading = false,
                            error = if (st.collectionSection.tabs.isEmpty()) err.message ?: store.strings.sectionLoadFailed else null,
                        ),
                    )
                }
            }
        }
    }

    fun loadChart(forceRefresh: Boolean = false) {
        val current = store._state.value
        val cached = current.search.landing?.chart.orEmpty()
        if (current.offlineMode) {
            chartBeforeOffline = chartBeforeOffline ?: current.chart.tracks
            val downloadedIds = current.downloadedTracks.mapTo(HashSet()) { it.id }
            val tracks = (current.chart.tracks.ifEmpty { cached }).filter { it.track.id in downloadedIds }
            store._state.update { st ->
                st.copy(
                    chart = st.chart.copy(
                        tracks = tracks,
                        loading = false,
                        error = if (tracks.isEmpty()) store.strings.chartLoadFailed else null,
                    ),
                )
            }
            return
        }
        if ((!forceRefresh && current.chart.tracks.size > 15) || (!forceRefresh && current.chart.loading)) return
        store._state.update {
            it.copy(
                chart = it.chart.copy(
                    tracks = if (it.chart.tracks.isEmpty()) cached else it.chart.tracks,
                    loading = true,
                    error = null,
                ),
            )
        }
        store.scope.launch {
            store.api.chartTracks().onSuccess { tracks ->
                store._state.update { it.copy(chart = ChartUiState(tracks = tracks)) }
            }.onFailure { err ->
                store._state.update { st ->
                    if (st.chart.tracks.isNotEmpty()) {
                        st.copy(chart = st.chart.copy(loading = false, error = null))
                    } else {
                        st.copy(chart = ChartUiState(error = err.message ?: store.strings.chartLoadFailed))
                    }
                }
            }
        }
    }

    fun loadHistory() {
        if (store._state.value.offlineMode) {
            store._state.update { st ->
                val downloadedIds = st.downloadedTracks.mapTo(HashSet()) { it.id }
                st.copy(
                    history = st.history.copy(
                        days = st.history.days.map { day ->
                            day.copy(groups = day.groups.map { group ->
                                group.copy(tracks = group.tracks.filter { it.id in downloadedIds })
                            })
                        },
                        loading = false,
                        error = if (st.history.days.isEmpty()) store.strings.loadingError else null,
                    ),
                )
            }
            return
        }
        store._state.update { it.copy(history = it.history.copy(loading = true, error = null)) }
        store.scope.launch {
            store.api.history().onSuccess { days ->
                store._state.update { it.copy(history = HistoryUiState(days = days)) }
            }.onFailure { err ->
                store._state.update { it.copy(history = HistoryUiState(error = err.message)) }
            }
        }
    }

    fun selectHistoryDay(index: Int) {
        store._state.update { it.copy(history = it.history.copy(selectedDayIndex = index)) }
    }

    private fun mergeUniqueTracks(
        base: List<Track>,
        extra: List<Track>,
        append: Boolean,
    ): List<Track> {
        if (extra.isEmpty()) return base
        val baseIds = base.mapTo(HashSet()) { it.id }
        val unique = extra.filter { it.id.isNotBlank() && baseIds.add(it.id) }
        if (unique.isEmpty()) return base
        return if (append) base + unique else unique + base
    }
}
