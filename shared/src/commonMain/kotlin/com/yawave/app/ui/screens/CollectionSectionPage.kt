package com.yawave.app.ui.screens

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.PillTabs
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.albumFromTargetOrNull
import com.yawave.app.ui.components.extractSloplessArtistId
import com.yawave.app.ui.components.formatPlaylistSubtitle
import com.yawave.app.ui.components.isLikesTarget
import com.yawave.app.ui.components.rememberSloplessFilteredCards
import com.yawave.app.ui.components.resolvePlaylistAuthor
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.rememberRestorableLazyGridState
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun CollectionSectionPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val section = state.collectionSection
    val isPlaylistsSection = section.block.startsWith("playlists")
    val selectedTab = if (section.tabs.isNotEmpty()) {
        section.selectedTab.coerceIn(0, section.tabs.lastIndex)
    } else {
        0
    }
    val cards = section.tabs.getOrNull(selectedTab)?.second.orEmpty()
    val visibleCards = rememberSloplessFilteredCards(cards)
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp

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
        if (!narrow || isPlaylistsSection) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (narrow) Arrangement.Start else Arrangement.SpaceBetween,
            ) {
                if (!narrow) {
                    NavArrows(
                        canBack = state.canBack,
                        canForward = state.canForward,
                        onBack = store::back,
                        onForward = store::forward,
                        title = section.title.ifEmpty { if (isPlaylistsSection) strings.myPlaylists else strings.favoriteAlbums },
                        showBack = true,
                    )
                }
                if (isPlaylistsSection) {
                    YaPillButton(
                        text = strings.createPlaylist,
                        icon = YaIconId.Add,
                        onClick = { store.openModal(ActiveModal.CreatePlaylist) },
                    )
                }
            }
        }
        if (section.tabs.size > 1) {
            Spacer(Modifier.height(16.dp))
            PillTabs(
                tabs = section.tabs.map { it.first },
                selectedIndex = selectedTab,
                onSelect = store::selectCollectionSectionTab,
            )
        }
        Spacer(Modifier.height(20.dp))
        if (section.loading && visibleCards.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
            }
        } else if (visibleCards.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = section.error ?: strings.emptyHere,
                    color = colors.controlsColorPrimaryTextEnabled,
                )
            }
        } else {
            val gridState = rememberRestorableLazyGridState("collection_section:${section.block}")
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = if (narrow) 156.dp else 186.dp),
                contentPadding = PaddingValues(bottom = if (narrow) bottomOverlay + 24.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 24.dp),
            ) {
                itemsIndexed(
                    items = visibleCards,
                    key = { idx, card -> "${card.target}_${card.title}_$idx" },
                    contentType = { _, _ -> "card" },
                ) { _, card ->
                    ObserveSloplessArtist(extractSloplessArtistId(card.target))
                    val isLikesCard = isLikesTarget(card.target)
                    val isPlaylistCard = card.target.startsWith("playlist:") || isLikesCard
                    val album = albumFromTargetOrNull(
                        target = card.target,
                        title = card.title,
                        artists = card.subtitle,
                        covers = card.covers,
                        explicit = card.explicit,
                    )
                    val isAlbumCard = album != null
                    val isAlbumLiked = album != null && album.id in state.likedAlbumIds
                    val isPinned = (isPlaylistCard || isAlbumCard) && state.isTargetPinned(card.target)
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
                        cardWidth = 186.dp,
                        onClick = { store.openTarget(card.target, card.title) },
                        onPlay = when {
                            isPlaylistCard || isAlbumCard -> {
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
                        onPin = if (isPlaylistCard || isAlbumCard) {
                            { store.togglePin(card.target) }
                        } else {
                            null
                        },
                        onLike = album?.let { { store.toggleLikeAlbum(it) } },
                        moreMenuContent = if (isPlaylistCard) {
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
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}
