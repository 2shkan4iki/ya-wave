package com.yawave.app.ui.shell.v2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class FullscreenV2DesktopCoverTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun cinematicSplitLyricsCoverDragSwitchesFiveTracksConsecutively() {
        for (style in listOf(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.CoverFlow)) {
            val tracks = (0 until 5).map { i -> sampleTrack(i) }
            val lyricsByTrackId = tracks.associate { it.id to sampleLyrics(it.title) }
            val fixture = Fixture(
                queue = tracks,
                lyricsByTrackId = lyricsByTrackId,
                initialIndex = 0,
                sidePanel = PlayerSidePanel.Lyrics,
                coverTransitionStyle = style,
                simulateAsyncLyricsLoad = true,
            )
            try {
                fixture.advanceFrames(600L)

                for (expected in 1..4) {
                    fixture.dragCover(startX = 370f, endX = 190f, y = 310f)
                    // Simulate AppStore keeping lyricsLoading = true for a few frames before lyrics resolve
                    fixture.advanceFrames(120L)
                    assertEquals(expected, fixture.index, "$style should switch forward to track $expected")
                    fixture.finishLyricsLoad()
                    fixture.advanceFrames(800L)
                }

                for (expected in 3 downTo 2) {
                    fixture.dragCover(startX = 190f, endX = 370f, y = 310f)
                    fixture.advanceFrames(120L)
                    assertEquals(expected, fixture.index, "$style should switch backward to track $expected")
                    fixture.finishLyricsLoad()
                    fixture.advanceFrames(800L)
                }
            } finally {
                fixture.scene.close()
            }
        }
    }

    @Test
    fun cinematicSplitLyricsThroughTrackWithoutLyricsRestoresCoverDrag() {
        for (style in listOf(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.CoverFlow)) {
            val tracks = (0 until 4).map { i -> sampleTrack(i, hasLyrics = i != 1) }
            val lyricsByTrackId = tracks.associate { track ->
                track.id to if (track.lyrics) sampleLyrics(track.title) else null
            }
            val fixture = Fixture(
                queue = tracks,
                lyricsByTrackId = lyricsByTrackId,
                initialIndex = 0,
                sidePanel = PlayerSidePanel.Lyrics,
                coverTransitionStyle = style,
            )
            try {
                fixture.advanceFrames(600L)

                // Switch from track 0 (with lyrics) to track 1 (no lyrics)
                fixture.dragCover(startX = 370f, endX = 190f, y = 310f)
                fixture.advanceFrames(800L)
                assertEquals(1, fixture.index, "$style should switch to track 1 without lyrics")

                // Cover hero should now be hidden/unmounted: dragging must NOT switch tracks
                val switchesBeforeHiddenDrag = fixture.switchEvents
                fixture.dragCover(startX = 370f, endX = 190f, y = 310f)
                fixture.advanceFrames(600L)
                assertEquals(1, fixture.index, "$style must not switch tracks while cover hero is hidden")
                assertEquals(switchesBeforeHiddenDrag, fixture.switchEvents)

                // Advance to track 2 (has lyrics again) -> cover hero reappears
                fixture.switchToIndex(2)
                fixture.advanceFrames(800L)

                // Dragging cover hero should switch to track 3 cleanly
                fixture.dragCover(startX = 370f, endX = 190f, y = 310f)
                fixture.advanceFrames(800L)
                assertEquals(3, fixture.index, "$style should restore cover drag switching after returning to lyrics track")
            } finally {
                fixture.scene.close()
            }
        }
    }

    @Test
    fun cinematicWithoutSplitLyricsDoesNotSwitchOnStageDrag() {
        for (style in listOf(CoverTransitionStyle.DepthDissolve, CoverTransitionStyle.CoverFlow)) {
            val tracks = (0 until 3).map { i -> sampleTrack(i) }
            val lyricsByTrackId = tracks.associate { it.id to sampleLyrics(it.title) }
            val fixture = Fixture(
                queue = tracks,
                lyricsByTrackId = lyricsByTrackId,
                initialIndex = 1,
                sidePanel = PlayerSidePanel.None,
                coverTransitionStyle = style,
            )
            try {
                fixture.advanceFrames(600L)

                // Drag where split cover hero would be
                fixture.dragCover(startX = 420f, endX = 120f, y = 310f)
                fixture.advanceFrames(400L)
                // Drag across stage center
                fixture.dragCover(startX = 780f, endX = 420f, y = 360f)
                fixture.advanceFrames(400L)

                assertEquals(1, fixture.index, "$style must not switch tracks when Cinematic has no split lyrics")
                assertEquals(0, fixture.switchEvents, "$style must not emit switch events when cover hero is unmounted")
            } finally {
                fixture.scene.close()
            }
        }
    }

    private class Fixture(
        val queue: List<Track>,
        val lyricsByTrackId: Map<String, Lyrics?>,
        initialIndex: Int,
        sidePanel: PlayerSidePanel,
        coverTransitionStyle: CoverTransitionStyle,
        private val simulateAsyncLyricsLoad: Boolean = false,
    ) {
        var index by mutableIntStateOf(initialIndex)
            private set
        var currentSidePanel by mutableStateOf(sidePanel)
        var currentLyrics by mutableStateOf(queue.getOrNull(initialIndex)?.let { lyricsByTrackId[it.id] })
        var lyricsLoading by mutableStateOf(false)
        var switchEvents = 0
        private var timeMillis = 0L
        private val positionFlow = MutableStateFlow(12f)

        fun switchToIndex(target: Int) {
            if (target !in queue.indices) return
            index = target
            if (simulateAsyncLyricsLoad) {
                currentLyrics = null
                lyricsLoading = true
            } else {
                currentLyrics = lyricsByTrackId[queue[target].id]
                lyricsLoading = false
            }
        }

        fun finishLyricsLoad() {
            currentLyrics = queue.getOrNull(index)?.let { lyricsByTrackId[it.id] }
            lyricsLoading = false
        }

        val scene = ImageComposeScene(width = 1280, height = 800, density = Density(1f)) {
            val currentTrack = queue.getOrNull(index)
            val prevTrack = queue.getOrNull(index - 1)
            val nextTrack = queue.getOrNull(index + 1)
            val player = PlayerUiState(
                queue = queue,
                index = index,
                isPlaying = false,
                positionSec = 12f,
                sidePanel = currentSidePanel,
                lyrics = currentLyrics,
                lyricsLoading = lyricsLoading,
            )
            val settings = FullscreenV2Settings(
                stageStyle = FullscreenV2StageStyle.Cinematic,
                lyricsFullscreen = false,
                autoHideHud = false,
            )
            val artworkState = V2ArtworkState(
                coverUrl = currentTrack?.cover,
                heroBitmap = null,
                prevBitmap = null,
                nextBitmap = null,
                blurredBackdrop = null,
                previousBlurredBackdrop = null,
                previousRawBitmap = null,
                backdropCrossfadeProgress = 1f,
                skipHeroCrossfade = false,
                auraColors = null,
                dominantColor = Color(0xFF1F2430),
                accentColor = Color(0xFFFFDC4E),
                readableAccent = Color(0xFFFFDC4E),
                isDarkBackdrop = true,
                topLuminance = 0.12f,
                coverBitmapCache = emptyMap(),
            )
            YaWaveTheme(dark = true) {
                FullscreenV2DesktopView(
                    player = player,
                    settings = settings,
                    artworkState = artworkState,
                    audioProfile = null,
                    coverTransitionStyle = coverTransitionStyle,
                    fullscreenCoverSpinEnabled = true,
                    beatPulseEnabled = false,
                    beatLevelProvider = { 0f },
                    likedTrackIds = emptySet(),
                    dislikedTrackIds = emptySet(),
                    likedArtistIds = emptySet(),
                    ownPlaylists = emptyList(),
                    prevTrack = prevTrack,
                    nextTrack = nextTrack,
                    transitionStartFraction = null,
                    positionSecFlow = positionFlow,
                    cloudSync = CloudSyncUiState(),
                    onClose = {},
                    onTogglePlay = {},
                    onPrev = {
                        switchEvents++
                        if (index > 0) switchToIndex(index - 1)
                    },
                    onPrevForce = {
                        switchEvents++
                        if (index > 0) switchToIndex(index - 1)
                    },
                    onNext = {
                        switchEvents++
                        if (index < queue.lastIndex) switchToIndex(index + 1)
                    },
                    onSeek = {},
                    onVolumeChange = {},
                    onToggleMute = {},
                    onToggleLike = {},
                    onToggleDislike = {},
                    onToggleLikeArtist = {},
                    onToggleShuffle = {},
                    onCycleRepeat = {},
                    onSelectSidePanel = { currentSidePanel = it },
                    onSelectQueueIndex = { target ->
                        switchEvents++
                        switchToIndex(target)
                    },
                    onOpenAlbum = { _, _ -> },
                    onArtistClick = {},
                    onStartTrackWave = {},
                    onAddToPlaylist = { _, _ -> },
                    onCreatePlaylist = {},
                    onOpenSoundSettings = {},
                    onOpenTrackAbout = {},
                    onShareTrack = {},
                    onOpenSleepTimer = {},
                    onGetCachedArtistBrief = { null },
                    onFetchArtistBrief = { null },
                    onTakeOverHere = {},
                    onTransferTo = {},
                    onDeviceVolumeChange = { _, _ -> },
                    onTogglePrivateGroup = {},
                    onReconnectSync = {},
                    onOpenSyncSettings = {},
                    onToggleSimultaneousPlayback = {},
                )
            }
        }

        init {
            render(16L)
        }

        fun render(dtMs: Long = 16L) {
            timeMillis += dtMs
            scene.render(timeMillis * 1_000_000L).close()
        }

        fun advanceFrames(totalMs: Long, stepMs: Long = 20L) {
            var elapsed = 0L
            while (elapsed < totalMs) {
                render(stepMs)
                elapsed += stepMs
            }
        }

        fun dragCover(startX: Float, endX: Float, y: Float, steps: Int = 10, stepMs: Long = 40L) {
            touch(PointerEventType.Press, startX, y, dtMs = stepMs)
            for (step in 1..steps) {
                val frac = step.toFloat() / steps.toFloat()
                val x = startX + (endX - startX) * frac
                touch(PointerEventType.Move, x, y, dtMs = stepMs)
            }
            touch(PointerEventType.Release, endX, y, dtMs = stepMs)
        }

        private fun touch(eventType: PointerEventType, x: Float, y: Float, dtMs: Long) {
            timeMillis += dtMs
            scene.sendPointerEvent(eventType, Offset(x, y), timeMillis = timeMillis, type = PointerType.Touch)
            render(16L)
        }
    }

    private fun sampleTrack(i: Int, hasLyrics: Boolean = true): Track = Track(
        id = "track-$i",
        title = "Track $i",
        artists = "Artist $i",
        durationMs = 180_000L,
        cover = "https://example.invalid/cover-$i.jpg",
        lyrics = hasLyrics,
    )

    private fun sampleLyrics(title: String): Lyrics = Lyrics(
        synced = listOf(
            SyncLine(from = 0f, to = 10f, text = "First line for $title"),
            SyncLine(from = 10f, to = 20f, text = "Second line for $title"),
            SyncLine(from = 20f, to = 30f, text = "Third line for $title"),
        ),
        text = listOf("First line for $title", "Second line for $title", "Third line for $title"),
    )
}
