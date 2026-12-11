package com.yawave.app.ui.components

import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ArtistPickerMenuTest {

    @Test
    fun resolveTrackArtistClickReturnsNoneWhenNoNavigableArtists() {
        assertEquals(ArtistClickAction.None, resolveTrackArtistClick(null))
        assertEquals(
            ArtistClickAction.None,
            resolveTrackArtistClick(Track(id = "1", title = "T", artists = "Unknown")),
        )
        assertEquals(
            ArtistClickAction.None,
            resolveTrackArtistClick(
                Track(
                    id = "2",
                    title = "T",
                    artists = "Various",
                    artistList = listOf(
                        Named(id = "v1", name = "Various", various = true),
                        Named(id = "", name = "NoId"),
                    ),
                ),
            ),
        )
    }

    @Test
    fun resolveTrackArtistClickOpensDirectlyForSingleArtist() {
        val track = Track(
            id = "10",
            title = "Solo",
            artists = "Artist A",
            artistList = listOf(Named(id = "a1", name = "Artist A", cover = "avatars/a1/%%")),
        )
        val action = resolveTrackArtistClick(track)
        assertEquals(ArtistClickAction.OpenDirect("a1"), action)
    }

    @Test
    fun resolveTrackArtistClickShowsPickerForMultipleArtistsWithAvatarsAndDeduplication() {
        val track = Track(
            id = "20",
            title = "Collab",
            artists = "Artist A, Artist B",
            artistList = listOf(
                Named(id = "a1", name = "Artist A", cover = "avatars/a1/%%"),
                Named(id = "a2", name = "Artist B", cover = "avatars/a2/%%"),
                Named(id = "a1", name = "Artist A", cover = "avatars/a1/%%"),
            ),
        )
        val action = resolveTrackArtistClick(track)
        val picker = assertIs<ArtistClickAction.ShowPicker>(action)
        assertEquals(listOf("a1", "a2"), picker.artists.map { it.id })
        assertEquals(listOf("avatars/a1/%%", "avatars/a2/%%"), picker.artists.map { it.cover })
    }

    @Test
    fun resolveTrackArtistClickIncludesDecomposedFeaturingArtists() {
        val track = Track(
            id = "30",
            title = "Feat Track",
            artists = "Main feat. Guest",
            artistList = listOf(
                Named(
                    id = "m1",
                    name = "Main",
                    cover = "avatars/m1/%%",
                    decomposed = listOf(
                        Named(id = "g1", name = "Guest", cover = "avatars/g1/%%"),
                    ),
                ),
            ),
        )
        val action = resolveTrackArtistClick(track)
        val picker = assertIs<ArtistClickAction.ShowPicker>(action)
        assertEquals(listOf("m1", "g1"), picker.artists.map { it.id })
        assertEquals(listOf("Main", "Guest"), picker.artists.map { it.name })
    }
}
