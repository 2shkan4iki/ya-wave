package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerIcon
import com.yawave.app.ui.components.DesktopDownloadActionButton
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import com.yawave.app.network.ApiLinks
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.OfflineAlbumMeta
import com.yawave.app.network.OfflinePlaylistMeta
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AlbumTrackRow
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.LazyColumnScrollbar
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.ListEntityDropdownMenu
import com.yawave.app.ui.components.ListEntityKind
import com.yawave.app.ui.components.MobileFilterChipsRow
import com.yawave.app.ui.components.MobileHeroAction
import com.yawave.app.ui.components.MobileHeroActionBar
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PlaylistCollage
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.components.extractQuickArtistFilters
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.matchesQuickArtistFilter
import com.yawave.app.ui.components.rememberSloplessFilteredTracks
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.disableHardwareBitmaps
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.player.toReadableImageBitmap
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.MobileTopBarSearchConfig
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.ListPageUiState
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.LocalYaWaveTheme
import com.yawave.app.ui.theme.YaWaveAccent
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.theme.YaWaveThemeState
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_LIST_COVER_COLOR_CACHE = 200
private val listCoverColorCache = LinkedHashMap<String, RgbColor>()

private data class ListPageHeroTheme(
    val entityRgb: RgbColor?,
    val buttonTheme: YaWaveThemeState,
    val headerTint: Color,
    val hasDarkHero: Boolean,
    val entityAccent: YaWaveAccent? = null,
)

private data class ListPageDownloadState(
    val trackIds: Set<String>,
    val isDownloading: Boolean,
    val isDownloaded: Boolean,
    val progress: Float,
)

private data class ListPageEntityMeta(
    val entityKind: ListEntityKind?,
    val pinTarget: String,
    val isPinned: Boolean,
    val isLiked: Boolean,
    val shareLink: String,
    val shareHtml: String,
    val ownPlaylists: List<Playlist>,
)

private data class ListPageActionHandlers(
    val onPlayTrailer: () -> Unit,
    val onStartWave: () -> Unit,
    val onDownload: () -> Unit,
    val onCancelDownload: () -> Unit,
    val onCopyLink: (String) -> Unit,
    val onCopyHtml: (String) -> Unit,
    val onPlayFiltered: () -> Unit,
)

private fun extractCoverAccentRgb(bitmap: ImageBitmap): RgbColor? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val stepX = (width / 32).coerceAtLeast(1)
    val stepY = (height / 32).coerceAtLeast(1)
    val row = IntArray(width)
    var sumR = 0.0
    var sumG = 0.0
    var sumB = 0.0
    var weightSum = 0.0
    var y = 0
    while (y < height) {
        val ok = runCatching {
            bitmap.readPixels(
                buffer = row,
                startX = 0,
                startY = y,
                width = width,
                height = 1,
                bufferOffset = 0,
                stride = width,
            )
        }.isSuccess
        if (!ok) return null
        var x = 0
        while (x < width) {
            val argb = row[x]
            val alpha = (argb ushr 24) and 0xFF
            if (alpha >= 128) {
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val sat = if (maxC > 0) (maxC - minC).toFloat() / maxC.toFloat() else 0f
                // Bias slightly toward chromatic pixels so dark/white borders don't wash out the cover color
                val weight = 0.25 + sat * sat * 2.5
                sumR += r * weight
                sumG += g * weight
                sumB += b * weight
                weightSum += weight
            }
            x += stepX
        }
        y += stepY
    }
    if (weightSum <= 0.0) return null
    return RgbColor(
        r = (sumR / weightSum).roundToInt().coerceIn(0, 255),
        g = (sumG / weightSum).roundToInt().coerceIn(0, 255),
        b = (sumB / weightSum).roundToInt().coerceIn(0, 255),
    )
}

internal fun isLikesListPage(target: String, playlistKind: String?): Boolean =
    isLikesTarget(target, playlistKind)

internal fun isOwnLikesListPage(
    target: String,
    playlistUid: String?,
    playlistKind: String?,
    currentUid: String,
): Boolean {
    if (target == "likes") return true
    if (!isLikesTarget(target, playlistKind)) return false
    val ownerUid = playlistUid?.takeIf { it.isNotBlank() }
        ?: if (target.startsWith("playlist:")) {
            target.removePrefix("playlist:").substringBefore(':').takeIf { it.isNotBlank() }
        } else {
            null
        }
    return ownerUid.isNullOrBlank() || currentUid.isBlank() || ownerUid == currentUid
}

