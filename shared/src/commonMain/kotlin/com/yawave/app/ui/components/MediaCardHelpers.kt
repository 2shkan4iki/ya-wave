package com.yawave.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.TopArtist
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
internal fun MediaCardGridItem(
    card: Card,
    cardWidth: Dp,
    state: AppUiState,
    store: AppStore,
    allowNonMusicAlbumMenu: Boolean = false,
) {
    ObserveSloplessArtist(extractSloplessArtistId(card.target))
    val isLikesCard = isLikesTarget(card.target)
    val isPlaylistCard = card.target.startsWith("playlist:") || isLikesCard
    val isNonMusicAlbum = allowNonMusicAlbumMenu && isNonMusicAlbumCard(card.target, card.kind)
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
        cardWidth = cardWidth,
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
            isNonMusicAlbum && album != null -> {
                { dismiss ->
                    PodcastBookCardMenuItems(
                        target = card.target,
                        isPinned = isPinned,
                        isLiked = isAlbumLiked,
                        onPlay = { store.playTarget(card.target, card.title) },
                        onToggleLike = { store.toggleLikeAlbum(album) },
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

@Composable
internal fun TopArtistCardTile(
    top: TopArtist,
    rank: Int,
    isTopOne: Boolean,
    size: Dp,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    centerText: Boolean = false,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    ObserveSloplessArtist(top.artist.id)

    val badgeIcon = when {
        isTopOne -> YaIconId.Crown
        top.progress == "up" -> YaIconId.ChartUp
        top.progress == "down" -> YaIconId.ChartDown
        top.progress == "new" -> YaIconId.ChartNew
        else -> YaIconId.ChartSame
    }
    val badgeTint = if (isTopOne) {
        colors.controlsColorPrimaryDefaultEnabled
    } else {
        colors.controlsColorPrimaryTextEnabled
    }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val textAlign = if (centerText) TextAlign.Center else TextAlign.Unspecified

    Column(
        modifier = Modifier
            .width(size)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
            CoverImage(
                url = top.artist.cover,
                size = size,
                round = true,
                requestPx = 300,
            )
            ArtistAvatarHoverOverlay(
                size = size,
                visible = hovered,
                onPlay = onPlay,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = rank.toString(),
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeLabelM,
                fontWeight = FontWeight.Bold,
            )
            YaIcon(
                icon = badgeIcon,
                size = 20.dp,
                tint = badgeTint,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = top.artist.name,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = typo.fontSizeLabelS,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
        )
        if (top.seconds > 0) {
            Text(
                text = Fmt.listenTime(top.seconds),
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelS,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = textAlign,
            )
        }
    }
}
