package com.yawave.app.ui.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class TrackSwipeGestureTest {

    @Test
    fun horizontalSwipeLeftOnClickableChildTriggersNextWithoutClicking() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 200f, 40f)
            fixture.touch(PointerEventType.Move, 170f, 40f)
            fixture.touch(PointerEventType.Move, 80f, 40f)
            fixture.touch(PointerEventType.Release, 80f, 40f)
            fixture.advanceFrames(360L)
            assertEquals(1, fixture.nextCount)
            assertEquals(0, fixture.prevCount)
            assertEquals(0, fixture.clicks)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun horizontalSwipeRightOnClickableChildTriggersPrevWithoutClicking() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 80f, 40f)
            fixture.touch(PointerEventType.Move, 110f, 40f)
            fixture.touch(PointerEventType.Move, 200f, 40f)
            fixture.touch(PointerEventType.Release, 200f, 40f)
            fixture.advanceFrames(360L)
            assertEquals(1, fixture.prevCount)
            assertEquals(0, fixture.nextCount)
            assertEquals(0, fixture.clicks)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun tapOnClickableChildFiresClickWithoutSwitchingTracks() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 160f, 40f)
            fixture.touch(PointerEventType.Release, 160f, 40f)
            fixture.advanceFrames(300L)
            assertEquals(1, fixture.clicks)
            assertEquals(0, fixture.prevCount)
            assertEquals(0, fixture.nextCount)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun shortHorizontalDragBelowThresholdCancelsClickWithoutSwitching() {
        val fixture = Fixture()
        try {
            // Default touchSlop at Density(1f) is 18px; pageWidth=320px -> distThreshold=70.4px, velThreshold=480px/s.
            // Move 30px over 240ms so dragStarted=true, distance < 70.4px, velocity < 480px/s.
            fixture.touch(PointerEventType.Press, 160f, 40f, dtMs = 20L)
            fixture.touch(PointerEventType.Move, 175f, 40f, dtMs = 80L)
            fixture.touch(PointerEventType.Move, 190f, 40f, dtMs = 80L)
            fixture.touch(PointerEventType.Move, 190f, 40f, dtMs = 120L)
            fixture.touch(PointerEventType.Release, 190f, 40f, dtMs = 120L)
            fixture.advanceFrames(360L)
            assertEquals(0, fixture.prevCount)
            assertEquals(0, fixture.nextCount)
            assertEquals(0, fixture.clicks)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun verticalDragOnClickableChildDoesNotSwitchTracks() {
        val fixture = Fixture()
        try {
            fixture.touch(PointerEventType.Press, 160f, 40f)
            fixture.touch(PointerEventType.Move, 164f, 120f)
            fixture.touch(PointerEventType.Release, 164f, 120f)
            fixture.advanceFrames(360L)
            assertEquals(0, fixture.prevCount)
            assertEquals(0, fixture.nextCount)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun childHorizontalDragGestureWinsOverTrackSwipe() {
        val fixture = Fixture(childConsumesHorizontalDrag = true)
        try {
            fixture.touch(PointerEventType.Press, 200f, 40f)
            fixture.touch(PointerEventType.Move, 170f, 40f)
            fixture.touch(PointerEventType.Move, 80f, 40f)
            fixture.touch(PointerEventType.Release, 80f, 40f)
            fixture.advanceFrames(360L)
            assertTrue(fixture.childDragEvents > 0, "Expected child horizontal drag to handle gesture")
            assertEquals(0, fixture.nextCount)
            assertEquals(0, fixture.prevCount)
        } finally {
            fixture.scene.close()
        }
    }

    @Test
    fun disabledSwipeDoesNotSwitchTracks() {
        val fixture = Fixture(initialEnabled = false)
        try {
            fixture.touch(PointerEventType.Press, 200f, 40f)
            fixture.touch(PointerEventType.Move, 170f, 40f)
            fixture.touch(PointerEventType.Move, 80f, 40f)
            fixture.touch(PointerEventType.Release, 80f, 40f)
            fixture.advanceFrames(360L)
            assertEquals(0, fixture.nextCount)
            assertEquals(0, fixture.prevCount)
        } finally {
            fixture.scene.close()
        }
    }

    private class Fixture(
        initialEnabled: Boolean = true,
        childConsumesHorizontalDrag: Boolean = false,
    ) {
        var enabled by mutableStateOf(initialEnabled)
        var prevCount = 0
        var nextCount = 0
        var clicks = 0
        var childDragEvents = 0
        private var timeMillis = 0L

        val scene = ImageComposeScene(width = 320, height = 160, density = Density(1f)) {
            val controller = rememberInteractiveTrackSwipeController(trackId = "track-1")
            Box(
                Modifier
                    .width(320.dp)
                    .height(160.dp)
                    .interactiveTrackSwipe(
                        enabled = enabled,
                        controller = controller,
                        pageWidthPxProvider = { 320f },
                        canPrev = true,
                        canNext = true,
                        onPrev = { prevCount++ },
                        onNext = { nextCount++ },
                    ),
            ) {
                val childModifier = if (childConsumesHorizontalDrag) {
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                childDragEvents++
                            }
                        }
                } else {
                    Modifier
                        .fillMaxSize()
                        .clickable { clicks++ }
                }
                Box(childModifier)
            }
        }

        init {
            render()
        }

        fun render(dtMs: Long = 20L) {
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

        fun touch(eventType: PointerEventType, x: Float, y: Float, dtMs: Long = 20L) {
            timeMillis += dtMs
            scene.sendPointerEvent(eventType, Offset(x, y), timeMillis = timeMillis, type = PointerType.Touch)
            render(20L)
        }
    }
}
