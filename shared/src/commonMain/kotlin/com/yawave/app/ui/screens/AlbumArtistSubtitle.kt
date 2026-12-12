package com.yawave.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    val text = if (artistName.isNotBlank() && !subtitle.contains(artistName)) {
        listOf(artistName, subtitle).filter { it.isNotBlank() }.joinToString(" · ")
    } else {
        subtitle
    }
    val artistStart = text.indexOf(artistName)
    val linkedSubtitle = buildAnnotatedString {
        append(text)
        if (artists.isNotEmpty() && artistName.isNotBlank() && artistStart >= 0) {
            addLink(
                LinkAnnotation.Clickable(
                    tag = "albumArtists",
                    styles = TextLinkStyles(style = SpanStyle(color = color)),
                    linkInteractionListener = {
                        if (artists.size == 1) {
                            onOpenArtist(artists.first().id)
                        } else {
                            artistPickerOpen = true
                        }
                    },
                ),
                start = artistStart,
                end = artistStart + artistName.length,
            )
        }
    }

    Box {
        Text(
            text = linkedSubtitle,
            color = color,
            fontSize = YaWaveTheme.typography.fontSizeLabelM,
            textAlign = textAlign,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ArtistPickerMenu(
            artists = artists,
            expanded = artistPickerOpen,
            onDismiss = { artistPickerOpen = false },
            onSelectArtist = onOpenArtist,
        )
    }
}
