package com.yawave.app.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class PlatformTrackAnalyzerJvmTest {

    @Test
    fun analyzesSynthetic120BpmWavViaFfmpeg() = runBlocking {
        if (DesktopMediaTools().ffmpeg() == null) return@runBlocking

        val wavFile = Files.createTempFile("yawave-dj-test-120bpm-", ".wav").toFile()
        try {
            writeSynthetic120BpmWav(wavFile, durationSec = 12)
            val profile = PlatformTrackAnalyzer.analyzeTrack(
                trackId = "jvm-test-120bpm",
                urlOrPath = wavFile.absolutePath,
                userAgent = "",
                durationHintSec = 12f,
            )

            assertNotNull(profile)
            assertTrue(profile.isFullAnalysis)
            assertTrue(profile.durationSec in 11f..13f, "durationSec=${profile.durationSec}")
            assertEquals(128, profile.energyCurve.size)
            val bpm = profile.bpm
            assertNotNull(bpm, "Expected non-null BPM for 120 BPM synthetic WAV")
            assertTrue(bpm in 114f..126f, "Expected BPM in 114..126, got $bpm")
        } finally {
            wavFile.delete()
        }
    }

    @Test
    fun returnsNullForTooShortWavOrMissingFile() = runBlocking {
        if (DesktopMediaTools().ffmpeg() == null) return@runBlocking

        val shortWav = Files.createTempFile("yawave-dj-short-", ".wav").toFile()
        try {
            writeSynthetic120BpmWav(shortWav, durationSec = 1)
            val shortProfile = PlatformTrackAnalyzer.analyzeTrack(
                trackId = "jvm-test-short",
                urlOrPath = shortWav.absolutePath,
                userAgent = "",
                durationHintSec = 1f,
            )
            assertNull(shortProfile)

            val missingProfile = PlatformTrackAnalyzer.analyzeTrack(
                trackId = "jvm-test-missing",
                urlOrPath = File(shortWav.parentFile, "nonexistent-yawave-track.wav").absolutePath,
                userAgent = "",
                durationHintSec = 0f,
            )
            assertNull(missingProfile)
        } finally {
            shortWav.delete()
        }
    }

    private fun writeSynthetic120BpmWav(target: File, durationSec: Int) {
        val sampleRate = 8000
        val totalSamples = durationSec * sampleRate
        val beatPeriodSec = 60.0 / 120.0
        val dataBytes = totalSamples * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)

        // Standard 44-byte PCM WAV header (mono, 8 kHz, 16-bit LE)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM fmt chunk size
        buf.putShort(1) // PCM format
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2) // byte rate
        buf.putShort(2) // block align
        buf.putShort(16) // bits per sample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val beatIdx = (t / beatPeriodSec).toInt()
            val tInBeat = t - beatIdx * beatPeriodSec
            val kickEnv = exp(-tInBeat * 18.0)
            val kickFreq = 58.0 + 70.0 * exp(-tInBeat * 35.0)
            val kick = kickEnv * sin(2.0 * PI * kickFreq * tInBeat) * 0.72
            val melody = 0.16 * sin(2.0 * PI * 440.0 * t)
            val hat = 0.08 * exp(-((t % (beatPeriodSec * 0.5)) * 40.0)) * sin(2.0 * PI * 2600.0 * t)
            val sample = (kick + melody + hat).coerceIn(-0.98, 0.98)
            buf.putShort((sample * 32767.0).roundToInt().toShort())
        }

        target.writeBytes(buf.array())
    }
}
