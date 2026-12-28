package com.yawave.app.ui.shell

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
class CoverTransitionEngineRenderTest {
    @Test
    fun animatedCoverStageKeepsSlotAliveAcrossInteractiveToIdleForAllStyles() {
        for (style in CoverTransitionStyle.entries) {
            var outgoingUrl by mutableStateOf<String?>("https://example.invalid/cover-a.jpg")
            var incomingUrl by mutableStateOf<String?>("https://example.invalid/cover-b.jpg")
            var isInteractive by mutableStateOf(true)
            var progress by mutableFloatStateOf(0.6f)
            var mounts = 0
            var disposes = 0

            val scene = ImageComposeScene(width = 240, height = 240, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    AnimatedCoverStage(
                        style = style,
                        progressProvider = { progress },
                        directionProvider = { MiniPlayerCoverSpinDirection.Left },
                        isInteractive = isInteractive,
                        outgoingCoverUrl = outgoingUrl,
                        incomingCoverUrl = incomingUrl,
                        size = 200.dp,
                        cornerRadius = 16.dp,
                        requestPx = 200,
                        overlayContent = {
                            DisposableEffect(Unit) {
                                mounts += 1
                                onDispose { disposes += 1 }
                            }
                        },
                    )
                }
            }
            try {
                // Interactive transition frame (A -> B)
                scene.render(0L)
                assertEquals(1, mounts, "$style should mount stage once during interactive drag")
                assertEquals(0, disposes, "$style should not dispose during interactive drag")

                // Settle into idle same-cover state (B -> B, isInteractive = false)
                outgoingUrl = "https://example.invalid/cover-b.jpg"
                isInteractive = false
                progress = 1f
                scene.render(16_000_000L)
                assertEquals(1, mounts, "$style must keep stage mounted on interactive->idle settle")
                assertEquals(0, disposes, "$style must not tear down stage on interactive->idle settle")

                // Start a second transition from idle (B -> C)
                incomingUrl = "https://example.invalid/cover-c.jpg"
                isInteractive = true
                progress = 0.25f
                scene.render(32_000_000L)
                assertEquals(1, mounts, "$style must keep stage mounted on idle->interactive start")
                assertEquals(0, disposes, "$style must not tear down stage on idle->interactive start")
            } finally {
                scene.close()
            }
            assertEquals(1, disposes, "$style should dispose stage cleanly when scene closes")
        }
    }
}
