package com.yawave.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.TopArtist
import com.yawave.app.network.model.Track

val LocalSloplessAiArtistIds = compositionLocalOf<Set<String>> { emptySet() }
val LocalSloplessHideFromLists = compositionLocalOf<Boolean> { false }
val LocalSloplessArtistObserver = compositionLocalOf<((String) -> Unit)?> { null }

/**
 * Extracts a clean artist ID from a navigation target such as `"artist:12345"` or `"artist:12345/..."`.
 */
fun extractSloplessArtistId(target: String): String? {
    if (!target.startsWith("artist:")) return null
    val raw = target.removePrefix("artist:").substringBefore('/').substringBefore('?').trim()
    return raw.takeIf { it.isNotEmpty() }
}

fun isTrackHiddenBySlopless(
    track: Track,
    hideFromLists: Boolean,
    aiTrackIds: Set<String>,
    aiArtistIds: Set<String>,
): Boolean {
    if (!hideFromLists) return false
    if (track.id in aiTrackIds) return true
    return track.artistList.any { it.id.isNotEmpty() && it.id in aiArtistIds }
}

fun isArtistIdHiddenBySlopless(
    artistId: String,
    hideFromLists: Boolean,
    aiArtistIds: Set<String>,
): Boolean = hideFromLists && artistId.isNotBlank() && artistId in aiArtistIds

fun isCardHiddenBySlopless(
    card: Card,
    hideFromLists: Boolean,
    aiArtistIds: Set<String>,
): Boolean {
    if (!hideFromLists) return false
    val artistId = extractSloplessArtistId(card.target) ?: return false
    return artistId in aiArtistIds
}

@Composable
fun rememberSloplessFilteredTracks(tracks: List<Track>): List<Track> {
    val hide = LocalSloplessHideFromLists.current
    val aiTrackIds = LocalSloplessAiTrackIds.current
    val aiArtistIds = LocalSloplessAiArtistIds.current
    return remember(tracks, hide, aiTrackIds, aiArtistIds) {
        if (!hide || (aiTrackIds.isEmpty() && aiArtistIds.isEmpty())) {
            tracks
        } else {
            tracks.filterNot { isTrackHiddenBySlopless(it, hide, aiTrackIds, aiArtistIds) }
        }
    }
}

@Composable
fun rememberSloplessFilteredChartTracks(entries: List<ChartTrack>): List<ChartTrack> {
    val hide = LocalSloplessHideFromLists.current
    val aiTrackIds = LocalSloplessAiTrackIds.current
    val aiArtistIds = LocalSloplessAiArtistIds.current
    return remember(entries, hide, aiTrackIds, aiArtistIds) {
        if (!hide || (aiTrackIds.isEmpty() && aiArtistIds.isEmpty())) {
            entries
        } else {
            entries.filterNot { isTrackHiddenBySlopless(it.track, hide, aiTrackIds, aiArtistIds) }
        }
    }
}

@Composable
fun rememberSloplessFilteredCards(cards: List<Card>): List<Card> {
    val hide = LocalSloplessHideFromLists.current
    val aiArtistIds = LocalSloplessAiArtistIds.current
    return remember(cards, hide, aiArtistIds) {
        if (!hide || aiArtistIds.isEmpty()) {
            cards
        } else {
            cards.filterNot { isCardHiddenBySlopless(it, hide, aiArtistIds) }
        }
    }
}

@Composable
fun rememberSloplessFilteredArtists(artists: List<Artist>): List<Artist> {
    val hide = LocalSloplessHideFromLists.current
    val aiArtistIds = LocalSloplessAiArtistIds.current
    return remember(artists, hide, aiArtistIds) {
        if (!hide || aiArtistIds.isEmpty()) {
            artists
        } else {
            artists.filterNot { isArtistIdHiddenBySlopless(it.id, hide, aiArtistIds) }
        }
    }
}

@Composable
fun rememberSloplessFilteredNamedArtists(artists: List<Named>): List<Named> {
    val hide = LocalSloplessHideFromLists.current
    val aiArtistIds = LocalSloplessAiArtistIds.current
    return remember(artists, hide, aiArtistIds) {
        if (!hide || aiArtistIds.isEmpty()) {
            artists
        } else {
            artists.filterNot { isArtistIdHiddenBySlopless(it.id, hide, aiArtistIds) }
        }
    }
}

@Composable
fun rememberSloplessFilteredTopArtists(artists: List<TopArtist>): List<TopArtist> {
    val hide = LocalSloplessHideFromLists.current
    val aiArtistIds = LocalSloplessAiArtistIds.current
    return remember(artists, hide, aiArtistIds) {
        if (!hide || aiArtistIds.isEmpty()) {
            artists
        } else {
            artists.filterNot { isArtistIdHiddenBySlopless(it.artist.id, hide, aiArtistIds) }
        }
    }
}

/**
 * Observes an artist ID for proactive Slopless checking when the item enters the viewport.
 */
@Composable
fun ObserveSloplessArtist(artistId: String?) {
    val observer = LocalSloplessArtistObserver.current
    if (artistId.isNullOrBlank() || observer == null) return
    LaunchedEffect(artistId, observer) {
        observer(artistId)
    }
}
