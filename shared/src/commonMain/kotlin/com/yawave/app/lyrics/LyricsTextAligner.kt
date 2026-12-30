package com.yawave.app.lyrics

import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.isMeaningfulLyricLine
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin monotonic sequence aligner mapping recognized token/piece timestamps
 * onto known plain-text lyric lines (`List<String>` -> `List<SyncLine>`).
 */
object LyricsTextAligner {
    data class TimedPiece(
        val text: String,
        val startSec: Float,
        val endSec: Float,
    )

    data class AlignmentResult(
        val lines: List<SyncLine>,
        val matchedLines: Int,
        val totalMeaningfulLines: Int,
    ) {
        val matchedLineRatio: Float
            get() = if (totalMeaningfulLines <= 0) 0f else matchedLines.toFloat() / totalMeaningfulLines.toFloat()
    }

    private data class TimedWord(
        val text: String,
        val startSec: Float,
        val endSec: Float,
    )

    /**
     * Picks the best TinyASR language slot (`"ru"`, `"uk"`, or `"en"`) from plain lyrics.
     * Note: `"ru"` also keeps English slot 0 unmasked (`first_block_all = true`), so mixed
     * Russian + English songs align cleanly under `"ru"`.
     */
    fun detectLanguage(plainLines: List<String>): String {
        var hasCyrillic = false
        var hasUkOnly = false
        for (line in plainLines) {
            for (ch in line) {
                val lower = ch.lowercaseChar()
                if (lower == 'і' || lower == 'ї' || lower == 'є' || lower == 'ґ') {
                    hasUkOnly = true
                }
                if (lower in 'а'..'я' || lower == 'ё' || lower == 'і' || lower == 'ї' || lower == 'є' || lower == 'ґ') {
                    hasCyrillic = true
                }
            }
        }
        return when {
            hasUkOnly -> "uk"
            hasCyrillic -> "ru"
            else -> "en"
        }
    }

