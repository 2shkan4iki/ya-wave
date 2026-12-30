package com.yawave.app.lyrics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsAlignmentCoreTest {

    @Test
    fun kaldiFbankProducesFiniteFeaturesWithExpectedShape() {
        val sr = KaldiFbankExtractor.SAMPLE_RATE
        // 1 second of 440 Hz + 880 Hz tone
        val wav = FloatArray(sr) { i ->
            (0.5 * sin(2.0 * PI * 440.0 * i / sr) + 0.25 * sin(2.0 * PI * 880.0 * i / sr)).toFloat()
        }
        val res = KaldiFbankExtractor.extract(wav)
        assertTrue(res.numFrames in 99..102, "Expected ~100 frames for 1s audio, got ${res.numFrames}")
        assertEquals(res.numFrames * KaldiFbankExtractor.NUM_MEL_BINS, res.features.size)
        assertTrue(res.features.all { it.isFinite() }, "All fbank values must be finite")

        // Verify higher energy around 440 Hz mel bin than near 7000 Hz
        val midFrame = res.numFrames / 2
        val lowBinEnergy = res.features[midFrame * 80 + 10]
        val highBinEnergy = res.features[midFrame * 80 + 75]
        assertTrue(lowBinEnergy > highBinEnergy + 3.0f, "Expected 440 Hz bin ($lowBinEnergy) >> 7 kHz bin ($highBinEnergy)")
    }

    @Test
    fun vocalBandFilterAttenuatesSubBassAndPreservesMidrange() {
        val sr = KaldiFbankExtractor.SAMPLE_RATE
        val subBass = FloatArray(sr) { i -> sin(2.0 * PI * 40.0 * i / sr).toFloat() }
        val vocalMid = FloatArray(sr) { i -> sin(2.0 * PI * 1000.0 * i / sr).toFloat() }

        KaldiFbankExtractor.applyVocalBandFilterInPlace(subBass, sr)
        KaldiFbankExtractor.applyVocalBandFilterInPlace(vocalMid, sr)

        val rmsSub = subBass.drop(2000).map { it * it }.average()
        val rmsMid = vocalMid.drop(2000).map { it * it }.average()
        assertTrue(rmsSub < 0.02, "40 Hz sub-bass should be strongly attenuated, got rms^2=$rmsSub")
        assertTrue(rmsMid > 0.35, "1000 Hz vocal midrange should pass cleanly, got rms^2=$rmsMid")
    }

    @Test
    fun detectLanguageHandlesRussianEnglishUkrainianAndMixed() {
        assertEquals("en", LyricsTextAligner.detectLanguage(listOf("Lay awake at night", "Wondering how could I")))
        assertEquals("ru", LyricsTextAligner.detectLanguage(listOf("Ночь улица фонарь аптека", "Бессмысленный и тусклый свет")))
        assertEquals("ru", LyricsTextAligner.detectLanguage(listOf("Привет мир", "Let's go baby tonight")))
        assertEquals("uk", LyricsTextAligner.detectLanguage(listOf("Ще не вмерла України і слава і воля")))
    }

    @Test
    fun languageMaskUnmasksEnglishAlongWithRussianWhenFirstBlockAll() {
        val cfg = TinyAsrModelConfig(
            languageSlots = mapOf("en" to 0, "ru" to 1, "uk" to 2),
            sharedVocabSize = 4,
            languageVocabSize = 4,
            firstBlockAll = true,
            languageCharacters = mapOf("uk" to "ґҐ"),
        )
        val tokens = listOf(
            "<blk>", "<sos>", "<unk>", "▁", // shared 0..3
            "▁the", "▁a", "in", "re",       // en 4..7
            "▁и", "▁в", "на", "то",          // ru 8..11
            "▁і", "ґа", "та", "но",          // uk 12..15
        )
        val ruMask = buildTinyAsrLanguageMask(tokens, cfg, "ru")
        assertFalse(ruMask[0])  // shared
        assertFalse(ruMask[4])  // en unmasked via first_block_all
        assertFalse(ruMask[8])  // ru unmasked
        assertTrue(ruMask[12])  // uk masked

        val enMask = buildTinyAsrLanguageMask(tokens, cfg, "en")
        assertFalse(enMask[4])  // en unmasked
        assertTrue(enMask[8])   // ru masked
    }

    @Test
    fun alignerMapsRussianAndMixedLyricsAccurately() {
        val plain = listOf(
            "Ничьих не требуя похвал",
            "Счастлив уж я надеждой сладкой",
            "Что дева с трепетом любви",
            "Посмотрит может быть украдкой",
        )
        // Simulated noisy ASR pieces with realistic timestamps and minor typos/ё-vs-е
        val pieces = listOf(
            LyricsTextAligner.TimedPiece(" Ни", 1.2f, 1.4f),
            LyricsTextAligner.TimedPiece("чьих", 1.4f, 1.8f),
            LyricsTextAligner.TimedPiece(" не", 1.9f, 2.1f),
            LyricsTextAligner.TimedPiece(" требуя", 2.1f, 2.8f),
            LyricsTextAligner.TimedPiece(" похвал", 2.9f, 3.6f),
            LyricsTextAligner.TimedPiece(" счастлив", 5.0f, 5.7f),
            LyricsTextAligner.TimedPiece(" уж", 5.8f, 6.0f),
            LyricsTextAligner.TimedPiece(" я", 6.0f, 6.2f),
            LyricsTextAligner.TimedPiece(" надеждой", 6.3f, 7.1f),
            LyricsTextAligner.TimedPiece(" сладкой", 7.2f, 8.0f),
            // Instrumental gap + minor recognition typo on line 3
            LyricsTextAligner.TimedPiece(" что", 15.0f, 15.3f),
            LyricsTextAligner.TimedPiece(" дева", 15.4f, 16.0f),
            LyricsTextAligner.TimedPiece(" трепетом", 16.2f, 17.0f),
            LyricsTextAligner.TimedPiece(" любви", 17.1f, 17.9f),
            LyricsTextAligner.TimedPiece(" посмотрит", 19.2f, 20.1f),
            LyricsTextAligner.TimedPiece(" может", 20.2f, 20.6f),
            LyricsTextAligner.TimedPiece(" быть", 20.6f, 21.0f),
            LyricsTextAligner.TimedPiece(" украдкой", 21.1f, 22.0f),
        )

        val result = LyricsTextAligner.align(pieces, plain, durationSec = 25.0f)
        assertNotNull(result)
        assertEquals(4, result.lines.size)
        assertEquals(4, result.matchedLines)
        assertTrue(abs(result.lines[0].from - 1.2f) < 0.25f)
        assertTrue(abs(result.lines[1].from - 5.0f) < 0.25f)
        assertTrue(abs(result.lines[2].from - 15.0f) < 0.25f)
        assertTrue(abs(result.lines[3].from - 19.2f) < 0.25f)
        // Strictly monotonic and continuous (no inter-line pauses)
        for (i in 1 until result.lines.size) {
            assertTrue(result.lines[i].from > result.lines[i - 1].from)
            assertEquals(result.lines[i].from, result.lines[i - 1].to)
        }
    }

    @Test
    fun alignerRejectsCompletelyUnmatchedAudio() {
        val plain = listOf(
            "One two three four five",
            "Six seven eight nine ten",
            "Eleven twelve thirteen fourteen",
            "Fifteen sixteen seventeen eighteen",
        )
        val unrelated = listOf(
            LyricsTextAligner.TimedPiece(" совершенно", 1.0f, 1.8f),
            LyricsTextAligner.TimedPiece(" другой", 2.0f, 2.5f),
            LyricsTextAligner.TimedPiece(" текст", 2.6f, 3.2f),
        )
        val result = LyricsTextAligner.align(unrelated, plain, durationSec = 10.0f)
        assertNull(result, "Unrelated audio should return null instead of bogus timestamps")
    }
}
