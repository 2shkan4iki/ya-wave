package com.yawave.app.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.MobileTrackColumnsGrid
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.OfflineSection
import com.yawave.app.ui.theme.YaWaveTheme

/**
 * Mobile Collection content:
 * 1. "Мне нравится >" (84dp heart cover + count) + 3x4 horizontal track grid (up to 12 tracks)
 * 2. "Любимые исполнители >" (Shelf with circular avatars, rank badge, and listen time)
 * 3. "Ещё у вас в Коллекции" (6 tiles in 2 columns: Плейлисты, Альбомы, Клипы, Книги, Подкасты, Детям)
 * 4. "Ваши дизлайки >"
 *
 * Top bar is provided by [com.yawave.app.ui.shell.AppShell] / [com.yawave.app.ui.shell.MobileTopBar].
 */
@Composable
fun MobileCollectionContent(
    state: AppUiState,
    store: AppStore,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val strings = LocalStrings.current
    val topOverlay = LocalMobileTopOverlayPadding.current
    val bottomOverlay = LocalMobileBottomOverlayPadding.current
    val col = state.collection
    val data = col.data

    LaunchedEffect(Unit) {
        if (col.data == null && !col.loading) {
            store.loadCollection()
        }
    }

    if (col.loading && data == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(top = topOverlay, bottom = bottomOverlay),
            contentAlignment = Alignment.Center,
        ) {
            YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
        }
        return
    }

    if (data == null && col.error != null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(top = topOverlay + 16.dp, bottom = bottomOverlay, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.controlsColorSecondaryDefaultEnabled)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { store.navigate(AppRoute.Offline(OfflineSection.Hub)) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.DownloadSmall,
                        size = 20.dp,
                        tint = colors.controlsColorPrimaryDefaultEnabled,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.offlineHubTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = store.formatOfflineSubtitle(state.downloadedTracks.size, state.offlineSizeBytes),
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                YaIcon(
                    icon = YaIconId.ArrowRightSmall,
                    size = 18.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                )
            }
            Text(
                text = col.error,
                color = colors.controlsColorPrimaryTextEnabled,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    val likesPreview = data?.likesPreview.orEmpty().take(12)
    val likesCoverUrl = state.resolvedLikesCover ?: data?.likesCover?.takeIf { it.isNotBlank() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topOverlay + 8.dp, bottom = bottomOverlay + 20.dp),
    ) {
        // 0. Offline downloaded tracks row
        item(key = "offline_downloads_mobile") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.controlsColorSecondaryDefaultEnabled)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { store.navigate(AppRoute.Offline(OfflineSection.Hub)) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.DownloadSmall,
                        size = 18.dp,
                        tint = colors.controlsColorPrimaryDefaultEnabled,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.offlineHubTitle,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = store.formatOfflineSubtitle(state.downloadedTracks.size, state.offlineSizeBytes),
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                YaIcon(
                    icon = YaIconId.ArrowRightSmall,
                    size = 18.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                )
            }
        }

        // 1. "Мне нравится >" header
        item(key = "likes_head") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { store.openTarget("likes", strings.likesTitle) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LikesCover(
                    url = likesCoverUrl,
                    size = 84.dp,
                    cornerRadius = 12.dp,
                    requestPx = 240,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = strings.likesTitle,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontFamily = typo.headlineFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 26.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        YaIcon(
                            icon = YaIconId.ArrowRight,
                            size = 20.dp,
                            tint = colors.controlsColorPrimaryTextEnabledVariant,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    val likesCount = data?.likesCount ?: state.likedTrackIds.size.toLong()
                    Text(
                        text = strings.tracksCount(likesCount.toInt()),
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 15.sp,
                    )
                }
            }
        }

        // Liked tracks grid (3 rows x 4 columns, up to 12 tracks)
        if (likesPreview.isNotEmpty()) {
            item(key = "likes_grid") {
                Spacer(Modifier.height(4.dp))
                MobileTrackColumnsGrid(
                    tracks = likesPreview,
                    rowsPerColumn = 3,
                    maxColumns = 4,
                ) { idx, track ->
                    TrackRow(
                        track = track,
                        isCurrent = state.player.currentTrack?.id == track.id,
                        isPlaying = state.player.isPlaying,
                        isLiked = track.id in state.likedTrackIds,
                        compact = true,
                        onPlay = {
                            store.playOrToggleQueueTrack(
                                tracks = likesPreview,
                                startIndex = idx,
                                sourceTitle = strings.likesTitle,
                                sourceTarget = "likes",
                            )
                        },
                        onLike = { store.toggleLike(track) },
                        onMore = { store.openModal(ActiveModal.TrackMenu(track)) },
                        onArtistClick = { store.navigate(AppRoute.Artist(it)) },
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
        }

        // 2. "Любимые исполнители >"
        val topArtists = data?.topArtists.orEmpty()
        if (topArtists.isNotEmpty()) {
            item(key = "artists_row") {
                Spacer(Modifier.height(14.dp))
                FavoriteArtistsShelf(
                    topArtists = topArtists,
                    store = store,
                )
                Spacer(Modifier.height(14.dp))
            }
        }

        // 3. "Ещё у вас в Коллекции" 6 tiles
        item(key = "more_in_collection") {
            val playlists = data?.playlistTabs?.firstOrNull()?.second.orEmpty()
            val albums = data?.albumTabs?.firstOrNull()?.second.orEmpty()

            MobileCollectionSectionHeading(title = strings.moreInCollection)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CollectionTileItem(
                        title = strings.playlists,
                        subtitle = strings.likesTitle,
                        icon = YaIconId.NavCollection,
                        coverUrl = likesCoverUrl ?: playlists.firstOrNull()?.covers?.firstOrNull(),
                        isLikesCover = true,
                        onClick = {
                            store.openCollectionSection(
                                block = "playlists-liked-and-playlists-created",
                                title = strings.playlists,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CollectionTileItem(
                        title = strings.albums,
                        subtitle = "",
                        icon = YaIconId.Album,
                        coverUrl = albums.firstOrNull()?.cover,
                        onClick = {
                            store.openCollectionSection(
                                block = "albums-liked-and-albums-presaved",
                                title = strings.albums,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CollectionTileItem(
                        title = strings.clipsTitle,
                        subtitle = "",
                        icon = YaIconId.Trailer,
                        coverUrl = null,
                        onClick = { store.openTarget("liked-clips", strings.clipsTitle) },
                        modifier = Modifier.weight(1f),
                    )
                    CollectionTileItem(
                        title = strings.booksTitle,
                        subtitle = "",
                        icon = YaIconId.NavNonMusic,
                        coverUrl = null,
                        onClick = { store.navigate(AppRoute.NonMusic) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CollectionTileItem(
                        title = strings.podcastsTitle,
                        subtitle = "",
                        icon = YaIconId.Vibe,
                        coverUrl = null,
                        onClick = { store.openNonMusicPodcasts() },
                        modifier = Modifier.weight(1f),
                    )
                    CollectionTileItem(
                        title = strings.kidsTitle,
                        subtitle = "",
                        icon = YaIconId.Note,
                        coverUrl = null,
                        onClick = { store.navigate(AppRoute.Landing("kids", strings.kidsTitle)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 4. "Ваши дизлайки >"
        item(key = "dislikes_link") {
            Spacer(Modifier.height(10.dp))
            MobileCollectionSectionHeading(
                title = strings.yourDislikes,
                hasMore = true,
                onMoreClick = { store.openTarget("dislikes", strings.dislikesTitle) },
            )
        }
    }
}

@Composable
private fun MobileCollectionSectionHeading(
    title: String,
    hasMore: Boolean = false,
    onMoreClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (hasMore && onMoreClick != null) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onMoreClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontFamily = typo.headlineFontFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (hasMore && onMoreClick != null) {
            Spacer(Modifier.width(4.dp))
            YaIcon(
                icon = YaIconId.ArrowRight,
                size = 20.dp,
                tint = colors.controlsColorPrimaryTextEnabledVariant,
            )
        }
    }
}

@Composable
private fun CollectionTileItem(
    title: String,
    subtitle: String,
    icon: YaIconId,
    coverUrl: String?,
    isLikesCover: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    Row(
        modifier = modifier
            .height(78.dp)
            .clip(RoundedCornerShape(12.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.controlsColorSecondaryDefaultEnabled),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isLikesCover -> LikesCover(
                    url = coverUrl,
                    size = 72.dp,
                    cornerRadius = 12.dp,
                    requestPx = 200,
                )
                !coverUrl.isNullOrBlank() -> CoverImage(
                    url = coverUrl,
                    size = 72.dp,
                    cornerRadius = 12.dp,
                    requestPx = 200,
                )
                else -> YaIcon(
                    icon = icon,
                    size = 30.dp,
                    tint = colors.controlsColorPrimaryTextEnabledVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
