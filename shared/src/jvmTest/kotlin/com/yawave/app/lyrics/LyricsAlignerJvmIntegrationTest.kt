package com.yawave.app.lyrics

import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.model.SyncLine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsAlignerJvmIntegrationTest {

    @Test
    fun onnxRuntimeIsAvailableOnJvm() {
        assertTrue(PlatformTinyAsrEngine.isRuntimeSupported, "ONNX Runtime JVM should be available")
    }

    @Test
    fun syncedLyricsDiskCacheRoundTripAndInvalidation() {
        val trackId = "unit_test_track_${System.nanoTime()}"
        val plain = listOf("Первая строка текста", "Вторая строка текста")
        val synced = listOf(
            SyncLine(from = 1.5f, to = 3.2f, text = "Первая строка текста"),
            SyncLine(from = 4.0f, to = 6.1f, text = "Вторая строка текста"),
        )
        try {
            LyricsModelManager.saveCachedSyncedLyrics(trackId, plain, synced, source = LyricsAutoAligner.AI_SYNC_SOURCE)
            val loaded = LyricsModelManager.loadCachedSyncedLyrics(trackId, plain, writers = "Author")
            assertNotNull(loaded)
            assertEquals(LyricsAutoAligner.AI_SYNC_SOURCE, loaded.source)
            assertEquals("Author", loaded.writers)
            assertEquals(2, loaded.synced.size)
            assertEquals(1.5f, loaded.synced[0].from, 0.01f)
            assertEquals(4.0f, loaded.synced[1].from, 0.01f)

            val invalidated = LyricsModelManager.loadCachedSyncedLyrics(trackId, listOf("Другой текст"))
            assertNull(invalidated)
        } finally {
            File(PlatformLyricsStorage.syncedCacheDirPath(), "$trackId.json").delete()
        }
    }

    @Test
    fun realTinyAsrOnnxInferenceWhenScratchModelProvided() {
        val modelDirPath = (System.getenv("YAWAVE_LYRICS_TEST_MODEL_DIR") ?: System.getProperty("yawave.lyricsTestModelDir"))
            ?.takeIf { it.isNotBlank() } ?: return
        val audioWavPath = (System.getenv("YAWAVE_LYRICS_TEST_PCM16K") ?: System.getProperty("yawave.lyricsTestPcm16k"))
            ?.takeIf { it.isNotBlank() } ?: return
        val gtCsvPath = (System.getenv("YAWAVE_LYRICS_TEST_GT_CSV") ?: System.getProperty("yawave.lyricsTestGtCsv"))
            ?.takeIf { it.isNotBlank() } ?: return

        val modelDir = File(modelDirPath)
        val pcmFile = File(audioWavPath)
        val gtFile = File(gtCsvPath)
        if (!modelDir.isDirectory || !pcmFile.isFile || !gtFile.isFile) return

        val rawBytes = pcmFile.readBytes()
        val numSamples = rawBytes.size / 2
        val bb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        val pcm = FloatArray(numSamples) { bb.short.toFloat() / 32768.0f }
        KaldiFbankExtractor.applyVocalBandFilterInPlace(pcm, KaldiFbankExtractor.SAMPLE_RATE)

        val cfg = HttpClientFactory.json.decodeFromString<TinyAsrModelConfig>(File(modelDir, "config.json").readText())
        val tokens = HttpClientFactory.json.decodeFromString<List<String>>(File(modelDir, "tokens.json").readText())

        val gtRows = gtFile.readLines().drop(1).filter { it.isNotBlank() }.map { line ->
            val p1 = line.indexOf(',')
            val p2 = line.indexOf(',', p1 + 1)
            Triple(
                line.substring(0, p1).toFloat(),
                line.substring(p1 + 1, p2).toFloat(),
                line.substring(p2 + 1).trim('"'),
            )
        }
        val plainLines = gtRows.map { it.third }
        val lang = LyricsTextAligner.detectLanguage(plainLines)
        val langId = cfg.languageSlots[lang] ?: 0
        val mask = buildTinyAsrLanguageMask(tokens, cfg, lang)

        val sr = KaldiFbankExtractor.SAMPLE_RATE
        val chunkSamples = 30 * sr
        val actualDurSec = pcm.size.toFloat() / sr

        val encodedChunks = ArrayList<EncodedAudioChunk>()
        val chunkMeta = ArrayList<Pair<Float, Float>>()
        var totalEncFrames = 0
        var encDim = 0

        val t0 = System.nanoTime()
        val decodedTokens = runBlocking {
            var pos = 0
            while (pos < pcm.size) {
                val len = (pos + chunkSamples).coerceAtMost(pcm.size) - pos
                if (len < 1600 && encodedChunks.isNotEmpty()) break
                val fb = KaldiFbankExtractor.extract(pcm, offset = pos, length = len)
                val enc = PlatformTinyAsrEngine.encodeChunk(modelDir.absolutePath, fb.features, fb.numFrames, langId)
                if (enc != null && enc.numFrames > 0) {
                    encDim = enc.dim
                    encodedChunks.add(enc)
                    chunkMeta.add((pos.toFloat() / sr) to (len.toFloat() / sr))
                    totalEncFrames += enc.numFrames
                }
                pos += chunkSamples
            }
            val allEnc = FloatArray(totalEncFrames * encDim)
            var cursor = 0
            for (c in encodedChunks) {
                c.data.copyInto(allEnc, destinationOffset = cursor * encDim)
                cursor += c.numFrames
            }
            PlatformTinyAsrEngine.decodeContinuous(
                modelDirPath = modelDir.absolutePath,
                encoderOutFlat = allEnc,
                totalFrames = totalEncFrames,
                encDim = encDim,
                vocabMask = mask,
                blankIdx = cfg.blankIdx,
                eouIdx = cfg.eouIdx,
                contextSize = cfg.contextSize,
                maxTokensPerStep = cfg.maxTokensPerStep,
            )
        }
        val elapsedSec = (System.nanoTime() - t0) / 1e9

        val frameTimes = FloatArray(totalEncFrames + 1)
        var cursor = 0
        for (i in encodedChunks.indices) {
            val c = encodedChunks[i]
            val (sSec, dSec) = chunkMeta[i]
            val spf = dSec / c.numFrames.toFloat()
            for (f in 0 until c.numFrames) {
                frameTimes[cursor + f] = sSec + f * spf
            }
            cursor += c.numFrames
        }
        frameTimes[totalEncFrames] = actualDurSec

        val allPieces = decodedTokens.mapNotNull { tok ->
            val piece = tokens.getOrNull(tok.tokenId)?.replace('▁', ' ') ?: return@mapNotNull null
            val rawStart = frameTimes[tok.startFrame.coerceIn(0, totalEncFrames)]
            val rawEnd = frameTimes[tok.endFrame.coerceIn(0, totalEncFrames)]
            val ts = (rawStart - LyricsAutoAligner.TDT_EMISSION_LATENCY_SEC).coerceAtLeast(0f)
            val te = (rawEnd - LyricsAutoAligner.TDT_EMISSION_LATENCY_SEC).coerceAtLeast(ts)
            LyricsTextAligner.TimedPiece(piece, ts, te)
        }

        val aligned = LyricsTextAligner.align(allPieces, plainLines, actualDurSec)
        assertNotNull(aligned, "Kotlin TinyASR pipeline must produce alignment")
        val errs = gtRows.zip(aligned.lines).map { (gt, pred) -> abs(gt.first - pred.from) }.sorted()
        val medErr = errs[errs.size / 2]
        val pct500 = 100.0 * errs.count { it <= 0.5f } / errs.size
        val pct1000 = 100.0 * errs.count { it <= 1.0f } / errs.size
        println(
            "KOTLIN-JVM E2E TinyASR int8: elapsed=${"%.2f".format(elapsedSec)}s, " +
                "tokens=${allPieces.size}, matched=${aligned.matchedLines}/${aligned.totalMeaningfulLines}, " +
                "medianErr=${"%.2f".format(medErr)}s, <=0.5s=${"%.1f".format(pct500)}%, <=1.0s=${"%.1f".format(pct1000)}%",
        )
        assertTrue(medErr < 0.35f, "Expected median error < 0.35s on real Pop song, got ${medErr}s")
        assertTrue(pct500 >= 80.0, "Expected >= 80% lines within 0.5s, got $pct500%")
    }

    @Test
    fun adaptiveBlankBiasRecoversLoudRussianTrackWhenProvided() {
        val modelDirPath = System.getenv("YAWAVE_LYRICS_TEST_MODEL_DIR")?.takeIf { it.isNotBlank() } ?: return
        val pcmPath = System.getenv("YAWAVE_LYRICS_TEST_RU_PCM16K")?.takeIf { it.isNotBlank() } ?: return
        val lyricsJsonPath = System.getenv("YAWAVE_LYRICS_TEST_RU_LYRICS_JSON")?.takeIf { it.isNotBlank() } ?: return

        val modelDir = File(modelDirPath)
        val pcmFile = File(pcmPath)
        val lyricsFile = File(lyricsJsonPath)
        if (!modelDir.isDirectory || !pcmFile.isFile || !lyricsFile.isFile) return

        val rawBytes = pcmFile.readBytes()
        val bb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        val pcm = FloatArray(rawBytes.size / 2) { bb.short.toFloat() / 32768.0f }
        KaldiFbankExtractor.applyVocalBandFilterInPlace(pcm, KaldiFbankExtractor.SAMPLE_RATE)

        val cfg = HttpClientFactory.json.decodeFromString<TinyAsrModelConfig>(File(modelDir, "config.json").readText())
        val tokens = HttpClientFactory.json.decodeFromString<List<String>>(File(modelDir, "tokens.json").readText())
        val offlineData = HttpClientFactory.json.decodeFromString<com.yawave.app.network.OfflineLyricsData>(lyricsFile.readText())
        val plainLines = offlineData.text
        val lang = LyricsTextAligner.detectLanguage(plainLines)
        assertEquals("ru", lang)
        val langId = cfg.languageSlots[lang] ?: 1
        val mask = buildTinyAsrLanguageMask(tokens, cfg, lang)

        val sr = KaldiFbankExtractor.SAMPLE_RATE
        val chunkSamples = 30 * sr
        val actualDurSec = pcm.size.toFloat() / sr
        val encodedChunks = ArrayList<EncodedAudioChunk>()
        val chunkMeta = ArrayList<Pair<Float, Float>>()
        var totalEncFrames = 0
        var encDim = 0

        val aligned = runBlocking {
            var pos = 0
            while (pos < pcm.size) {
                val len = (pos + chunkSamples).coerceAtMost(pcm.size) - pos
                if (len < 1600 && encodedChunks.isNotEmpty()) break
                val fb = KaldiFbankExtractor.extract(pcm, offset = pos, length = len)
                val enc = PlatformTinyAsrEngine.encodeChunk(modelDir.absolutePath, fb.features, fb.numFrames, langId)
                if (enc != null && enc.numFrames > 0) {
                    encDim = enc.dim
                    encodedChunks.add(enc)
                    chunkMeta.add((pos.toFloat() / sr) to (len.toFloat() / sr))
                    totalEncFrames += enc.numFrames
                }
                pos += chunkSamples
            }
            val allEnc = FloatArray(totalEncFrames * encDim)
            val frameTimes = FloatArray(totalEncFrames + 1)
            var cursor = 0
            for (i in encodedChunks.indices) {
                val c = encodedChunks[i]
                val (sSec, dSec) = chunkMeta[i]
                val spf = dSec / c.numFrames.toFloat()
                c.data.copyInto(allEnc, destinationOffset = cursor * encDim)
                for (f in 0 until c.numFrames) frameTimes[cursor + f] = sSec + f * spf
                cursor += c.numFrames
            }
            frameTimes[totalEncFrames] = actualDurSec

            var best: LyricsTextAligner.AlignmentResult? = null
            for (bias in floatArrayOf(0.0f, 3.5f, 4.2f)) {
                val toks = PlatformTinyAsrEngine.decodeContinuous(
                    modelDirPath = modelDir.absolutePath,
                    encoderOutFlat = allEnc,
                    totalFrames = totalEncFrames,
                    encDim = encDim,
                    vocabMask = mask,
                    blankIdx = cfg.blankIdx,
                    eouIdx = cfg.eouIdx,
                    contextSize = cfg.contextSize,
                    maxTokensPerStep = cfg.maxTokensPerStep,
                    blankBias = bias,
                )
                val pieces = toks.mapNotNull { tok ->
                    val piece = tokens.getOrNull(tok.tokenId)?.replace('▁', ' ') ?: return@mapNotNull null
                    val ts = (frameTimes[tok.startFrame.coerceIn(0, totalEncFrames)] - LyricsAutoAligner.TDT_EMISSION_LATENCY_SEC).coerceAtLeast(0f)
                    val te = (frameTimes[tok.endFrame.coerceIn(0, totalEncFrames)] - LyricsAutoAligner.TDT_EMISSION_LATENCY_SEC).coerceAtLeast(ts)
                    LyricsTextAligner.TimedPiece(piece, ts, te)
                }
                val cand = LyricsTextAligner.align(pieces, plainLines, actualDurSec)
                println("KOTLIN-JVM RU bias=$bias: toks=${pieces.size}, matched=${cand?.matchedLines ?: 0}/${cand?.totalMeaningfulLines ?: plainLines.size}")
                if (cand != null && (best == null || cand.matchedLines > best.matchedLines)) best = cand
                if (best != null && best.matchedLineRatio >= 0.65f) break
            }
            best
        }
        assertNotNull(aligned, "Adaptive blankBias must align loud Russian track")
        assertTrue(aligned.matchedLineRatio >= 0.60f, "Expected >= 60% lines matched, got ${aligned.matchedLineRatio}")
    }
}
