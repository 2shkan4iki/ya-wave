package com.yawave.app.ui.screens

import androidx.compose.foundation.clickable
import com.yawave.app.ui.i18n.LocalStrings
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.Fmt
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.ArtistAvatarHoverOverlay
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun MyArtistsPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val page = state.myArtists
    val topArtists = state.collection.data?.topArtists.orEmpty()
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
        if (!narrow) {
            NavArrows(
                canBack = state.canBack,
                canForward = state.canForward,
                onBack = store::back,
                onForward = store::forward,
                title = strings.favoriteArtists,
                showBack = true,
            )
            Spacer(Modifier.height(20.dp))
        }
        when {
            page.loading && topArtists.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
            }
            page.artists.isEmpty() && topArtists.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(strings.noFavoriteArtists, color = colors.controlsColorPrimaryTextEnabled)
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (narrow) 156.dp else 190.dp),
                contentPadding = PaddingValues(bottom = if (narrow) bottomOverlay + 24.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 20.dp),
            ) {
                if (topArtists.isNotEmpty()) {
                    items(topArtists.size, key = { "top_${topArtists[it].artist.id}_$it" }) { idx ->
                        val top = topArtists[idx]
                        val rank = if (top.position > 0) top.position else idx + 1
                        val isTopOne = idx == 0 || rank == 1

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
                        val topInteraction = remember { MutableInteractionSource() }
                        val topHovered by topInteraction.collectIsHoveredAsState()
                        Column(
                            modifier = Modifier
                                .width(186.dp)
                                .hoverable(topInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = topInteraction, indication = null) {
                                    store.navigate(AppRoute.Artist(top.artist.id))
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(modifier = Modifier.size(186.dp), contentAlignment = Alignment.Center) {
                                CoverImage(
                                    url = top.artist.cover,
                                    size = 186.dp,
                                    round = true,
                                    requestPx = 300,
                                )
                                if (topHovered) {
                                    ArtistAvatarHoverOverlay(
                                        size = 186.dp,
                                        onPlay = { store.playArtist(top.artist.id, top.artist.name) },
                                    )
                                }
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
                            )
                            if (top.seconds > 0) {
                                Text(
                                    text = Fmt.listenTime(top.seconds),
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = typo.fontSizeLabelS,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                val topIds = topArtists.mapTo(mutableSetOf()) { it.artist.id }
                items(page.artists.filterNot { it.id in topIds }, key = { it.id }) { artist ->
                    CardTile(
                        title = artist.name,
                        covers = listOfNotNull(artist.cover),
                        round = true,
                        cardWidth = 186.dp,
                        onClick = { store.navigate(AppRoute.Artist(artist.id)) },
                        onPlay = { store.playArtist(artist.id, artist.name) },
                    )
                }
            }
        }
    }
}
