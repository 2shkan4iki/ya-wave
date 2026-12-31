package com.yawave.app.ai.translate

import com.yawave.app.network.HttpClientFactory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure-Kotlin SentencePiece Unigram tokenizer + UTF-8 byte-fallback detokenizer compatible with
 * Mozilla Firefox Translations (`marcosremar2/firefox-translations-ucast-onnx`) `source.tsv`,
 * `vocab.json`, and `target_vocab.json`.
 */
internal class SentencePieceUnigramTokenizer(
    private val pieceToId: Map<String, Int>,
    private val pieceScores: Map<String, Double>,
    private val idToTargetPiece: Array<String>,
    private val byteTokenIds: IntArray,
    private val maxPieceLen: Int,
) {
    fun encode(text: String): LongArray {
        val cleaned = normalizeText(text)
        if (cleaned.isEmpty()) return longArrayOf(EOS_ID.toLong())

        val n = cleaned.length
        val best = DoubleArray(n + 1) { NEG_INF }
        val prev = IntArray(n + 1)
        val chosenPieceId = IntArray(n + 1) { -1 } // -1 means byte fallback of single char at prev[i]
        best[0] = 0.0

        for (i in 0 until n) {
            val baseScore = best[i]
            if (baseScore <= NEG_INF_THRESHOLD) continue
            var matched = false
            val limit = minOf(maxPieceLen, n - i)
            for (len in 1..limit) {
                val sub = cleaned.substring(i, i + len)
                val score = pieceScores[sub] ?: continue
                val id = pieceToId[sub] ?: continue
                val cand = baseScore + score
                if (cand > best[i + len]) {
                    best[i + len] = cand
                    prev[i + len] = i
                    chosenPieceId[i + len] = id
                }
                matched = true
            }
            if (!matched) {
                val cand = baseScore - 20.0
                if (cand > best[i + 1]) {
                    best[i + 1] = cand
                    prev[i + 1] = i
                    chosenPieceId[i + 1] = -1
                }
            }
        }

        val reversed = ArrayList<Long>(n + 2)
        var cur = n
        while (cur > 0) {
            val p = prev[cur]
            val id = chosenPieceId[cur]
            if (id >= 0) {
                reversed.add(id.toLong())
            } else {
                val bytes = cleaned.substring(p, cur).encodeToByteArray()
                val allMapped = bytes.isNotEmpty() && bytes.all { byteTokenIds[it.toInt() and 0xFF] >= 0 }
                if (allMapped) {
                    for (bIdx in bytes.lastIndex downTo 0) {
                        val unsigned = bytes[bIdx].toInt() and 0xFF
                        reversed.add(byteTokenIds[unsigned].toLong())
                    }
                } else {
                    reversed.add(UNK_ID.toLong())
                }
            }
            cur = p
        }

        val out = LongArray(reversed.size + 1)
        for (i in reversed.indices) {
            out[i] = reversed[reversed.lastIndex - i]
        }
        out[reversed.size] = EOS_ID.toLong()
        return out
    }

    fun decode(ids: List<Int>): String {
        val sb = StringBuilder(ids.size * 4)
        val byteBuf = ArrayList<Byte>(16)

        fun flushBytes() {
            if (byteBuf.isEmpty()) return
            val arr = ByteArray(byteBuf.size) { byteBuf[it] }
            sb.append(arr.decodeToString())
            byteBuf.clear()
        }

        for (id in ids) {
            if (id == EOS_ID) break
            if (id < 0 || id >= idToTargetPiece.size) continue
            val tok = idToTargetPiece[id]
            if (tok.isEmpty()) continue
            if (tok.length == 6 && tok.startsWith("<0x") && tok.endsWith(">")) {
                val parsed = tok.substring(3, 5).toIntOrNull(16)
                if (parsed != null) {
                    byteBuf.add(parsed.toByte())
                    continue
                }
            }
            flushBytes()
            if (tok.startsWith("__") && tok.endsWith("__")) continue
            if (tok == "<unk>" || tok == "</s>") continue
            sb.append(tok)
        }
        flushBytes()
        return sb.toString().replace(METASPACE, ' ').trim()
    }

    private fun normalizeText(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length + 2)
        sb.append(METASPACE)
        var inSpace = false
        for (ch in trimmed) {
            if (ch.isWhitespace()) {
                if (!inSpace) {
                    sb.append(METASPACE)
                    inSpace = true
                }
            } else {
                sb.append(ch)
                inSpace = false
            }
        }
        return sb.toString()
    }

    companion object {
        const val EOS_ID: Int = 0
        const val UNK_ID: Int = 1
        private const val METASPACE: Char = '\u2581'
        private const val NEG_INF: Double = -1e18
        private const val NEG_INF_THRESHOLD: Double = -1e17

        fun parse(
            vocabJson: String,
            targetVocabJson: String,
            sourceTsv: String,
        ): SentencePieceUnigramTokenizer? = runCatching {
            val srcObj = HttpClientFactory.json.decodeFromString<JsonObject>(vocabJson)
            val pieceToId = HashMap<String, Int>(srcObj.size * 2)
            for ((k, v) in srcObj) {
                pieceToId[k] = v.jsonPrimitive.int
            }

            val tgtObj = HttpClientFactory.json.decodeFromString<JsonObject>(targetVocabJson)
            var maxId = 0
            for ((_, v) in tgtObj) {
                val id = v.jsonPrimitive.int
                if (id > maxId) maxId = id
            }
            val idToTarget = Array(maxId + 1) { "" }
            for ((k, v) in tgtObj) {
                val id = v.jsonPrimitive.int
                if (id in idToTarget.indices) {
                    idToTarget[id] = k
                }
            }

            val scores = HashMap<String, Double>(pieceToId.size * 2)
            var maxLen = 1
            for (rawLine in sourceTsv.lineSequence()) {
                val tab = rawLine.indexOf('\t')
                if (tab <= 0) continue
                val piece = rawLine.substring(0, tab)
                val score = rawLine.substring(tab + 1).toDoubleOrNull() ?: continue
                if (piece in pieceToId) {
                    scores[piece] = score
                    if (piece.length > maxLen && piece.length <= 32) {
                        maxLen = piece.length
                    }
                }
            }

            val byteTokens = IntArray(256) { b ->
                val hex = b.toString(16).uppercase().padStart(2, '0')
                pieceToId["<0x$hex>"] ?: -1
            }

            SentencePieceUnigramTokenizer(
                pieceToId = pieceToId,
                pieceScores = scores,
                idToTargetPiece = idToTarget,
                byteTokenIds = byteTokens,
                maxPieceLen = maxLen.coerceIn(1, 32),
            )
        }.getOrNull()
    }
}
