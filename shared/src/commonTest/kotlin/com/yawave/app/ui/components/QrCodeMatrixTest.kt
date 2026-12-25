package com.yawave.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrCodeMatrixTest {
    private data class Spec(
        val version: Int,
        val ecPerBlock: Int,
        val g1Blocks: Int,
        val g1Data: Int,
        val g2Blocks: Int,
        val g2Data: Int,
        val alignmentCenters: IntArray,
    )

    private val specs = arrayOf(
        Spec(1, 10, 1, 16, 0, 0, intArrayOf()),
        Spec(2, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
        Spec(3, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
        Spec(4, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
        Spec(5, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
        Spec(6, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
        Spec(7, 18, 4, 31, 0, 0, intArrayOf(6, 22, 38)),
        Spec(8, 22, 2, 38, 2, 39, intArrayOf(6, 24, 42)),
        Spec(9, 22, 3, 36, 2, 37, intArrayOf(6, 26, 46)),
        Spec(10, 26, 4, 43, 1, 44, intArrayOf(6, 28, 50)),
    )

    @Test
    fun encodesAndRoundTripsAcrossVersions1To10IncludingYandexUrl() {
        val samples = listOf(
            "hi", // V1
            "https://ya.ru/device", // V2
            "https://ya.ru/device?user_code=h5nbcr6c", // V3
            "https://oauth.yandex.ru/device?user_code=ABCD-1234", // V4
            "a".repeat(80), // V5
            "a".repeat(100), // V6
            "a".repeat(120), // V7 (version info)
            "a".repeat(150), // V8 (group 1 + group 2)
            "a".repeat(175), // V9
            "a".repeat(210), // V10 (16-bit byte length)
            "https://oauth.yandex.ru/device?user_code=код123", // UTF-8
        )
        for (sample in samples) {
            val matrix = assertNotNull(QrCodeMatrix.encode(sample), "Should encode length=${sample.encodeToByteArray().size}")
            val decoded = decodeAndVerify(matrix)
            assertEquals(sample, decoded, "Round-trip failed for '$sample'")
        }
    }

    @Test
    fun rejectsInputBeyondVersion10Capacity() {
        assertNull(QrCodeMatrix.encode("x".repeat(214)))
    }

    private fun decodeAndVerify(matrix: QrCodeMatrix): String {
        val size = matrix.size
        assertTrue(size >= 21 && (size - 17) % 4 == 0, "Invalid QR size $size")
        val version = (size - 17) / 4
        val spec = specs[version - 1]

        // Always-dark module.
        assertTrue(matrix[8, size - 8], "Dark module missing")

        // Verify both copies of format info match and decode to ECC level M (0b00).
        var fmt1 = 0
        for (i in 0..5) if (matrix[8, i]) fmt1 = fmt1 or (1 shl i)
        if (matrix[8, 7]) fmt1 = fmt1 or (1 shl 6)
        if (matrix[8, 8]) fmt1 = fmt1 or (1 shl 7)
        if (matrix[7, 8]) fmt1 = fmt1 or (1 shl 8)
        for (i in 9..14) if (matrix[14 - i, 8]) fmt1 = fmt1 or (1 shl i)

        var fmt2 = 0
        for (i in 0..7) if (matrix[size - 1 - i, 8]) fmt2 = fmt2 or (1 shl i)
        for (i in 8..14) if (matrix[8, size - 15 + i]) fmt2 = fmt2 or (1 shl i)

        assertEquals(fmt1, fmt2, "Format info copies differ")
        val unmaskedFmt = fmt1 xor 0x5412
        var rem = unmaskedFmt ushr 10
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        assertEquals(rem, unmaskedFmt and 0x3FF, "Format BCH mismatch")
        val eccBits = (unmaskedFmt ushr 13) and 0b11
        val mask = (unmaskedFmt ushr 10) and 0b111
        assertEquals(0b00, eccBits, "Expected ECC level M")

        // Verify version info for versions >= 7.
        val isFunction = Array(size) { BooleanArray(size) }
        for (i in 0 until size) {
            isFunction[i][6] = true
            isFunction[6][i] = true
        }
        markFinder(isFunction, size, 3, 3)
        markFinder(isFunction, size, size - 4, 3)
        markFinder(isFunction, size, 3, size - 4)
        val lastIdx = spec.alignmentCenters.lastIndex
        for (i in spec.alignmentCenters.indices) {
            for (j in spec.alignmentCenters.indices) {
                val corner = (i == 0 && j == 0) || (i == 0 && j == lastIdx) || (i == lastIdx && j == 0)
                if (!corner) {
                    val cx = spec.alignmentCenters[i]
                    val cy = spec.alignmentCenters[j]
                    for (dy in -2..2) for (dx in -2..2) isFunction[cy + dy][cx + dx] = true
                }
            }
        }
        for (i in 0..5) isFunction[i][8] = true
        isFunction[7][8] = true
        isFunction[8][8] = true
        isFunction[8][7] = true
        for (i in 9..14) isFunction[8][14 - i] = true
        for (i in 0..7) isFunction[8][size - 1 - i] = true
        for (i in 8..14) isFunction[size - 15 + i][8] = true
        isFunction[size - 8][8] = true

        if (version >= 7) {
            var v1 = 0
            var v2 = 0
            for (i in 0 until 18) {
                val a = size - 11 + (i % 3)
                val b = i / 3
                if (matrix[a, b]) v1 = v1 or (1 shl i)
                if (matrix[b, a]) v2 = v2 or (1 shl i)
            }
            assertEquals(v1, v2, "Version info copies differ")
            assertEquals(version, v1 ushr 12, "Version field mismatch")
            var vr = version
            repeat(12) { vr = (vr shl 1) xor ((vr ushr 11) * 0x1F25) }
            assertEquals(vr, v1 and 0xFFF, "Version BCH mismatch")
            for (i in 0 until 18) {
                val a = size - 11 + (i % 3)
                val b = i / 3
                isFunction[b][a] = true
                isFunction[a][b] = true
            }
        }

        // Verify timing patterns.
        for (i in 8 until size - 8) {
            assertEquals(i % 2 == 0, matrix[6, i], "Vertical timing mismatch at $i")
            assertEquals(i % 2 == 0, matrix[i, 6], "Horizontal timing mismatch at $i")
        }

        // Read unmasked bitstream in zigzag order.
        val totalCodewords = spec.g1Blocks * (spec.g1Data + spec.ecPerBlock) +
            spec.g2Blocks * (spec.g2Data + spec.ecPerBlock)
        val raw = ByteArray(totalCodewords)
        var bitIdx = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y][x] && bitIdx < totalCodewords * 8) {
                        val invert = when (mask) {
                            0 -> (y + x) % 2 == 0
                            1 -> y % 2 == 0
                            2 -> x % 3 == 0
                            3 -> (y + x) % 3 == 0
                            4 -> ((y / 2) + (x / 3)) % 2 == 0
                            5 -> ((y * x) % 2) + ((y * x) % 3) == 0
                            6 -> (((y * x) % 2) + ((y * x) % 3)) % 2 == 0
                            else -> (((y + x) % 2) + ((y * x) % 3)) % 2 == 0
                        }
                        val bit = matrix[x, y] xor invert
                        if (bit) {
                            raw[bitIdx ushr 3] = (raw[bitIdx ushr 3].toInt() or (1 shl (7 - (bitIdx and 7)))).toByte()
                        }
                        bitIdx++
                    }
                }
            }
            right -= 2
        }

        // De-interleave data and EC blocks and verify Reed-Solomon syndromes == 0.
        val totalBlocks = spec.g1Blocks + spec.g2Blocks
        val blockDataLens = IntArray(totalBlocks) { idx ->
            if (idx < spec.g1Blocks) spec.g1Data else spec.g2Data
        }
        val dataBlocks = Array(totalBlocks) { idx -> ByteArray(blockDataLens[idx]) }
        val ecBlocks = Array(totalBlocks) { ByteArray(spec.ecPerBlock) }
        val maxDataLen = blockDataLens.max()
        var pos = 0
        for (i in 0 until maxDataLen) {
            for (b in 0 until totalBlocks) {
                if (i < dataBlocks[b].size) dataBlocks[b][i] = raw[pos++]
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (b in 0 until totalBlocks) {
                ecBlocks[b][i] = raw[pos++]
            }
        }
        for (b in 0 until totalBlocks) {
            val full = dataBlocks[b] + ecBlocks[b]
            assertTrue(allSyndromesZero(full, spec.ecPerBlock), "RS syndrome non-zero in block $b (v$version)")
        }

        val dataBytes = dataBlocks.reduce { acc, bytes -> acc + bytes }
        var readBit = 0
        fun readBits(count: Int): Int {
            var v = 0
            repeat(count) {
                val bit = (dataBytes[readBit ushr 3].toInt() ushr (7 - (readBit and 7))) and 1
                v = (v shl 1) or bit
                readBit++
            }
            return v
        }

        assertEquals(0b0100, readBits(4), "Expected byte mode")
        val countBits = if (version <= 9) 8 else 16
        val byteLen = readBits(countBits)
        val out = ByteArray(byteLen) { readBits(8).toByte() }
        return out.decodeToString()
    }

    private fun markFinder(isFunction: Array<BooleanArray>, size: Int, cx: Int, cy: Int) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until size && y in 0 until size) isFunction[y][x] = true
            }
        }
    }

    private fun allSyndromesZero(codeword: ByteArray, ecCount: Int): Boolean {
        for (i in 0 until ecCount) {
            val alpha = gfPow2(i)
            var sum = 0
            for (b in codeword) {
                sum = gfMul(sum, alpha) xor (b.toInt() and 0xFF)
            }
            if (sum != 0) return false
        }
        return true
    }

    private fun gfPow2(exp: Int): Int {
        var v = 1
        repeat(exp) { v = gfMul(v, 2) }
        return v
    }

    private fun gfMul(a: Int, b: Int): Int {
        var p = 0
        var x = a
        var y = b
        repeat(8) {
            if ((y and 1) != 0) p = p xor x
            val hi = x and 0x80
            x = (x shl 1) and 0xFF
            if (hi != 0) x = x xor 0x1D
            y = y ushr 1
        }
        return p
    }
}