@Composable
fun ListPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val page = state.listPage
    if (narrow && page.target == "dislikes") {
        MobileDislikesContent(state = state, store = store, modifier = modifier)
        return
    }
    if (narrow && page.target.startsWith("artist-tracks:")) {
        MobileArtistTracksContent(state = state, store = store, modifier = modifier)
        return
    }
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val q = page.filterQuery.trim().lowercase()
    val isAlbum = page.album != null
    val isArtistTracks = page.target.startsWith("artist-tracks:")
    val isArtistFamiliar = page.target.startsWith("artist-familiar:")
    val isArtistList = isArtistTracks || isArtistFamiliar
    val artistTracksId = when {
        isArtistTracks -> page.target.removePrefix("artist-tracks:")
        isArtistFamiliar -> page.target.removePrefix("artist-familiar:")
        else -> ""
    }
    val isLikes = isLikesListPage(page.target, page.playlist?.kind)
    val isOwnLikes = isOwnLikesListPage(page.target, page.playlist?.uid, page.playlist?.kind, state.uid)
    var selectedArtistChip by remember(page.target) { mutableStateOf<String?>(null) }
    val visibleTracks = rememberSloplessFilteredTracks(page.tracks)
    val quickArtistChips = remember(isLikes, visibleTracks) {
        if (isLikes) extractQuickArtistFilters(visibleTracks) else emptyList()
    }
    val effectiveArtistChip = selectedArtistChip?.takeIf { it in quickArtistChips }
    val filtered = remember(visibleTracks, q, narrow, isLikes, effectiveArtistChip) {
        val queryFiltered = if (q.isEmpty()) visibleTracks else visibleTracks.filter { it.matches(q) }
        if (narrow && isLikes && effectiveArtistChip != null) {
            queryFiltered.filter { track -> matchesQuickArtistFilter(track, effectiveArtistChip) }
        } else {
            queryFiltered
        }
    }
    val hasMultipleDisks = remember(isAlbum, filtered) {
        isAlbum && filtered.mapNotNull { it.disk }.distinct().size > 1
    }

    val entityMeta = rememberListPageEntityMeta(
        state = state,
        page = page,
        isOwnLikes = isOwnLikes,
        isAlbum = isAlbum,
        isArtistList = isArtistList,
        artistTracksId = artistTracksId,
        strings = strings,
    )
    val downloadState = rememberListPageDownloadState(page = page, state = state, store = store)
    val heroTheme = rememberListPageHeroTheme(
        page = page,
        isLikes = isLikes,
        isAlbum = isAlbum,
        entityKind = entityMeta.entityKind,
    )

    val platformShare = com.yawave.app.ui.shell.rememberPlatformShare()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val actions = ListPageActionHandlers(
        onPlayTrailer = {
            playListPageTrailer(
                page = page,
                entityKind = entityMeta.entityKind,
                narrow = narrow,
                store = store,
                strings = strings,
            )
        },
        onStartWave = {
            startListPageWave(
                page = page,
                entityKind = entityMeta.entityKind,
                store = store,
                strings = strings,
            )
        },
        onDownload = {
            downloadListPage(
                page = page,
                uid = state.uid,
                isLikes = isLikes,
                isOwnLikes = isOwnLikes,
                store = store,
                strings = strings,
            )
        },
        onCancelDownload = { store.cancelDownloadsForTracks(downloadState.trackIds) },
        onCopyLink = { link ->
            com.yawave.app.ui.shell.shareOrCopyLink(
                url = link,
                title = page.title.ifBlank { null },
                useSystemShare = com.yawave.app.getPlatform().isMobile,
                platformShare = platformShare,
                copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                showCopiedToast = { store.showToast(strings.linkCopied) },
            )
        },
        onCopyHtml = { html ->
            clipboard.setText(AnnotatedString(html))
            store.showToast(strings.htmlCodeCopied)
        },
        onPlayFiltered = {
            store.playQueue(
                tracks = filtered,
                startIndex = 0,
                sourceTitle = page.title,
                sourceHeader = when {
                    isArtistFamiliar -> strings.familiarToYou
                    isArtistTracks -> strings.popularTracks
                    isAlbum -> strings.album
                    else -> strings.playlist
                },
                sourceTarget = page.target,
            )
        },
    )

    val routeTarget = (state.route as? AppRoute.ListPage)?.target ?: page.target
    val listState = rememberRestorableLazyListState("list:$routeTarget")
    val coroutineScope = rememberCoroutineScope()
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val density = LocalDensity.current
    val scrollThresholdPx = with(density) { (if (narrow) 240.dp else 180.dp).roundToPx() }
    val scrolledPastHeader by remember(listState, scrollThresholdPx) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > scrollThresholdPx }
    }
    val topBarBlurThresholdPx = with(density) { 24.dp.roundToPx() }
    val topBarScrolled by remember(listState, topBarBlurThresholdPx) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > topBarBlurThresholdPx }
    }

    ListPageMobileTopBarRegistration(
        enabled = narrow,
        page = page,
        scrolledPastHeader = scrolledPastHeader,
        topBarScrolled = topBarScrolled,
        hasDarkHero = heroTheme.hasDarkHero,
        entityMeta = entityMeta,
        actions = actions,
        store = store,
        strings = strings,
        onScrollToTop = {
            coroutineScope.launch {
                listState.animateScrollToItem(0)
            }
        },
    )

    val lightMode = LocalLightMode.current
    val topBlurFadePx = with(density) { 32.dp.toPx().coerceAtLeast(1f) }
    val topBlurFactorState = remember(listState, topBlurFadePx) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (listState.firstVisibleItemScrollOffset / topBlurFadePx).coerceIn(0f, 1f)
            }
        }
    }
    val canScrollForward by remember(listState) {
        derivedStateOf { listState.canScrollForward }
    }
    val bottomBlurFactorState = animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "listBottomBlurFactor",
    )
    val desktopHeaderHeight = 72.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (narrow) {
                    Modifier.background(colors.backgroundColorPrimaryEnabledContent)
                } else {
                    Modifier.background(
                        Brush.verticalGradient(
                            0.0f to heroTheme.headerTint,
                            0.32f to colors.backgroundColorPrimaryEnabledContent,
                            1.0f to colors.backgroundColorPrimaryEnabledContent,
                        ),
                    )
                },
            ),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeight = desktopHeaderHeight + 20.dp,
                    bottomHeight = 36.dp,
                    topMaxRadius = 20.dp,
                    bottomMaxRadius = 18.dp,
                    enabled = !narrow && !lightMode,
                    topStrengthProvider = { topBlurFactorState.value },
                    bottomStrengthProvider = { bottomBlurFactorState.value },
                ),
            contentPadding = PaddingValues(
                start = if (narrow) 0.dp else 24.dp,
                end = if (narrow) 0.dp else 24.dp,
                top = if (narrow) 0.dp else desktopHeaderHeight + 4.dp,
                bottom = if (narrow) bottomOverlay + 24.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
                item(key = "list_header", contentType = "header") {
                    if (narrow) {
                        ListPageMobileHero(
                            state = state,
                            page = page,
                            store = store,
                            isLikes = isLikes,
                            isArtistList = isArtistList,
                            artistTracksId = artistTracksId,
                            topOverlay = topOverlay,
                            heroTheme = heroTheme,
                            entityMeta = entityMeta,
                            downloadState = downloadState,
                            actions = actions,
                            listenEnabled = filtered.isNotEmpty(),
                            quickArtistChips = quickArtistChips,
                            effectiveArtistChip = effectiveArtistChip,
                            onSelectArtistChip = { selectedArtistChip = it },
                        )
                    } else {
                        ListPageDesktopHeader(
                            state = state,
                            page = page,
                            store = store,
                            isLikes = isLikes,
                            isOwnLikes = isOwnLikes,
                            isAlbum = isAlbum,
                            isArtistTracks = isArtistTracks,
                            isArtistFamiliar = isArtistFamiliar,
                            isArtistList = isArtistList,
                            artistTracksId = artistTracksId,
                            heroTheme = heroTheme,
                            entityMeta = entityMeta,
                            downloadState = downloadState,
                            actions = actions,
                            listenEnabled = filtered.isNotEmpty(),
                        )
                    }
                }

                // Filter bar (desktop only; on narrow it expands in MobileTopBar)
                if (!narrow && page.tracks.size > 5) {
                    item(key = "list_filter_bar", contentType = "filter_bar") {
                        YaTextField(
                            value = page.filterQuery,
                            onValueChange = store::updateListFilter,
                            placeholder = strings.searchTrackPlaceholder,
                            height = 46.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }

                listPageBodyItems(
                    page = page,
                    visibleTracks = visibleTracks,
                    filtered = filtered,
                    hasMultipleDisks = hasMultipleDisks,
                    state = state,
                    store = store,
                    narrow = narrow,
                    isAlbum = isAlbum,
                    isArtistTracks = isArtistTracks,
                    strings = strings,
                )
            }

        if (!narrow) {
            val baseBg = colors.backgroundColorPrimaryEnabledContent
            val topVeilColor = heroTheme.headerTint.compositeOver(baseBg)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .drawBehind {
                        val topBlurFactor = topBlurFactorState.value
                        if (topBlurFactor > 0.005f) {
                            val extraBottomPx = 18.dp.toPx()
                            val veilHeight = size.height + extraBottomPx
                            val brush = if (lightMode) {
                                Brush.verticalGradient(
                                    0.00f to topVeilColor.copy(alpha = 0.90f * topBlurFactor),
                                    0.65f to topVeilColor.copy(alpha = 0.78f * topBlurFactor),
                                    1.00f to Color.Transparent,
                                    startY = 0f,
                                    endY = veilHeight,
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to topVeilColor.copy(alpha = 0.62f * topBlurFactor),
                                    0.60f to topVeilColor.copy(alpha = 0.28f * topBlurFactor),
                                    1.00f to Color.Transparent,
                                    startY = 0f,
                                    endY = veilHeight,
                                )
                            }
                            drawRect(
                                brush = brush,
                                topLeft = Offset.Zero,
                                size = Size(size.width, veilHeight),
                            )
                        }
                    },
            ) {
                ListPageDesktopTopBar(
                    state = state,
                    store = store,
                    title = page.title,
                    isLikes = isLikes,
                    heroTheme = heroTheme,
                    scrolledPastHeader = scrolledPastHeader,
                    listenEnabled = filtered.isNotEmpty(),
                    onListenClick = actions.onPlayFiltered,
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(28.dp)
                    .graphicsLayer { alpha = bottomBlurFactorState.value }
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            1.00f to baseBg.copy(alpha = if (lightMode) 0.72f else 0.34f),
                        ),
                    ),
            )
        }

        LazyColumnScrollbar(
            listState = listState,
            topPadding = if (narrow) topOverlay + 6.dp else desktopHeaderHeight + 8.dp,
            bottomPadding = if (narrow) bottomOverlay + 6.dp else 8.dp,
            startAfterItemKey = if (!narrow && page.tracks.size > 5) "list_filter_bar" else "list_header",
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun rememberListPageEntityMeta(
    state: AppUiState,
    page: ListPageUiState,
    isOwnLikes: Boolean,
    isAlbum: Boolean,
    isArtistList: Boolean,
    artistTracksId: String,
    strings: AppStrings,
): ListPageEntityMeta {
    val entityKind = when {
        isOwnLikes -> ListEntityKind.Likes
        isAlbum -> ListEntityKind.Album
        page.playlist != null || page.target.startsWith("playlist:") -> ListEntityKind.Playlist
        else -> null
    }
    val pinTarget = when {
        page.target == "likes" && state.uid.isNotEmpty() -> ApiTarget.playlist(state.uid, "3")
        isArtistList && artistTracksId.isNotBlank() -> ApiTarget.artist(artistTracksId)
        else -> page.target
    }
    val isPinned = state.isTargetPinned(pinTarget)
    val isLiked = when (entityKind) {
        ListEntityKind.Album -> page.album?.id in state.likedAlbumIds
        ListEntityKind.Playlist -> {
            val pl = page.playlist
            if (pl != null) ApiTarget.playlist(pl.uid, pl.kind) in state.likedPlaylistKeys else false
        }
        else -> false
    }
    val shareLink = when (entityKind) {
        ListEntityKind.Likes -> {
            val owner = page.playlist?.login?.ifBlank { null }
                ?: state.accountLogin.ifBlank { state.uid }
            if (owner.isNotBlank()) ApiLinks.playlistLink(owner, "3") else ""
        }
        ListEntityKind.Album -> page.album?.id?.let(ApiLinks::albumLink).orEmpty()
        ListEntityKind.Playlist -> {
            val pl = page.playlist
            val owner = pl?.login?.ifBlank { pl.uid }.orEmpty()
            if (pl != null && owner.isNotBlank() && pl.kind.isNotBlank()) {
                ApiLinks.playlistLink(owner, pl.kind)
            } else {
                ""
            }
        }
        null -> ""
    }
    val shareHtml = when (entityKind) {
        ListEntityKind.Likes -> {
            val owner = page.playlist?.login?.ifBlank { null }
                ?: state.accountLogin.ifBlank { state.uid }
            if (owner.isNotBlank()) ApiLinks.playlistIframe(owner, "3", page.title.ifBlank { strings.likesTitle }) else ""
        }
        ListEntityKind.Album -> page.album?.let { ApiLinks.albumIframe(it.id, it.title) }.orEmpty()
        ListEntityKind.Playlist -> {
            val pl = page.playlist
            val owner = pl?.login?.ifBlank { pl.uid }.orEmpty()
            if (pl != null && owner.isNotBlank() && pl.kind.isNotBlank()) {
                ApiLinks.playlistIframe(owner, pl.kind, pl.title)
            } else {
                ""
            }
        }
        null -> ""
    }
    val ownPlaylists = remember(state.userPlaylists, state.collection.data, state.uid, page.playlist?.uid, page.playlist?.kind) {
        (state.userPlaylists + state.collection.data?.playlistTabs.orEmpty().flatMap { it.second })
            .filter { pl ->
                pl.uid == state.uid &&
                    pl.kind != "3" &&
                    !(page.playlist != null && pl.uid == page.playlist.uid && pl.kind == page.playlist.kind)
            }
            .distinctBy { it.kind }
    }
    return ListPageEntityMeta(
        entityKind = entityKind,
        pinTarget = pinTarget,
        isPinned = isPinned,
        isLiked = isLiked,
        shareLink = shareLink,
        shareHtml = shareHtml,
        ownPlaylists = ownPlaylists,
    )
}

@Composable
private fun rememberListPageDownloadState(
    page: ListPageUiState,
    state: AppUiState,
    store: AppStore,
): ListPageDownloadState {
    val pageTrackIds = remember(page.tracks) { page.tracks.mapTo(HashSet()) { it.id } }
    val isCollectionDownloading = remember(pageTrackIds, state.downloadingTrackIds, state.queuedDownloadTrackIds) {
        pageTrackIds.any { it in state.downloadingTrackIds || it in state.queuedDownloadTrackIds }
    }
    val isCollectionDownloaded = remember(pageTrackIds, state.downloadedTrackIds) {
        pageTrackIds.isNotEmpty() && pageTrackIds.all { it in state.downloadedTrackIds }
    }
    val downloadProgressMap = if (isCollectionDownloading) {
        store.downloadProgress.collectAsState().value
    } else {
        emptyMap()
    }
    val collectionDownloadProgress = remember(pageTrackIds, state.downloadedTrackIds, downloadProgressMap) {
        if (pageTrackIds.isEmpty()) {
            0f
        } else {
            var doneCount = 0
            var inFlightProgressSum = 0f
            for (id in pageTrackIds) {
                if (id in state.downloadedTrackIds) {
                    doneCount++
                } else {
                    inFlightProgressSum += (downloadProgressMap[id] ?: 0f).coerceIn(0f, 1f)
                }
            }
            ((doneCount + inFlightProgressSum) / pageTrackIds.size.toFloat()).coerceIn(0f, 1f)
        }
    }
    return ListPageDownloadState(
        trackIds = pageTrackIds,
        isDownloading = isCollectionDownloading,
        isDownloaded = isCollectionDownloaded,
        progress = collectionDownloadProgress,
    )
}

@Composable
private fun rememberListPageHeroTheme(
    page: ListPageUiState,
    isLikes: Boolean,
    isAlbum: Boolean,
    entityKind: ListEntityKind?,
): ListPageHeroTheme {
    val colors = YaWaveTheme.colors
    val isColorableEntity = !isLikes && (isAlbum || entityKind == ListEntityKind.Playlist)
    val apiEntityRgb = if (isColorableEntity) {
        page.album?.color ?: page.playlist?.color
    } else {
        null
    }
    val coverUrlForColor = if (isColorableEntity && apiEntityRgb == null) {
        page.covers.firstOrNull { it.isNotBlank() }
            ?: page.album?.cover?.takeIf { it.isNotBlank() }
            ?: page.tracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
    } else {
        null
    }
    val resolvedCoverUrlForColor = remember(coverUrlForColor) {
        resolveCoverUrl(coverUrlForColor, 200)
    }
    val platformContext = LocalPlatformContext.current
    var extractedCoverRgb by remember(resolvedCoverUrlForColor) {
        mutableStateOf(resolvedCoverUrlForColor?.let { listCoverColorCache[it] })
    }
    LaunchedEffect(resolvedCoverUrlForColor, platformContext) {
        val url = resolvedCoverUrlForColor ?: return@LaunchedEffect
        if (listCoverColorCache.containsKey(url)) {
            extractedCoverRgb = listCoverColorCache[url]
            return@LaunchedEffect
        }
        val sampled = runCatching {
            val request = ImageRequest.Builder(platformContext)
                .data(url)
                .size(64, 64)
                .precision(Precision.INEXACT)
                .disableHardwareBitmaps()
                .build()
            val result = SingletonImageLoader.get(platformContext).execute(request)
            if (result !is SuccessResult) return@runCatching null
            withContext(Dispatchers.Default) {
                val bitmap = result.image.toReadableImageBitmap() ?: return@withContext null
                extractCoverAccentRgb(bitmap)
            }
        }.getOrNull()
        if (sampled != null) {
            if (listCoverColorCache.size >= MAX_LIST_COVER_COLOR_CACHE) {
                val oldestKey = listCoverColorCache.keys.firstOrNull()
                if (oldestKey != null) listCoverColorCache.remove(oldestKey)
            }
            listCoverColorCache[url] = sampled
            extractedCoverRgb = sampled
        }
    }
    val trackFallbackRgb = remember(isColorableEntity, page.tracks) {
        if (isColorableEntity) page.tracks.firstNotNullOfOrNull { it.color } else null
    }
    val entityRgb = if (isColorableEntity) {
        apiEntityRgb ?: extractedCoverRgb ?: trackFallbackRgb
    } else {
        null
    }
    val rawEntityAccent = remember(entityRgb) { entityRgb?.let(ColorExtractor::accentFromRgb) }
    val animatedAccentPrimary by animateColorAsState(
        targetValue = rawEntityAccent?.primary ?: colors.controlsColorPrimaryDefaultEnabled,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "listEntityAccentPrimary",
    )
    val animatedAccentHover by animateColorAsState(
        targetValue = rawEntityAccent?.hover ?: colors.controlsColorPrimaryDefaultHovered,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "listEntityAccentHover",
    )
    val animatedAccentPressed by animateColorAsState(
        targetValue = rawEntityAccent?.pressed ?: colors.controlsColorPrimaryDefaultPressed,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "listEntityAccentPressed",
    )
    val animatedAccentOnPrimary by animateColorAsState(
        targetValue = rawEntityAccent?.onPrimary ?: colors.controlsColorPrimaryOnDefaultEnabled,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "listEntityAccentOnPrimary",
    )
    val entityAccent = if (rawEntityAccent != null) {
        YaWaveAccent(
            primary = animatedAccentPrimary,
            hover = animatedAccentHover,
            pressed = animatedAccentPressed,
            onPrimary = animatedAccentOnPrimary,
        )
    } else {
        null
    }
    val isDark = YaWaveTheme.isDark
    val appTheme = YaWaveTheme.state
    val buttonTheme = remember(appTheme, entityAccent, isDark) {
        entityAccent?.let { accent ->
            appTheme.copy(
                colors = appTheme.colors.copy(
                    controlsColorPrimaryDefaultEnabled = accent.primary,
                    controlsColorPrimaryDefaultHovered = accent.hover,
                    controlsColorPrimaryDefaultPressed = accent.pressed,
                    controlsColorPrimaryOnDefaultEnabled = accent.onPrimary,
                    controlsColorSecondaryDefaultEnabled = accent.primary.copy(alpha = if (isDark) 0.22f else 0.16f),
                    controlsColorSecondaryDefaultHovered = accent.primary.copy(alpha = if (isDark) 0.34f else 0.26f),
                ),
            )
        } ?: appTheme
    }
    val isWinter = YaWaveTheme.isNewYearTheme
    val targetHeaderTint = remember(
        isLikes,
        entityRgb,
        isAlbum,
        isDark,
        isWinter,
        colors.controlsColorSecondaryDefaultEnabled,
        colors.backgroundColorPrimaryEnabledContent,
    ) {
        when {
            isLikes -> Color(0xFF8C1D24)
            entityRgb != null -> Color(
                red = (entityRgb.r * 0.55f).toInt().coerceIn(24, 150),
                green = (entityRgb.g * 0.55f).toInt().coerceIn(24, 150),
                blue = (entityRgb.b * 0.55f).toInt().coerceIn(24, 150),
            )
            isAlbum && isDark -> if (isWinter) Color(0xFF12263D) else Color(0xFF2A2A30)
            else -> colors.controlsColorSecondaryDefaultEnabled.compositeOver(colors.backgroundColorPrimaryEnabledContent)
        }
    }
    val headerTint by animateColorAsState(
        targetValue = targetHeaderTint,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "listHeaderTint",
    )
    return ListPageHeroTheme(
        entityRgb = entityRgb,
        buttonTheme = buttonTheme,
        headerTint = headerTint,
        hasDarkHero = isLikes || entityRgb != null || isDark,
        entityAccent = entityAccent,
    )
}

@Composable
private fun ListPageMobileTopBarRegistration(
    enabled: Boolean,
    page: ListPageUiState,
    scrolledPastHeader: Boolean,
    topBarScrolled: Boolean,
    hasDarkHero: Boolean,
    entityMeta: ListPageEntityMeta,
    actions: ListPageActionHandlers,
    store: AppStore,
    strings: AppStrings,
    onScrollToTop: () -> Unit,
) {
    val entityKind = entityMeta.entityKind
    RegisterMobileTopBar(
        enabled = enabled,
        title = if (scrolledPastHeader) page.title.ifEmpty { strings.trackListFallback } else "",
        transparentBackground = !topBarScrolled,
        lightIconsOnTransparent = hasDarkHero,
        onTitleClick = if (scrolledPastHeader) onScrollToTop else null,
        searchConfig = if (page.tracks.size > 5 || page.filterQuery.isNotEmpty()) {
            MobileTopBarSearchConfig(
                query = page.filterQuery,
                placeholder = strings.searchTrackPlaceholder,
                onQueryChange = store::updateListFilter,
                clearOnCollapse = true,
            )
        } else {
            null
        },
        contextMenu = if (entityKind != null) {
            val entitySubtitle = when (entityKind) {
                ListEntityKind.Album -> {
                    val albumKindWord = if (page.album?.kind.equals("single", ignoreCase = true)) {
                        strings.singleWord
                    } else {
                        strings.albumWord
                    }
                    listOfNotNull(albumKindWord, page.album?.year?.toString()).joinToString(", ")
                }
                ListEntityKind.Playlist -> {
                    listOfNotNull(
                        strings.playlistWord,
                        page.playlist?.owner?.takeIf { it.isNotBlank() },
                    ).joinToString(", ")
                }
                ListEntityKind.Likes -> ""
            }
            val isExplicit = entityKind == ListEntityKind.Album &&
                (page.album?.explicit == true || page.album?.about?.explicit == true || page.tracks.any { it.explicit })
            val albumArtists = if (entityKind == ListEntityKind.Album) page.album?.artistList.orEmpty() else emptyList()
            val artistDisplayName = if (entityKind == ListEntityKind.Album) {
                page.album?.artists.orEmpty().ifBlank { albumArtists.joinToString(", ") { it.name } }
            } else {
                ""
            }
            val artistCover = if (entityKind == ListEntityKind.Album) {
                page.album?.artistCover ?: albumArtists.firstOrNull()?.cover
            } else {
                null
            }
            { expanded, onDismiss ->
                ListEntityDropdownMenu(
                    kind = entityKind,
                    expanded = expanded,
                    onDismiss = onDismiss,
                    isPinned = entityMeta.isPinned,
                    isLiked = entityMeta.isLiked,
                    isOwnPlaylist = entityKind == ListEntityKind.Playlist && page.isOwnPlaylist && page.playlist != null && page.playlist.kind != "3",
                    hasDescription = entityKind == ListEntityKind.Playlist && !page.playlist?.description.isNullOrBlank(),
                    ownPlaylists = entityMeta.ownPlaylists,
                    shareLink = entityMeta.shareLink,
                    shareHtml = entityMeta.shareHtml,
                    onTogglePin = { store.togglePin(entityMeta.pinTarget) },
                    onToggleLike = {
                        when (entityKind) {
                            ListEntityKind.Playlist -> page.playlist?.let(store::toggleLikePlaylist)
                            ListEntityKind.Album -> page.album?.let(store::toggleLikeAlbum)
                            ListEntityKind.Likes -> Unit
                        }
                    },
                    onPlayTrailer = if (entityKind == ListEntityKind.Likes) ({}) else actions.onPlayTrailer,
                    onStartWave = actions.onStartWave,
                    onAddToPlaylist = { targetPl -> store.addTracksToPlaylist(page.tracks, targetPl) },
                    onCreatePlaylist = { store.openModal(ActiveModal.CreatePlaylist) },
                    onDownload = actions.onDownload,
                    onCopyLink = actions.onCopyLink,
                    onCopyHtml = actions.onCopyHtml,
                    onEditTitle = {
                        if (entityKind == ListEntityKind.Playlist) {
                            page.playlist?.let { store.openModal(ActiveModal.EditPlaylist(it)) }
                        }
                    },
                    onEditDescription = {
                        if (entityKind == ListEntityKind.Playlist) {
                            page.playlist?.let { store.openModal(ActiveModal.EditPlaylist(it)) }
                        }
                    },
                    onEditCover = {
                        if (entityKind == ListEntityKind.Playlist) {
                            store.showToast(strings.changeCoverUnavailable)
                        }
                    },
                    onDeletePlaylist = {
                        if (entityKind == ListEntityKind.Playlist) {
                            page.playlist?.let { store.deleteUserPlaylist(it.uid, it.kind) }
                        }
                    },
                    preferAbove = false,
                    horizontalAlignment = Alignment.End,
                    entityTitle = page.title,
                    entitySubtitle = entitySubtitle,
                    coverUrl = page.covers.firstOrNull { it.isNotBlank() } ?: page.album?.cover,
                    artists = albumArtists,
                    artistDisplayName = artistDisplayName,
                    artistCover = artistCover,
                    isExplicit = isExplicit,
                    onOpenArtist = { id -> store.openTarget(ApiTarget.artist(id)) },
                    onPlayNext = if (page.tracks.isNotEmpty()) {
                        { store.playNextInQueue(page.tracks) }
                    } else {
                        null
                    },
                    onAppendToQueue = if (page.tracks.isNotEmpty()) {
                        { store.appendToQueue(page.tracks) }
                    } else {
                        null
                    },
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun ListPageDesktopTopBar(
    state: AppUiState,
    store: AppStore,
    title: String,
    isLikes: Boolean,
    heroTheme: ListPageHeroTheme,
    scrolledPastHeader: Boolean,
    listenEnabled: Boolean,
    onListenClick: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val hasDarkDesktopHeaderTint = isLikes || heroTheme.entityRgb != null
    val pinnedTitleColor = if (!isDark && hasDarkDesktopHeaderTint) {
        Color.White
    } else {
        colors.controlsColorPrimaryTextEnabledVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp)
            .height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NavArrows(
            canBack = state.canBack,
            onBack = store::back,
        )
        AnimatedVisibility(
            visible = scrolledPastHeader,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(150, easing = FastOutSlowInEasing)),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title.ifEmpty { strings.trackListFallback },
                    fontFamily = typo.headlineFontFamily,
                    color = pinnedTitleColor,
                    fontSize = typo.fontSizeHeadlineM,
                    lineHeight = typo.fontLineHeightHeadlineM,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                CompositionLocalProvider(LocalYaWaveTheme provides heroTheme.buttonTheme) {
                    YaPillButton(
                        text = strings.listen,
                        icon = YaIconId.PlaySmall,
                        primary = true,
                        enabled = listenEnabled,
                        onClick = onListenClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun ListPageMobileHero(
    state: AppUiState,
    page: ListPageUiState,
    store: AppStore,
    isLikes: Boolean,
    isArtistList: Boolean,
    artistTracksId: String,
    topOverlay: Dp,
    heroTheme: ListPageHeroTheme,
    entityMeta: ListPageEntityMeta,
    downloadState: ListPageDownloadState,
    actions: ListPageActionHandlers,
    listenEnabled: Boolean,
    quickArtistChips: List<String>,
    effectiveArtistChip: String?,
    onSelectArtistChip: (String?) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val mobileDownloadAction = when {
        downloadState.isDownloading -> MobileHeroAction(
            icon = YaIconId.DownloadSmall,
            label = "${(downloadState.progress * 100).toInt()}%",
            progress = downloadState.progress,
            isStopAction = true,
            onClick = actions.onCancelDownload,
        )
        downloadState.isDownloaded -> MobileHeroAction(
            icon = YaIconId.DownloadSmall,
            label = strings.offlineDownloaded,
            active = true,
            activeTint = colors.messageColorSuccessfulTextEnabled,
            onClick = actions.onDownload,
        )
        else -> MobileHeroAction(
            icon = YaIconId.DownloadSmall,
            label = strings.download,
            onClick = actions.onDownload,
        )
    }

    if (isLikes) {
        ListPageMobileLikesHero(
            page = page,
            resolvedLikesCover = state.resolvedLikesCover,
            store = store,
            topOverlay = topOverlay,
            mobileDownloadAction = mobileDownloadAction,
            actions = actions,
            listenEnabled = listenEnabled,
            quickArtistChips = quickArtistChips,
            effectiveArtistChip = effectiveArtistChip,
            onSelectArtistChip = onSelectArtistChip,
        )
    } else {
        ListPageMobileEntityHero(
            page = page,
            store = store,
            isArtistList = isArtistList,
            artistTracksId = artistTracksId,
            topOverlay = topOverlay,
            heroTheme = heroTheme,
            entityMeta = entityMeta,
            mobileDownloadAction = mobileDownloadAction,
            actions = actions,
            listenEnabled = listenEnabled,
        )
    }
}

@Composable
private fun ListPageMobileLikesHero(
    page: ListPageUiState,
    resolvedLikesCover: String?,
    store: AppStore,
    topOverlay: Dp,
    mobileDownloadAction: MobileHeroAction,
    actions: ListPageActionHandlers,
    listenEnabled: Boolean,
    quickArtistChips: List<String>,
    effectiveArtistChip: String?,
    onSelectArtistChip: (String?) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val likesBottomBg = if (isDark) colors.backgroundColorPrimaryEnabledContent else Color(0xFF4A141C)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to Color(0xFF9C2029),
                    0.58f to Color(0xFF6B1A22),
                    0.88f to Color(0xFF3E1117),
                    1.0f to likesBottomBg,
                ),
            )
            .padding(top = topOverlay + 14.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val likesCoverUrl = page.covers.firstOrNull { it.isNotBlank() } ?: resolvedLikesCover
        LikesCover(
            url = likesCoverUrl,
            size = 164.dp,
            cornerRadius = 28.dp,
            requestPx = 400,
            modifier = if (!likesCoverUrl.isNullOrBlank()) {
                Modifier
                    .clip(RoundedCornerShape(28.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        store.openImageViewer(likesCoverUrl, page.title.ifEmpty { strings.likesTitle })
                    }
            } else {
                Modifier
            },
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = page.title.ifEmpty { strings.likesTitle },
            fontFamily = typo.headlineFontFamily,
            color = Color.White,
            fontSize = typo.fontSizeHeadlineL,
            lineHeight = typo.fontLineHeightHeadlineL,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(20.dp))
        MobileHeroActionBar(
            onDarkHero = true,
            actions = listOf(
                mobileDownloadAction,
                MobileHeroAction(
                    icon = YaIconId.Vibe,
                    label = strings.navWaveShort,
                    onClick = actions.onStartWave,
                ),
                MobileHeroAction(
                    icon = YaIconId.Play,
                    label = strings.listen,
                    primary = true,
                    enabled = listenEnabled,
                    onClick = actions.onPlayFiltered,
                ),
            ),
        )
        if (quickArtistChips.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            MobileFilterChipsRow(
                allLabel = strings.filterAll,
                chips = quickArtistChips,
                selectedChip = effectiveArtistChip,
                onSelectChip = onSelectArtistChip,
                onDarkHero = true,
            )
        }
    }
}

@Composable
private fun ListPageMobileEntityHero(
    page: ListPageUiState,
    store: AppStore,
    isArtistList: Boolean,
    artistTracksId: String,
    topOverlay: Dp,
    heroTheme: ListPageHeroTheme,
    entityMeta: ListPageEntityMeta,
    mobileDownloadAction: MobileHeroAction,
    actions: ListPageActionHandlers,
    listenEnabled: Boolean,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val heroTitleColor = if (heroTheme.hasDarkHero) Color.White else colors.controlsColorPrimaryTextEnabledVariant
    val heroSubColor = if (heroTheme.hasDarkHero) Color.White.copy(alpha = 0.78f) else colors.controlsColorPrimaryTextEnabled
    val album = page.album
    val mobileSubtitle = when {
        album != null -> album.year?.toString().orEmpty().ifBlank { page.subtitle }
        else -> page.subtitle
    }
    val mobileActions = when (entityMeta.entityKind) {
        ListEntityKind.Album -> listOf(
            MobileHeroAction(
                icon = if (entityMeta.isLiked) YaIconId.Liked else YaIconId.Like,
                label = if (album != null && album.likes > 0L) Fmt.groupDigits(album.likes) else strings.like,
                active = entityMeta.isLiked,
                activeTint = Color(0xFFFF3B30),
                enabled = album != null,
                onClick = { album?.let(store::toggleLikeAlbum) },
            ),
            mobileDownloadAction,
            MobileHeroAction(
                icon = YaIconId.Trailer,
                label = strings.trailer,
                onClick = actions.onPlayTrailer,
            ),
            MobileHeroAction(
                icon = YaIconId.Play,
                label = strings.listen,
                primary = true,
                enabled = listenEnabled,
                onClick = actions.onPlayFiltered,
            ),
        )
        ListEntityKind.Playlist -> listOf(
            MobileHeroAction(
                icon = if (entityMeta.isLiked) YaIconId.Liked else YaIconId.Like,
                label = page.playlist?.likes?.takeIf { it > 0L }?.let(Fmt::groupDigits) ?: strings.like,
                active = entityMeta.isLiked,
                activeTint = Color(0xFFFF3B30),
                enabled = page.playlist != null,
                onClick = { page.playlist?.let(store::toggleLikePlaylist) },
            ),
            mobileDownloadAction,
            MobileHeroAction(
                icon = YaIconId.Trailer,
                label = strings.trailer,
                onClick = actions.onPlayTrailer,
            ),
            MobileHeroAction(
                icon = YaIconId.Play,
                label = strings.listen,
                primary = true,
                enabled = listenEnabled,
                onClick = actions.onPlayFiltered,
            ),
        )
        else -> buildList {
            if (isArtistList && artistTracksId.isNotBlank()) {
                add(
                    MobileHeroAction(
                        icon = if (entityMeta.isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                        label = if (entityMeta.isPinned) strings.unpin else strings.pin,
                        active = entityMeta.isPinned,
                        onClick = { store.togglePin(entityMeta.pinTarget) },
                    ),
                )
            }
            add(
                MobileHeroAction(
                    icon = YaIconId.Play,
                    label = strings.listen,
                    primary = true,
                    enabled = listenEnabled,
                    onClick = actions.onPlayFiltered,
                ),
            )
        }
    }

    val heroEndBg = if (heroTheme.hasDarkHero && !isDark) {
        heroTheme.headerTint.copy(alpha = 0.90f)
    } else {
        colors.backgroundColorPrimaryEnabledContent
    }
    val heroMidBg = if (heroTheme.hasDarkHero && !isDark) {
        heroTheme.headerTint.copy(alpha = 0.95f)
    } else {
        heroTheme.headerTint.copy(alpha = 0.30f)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to heroTheme.headerTint,
                    0.72f to heroMidBg,
                    1.0f to heroEndBg,
                ),
            )
            .padding(top = topOverlay + 14.dp, start = 20.dp, end = 20.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isArtistList) {
            val artistCoverUrl = page.covers.firstOrNull { it.isNotBlank() }
            CoverImage(
                url = artistCoverUrl,
                size = 196.dp,
                round = true,
                requestPx = 400,
                modifier = if (!artistCoverUrl.isNullOrBlank()) {
                    Modifier
                        .clip(CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            store.openImageViewer(artistCoverUrl, page.title, round = true)
                        }
                } else {
                    Modifier
                },
            )
        } else {
            val collageCoverUrl = page.covers.firstOrNull { it.isNotBlank() } ?: page.album?.cover
            PlaylistCollage(
                covers = page.covers,
                size = 206.dp,
                cornerRadius = 14.dp,
                requestPx = 400,
                modifier = if (!collageCoverUrl.isNullOrBlank()) {
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            store.openImageViewer(collageCoverUrl, page.title)
                        }
                } else {
                    Modifier
                },
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = page.title.ifEmpty { strings.trackListFallback },
            fontFamily = typo.headlineFontFamily,
            color = heroTitleColor,
            fontSize = typo.fontSizeHeadlineM,
            lineHeight = typo.fontLineHeightHeadlineM,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val hasAlbumArtists = album != null && (album.artists.isNotBlank() || album.artistList.isNotEmpty())
        if (mobileSubtitle.isNotBlank() || hasAlbumArtists) {
            Spacer(Modifier.height(6.dp))
            if (album != null) {
                AlbumArtistSubtitle(
                    album = album,
                    subtitle = mobileSubtitle,
                    color = heroSubColor,
                    textAlign = TextAlign.Center,
                    onOpenArtist = { store.navigate(AppRoute.Artist(it)) },
                )
            } else {
                Text(
                    text = mobileSubtitle,
                    color = heroSubColor,
                    fontSize = typo.fontSizeLabelM,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        MobileHeroActionBar(
            actions = mobileActions,
            onDarkHero = heroTheme.hasDarkHero,
            accent = heroTheme.entityAccent,
        )
    }
}

@Composable
private fun ListPageDesktopHeader(
    state: AppUiState,
    page: ListPageUiState,
    store: AppStore,
    isLikes: Boolean,
    isOwnLikes: Boolean,
    isAlbum: Boolean,
    isArtistTracks: Boolean,
    isArtistFamiliar: Boolean,
    isArtistList: Boolean,
    artistTracksId: String,
    heroTheme: ListPageHeroTheme,
    entityMeta: ListPageEntityMeta,
    downloadState: ListPageDownloadState,
    actions: ListPageActionHandlers,
    listenEnabled: Boolean,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val coverSize = 204.dp
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (isLikes) {
            val likesCoverUrl = page.covers.firstOrNull { it.isNotBlank() } ?: state.resolvedLikesCover
            LikesCover(
                url = likesCoverUrl,
                size = coverSize,
                cornerRadius = 12.dp,
                requestPx = 400,
                modifier = if (!likesCoverUrl.isNullOrBlank()) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            store.openImageViewer(likesCoverUrl, page.title.ifEmpty { strings.likesTitle })
                        }
                } else {
                    Modifier
                },
            )
        } else if (isArtistList) {
            val artistCoverUrl = page.covers.firstOrNull { it.isNotBlank() }
            CoverImage(
                url = artistCoverUrl,
                size = coverSize,
                round = true,
                requestPx = 400,
                modifier = if (!artistCoverUrl.isNullOrBlank()) {
                    Modifier
                        .clip(CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            store.openImageViewer(artistCoverUrl, page.title, round = true)
                        }
                } else {
                    Modifier
                },
            )
        } else {
            val collageCoverUrl = page.covers.firstOrNull { it.isNotBlank() } ?: page.album?.cover
            PlaylistCollage(
                covers = page.covers,
                size = coverSize,
                cornerRadius = 12.dp,
                requestPx = 400,
                modifier = if (!collageCoverUrl.isNullOrBlank()) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            store.openImageViewer(collageCoverUrl, page.title)
                        }
                } else {
                    Modifier
                },
            )
        }
        Spacer(Modifier.width(24.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = when {
                    isArtistFamiliar -> strings.familiarToYou
                    isArtistTracks -> strings.popularTracks
                    isAlbum -> strings.album
                    else -> strings.playlist
                },
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelM,
                lineHeight = typo.fontLineHeightLabelM,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = page.title.ifEmpty { strings.trackListFallback },
                fontFamily = typo.headlineFontFamily,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeHeadlineXxl,
                lineHeight = typo.fontLineHeightHeadlineXxl,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val resolvedSubtitle = page.subtitle.ifEmpty {
                if (isLikes) state.accountName else page.album?.let { album ->
                    album.artists.ifBlank { album.artistList.joinToString(", ") { it.name } }
                }.orEmpty()
            }
            if (resolvedSubtitle.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                val album = page.album
                if (album != null) {
                    AlbumArtistSubtitle(
                        album = album,
                        subtitle = resolvedSubtitle,
                        color = colors.controlsColorPrimaryTextEnabled,
                        onOpenArtist = { store.navigate(AppRoute.Artist(it)) },
                    )
                } else {
                    Text(
                        text = resolvedSubtitle,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelM,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val modifiedLabel = if (!isOwnLikes && page.playlist != null) {
                Fmt.playlistModifiedLabel(page.playlist.modified)
            } else {
                ""
            }
            if (modifiedLabel.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = modifiedLabel,
                    color = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.72f),
                    fontSize = typo.fontSizeLabelS,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
            CompositionLocalProvider(LocalYaWaveTheme provides heroTheme.buttonTheme) {
                DesktopEntityActionButtons(
                    page = page,
                    store = store,
                    isArtistTracks = isArtistTracks,
                    artistTracksId = artistTracksId,
                    entityMeta = entityMeta,
                    downloadState = downloadState,
                    actions = actions,
                    listenEnabled = listenEnabled,
                )
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun DesktopEntityActionButtons(
    page: ListPageUiState,
    store: AppStore,
    isArtistTracks: Boolean,
    artistTracksId: String,
    entityMeta: ListPageEntityMeta,
    downloadState: ListPageDownloadState,
    actions: ListPageActionHandlers,
    listenEnabled: Boolean,
) {
    val strings = LocalStrings.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YaPillButton(
            text = strings.listen,
            icon = YaIconId.PlaySmall,
            primary = true,
            enabled = listenEnabled,
            onClick = actions.onPlayFiltered,
        )
        when (entityMeta.entityKind) {
            ListEntityKind.Likes -> {
                YaCircleButton(
                    icon = if (entityMeta.isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                    onClick = { store.togglePin(entityMeta.pinTarget) },
                    contentDescription = if (entityMeta.isPinned) strings.unpin else strings.pin,
                )
                ListPageDesktopMoreButton(
                    kind = ListEntityKind.Likes,
                    page = page,
                    entityMeta = entityMeta,
                    actions = actions,
                    store = store,
                )
                DesktopDownloadActionButton(
                    isDownloading = downloadState.isDownloading,
                    isDownloaded = downloadState.isDownloaded,
                    progress = downloadState.progress,
                    downloadContentDescription = strings.download,
                    onDownload = actions.onDownload,
                    onCancel = actions.onCancelDownload,
                )
            }

            ListEntityKind.Playlist -> {
                YaPillButton(
                    text = strings.trailer,
                    icon = YaIconId.TrailerSmall,
                    primary = false,
                    onClick = actions.onPlayTrailer,
                )
                YaCircleButton(
                    icon = if (entityMeta.isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                    onClick = { page.playlist?.let(store::toggleLikePlaylist) },
                    enabled = page.playlist != null,
                    contentDescription = if (entityMeta.isLiked) strings.removeFromCollection else strings.like,
                )
                YaCircleButton(
                    icon = if (entityMeta.isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                    onClick = { store.togglePin(entityMeta.pinTarget) },
                    contentDescription = if (entityMeta.isPinned) strings.unpin else strings.pin,
                )
                ListPageDesktopMoreButton(
                    kind = ListEntityKind.Playlist,
                    page = page,
                    entityMeta = entityMeta,
                    actions = actions,
                    store = store,
                )
                DesktopDownloadActionButton(
                    isDownloading = downloadState.isDownloading,
                    isDownloaded = downloadState.isDownloaded,
                    progress = downloadState.progress,
                    downloadContentDescription = strings.download,
                    onDownload = actions.onDownload,
                    onCancel = actions.onCancelDownload,
                )
            }

            ListEntityKind.Album -> {
                val album = page.album
                if (album != null) {
                    YaPillButton(
                        text = Fmt.groupDigits(album.likes),
                        icon = if (entityMeta.isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                        primary = false,
                        onClick = { store.toggleLikeAlbum(album) },
                    )
                }
                YaCircleButton(
                    icon = if (entityMeta.isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                    onClick = { store.togglePin(entityMeta.pinTarget) },
                    contentDescription = if (entityMeta.isPinned) strings.unpin else strings.pin,
                )
                ListPageDesktopMoreButton(
                    kind = ListEntityKind.Album,
                    page = page,
                    entityMeta = entityMeta,
                    actions = actions,
                    store = store,
                )
                DesktopDownloadActionButton(
                    isDownloading = downloadState.isDownloading,
                    isDownloaded = downloadState.isDownloaded,
                    progress = downloadState.progress,
                    downloadContentDescription = strings.download,
                    onDownload = actions.onDownload,
                    onCancel = actions.onCancelDownload,
                )
            }

            null -> {
                if (page.target == "offline" && page.tracks.isNotEmpty()) {
                    YaPillButton(
                        text = strings.offlineClearAll,
                        icon = YaIconId.BucketSmall,
                        primary = false,
                        onClick = store::clearOfflineDownloads,
                    )
                } else if (isArtistTracks && artistTracksId.isNotBlank()) {
                    YaCircleButton(
                        icon = if (entityMeta.isPinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                        onClick = { store.togglePin(entityMeta.pinTarget) },
                        contentDescription = if (entityMeta.isPinned) strings.unpin else strings.pin,
                    )
                }
            }
        }
    }
}

@Composable
private fun ListPageDesktopMoreButton(
    kind: ListEntityKind,
    page: ListPageUiState,
    entityMeta: ListPageEntityMeta,
    actions: ListPageActionHandlers,
    store: AppStore,
) {
    val strings = LocalStrings.current
    var menuOpen by remember(page.target) { mutableStateOf(false) }
    val isPlaylist = kind == ListEntityKind.Playlist
    Box {
        YaCircleButton(
            icon = YaIconId.MoreSmall,
            onClick = { menuOpen = !menuOpen },
            contentDescription = strings.more,
        )
        ListEntityDropdownMenu(
            kind = kind,
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            isPinned = entityMeta.isPinned,
            isLiked = if (kind == ListEntityKind.Likes) false else entityMeta.isLiked,
            isOwnPlaylist = isPlaylist && page.isOwnPlaylist && page.playlist != null && page.playlist.kind != "3",
            hasDescription = isPlaylist && !page.playlist?.description.isNullOrBlank(),
            ownPlaylists = entityMeta.ownPlaylists,
            shareLink = entityMeta.shareLink,
            shareHtml = entityMeta.shareHtml,
            onTogglePin = { store.togglePin(entityMeta.pinTarget) },
            onToggleLike = {
                when (kind) {
                    ListEntityKind.Playlist -> page.playlist?.let(store::toggleLikePlaylist)
                    ListEntityKind.Album -> page.album?.let(store::toggleLikeAlbum)
                    ListEntityKind.Likes -> Unit
                }
            },
            onPlayTrailer = if (kind == ListEntityKind.Likes) ({}) else actions.onPlayTrailer,
            onStartWave = actions.onStartWave,
            onAddToPlaylist = { targetPl -> store.addTracksToPlaylist(page.tracks, targetPl) },
            onCreatePlaylist = { store.openModal(ActiveModal.CreatePlaylist) },
            onDownload = actions.onDownload,
            onCopyLink = actions.onCopyLink,
            onCopyHtml = actions.onCopyHtml,
            onEditTitle = {
                if (isPlaylist) {
                    page.playlist?.let { store.openModal(ActiveModal.EditPlaylist(it)) }
                }
            },
            onEditDescription = {
                if (isPlaylist) {
                    page.playlist?.let { store.openModal(ActiveModal.EditPlaylist(it)) }
                }
            },
            onEditCover = {
                if (isPlaylist) {
                    store.showToast(strings.changeCoverUnavailable)
                }
            },
            onDeletePlaylist = {
                if (isPlaylist) {
                    page.playlist?.let { store.deleteUserPlaylist(it.uid, it.kind) }
                }
            },
        )
    }
}

private fun LazyListScope.listPageBodyItems(
    page: ListPageUiState,
    visibleTracks: List<Track>,
    filtered: List<Track>,
    hasMultipleDisks: Boolean,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    isAlbum: Boolean,
    isArtistTracks: Boolean,
    strings: AppStrings,
) {
    if (page.loading) {
        item(key = "list_loading", contentType = "loading") {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                YaSpinner(color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled)
            }
        }
    } else if (page.error != null) {
        item(key = "list_error", contentType = "error") {
            Text(
                text = page.error,
                color = YaWaveTheme.colors.messageColorErrorTextEnabled,
                modifier = Modifier.padding(horizontal = if (narrow) 16.dp else 0.dp),
            )
        }
    } else if (visibleTracks.isNotEmpty() && filtered.isEmpty()) {
        item(key = "list_empty", contentType = "empty") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (narrow) 24.dp else 0.dp, vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = strings.searchNothingFound,
                    color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
                    fontSize = YaWaveTheme.typography.fontSizeLabelM,
                    textAlign = TextAlign.Center,
                )
            }
        }
    } else {
        val rowPadModifier = if (narrow) Modifier.padding(horizontal = 12.dp) else Modifier
        itemsIndexed(
            items = filtered,
            key = { idx, t -> "${t.id}_$idx" },
            contentType = { _, _ -> "track_row" },
        ) { idx, track ->
            val prevDisk = if (idx > 0) filtered[idx - 1].disk else null
            val showDiskHeader = hasMultipleDisks && track.disk != null && track.disk != prevDisk
            if (isAlbum) {
                Column(modifier = Modifier.fillMaxWidth().then(rowPadModifier)) {
                    if (showDiskHeader) {
                        Text(
                            text = strings.diskHeader(track.disk),
                            color = YaWaveTheme.colors.controlsColorPrimaryTextEnabled,
                            fontSize = YaWaveTheme.typography.fontSizeLabelS,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 8.dp),
                        )
                    }
                    AlbumTrackRow(
                        number = idx + 1,
                        track = track,
                        isCurrent = state.player.currentTrack?.id == track.id,
                        isPlaying = state.player.isPlaying,
                        isLiked = track.id in state.likedTrackIds,
                        onPlay = {
                            store.playOrToggleQueueTrack(
                                tracks = filtered,
                                startIndex = idx,
                                sourceTitle = page.title,
                                sourceHeader = strings.album,
                                sourceTarget = page.target,
                            )
                        },
                        onLike = { store.toggleLike(track) },
                        onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                    )
                }
            } else {
                TrackRow(
                    track = track,
                    isCurrent = state.player.currentTrack?.id == track.id,
                    isPlaying = state.player.isPlaying,
                    isLiked = track.id in state.likedTrackIds,
                    isDisliked = track.id in state.dislikedTrackIds,
                    compact = narrow,
                    modifier = rowPadModifier,
                    onPlay = {
                        store.playOrToggleQueueTrack(
                            tracks = filtered,
                            startIndex = idx,
                            sourceTitle = page.title,
                            sourceHeader = if (isArtistTracks) strings.popularTracks else strings.playlist,
                            sourceTarget = page.target,
                        )
                    },
                    onLike = { store.toggleLike(track) },
                    onDislike = { store.toggleDislike(track) },
                    onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                    onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                )
            }
        }
    }
}

private fun playListPageTrailer(
    page: ListPageUiState,
    entityKind: ListEntityKind?,
    narrow: Boolean,
    store: AppStore,
    strings: AppStrings,
) {
    val path = when (entityKind) {
        ListEntityKind.Album -> page.album?.id?.let { "albums/$it" }
        ListEntityKind.Playlist -> {
            val pl = page.playlist
            if (pl != null && pl.uid.isNotBlank() && pl.kind.isNotBlank()) {
                "users/${pl.uid}/playlists/${pl.kind}"
            } else {
                val parts = page.target.removePrefix("playlist:").split(":")
                if (parts.size >= 2) "users/${parts[0]}/playlists/${parts[1]}" else null
            }
        }
        else -> null
    }
    if (path != null) {
        if (narrow) {
            val trailerHeader = when {
                path.startsWith("albums/") -> strings.trailerAlbum
                path.startsWith("artists/") -> strings.trailerArtist
                else -> strings.trailerPlaylist
            }
            store.openMobileTrailer(
                path = path,
                headerTitle = trailerHeader,
                entityTitle = page.title,
                coverUrl = page.covers.firstOrNull { it.isNotBlank() },
                fullTracks = page.tracks,
                fullSourceTitle = page.title,
                fullSourceHeader = page.subtitle,
            )
        } else {
            store.playTrailer(path, page.title.ifBlank { strings.trailer })
        }
    } else {
        store.showToast(strings.trailerUnavailable)
    }
}

private fun startListPageWave(
    page: ListPageUiState,
    entityKind: ListEntityKind?,
    store: AppStore,
    strings: AppStrings,
) {
    val seed = when (entityKind) {
        ListEntityKind.Likes -> "user:onyourwave"
        ListEntityKind.Album -> "album:${page.album?.id ?: page.target.removePrefix("album:")}"
        ListEntityKind.Playlist -> page.playlist?.seed()
            ?: "playlist:${page.target.removePrefix("playlist:").replace(':', '_')}"
        null -> "user:onyourwave"
    }
    val header = when (entityKind) {
        ListEntityKind.Album -> strings.myWaveByAlbum
        ListEntityKind.Playlist -> strings.myWaveByPlaylist
        else -> strings.myWave
    }
    store.playWave(
        seedOverride = listOf(seed),
        titleOverride = page.title.ifBlank { null },
        headerOverride = header,
    )
    store.navigate(AppRoute.Wave)
}

private fun downloadListPage(
    page: ListPageUiState,
    uid: String,
    isLikes: Boolean,
    isOwnLikes: Boolean,
    store: AppStore,
    strings: AppStrings,
) {
    val playlistMeta = if (isLikes || page.playlist != null || page.target.startsWith("playlist:")) {
        val pl = page.playlist
        val plUid = pl?.uid?.takeIf { it.isNotBlank() }
            ?: page.target.removePrefix("playlist:").substringBefore(':').takeIf { page.target.startsWith("playlist:") }
            ?: uid
        val plKind = pl?.kind?.takeIf { it.isNotBlank() }
            ?: page.target.removePrefix("playlist:").substringAfter(':', "").takeIf { page.target.startsWith("playlist:") }
            ?: if (isLikes) "3" else ""
        val target = if (isLikes && isOwnLikes) "likes" else page.target
        val cover = page.covers.firstOrNull { it.isNotBlank() }
            ?: page.tracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
            ?: ""
        val isCreatedByUser = isOwnLikes || page.isOwnPlaylist || (plUid.isNotBlank() && plUid == uid && pl?.generated != true)
        OfflinePlaylistMeta(
            target = target,
            title = page.title.ifBlank { if (isLikes) strings.likesTitle else strings.playlist },
            owner = pl?.owner.orEmpty(),
            uid = plUid,
            kind = plKind,
            cover = cover,
            isLikes = isOwnLikes,
            isCreatedByUser = isCreatedByUser,
            trackIds = page.tracks.map { it.id },
        )
    } else {
        null
    }
    val albumMeta = page.album?.let { alb ->
        val cover = alb.cover?.takeIf { it.isNotBlank() }
            ?: page.covers.firstOrNull { it.isNotBlank() }
            ?: page.tracks.firstNotNullOfOrNull { it.cover?.takeIf { c -> c.isNotBlank() } }
            ?: ""
        OfflineAlbumMeta(
            id = alb.id,
            title = alb.title.ifBlank { page.title },
            artists = alb.artists,
            year = alb.year,
            cover = cover,
            trackIds = page.tracks.map { it.id },
        )
    }
    store.downloadTracks(
        tracks = page.tracks,
        playlistMeta = playlistMeta,
        albumMeta = albumMeta,
    )
}
