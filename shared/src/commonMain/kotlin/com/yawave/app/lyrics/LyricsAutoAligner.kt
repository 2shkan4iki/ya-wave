package com.yawave.app.lyrics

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
 *    in 30s overlapping chunks (2s overlap to avoid cutting lines at chunk boundaries).
 * 4. Runs TinyASR (`en-ru-uk`, INT8) via [PlatformTinyAsrEngine].
 * 5. Aligns recognized timed pieces to plain lyric lines via [LyricsTextAligner].
 * 6. Caches and returns synced [Lyrics].
 */
object LyricsAutoAligner {
    const val AI_SYNC_SOURCE: String = "AI Sync"

    private const val CHUNK_SEC: Float = 30.0f
    private const val OVERLAP_SEC: Float = 2.0f
    private const val MIN_CHUNK_SAMPLES: Int = 1_600 // 0.1s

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
            try {
                val modelDir = PlatformLyricsStorage.modelDirPath()
                val configRaw = PlatformLyricsStorage.readTextFile(LyricsModelManager.modelFilePath("config.json"))
                    ?: return@withContext null
                val tokensRaw = PlatformLyricsStorage.readTextFile(LyricsModelManager.modelFilePath("tokens.json"))
                    ?: return@withContext null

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
                ) ?: return@withContext null
                if (pcm.size < KaldiFbankExtractor.SAMPLE_RATE * 2) return@withContext null

                val actualDurationSec = pcm.size.toFloat() / KaldiFbankExtractor.SAMPLE_RATE.toFloat()
                onProgress(0.20f)
                coroutineContext.ensureActive()

                // 3. Lightweight vocal-band DSP filter
                KaldiFbankExtractor.applyVocalBandFilterInPlace(pcm, KaldiFbankExtractor.SAMPLE_RATE)

                // 4. Chunked encoding + greedy TDT decoding with 2s overlap
                val sr = KaldiFbankExtractor.SAMPLE_RATE
                val chunkSamples = (CHUNK_SEC * sr).toInt()
                val overlapSamples = (OVERLAP_SEC * sr).toInt()
                val strideSamples = (chunkSamples - overlapSamples).coerceAtLeast(sr)
                val frameSec = 0.01f * config.subsamplingFactor.toFloat() // 0.04s
                val halfOverlapSec = OVERLAP_SEC * 0.5f

                val chunkStarts = ArrayList<Int>()
                var pos = 0
                while (pos < pcm.size) {
                    val remaining = pcm.size - pos
                    if (remaining < MIN_CHUNK_SAMPLES && chunkStarts.isNotEmpty()) break
                    chunkStarts.add(pos)
                    if (pos + chunkSamples >= pcm.size) break
                    pos += strideSamples
                }

                val allPieces = ArrayList<LyricsTextAligner.TimedPiece>(512)
                for ((idx, startSample) in chunkStarts.withIndex()) {
                    coroutineContext.ensureActive()
                    val endSample = (startSample + chunkSamples).coerceAtMost(pcm.size)
                    val len = endSample - startSample
                    if (len < MIN_CHUNK_SAMPLES) continue

                    val fbank = KaldiFbankExtractor.extract(pcm, offset = startSample, length = len)
                    if (fbank.numFrames <= 0) continue

                    val chunkTokens = PlatformTinyAsrEngine.transcribeChunk(
                        modelDirPath = modelDir,
                        features = fbank.features,
                        numFrames = fbank.numFrames,
                        langId = langId,
                        vocabMask = vocabMask,
                        blankIdx = config.blankIdx,
                        eouIdx = config.eouIdx,
                        contextSize = config.contextSize,
                        maxTokensPerStep = config.maxTokensPerStep,
                    )

                    val chunkStartSec = startSample.toFloat() / sr.toFloat()
                    val chunkDurSec = len.toFloat() / sr.toFloat()
                    val keepFrom = if (idx == 0) 0f else halfOverlapSec
                    val keepUntil = if (idx == chunkStarts.lastIndex) chunkDurSec + 1f else chunkDurSec - halfOverlapSec

                    for (tok in chunkTokens) {
                        val localStart = tok.startFrame * frameSec
                        val localEnd = tok.endFrame * frameSec
                        if (localStart < keepFrom || localStart >= keepUntil) continue
                        val rawPiece = tokens.getOrNull(tok.tokenId) ?: continue
                        val textPiece = rawPiece.replace('▁', ' ')
                        allPieces.add(
                            LyricsTextAligner.TimedPiece(
                                text = textPiece,
                                startSec = chunkStartSec + localStart,
                                endSec = chunkStartSec + localEnd,
                            )
                        )
                    }

                    val chunkProgress = 0.20f + 0.72f * ((idx + 1).toFloat() / chunkStarts.size.toFloat())
                    onProgress(chunkProgress.coerceIn(0.20f, 0.92f))
                }

                coroutineContext.ensureActive()

                // 5. Monotonic DP alignment to plain lyrics
                val aligned = LyricsTextAligner.align(
                    pieces = allPieces,
                    plainLines = plainLines,
                    durationSec = if (durationHintSec > 0f) maxOf(actualDurationSec, durationHintSec) else actualDurationSec,
                ) ?: return@withContext null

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
            } catch (_: Throwable) {
                null
            }
        }
    }
}
