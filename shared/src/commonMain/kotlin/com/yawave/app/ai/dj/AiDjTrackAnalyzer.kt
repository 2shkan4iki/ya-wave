package com.yawave.app.ai.dj

import com.yawave.app.ai.AiInferenceCoordinator
import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelManager
import com.yawave.app.ai.OnnxTensorData
import com.yawave.app.ai.PlatformAiStorage
import com.yawave.app.ai.PlatformOnnxRuntime
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.lyrics.PlatformAudioPcmDecoder
import com.yawave.app.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
data class AiDjAnalysisResult(
    val trackId: String,
    val bpm: Float?,
    val bpmConfidence: Float,
    val beatsSec: List<Float>,
    val downbeatsSec: List<Float>,
    val musicalKey: String?,
    val camelotKey: String?,
    val keyConfidence: Float,
)

/**
 * On-device neural DJ track analyzer powered by Beat This! (`small0` + `logmel`) and
 * Deezer S-KEY running on the unified [PlatformOnnxRuntime] (ONNX Runtime 1.32.0).
 */
object AiDjTrackAnalyzer {
    const val SAMPLE_RATE: Int = 22_050
    const val CACHE_SUBDIR: String = "dj-ai-profiles"
    private const val BEAT_FPS: Float = 50f
    private const val CHUNK_FRAMES: Int = 1500
    private const val BORDER_FRAMES: Int = 50
    private const val SKEY_MAX_SECONDS: Int = 90

    fun isReady(): Boolean = AiModelManager.isModelReady(AiModelId.DjMixAi)

