package com.yawave.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.yawave.app.network.model.Lyrics
import com.yawave.app.ui.theme.YaWaveTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import org.jetbrains.skia.EncodedImageFormat

@OptIn(ExperimentalComposeUiApi::class)
class LyricsPanelRenderTest {
    @Test
    fun plainLyricsReplaceEmptyStateAtDesktopAndMobileSizes() {
        for ((width, height, compact) in listOf(Triple(520, 720, false), Triple(360, 640, true))) {
            var lyrics by mutableStateOf<Lyrics?>(null)
            val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    SyncedLyricsPanel(
                        lyrics = lyrics,
                        lyricsLoading = false,
                        trackId = "plain",
                        positionSec = 35f,
                        durationSec = 180f,
                        isPlaying = true,
                        bgColor = Color.Black,
                        upperVisible = true,
                        onSeekSec = { error("Plain lyrics must not seek playback") },
                        compact = compact,
                    )
                }
            }
            try {
                val emptyPng = assertNotNull(scene.render(0L).encodeToData(EncodedImageFormat.PNG)?.bytes)
                lyrics = Lyrics(
                    text = listOf("First verse, first line", "Second line", "", "Another verse begins"),
                    source = "LRCLIB",
                )
                val plainPng = assertNotNull(scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)?.bytes)
                assertFalse(emptyPng.contentEquals(plainPng), "Plain lyrics must replace the empty state at width $width")
                System.getenv("YAWAVE_LYRICS_SCREENSHOT_DIR")?.let { directory ->
                    File(directory).mkdirs()
                    File(directory, "plain-lyrics-$width.png").writeBytes(plainPng)
                }
            } finally {
                scene.close()
            }
        }
    }
}
