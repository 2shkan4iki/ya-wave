package com.yawave.app.ui.wave

import java.awt.Frame
import kotlin.test.Test
import kotlin.test.assertEquals

class WaveClipVisibilityTest {
    @Test
    fun onlyVisibleWindowsOwnADecoder() {
        val events = mutableListOf<String>()
        val clip = WaveClipVisibility {
            events += "start"
            AutoCloseable { events += "stop" }
        }
        clip.update(showing = false, Frame.NORMAL)
        clip.update(showing = true, Frame.ICONIFIED)
        assertEquals(emptyList(), events)

        clip.update(showing = true, Frame.NORMAL)
        clip.update(showing = true, Frame.MAXIMIZED_BOTH)
        clip.update(showing = true, Frame.MAXIMIZED_BOTH or Frame.ICONIFIED)
        clip.update(showing = false, Frame.NORMAL)
        assertEquals(listOf("start", "stop"), events)

        clip.update(showing = true, Frame.NORMAL)
        clip.update(showing = false, Frame.NORMAL)
        clip.update(showing = true, Frame.NORMAL)
        clip.close()
        assertEquals(List(3) { listOf("start", "stop") }.flatten(), events)
    }
}
