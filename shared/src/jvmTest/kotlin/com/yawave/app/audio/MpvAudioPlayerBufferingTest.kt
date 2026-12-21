package com.yawave.app.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class MpvAudioPlayerBufferingTest {
    @Test
    fun cacheWaitReportsBufferingForCurrentPlaybackAndIgnoresStaleProcess() {
        val player = MpvAudioPlayer()
        try {
            val stateField = MpvAudioPlayer::class.java.getDeclaredField("_state").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val mutableState = stateField.get(player) as MutableStateFlow<AudioPlaybackState>
            mutableState.value = AudioPlaybackState(status = PlaybackStatus.Playing, playbackInstanceId = 42L)
            MpvAudioPlayer::class.java.getDeclaredField("desiredPlaying").apply { isAccessible = true }.setBoolean(player, true)
            val event = MpvAudioPlayer::class.java.getDeclaredMethod(
                "handleEvent", JsonObject::class.java, Long::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            fun send(raw: String, session: Long = 0L) {
                event.invoke(player, Json.parseToJsonElement(raw).jsonObject, session)
            }

            send("""{"event":"property-change","name":"paused-for-cache","data":true}""")
            assertTrue(player.state.value.buffering)
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertEquals(42L, player.state.value.playbackInstanceId)
            send("""{"event":"property-change","name":"paused-for-cache","data":false}""", session = 1L)
            assertTrue(player.state.value.buffering)
            send("""{"event":"property-change","name":"demuxer-cache-time","data":12.5}""")
            assertEquals(12.5f, player.state.value.bufferedPositionSec)
            send("""{"event":"property-change","name":"paused-for-cache","data":false}""")
            assertFalse(player.state.value.buffering)
            send("""{"event":"end-file","reason":"eof"}""")
            assertEquals(PlaybackStatus.Ended, player.state.value.status)
            assertFalse(player.state.value.buffering)
        } finally {
            player.release()
        }
    }
}
