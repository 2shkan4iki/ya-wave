package com.yawave.app.audio

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AndroidAudioPlayerRuntimeTest {
    @Test
    fun crossfadeKeepsBothLocalTracksPlayingAndPausesBothStreams() {
        verifyLocalCrossfade(djMode = false)
    }

    @Test
    fun djMixKeepsBothLocalTracksPlayingAndPausesBothStreams() {
        verifyLocalCrossfade(djMode = true)
    }

    @Test
    fun failedIncomingLoadKeepsOutgoingTrackPlaying() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val audio = AndroidAudioPlayer(
            contextProvider = { instrumentation.targetContext.applicationContext },
        )
        val outgoingFile = createSilentWavFile(6)
        val missingIncomingFile = File(outgoingFile.parentFile, "missing-crossfade-input.wav")
        try {
            instrumentation.runOnMainSync {
                audio.setMuted(true)
                audio.load(outgoingFile.absolutePath)
            }
            await { audio.state.value.status == PlaybackStatus.Playing }
            instrumentation.runOnMainSync {
                audio.crossfadeTo(missingIncomingFile.absolutePath, durationSec = 2f, djMode = true)
            }
            await { audio.state.value.status == PlaybackStatus.Playing && audio.state.value.error != null }
            instrumentation.runOnMainSync {
                assertEquals(
                    PlaybackStatus.Playing,
                    audio.state.value.status,
                    "A failed incoming track must leave the outgoing track playing",
                )
                audio.stop()
            }
        } finally {
            instrumentation.runOnMainSync { audio.release() }
            outgoingFile.delete()
            missingIncomingFile.delete()
        }
    }

    private fun verifyLocalCrossfade(djMode: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val audio = AndroidAudioPlayer(
            contextProvider = { instrumentation.targetContext.applicationContext },
        )
        val outgoingFile = createSilentWavFile(6)
        val incomingFile = createSilentWavFile(8)
        try {
            instrumentation.runOnMainSync {
                audio.setMuted(true)
                audio.load(outgoingFile.absolutePath)
            }
            await { audio.state.value.status == PlaybackStatus.Playing }
            instrumentation.runOnMainSync {
                audio.crossfadeTo(incomingFile.absolutePath, durationSec = 2f, djMode = djMode)
            }
            await { audio.state.value.status == PlaybackStatus.Playing && audio.state.value.durationSec > 7f }
            instrumentation.runOnMainSync {
                audio.pause()
            }
            await { audio.state.value.status == PlaybackStatus.Paused }
            Thread.sleep(2_200L)
            instrumentation.runOnMainSync {
                assertEquals(
                    PlaybackStatus.Paused,
                    audio.state.value.status,
                    "Pausing must freeze the transition envelope",
                )
                audio.play()
            }
            await { audio.state.value.status == PlaybackStatus.Playing }
            Thread.sleep(2_300L)
            assertEquals(PlaybackStatus.Playing, audio.state.value.status)
            assertTrue(audio.state.value.durationSec > 7f, "Outgoing EOF must not replace incoming state")
            instrumentation.runOnMainSync { audio.stop() }
            assertEquals(PlaybackStatus.Idle, audio.state.value.status)
        } finally {
            instrumentation.runOnMainSync { audio.release() }
            outgoingFile.delete()
            incomingFile.delete()
        }
    }

    private fun createSilentWavFile(durationSec: Int): File {
        val sampleRate = 8_000
        val dataBytes = sampleRate * durationSec * 2
        val bytes = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataBytes)
        }.array()
        return File.createTempFile(
            "yawave-crossfade-",
            ".wav",
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        ).apply { writeBytes(bytes) }
    }

    private fun await(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(25L)
        }
        assertTrue(predicate(), "Timed out waiting for Android audio playback")
    }
}
