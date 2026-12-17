package com.yawave.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.TrackMenuCallbacks
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileTopBarController
import com.yawave.app.ui.shell.MobileTopBarController
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class TrackRowMobileLinksTest {

    @Test
    fun mobileLayoutDisablesTitleAndArtistLinksAndCallsOnPlay() {
        val track = sampleTrack()
        TrackRowScene(track = track, isMobileLayout = true).use { scene ->
            scene.clickText(track.title)
            scene.clickText(track.artists)

            assertEquals(2, scene.playCalls)
            assertTrue(scene.titleClickCalls.isEmpty())
            assertTrue(scene.artistClickCalls.isEmpty())
            assertTrue(scene.callbackTitleClickCalls.isEmpty())
        }
    }

    @Test
    fun mobileTopBarControllerDisablesTitleAndArtistLinksAndCallsOnPlay() {
        val track = sampleTrack()
        TrackRowScene(
            track = track,
            isMobileLayout = false,
            mobileTopBarController = MobileTopBarController(),
        ).use { scene ->
            scene.clickText(track.title)
            scene.clickText(track.artists)

            assertEquals(2, scene.playCalls)
            assertTrue(scene.titleClickCalls.isEmpty())
            assertTrue(scene.artistClickCalls.isEmpty())
            assertTrue(scene.callbackTitleClickCalls.isEmpty())
        }
    }

    @Test
    fun desktopLayoutCallsTitleAndArtistCallbacksInsteadOfOnPlay() {
        val track = sampleTrack()
        TrackRowScene(track = track, isMobileLayout = false).use { scene ->
            scene.clickText(track.title)
            scene.clickText(track.artists)

            assertEquals(0, scene.playCalls)
            assertEquals(listOf(track), scene.titleClickCalls)
            assertEquals(listOf("artist-1"), scene.artistClickCalls)
        }
    }

    @Test
    fun desktopLayoutFallsBackToLocalTrackMenuCallbacksTitleClick() {
        val track = sampleTrack()
        TrackRowScene(
            track = track,
            isMobileLayout = false,
            passExplicitTitleClick = false,
        ).use { scene ->
            scene.clickText(track.title)

            assertEquals(0, scene.playCalls)
            assertEquals(listOf(track), scene.callbackTitleClickCalls)
        }
    }

    private class TrackRowScene(
        track: Track,
        isMobileLayout: Boolean,
        mobileTopBarController: MobileTopBarController? = null,
        passExplicitTitleClick: Boolean = true,
    ) : AutoCloseable {
        var playCalls = 0
        val titleClickCalls = mutableListOf<Track>()
        val artistClickCalls = mutableListOf<String>()
        val callbackTitleClickCalls = mutableListOf<Track>()
        private var nowNanos = 0L

        private val menuCallbacks = TrackMenuCallbacks(
            likedTrackIds = emptySet(),
            onToggleLike = {},
            onPlayNext = {},
            onAppendToQueue = {},
            onOpenAlbum = { _, _ -> },
            onOpenArtist = {},
            onOpenTrackAbout = {},
            onTrackTitleClick = { callbackTitleClickCalls += it },
        )

        private val scene = ImageComposeScene(width = 480, height = 160, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalIsMobileLayout provides isMobileLayout,
                    LocalMobileTopBarController provides mobileTopBarController,
                    LocalTrackMenuCallbacks provides menuCallbacks,
                ) {
                    Box(Modifier.fillMaxSize().padding(16.dp)) {
                        TrackRow(
                            track = track,
                            onPlay = { playCalls++ },
                            onArtistClick = { artistClickCalls += it },
                            onTitleClick = if (passExplicitTitleClick) {
                                { titleClickCalls += it }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }

        init {
            frame()
            frame()
        }

        fun clickText(text: String) {
            val node = textNode(text)
            val center = node.boundsInWindow.center
            val pressMillis = nowNanos / 1_000_000L + 10L
            scene.sendPointerEvent(PointerEventType.Press, center, timeMillis = pressMillis)
            scene.sendPointerEvent(PointerEventType.Release, center, timeMillis = pressMillis + 10L)
            frame()
            frame()
        }

        private fun textNode(text: String): SemanticsNode = assertNotNull(
            scene.semanticsOwners.asSequence()
                .flatMap { descendants(it.unmergedRootSemanticsNode) }
                .firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == text
                },
            "Text '$text' must be present in the rendered UI",
        )

        private fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }

        private fun frame() {
            nowNanos += 16_000_000L
            scene.render(nowNanos).close()
        }

        override fun close() = scene.close()
    }

    private companion object {
        fun sampleTrack() = Track(
            id = "track-1",
            albumId = "album-1",
            title = "Test Song",
            artists = "Test Artist",
            artistList = listOf(Named(id = "artist-1", name = "Test Artist")),
            durationMs = 180_000L,
        )
    }
}
