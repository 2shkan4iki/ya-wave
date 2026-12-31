package com.yawave.app.ai.dj

import kotlin.math.abs
import kotlin.math.min

data class MusicalKeyInfo(
    val index: Int,
    val name: String,
    val camelot: String,
    val wheelNumber: Int, // 1..12
    val isMajor: Boolean, // true = B, false = A
)

/**
 * Exact 24-class key mapping for Deezer's S-KEY ONNX model (`musetric/skey-onnx`) with
 * Camelot Wheel harmonic compatibility scoring for AI DJ Mix.
 */
object CamelotWheel {
    val SKEY_KEYS: List<MusicalKeyInfo> = listOf(
        MusicalKeyInfo(0, "A Major", "11B", 11, true),
        MusicalKeyInfo(1, "Bb Major", "6B", 6, true),
        MusicalKeyInfo(2, "B Major", "1B", 1, true),
        MusicalKeyInfo(3, "C Major", "8B", 8, true),
        MusicalKeyInfo(4, "C# Major", "3B", 3, true),
        MusicalKeyInfo(5, "D Major", "10B", 10, true),
        MusicalKeyInfo(6, "D# Major", "5B", 5, true),
        MusicalKeyInfo(7, "E Major", "12B", 12, true),
        MusicalKeyInfo(8, "F Major", "7B", 7, true),
        MusicalKeyInfo(9, "F# Major", "2B", 2, true),
        MusicalKeyInfo(10, "G Major", "9B", 9, true),
        MusicalKeyInfo(11, "G# Major", "4B", 4, true),
        MusicalKeyInfo(12, "B minor", "10A", 10, false),
        MusicalKeyInfo(13, "C minor", "5A", 5, false),
        MusicalKeyInfo(14, "C# minor", "12A", 12, false),
        MusicalKeyInfo(15, "D minor", "7A", 7, false),
        MusicalKeyInfo(16, "D# minor", "2A", 2, false),
        MusicalKeyInfo(17, "E minor", "9A", 9, false),
        MusicalKeyInfo(18, "F minor", "4A", 4, false),
        MusicalKeyInfo(19, "F# minor", "11A", 11, false),
        MusicalKeyInfo(20, "G minor", "6A", 6, false),
        MusicalKeyInfo(21, "G# minor", "1A", 1, false),
        MusicalKeyInfo(22, "A minor", "8A", 8, false),
        MusicalKeyInfo(23, "Bb minor", "3A", 3, false),
    )

    private val byCamelot: Map<String, MusicalKeyInfo> = SKEY_KEYS.associateBy { it.camelot }

    fun fromIndex(index: Int): MusicalKeyInfo? = SKEY_KEYS.getOrNull(index)

    fun parseCamelot(code: String?): MusicalKeyInfo? =
        code?.trim()?.uppercase()?.let { byCamelot[it] }

    /**
     * Returns harmonic compatibility in `[0f, 1f]` between two Camelot codes, or `null` if either is unknown.
     * - Same key (`8A <-> 8A`): 1.00
     * - Relative major/minor (`8A <-> 8B`) or +/-1 step same mode (`8A <-> 7A/9A`): 0.92
     * - Energy boost (+/-2 steps same mode) or diagonal (+/-1 step + mode change): 0.72
     * - Moderate distance (3..4 steps): 0.45
     * - Harmonic clash (5..6 steps): 0.20
     */
    fun compatibilityScore(camelotA: String?, camelotB: String?): Float? {
        val a = parseCamelot(camelotA) ?: return null
        val b = parseCamelot(camelotB) ?: return null
        val rawDiff = abs(a.wheelNumber - b.wheelNumber)
        val circularDist = min(rawDiff, 12 - rawDiff)
        val sameMode = a.isMajor == b.isMajor
        return when {
            circularDist == 0 && sameMode -> 1.00f
            circularDist == 0 && !sameMode -> 0.92f
            circularDist == 1 && sameMode -> 0.92f
            circularDist == 1 && !sameMode -> 0.72f
            circularDist == 2 && sameMode -> 0.72f
            circularDist <= 3 -> 0.45f
            circularDist == 4 -> 0.35f
            else -> 0.20f
        }
    }
}
