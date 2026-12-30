package com.yawave.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Album
import com.yawave.app.ui.components.ArtistPickerMenu
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
internal fun AlbumArtistSubtitle(
    album: Album,
    subtitle: String,
    color: Color,
    onOpenArtist: (String) -> Unit,
    textAlign: TextAlign = TextAlign.Start,
) {
    val artists = remember(album.artistList) {
        album.artistList.filter { it.id.isNotBlank() && !it.various }.distinctBy { it.id }
    }
    var artistPickerOpen by remember(album.id) { mutableStateOf(false) }
    val artistName = album.artists.ifBlank { album.artistList.joinToString(", ") { it.name } }
    val trailingSubtitle = remember(subtitle, artistName) {
        if (subtitle.isBlank()) {
            ""
        } else if (artistName.isBlank()) {
            subtitle
        } else if (subtitle.equals(artistName, ignoreCase = true)) {
            ""
        } else {
            val idx = subtitle.indexOf(artistName, ignoreCase = true)
            if (idx >= 0) {
                val before = subtitle.substring(0, idx).trimEnd(' ', '·', '•', ',')
                val after = subtitle.substring(idx + artistName.length).trimStart(' ', '·', '•', ',')
                listOf(before, after).filter { it.isNotBlank() }.joinToString(", ")
            } else {
                subtitle
            }
        }
    }
    val horizontalArrangement = Arrangement.spacedBy(
        8.dp,
        if (textAlign == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start,
    )

    Box {
        Row(
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (artistName.isNotBlank()) {
                val canOpenArtist = artists.isNotEmpty()
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Text(
                    text = artistName,
                    color = color,
                    fontSize = YaWaveTheme.typography.fontSizeLabelM,
                    textAlign = textAlign,
                    textDecoration = if (canOpenArtist && hovered) TextDecoration.Underline else TextDecoration.None,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(
                            if (canOpenArtist) {
                                Modifier
                                    .hoverable(interaction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(interactionSource = interaction, indication = null) {
                                        if (artists.size == 1) {
                                            onOpenArtist(artists.first().id)
                                        } else {
                                            artistPickerOpen = true
                                        }
                                    }
                            } else {
                                Modifier
                            },
                        ),
                )
            }
            if (trailingSubtitle.isNotBlank()) {
                Text(
                    text = trailingSubtitle,
                    color = color,
                    fontSize = YaWaveTheme.typography.fontSizeLabelM,
                    textAlign = textAlign,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ArtistPickerMenu(
            artists = artists,
            expanded = artistPickerOpen,
            onDismiss = { artistPickerOpen = false },
            onSelectArtist = onOpenArtist,
        )
    }
}
