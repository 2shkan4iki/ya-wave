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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Card
import com.yawave.app.ui.components.MediaCardGridItem
import com.yawave.app.ui.components.NavArrows
import com.yawave.app.ui.components.rememberSloplessFilteredCards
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
    val visibleCards = rememberSloplessFilteredCards(cards)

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
                onBack = store::back,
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
            itemsIndexed(
                items = visibleCards,
                key = { idx, card -> "${card.target}_${card.title}_$idx" },
                contentType = { _, _ -> "card" },
            ) { _, card ->
                MediaCardGridItem(
                    card = card,
                    cardWidth = 204.dp,
                    state = state,
                    store = store,
                    allowNonMusicAlbumMenu = true,
                )
            }
        }
    }
}
