package com.yawave.app.ai

import com.yawave.app.ai.dj.AiDjTrackAnalyzer
import com.yawave.app.ai.dj.CamelotWheel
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
