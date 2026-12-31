package com.yawave.app.ai

import com.yawave.app.ai.dj.AiDjTrackAnalyzer
import com.yawave.app.ai.dj.CamelotWheel
import com.yawave.app.ai.translate.SentencePieceUnigramTokenizer
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AiOnnxE2eJvmTest {

    private companion object {
        const val DEFAULT_BENCH_MODELS_DIR =
            "/home/kajitsy/.gemini/antigravity/brain/6d999228-52d2-457a-a5bc-cb9766c63689/scratch/bench_models"
        const val DECODER_HIDDEN_DIM = 384L
    }

    private fun benchDir(): File {
        val override = System.getenv("YAWAVE_AI_BENCH_MODELS_DIR")?.takeIf { it.isNotBlank() }
        return File(override ?: DEFAULT_BENCH_MODELS_DIR)
    }

    private fun resolveModelFile(benchFilename: String, modelId: AiModelId, managerFilename: String): File? {
        val benchCandidate = File(benchDir(), benchFilename)
        if (benchCandidate.isFile) return benchCandidate
        val managerCandidate = File(AiModelManager.modelFilePath(modelId, managerFilename))
        if (managerCandidate.isFile) return managerCandidate
        return null
    }

    @Test
    fun translateEnToRuProducesCyrillicOutput() {
        if (!PlatformOnnxRuntime.isRuntimeSupported) return

        val encFile = resolveModelFile("en_ru_enc.onnx", AiModelId.TranslateEnRu, "encoder_model.int8.onnx") ?: return
        val decFile = resolveModelFile("en_ru_dec.onnx", AiModelId.TranslateEnRu, "decoder_model_merged.int8.onnx") ?: return
        val vocabFile = resolveModelFile("en_ru_vocab.json", AiModelId.TranslateEnRu, "vocab.json") ?: return
        val targetVocabFile = resolveModelFile("en_ru_target_vocab.json", AiModelId.TranslateEnRu, "target_vocab.json") ?: return
        val sourceTsvFile = resolveModelFile("en_ru_source.tsv", AiModelId.TranslateEnRu, "source.tsv") ?: return

        val tokenizer = SentencePieceUnigramTokenizer.parse(
            vocabJson = vocabFile.readText(),
            targetVocabJson = targetVocabFile.readText(),
            sourceTsv = sourceTsvFile.readText(),
        )
        assertNotNull(tokenizer, "Failed to parse EN->RU SentencePiece tokenizer files")

        val encSessionId = "test_e2e_en_ru_enc"
        val decSessionId = "test_e2e_en_ru_dec"
        try {
            assertTrue(PlatformOnnxRuntime.loadSession(encSessionId, encFile.absolutePath), "Failed to load encoder")
            assertTrue(PlatformOnnxRuntime.loadSession(decSessionId, decFile.absolutePath), "Failed to load decoder")

            val inputText = "I'm falling in love with the midnight sky"
            val srcIds = tokenizer.encode(inputText)
            assertTrue(srcIds.size >= 2, "Expected non-empty token sequence")
            val srcLen = srcIds.size.toLong()
            val attnMask = LongArray(srcIds.size) { 1L }

            val encOutputs = PlatformOnnxRuntime.runSession(
                sessionId = encSessionId,
                inputs = mapOf(
                    "input_ids" to OnnxTensorData.Int64(srcIds, longArrayOf(1L, srcLen)),
                    "attention_mask" to OnnxTensorData.Int64(attnMask, longArrayOf(1L, srcLen)),
                ),
                outputNames = listOf("last_hidden_state"),
            )
            assertNotNull(encOutputs, "Encoder run failed")
            val encHidden = encOutputs["last_hidden_state"] as? OnnxTensorData.Float32
            assertNotNull(encHidden, "Missing last_hidden_state tensor")

            val encoderMaskTensor = OnnxTensorData.Int64(attnMask, longArrayOf(1L, srcLen))
            var p0: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
            var p1: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
            var p2: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
            var p3: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
            var p4: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, 1L))

            val decOutNames = listOf(
                "logits",
                "present.0.decoder.key",
                "present.1.decoder.key",
                "present.2.decoder.key",
                "present.3.decoder.key",
                "present.4.decoder.key",
            )
            val generated = ArrayList<Int>(32)
            var curTokenId = SentencePieceUnigramTokenizer.EOS_ID.toLong()
            val maxSteps = (srcIds.size * 2 + 12).coerceIn(24, 96)

            for (step in 0 until maxSteps) {
                val decOutputs = PlatformOnnxRuntime.runSession(
                    sessionId = decSessionId,
                    inputs = mapOf(
                        "input_ids" to OnnxTensorData.Int64(longArrayOf(curTokenId), longArrayOf(1L, 1L)),
                        "encoder_attention_mask" to encoderMaskTensor,
                        "encoder_hidden_states" to encHidden,
                        "past_key_values.0.decoder.key" to p0,
                        "past_key_values.1.decoder.key" to p1,
                        "past_key_values.2.decoder.key" to p2,
                        "past_key_values.3.decoder.key" to p3,
                        "past_key_values.4.decoder.key" to p4,
                        "use_cache_branch" to OnnxTensorData.Bool(booleanArrayOf(step > 0), longArrayOf(1L)),
                    ),
                    outputNames = decOutNames,
                )
                assertNotNull(decOutputs, "Decoder step $step failed")
                val logits = (decOutputs["logits"] as? OnnxTensorData.Float32)?.data
                assertNotNull(logits, "Missing logits at step $step")

                var bestIdx = 0
                var bestVal = logits[0]
                for (i in 1 until logits.size) {
                    if (logits[i] > bestVal) {
                        bestVal = logits[i]
                        bestIdx = i
                    }
                }
                if (bestIdx == SentencePieceUnigramTokenizer.EOS_ID) break
                generated.add(bestIdx)

                p0 = assertNotNull(decOutputs["present.0.decoder.key"])
                p1 = assertNotNull(decOutputs["present.1.decoder.key"])
                p2 = assertNotNull(decOutputs["present.2.decoder.key"])
                p3 = assertNotNull(decOutputs["present.3.decoder.key"])
                p4 = assertNotNull(decOutputs["present.4.decoder.key"])
                curTokenId = bestIdx.toLong()
            }

            val translated = tokenizer.decode(generated)
            println("E2E EN->RU: '$inputText' -> '$translated'")
            assertTrue(translated.isNotBlank(), "Translation output must be non-blank")
            assertTrue(
                translated.any { it in '\u0400'..'\u04FF' },
                "Expected Cyrillic Russian characters in translation, got: '$translated'",
            )
        } finally {
            PlatformOnnxRuntime.releaseSession(encSessionId)
            PlatformOnnxRuntime.releaseSession(decSessionId)
        }
    }

    @Test
    fun djMixBeatThisAndSkeyInferenceOnSynthetic120BpmAudio() {
        if (!PlatformOnnxRuntime.isRuntimeSupported) return

        val logmelFile = resolveModelFile("beat_this_logmel.onnx", AiModelId.DjMixAi, "logmel.onnx") ?: return
        val beatFile = resolveModelFile("beat_this_small0.onnx", AiModelId.DjMixAi, "beat_this_small0.onnx") ?: return
        val skeyFile = resolveModelFile("skey.onnx", AiModelId.DjMixAi, "skey.onnx") ?: return

        val logmelSessionId = "test_e2e_dj_logmel"
        val beatSessionId = "test_e2e_dj_beat"
        val skeySessionId = "test_e2e_dj_skey"
        try {
            assertTrue(PlatformOnnxRuntime.loadSession(logmelSessionId, logmelFile.absolutePath), "Failed to load logmel")
            assertTrue(PlatformOnnxRuntime.loadSession(beatSessionId, beatFile.absolutePath), "Failed to load beat_this_small0")
            assertTrue(PlatformOnnxRuntime.loadSession(skeySessionId, skeyFile.absolutePath), "Failed to load skey")

            // Synthesize 10s 120 BPM click track + A-major harmonic sine pad at 22,050 Hz
            val sr = AiDjTrackAnalyzer.SAMPLE_RATE
            val durationSec = 10
            val totalSamples = sr * durationSec
            val beatPeriodSec = 0.5 // 120 BPM
            val pcm = FloatArray(totalSamples) { i ->
                val t = i.toDouble() / sr
                val tInBeat = t % beatPeriodSec
                val clickEnv = exp(-tInBeat * 45.0)
                val click = 0.55 * clickEnv * sin(2.0 * PI * 100.0 * tInBeat)
                val pad = 0.12 * sin(2.0 * PI * 440.0 * t) +
                    0.08 * sin(2.0 * PI * 554.37 * t) +
                    0.08 * sin(2.0 * PI * 659.25 * t)
                (click + pad).toFloat().coerceIn(-0.98f, 0.98f)
            }

            // 1. logmel extraction
            val melOut = PlatformOnnxRuntime.runSession(
                sessionId = logmelSessionId,
                inputs = mapOf("audio" to OnnxTensorData.Float32(pcm, longArrayOf(1L, pcm.size.toLong()))),
                outputNames = listOf("mel"),
            )
            assertNotNull(melOut, "logmel inference failed")
            val mel = melOut["mel"] as? OnnxTensorData.Float32
            assertNotNull(mel, "Missing mel output tensor")
            val melBins = mel.shape.last().toInt()
            val melFrames = when (mel.shape.size) {
                2 -> mel.shape[0].toInt()
                3 -> mel.shape[1].toInt()
                else -> -1
            }
            assertEquals(128, melBins, "Expected 128 mel bins")
            assertTrue(melFrames > 100, "Expected > 100 mel frames for 10s audio, got $melFrames")
            assertTrue(mel.data.all { it.isFinite() }, "Mel output contains non-finite values")

            // 2. Beat This! inference
            val btOut = PlatformOnnxRuntime.runSession(
                sessionId = beatSessionId,
                inputs = mapOf("mel" to OnnxTensorData.Float32(mel.data, longArrayOf(1L, melFrames.toLong(), 128L))),
                outputNames = listOf("beat_logits", "downbeat_logits"),
            )
            assertNotNull(btOut, "beat_this_small0 inference failed")
            val beatLogits = (btOut["beat_logits"] as? OnnxTensorData.Float32)?.data
            val downbeatLogits = (btOut["downbeat_logits"] as? OnnxTensorData.Float32)?.data
            assertNotNull(beatLogits, "Missing beat_logits")
            assertNotNull(downbeatLogits, "Missing downbeat_logits")
            assertEquals(melFrames, beatLogits.size)
            assertEquals(melFrames, downbeatLogits.size)
            assertTrue(beatLogits.all { it.isFinite() }, "beat_logits contains non-finite values")
            assertTrue(downbeatLogits.all { it.isFinite() }, "downbeat_logits contains non-finite values")

            // 3. S-KEY inference
            val skeyOut = PlatformOnnxRuntime.runSession(
                sessionId = skeySessionId,
                inputs = mapOf("audio" to OnnxTensorData.Float32(pcm, longArrayOf(1L, pcm.size.toLong()))),
                outputNames = listOf("probs"),
            )
            assertNotNull(skeyOut, "skey inference failed")
            val probs = (skeyOut["probs"] as? OnnxTensorData.Float32)?.data
            assertNotNull(probs, "Missing probs output")
            assertTrue(probs.size >= 24, "Expected >= 24 key probabilities, got ${probs.size}")
            assertTrue(probs.all { it.isFinite() && it >= 0f }, "skey probs must be finite and non-negative")
            val probSum = (0 until 24).sumOf { probs[it].toDouble() }.toFloat()
            assertTrue(abs(probSum - 1f) < 0.05f, "Expected skey probs sum ~1.0, got $probSum")
            val bestIdx = (0 until 24).maxByOrNull { probs[it] } ?: 0
            val detectedKey = assertNotNull(CamelotWheel.fromIndex(bestIdx))
            println("E2E DJ AI: melFrames=$melFrames, topKey=${detectedKey.name} (${detectedKey.camelot}), p=${probs[bestIdx]}")
        } finally {
            PlatformOnnxRuntime.releaseSession(logmelSessionId)
            PlatformOnnxRuntime.releaseSession(beatSessionId)
            PlatformOnnxRuntime.releaseSession(skeySessionId)
        }
    }

    @Test
    fun spleeterTwoStemInferenceSucceeds() {
        if (!PlatformOnnxRuntime.isRuntimeSupported) return

        val accFile = resolveModelFile("spleeter_acc.fp16.onnx", AiModelId.Karaoke, "accompaniment.fp16.onnx") ?: return
        val vocFile = resolveModelFile("spleeter_voc.fp16.onnx", AiModelId.Karaoke, "vocals.fp16.onnx") ?: return

        val accSessionId = "test_e2e_spleeter_acc"
        val vocSessionId = "test_e2e_spleeter_voc"
        try {
            assertTrue(PlatformOnnxRuntime.loadSession(accSessionId, accFile.absolutePath), "Failed to load spleeter_acc")
            assertTrue(PlatformOnnxRuntime.loadSession(vocSessionId, vocFile.absolutePath), "Failed to load spleeter_voc")

            val shape = longArrayOf(2L, 1L, 512L, 1024L)
            val numElems = 2 * 1 * 512 * 1024
            val inputData = FloatArray(numElems) { idx ->
                0.1f * sin(idx * 0.01).toFloat()
            }
            val inputTensor = OnnxTensorData.Float32(inputData, shape)

            for ((label, sid) in listOf("accompaniment" to accSessionId, "vocals" to vocSessionId)) {
                val out = PlatformOnnxRuntime.runSession(
                    sessionId = sid,
                    inputs = mapOf("x" to inputTensor),
                    outputNames = listOf("y"),
                )
                assertNotNull(out, "Spleeter $label inference failed")
                val y = out["y"] as? OnnxTensorData.Float32
                assertNotNull(y, "Spleeter $label missing output tensor 'y'")
                assertEquals(shape.toList(), y.shape.toList(), "Unexpected $label output shape")
                assertEquals(numElems, y.data.size, "Unexpected $label output element count")
                assertTrue(y.data.all { it.isFinite() }, "Spleeter $label output contains non-finite values")
            }
        } finally {
            PlatformOnnxRuntime.releaseSession(accSessionId)
            PlatformOnnxRuntime.releaseSession(vocSessionId)
        }
    }
}
