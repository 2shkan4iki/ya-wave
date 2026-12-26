package com.yawave.app.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class DjCrossoverTest {
    @Test
    fun crossoverHandsBassFromOutgoingToIncomingTrack() {
        val outgoingAtStart = DjCrossover.outgoingGains(0f)
        val outgoingAfterBassSwap = DjCrossover.outgoingGains(0.58f)
        val incomingBeforeBassSwap = DjCrossover.incomingGains(0.44f)
        val incomingAfterBassSwap = DjCrossover.incomingGains(0.58f)

        assertEquals(1f, outgoingAtStart.first)
        assertEquals(0f, outgoingAfterBassSwap.first)
        assertEquals(0f, incomingBeforeBassSwap.first)
        assertEquals(1f, incomingAfterBassSwap.first)
    }
}