    fun align(
        pieces: List<TimedPiece>,
        plainLines: List<String>,
        durationSec: Float,
    ): AlignmentResult? {
        val cleanedLines = plainLines
            .map { it.trim() }
            .filter { isMeaningfulLyricLine(it) }
        if (cleanedLines.isEmpty() || pieces.isEmpty()) return null

        val recWords = extractTimedWords(pieces)
        if (recWords.isEmpty()) return null

        val tgtWords = ArrayList<String>(cleanedLines.size * 6)
        val lineWordSpans = ArrayList<IntRange>(cleanedLines.size)
        for (line in cleanedLines) {
            val startIdx = tgtWords.size
            extractNormalizedWords(line, tgtWords)
            lineWordSpans.add(startIdx until tgtWords.size)
        }
        val m = tgtWords.size
        val n = recWords.size
        if (m == 0) return null

        // Monotonic global DP (Needleman-Wunsch) with lower skip-rec penalty so
        // instrumental/backing-vocal hallucinations do not drag lyric anchors.
        val stride = n + 1
        val dp = FloatArray((m + 1) * stride)
        val bt = ByteArray((m + 1) * stride) // 1 = diag, 2 = up (skip tgt), 3 = left (skip rec)

        for (i in 1..m) {
            dp[i * stride] = -0.35f * i
            bt[i * stride] = 2
        }
        for (j in 1..n) {
            dp[j] = -0.08f * j
            bt[j] = 3
        }

        for (i in 1..m) {
            val tw = tgtWords[i - 1]
            val weight = 0.6f + 0.4f * (min(tw.length, 6).toFloat() / 3.0f)
            val rowOff = i * stride
            val prevRowOff = (i - 1) * stride
            for (j in 1..n) {
                val ratio = levenshteinRatio(tw, recWords[j - 1].text)
                val sim = (2.5f * ratio - 1.1f) * weight
                val sDiag = dp[prevRowOff + j - 1] + sim
                val sUp = dp[prevRowOff + j] - 0.35f
                val sLeft = dp[rowOff + j - 1] - 0.08f
                when {
                    sDiag >= sUp && sDiag >= sLeft -> {
                        dp[rowOff + j] = sDiag
                        bt[rowOff + j] = 1
                    }
                    sUp >= sLeft -> {
                        dp[rowOff + j] = sUp
                        bt[rowOff + j] = 2
                    }
                    else -> {
                        dp[rowOff + j] = sLeft
                        bt[rowOff + j] = 3
                    }
                }
            }
        }

        val matchedTimes = arrayOfNulls<TimedWord>(m)
        var ci = m
        var cj = n
        while (ci > 0 && cj > 0) {
            when (bt[ci * stride + cj].toInt()) {
                1 -> {
                    val rw = recWords[cj - 1]
                    if (levenshteinRatio(tgtWords[ci - 1], rw.text) >= 0.45f) {
                        matchedTimes[ci - 1] = rw
                    }
                    ci--
                    cj--
                }
                2 -> ci--
                else -> cj--
            }
        }

        val safeDur = if (durationSec.isFinite() && durationSec > 0f) durationSec else {
            recWords.last().endSec.coerceAtLeast(1f)
        }

        // Estimate each line's start/end from its own matched words to avoid
        // stretching timestamps across instrumental breaks.
        val lineStarts = FloatArray(cleanedLines.size) { Float.NaN }
        val lineEnds = FloatArray(cleanedLines.size) { Float.NaN }
        var matchedLineCount = 0

        for (li in cleanedLines.indices) {
            val span = lineWordSpans[li]
            if (span.isEmpty()) continue
            var firstIdx = -1
            var lastIdx = -1
            for (k in span) {
                if (matchedTimes[k] != null) {
                    if (firstIdx < 0) firstIdx = k
                    lastIdx = k
                }
            }
            if (firstIdx >= 0) {
                matchedLineCount++
                val firstWord = matchedTimes[firstIdx]!!
                val lastWord = matchedTimes[lastIdx]!!
                val estStart = (firstWord.startSec - 0.28f * (firstIdx - span.first)).coerceIn(0f, safeDur)
                val estEnd = (lastWord.endSec + 0.28f * (span.last - lastIdx)).coerceIn(estStart + 0.1f, safeDur)
                lineStarts[li] = estStart
                lineEnds[li] = estEnd
            }
        }

        // Reject completely failed / wrong-track alignments rather than saving nonsense
        val minRequiredLines = if (cleanedLines.size <= 3) 1 else max(2, (cleanedLines.size * 0.18f).toInt())
        if (matchedLineCount < minRequiredLines) return null

        val knownIndices = (cleanedLines.indices).filter { !lineStarts[it].isNaN() }
        for (li in cleanedLines.indices) {
            if (!lineStarts[li].isNaN()) continue
            val prev = knownIndices.lastOrNull { it < li }
            val next = knownIndices.firstOrNull { it > li }
            val estStart = when {
                prev != null && next != null -> {
                    val frac = (li - prev).toFloat() / (next - prev).toFloat()
                    lineEnds[prev] + frac * (lineStarts[next] - lineEnds[prev])
                }
                prev != null -> (lineEnds[prev] + 2.0f * (li - prev)).coerceAtMost(safeDur)
                next != null -> (lineStarts[next] - 2.0f * (next - li)).coerceAtLeast(0f)
                else -> 0f
            }.coerceIn(0f, safeDur)
            lineStarts[li] = estStart
            lineEnds[li] = (estStart + 1.5f).coerceAtMost(safeDur)
        }

        // Enforce strict monotonicity & clean end boundaries
        for (li in 1 until cleanedLines.size) {
            if (lineStarts[li] < lineStarts[li - 1] + 0.05f) {
                lineStarts[li] = (lineStarts[li - 1] + 0.05f).coerceAtMost(safeDur)
            }
            if (lineEnds[li] < lineStarts[li] + 0.15f) {
                lineEnds[li] = (lineStarts[li] + 0.5f).coerceAtMost(safeDur)
            }
        }
        for (li in 0 until cleanedLines.size - 1) {
            if (lineEnds[li] > lineStarts[li + 1]) {
                lineEnds[li] = lineStarts[li + 1]
            }
        }

        // Keep each line continuously active until the next line starts (matching LRC `parseLrc`
        // behavior) so `computeLyricsSyncState` never drops into artificial pauses between lines.
        // Only the final line keeps its acoustic end timestamp so `LyricsPhase.Finished` triggers
        // cleanly during the outro.
        val syncLines = cleanedLines.mapIndexed { idx, text ->
            val from = lineStarts[idx]
            val to = if (idx < cleanedLines.lastIndex) {
                lineStarts[idx + 1]
            } else {
                lineEnds[idx].coerceAtLeast(from + 2.0f).coerceAtMost(safeDur)
            }
            SyncLine(
                from = from,
                to = to.takeIf { it > from },
                text = text,
            )
        }
        return AlignmentResult(
            lines = syncLines,
            matchedLines = matchedLineCount,
            totalMeaningfulLines = cleanedLines.size,
        )
    }

