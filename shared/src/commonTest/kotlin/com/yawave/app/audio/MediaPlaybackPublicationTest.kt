package com.yawave.app.audio

import com.yawave.app.ui.shell.NowPlayingSyncTracker
import com.yawave.app.ui.shell.PlatformMediaMetadata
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

    @Test
    fun nowPlayingSyncTrackerRespectsPlaybackRateBufferingAndSyncEpoch() {
        var nowMs = 1_000L
        val tracker = NowPlayingSyncTracker(driftThresholdMs = 900L, clockMs = { nowMs })
        val base = PlatformMediaMetadata(
            trackId = "dj-1",
            title = "Incoming",
            artists = listOf("DJ"),
            album = "Mix",
            coverUrl = null,
            durationMs = 200_000L,
            positionMs = 18_000L,
            isPlaying = true,
            canGoNext = true,
            canGoPrevious = true,
            playbackRate = 1.10f,
            isBuffering = true,
            syncEpoch = 1L,
        )

        // Initial publish during DJ cue-in buffering
        assertTrue(tracker.shouldPublish(base))

        // While buffering, effective rate is 0 -> expected position stays paused at 18_000ms without false drift
        nowMs += 5_000L
        assertFalse(tracker.shouldPublish(base.copy(positionMs = 18_000L)))

        // Buffering clears -> immediate publish to start OS clock at tempo-matched rate (1.10x)
        val live = base.copy(isBuffering = false, syncEpoch = 2L)
        assertTrue(tracker.shouldPublish(live))

        // 1000ms elapsed at 1.10x -> expected position = 19_100ms (within threshold -> suppressed)
        nowMs += 1_000L
        assertFalse(tracker.shouldPublish(live.copy(positionMs = 19_100L)))

        // Drift > 900ms relative to 1.10x expected clock -> triggers sync
        nowMs += 1_000L
        assertTrue(tracker.shouldPublish(live.copy(positionMs = 22_000L)))

        // Tempo ramp settles back to 1.0x -> rate change triggers immediate publish
        nowMs += 200L
        val settled = live.copy(positionMs = 22_200L, playbackRate = 1.0f, syncEpoch = 3L)
        assertTrue(tracker.shouldPublish(settled))

        // Explicit syncEpoch bump forces publish even with zero position drift
        nowMs += 100L
        assertTrue(tracker.shouldPublish(settled.copy(positionMs = 22_300L, syncEpoch = 4L)))
    }
}
