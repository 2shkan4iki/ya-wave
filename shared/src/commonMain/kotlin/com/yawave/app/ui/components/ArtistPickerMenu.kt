package com.yawave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileTopBarController
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

val LocalArtistCoverLoader = compositionLocalOf<(suspend (String) -> String?)?> { null }

/**
 * Returns the deduplicated list of navigable artists (with non-blank ids) for [track],
 * including decomposed collaborating artists.
 */
fun navigableTrackArtists(track: Track?): List<Named> =
    track?.allArtists()?.filter { it.id.isNotBlank() }.orEmpty()

sealed interface ArtistClickAction {
    data object None : ArtistClickAction
    data class OpenDirect(val artistId: String) : ArtistClickAction
    data class ShowPicker(val artists: List<Named>) : ArtistClickAction
}

/**
 * Resolves what should happen when the user clicks a track's artist label:
 * - 0 navigable artists -> [ArtistClickAction.None]
 * - 1 navigable artist -> [ArtistClickAction.OpenDirect]
 * - 2+ navigable artists -> [ArtistClickAction.ShowPicker]
 */
fun resolveTrackArtistClick(track: Track?): ArtistClickAction {
    val artists = navigableTrackArtists(track)
    return when {
        artists.isEmpty() -> ArtistClickAction.None
        artists.size == 1 -> ArtistClickAction.OpenDirect(artists.first().id)
        else -> ArtistClickAction.ShowPicker(artists)
    }
}

/**
 * Context menu (desktop) / bottom-sheet overlay (mobile) for choosing one of a track's
 * multiple artists, showing each artist's circular avatar and name.
 */
@Composable
fun ArtistPickerMenu(
    artists: List<Named>,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onSelectArtist: (String) -> Unit,
    preferAbove: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    if (artists.isEmpty()) return

    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null
    val coverLoader = LocalArtistCoverLoader.current
    val resolvedCovers = remember(artists) { mutableStateMapOf<String, String>() }

    LaunchedEffect(expanded, artists, coverLoader) {
        if (!expanded || coverLoader == null) return@LaunchedEffect
        val missing = artists
            .filter { it.cover.isNullOrBlank() && it.id.isNotBlank() && it.id !in resolvedCovers }
            .distinctBy { it.id }
        if (missing.isEmpty()) return@LaunchedEffect
        coroutineScope {
            missing.forEach { artist ->
                launch {
                    coverLoader(artist.id)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { resolvedCovers[artist.id] = it }
                }
            }
        }
    }

    if (isMobile) {
        YaMobileBottomSheetOverlay(
            expanded = expanded,
            onDismissRequest = onDismiss,
            backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
            maxHeightFraction = 0.65f,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 6.dp)
                    .padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = strings.artists,
                    fontFamily = typo.headlineFontFamily,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                artists.forEach { artist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onDismiss()
                                onSelectArtist(artist.id)
                            }
                            .padding(horizontal = 4.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(
                            url = artist.cover?.takeIf { it.isNotBlank() } ?: resolvedCovers[artist.id],
                            size = 40.dp,
                            round = true,
                            requestPx = 120,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = artist.name,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        YaIcon(
                            icon = YaIconId.ArrowRightSmall,
                            size = 18.dp,
                            tint = colors.controlsColorPrimaryTextEnabled,
                        )
                    }
                }
            }
        }
        return
    }

    YaDropdownPopover(
        expanded = expanded,
        onDismissRequest = onDismiss,
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        minWidth = 220.dp,
        maxWidth = 290.dp,
    ) {
        Text(
            text = strings.artists,
            color = colors.controlsColorPrimaryTextEnabled,
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        artists.forEach { artist ->
            val interaction = remember(artist.id) { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (hovered) colors.controlsColorSecondaryDefaultHovered else Color.Transparent)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null) {
                        onDismiss()
                        onSelectArtist(artist.id)
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(
                    url = artist.cover?.takeIf { it.isNotBlank() } ?: resolvedCovers[artist.id],
                    size = 28.dp,
                    round = true,
                    requestPx = 100,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = artist.name,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
