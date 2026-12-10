package com.yawave.app.ui.state

import androidx.compose.ui.input.key.Key
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.shell.SystemMediaActionDeduplicator
import com.yawave.app.ui.shell.SystemMediaSource
import com.yawave.app.ui.shell.buildPlatformMediaMetadata
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemMediaShortcutsTest {

    private fun dummyApi(): YaMusicApi = YaMusicApi(
        HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }),
    )

    private fun sampleTrack(id: String, title: String): Track = Track(
        id = id,
        title = title,
        artists = "Fallback Artist",
        artistList = listOf(Named("a1", "Artist One"), Named("a2", "Artist Two")),
        albumTitle = "Test Album",
        cover = "avatars.yandex.net/get-music-content/1/abc/%%",
        durationMs = 180_000L,
    )

    @Test
    fun systemMediaKeyMappingCoversPlaybackAndTrackNavigation() {
        assertEquals(SystemMediaAction.PlayPause, findSystemMediaActionForKey(Key.MediaPlayPause))
        assertEquals(SystemMediaAction.PlayPause, findSystemMediaActionForKey(Key.HeadsetHook))
        assertEquals(SystemMediaAction.Play, findSystemMediaActionForKey(Key.MediaPlay))
        assertEquals(SystemMediaAction.Pause, findSystemMediaActionForKey(Key.MediaPause))
        assertEquals(SystemMediaAction.Stop, findSystemMediaActionForKey(Key.MediaStop))
        assertEquals(SystemMediaAction.NextTrack, findSystemMediaActionForKey(Key.MediaNext))
        assertEquals(SystemMediaAction.PrevTrack, findSystemMediaActionForKey(Key.MediaPrevious))

        // Regular keys are not system media keys
        assertNull(findSystemMediaActionForKey(Key.Spacebar))
        assertNull(findSystemMediaActionForKey(Key.N))
        assertNull(findSystemMediaActionForKey(Key.P))
        assertNull(findSystemMediaActionForKey(Key.Escape))
    }

    @Test
    fun storePlayAndPauseAreIdempotentAndNextPrevNavigateQueue() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        // Pause with empty queue is a safe no-op
        store.pause()
        assertFalse(store.state.value.player.isPlaying)
        assertNull(store.state.value.player.currentTrack)

        val tracks = listOf(
            sampleTrack("101", "First"),
            sampleTrack("102", "Second"),
            sampleTrack("103", "Third"),
        )
        store.playQueue(tracks, startIndex = 0)
        assertTrue(store.state.value.player.isPlaying)
        assertEquals("101", store.state.value.player.currentTrack?.id)

        // Calling play() when already playing must NOT pause
        store.play()
        assertTrue(store.state.value.player.isPlaying)

        // Calling pause() pauses, and calling pause() again stays paused
        store.pause()
        assertFalse(store.state.value.player.isPlaying)
        store.pause()
        assertFalse(store.state.value.player.isPlaying)

        // Calling play() resumes playback
        store.play()
        assertTrue(store.state.value.player.isPlaying)

        // Next & previous track navigation
        store.nextTrack()
        assertEquals("102", store.state.value.player.currentTrack?.id)
        store.nextTrack()
        assertEquals("103", store.state.value.player.currentTrack?.id)
        store.prevTrack()
        assertEquals("102", store.state.value.player.currentTrack?.id)

        scope.cancel()
        api.close()
    }

    @Test
    fun platformMediaMetadataReflectsTrackQueueAndRepeatState() {
        assertNull(buildPlatformMediaMetadata(PlayerUiState()))

        val t1 = sampleTrack("101", "Track 1")
        val t2 = sampleTrack("102", "Track 2").copy(
            artistList = emptyList(),
            artists = "Solo Artist",
            cover = "https://cdn.example.com/art.jpg",
        )

        val meta1 = buildPlatformMediaMetadata(
            PlayerUiState(
                queue = listOf(t1, t2),
                index = 0,
                isPlaying = true,
                positionSec = 12.5f,
            ),
        )
        assertNotNull(meta1)
        assertEquals("101", meta1.trackId)
        assertEquals("Track 1", meta1.title)
        assertEquals(listOf("Artist One", "Artist Two"), meta1.artists)
        assertEquals("Test Album", meta1.album)
        assertEquals("https://avatars.yandex.net/get-music-content/1/abc/400x400", meta1.coverUrl)
        assertEquals(180_000L, meta1.durationMs)
        assertEquals(12_500L, meta1.positionMs)
        assertTrue(meta1.isPlaying)
        assertTrue(meta1.canGoNext)
        assertTrue(meta1.canGoPrevious)

        // Last track with RepeatMode.Off cannot go next, but RepeatMode.All can
        val metaLastOff = buildPlatformMediaMetadata(
            PlayerUiState(queue = listOf(t1, t2), index = 1, repeatMode = RepeatMode.Off),
        )
        assertNotNull(metaLastOff)
        assertEquals(listOf("Solo Artist"), metaLastOff.artists)
        assertEquals("https://cdn.example.com/art.jpg", metaLastOff.coverUrl)
        assertFalse(metaLastOff.canGoNext)
        assertTrue(metaLastOff.canGoPrevious)

        val metaLastAll = buildPlatformMediaMetadata(
            PlayerUiState(queue = listOf(t1, t2), index = 1, repeatMode = RepeatMode.All),
        )
        assertNotNull(metaLastAll)
        assertTrue(metaLastAll.canGoNext)

        // Shuffle mode at last queue index must still advertise canGoNext when queue has >1 track
        val metaLastShuffle = buildPlatformMediaMetadata(
            PlayerUiState(queue = listOf(t1, t2), index = 1, shuffle = true, repeatMode = RepeatMode.Off),
        )
        assertNotNull(metaLastShuffle)
        assertTrue(metaLastShuffle.canGoNext)

        val metaSingleShuffle = buildPlatformMediaMetadata(
            PlayerUiState(queue = listOf(t1), index = 0, shuffle = true, repeatMode = RepeatMode.Off),
        )
        assertNotNull(metaSingleShuffle)
        assertFalse(metaSingleShuffle.canGoNext)
    }

    @Test
    fun systemMediaDeduplicatorSuppressesCrossSourceDoubleFiresOnly() {
        var now = 1000L
        val dedup = SystemMediaActionDeduplicator(minCrossSourceIntervalMs = 120L, clockMs = { now })

        // First press from ComposeKey is handled
        assertTrue(dedup.shouldHandle(SystemMediaAction.PlayPause, SystemMediaSource.ComposeKey))

        // Duplicate from OsMediaSession 20ms later (same playback group) is suppressed
        now += 20L
        assertFalse(dedup.shouldHandle(SystemMediaAction.PlayPause, SystemMediaSource.OsMediaSession))
        assertFalse(dedup.shouldHandle(SystemMediaAction.Pause, SystemMediaSource.OsMediaSession))
        assertFalse(dedup.shouldHandle(SystemMediaAction.Play, SystemMediaSource.AwtKey))

        // Different action group from another source is NOT suppressed
        assertTrue(dedup.shouldHandle(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession))

        // Duplicate NextTrack from ComposeKey 10ms later IS suppressed
        now += 10L
        assertFalse(dedup.shouldHandle(SystemMediaAction.NextTrack, SystemMediaSource.ComposeKey))

        // Rapid intentional repeat from the SAME source is NOT suppressed
        now += 5L
        assertTrue(dedup.shouldHandle(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession))

        // After the interval elapses, another source is allowed again
        now += 120L
        assertTrue(dedup.shouldHandle(SystemMediaAction.NextTrack, SystemMediaSource.ComposeKey))
    }

    @Test
    fun seekToPositionClampsBoundsForOsMediaSessionSeeking() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val track = sampleTrack("201", "Seekable Track") // durationMs = 180_000L (180s)
        store.playQueue(listOf(track), startIndex = 0)

        store.seekToPosition(42.5f)
        assertEquals(42.5f, store.state.value.player.positionSec)

        // Negative positions clamp to 0
        store.seekToPosition(-15f)
        assertEquals(0f, store.state.value.player.positionSec)

        // Positions beyond duration clamp to track duration
        store.seekToPosition(999f)
        assertEquals(180f, store.state.value.player.positionSec)

        // Non-finite positions (e.g. malformed OS media event) are ignored
        store.seekToPosition(Float.NaN)
        assertEquals(180f, store.state.value.player.positionSec)
        store.seekToPosition(Float.POSITIVE_INFINITY)
        assertEquals(180f, store.state.value.player.positionSec)

        scope.cancel()
        api.close()
    }
}
