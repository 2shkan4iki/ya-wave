package com.yawave.app.ai

import com.yawave.app.ai.dj.AiDjAnalysisResult
import com.yawave.app.ai.dj.AiDjTrackAnalyzer
import com.yawave.app.ai.dj.CamelotWheel
import com.yawave.app.ai.translate.LyricsTranslationTarget
import com.yawave.app.ai.translate.LyricsTranslator
import com.yawave.app.ai.translate.SentencePieceUnigramTokenizer
import com.yawave.app.ai.translate.TranslateDirection
import com.yawave.app.audio.AutoDjPlanner
import com.yawave.app.audio.DjMixSettings
import com.yawave.app.audio.TrackAudioProfile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiCoreUnitTest {

    // ---------- SentencePieceUnigramTokenizer ----------

    private fun buildTestTokenizer(includeByteTokens: Boolean = true): SentencePieceUnigramTokenizer {
        val vocabEntries = linkedMapOf(
            "</s>" to 0,
            "<unk>" to 1,
            "__source__" to 2,
            "__target__" to 3,
            "__done__" to 4,
            "__start__" to 5,
            "__end__" to 6,
            "\u2581hello" to 7,
            "\u2581he" to 8,
            "llo" to 9,
            "\u2581world" to 10,
            "\u2581" to 11,
            "a" to 12,
            "b" to 13,
            "ab" to 14,
        )
        if (includeByteTokens) {
            var nextId = 100
            for (b in 0..255) {
                val hex = b.toString(16).uppercase().padStart(2, '0')
                vocabEntries["<0x$hex>"] = nextId++
            }
        }
        val vocabJson = vocabEntries.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"${escapeJson(k)}\":$v"
        }
        val tsv = listOf(
            "__source__\t0.0",
            "__target__\t0.0",
            "\u2581hello\t-1.5",
            "\u2581he\t-3.0",
            "llo\t-3.0",
            "\u2581world\t-2.0",
            "\u2581\t-4.0",
            "a\t-0.5",
            "b\t-0.5",
            "ab\t-5.0",
            "ignored_not_in_vocab\t-0.1",
            "malformed_line_without_tab",
        ).joinToString("\n")
        return assertNotNull(
            SentencePieceUnigramTokenizer.parse(
                vocabJson = vocabJson,
                targetVocabJson = vocabJson,
                sourceTsv = tsv,
            ),
        )
    }

    private fun escapeJson(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\u2581' -> append("\\u2581")
                else -> append(ch)
            }
        }
    }

    @Test
    fun tokenizerViterbiSegmentationAndEosAppending() {
        val tok = buildTestTokenizer()

        // Single high-scoring piece "\u2581hello" (-1.5) beats "\u2581he" (-3.0) + "llo" (-3.0)
        val helloIds = tok.encode("hello world")
        assertEquals(listOf(7L, 10L, SentencePieceUnigramTokenizer.EOS_ID.toLong()), helloIds.toList())

        // Two higher-scoring pieces "a" (-0.5) + "b" (-0.5) beat single piece "ab" (-5.0)
        val abIds = tok.encode("ab")
        assertEquals(listOf(11L, 12L, 13L, SentencePieceUnigramTokenizer.EOS_ID.toLong()), abIds.toList())
    }

    @Test
    fun tokenizerMetaspaceNormalizationAndBlankInput() {
        val tok = buildTestTokenizer()

        val normalized = tok.encode("  \t hello \n  world   ")
        assertEquals(listOf(7L, 10L, SentencePieceUnigramTokenizer.EOS_ID.toLong()), normalized.toList())

        val blank = tok.encode("   \t\n  ")
        assertEquals(listOf(SentencePieceUnigramTokenizer.EOS_ID.toLong()), blank.toList())
    }

    @Test
    fun tokenizerUtf8ByteFallbackEncodeAndDecode() {
        val tok = buildTestTokenizer(includeByteTokens = true)

        // "Я" in UTF-8 is 0xD0 0xAF
        val ids = tok.encode("Я")
        assertEquals(
            listOf(
                11L, // metaspace "\u2581"
                (100 + 0xD0).toLong(),
                (100 + 0xAF).toLong(),
                SentencePieceUnigramTokenizer.EOS_ID.toLong(),
            ),
            ids.toList(),
        )
        assertEquals("Я", tok.decode(ids.map { it.toInt() }))

        // Byte fallback mixed with normal pieces flushes byte buffer cleanly before regular pieces
        val mixed = tok.encode("Я world")
        assertEquals("Я world", tok.decode(mixed.map { it.toInt() }))

        // Without byte tokens, unknown characters fall back to UNK_ID
        val noBytesTok = buildTestTokenizer(includeByteTokens = false)
        val fallbackUnk = noBytesTok.encode("Я")
        assertEquals(
            listOf(11L, SentencePieceUnigramTokenizer.UNK_ID.toLong(), SentencePieceUnigramTokenizer.EOS_ID.toLong()),
            fallbackUnk.toList(),
        )
    }

    @Test
    fun tokenizerDecodeStripsSpecialTokensStopsAtEosAndIgnoresOutOfRange() {
        val tok = buildTestTokenizer()
        val decoded = tok.decode(
            listOf(
                2, // __source__
                3, // __target__
                4, // __done__
                5, // __start__
                6, // __end__
                1, // <unk>
                -5, // out of range
                99999, // out of range
                7, // \u2581hello
                10, // \u2581world
                0, // </s> EOS -> must stop here
                10, // ignored after EOS
            ),
        )
        assertEquals("hello world", decoded)
    }

    @Test
    fun tokenizerParseReturnsNullOnInvalidJson() {
        assertNull(SentencePieceUnigramTokenizer.parse("{not-json", "{}", ""))
    }

    // ---------- LyricsTranslator.detectDirectionFromLines ----------

    @Test
    fun lyricsTranslatorDetectsDirectionsAndRespectsTargets() {
        val enLines = listOf("I'm falling in love with the midnight sky", "Hold me close tonight")
        val ruLines = listOf("Я падаю в любовь с полуночным небом", "Обними меня крепче этой ночью")

        assertEquals(
            TranslateDirection.EnToRu,
            LyricsTranslator.detectDirectionFromLines(enLines, LyricsTranslationTarget.Auto, appLang = "ru"),
        )
        assertEquals(
            TranslateDirection.RuToEn,
            LyricsTranslator.detectDirectionFromLines(ruLines, LyricsTranslationTarget.Auto, appLang = "en"),
        )

        // Explicit Russian target
        assertEquals(
            TranslateDirection.EnToRu,
            LyricsTranslator.detectDirectionFromLines(enLines, LyricsTranslationTarget.Russian, appLang = "en"),
        )
        assertNull(
            LyricsTranslator.detectDirectionFromLines(ruLines, LyricsTranslationTarget.Russian, appLang = "ru"),
        )

        // Explicit English target
        assertEquals(
            TranslateDirection.RuToEn,
            LyricsTranslator.detectDirectionFromLines(ruLines, LyricsTranslationTarget.English, appLang = "ru"),
        )
        assertNull(
            LyricsTranslator.detectDirectionFromLines(enLines, LyricsTranslationTarget.English, appLang = "en"),
        )

        // Too few letters
        assertNull(
            LyricsTranslator.detectDirectionFromLines(listOf("123", "♪ ♪", "a"), LyricsTranslationTarget.Auto, appLang = "ru"),
        )
        assertEquals(LyricsTranslationTarget.Russian, LyricsTranslationTarget.fromStorageKey("RU"))
        assertEquals(LyricsTranslationTarget.English, LyricsTranslationTarget.fromStorageKey("en"))
        assertEquals(LyricsTranslationTarget.Auto, LyricsTranslationTarget.fromStorageKey("unknown"))
        assertEquals(LyricsTranslationTarget.Auto, LyricsTranslationTarget.fromStorageKey(null))
    }

    @Test
    fun lyricsTranslatorSupportsMixedLanguageLyricsAndSingleLineDetection() {
        val mixedLines = listOf(
            "Ночь укрыла город тишиной",
            "Мы идём по пустым улицам",
            "Свет фонарей дрожит в воде",
            "Сердце бьётся всё быстрее",
            "Останься рядом до рассвета",
            "Hold me close in the midnight rain",
            "Never let me go tonight",
        )

        // Mixed RU-dominant track with EN lines still resolves EnToRu for RU users and Russian target
        assertEquals(
            TranslateDirection.EnToRu,
            LyricsTranslator.detectDirectionFromLines(mixedLines, LyricsTranslationTarget.Auto, appLang = "ru"),
        )
        assertEquals(
            TranslateDirection.EnToRu,
            LyricsTranslator.detectDirectionFromLines(mixedLines, LyricsTranslationTarget.Russian, appLang = "ru"),
        )
        assertEquals(
            TranslateDirection.RuToEn,
            LyricsTranslator.detectDirectionFromLines(mixedLines, LyricsTranslationTarget.Auto, appLang = "en"),
        )
        assertEquals(
            TranslateDirection.RuToEn,
            LyricsTranslator.detectDirectionFromLines(mixedLines, LyricsTranslationTarget.English, appLang = "ru"),
        )

        // Per-line eligibility filters mixed tracks to source-language lines only
        assertTrue(LyricsTranslator.isLineEligibleForDirection("Hold me close in the midnight rain", TranslateDirection.EnToRu))
        assertFalse(LyricsTranslator.isLineEligibleForDirection("Ночь укрыла город тишиной", TranslateDirection.EnToRu))
        assertTrue(LyricsTranslator.isLineEligibleForDirection("Ночь укрыла город тишиной", TranslateDirection.RuToEn))
        assertFalse(LyricsTranslator.isLineEligibleForDirection("Hold me close in the midnight rain", TranslateDirection.RuToEn))
        assertFalse(LyricsTranslator.isLineEligibleForDirection("♪", TranslateDirection.EnToRu))
        assertFalse(LyricsTranslator.isLineEligibleForDirection("a", TranslateDirection.EnToRu))

        // Single-line direction detection
        assertEquals(
            TranslateDirection.EnToRu,
            LyricsTranslator.detectDirectionForSingleLine("Hold me close", LyricsTranslationTarget.Auto, appLang = "ru"),
        )
        assertEquals(
            TranslateDirection.EnToRu,
            LyricsTranslator.detectDirectionForSingleLine("Hold me close", LyricsTranslationTarget.Russian, appLang = "ru"),
        )
        assertNull(
            LyricsTranslator.detectDirectionForSingleLine("Hold me close", LyricsTranslationTarget.English, appLang = "en"),
        )
        assertEquals(
            TranslateDirection.RuToEn,
            LyricsTranslator.detectDirectionForSingleLine("Обними меня", LyricsTranslationTarget.Auto, appLang = "ru"),
        )
        assertEquals(
            TranslateDirection.RuToEn,
            LyricsTranslator.detectDirectionForSingleLine("Обними меня", LyricsTranslationTarget.English, appLang = "en"),
        )
        assertNull(
            LyricsTranslator.detectDirectionForSingleLine("Обними меня", LyricsTranslationTarget.Russian, appLang = "ru"),
        )
        assertNull(
            LyricsTranslator.detectDirectionForSingleLine("123 !", LyricsTranslationTarget.Auto, appLang = "ru"),
        )
    }

    // ---------- CamelotWheel ----------

    @Test
    fun camelotWheelContains24UniqueValidSkeyMappings() {
        val keys = CamelotWheel.SKEY_KEYS
        assertEquals(24, keys.size)
        assertEquals((0..23).toSet(), keys.map { it.index }.toSet())
        assertEquals(24, keys.map { it.name }.toSet().size)
        assertEquals(24, keys.map { it.camelot }.toSet().size)

        for (k in keys) {
            assertTrue(k.wheelNumber in 1..12, "Invalid wheel number for $k")
            val suffix = if (k.isMajor) "B" else "A"
            assertEquals("${k.wheelNumber}$suffix", k.camelot)
            assertEquals(k, CamelotWheel.fromIndex(k.index))
            assertEquals(k, CamelotWheel.parseCamelot(" ${k.camelot.lowercase()} "))
        }
        assertNull(CamelotWheel.fromIndex(-1))
        assertNull(CamelotWheel.fromIndex(24))
        assertNull(CamelotWheel.parseCamelot("13A"))
        assertNull(CamelotWheel.parseCamelot(null))
    }

    @Test
    fun camelotWheelCompatibilityScoresAndCircularWrap() {
        assertEquals(1.00f, CamelotWheel.compatibilityScore("8A", "8A"))
        assertEquals(0.92f, CamelotWheel.compatibilityScore("8A", "8B"))
        assertEquals(0.92f, CamelotWheel.compatibilityScore("8A", "9A"))
        assertEquals(0.92f, CamelotWheel.compatibilityScore("8A", "7A"))
        assertEquals(0.72f, CamelotWheel.compatibilityScore("8A", "10A"))
        assertEquals(0.72f, CamelotWheel.compatibilityScore("8A", "9B"))
        assertEquals(0.45f, CamelotWheel.compatibilityScore("8A", "11A"))
        assertEquals(0.35f, CamelotWheel.compatibilityScore("8A", "12A"))
        assertEquals(0.20f, CamelotWheel.compatibilityScore("8A", "2A"))

        // Circular wrap around 12 <-> 1
        assertEquals(0.92f, CamelotWheel.compatibilityScore("12A", "1A"))
        assertEquals(0.92f, CamelotWheel.compatibilityScore("12B", "1B"))
        assertEquals(0.72f, CamelotWheel.compatibilityScore("12A", "2A"))
        assertEquals(0.72f, CamelotWheel.compatibilityScore("12A", "1B"))

        assertNull(CamelotWheel.compatibilityScore("8A", null))
        assertNull(CamelotWheel.compatibilityScore("99Z", "8A"))
    }

    // ---------- AiDjTrackAnalyzer ----------

    @Test
    fun aiDjPickPeaksHandlesThresholdAndMinDistance() {
        assertTrue(AiDjTrackAnalyzer.pickPeaks(floatArrayOf(1f, 2f), minDistFrames = 3, threshold = 0f).isEmpty())

        // 50 fps -> frame 10 = 0.20s, frame 13 = 0.26s (stronger, within minDist=7), frame 35 = 0.70s
        val logits = FloatArray(50) { -1f }
        logits[0] = 5f // boundary ignored
        logits[10] = 1.0f
        logits[13] = 2.5f
        logits[22] = 0.0f // not > threshold
        logits[35] = 1.8f
        logits[49] = 5f // boundary ignored

        val peaks = AiDjTrackAnalyzer.pickPeaks(logits, minDistFrames = 7, threshold = 0.0f)
        assertEquals(2, peaks.size)
        assertEquals(13f / 50f, peaks[0], 1e-5f)
        assertEquals(35f / 50f, peaks[1], 1e-5f)
    }

    @Test
    fun aiDjEstimateBpmFromBeats128GridAndEdgeCases() {
        assertEquals(null to 0f, AiDjTrackAnalyzer.estimateBpmFromBeats(listOf(0f, 0.5f, 1.0f)))
        assertEquals(null to 0f, AiDjTrackAnalyzer.estimateBpmFromBeats(listOf(0f, 3f, 6f, 9f, 12f)))

        val beatPeriod = 60f / 128f
        val beats128 = List(32) { i -> i * beatPeriod }
        val (bpm, conf) = AiDjTrackAnalyzer.estimateBpmFromBeats(beats128)
        assertNotNull(bpm)
        assertTrue(abs(bpm - 128f) < 0.2f, "Expected ~128 BPM, got $bpm")
        assertTrue(conf >= 0.99f, "Expected high confidence, got $conf")
    }

    @Test
    fun aiDjMergeIntoProfileMergesNeuralDownbeatsKeyAndSnapsCues() {
        val base = TrackAudioProfile.demoProfile(outgoing = true).copy(
            bpm = 120f,
            bpmConfidence = 0.50f,
            phraseCuesSec = listOf(10.8f, 30.2f, 90.0f),
        )
        val ai = AiDjAnalysisResult(
            trackId = base.trackId,
            bpm = 128f,
            bpmConfidence = 0.92f,
            beatsSec = listOf(0.5f, 0.968f, 1.437f),
            downbeatsSec = listOf(10.0f, 20.0f, 30.0f, 40.0f),
            musicalKey = "A minor",
            camelotKey = "8A",
            keyConfidence = 0.87f,
        )
        val merged = AiDjTrackAnalyzer.mergeIntoProfile(base, ai)
        assertTrue(merged.aiAnalyzed)
        assertEquals(128f, merged.bpm)
        assertEquals(0.92f, merged.bpmConfidence)
        assertEquals(60f / 128f, merged.beatPeriodSec!!, 1e-5f)
        assertEquals(10.0f, merged.firstBeatSec)
        assertEquals(ai.beatsSec, merged.beatsSec)
        assertEquals(ai.downbeatsSec, merged.downbeatsSec)
        assertEquals("A minor", merged.musicalKey)
        assertEquals("8A", merged.camelotKey)
        assertEquals(0.87f, merged.keyConfidence)
        // 10.8 -> 10.0, 30.2 -> 30.0, 90.0 stays unchanged (> 3.5s from any downbeat)
        assertEquals(listOf(10.0f, 30.0f, 90.0f), merged.phraseCuesSec)

        // Low-confidence AI BPM keeps existing profile BPM
        val lowConfMerged = AiDjTrackAnalyzer.mergeIntoProfile(
            base,
            ai.copy(bpm = 90f, bpmConfidence = 0.20f),
        )
        assertEquals(120f, lowConfMerged.bpm)
        assertEquals(0.50f, lowConfMerged.bpmConfidence)
        assertTrue(lowConfMerged.aiAnalyzed)
        assertEquals("8A", lowConfMerged.camelotKey)
    }

    // ---------- TrackAudioProfile.snapToBar ----------

    @Test
    fun trackAudioProfileSnapToBarPrefersNeuralDownbeatsThenBeatsThenGrid() {
        val base = TrackAudioProfile.demoProfile(outgoing = true).copy(
            bpm = 120f,
            bpmConfidence = 0.90f,
            beatPeriodSec = 0.5f,
            firstBeatSec = 0f,
        )

        // 1. Neural downbeats win over closer neural beats
        val withDownbeats = base.copy(
            downbeatsSec = listOf(4.0f, 8.0f, 12.0f),
            beatsSec = listOf(7.5f, 8.0f, 8.5f),
        )
        assertEquals(8.0f, withDownbeats.snapToBar(7.4f, minSec = 0f, maxSec = 20f))

        // 2. Falls back to beatsSec when downbeats are absent (or outside range)
        val withBeatsOnly = base.copy(
            downbeatsSec = listOf(40.0f),
            beatsSec = listOf(7.0f, 7.5f, 8.0f),
        )
        assertEquals(7.5f, withBeatsOnly.snapToBar(7.4f, minSec = 0f, maxSec = 20f))

        // 3. Falls back to uniform 4-beat bar grid (bar = 2.0s)
        val gridOnly = base.copy(downbeatsSec = emptyList(), beatsSec = emptyList())
        assertEquals(8.0f, gridOnly.snapToBar(7.4f, minSec = 0f, maxSec = 20f))

        // 4. Low confidence with no neural timestamps returns clamped input time
        val noGrid = gridOnly.copy(bpmConfidence = 0.1f)
        assertEquals(7.4f, noGrid.snapToBar(7.4f, minSec = 0f, maxSec = 20f))
    }

    // ---------- AutoDjPlanner.plan Camelot Harmonic Scoring ----------

    @Test
    fun autoDjPlannerScoresHarmonicMatchHigherThanClash() {
        val outgoing = TrackAudioProfile.demoProfile(outgoing = true).copy(
            camelotKey = "8A",
            musicalKey = "A minor",
            keyConfidence = 0.9f,
            aiAnalyzed = true,
        )
        val incomingMatch = TrackAudioProfile.demoProfile(outgoing = false).copy(
            camelotKey = "9A",
            musicalKey = "E minor",
            keyConfidence = 0.9f,
            aiAnalyzed = true,
        )
        val incomingClash = TrackAudioProfile.demoProfile(outgoing = false).copy(
            camelotKey = "2A",
            musicalKey = "D# minor",
            keyConfidence = 0.9f,
            aiAnalyzed = true,
        )
        val incomingNoKey = TrackAudioProfile.demoProfile(outgoing = false).copy(
            camelotKey = null,
            aiAnalyzed = false,
        )

        val settings = DjMixSettings()
        val matchPlan = AutoDjPlanner.plan(outgoing, incomingMatch, settings)
        val clashPlan = AutoDjPlanner.plan(outgoing, incomingClash, settings)
        val noKeyPlan = AutoDjPlanner.plan(
            outgoing.copy(camelotKey = null, aiAnalyzed = false),
            incomingNoKey,
            settings,
        )

        assertEquals("8A", matchPlan.outgoingKey)
        assertEquals("9A", matchPlan.incomingKey)
        assertEquals(0.92f, matchPlan.harmonicScore)
        assertTrue(matchPlan.aiAnalyzed)

        assertEquals("8A", clashPlan.outgoingKey)
        assertEquals("2A", clashPlan.incomingKey)
        assertEquals(0.20f, clashPlan.harmonicScore)
        assertTrue(clashPlan.aiAnalyzed)

        assertTrue(
            matchPlan.overallScore > clashPlan.overallScore,
            "Expected harmonic match (${matchPlan.overallScore}) > clash (${clashPlan.overallScore})",
        )

        assertNull(noKeyPlan.harmonicScore)
        assertFalse(noKeyPlan.aiAnalyzed)
    }

    // ---------- AiModelManager.SPECS ----------

    @Test
    fun aiModelManagerSpecsCoverAllFiveModelsWithValidHttpsUrlsAndSizes() {
        val specs = AiModelManager.SPECS
        assertEquals(5, AiModelId.entries.size)
        assertEquals(AiModelId.entries.toSet(), specs.keys)

        for (id in AiModelId.entries) {
            val spec = assertNotNull(specs[id], "Missing spec for $id")
            assertEquals(id, spec.id)
            assertTrue(spec.files.isNotEmpty(), "Spec $id must declare files")
            assertTrue(spec.estimatedTotalBytes > 0L, "Spec $id must have positive total bytes")
            for (file in spec.files) {
                assertTrue(file.filename.isNotBlank(), "Blank filename in $id")
                assertTrue(file.url.startsWith("https://"), "Non-HTTPS URL in $id: ${file.url}")
                assertTrue(file.expectedBytes > 0L, "Non-positive expectedBytes for ${file.filename}")
                assertTrue(file.minBytes > 0L, "Non-positive minBytes for ${file.filename}")
                assertTrue(file.minBytes <= file.expectedBytes, "minBytes > expectedBytes for ${file.filename}")
            }
        }
    }
}
