package com.yawave.app.ai.translate

import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelManager
import com.yawave.app.ai.OnnxTensorData
import com.yawave.app.ai.PlatformAiStorage
import com.yawave.app.ai.PlatformOnnxRuntime
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.isMeaningfulLyricLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.coroutines.coroutineContext

enum class TranslateDirection(
    val code: String,
    val modelId: AiModelId,
    val encoderSessionId: String,
    val decoderSessionId: String,
) {
    EnToRu(
        code = "en-ru",
        modelId = AiModelId.TranslateEnRu,
        encoderSessionId = AiModelManager.SESSION_TRANSLATE_EN_RU_ENC,
        decoderSessionId = AiModelManager.SESSION_TRANSLATE_EN_RU_DEC,
    ),
    RuToEn(
        code = "ru-en",
        modelId = AiModelId.TranslateRuEn,
        encoderSessionId = AiModelManager.SESSION_TRANSLATE_RU_EN_ENC,
        decoderSessionId = AiModelManager.SESSION_TRANSLATE_RU_EN_DEC,
    ),
}

enum class LyricsTranslationTarget(val storageKey: String) {
    Auto("auto"),
    Russian("ru"),
    English("en");

    companion object {
        fun fromStorageKey(raw: String?): LyricsTranslationTarget =
            entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) } ?: Auto
    }
}

data class TranslatedLyricsResult(
    val trackId: String,
    val direction: TranslateDirection,
    /** Maps original trimmed lyric line -> translated line (applies cleanly to both synced and plain lyrics). */
    val lineTranslations: Map<String, String>,
)

/**
 * Offline neural lyrics translator powered by Mozilla Firefox Translations ONNX INT8 models
 * running on the unified [PlatformOnnxRuntime] (ONNX Runtime 1.32.0).
 */
object LyricsTranslator {
    const val CACHE_SUBDIR: String = "lyrics-translations"
    private const val DECODER_HIDDEN_DIM = 384L

    private val tokenizerCache = mutableMapOf<TranslateDirection, SentencePieceUnigramTokenizer>()

    fun detectDirection(
        lyrics: Lyrics,
        target: LyricsTranslationTarget,
        appLang: String,
    ): TranslateDirection? {
        val lines = if (lyrics.synced.isNotEmpty()) {
            lyrics.synced.map { it.text }
        } else {
            lyrics.text
        }
        return detectDirectionFromLines(lines, target, appLang)
    }

    fun isLineEligibleForDirection(line: String, direction: TranslateDirection): Boolean {
        var cyrillic = 0
        var latin = 0
        for (ch in line) {
            when {
                ch in '\u0400'..'\u04FF' -> cyrillic++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
            }
        }
        return when (direction) {
            TranslateDirection.EnToRu -> latin >= 2 && latin >= cyrillic
            TranslateDirection.RuToEn -> cyrillic >= 2 && cyrillic >= latin
        }
    }

