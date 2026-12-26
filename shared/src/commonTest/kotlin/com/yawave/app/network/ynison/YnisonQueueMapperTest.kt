package com.yawave.app.network.ynison

import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.RepeatMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class YnisonQueueMapperTest {

    private fun track(
        id: String,
        albumId: String? = "alb-$id",
        title: String = "Track $id",
        durationMs: Long = 180_000L,
        batchId: String = "",
        cover: String? = "https://img/$id.jpg",
    ) = Track(
        id = id,
        albumId = albumId,
        title = title,
        durationMs = durationMs,
        batchId = batchId,
        cover = cover,
    )

    @Test
    fun roundTripAlbumPlaylistArtistAndWaveSources() {
        val tracks = listOf(
            track("t1", batchId = "b1"),
            track("t2", batchId = "b2"),
            track("t3", batchId = "b3"),
        )

        // Album
        val albumWindow = YnisonQueueMapper.toYnisonState(
            LocalPlaybackSnapshot(
                queue = tracks,
                index = 1,
                isPlaying = true,
                positionMs = 45_000L,
                durationMs = 180_000L,
                repeatMode = RepeatMode.All,
                sourceTarget = "album:777",
            ),
        )
        val albumQueue = assertIs<YnisonQueue.WaveQueue>(albumWindow.state.queue)
        assertNull(albumQueue.waveEntity)
        assertEquals(3, albumQueue.livePlayableIndex)
        assertEquals("Track t2", albumWindow.state.fallbackMeta.title)
        assertEquals("https://img/t2.jpg", albumWindow.state.fallbackMeta.coverUrl)

        val adoptedAlbum = assertNotNull(YnisonQueueMapper.fromYnisonState(albumWindow.state))
        assertEquals("album:777", adoptedAlbum.sourceTarget)
        assertFalse(adoptedAlbum.isWaveQueue)
        assertEquals(1, adoptedAlbum.currentIndex)
        assertEquals(3, adoptedAlbum.liveIndex)
        assertEquals(RepeatMode.All, adoptedAlbum.repeatMode)

        // Playlist
        val playlistWindow = YnisonQueueMapper.toYnisonState(
            LocalPlaybackSnapshot(
                queue = tracks,
                index = 0,
                isPlaying = false,
                positionMs = 0L,
                durationMs = 180_000L,
                repeatMode = RepeatMode.One,
                sourceTarget = "playlist:42:3",
            ),
        )
        val adoptedPlaylist = assertNotNull(YnisonQueueMapper.fromYnisonState(playlistWindow.state))
        assertEquals("playlist:42:3", adoptedPlaylist.sourceTarget)
        assertEquals(RepeatMode.One, adoptedPlaylist.repeatMode)

        // Artist
        val artistWindow = YnisonQueueMapper.toYnisonState(
            LocalPlaybackSnapshot(
                queue = tracks,
                index = 2,
                isPlaying = true,
                positionMs = 10_000L,
                durationMs = 180_000L,
                sourceTarget = "artist:999",
            ),
        )
        val adoptedArtist = assertNotNull(YnisonQueueMapper.fromYnisonState(artistWindow.state))
        assertEquals("artist:999", adoptedArtist.sourceTarget)
        assertEquals(2, adoptedArtist.currentIndex)

        // Wave with sessionId, seeds, nextRecommendedTrack, offlineWave
        val nextRec = track("t-next", albumId = "alb-next", batchId = "batch-next")
        val waveWindow = YnisonQueueMapper.toYnisonState(
            LocalPlaybackSnapshot(
                queue = tracks,
                index = 1,
                isPlaying = true,
                positionMs = 12_000L,
                durationMs = 180_000L,
                sourceTarget = "station:user:onyourwave",
                isWaveQueue = true,
                activeWaveSessionId = "wave-sess-42",
                activeWaveStation = "user:onyourwave,mood:chill",
                nextRecommendedTrack = nextRec,
                isOfflineWave = true,
            ),
        )
        val waveQueue = assertIs<YnisonQueue.WaveQueue>(waveWindow.state.queue)
        assertNotNull(waveQueue.waveEntity)
        assertEquals(1, waveQueue.livePlayableIndex)
        assertTrue(waveQueue.currentPlayableIndex <= waveQueue.livePlayableIndex && waveQueue.livePlayableIndex < waveQueue.playableList.size)
        val waveSource = assertIs<YnisonTrackSource.WaveSource>(waveQueue.trackSources.single().source)
        assertEquals(YnisonSourceType.OFFLINE, waveSource.sourceType)

        val adoptedWave = assertNotNull(YnisonQueueMapper.fromYnisonState(waveWindow.state))
        assertTrue(adoptedWave.isWaveQueue)
        assertEquals("wave-sess-42", adoptedWave.waveSessionId)
        assertEquals(listOf("user:onyourwave", "mood:chill"), adoptedWave.waveSeeds)
        assertEquals("station:user:onyourwave,mood:chill", adoptedWave.sourceTarget)
        assertEquals("t-next", adoptedWave.nextRecommended?.track?.id)
        assertEquals("batch-next", adoptedWave.nextRecommended?.batchId)
    }

    @Test
    fun windowingOverLimitAndShufflePermutationRoundTrip() {
        val fullQueue = (0 until 250).map { i -> track("id-$i") }
        val reversedShuffle = (249 downTo 0).toList()

        val windowed = YnisonQueueMapper.toYnisonState(
            LocalPlaybackSnapshot(
                queue = fullQueue,
                index = 120,
                isPlaying = true,
                positionMs = 30_000L,
                durationMs = 180_000L,
                shuffle = true,
                shuffleOrder = reversedShuffle,
                sourceTarget = "album:1",
            ),
        )

        val queue = assertIs<YnisonQueue.WaveQueue>(windowed.state.queue)
        assertEquals(YnisonV2Codec.WINDOW_SIZE, queue.playableList.size)
        assertEquals(250, windowed.fullQueueSize)
        assertEquals(YnisonV2Codec.WINDOW_SIZE, windowed.windowToFullIndices.size)
        assertEquals(120, windowed.windowToFullIndices[queue.currentPlayableIndex])
        assertEquals("id-120", queue.playableList[queue.currentPlayableIndex].track.id)
        assertEquals(YnisonV2Codec.WINDOW_SIZE, queue.livePlayableIndex)

        val adopted = assertNotNull(YnisonQueueMapper.fromYnisonState(windowed.state))
        assertTrue(adopted.shuffleEnabled)
        assertEquals(YnisonV2Codec.WINDOW_SIZE, adopted.shuffleOrder.size)
        assertEquals((149 downTo 0).toList(), adopted.shuffleOrder)

        // Invalid shuffle permutation is rejected cleanly
        val invalidShuffleState = windowed.state.copy(
            options = windowed.state.options.copy(shuffleIndices = listOf(0, 0, 1)),
        )
        val adoptedInvalid = assertNotNull(YnisonQueueMapper.fromYnisonState(invalidShuffleState))
        assertFalse(adoptedInvalid.shuffleEnabled)
        assertTrue(adoptedInvalid.shuffleOrder.isEmpty())

        // Empty queue maps to EmptyQueue -> fromYnisonState returns null
        val emptyState = YnisonQueueMapper.toYnisonState(
            LocalPlaybackSnapshot(
                queue = emptyList(),
                index = 0,
                isPlaying = false,
                positionMs = 0L,
                durationMs = 0L,
            ),
        )
        assertEquals(YnisonQueue.EmptyQueue, emptyState.state.queue)
        assertNull(YnisonQueueMapper.fromYnisonState(emptyState.state))
    }

    @Test
    fun trackResolverPlaceholderCacheSafeModeAndBatchIdPreservation() = runTest {
        val resolver = YnisonTrackResolver(maxEntries = 3)
        val placeholder = resolver.placeholderTrack(
            playable = YnisonTrackPlayable(YnisonTrackRef("p1", "alb1"), batchId = "wave-b1"),
            fallbackMeta = YnisonFallbackMeta(title = "Fallback Song", coverUrl = "https://img/fb.jpg"),
            durationMs = 210_000L,
        )
        assertEquals("p1", placeholder.id)
        assertEquals("alb1", placeholder.albumId)
        assertEquals("Fallback Song", placeholder.title)
        assertEquals("https://img/fb.jpg", placeholder.cover)
        assertEquals(210_000L, placeholder.durationMs)
        assertEquals("wave-b1", placeholder.batchId)

        // LRU eviction when exceeding maxEntries = 3
        resolver.cacheTracks(listOf(track("c1"), track("c2"), track("c3")))
        assertNotNull(resolver.getCached("c1")) // touch c1 -> c2 is now eldest
        resolver.cacheTracks(listOf(track("c4")))
        assertNull(resolver.getCached("c2"))
        assertNotNull(resolver.getCached("c1"))
        assertNotNull(resolver.getCached("c3"))
        assertNotNull(resolver.getCached("c4"))

        // Safe Mode narrows resolution to [currentIndex - 5 .. currentIndex + 25]
        val safeResolver = YnisonTrackResolver(maxEntries = 1000)
        val playables = (0 until 60).map { i ->
            YnisonTrackPlayable(
                track = YnisonTrackRef("tr-$i", "alb-$i"),
                batchId = "batch-$i",
            )
        }
        val fetchedIds = mutableListOf<String>()
        val resolvedSafe = safeResolver.resolveTracks(
            playables = playables,
            currentIndex = 20,
            localQueue = listOf(track("tr-19", title = "Local 19")),
            offlineLookup = { ids ->
                if ("tr-21" in ids) mapOf("tr-21" to track("tr-21", title = "Offline 21")) else emptyMap()
            },
            fetchBatch = { ids ->
                fetchedIds.addAll(ids)
                // Simulate tr-22 failing to fetch -> must stay placeholder without shifting indices!
                ids.filter { it != "tr-22" }.map { id -> track(id, title = "Fetched $id") }
            },
            safeMode = true,
            fallbackMeta = YnisonFallbackMeta(title = "Current Fallback"),
            currentDurationMs = 99_000L,
        )

        assertEquals(60, resolvedSafe.size)
        // Indices outside [15..45] were not fetched
        assertFalse("tr-14" in fetchedIds)
        assertFalse("tr-46" in fetchedIds)
        assertTrue("tr-15" in fetchedIds)
        assertTrue("tr-45" in fetchedIds)
        assertFalse("tr-19" in fetchedIds) // satisfied by localQueue
        assertFalse("tr-21" in fetchedIds) // satisfied by offlineLookup

        // batchId preserved for all tracks, including local, offline, fetched, and placeholder
        assertEquals("Local 19", resolvedSafe[19].title)
        assertEquals("batch-19", resolvedSafe[19].batchId)
        assertEquals("Offline 21", resolvedSafe[21].title)
        assertEquals("batch-21", resolvedSafe[21].batchId)
        assertEquals("tr-22", resolvedSafe[22].title) // placeholder kept, index preserved
        assertEquals("batch-22", resolvedSafe[22].batchId)
        assertEquals("Fetched tr-25", resolvedSafe[25].title)
        assertEquals("batch-25", resolvedSafe[25].batchId)
    }

    @Test
    fun versionTrackerRevisionsEchoGuardsAndWindowMapping() {
        val tracker = YnisonVersionTracker()
        tracker.recordOwnRevision("rev-own-1", 1_000L)
        assertEquals(SyncVerdict.IGNORE, tracker.judgeIncomingState(YnisonStateVersion("rev-own-1", 1_000L), 1_050L))

        // Foreign adoption & duplicate ignore
        assertEquals(SyncVerdict.ADOPT, tracker.judgeIncomingState(YnisonStateVersion("rev-f-1", 2_000L), 2_050L))
        assertEquals(SyncVerdict.IGNORE, tracker.judgeIncomingState(YnisonStateVersion("rev-f-1", 2_000L), 2_100L))

        // Pending queue edit conflict vs lost
        tracker.recordOwnRevision("rev-own-2", 3_000L)
        tracker.markPendingQueueEdit(3_000L)
        assertEquals(SyncVerdict.CONFLICT, tracker.judgeIncomingState(YnisonStateVersion("rev-f-old", 2_500L), 3_500L))
        assertEquals(SyncVerdict.LOST, tracker.judgeIncomingState(YnisonStateVersion("rev-f-new", 4_000L), 4_100L))

        // Status echo guard: 1ms tolerance + 10s TTL
        val status = YnisonPlayingStatus(progressMs = 10_000L, durationMs = 200_000L, paused = false, playbackSpeed = 1.0)
        tracker.recordSentStatus(status, 5_000L)
        assertTrue(tracker.isStatusEcho(status.copy(progressMs = 10_001L), 14_999L))
        assertFalse(tracker.isStatusEcho(status.copy(progressMs = 10_005L), 6_000L))
        assertFalse(tracker.isStatusEcho(status, 15_001L))

        // Volume echo guard: 1e-4 tolerance + 5s TTL
        tracker.recordSentVolume(0.75, 5_000L)
        assertTrue(tracker.isVolumeEcho(0.75005, 9_500L))
        assertFalse(tracker.isVolumeEcho(0.76, 6_000L))
        assertFalse(tracker.isVolumeEcho(0.75, 10_001L))

        // Window mapping lookup returns null on revision mismatch
        tracker.recordWindowMapping(QueueWindowMapping("rev-w1", listOf(50, 51, 52), 200))
        assertEquals(listOf(50, 51, 52), tracker.windowForRevision("rev-w1")?.windowToFullIndices)
        assertNull(tracker.windowForRevision("rev-unknown"))
    }
}
