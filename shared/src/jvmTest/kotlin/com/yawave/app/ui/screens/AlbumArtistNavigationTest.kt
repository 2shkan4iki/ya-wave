package com.yawave.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Named
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppRouter
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class AlbumArtistNavigationTest {
    @Test
    fun clickingSingleAlbumArtistOpensArtistOnMobileAndDesktop() {
        for (mobile in listOf(true, false)) {
            SubtitleScene(album(listOf(Named("alpha", "Alpha"))), mobile).use { fixture ->
                fixture.clickSubtitleCharacter(1)
                assertEquals(AppRoute.Artist("alpha"), fixture.router.current)
            }
        }
    }

    @Test
    fun clickingMultipleAlbumArtistsOffersPickerBeforeOpeningSelectedArtist() {
        val album = album(listOf(Named("alpha", "Alpha"), Named("beta", "Beta")))
        for (mobile in listOf(true, false)) {
            SubtitleScene(album, mobile).use { fixture ->
                fixture.clickSubtitleCharacter(1)
                fixture.settle()
                assertEquals(albumRoute, fixture.router.current, "The label must first offer a choice")

                fixture.clickText("Beta")
                assertEquals(AppRoute.Artist("beta"), fixture.router.current)
            }
        }
    }

    @Test
    fun albumYearDoesNotNavigate() {
        val album = album(listOf(Named("alpha", "Alpha")))
        SubtitleScene(album, mobile = true).use { fixture ->
            fixture.clickSubtitleCharacter(fixture.subtitle.indexOf("2026") + 1)
            assertEquals(albumRoute, fixture.router.current)
        }
    }

    @Test
    fun albumArtistWithoutNavigableIdDoesNotNavigate() {
        val album = album(listOf(Named("", "Unknown"), Named("various", "Various", various = true)))
        SubtitleScene(album, mobile = true).use { fixture ->
            fixture.clickSubtitleCharacter(1)
            assertEquals(albumRoute, fixture.router.current)
        }
    }

    private class SubtitleScene(album: Album, mobile: Boolean) : AutoCloseable {
        val router = AppRouter(albumRoute)
        val subtitle = "${album.artists} · ${album.year}"
        private var nowNanos = 0L
        private val scene = ImageComposeScene(width = 480, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalIsMobileLayout provides mobile) {
                    Box(Modifier.fillMaxSize().padding(24.dp)) {
                        AlbumArtistSubtitle(
                            album = album,
                            subtitle = subtitle,
                            color = Color.White,
                            onOpenArtist = { router.navigate(AppRoute.Artist(it)) },
                        )
                    }
                }
            }
        }

        init {
            frame()
            frame()
        }

        fun clickSubtitleCharacter(index: Int) {
            val node = textNode(subtitle)
            val layouts = mutableListOf<TextLayoutResult>()
            val getLayout = assertNotNull(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action)
            assertTrue(getLayout(layouts))
            val bounds = layouts.single().getBoundingBox(index)
            click(node.boundsInWindow.topLeft + bounds.center)
        }

        fun clickText(text: String) = click(textNode(text).boundsInWindow.center)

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

        private fun click(position: Offset) {
            val pressMillis = nowNanos / 1_000_000L + 10L
            scene.sendPointerEvent(PointerEventType.Press, position, timeMillis = pressMillis)
            scene.sendPointerEvent(PointerEventType.Release, position, timeMillis = pressMillis + 10L)
            frame()
            frame()
        }

        fun settle() {
            repeat(60) { frame() }
        }

        private fun frame() {
            nowNanos += 16_000_000L
            scene.render(nowNanos).close()
        }

        override fun close() = scene.close()
    }

    private companion object {
        val albumRoute = AppRoute.ListPage("album:test-album", "Album")

        fun album(artists: List<Named>) = Album(
            id = "test-album",
            title = "Album",
            artists = artists.joinToString(", ") { it.name },
            year = 2026,
            artistList = artists,
        )
    }
}