    fun releaseSessions() {
        PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_DJ_LOGMEL)
        PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_DJ_BEAT_THIS)
        PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_DJ_SKEY)
    }

    suspend fun analyzeTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        maxDurationSec: Float = 600f,
    ): AiDjAnalysisResult? = withContext(Dispatchers.IO) {
        if (trackId.isBlank() || urlOrPath.isBlank() || !isReady()) return@withContext null

        loadCached(trackId)?.let { return@withContext it }

        val pcm22k = PlatformAudioPcmDecoder.decodeMono(
            trackId = trackId,
            urlOrPath = urlOrPath,
            userAgent = userAgent,
            sampleRate = SAMPLE_RATE,
            maxDurationSec = maxDurationSec,
        ) ?: return@withContext null

        analyzePcm22k(trackId = trackId, pcm22k = pcm22k)?.also { result ->
            saveCached(result)
        }
    }

    suspend fun analyzePcm22k(
        trackId: String,
        pcm22k: FloatArray,
    ): AiDjAnalysisResult? = withContext(Dispatchers.IO) {
        if (pcm22k.size < SAMPLE_RATE * 3 || !isReady()) return@withContext null

        AiInferenceCoordinator.withInferenceLock {
            try {
                val logmelPath = AiModelManager.modelFilePath(AiModelId.DjMixAi, "logmel.onnx")
                val beatPath = AiModelManager.modelFilePath(AiModelId.DjMixAi, "beat_this_small0.onnx")
                val skeyPath = AiModelManager.modelFilePath(AiModelId.DjMixAi, "skey.onnx")

                coroutineContext.ensureActive()

                // 1. Extract 128-bin 50fps log-mel spectrogram via logmel.onnx (load -> run -> release)
                var melTensor: OnnxTensorData.Float32? = try {
                    if (!PlatformOnnxRuntime.loadSession(AiModelManager.SESSION_DJ_LOGMEL, logmelPath)) {
                        return@withInferenceLock null
                    }
                    val melOutputs = PlatformOnnxRuntime.runSession(
                        sessionId = AiModelManager.SESSION_DJ_LOGMEL,
                        inputs = mapOf(
                            "audio" to OnnxTensorData.Float32(pcm22k, longArrayOf(1L, pcm22k.size.toLong())),
                        ),
                        outputNames = listOf("mel"),
                    ) ?: return@withInferenceLock null
                    melOutputs["mel"] as? OnnxTensorData.Float32 ?: return@withInferenceLock null
                } finally {
                    PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_DJ_LOGMEL)
                }

                val totalFrames = when (melTensor!!.shape.size) {
                    2 -> melTensor.shape[0].toInt()
                    3 -> melTensor.shape[1].toInt()
                    else -> return@withInferenceLock null
                }
                val melBins = melTensor.shape.last().toInt()
                if (totalFrames < 16 || melBins != 128) return@withInferenceLock null

                // 2. Run Beat This! small0 in overlapping 1500-frame (30s) windows (load -> run -> release)
                val beatLogits = FloatArray(totalFrames) { -10f }
                val downbeatLogits = FloatArray(totalFrames) { -10f }
                try {
                    if (!PlatformOnnxRuntime.loadSession(AiModelManager.SESSION_DJ_BEAT_THIS, beatPath)) {
                        return@withInferenceLock null
                    }
                    val stepFrames = CHUNK_FRAMES - 2 * BORDER_FRAMES
                    var pos = 0
                    while (pos < totalFrames) {
                        coroutineContext.ensureActive()
                        val end = min(pos + CHUNK_FRAMES, totalFrames)
                        val len = end - pos
                        if (len < 16) break
                        val chunkData = FloatArray(len * melBins)
                        melTensor.data.copyInto(
                            destination = chunkData,
                            destinationOffset = 0,
                            startIndex = pos * melBins,
                            endIndex = end * melBins,
                        )
                        val btOut = PlatformOnnxRuntime.runSession(
                            sessionId = AiModelManager.SESSION_DJ_BEAT_THIS,
                            inputs = mapOf(
                                "mel" to OnnxTensorData.Float32(chunkData, longArrayOf(1L, len.toLong(), melBins.toLong())),
                            ),
                            outputNames = listOf("beat_logits", "downbeat_logits"),
                        ) ?: return@withInferenceLock null

                        val bArr = (btOut["beat_logits"] as? OnnxTensorData.Float32)?.data ?: return@withInferenceLock null
                        val dbArr = (btOut["downbeat_logits"] as? OnnxTensorData.Float32)?.data ?: return@withInferenceLock null
                        val avail = min(len, min(bArr.size, dbArr.size))
                        val writeStart = if (pos == 0) 0 else BORDER_FRAMES
                        val writeEnd = if (end == totalFrames) avail else (avail - BORDER_FRAMES).coerceAtLeast(writeStart)
                        for (k in writeStart until writeEnd) {
                            beatLogits[pos + k] = bArr[k]
                            downbeatLogits[pos + k] = dbArr[k]
                        }
                        if (end == totalFrames) break
                        pos += stepFrames
                    }
                } finally {
                    PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_DJ_BEAT_THIS)
                }
                melTensor = null

                val beats = pickPeaks(beatLogits, minDistFrames = 7, threshold = 0.0f)
                val downbeats = pickPeaks(downbeatLogits, minDistFrames = 20, threshold = 0.0f)
                val (bpm, bpmConf) = estimateBpmFromBeats(beats)

                // 3. Run S-KEY on centered up to 90s peak-normalized mono audio (load -> run -> release)
                var keyInfo: MusicalKeyInfo? = null
                var keyConf = 0f
                try {
                    if (PlatformOnnxRuntime.loadSession(AiModelManager.SESSION_DJ_SKEY, skeyPath)) {
                        coroutineContext.ensureActive()
                        val maxSamples = SAMPLE_RATE * SKEY_MAX_SECONDS
                        val segLen = min(pcm22k.size, maxSamples)
                        val segStart = max(0, (pcm22k.size - segLen) / 2)
                        val seg = FloatArray(segLen)
                        var peak = 1e-8f
                        for (i in 0 until segLen) {
                            val v = pcm22k[segStart + i]
                            seg[i] = v
                            val av = abs(v)
                            if (av > peak) peak = av
                        }
                        val invPeak = 1f / peak
                        for (i in 0 until segLen) {
                            seg[i] *= invPeak
                        }

                        val skeyOut = PlatformOnnxRuntime.runSession(
                            sessionId = AiModelManager.SESSION_DJ_SKEY,
                            inputs = mapOf(
                                "audio" to OnnxTensorData.Float32(seg, longArrayOf(1L, segLen.toLong())),
                            ),
                            outputNames = listOf("probs"),
                        )
                        val probs = (skeyOut?.get("probs") as? OnnxTensorData.Float32)?.data
                        if (probs != null && probs.size >= 24) {
                            var bestIdx = 0
                            var bestProb = probs[0]
                            for (i in 1 until 24) {
                                if (probs[i] > bestProb) {
                                    bestProb = probs[i]
                                    bestIdx = i
                                }
                            }
                            keyInfo = CamelotWheel.fromIndex(bestIdx)
                            keyConf = bestProb.coerceIn(0f, 1f)
                        }
                    }
                } finally {
                    PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_DJ_SKEY)
                }

                AiDjAnalysisResult(
                    trackId = trackId,
                    bpm = bpm,
                    bpmConfidence = bpmConf,
                    beatsSec = beats,
                    downbeatsSec = downbeats,
                    musicalKey = keyInfo?.name,
                    camelotKey = keyInfo?.camelot,
                    keyConfidence = keyConf,
                )
            } finally {
                releaseSessions()
            }
        }
    }

    internal fun pickPeaks(
        logits: FloatArray,
        minDistFrames: Int,
        threshold: Float,
    ): List<Float> {
        val n = logits.size
        if (n < 3) return emptyList()
        val indices = ArrayList<Int>(n / 20)
        for (i in 1 until n - 1) {
            val v = logits[i]
            if (v > threshold && v >= logits[i - 1] && v >= logits[i + 1]) {
                if (indices.isEmpty() || (i - indices.last()) >= minDistFrames) {
                    indices.add(i)
                } else if (v > logits[indices.last()]) {
                    indices[indices.lastIndex] = i
                }
            }
        }
        return indices.map { it / BEAT_FPS }
    }

    internal fun estimateBpmFromBeats(beats: List<Float>): Pair<Float?, Float> {
        if (beats.size < 4) return null to 0f
        val ibis = ArrayList<Float>(beats.size - 1)
        for (i in 1 until beats.size) {
            val dt = beats[i] - beats[i - 1]
            if (dt in 0.25f..1.35f) ibis.add(dt)
        }
        if (ibis.size < 3) return null to 0f
        ibis.sort()
        val medianIbi = ibis[ibis.size / 2]
        if (!medianIbi.isFinite() || medianIbi <= 0.2f) return null to 0f

        var consistent = 0
        for (dt in ibis) {
            if (abs(dt - medianIbi) / medianIbi <= 0.08f) consistent++
        }
        val confidence = (consistent.toFloat() / ibis.size.toFloat()).coerceIn(0f, 1f)
        var bpm = 60f / medianIbi
        while (bpm < 65f) bpm *= 2f
        while (bpm > 195f) bpm *= 0.5f
        return bpm to confidence
    }

    fun mergeIntoProfile(profile: TrackAudioProfile, ai: AiDjAnalysisResult): TrackAudioProfile {
        val useAiBpm = ai.bpm != null && ai.bpm.isFinite() && ai.bpmConfidence >= 0.35f
        val nextBpm = if (useAiBpm) ai.bpm else profile.bpm
        val nextBpmConf = if (useAiBpm) max(ai.bpmConfidence, 0.75f) else profile.bpmConfidence
        val nextBeatPeriod = if (nextBpm != null && nextBpm > 20f) 60f / nextBpm else profile.beatPeriodSec
        val nextFirstBeat = ai.downbeatsSec.firstOrNull()
            ?: ai.beatsSec.firstOrNull()
            ?: profile.firstBeatSec

        // Snap existing structural phrase cues to nearest neural downbeats when available
        val refinedCues = if (ai.downbeatsSec.size >= 4) {
            profile.phraseCuesSec.map { cue ->
                ai.downbeatsSec.minByOrNull { abs(it - cue) }
                    ?.takeIf { abs(it - cue) <= 3.5f }
                    ?: cue
            }.distinct().sorted()
        } else {
            profile.phraseCuesSec
        }

        return profile.copy(
            bpm = nextBpm,
            bpmConfidence = nextBpmConf,
            beatPeriodSec = nextBeatPeriod,
            firstBeatSec = nextFirstBeat,
            phraseCuesSec = refinedCues,
            beatsSec = ai.beatsSec,
            downbeatsSec = ai.downbeatsSec,
            musicalKey = ai.musicalKey,
            camelotKey = ai.camelotKey,
            keyConfidence = ai.keyConfidence,
            aiAnalyzed = true,
        )
    }

    // ---------- Disk JSON cache ----------

    private fun cacheFilePath(trackId: String): String {
        val safe = buildString(trackId.length.coerceAtMost(80)) {
            for (ch in trackId) {
                if (length >= 80) break
                append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
            }
        }.ifEmpty { "track" }
        return AiModelManager.cacheDirPath(CACHE_SUBDIR) + "/$safe.json"
    }

    fun loadCached(trackId: String): AiDjAnalysisResult? {
        if (trackId.isBlank()) return null
        val raw = PlatformAiStorage.readTextFile(cacheFilePath(trackId)) ?: return null
        return runCatching {
            HttpClientFactory.json.decodeFromString<AiDjAnalysisResult>(raw)
        }.getOrNull()
    }

    private fun saveCached(result: AiDjAnalysisResult) {
        if (result.trackId.isBlank()) return
        val encoded = runCatching {
            HttpClientFactory.json.encodeToString(AiDjAnalysisResult.serializer(), result)
        }.getOrNull() ?: return
        PlatformAiStorage.writeTextFile(cacheFilePath(result.trackId), encoded)
    }
}
