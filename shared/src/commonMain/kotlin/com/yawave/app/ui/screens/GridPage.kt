package com.yawave.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Card
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.PodcastBookCardMenuItems
import com.yawave.app.ui.components.formatPlaylistSubtitle
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.isNonMusicAlbumCard
import com.yawave.app.ui.components.resolvePlaylistAuthor
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.rememberRestorableLazyGridState
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState

@Composable
fun GridPage(
    title: String,
    cards: List<Card>,
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp
    val gridTarget = (state.route as? AppRoute.Grid)?.target?.takeIf { it.isNotBlank() } ?: title
    val gridState = rememberRestorableLazyGridState("grid:$gridTarget")

    Column(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (narrow) {
                    Modifier.padding(start = 16.dp, end = 16.dp, top = topOverlay + 12.dp)
                } else {
                    Modifier.padding(24.dp)
                },
            ),
    ) {
        if (!narrow) {
            NavArrows(
                canBack = state.canBack,
                canForward = state.canForward,
                onBack = store::back,
                onForward = store::forward,
                title = title,
                showBack = true,
            )
            Spacer(Modifier.height(20.dp))
        }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = if (narrow) 156.dp else 204.dp),
            contentPadding = PaddingValues(bottom = if (narrow) bottomOverlay + 24.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 24.dp),
        ) {
            items(cards) { card ->
                val isLikesCard = isLikesTarget(card.target)
                val isPlaylistCard = card.target.startsWith("playlist:") || isLikesCard
                val isNonMusicAlbum = isNonMusicAlbumCard(card.target, card.kind)
                val albumId = if (isNonMusicAlbum) card.target.removePrefix("album:") else ""
                val isAlbumLiked = isNonMusicAlbum && albumId in state.likedAlbumIds
                val isPinned = (isPlaylistCard || isNonMusicAlbum) && state.isTargetPinned(card.target)
                val resolvedSubtitle = if (isPlaylistCard) {
                    val author = resolvePlaylistAuthor(
                        owner = card.subtitle,
                        target = card.target,
                        currentUid = state.uid,
                        accountName = state.accountName,
                        accountLogin = state.accountLogin,
                    )
                    formatPlaylistSubtitle(
                        author = author,
                        tracksLabel = card.lines.second,
                    ).ifEmpty { card.year }
                } else {
                    card.subtitle.ifEmpty { card.year }
                }
                CardTile(
                    title = card.title,
                    subtitle = resolvedSubtitle,
                    subtitleMaxLines = if (isPlaylistCard) 2 else 1,
                    covers = if (isLikesCard) {
                        listOfNotNull(card.covers.firstOrNull { it.isNotBlank() } ?: state.resolvedLikesCover)
                    } else {
                        card.covers
                    },
                    round = card.round,
                    explicit = card.explicit,
                    isLikes = isLikesCard,
                    isPinned = isPinned,
                    isLiked = isAlbumLiked,
                    cardWidth = 204.dp,
                    onClick = { store.openTarget(card.target, card.title) },
                    onPlay = when {
                        isPlaylistCard || isNonMusicAlbum -> {
                            { store.playTarget(card.target, card.title) }
                        }
                        card.round && card.target.startsWith("artist:") -> {
                            { store.playArtist(card.target.removePrefix("artist:"), card.title) }
                        }
                        else -> null
                    },
                    onWave = if (isPlaylistCard) {
                        { store.startPlaylistWave(card.target, card.title) }
                    } else {
                        null
                    },
                    onPin = if (isPlaylistCard || isNonMusicAlbum) {
                        { store.togglePin(card.target) }
                    } else {
                        null
                    },
                    onLike = if (isNonMusicAlbum) {
                        {
                            store.toggleLikeAlbum(
                                Album(
                                    id = albumId,
                                    title = card.title,
                                    artists = card.subtitle,
                                    cover = card.covers.firstOrNull { it.isNotBlank() },
                                ),
                            )
                        }
                    } else {
                        null
                    },
                    moreMenuContent = when {
                        isPlaylistCard -> {
                            { dismiss ->
                                PlaylistCardMenuItems(
                                    target = card.target,
                                    isPinned = isPinned,
                                    onPlay = { store.playTarget(card.target, card.title) },
                                    onWave = { store.startPlaylistWave(card.target, card.title) },
                                    onTogglePin = { store.togglePin(card.target) },
                                    onOpen = { store.openTarget(card.target, card.title) },
                                    onDismiss = dismiss,
                                )
                            }
                        }
                        isNonMusicAlbum -> {
                            { dismiss ->
                                PodcastBookCardMenuItems(
                                    target = card.target,
                                    isPinned = isPinned,
                                    isLiked = isAlbumLiked,
                                    onPlay = { store.playTarget(card.target, card.title) },
                                    onToggleLike = {
                                        store.toggleLikeAlbum(
                                            Album(
                                                id = albumId,
                                                title = card.title,
                                                artists = card.subtitle,
                                                cover = card.covers.firstOrNull { it.isNotBlank() },
                                            ),
                                        )
                                    },
                                    onTogglePin = { store.togglePin(card.target) },
                                    onOpen = { store.openTarget(card.target, card.title) },
                                    onDismiss = dismiss,
                                )
                            }
                        }
                        else -> null
                    },
                )
            }
        }
    }
}
