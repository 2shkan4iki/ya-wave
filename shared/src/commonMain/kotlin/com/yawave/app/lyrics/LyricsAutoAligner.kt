package com.yawave.app.lyrics

import com.yawave.app.ai.AiInferenceCoordinator
import com.yawave.app.network.ErrorLogStorage
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.isMeaningfulLyricLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * End-to-end on-device lyrics synchronization pipeline:
 * 1. Checks local synced-lyrics disk cache.
 * 2. Decodes track audio to 16 kHz mono PCM via [PlatformAudioPcmDecoder].
 * 3. Applies vocal-band DSP filtering and extracts 80-dim Kaldi log-mel features
 *    in 30s chunks, encoding each via [PlatformTinyAsrEngine.encodeChunk].
 * 4. Concatenates encoder frames and runs ONE continuous TDT decode pass via
 *    [PlatformTinyAsrEngine.decodeContinuous] so LSTM state never resets mid-song.
 * 5. Aligns recognized timed pieces to plain lyric lines via [LyricsTextAligner].
 * 6. Caches and returns synced [Lyrics].
 */
object LyricsAutoAligner {
    const val AI_SYNC_SOURCE: String = "AI Sync"

    private const val CHUNK_SEC: Float = 30.0f
    private const val MIN_CHUNK_SAMPLES: Int = 1_600 // 0.1s
    /**
     * Systematic acoustic emission delay of TinyASR Zipformer-TDT (measured across
     * Pop/Rock/Hip-Hop benchmarks: +0.35..+0.49s after vocal onset).
     */
    internal const val TDT_EMISSION_LATENCY_SEC: Float = 0.35f
    private val ADAPTIVE_BLANK_BIASES: FloatArray = floatArrayOf(0.0f, 3.5f, 4.2f)
    private const val GOOD_MATCH_RATIO: Float = 0.65f