    private fun isWordChar(ch: Char): Boolean {
        val c = ch.lowercaseChar()
        return c in 'a'..'z' || c in '0'..'9' || c in 'а'..'я' || c == 'ё' ||
            c == 'і' || c == 'ї' || c == 'є' || c == 'ґ' || c == '\'' || c == '’'
    }

    private fun normalizeChar(ch: Char): Char {
        val c = ch.lowercaseChar()
        return if (c == 'ё') 'е' else c
    }

    private fun extractNormalizedWords(text: String, out: MutableList<String>) {
        val sb = StringBuilder()
        for (ch in text) {
            if (isWordChar(ch)) {
                if (ch != '\'' && ch != '’') {
                    sb.append(normalizeChar(ch))
                }
            } else if (sb.isNotEmpty()) {
                out.add(sb.toString())
                sb.clear()
            }
        }
        if (sb.isNotEmpty()) {
            out.add(sb.toString())
        }
    }

    private fun extractTimedWords(pieces: List<TimedPiece>): List<TimedWord> {
        val words = ArrayList<TimedWord>(pieces.size)
        val cur = StringBuilder()
        var wordStart = -1f
        var wordEnd = 0f

        for (piece in pieces) {
            val txt = piece.text
            if (txt.isEmpty()) continue
            val n = txt.length
            val span = (piece.endSec - piece.startSec).coerceAtLeast(0f)
            for (k in 0 until n) {
                val ch = txt[k]
                val cStart = piece.startSec + span * (k.toFloat() / n.toFloat())
                val cEnd = piece.startSec + span * ((k + 1).toFloat() / n.toFloat())
                if (isWordChar(ch)) {
                    if (ch != '\'' && ch != '’') {
                        if (cur.isEmpty()) wordStart = cStart
                        wordEnd = cEnd
                        cur.append(normalizeChar(ch))
                    }
                } else if (cur.isNotEmpty()) {
                    words.add(TimedWord(cur.toString(), wordStart, max(wordEnd, wordStart)))
                    cur.clear()
                    wordStart = -1f
                }
            }
        }
        if (cur.isNotEmpty()) {
            words.add(TimedWord(cur.toString(), wordStart, max(wordEnd, wordStart)))
        }
        return words
    }

    internal fun levenshteinRatio(a: String, b: String): Float {
        if (a == b) return 1.0f
        val la = a.length
        val lb = b.length
        if (la == 0 || lb == 0) return 0.0f
        var prev = IntArray(lb + 1) { it }
        var curr = IntArray(lb + 1)
        for (i in 1..la) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..lb) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(prev[j] + 1, curr[j - 1] + 1),
                    prev[j - 1] + cost,
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return 1.0f - prev[lb].toFloat() / max(la, lb).toFloat()
    }
}
