package com.yawave.app.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat

@OptIn(ExperimentalComposeUiApi::class)
class SplashScreenTest {

    @Test
    fun timelinePhasesMatchOriginalYandexMusicSplash() {
        val start = evaluateSplashFrame(0f)
        assertEquals(0f, start.logoAlpha)
        assertEquals(0f, start.logoScale)

        val peak = evaluateSplashFrame(0.32f)
        assertTrue(peak.logoScale > 2.0f, "Expected waveform near full bloom, got ${peak.logoScale}")
        assertTrue(peak.logoAlpha > 0.95f)
        assertTrue(peak.glowIntensity > 0.9f)
        assertTrue(peak.unfold > 0.95f)

        val midCollapse = evaluateSplashFrame(0.46f)
        assertTrue(midCollapse.logoScale in 1.2f..2.2f, "Expected smooth contraction, got ${midCollapse.logoScale}")
        assertEquals(1f, midCollapse.logoAlpha)
        assertEquals(1f, midCollapse.unfold)
        assertTrue(midCollapse.glowIntensity < peak.glowIntensity)

        val settledMark = evaluateSplashFrame(0.75f)
        assertEquals(1f, settledMark.logoAlpha)
        assertEquals(0f, settledMark.glowIntensity)
        assertEquals(1f, settledMark.unfold)
        assertEquals(0f, settledMark.rotationDeg)
        assertTrue(settledMark.isHoldPhase)
        assertTrue(settledMark.logoScale in 0.95f..1.05f)

        val end = evaluateSplashFrame(1f)
        assertEquals(0f, end.logoAlpha)
        assertEquals(0f, end.logoScale)
    }

    @Test
    fun splashHostRendersContentUnderneathAndUnmountsAfterCompletion() {
        var childComposed = false
        var splashVisibleInsideChild = false
        var readyToMountCalled = false
        var finishedCalled = false

        val scene = ImageComposeScene(
            width = 800,
            height = 600,
            density = Density(1f),
        ) {
            SplashScreenHost(
                dark = true,
                smoothMotion = true,
                onReadyToMountContent = { readyToMountCalled = true },
                onFinished = { finishedCalled = true },
            ) {
                childComposed = true
                splashVisibleInsideChild = LocalSplashVisible.current
                Box(Modifier.fillMaxSize())
            }
        }

        try {
            // At t=0ms: child is already composed underneath while splash is visible
            scene.render(0L)
            assertTrue(childComposed, "App content must initialize in parallel underneath splash")
            assertTrue(splashVisibleInsideChild, "LocalSplashVisible should be true while splash runs")
            assertFalse(readyToMountCalled)
            assertFalse(finishedCalled)

            // Warm-up frames (window mapping) + simulated 5-second cold-start stall:
            // clamped per-frame delta must prevent skipping past the splash animation.
            scene.render(16_000_000L)
            scene.render(32_000_000L)
            scene.render(5_032_000_000L)
            assertTrue(splashVisibleInsideChild, "A 5s cold-start frame stall must not skip the splash")
            assertFalse(readyToMountCalled)
            assertFalse(finishedCalled)

            // Step through the remaining 3000ms animation (including simultaneous 0.92..1.00 dissolve) in 20ms frames
            var nowNanos = 5_032_000_000L
            repeat(160) {
                nowNanos += 20_000_000L
                scene.render(nowNanos)
            }
            assertTrue(readyToMountCalled, "Content mount callback should fire during Hold phase")
            assertTrue(finishedCalled, "Splash should finish after 3.0s animation")
            assertFalse(splashVisibleInsideChild, "LocalSplashVisible should become false after fade-out")
        } finally {
            scene.close()
        }
    }

    @Test
    fun splashVisualRendersDarkAndLightKeyframes() {
        val dumpDir = (System.getProperty("splashDumpDir") ?: System.getenv("SPLASH_DUMP_DIR"))
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
        dumpDir?.mkdirs()

        val keyframes = listOf(
            "01_ignite" to 0.10f,
            "02_bloom" to 0.22f,
            "03_peak" to 0.33f,
            "04_collapse" to 0.46f,
            "05_tighten" to 0.54f,
            "06_mark" to 0.75f,
        )

        for (dark in listOf(true, false)) {
            val themeLabel = if (dark) "dark" else "light"
            for ((name, progress) in keyframes) {
                var currentProgress by mutableStateOf(progress)
                val scene = ImageComposeScene(
                    width = 600,
                    height = 600,
                    density = Density(1f),
                ) {
                    SplashScreenVisual(
                        dark = dark,
                        progress = currentProgress,
                    )
                }
                try {
                    val img = scene.render(0L)
                    assertEquals(600, img.width)
                    assertEquals(600, img.height)
                    if (dumpDir != null) {
                        val png = img.encodeToData(EncodedImageFormat.PNG)?.bytes
                        if (png != null) {
                            File(dumpDir, "rendered_${themeLabel}_$name.png").writeBytes(png)
                        }
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }
}