    fun detectDirectionFromLines(
        lines: List<String>,
        target: LyricsTranslationTarget,
        appLang: String,
    ): TranslateDirection? {
        val enToRuLines = lines.count { isLineEligibleForDirection(it, TranslateDirection.EnToRu) }
        val ruToEnLines = lines.count { isLineEligibleForDirection(it, TranslateDirection.RuToEn) }

        if (enToRuLines == 0 && ruToEnLines == 0) {
            var cyrillic = 0
            var latin = 0
            for (line in lines) {
                for (ch in line) {
                    when {
                        ch in '\u0400'..'\u04FF' -> cyrillic++
                        ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                    }
                }
            }
            if (cyrillic + latin < 4) return null
            val isMostlyCyrillic = cyrillic >= latin
            return when (target) {
                LyricsTranslationTarget.Russian -> if (!isMostlyCyrillic) TranslateDirection.EnToRu else null
                LyricsTranslationTarget.English -> if (isMostlyCyrillic) TranslateDirection.RuToEn else null
                LyricsTranslationTarget.Auto -> {
                    if (appLang.equals("en", ignoreCase = true)) {
                        if (isMostlyCyrillic) TranslateDirection.RuToEn else TranslateDirection.EnToRu
                    } else {
                        if (!isMostlyCyrillic) TranslateDirection.EnToRu else TranslateDirection.RuToEn
                    }
                }
            }
        }

        return when (target) {
            LyricsTranslationTarget.Russian -> if (enToRuLines > 0) TranslateDirection.EnToRu else null
            LyricsTranslationTarget.English -> if (ruToEnLines > 0) TranslateDirection.RuToEn else null
            LyricsTranslationTarget.Auto -> {
                if (appLang.equals("en", ignoreCase = true)) {
                    when {
                        ruToEnLines > 0 -> TranslateDirection.RuToEn
                        enToRuLines > 0 -> TranslateDirection.EnToRu
                        else -> null
                    }
                } else {
                    when {
                        enToRuLines > 0 -> TranslateDirection.EnToRu
                        ruToEnLines > 0 -> TranslateDirection.RuToEn
                        else -> null
                    }
                }
            }
        }
    }

    fun detectDirectionForSingleLine(
        line: String,
        target: LyricsTranslationTarget,
        appLang: String,
    ): TranslateDirection? {
        var cyrillic = 0
        var latin = 0
        for (ch in line) {
            when {
                ch in '\u0400'..'\u04FF' -> cyrillic++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
            }
        }
        if (cyrillic + latin < 2) return null
        return if (latin > cyrillic) {
            if (target == LyricsTranslationTarget.English) null else TranslateDirection.EnToRu
        } else {
            if (target == LyricsTranslationTarget.Russian) null else TranslateDirection.RuToEn
        }
    }

    fun releaseResources(direction: TranslateDirection? = null) {
        if (direction == null) {
            tokenizerCache.clear()
            for (d in TranslateDirection.entries) {
                PlatformOnnxRuntime.releaseSession(d.encoderSessionId)
                PlatformOnnxRuntime.releaseSession(d.decoderSessionId)
            }
        } else {
            tokenizerCache.remove(direction)
            PlatformOnnxRuntime.releaseSession(direction.encoderSessionId)
            PlatformOnnxRuntime.releaseSession(direction.decoderSessionId)
        }
    }

