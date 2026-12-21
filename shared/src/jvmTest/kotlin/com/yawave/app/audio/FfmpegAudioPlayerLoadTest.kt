package com.yawave.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class FfmpegAudioPlayerLoadTest {

    @Test
    fun loadWithAutoPlayFalseTransitionsToPausedAndSeekWhilePausedStaysReady() = runBlocking {
        val ffmpeg = DesktopMediaTools().ffmpeg() ?: return@runBlocking
        if (!hasOutputLine()) return@runBlocking

        val wav = createSilentWavFile(durationSec = 1)
        val player = FfmpegAudioPlayer(ffmpeg)
        try {
            player.load(url = wav.toAbsolutePath().toString(), userAgent = "", autoPlay = false, expectFlac = false)

            val loaded = withTimeoutOrNull(5_000L) {
                player.state.first { s ->
                    s.status == PlaybackStatus.Error ||
                        (s.status != PlaybackStatus.Loading && s.status != PlaybackStatus.Idle && !s.buffering)
                }
            }
            assertNotNull(loaded, "FfmpegAudioPlayer must leave Loading state when autoPlay = false (was ${player.state.value})")
            assertEquals(PlaybackStatus.Paused, loaded.status)
            assertFalse(loaded.buffering)

            val initialInstanceId = loaded.playbackInstanceId
            player.seekTo(0.2f)
            val seeked = withTimeoutOrNull(5_000L) {
                player.state.first { s ->
                    s.positionSec >= 0.19f &&
                        (s.status == PlaybackStatus.Error ||
                            (s.status != PlaybackStatus.Loading && s.status != PlaybackStatus.Idle && !s.buffering))
                }
            }
            assertNotNull(seeked, "FfmpegAudioPlayer must leave Loading state when seeking while paused (was ${player.state.value})")
            assertEquals(PlaybackStatus.Paused, seeked.status)
            assertFalse(seeked.buffering)
            assertEquals(0.2f, seeked.positionSec, 0.01f)
            assertEquals(initialInstanceId, seeked.playbackInstanceId, "seekTo must preserve playbackInstanceId so AppStore keeps observing the track")
            assertEquals(350L, player.recommendedFallbackHardSeekThresholdMs)
            assertTrue(
                kotlin.math.abs(player.exactPositionMs() - 200L) <= 20L,
                "Expected exactPositionMs near 200ms after paused seek, got ${player.exactPositionMs()}",
            )

            player.load(url = wav.toAbsolutePath().toString(), userAgent = "", autoPlay = false, expectFlac = false)
            val reloaded = withTimeoutOrNull(5_000L) {
                player.state.first { s ->
                    s.playbackInstanceId > initialInstanceId &&
                        (s.status == PlaybackStatus.Error ||
                            (s.status != PlaybackStatus.Loading && s.status != PlaybackStatus.Idle && !s.buffering))
                }
            }
            assertNotNull(reloaded, "Loading a new track must increment playbackInstanceId (was ${player.state.value})")
            assertTrue(reloaded.playbackInstanceId > initialInstanceId)
        } finally {
            player.release()
            Files.deleteIfExists(wav)
        }
    }

    @Test
    fun loadMissingFileWithAutoPlayFalseReportsErrorImmediately() = runBlocking {
        val ffmpeg = DesktopMediaTools().ffmpeg() ?: return@runBlocking
        if (!hasOutputLine()) return@runBlocking

        val missing = Files.createTempFile("yawave-missing-", ".wav")
        Files.deleteIfExists(missing)
        val player = FfmpegAudioPlayer(ffmpeg)
        try {
            player.load(url = missing.toAbsolutePath().toString(), userAgent = "", autoPlay = false, expectFlac = false)

            val failed = withTimeoutOrNull(5_000L) {
                player.state.first { s ->
                    s.status == PlaybackStatus.Error ||
                        (s.status != PlaybackStatus.Loading && s.status != PlaybackStatus.Idle && !s.buffering)
                }
            }
            assertNotNull(failed, "FfmpegAudioPlayer must fail fast on missing file when autoPlay = false (was ${player.state.value})")
            assertEquals(PlaybackStatus.Error, failed.status)
            assertTrue(!failed.error.isNullOrBlank(), "Error state must include a diagnostic message")
        } finally {
            player.release()
        }
    }

    private fun hasOutputLine(): Boolean {
        val format = AudioFormat(48_000f, 16, 2, true, false)
        val info = DataLine.Info(SourceDataLine::class.java, format)
        return AudioSystem.isLineSupported(info)
    }

    private fun createSilentWavFile(durationSec: Int): java.nio.file.Path {
        val sampleRate = 48_000
        val channels = 2
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = byteRate * durationSec
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1) // PCM
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        val path = Files.createTempFile("yawave-ffmpeg-test-", ".wav")
        Files.write(path, buffer.array())
        return path
    }
}
