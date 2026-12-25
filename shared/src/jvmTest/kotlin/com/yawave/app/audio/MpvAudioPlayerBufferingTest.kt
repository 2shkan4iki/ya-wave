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

    @Test
    fun startFileAndFileLoadedPreservePendingStartSecUntilTimePosArrives() {
        val player = MpvAudioPlayer()
        try {
            val stateField = MpvAudioPlayer::class.java.getDeclaredField("_state").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val mutableState = stateField.get(player) as MutableStateFlow<AudioPlaybackState>
            MpvAudioPlayer::class.java.getDeclaredField("pendingStartSec").apply { isAccessible = true }.setFloat(player, 42.5f)
            MpvAudioPlayer::class.java.getDeclaredField("desiredPlaying").apply { isAccessible = true }.setBoolean(player, true)
            mutableState.value = AudioPlaybackState(
                status = PlaybackStatus.Loading,
                positionSec = 42.5f,
                buffering = true,
                playbackInstanceId = 7L,
            )
            val event = MpvAudioPlayer::class.java.getDeclaredMethod(
                "handleEvent", JsonObject::class.java, Long::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            fun send(raw: String) {
                event.invoke(player, Json.parseToJsonElement(raw).jsonObject, 0L)
            }

            send("""{"event":"start-file"}""")
            assertEquals(PlaybackStatus.Loading, player.state.value.status)
            assertEquals(42.5f, player.state.value.positionSec, 0.001f)

            send("""{"event":"file-loaded"}""")
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
            assertEquals(42.5f, player.state.value.positionSec, 0.001f)

            send("""{"event":"property-change","name":"time-pos","data":43.25}""")
            assertEquals(43.25f, player.state.value.positionSec, 0.001f)

            send("""{"event":"start-file"}""")
            assertEquals(0f, player.state.value.positionSec, 0.001f)
        } finally {
            player.release()
        }
    }

    @Test
    fun setPlaybackRatePublishesLiveRateAndResetsOnStop() {
        val player = MpvAudioPlayer()
        try {
            player.setPlaybackRate(1.12f, preservePitch = true)
            assertEquals(1.12f, player.state.value.playbackRate, 0.001f)
            player.stop()
            assertEquals(1f, player.state.value.playbackRate, 0.001f)
        } finally {
            player.release()
        }
    }
}