    suspend fun alignTrackLyrics(
        trackId: String,
        audioUrlOrPath: String,
        userAgent: String,
        plainLyrics: Lyrics,
        durationHintSec: Float = 0f,
        onProgress: (Float) -> Unit = {},
    ): Lyrics? {
        val plainLines = plainLyrics.text
        if (plainLines.none { isMeaningfulLyricLine(it) }) return null
        if (audioUrlOrPath.isBlank()) return null

        // 1. Disk cache hit
        LyricsModelManager.loadCachedSyncedLyrics(trackId, plainLines, plainLyrics.writers)?.let {
            onProgress(1f)
            return it
        }

        if (!LyricsModelManager.isModelReady()) return null

        return withContext(Dispatchers.IO) {
            AiInferenceCoordinator.withInferenceLock {
                // Re-check disk cache in case another caller aligned this track while waiting
                LyricsModelManager.loadCachedSyncedLyrics(trackId, plainLines, plainLyrics.writers)?.let {
                    onProgress(1f)
                    return@withInferenceLock it
                }

                try {
                    val modelDir = PlatformLyricsStorage.modelDirPath()
                    val configRaw = PlatformLyricsStorage.readTextFile(LyricsModelManager.modelFilePath("config.json"))
                        ?: return@withInferenceLock null
                    val tokensRaw = PlatformLyricsStorage.readTextFile(LyricsModelManager.modelFilePath("tokens.json"))
                        ?: return@withInferenceLock null

                    val config = HttpClientFactory.json.decodeFromString<TinyAsrModelConfig>(configRaw)
                    val tokens = HttpClientFactory.json.decodeFromString<List<String>>(tokensRaw)
                    val language = LyricsTextAligner.detectLanguage(plainLines)
                    val langId = config.languageSlots[language] ?: config.languageSlots["ru"] ?: 0
                    val vocabMask = buildTinyAsrLanguageMask(tokens, config, language)

                    onProgress(0.05f)
                    coroutineContext.ensureActive()

                    // 2. Decode audio to 16 kHz mono PCM
                    val pcm = PlatformAudioPcmDecoder.decodeMono16k(
                        trackId = trackId,
                        urlOrPath = audioUrlOrPath,
                        userAgent = userAgent,
                    )
                    if (pcm == null || pcm.size < KaldiFbankExtractor.SAMPLE_RATE * 2) {
                        runCatching {
                            ErrorLogStorage.appendError(
                                "lyrics-sync: audio decode failed for track=$trackId (samples=${pcm?.size ?: -1})",
                            )
                        }
                        return@withInferenceLock null
                    }

                    val actualDurationSec = pcm.size.toFloat() / KaldiFbankExtractor.SAMPLE_RATE.toFloat()
                    onProgress(0.18f)
                    coroutineContext.ensureActive()

                    // 3. Lightweight vocal-band DSP filter
                    KaldiFbankExtractor.applyVocalBandFilterInPlace(pcm, KaldiFbankExtractor.SAMPLE_RATE)

                    // 4. Encode contiguous 30s chunks
                    val sr = KaldiFbankExtractor.SAMPLE_RATE
                    val chunkSamples = (CHUNK_SEC * sr).toInt()
                    val chunkStarts = ArrayList<Int>()
                    var pos = 0
                    while (pos < pcm.size) {
                        val remaining = pcm.size - pos
                        if (remaining < MIN_CHUNK_SAMPLES && chunkStarts.isNotEmpty()) break
                        chunkStarts.add(pos)
                        pos += chunkSamples
                    }

                    val encodedChunks = ArrayList<EncodedAudioChunk>(chunkStarts.size)
                    val chunkMeta = ArrayList<Pair<Float, Float>>(chunkStarts.size) // (startSec, durSec)
                    var totalEncFrames = 0
                    var encDim = 0

                    for ((idx, startSample) in chunkStarts.withIndex()) {
                        coroutineContext.ensureActive()
                        val endSample = (startSample + chunkSamples).coerceAtMost(pcm.size)
                        val len = endSample - startSample
                        if (len < MIN_CHUNK_SAMPLES) continue

                        val fbank = KaldiFbankExtractor.extract(pcm, offset = startSample, length = len)
                        if (fbank.numFrames <= 0) continue

                        val encoded = PlatformTinyAsrEngine.encodeChunk(
                            modelDirPath = modelDir,
                            features = fbank.features,
                            numFrames = fbank.numFrames,
                            langId = langId,
                        ) ?: continue
                        if (encoded.numFrames <= 0 || encoded.dim <= 0) continue

                        encDim = encoded.dim
                        encodedChunks.add(encoded)
                        chunkMeta.add((startSample.toFloat() / sr.toFloat()) to (len.toFloat() / sr.toFloat()))
                        totalEncFrames += encoded.numFrames

                        val chunkProgress = 0.18f + 0.64f * ((idx + 1).toFloat() / chunkStarts.size.toFloat())
                        onProgress(chunkProgress.coerceIn(0.18f, 0.82f))
                    }

                    if (totalEncFrames <= 0 || encDim <= 0) return@withInferenceLock null
                    coroutineContext.ensureActive()

                    // 5. Concatenate encoder outputs & build exact per-frame timestamp table
                    val allEncFlat = FloatArray(totalEncFrames * encDim)
                    val frameTimesSec = FloatArray(totalEncFrames + 1)
                    var frameCursor = 0
                    for (cIdx in encodedChunks.indices) {
                        val chunk = encodedChunks[cIdx]
                        val (cStartSec, cDurSec) = chunkMeta[cIdx]
                        val secPerFrame = cDurSec / chunk.numFrames.toFloat()
                        chunk.data.copyInto(allEncFlat, destinationOffset = frameCursor * encDim)
                        for (f in 0 until chunk.numFrames) {
                            frameTimesSec[frameCursor + f] = cStartSec + f * secPerFrame
                        }
                        frameCursor += chunk.numFrames
                    }
                    frameTimesSec[totalEncFrames] = actualDurationSec

                    // 6. Adaptive continuous greedy TDT decode across the full song.
                    // Standard pass (blankBias=0) is optimal for clear vocals; on dense/loud mixes
                    // (rock, hyperpop, distorted vocals), re-decoding the ALREADY-ENCODED frames with
                    // a blank logit penalty recovers sung words at ~0.5s cost without re-encoding.
                    val targetDurSec = if (durationHintSec > 0f) maxOf(actualDurationSec, durationHintSec) else actualDurationSec
                    var bestAligned: LyricsTextAligner.AlignmentResult? = null
                    var lastTokenCount = 0

                    for ((passIdx, bias) in ADAPTIVE_BLANK_BIASES.withIndex()) {
                        coroutineContext.ensureActive()
                        val decodedTokens = PlatformTinyAsrEngine.decodeContinuous(
                            modelDirPath = modelDir,
                            encoderOutFlat = allEncFlat,
                            totalFrames = totalEncFrames,
                            encDim = encDim,
                            vocabMask = vocabMask,
                            blankIdx = config.blankIdx,
                            eouIdx = config.eouIdx,
                            contextSize = config.contextSize,
                            maxTokensPerStep = config.maxTokensPerStep,
                            blankBias = bias,
                        )
                        lastTokenCount = decodedTokens.size
                        val allPieces = ArrayList<LyricsTextAligner.TimedPiece>(decodedTokens.size)
                        for (tok in decodedTokens) {
                            val rawPiece = tokens.getOrNull(tok.tokenId) ?: continue
                            val rawStart = frameTimesSec[tok.startFrame.coerceIn(0, totalEncFrames)]
                            val rawEnd = frameTimesSec[tok.endFrame.coerceIn(0, totalEncFrames)]
                            val startSec = (rawStart - TDT_EMISSION_LATENCY_SEC).coerceAtLeast(0f)
                            val endSec = (rawEnd - TDT_EMISSION_LATENCY_SEC).coerceAtLeast(startSec)
                            allPieces.add(
                                LyricsTextAligner.TimedPiece(
                                    text = rawPiece.replace('▁', ' '),
                                    startSec = startSec,
                                    endSec = endSec,
                                )
                            )
                        }

                        val candidate = LyricsTextAligner.align(
                            pieces = allPieces,
                            plainLines = plainLines,
                            durationSec = targetDurSec,
                        )
                        if (candidate != null && (bestAligned == null || candidate.matchedLines > bestAligned.matchedLines)) {
                            bestAligned = candidate
                        }
                        onProgress((0.86f + 0.04f * (passIdx + 1)).coerceAtMost(0.96f))
                        if (bestAligned != null && bestAligned.matchedLineRatio >= GOOD_MATCH_RATIO) {
                            break
                        }
                    }

                    val aligned = bestAligned
                    if (aligned == null) {
                        runCatching {
                            ErrorLogStorage.appendError(
                                "lyrics-sync: low alignment match for track=$trackId (lang=$language, frames=$totalEncFrames, lastTokens=$lastTokenCount)",
                            )
                        }
                        return@withInferenceLock null
                    }

                    onProgress(0.98f)
                    LyricsModelManager.saveCachedSyncedLyrics(
                        trackId = trackId,
                        plainLines = plainLines,
                        synced = aligned.lines,
                        source = AI_SYNC_SOURCE,
                    )
                    onProgress(1f)
                    Lyrics(
                        synced = aligned.lines,
                        source = AI_SYNC_SOURCE,
                        text = plainLines,
                        writers = plainLyrics.writers,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    runCatching {
                        ErrorLogStorage.appendError(
                            "lyrics-sync: exception for track=$trackId: ${t::class.simpleName}: ${t.message}",
                        )
                    }
                    null
                } finally {
                    PlatformTinyAsrEngine.releaseSessions()
                }
            }
        }
    }
}
