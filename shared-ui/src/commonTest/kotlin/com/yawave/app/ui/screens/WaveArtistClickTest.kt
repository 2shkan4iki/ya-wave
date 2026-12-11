package com.yawave.app.ui.screens

import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.ArtistClickAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class WaveArtistClickTest {

    @Test
    fun waveStageTitleNotClickableWhenPausedOrNoTrack() {
        val soloTrack = Track(
            id = "1",
            title = "Song",
            artists = "Solo",
            artistList = listOf(Named(id = "a1", name = "Solo")),
        )
        assertEquals(ArtistClickAction.None, resolveWaveStageArtistClick(isPlayingWave = false, currentTrack = soloTrack))
        assertEquals(ArtistClickAction.None, resolveWaveStageArtistClick(isPlayingWave = true, currentTrack = null))
    }

    @Test
    fun waveStageTitleOpensSingleArtistDirectlyWhenPlaying() {
        val soloTrack = Track(
            id = "1",
            title = "Song",
            artists = "Solo",
            artistList = listOf(Named(id = "a1", name = "Solo", cover = "a1/%%")),
        )
        assertEquals(
            ArtistClickAction.OpenDirect("a1"),
            resolveWaveStageArtistClick(isPlayingWave = true, currentTrack = soloTrack),
        )
    }

    @Test
    fun waveStageTitleOpensPickerForMultipleArtistsWhenPlaying() {
        val collabTrack = Track(
            id = "2",
            title = "Collab",
            artists = "Alpha, Beta",
            artistList = listOf(
                Named(id = "a1", name = "Alpha", cover = "a1/%%"),
                Named(id = "a2", name = "Beta", cover = "a2/%%"),
            ),
        )
        val action = resolveWaveStageArtistClick(isPlayingWave = true, currentTrack = collabTrack)
        val picker = assertIs<ArtistClickAction.ShowPicker>(action)
        assertEquals(listOf("a1", "a2"), picker.artists.map { it.id })
    }
}
