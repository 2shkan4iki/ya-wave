package com.yawave.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.shell.horizontalTrackSwipe
import com.yawave.app.ui.shell.rememberTrackSwipeController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class MobileWaveTitleScrubTest {
    @Test
    fun horizontalTouchDragPreviewsAndCommitsWithoutClickingOrSwitchingTracks() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 24f, 28f)
            fixture.touch(PointerEventType.Move, 120f, 28f)
            assertEquals(0.5f, fixture.previews.last()!!, 0.001f)
            assertTrue(fixture.seeks.isEmpty(), "Preview must not seek before release")
            fixture.touch(PointerEventType.Release, 180f, 28f)
            assertEquals(listOf(0.75f), fixture.seeks)
            assertEquals(null, fixture.previews.last())

            fixture.touch(PointerEventType.Press, 120f, 28f)
            fixture.touch(PointerEventType.Move, 280f, 28f)
            assertEquals(1f, fixture.previews.last())
            fixture.touch(PointerEventType.Release, 280f, 28f)
            assertEquals(1f, fixture.seeks.last())

            fixture.touch(PointerEventType.Press, 120f, 28f)
            fixture.touch(PointerEventType.Move, -40f, 28f)
            assertEquals(0f, fixture.previews.last())
            fixture.touch(PointerEventType.Release, -40f, 28f)
            assertEquals(0f, fixture.seeks.last())
            assertEquals(0, fixture.clicks)
            assertEquals(0, fixture.trackSwitches)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun tapStillClicksAndVerticalDragDoesNotSeek() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 100f, 28f)
            fixture.touch(PointerEventType.Release, 100f, 28f)
            assertEquals(1, fixture.clicks)
            fixture.touch(PointerEventType.Press, 100f, 28f)
            fixture.touch(PointerEventType.Move, 104f, 95f)
            fixture.touch(PointerEventType.Release, 104f, 95f)
            assertEquals(1, fixture.clicks)
            assertTrue(fixture.seeks.isEmpty())
            assertTrue(fixture.previews.isEmpty())
            assertEquals(0, fixture.trackSwitches)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun disablingDuringDragClearsPreviewWithoutCommittingSeek() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 24f, 28f)
            fixture.touch(PointerEventType.Move, 120f, 28f)
            assertEquals(0.5f, fixture.previews.last()!!, 0.001f)
            fixture.enabled = false
            fixture.render()
            assertEquals(null, fixture.previews.last())
            fixture.touch(PointerEventType.Release, 180f, 28f)
            assertTrue(fixture.seeks.isEmpty())
            fixture.touch(PointerEventType.Press, 100f, 28f)
            fixture.touch(PointerEventType.Release, 100f, 28f)
            assertEquals(1, fixture.clicks, "Disabled seeking must preserve taps")
        } finally {
            fixture.scene.close()
        }
    }

    private class Fixture {
        val previews = mutableListOf<Float?>()
        val seeks = mutableListOf<Float>()
        var clicks = 0
        var trackSwitches = 0
        var enabled by mutableStateOf(true)
        private var timeMillis = 0L
        val scene = ImageComposeScene(width = 320, height = 160, density = Density(1f)) {
            Box(
                Modifier.width(320.dp).height(160.dp).horizontalTrackSwipe(
                    enabled = true,
                    controller = rememberTrackSwipeController(),
                    onPrev = { trackSwitches++ },
                    onNext = { trackSwitches++ },
                ),
            ) {
                Box(
                    Modifier.width(240.dp).height(56.dp)
                        .mobileWaveTitleScrub("track", enabled, previews::add, seeks::add)
                        .clickable { clicks++ },
                )
            }
        }

        init {
            render()
        }

        fun render() {
            timeMillis += 20L
            scene.render(timeMillis * 1_000_000L)
        }

        fun touch(eventType: PointerEventType, x: Float, y: Float) {
            timeMillis += 20L
            scene.sendPointerEvent(eventType, Offset(x, y), timeMillis = timeMillis, type = PointerType.Touch)
            render()
        }
    }
}
