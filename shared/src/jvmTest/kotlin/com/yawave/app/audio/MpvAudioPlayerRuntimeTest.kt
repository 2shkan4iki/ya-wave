package com.yawave.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MpvAudioPlayerRuntimeTest {

    private fun createSilentWavFile(durationSeconds: Double = 2.0): java.nio.file.Path {
        val sampleRate = 44_100
        val channels = 2
        val bitsPerSample = 16
        val numSamples = (sampleRate * durationSeconds).toInt()
        val dataSize = numSamples * channels * (bitsPerSample / 8)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(sampleRate * channels * (bitsPerSample / 8))
            putShort((channels * (bitsPerSample / 8)).toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }.array()
        val wav = ByteArray(44 + dataSize)
        System.arraycopy(header, 0, wav, 0, 44)
        val path = Files.createTempFile("yawave-test-", ".wav")
        Files.write(path, wav)
        return path
    }

    private fun createKickWavFile(durationSeconds: Double = 2.4): java.nio.file.Path {
        val sampleRate = 48_000
        val channels = 2
        val bitsPerSample = 16
        val numSamples = (sampleRate * durationSeconds).toInt()
        val dataSize = numSamples * channels * (bitsPerSample / 8)
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * channels * (bitsPerSample / 8))
        buf.putShort((channels * (bitsPerSample / 8)).toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate.toDouble()
            val phase = t % 0.5
            // Quiet bed with sharp 80 Hz kick bursts every 0.5s
            val amp = if (phase in 0.15..0.28) 0.85 else 0.03
            val s = (amp * sin(2.0 * PI * 80.0 * t) * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        val path = Files.createTempFile("yawave-kick-", ".wav")
        Files.write(path, buf.array())
        return path
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(50L)
        }
        return predicate()
    }

    @Test
    fun mpvPlayerLoadsPlaysPausesSeeksAndReachesEnd() {
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            return
        }
        val wav = createSilentWavFile(durationSeconds = 2.0)
        try {
            player.setMuted(true)
            player.setVolume(0.5f)
            player.load(wav.toAbsolutePath().toString(), autoPlay = true)

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected Playing state, got ${player.state.value}",
            )

            player.pause()
            assertTrue(
                waitUntil(3_000L) { player.state.value.status == PlaybackStatus.Paused },
                "Expected Paused state, got ${player.state.value}",
            )

            player.seekTo(1.2f)
            assertTrue(
                waitUntil(3_000L) { player.state.value.positionSec >= 1.0f },
                "Expected position >= 1.0f after seek, got ${player.state.value}",
            )

            player.play()
            assertTrue(
                waitUntil(5_000L) { player.state.value.status == PlaybackStatus.Ended },
                "Expected Ended state, got ${player.state.value}",
            )

            // Replaying from Ended should seek to 0 and resume playing
            player.play()
            assertTrue(
                waitUntil(3_000L) {
                    player.state.value.status == PlaybackStatus.Playing && player.state.value.positionSec < 1.0f
                },
                "Expected replay from start, got ${player.state.value}",
            )

            player.stop()
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
        } finally {
            player.release()
            Files.deleteIfExists(wav)
        }
    }

    @Test
    fun mpvCrossfadeIgnoresOutgoingPositionAndEofEvents() {
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            return
        }
        val outgoingWav = createSilentWavFile(durationSeconds = 3.0)
        val incomingWav = createSilentWavFile(durationSeconds = 5.0)
        try {
            player.setMuted(true)
            player.setVolume(0.5f)
            player.load(outgoingWav.toAbsolutePath().toString(), autoPlay = true)

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected outgoing track to reach Playing, got ${player.state.value}",
            )

            // Seek outgoing track near the end so it hits EOF during crossfade
            player.seekTo(2.2f)
            assertTrue(
                waitUntil(3_000L) { player.state.value.positionSec >= 2.0f },
                "Expected outgoing position >= 2.0f after seek, got ${player.state.value}",
            )

            player.crossfadeTo(
                url = incomingWav.toAbsolutePath().toString(),
                durationSec = 1.5f,
                djMode = false,
            )

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected incoming track to reach Playing after crossfade, got ${player.state.value}",
            )

            // Sample state across the entire fade-out window (past outgoing track's EOF at +0.8s)
            val startMs = System.currentTimeMillis()
            var maxObservedPos = 0f
            var sawPrematureEnd = false
            var sawBackwardJump = false
            var prevPos = -1f
            while (System.currentTimeMillis() - startMs < 1_800L) {
                val st = player.state.value
                if (st.status == PlaybackStatus.Ended) {
                    sawPrematureEnd = true
                    break
                }
                if (st.status == PlaybackStatus.Playing) {
                    if (st.positionSec > maxObservedPos) maxObservedPos = st.positionSec
                    if (prevPos >= 0f && st.positionSec + 0.4f < prevPos) {
                        sawBackwardJump = true
                        break
                    }
                    prevPos = st.positionSec
                }
                Thread.sleep(25L)
            }

            assertTrue(!sawPrematureEnd, "Outgoing track EOF prematurely ended incoming track: ${player.state.value}")
            assertTrue(!sawBackwardJump, "Position jumped backward due to stale outgoing mpv reader")
            assertTrue(
                maxObservedPos < 2.2f,
                "Incoming track position leaked outgoing track position (max=$maxObservedPos)",
            )
            assertEquals(PlaybackStatus.Playing, player.state.value.status)

            player.stop()
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
        } finally {
            player.release()
            Files.deleteIfExists(outgoingWav)
            Files.deleteIfExists(incomingWav)
        }
    }

    @Test
    fun mpvPlayerPublishesRealBeatEnergyForKickWavAndZeroForSilence() {
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            return
        }
        val kickWav = createKickWavFile(durationSeconds = 2.4)
        val silentWav = createSilentWavFile(durationSeconds = 1.5)
        try {
            BassMeterBus.clearPcmTap()
            BassMeterBus.setSharpnessRaw(0.35f)
            player.setMuted(true)
            player.setVolume(0.5f)
            player.load(kickWav.toAbsolutePath().toString(), autoPlay = true)

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected kick track to reach Playing, got ${player.state.value}",
            )

            var maxKickEnergy = 0f
            val kickDeadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < kickDeadline) {
                val e = BassMeterBus.currentTargetEnergy()
                if (e > maxKickEnergy) maxKickEnergy = e
                if (maxKickEnergy > 0.45f) break
                Thread.sleep(20L)
            }
            assertTrue(BassMeterBus.hasLivePcmTap, "Expected live audio tap from mpv lavfi filter")
            assertTrue(
                maxKickEnergy > 0.35f,
                "Expected real kick WAV to drive strong beat energy through mpv tap (got $maxKickEnergy)",
            )

            // Pause must immediately reset beat energy
            player.pause()
            assertEquals(0f, BassMeterBus.currentTargetEnergy())

            // Silent WAV must stay at 0 (no synthetic timer fallback)
            player.load(silentWav.toAbsolutePath().toString(), autoPlay = true)
            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected silent track to reach Playing, got ${player.state.value}",
            )
            var maxSilentEnergy = 0f
            val silentDeadline = System.currentTimeMillis() + 900L
            while (System.currentTimeMillis() < silentDeadline) {
                val e = BassMeterBus.currentTargetEnergy()
                if (e > maxSilentEnergy) maxSilentEnergy = e
                Thread.sleep(25L)
            }
            assertEquals(
                0f,
                maxSilentEnergy,
                "Silent WAV must produce 0 beat energy (got $maxSilentEnergy)",
            )

            player.stop()
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
        } finally {
            player.release()
            BassMeterBus.reset()
            Files.deleteIfExists(kickWav)
            Files.deleteIfExists(silentWav)
        }
    }
}
