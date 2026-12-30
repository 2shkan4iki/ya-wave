package com.yawave.app.lyrics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TinyAsrModelConfig(
    @SerialName("model_type") val modelType: String = "tinyasr",
    @SerialName("max_audio_samples") val maxAudioSamples: Int = 640_000,
    @SerialName("language_slots") val languageSlots: Map<String, Int> = mapOf("en" to 0, "ru" to 1, "uk" to 2),
    @SerialName("shared_vocab_size") val sharedVocabSize: Int = 32,
    @SerialName("language_vocab_size") val languageVocabSize: Int = 1024,
    @SerialName("context_size") val contextSize: Int = 2,
    @SerialName("joiner_hidden_size") val joinerHiddenSize: Int = 512,
    @SerialName("decoder_hidden_size") val decoderHiddenSize: Int = 512,
    @SerialName("blank_idx") val blankIdx: Int = 0,
    @SerialName("eou_idx") val eouIdx: Int = 12,
    @SerialName("subsampling_factor") val subsamplingFactor: Int = 4,
    @SerialName("max_tokens_per_step") val maxTokensPerStep: Int = 5,
    @SerialName("first_block_all") val firstBlockAll: Boolean = true,
    @SerialName("language_characters") val languageCharacters: Map<String, String> = emptyMap(),
)

/**
 * Builds the boolean mask (`true` = masked/forbidden token) matching `onnx-asr` `TinyAsr._language_masks`.
 * Because `firstBlockAll = true`, selecting `"ru"` unmasks both Russian and English (slot 0) blocks,
 * allowing mixed RU+EN lyrics to decode accurately in a single pass.
 */
fun buildTinyAsrLanguageMask(
    tokens: List<String>,
    config: TinyAsrModelConfig,
    languageCode: String,
): BooleanArray {
    val mask = BooleanArray(tokens.size) { true }
    val slot = config.languageSlots[languageCode] ?: config.languageSlots["ru"] ?: 0
    val shared = config.sharedVocabSize
    val blockSize = config.languageVocabSize

    val baseLimit = (shared + if (config.firstBlockAll) blockSize else 0).coerceAtMost(tokens.size)
    for (i in 0 until baseLimit) {
        mask[i] = false
    }
    val langStart = (shared + slot * blockSize).coerceIn(0, tokens.size)
    val langEnd = (langStart + blockSize).coerceAtMost(tokens.size)
    for (i in langStart until langEnd) {
        mask[i] = false
    }

    val allReserved = config.languageCharacters.values.joinToString("").toSet()
    val allowedForLang = config.languageCharacters[languageCode].orEmpty().toSet()
    val forbidden = allReserved - allowedForLang
    if (forbidden.isNotEmpty()) {
        for (j in tokens.indices) {
            if (!mask[j] && tokens[j].any { it in forbidden }) {
                mask[j] = true
            }
        }
    }
    return mask
}