    suspend fun translateLyrics(
        trackId: String,
        lyrics: Lyrics,
        direction: TranslateDirection,
        onProgress: (Float) -> Unit = {},
    ): TranslatedLyricsResult? = withContext(Dispatchers.IO) {
        if (!PlatformOnnxRuntime.isRuntimeSupported || !AiModelManager.isModelReady(direction.modelId)) {
            return@withContext null
        }

        val rawLines = if (lyrics.synced.isNotEmpty()) {
            lyrics.synced.map { it.text }
        } else {
            lyrics.text
        }
        val uniqueLines = LinkedHashSet<String>()
        for (line in rawLines) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && isMeaningfulLyricLine(trimmed) && isLineEligibleForDirection(trimmed, direction)) {
                uniqueLines.add(trimmed)
            }
        }
        if (uniqueLines.isEmpty()) return@withContext null

        val lyricsHash = computeLinesHash(uniqueLines)
        loadCached(trackId, direction, lyricsHash)?.let { cached ->
            onProgress(1f)
            return@withContext cached
        }

        val tokenizer = ensureTokenizerLoaded(direction) ?: return@withContext null
        val encPath = AiModelManager.modelFilePath(direction.modelId, "encoder_model.int8.onnx")
        val decPath = AiModelManager.modelFilePath(direction.modelId, "decoder_model_merged.int8.onnx")
        if (!PlatformOnnxRuntime.loadSession(direction.encoderSessionId, encPath)) return@withContext null
        if (!PlatformOnnxRuntime.loadSession(direction.decoderSessionId, decPath)) return@withContext null

        val translated = LinkedHashMap<String, String>(uniqueLines.size)
        val total = uniqueLines.size
        var idx = 0
        for (line in uniqueLines) {
            coroutineContext.ensureActive()
            val out = translateLineInternal(direction, tokenizer, line)
            if (!out.isNullOrBlank()) {
                translated[line] = out
            }
            idx++
            onProgress((idx.toFloat() / total.toFloat()).coerceIn(0f, 1f))
        }
        if (translated.isEmpty()) return@withContext null

        val result = TranslatedLyricsResult(
            trackId = trackId,
            direction = direction,
            lineTranslations = translated,
        )
        saveCached(trackId, direction, lyricsHash, translated)
        result
    }

    suspend fun translateSingleLine(
        line: String,
        direction: TranslateDirection,
    ): String? = withContext(Dispatchers.IO) {
        if (line.isBlank() || !PlatformOnnxRuntime.isRuntimeSupported || !AiModelManager.isModelReady(direction.modelId)) {
            return@withContext null
        }
        val tokenizer = ensureTokenizerLoaded(direction) ?: return@withContext null
        val encPath = AiModelManager.modelFilePath(direction.modelId, "encoder_model.int8.onnx")
        val decPath = AiModelManager.modelFilePath(direction.modelId, "decoder_model_merged.int8.onnx")
        if (!PlatformOnnxRuntime.loadSession(direction.encoderSessionId, encPath)) return@withContext null
        if (!PlatformOnnxRuntime.loadSession(direction.decoderSessionId, decPath)) return@withContext null
        translateLineInternal(direction, tokenizer, line.trim())
    }

    private fun ensureTokenizerLoaded(direction: TranslateDirection): SentencePieceUnigramTokenizer? {
        tokenizerCache[direction]?.let { return it }
        val vocabJson = PlatformAiStorage.readTextFile(AiModelManager.modelFilePath(direction.modelId, "vocab.json"))
            ?: return null
        val targetVocabJson = PlatformAiStorage.readTextFile(AiModelManager.modelFilePath(direction.modelId, "target_vocab.json"))
            ?: return null
        val sourceTsv = PlatformAiStorage.readTextFile(AiModelManager.modelFilePath(direction.modelId, "source.tsv"))
            ?: return null
        val parsed = SentencePieceUnigramTokenizer.parse(vocabJson, targetVocabJson, sourceTsv) ?: return null
        tokenizerCache[direction] = parsed
        return parsed
    }

    private suspend fun translateLineInternal(
        direction: TranslateDirection,
        tokenizer: SentencePieceUnigramTokenizer,
        line: String,
    ): String? {
        val srcIds = tokenizer.encode(line)
        if (srcIds.isEmpty()) return null
        val srcLen = srcIds.size.toLong()
        val attnMask = LongArray(srcIds.size) { 1L }

        val encOutputs = PlatformOnnxRuntime.runSession(
            sessionId = direction.encoderSessionId,
            inputs = mapOf(
                "input_ids" to OnnxTensorData.Int64(srcIds, longArrayOf(1L, srcLen)),
                "attention_mask" to OnnxTensorData.Int64(attnMask, longArrayOf(1L, srcLen)),
            ),
            outputNames = listOf("last_hidden_state"),
        ) ?: return null
        val encHidden = encOutputs["last_hidden_state"] as? OnnxTensorData.Float32 ?: return null

        val encoderMaskTensor = OnnxTensorData.Int64(attnMask, longArrayOf(1L, srcLen))
        var p0: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
        var p1: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
        var p2: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
        var p3: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, DECODER_HIDDEN_DIM))
        var p4: OnnxTensorData = OnnxTensorData.Float32(FloatArray(0), longArrayOf(1L, 1L, 0L, 1L))

        val maxSteps = (srcIds.size * 2 + 12).coerceIn(24, 128)
        val generated = ArrayList<Int>(srcIds.size + 8)
        var curTokenId = SentencePieceUnigramTokenizer.EOS_ID.toLong()

        val decOutNames = listOf(
            "logits",
            "present.0.decoder.key",
            "present.1.decoder.key",
            "present.2.decoder.key",
            "present.3.decoder.key",
            "present.4.decoder.key",
        )

        for (step in 0 until maxSteps) {
            if ((step and 7) == 0) coroutineContext.ensureActive()
            val decOutputs = PlatformOnnxRuntime.runSession(
                sessionId = direction.decoderSessionId,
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
            ) ?: break

            val logits = (decOutputs["logits"] as? OnnxTensorData.Float32)?.data ?: break
            if (logits.isEmpty()) break

            var bestIdx = 0
            var bestVal = logits[0]
            for (i in 1 until logits.size) {
                val v = logits[i]
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = i
                }
            }
            if (bestIdx == SentencePieceUnigramTokenizer.EOS_ID) break
            generated.add(bestIdx)

            // Guard against degenerate repetition loops on repetitive vocal ad-libs
            val sz = generated.size
            if (sz >= 8 &&
                generated[sz - 1] == generated[sz - 3] &&
                generated[sz - 2] == generated[sz - 4] &&
                generated[sz - 3] == generated[sz - 5] &&
                generated[sz - 4] == generated[sz - 6]
            ) {
                break
            }

            p0 = decOutputs["present.0.decoder.key"] ?: break
            p1 = decOutputs["present.1.decoder.key"] ?: break
            p2 = decOutputs["present.2.decoder.key"] ?: break
            p3 = decOutputs["present.3.decoder.key"] ?: break
            p4 = decOutputs["present.4.decoder.key"] ?: break
            curTokenId = bestIdx.toLong()
        }

        return tokenizer.decode(generated).takeIf { it.isNotBlank() }
    }

    // ---------- Disk JSON cache ----------

    @Serializable
    private data class CachedTranslationPayload(
        val lyricsHash: String,
        val direction: String,
        val translations: Map<String, String> = emptyMap(),
    )

    private fun cacheFilePath(trackId: String, direction: TranslateDirection): String {
        val safe = buildString(trackId.length.coerceAtMost(80)) {
            for (ch in trackId) {
                if (length >= 80) break
                append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
            }
        }.ifEmpty { "track" }
        return AiModelManager.cacheDirPath(CACHE_SUBDIR) + "/${safe}_${direction.code}.json"
    }

    internal fun computeLinesHash(lines: Collection<String>): String {
        var hash = -3750763034362895579L
        val prime = 1099511628211L
        for (line in lines) {
            for (ch in line) {
                hash = (hash xor ch.code.toLong()) * prime
            }
            hash = (hash xor 10L) * prime
        }
        return hash.toULong().toString(16)
    }

    fun loadCached(trackId: String, direction: TranslateDirection, lyricsHash: String): TranslatedLyricsResult? {
        if (trackId.isBlank()) return null
        val raw = PlatformAiStorage.readTextFile(cacheFilePath(trackId, direction)) ?: return null
        val payload = runCatching {
            HttpClientFactory.json.decodeFromString<CachedTranslationPayload>(raw)
        }.getOrNull() ?: return null
        if (payload.lyricsHash != lyricsHash || payload.direction != direction.code || payload.translations.isEmpty()) {
            return null
        }
        return TranslatedLyricsResult(
            trackId = trackId,
            direction = direction,
            lineTranslations = payload.translations,
        )
    }

    private fun saveCached(
        trackId: String,
        direction: TranslateDirection,
        lyricsHash: String,
        translations: Map<String, String>,
    ) {
        if (trackId.isBlank() || translations.isEmpty()) return
        val payload = CachedTranslationPayload(
            lyricsHash = lyricsHash,
            direction = direction.code,
            translations = translations,
        )
        val encoded = runCatching {
            HttpClientFactory.json.encodeToString(CachedTranslationPayload.serializer(), payload)
        }.getOrNull() ?: return
        PlatformAiStorage.writeTextFile(cacheFilePath(trackId, direction), encoded)
    }
}
