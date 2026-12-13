package com.yawave.app.audio

import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MpvAudioPlayerRuntimeTest {

    @Test
    fun unusedMpvBeatPacerWaitsWithoutPeriodicWakeups() {
        val existingThreads = Thread.getAllStackTraces().keys
        val player = MpvAudioPlayer()
        try {
            assertTrue(waitUntil(1_000L) {
                Thread.getAllStackTraces().keys.any {
                    it !in existingThreads && it.name == "yawave-mpv-beat-pacer" && it.state == Thread.State.WAITING
                }
            }, "Unused beat pacer should wait for an event instead of waking on a timer")
        } finally {
            player.release()
        }
    }

    @Test
    fun mpvBeatCaptureFollowsSettingDuringPlayback() {
        val previousCapture = BassMeterBus.captureEnabled
        BassMeterBus.captureEnabled = false
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            BassMeterBus.captureEnabled = previousCapture
            return
        }
        val wav = createKickWavFile(durationSeconds = 8.0)
        try {
            BassMeterBus.clearPcmTap()
            player.setMuted(true)
            player.load(wav.toString(), autoPlay = true)
            assertTrue(waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing })
            Thread.sleep(400L)
            assertFalse(BassMeterBus.hasLivePcmTap, "Disabled effects should not analyze audio")

            BassMeterBus.captureEnabled = true
            assertTrue(waitUntil(2_000L) { BassMeterBus.currentTargetEnergy() > 0.35f },
                "Enabling the effect should attach audio analysis to the current track")

            BassMeterBus.captureEnabled = false
            assertTrue(waitUntil(1_000L) { !BassMeterBus.hasLivePcmTap },
                "Disabling the effect should detach audio analysis and clear its result")
            assertEquals(0f, BassMeterBus.currentTargetEnergy())
            assertEquals(PlaybackStatus.Playing, player.state.value.status)
        } finally {
            player.release()
            BassMeterBus.captureEnabled = previousCapture
            BassMeterBus.clearPcmTap()
            Files.deleteIfExists(wav)
        }
    }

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
            val instanceId = player.state.value.playbackInstanceId
            assertTrue(instanceId > 0L)

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected Playing state, got ${player.state.value}",
            )

            player.pause()
            assertTrue(
                waitUntil(3_000L) { player.state.value.status == PlaybackStatus.Paused },
                "Expected Paused state, got ${player.state.value}",
            )
            assertEquals(instanceId, player.state.value.playbackInstanceId)
            assertTrue(!player.state.value.buffering)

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
    fun mpvCrossfadeV2HonorsSeekToSecCueIn() {
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            return
        }
        val wav1 = createSilentWavFile(durationSeconds = 20.0)
        val wav2 = createSilentWavFile(durationSeconds = 20.0)
        try {
            player.setMuted(true)
            player.setVolume(0.5f)
            player.load(wav1.toAbsolutePath().toString(), autoPlay = true)

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected outgoing track to reach Playing, got ${player.state.value}",
            )

            player.crossfadeTo(
                url = wav2.toAbsolutePath().toString(),
                durationSec = 2.0f,
                djMode = true,
                djSettings = DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2),
                seekToSec = 10.0f,
                outgoingBpm = null,
                incomingBpm = null,
                incomingGainTrim = null,
            )

            assertTrue(
                waitUntil(6_000L) {
                    player.state.value.status == PlaybackStatus.Playing &&
                        player.state.value.positionSec >= 9.0f
                },
                "Expected incoming track to start Playing cued at >= 9.0s, got ${player.state.value}",
            )
            Thread.sleep(300L)
            assertTrue(
                player.state.value.positionSec >= 9.0f,
                "Expected incoming track position to stay >= 9.0s, got ${player.state.value}",
            )

            player.load(wav1.toAbsolutePath().toString(), autoPlay = true)
            assertTrue(
                waitUntil(6_000L) {
                    player.state.value.status == PlaybackStatus.Playing &&
                        player.state.value.positionSec < 3.0f
                },
                "Expected subsequent load() to reset start to none and start < 3.0s, got ${player.state.value}",
            )
            Thread.sleep(300L)
            assertTrue(
                player.state.value.positionSec < 3.0f,
                "Expected subsequent load() position to remain < 3.0s, got ${player.state.value}",
            )

            player.stop()
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
        } finally {
            player.release()
            Files.deleteIfExists(wav1)
            Files.deleteIfExists(wav2)
        }
    }

    @Test
    fun mpvPlayerPublishesRealBeatEnergyForKickWavAndZeroForSilence() {
        val previousCapture = BassMeterBus.captureEnabled
        BassMeterBus.captureEnabled = true
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            BassMeterBus.captureEnabled = previousCapture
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
            BassMeterBus.captureEnabled = previousCapture
            BassMeterBus.reset()
            Files.deleteIfExists(kickWav)
            Files.deleteIfExists(silentWav)
        }
    }

    @Test
    fun mpvBeatTimelineAlignsBurstsToAudibleClockAndPreservesShortKicks() {
        val timeline = MpvBeatTimeline()
        // Simulate mpv lavfi bursting 4 frames (~85ms) in <1ms, 300ms ahead of audible time-pos
        timeline.enqueue(ptsSec = 1.00, targetEnergy = 0.92f)
        timeline.enqueue(ptsSec = 1.02, targetEnergy = 0.05f)
        timeline.enqueue(ptsSec = 1.04, targetEnergy = 0.00f)
        timeline.enqueue(ptsSec = 1.06, targetEnergy = 0.00f)

        val t0 = 10_000_000_000L
        // Audible playback is at 0.70s — kick at 1.00s MUST NOT fire early
        timeline.updatePlaybackClock(timePosSec = 0.70, nowNanos = t0)
        assertEquals(null, timeline.pollDueTarget(t0 + 10_000_000L))

        // Audible playback reaches 1.005s — kick at 1.00s MUST fire (not overwritten by 1.06s!)
        timeline.updatePlaybackClock(timePosSec = 1.005, nowNanos = t0 + 305_000_000L)
        assertEquals(0.92f, timeline.pollDueTarget(t0 + 305_000_000L))

        // Audible playback reaches 1.065s — later quiet frames drain cleanly
        assertEquals(0.05f, timeline.pollDueTarget(t0 + 365_000_000L))

        // Backward PTS jump (seek) discards stale future entries
        timeline.enqueue(ptsSec = 2.00, targetEnergy = 0.80f)
        timeline.enqueue(ptsSec = 0.20, targetEnergy = 0.40f)
        timeline.updatePlaybackClock(timePosSec = 0.25, nowNanos = t0 + 500_000_000L)
        assertEquals(0.40f, timeline.pollDueTarget(t0 + 500_000_000L))
        assertEquals(null, timeline.pollDueTarget(t0 + 510_000_000L))
    }

    @Test
    fun mpvBeatTimelineLeadCompensatesVisualLatencyWithoutEarlyBursting() {
        val lead = MpvAudioPlayer.VISUAL_SYNC_LEAD_SEC
        val timeline = MpvBeatTimeline(leadSec = lead)
        timeline.enqueue(ptsSec = 1.00, targetEnergy = 0.90f)
        timeline.enqueue(ptsSec = 1.04, targetEnergy = 0.05f)

        val t0 = 20_000_000_000L
        // 300ms before kick: must NOT fire early even with visual lead
        timeline.updatePlaybackClock(timePosSec = 0.70, nowNanos = t0)
        assertEquals(null, timeline.pollDueTarget(t0))
        assertTrue(timeline.millisUntilNext(t0) in 1L..12L)

        // At 1.00 - lead (e.g. 0.935s): kick fires right on time to compensate for smoother/vsync latency
        val leadTimePos = 1.00 - lead
        timeline.updatePlaybackClock(timePosSec = leadTimePos, nowNanos = t0 + 235_000_000L)
        assertEquals(0.90f, timeline.pollDueTarget(t0 + 235_000_000L))
    }

    @Test
    fun mpvPlayerDelaysEarlyDecodedKickUntilAudiblePlaybackTime() {
        val previousCapture = BassMeterBus.captureEnabled
        BassMeterBus.captureEnabled = true
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            BassMeterBus.captureEnabled = previousCapture
            return
        }
        // Build a 2.2s WAV: quiet 80Hz bed until 1.0s, then a single strong kick at 1.00s..1.14s
        val sr = 48_000
        val numSamples = (sr * 2.2).toInt()
        val dataSize = numSamples * 4
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(2)
        buf.putInt(sr)
        buf.putInt(sr * 4)
        buf.putShort(4)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sr.toDouble()
            val amp = if (t in 1.00..1.14) 0.85 else 0.025
            val s = (amp * sin(2.0 * PI * 80.0 * t) * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        val wav = Files.createTempFile("yawave-single-kick-", ".wav")
        Files.write(wav, buf.array())
        try {
            BassMeterBus.clearPcmTap()
            BassMeterBus.setSharpnessRaw(0.35f)
            player.setMuted(true)
            player.setVolume(0.5f)
            player.load(wav.toAbsolutePath().toString(), autoPlay = true)

            assertTrue(
                waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing },
                "Expected single-kick track to reach Playing, got ${player.state.value}",
            )

            var maxBeforeKick = 0f
            var maxDuringKick = 0f
            val deadline = System.currentTimeMillis() + 2_600L
            while (System.currentTimeMillis() < deadline) {
                val pos = player.state.value.positionSec
                val e = BassMeterBus.currentTargetEnergy()
                if (pos in 0.15f..0.75f && e > maxBeforeKick) {
                    maxBeforeKick = e
                }
                if (pos in 0.90f..1.25f && e > maxDuringKick) {
                    maxDuringKick = e
                }
                if (pos > 1.45f) break
                Thread.sleep(10L)
            }
            assertTrue(
                maxBeforeKick < 0.25f,
                "Kick at 1.0s fired too early before audible playback (maxBeforeKick=$maxBeforeKick)",
            )
            assertTrue(
                maxDuringKick > 0.35f,
                "Expected kick at 1.0s to peak tightly around audible window 0.90..1.25s (got $maxDuringKick)",
            )
            player.stop()
        } finally {
            player.release()
            BassMeterBus.captureEnabled = previousCapture
            BassMeterBus.reset()
            Files.deleteIfExists(wav)
        }
    }

    @Test
    fun mpvCrossfadeStopsOutgoingProcessImmediatelyOnLoadStopAndSeek() {
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            return
        }
        val wavA = createSilentWavFile(durationSeconds = 6.0)
        val wavB = createSilentWavFile(durationSeconds = 6.0)
        val wavC = createSilentWavFile(durationSeconds = 6.0)
        val outgoingFadeField = MpvAudioPlayer::class.java.getDeclaredField("outgoingFade").apply { isAccessible = true }
        val fadeInFactorField = MpvAudioPlayer::class.java.getDeclaredField("fadeInGainFactor").apply { isAccessible = true }
        try {
            player.setMuted(true)
            player.load(wavA.toAbsolutePath().toString(), autoPlay = true)
            assertTrue(waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing })

            // 1) crossfadeTo -> load() must immediately kill outgoing process and restore fadeInGainFactor
            player.crossfadeTo(wavB.toAbsolutePath().toString(), durationSec = 8.0f, djMode = true)
            assertTrue(waitUntil(3_000L) { outgoingFadeField.get(player) != null })
            val session1 = outgoingFadeField.get(player)!!
            val proc1 = session1.javaClass.getDeclaredMethod("getProcess").apply { isAccessible = true }.invoke(session1) as Process
            assertTrue(proc1.isAlive)

            player.load(wavC.toAbsolutePath().toString(), autoPlay = true)
            assertEquals(null, outgoingFadeField.get(player))
            assertTrue(waitUntil(1_500L) { !proc1.isAlive }, "Outgoing mpv process should exit immediately on load()")
            assertTrue(waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing })
            assertEquals(1f, fadeInFactorField.getFloat(player), 0.001f)

            // 2) crossfadeTo -> seekTo() must immediately kill outgoing process and restore fadeInGainFactor
            player.crossfadeTo(wavA.toAbsolutePath().toString(), durationSec = 8.0f, djMode = true)
            assertTrue(waitUntil(3_000L) { outgoingFadeField.get(player) != null })
            val session2 = outgoingFadeField.get(player)!!
            val proc2 = session2.javaClass.getDeclaredMethod("getProcess").apply { isAccessible = true }.invoke(session2) as Process
            assertTrue(waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing })

            player.seekTo(1.0f)
            assertEquals(null, outgoingFadeField.get(player))
            assertTrue(waitUntil(1_500L) { !proc2.isAlive }, "Outgoing mpv process should exit immediately on seekTo()")
            assertTrue(waitUntil(1_500L) { fadeInFactorField.getFloat(player) >= 0.999f })

            // 3) crossfadeTo -> stop() must immediately kill outgoing process
            player.crossfadeTo(wavB.toAbsolutePath().toString(), durationSec = 8.0f, djMode = false)
            assertTrue(waitUntil(3_000L) { outgoingFadeField.get(player) != null })
            val session3 = outgoingFadeField.get(player)!!
            val proc3 = session3.javaClass.getDeclaredMethod("getProcess").apply { isAccessible = true }.invoke(session3) as Process

            player.stop()
            assertEquals(null, outgoingFadeField.get(player))
            assertTrue(waitUntil(1_500L) { !proc3.isAlive }, "Outgoing mpv process should exit immediately on stop()")
            assertEquals(PlaybackStatus.Idle, player.state.value.status)
        } finally {
            player.release()
            Files.deleteIfExists(wavA)
            Files.deleteIfExists(wavB)
            Files.deleteIfExists(wavC)
        }
    }

    @Test
    fun mpvCrossfadePausesAndResumesOutgoingAndFadeIn() {
        val player = createAudioPlayer()
        if (player !is MpvAudioPlayer) {
            player.release()
            return
        }
        val wavA = createSilentWavFile(durationSeconds = 6.0)
        val wavB = createSilentWavFile(durationSeconds = 6.0)
        val outgoingFadeField = MpvAudioPlayer::class.java.getDeclaredField("outgoingFade").apply { isAccessible = true }
        val fadeInFactorField = MpvAudioPlayer::class.java.getDeclaredField("fadeInGainFactor").apply { isAccessible = true }
        try {
            player.setMuted(true)
            player.load(wavA.toAbsolutePath().toString(), autoPlay = true)
            assertTrue(waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing })

            player.crossfadeTo(wavB.toAbsolutePath().toString(), durationSec = 4.0f, djMode = false)
            assertTrue(waitUntil(3_000L) { outgoingFadeField.get(player) != null })
            assertTrue(waitUntil(6_000L) { player.state.value.status == PlaybackStatus.Playing })

            val session = outgoingFadeField.get(player)!!
            val getPaused = session.javaClass.getDeclaredMethod("getPaused").apply { isAccessible = true }
            val proc = session.javaClass.getDeclaredMethod("getProcess").apply { isAccessible = true }.invoke(session) as Process

            player.pause()
            assertTrue(waitUntil(2_000L) { player.state.value.status == PlaybackStatus.Paused })
            assertTrue(getPaused.invoke(session) as Boolean)
            assertTrue(proc.isAlive)

            val factorWhenPaused = fadeInFactorField.getFloat(player)
            Thread.sleep(350L)
            assertEquals(
                factorWhenPaused,
                fadeInFactorField.getFloat(player),
                0.001f,
                "Incoming fade-in should freeze while paused",
            )
            assertTrue(proc.isAlive, "Paused outgoing session should remain alive until resumed or stopped")

            player.play()
            assertTrue(waitUntil(2_000L) { player.state.value.status == PlaybackStatus.Playing })
            assertFalse(getPaused.invoke(session) as Boolean)

            player.stop()
            assertTrue(waitUntil(1_500L) { !proc.isAlive })
        } finally {
            player.release()
            Files.deleteIfExists(wavA)
            Files.deleteIfExists(wavB)
        }
    }

    @Test
    fun mpvOutgoingFadeSessionRespondsToPauseMuteVolumeAndLoadWithoutMpvBinary() {
        val player = MpvAudioPlayer()
        val alive = AtomicBoolean(true)
        val fakeProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = if (alive.get()) throw IllegalThreadStateException() else 0
            override fun destroy() { alive.set(false) }
            override fun destroyForcibly(): Process {
                alive.set(false)
                return this
            }
            override fun isAlive(): Boolean = alive.get()
        }
        val commands = java.util.Collections.synchronizedList(mutableListOf<String>())
        val lineWriter = object : java.io.Writer() {
            private val buf = StringBuilder()
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                synchronized(commands) {
                    buf.appendRange(cbuf, off, off + len)
                }
            }
            override fun flush() {
                synchronized(commands) {
                    var idx = buf.indexOf('\n')
                    while (idx >= 0) {
                        val line = buf.substring(0, idx).trim()
                        if (line.isNotEmpty()) commands.add(line)
                        buf.delete(0, idx + 1)
                        idx = buf.indexOf('\n')
                    }
                }
            }
            override fun close() = flush()
        }
        val bufferedWriter = BufferedWriter(lineWriter)
        val outgoingFadeField = MpvAudioPlayer::class.java.getDeclaredField("outgoingFade").apply { isAccessible = true }
        val spawnMethod = MpvAudioPlayer::class.java.getDeclaredMethod(
            "spawnMpvFadeOut",
            Process::class.java,
            BufferedWriter::class.java,
            java.nio.channels.SocketChannel::class.java,
            Path::class.java,
            Float::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val loadSeqField = MpvAudioPlayer::class.java.getDeclaredField("loadSeq").apply { isAccessible = true }

        try {
            val seq = (loadSeqField.get(player) as java.util.concurrent.atomic.AtomicLong).get()
            spawnMethod.invoke(player, fakeProc, bufferedWriter, null, null, 6.0f, false, seq, false)
            assertTrue(waitUntil(1_000L) { outgoingFadeField.get(player) != null })

            player.setMuted(true)
            assertTrue(waitUntil(1_000L) { synchronized(commands) { commands.any { it.contains(""""mute",true""") } } })

            player.setMuted(false)
            player.setVolume(0.5f)
            assertTrue(waitUntil(1_000L) { synchronized(commands) { commands.any { it.contains(""""mute",false""") } } })

            player.pause()
            assertTrue(waitUntil(1_000L) { synchronized(commands) { commands.any { it.contains(""""pause",true""") } } })
            Thread.sleep(60L)
            val countWhilePaused = synchronized(commands) { commands.size }
            Thread.sleep(200L)
            assertEquals(countWhilePaused, synchronized(commands) { commands.size }, "Fade-out must not send gain steps while paused")

            player.play()
            assertTrue(waitUntil(1_000L) { synchronized(commands) { commands.any { it.contains(""""pause",false""") } } })

            player.stop()
            assertEquals(null, outgoingFadeField.get(player))
            assertFalse(alive.get(), "stop() must destroy outgoing process")
            assertTrue(synchronized(commands) { commands.any { it.contains(""""quit"""") } })
        } finally {
            player.release()
        }
    }
}
