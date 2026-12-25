package com.yawave.app.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.TopArtist
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.ArtistAvatarHoverOverlay
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.isArtistIdHiddenBySlopless
import com.yawave.app.ui.components.rememberSloplessFilteredArtists
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.rememberRestorableLazyGridState
import com.yawave.app.ui.shell.rememberRestorableLazyListState
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.theme.YaWaveTheme

internal data class MobileMyArtistsSplit(
    val topFive: List<TopArtist>,
    val remaining: List<Artist>,
)

internal fun splitMobileMyArtists(
    topArtists: List<TopArtist>,
    likedArtists: List<Artist>,
): MobileMyArtistsSplit {
    val topFive = topArtists.take(5)
    val seen = topFive.mapTo(mutableSetOf()) { it.artist.id }
    val remaining = buildList {
        for (extra in topArtists.drop(5)) {
            if (seen.add(extra.artist.id)) {
                add(extra.artist)
            }
        }
        for (artist in likedArtists) {
            if (seen.add(artist.id)) {
                add(artist)
            }
        }
    }
    return MobileMyArtistsSplit(topFive = topFive, remaining = remaining)
}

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
    val hideSlopless = LocalSloplessHideFromLists.current
    val sloplessArtistIds = LocalSloplessAiArtistIds.current
    val visibleTopArtists = remember(topArtists, hideSlopless, sloplessArtistIds) {
        if (!hideSlopless || sloplessArtistIds.isEmpty()) {
            topArtists
        } else {
            topArtists.filterNot { isArtistIdHiddenBySlopless(it.artist.id, hideSlopless, sloplessArtistIds) }
        }
    }
    val visibleLikedArtists = rememberSloplessFilteredArtists(page.artists)
    val topOverlay = if (narrow) LocalMobileTopOverlayPadding.current else 0.dp
    val bottomOverlay = if (narrow) LocalMobileBottomOverlayPadding.current else 0.dp

    if (narrow) {
        when {
            page.loading && visibleTopArtists.isEmpty() -> Box(
                modifier = modifier.fillMaxSize().padding(top = topOverlay, bottom = bottomOverlay),
                contentAlignment = Alignment.Center,
            ) {
                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
            }
            visibleLikedArtists.isEmpty() && visibleTopArtists.isEmpty() -> Box(
                modifier = modifier.fillMaxSize().padding(top = topOverlay, bottom = bottomOverlay),
                contentAlignment = Alignment.Center,
            ) {
                Text(strings.noFavoriteArtists, color = colors.controlsColorPrimaryTextEnabled)
            }
            else -> {
                val split = remember(visibleTopArtists, visibleLikedArtists) {
                    splitMobileMyArtists(topArtists = visibleTopArtists, likedArtists = visibleLikedArtists)
                }
                val listState = rememberRestorableLazyListState("my_artists_mobile")
                LazyColumn(
                    state = listState,
                    modifier = modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = topOverlay + 12.dp,
                        bottom = bottomOverlay + 24.dp,
                    ),
                ) {
                    if (split.topFive.isNotEmpty()) {
                        item(key = "mobile_top_header") {
                            Text(
                                text = strings.yourMonthTop,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineS,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                        }
                        item(key = "mobile_top_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(split.topFive.size, key = { "mobile_top_${split.topFive[it].artist.id}_$it" }) { idx ->
                                    val top = split.topFive[idx]
                                    ObserveSloplessArtist(top.artist.id)
                                    val rank = if (top.position > 0) top.position else idx + 1
                                    val isTopOne = idx == 0 || rank == 1
                                    val badgeIcon = when {
                                        isTopOne -> YaIconId.Crown
                                        top.progress == "up" -> YaIconId.ChartUp
                                        top.progress == "down" -> YaIconId.ChartDown
                                        top.progress == "new" -> YaIconId.ChartNew
                                        else -> YaIconId.ChartSame
                                    }
                                    val badgeTint = when {
                                        isTopOne -> colors.controlsColorPrimaryDefaultEnabled
                                        top.progress == "up" -> Color(0xFF34C759)
                                        top.progress == "down" -> Color(0xFFFF453A)
                                        top.progress == "new" -> colors.controlsColorPrimaryDefaultEnabled
                                        else -> colors.controlsColorPrimaryTextEnabled
                                    }
                                    Column(
                                        modifier = Modifier
                                            .width(108.dp)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { store.navigate(AppRoute.Artist(top.artist.id)) },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        CoverImage(
                                            url = top.artist.cover,
                                            size = 104.dp,
                                            round = true,
                                            requestPx = 240,
                                        )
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
                                                size = 16.dp,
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
                                            textAlign = TextAlign.Center,
                                        )
                                        if (top.seconds > 0) {
                                            Text(
                                                text = Fmt.listenTime(top.seconds),
                                                color = colors.controlsColorPrimaryTextEnabled,
                                                fontSize = typo.fontSizeLabelXs,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                }
                            }
                            if (split.remaining.isNotEmpty()) {
                                Spacer(Modifier.height(26.dp))
                            }
                        }
                    }

                    if (split.remaining.isNotEmpty()) {
                        item(key = "mobile_liked_header") {
                            Text(
                                text = strings.youLiked,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineS,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        items(split.remaining, key = { "mobile_liked_${it.id}" }) { artist ->
                            ObserveSloplessArtist(artist.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { store.navigate(AppRoute.Artist(artist.id)) }
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CoverImage(
                                    url = artist.cover,
                                    size = 62.dp,
                                    round = true,
                                    requestPx = 200,
                                )
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    text = artist.name,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = typo.fontSizeLabelL,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                YaIcon(
                                    icon = YaIconId.ArrowRight,
                                    size = 18.dp,
                                    tint = colors.controlsColorPrimaryTextEnabled,
                                )
                            }
                        }
                    }

                    if (page.loading && page.artists.isEmpty()) {
                        item(key = "mobile_liked_loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        NavArrows(
            canBack = state.canBack,
            canForward = state.canForward,
            onBack = store::back,
            onForward = store::forward,
            title = strings.favoriteArtists,
            showBack = true,
        )
        Spacer(Modifier.height(20.dp))
        when {
            page.loading && visibleTopArtists.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
            }
            visibleLikedArtists.isEmpty() && visibleTopArtists.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(strings.noFavoriteArtists, color = colors.controlsColorPrimaryTextEnabled)
            }
            else -> {
                val gridState = rememberRestorableLazyGridState("my_artists_desktop")
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = if (narrow) 156.dp else 190.dp),
                contentPadding = PaddingValues(bottom = if (narrow) bottomOverlay + 24.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (narrow) 12.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 20.dp),
            ) {
                if (visibleTopArtists.isNotEmpty()) {
                    items(visibleTopArtists.size, key = { "top_${visibleTopArtists[it].artist.id}_$it" }) { idx ->
                        val top = visibleTopArtists[idx]
                        ObserveSloplessArtist(top.artist.id)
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
                                ArtistAvatarHoverOverlay(
                                    size = 186.dp,
                                    visible = topHovered,
                                    onPlay = { store.playArtist(top.artist.id, top.artist.name) },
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
                val topIds = visibleTopArtists.mapTo(mutableSetOf()) { it.artist.id }
                items(visibleLikedArtists.filterNot { it.id in topIds }, key = { it.id }) { artist ->
                    ObserveSloplessArtist(artist.id)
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
}
