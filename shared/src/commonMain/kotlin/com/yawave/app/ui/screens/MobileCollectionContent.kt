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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LikesCover
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

private val MobileActiveTrackDotColor = Color(0xFFFFDB4D)

/**
 * Mobile Collection content ported from `new-mobile-layout`:
 * 1. "Мне нравится >" (84dp heart cover + count) + 3 preview liked tracks
 * 2. "Любимые исполнители >" (140dp circular artist cards with rank & minutes)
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
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(top = topOverlay, bottom = bottomOverlay, start = 24.dp, end = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = col.error,
                color = colors.controlsColorPrimaryTextEnabled,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    val likesPreview = data?.likesPreview.orEmpty().take(3)
    val likesCoverUrl = state.resolvedLikesCover ?: data?.likesCover?.takeIf { it.isNotBlank() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topOverlay + 8.dp, bottom = bottomOverlay + 20.dp),
    ) {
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

        // 3 recent liked tracks right below "Мне нравится"
        if (likesPreview.isNotEmpty()) {
            items(likesPreview.size, key = { "lp_${likesPreview[it].id}_$it" }) { idx ->
                val track = likesPreview[idx]
                MobileCollectionTrackLine(
                    track = track,
                    isCurrent = state.player.currentTrack?.id == track.id,
                    onClick = {
                        store.playOrToggleQueueTrack(
                            tracks = likesPreview,
                            startIndex = idx,
                            sourceTitle = strings.likesTitle,
                            sourceTarget = "likes",
                        )
                    },
                    onOpenTrackMenu = { store.openModal(ActiveModal.TrackMenu(track)) },
                )
            }
        }

        // 2. "Любимые исполнители >"
        val minUnit = if (strings.langCode.equals("en", ignoreCase = true)) "min" else "мин"
        val artistCards = data?.topArtists.orEmpty().map { top ->
            val ar = top.artist
            val minutes = (top.seconds / 60L).coerceAtLeast(1L)
            val rankSub = if (top.position > 0 && top.seconds > 0L) {
                "${top.position} · $minutes $minUnit"
            } else {
                ""
            }
            Card(
                title = ar.name,
                subtitle = rankSub,
                covers = listOfNotNull(ar.cover),
                round = true,
                target = ApiTarget.artist(ar.id),
                kind = "artist",
            )
        }
        if (artistCards.isNotEmpty()) {
            item(key = "artists_row") {
                Spacer(Modifier.height(6.dp))
                MobileCollectionSectionHeading(
                    title = strings.favoriteArtists,
                    hasMore = true,
                    onMoreClick = { store.navigate(AppRoute.Artists) },
                )
                MobileCollectionCardsRow(
                    cards = artistCards,
                    cardSize = 140.dp,
                    forceRound = true,
                    centerText = true,
                    onCardClick = { store.openTarget(it.target, it.title) },
                )
                Spacer(Modifier.height(10.dp))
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
                        onClick = { store.navigate(AppRoute.Landing("clips", strings.clipsTitle)) },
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
                        onClick = { store.navigate(AppRoute.NonMusic) },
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
private fun MobileCollectionCardsRow(
    cards: List<Card>,
    cardSize: Dp = 140.dp,
    forceRound: Boolean = false,
    centerText: Boolean = false,
    onCardClick: (Card) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(cards, key = { idx, c -> "${c.target}_$idx" }) { _, card ->
            val isRound = forceRound || card.round
            val alignCenter = centerText || isRound
            Column(
                modifier = Modifier
                    .width(cardSize)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onCardClick(card) },
                horizontalAlignment = if (alignCenter) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                CoverImage(
                    url = card.covers.firstOrNull(),
                    size = cardSize,
                    round = isRound,
                    cornerRadius = 8.dp,
                    requestPx = 300,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = card.title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (alignCenter) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (card.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = card.subtitle,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (alignCenter) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MobileCollectionTrackLine(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onOpenTrackMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val strings = LocalStrings.current
    val menuCallbacks = LocalTrackMenuCallbacks.current
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .background(if (isCurrent) colors.controlsColorSecondaryDefaultHovered else Color.Transparent)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(52.dp)) {
            CoverImage(
                url = track.cover,
                size = 52.dp,
                cornerRadius = 6.dp,
                requestPx = 200,
            )
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(MobileActiveTrackDotColor),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = track.title,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    ExplicitMark(tint = colors.controlsColorPrimaryTextEnabled)
                }
            }
            val subtitle = track.artists
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable {
                    if (menuCallbacks != null) {
                        menuExpanded = true
                    } else {
                        onOpenTrackMenu()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(
                icon = YaIconId.More,
                size = 22.dp,
                tint = colors.controlsColorPrimaryTextEnabled,
                contentDescription = strings.more,
            )
            if (menuCallbacks != null) {
                TrackDropdownMenu(
                    track = track,
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    callbacks = menuCallbacks,
                )
            }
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
