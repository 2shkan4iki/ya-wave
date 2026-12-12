package com.yawave.app.audio

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaPlaybackPublicationTest {
    private val playing = MediaPlaybackSnapshot(
        trackId = "track-1",
        title = "Song",
        artist = "Artist",
        album = "Album",
        coverUrl = "https://example.test/cover.jpg",
        durationMs = 180_000L,
        positionMs = 10_000L,
        isPlaying = true,
    )

    @Test
    fun firstSnapshotPublishesBothDescriptionsEvenWhenPaused() {
        for (snapshot in listOf(playing, playing.copy(isPlaying = false))) {
            assertTrue(snapshot.needsMediaMetadataUpdate(null))
            assertTrue(snapshot.needsMediaNotificationUpdate(null))
        }
    }

    @Test
    fun positionUpdatesAndRepeatedSnapshotsDoNotRepublishDescriptions() {
        for (snapshot in listOf(playing, playing.copy(positionMs = 15_000L))) {
            assertFalse(snapshot.needsMediaMetadataUpdate(playing))
            assertFalse(snapshot.needsMediaNotificationUpdate(playing))
        }
    }

    @Test
    fun playAndPauseRefreshNotificationControlsWithoutRebuildingTrackMetadata() {
        val paused = playing.copy(isPlaying = false)
        assertFalse(paused.needsMediaMetadataUpdate(playing))
        assertTrue(paused.needsMediaNotificationUpdate(playing))
        assertFalse(playing.needsMediaMetadataUpdate(paused))
        assertTrue(playing.needsMediaNotificationUpdate(paused))
    }

    @Test
    fun likeAndUnlikeRefreshNotificationActionWithoutRebuildingTrackMetadata() {
        val liked = playing.copy(isLiked = true)
        assertFalse(liked.needsMediaMetadataUpdate(playing))
        assertTrue(liked.needsMediaNotificationUpdate(playing))
        assertFalse(playing.needsMediaMetadataUpdate(liked))
        assertTrue(playing.needsMediaNotificationUpdate(liked))
    }

    @Test
    fun durationCorrectionRefreshesMediaSessionWithoutRepostingNotification() {
        val corrected = playing.copy(durationMs = 185_000L)
        assertTrue(corrected.needsMediaMetadataUpdate(playing))
        assertFalse(corrected.needsMediaNotificationUpdate(playing))
    }

    @Test
    fun trackDescriptionChangesRefreshBothPublications() {
        val changes = listOf(
            playing.copy(trackId = "track-2"),
            playing.copy(title = "Other song"),
            playing.copy(artist = "Other artist"),
            playing.copy(album = "Other album"),
            playing.copy(coverUrl = "https://example.test/new-cover.jpg"),
            playing.copy(coverUrl = null),
        )
        for (changed in changes) {
            assertTrue(changed.needsMediaMetadataUpdate(playing), "Metadata must follow $changed")
            assertTrue(changed.needsMediaNotificationUpdate(playing), "Notification must follow $changed")
        }
    }

    @Test
    fun artworkLoadedAfterSnapshotRefreshesBothPublications() {
        assertTrue(playing.needsMediaMetadataUpdate(playing, artworkChanged = true))
        assertTrue(playing.needsMediaNotificationUpdate(playing, artworkChanged = true))
        assertFalse(playing.needsMediaMetadataUpdate(playing, artworkChanged = false))
        assertFalse(playing.needsMediaNotificationUpdate(playing, artworkChanged = false))
    }
}
