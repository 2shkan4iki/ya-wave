package com.yawave.app.ui.components

/**
 * Pure Kotlin ISO/IEC 18004 QR code encoder (Byte mode, error correction level M, Versions 1..10).
 * Supports up to 213 UTF-8 bytes without external dependencies across Android, JVM, and iOS.
 */
class QrCodeMatrix private constructor(
    val size: Int,
    private val modules: BooleanArray,
) {
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]

    companion object {
        // Error correction level M format bits: 00 (ISO/IEC 18004 Table 12).
        private const val ECC_M_FORMAT_BITS = 0b00
        private const val FORMAT_MASK = 0x5412
        private const val FORMAT_GENERATOR = 0x537
        private const val VERSION_GENERATOR = 0x1F25

        private data class VersionSpec(
            val version: Int,
            val dataCodewords: Int,
            val ecPerBlock: Int,
            val group1Blocks: Int,
            val group1Data: Int,
            val group2Blocks: Int,
            val group2Data: Int,
            val alignmentCenters: IntArray,
        ) {
            val totalBlocks: Int get() = group1Blocks + group2Blocks
            val countBits: Int get() = if (version <= 9) 8 else 16
        }

        private val VERSION_SPECS = arrayOf(
            VersionSpec(1, 16, 10, 1, 16, 0, 0, intArrayOf()),
            VersionSpec(2, 28, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
            VersionSpec(3, 44, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
            VersionSpec(4, 64, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
            VersionSpec(5, 86, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
            VersionSpec(6, 108, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
            VersionSpec(7, 124, 18, 4, 31, 0, 0, intArrayOf(6, 22, 38)),
            VersionSpec(8, 154, 22, 2, 38, 2, 39, intArrayOf(6, 24, 42)),
            VersionSpec(9, 182, 22, 3, 36, 2, 37, intArrayOf(6, 26, 46)),
            VersionSpec(10, 216, 26, 4, 43, 1, 44, intArrayOf(6, 28, 50)),
        )

        fun encode(text: String): QrCodeMatrix? {
            val data = text.encodeToByteArray()
            val spec = VERSION_SPECS.firstOrNull { candidate ->
                val capacityBits = candidate.dataCodewords * 8
                4 + candidate.countBits + data.size * 8 <= capacityBits
            } ?: return null

            val dataCodewords = buildDataCodewords(data, spec)
            val allCodewords = addErrorCorrectionAndInterleave(dataCodewords, spec)
            val size = spec.version * 4 + 17

            val baseModules = BooleanArray(size * size)
            val isFunction = BooleanArray(size * size)

            drawFunctionPatterns(spec, size, baseModules, isFunction)
            drawCodewords(allCodewords, size, baseModules, isFunction)

            var bestMask = 0
            var bestPenalty = Int.MAX_VALUE
            var bestModules: BooleanArray? = null

            for (mask in 0..7) {
                val candidate = baseModules.copyOf()
                applyMask(mask, size, candidate, isFunction)
                drawFormatBits(mask, size, candidate)
                val penalty = computePenalty(size, candidate)
                if (penalty < bestPenalty) {
                    bestPenalty = penalty
                    bestMask = mask
                    bestModules = candidate
                }
            }

            return QrCodeMatrix(size, bestModules ?: baseModules).also {
                check(bestMask in 0..7)
            }
        }

        private fun buildDataCodewords(data: ByteArray, spec: VersionSpec): ByteArray {
            val capacityBits = spec.dataCodewords * 8
            val bits = BitWriter(capacityBits)
            // Byte mode indicator (0100) + character count.
            bits.append(0b0100, 4)
            bits.append(data.size, spec.countBits)
            for (b in data) {
                bits.append(b.toInt() and 0xFF, 8)
            }
            // Terminator (up to 4 zero bits).
            val terminatorLen = minOf(4, capacityBits - bits.length)
            bits.append(0, terminatorLen)
            // Pad to byte boundary.
            val alignLen = (8 - (bits.length % 8)) % 8
            bits.append(0, alignLen)
            // Alternating pad codewords 0xEC, 0x11.
            var pad = 0xEC
            while (bits.length < capacityBits) {
                bits.append(pad, 8)
                pad = if (pad == 0xEC) 0x11 else 0xEC
            }
            return bits.toByteArray()
        }

        private fun addErrorCorrectionAndInterleave(data: ByteArray, spec: VersionSpec): ByteArray {
            val divisor = reedSolomonDivisor(spec.ecPerBlock)
            val dataBlocks = ArrayList<ByteArray>(spec.totalBlocks)
            val ecBlocks = ArrayList<ByteArray>(spec.totalBlocks)

            var offset = 0
            var maxDataLen = 0
            repeat(spec.group1Blocks) {
                val block = data.copyOfRange(offset, offset + spec.group1Data)
                offset += spec.group1Data
                maxDataLen = maxOf(maxDataLen, block.size)
                dataBlocks.add(block)
                ecBlocks.add(reedSolomonRemainder(block, divisor))
            }
            repeat(spec.group2Blocks) {
                val block = data.copyOfRange(offset, offset + spec.group2Data)
                offset += spec.group2Data
                maxDataLen = maxOf(maxDataLen, block.size)
                dataBlocks.add(block)
                ecBlocks.add(reedSolomonRemainder(block, divisor))
            }

            val result = ByteArray(data.size + spec.totalBlocks * spec.ecPerBlock)
            var outIdx = 0
            for (i in 0 until maxDataLen) {
                for (block in dataBlocks) {
                    if (i < block.size) result[outIdx++] = block[i]
                }
            }
            for (i in 0 until spec.ecPerBlock) {
                for (ec in ecBlocks) {
                    result[outIdx++] = ec[i]
                }
            }
            return result
        }

        private fun reedSolomonDivisor(degree: Int): ByteArray {
            val result = ByteArray(degree)
            result[degree - 1] = 1
            var root = 1
            for (i in 0 until degree) {
                for (j in 0 until degree) {
                    result[j] = gfMultiply(result[j].toInt() and 0xFF, root).toByte()
                    if (j + 1 < degree) {
                        result[j] = (result[j].toInt() xor result[j + 1].toInt()).toByte()
                    }
                }
                root = gfMultiply(root, 0x02)
            }
            return result
        }

        private fun reedSolomonRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
            val result = ByteArray(divisor.size)
            for (b in data) {
                val factor = (b.toInt() xor result[0].toInt()) and 0xFF
                for (i in 0 until result.size - 1) {
                    result[i] = result[i + 1]
                }
                result[result.size - 1] = 0
                for (i in divisor.indices) {
                    result[i] = (result[i].toInt() xor gfMultiply(divisor[i].toInt() and 0xFF, factor)).toByte()
                }
            }
            return result
        }

        private fun gfMultiply(x: Int, y: Int): Int {
            var z = 0
            var a = x
            var b = y
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11D)
                z = z xor (((b ushr i) and 1) * a)
            }
            return z
        }

        private fun drawFunctionPatterns(
            spec: VersionSpec,
            size: Int,
            modules: BooleanArray,
            isFunction: BooleanArray,
        ) {
            fun setFn(x: Int, y: Int, dark: Boolean) {
                val idx = y * size + x
                modules[idx] = dark
                isFunction[idx] = true
            }

            // Timing patterns.
            for (i in 0 until size) {
                setFn(6, i, i % 2 == 0)
                setFn(i, 6, i % 2 == 0)
            }

            // Finder patterns (with 1-module white separator).
            drawFinderPattern(size, modules, isFunction, 3, 3)
            drawFinderPattern(size, modules, isFunction, size - 4, 3)
            drawFinderPattern(size, modules, isFunction, 3, size - 4)

            // Alignment patterns.
            val centers = spec.alignmentCenters
            val lastIdx = centers.lastIndex
            for (i in centers.indices) {
                for (j in centers.indices) {
                    val isFinderCorner = (i == 0 && j == 0) ||
                        (i == 0 && j == lastIdx) ||
                        (i == lastIdx && j == 0)
                    if (!isFinderCorner) {
                        drawAlignmentPattern(size, modules, isFunction, centers[i], centers[j])
                    }
                }
            }

            // Reserve format information areas (filled per mask during mask evaluation).
            for (i in 0..5) setFn(8, i, false)
            setFn(8, 7, false)
            setFn(8, 8, false)
            setFn(7, 8, false)
            for (i in 9 until 15) setFn(14 - i, 8, false)
            for (i in 0..7) setFn(size - 1 - i, 8, false)
            for (i in 8..14) setFn(8, size - 15 + i, false)
            // Always-dark module.
            setFn(8, size - 8, true)

            // Version information for versions >= 7.
            if (spec.version >= 7) {
                var rem = spec.version
                repeat(12) {
                    rem = (rem shl 1) xor ((rem ushr 11) * VERSION_GENERATOR)
                }
                val bits = (spec.version shl 12) or rem
                for (i in 0 until 18) {
                    val dark = ((bits ushr i) and 1) != 0
                    val a = size - 11 + (i % 3)
                    val b = i / 3
                    setFn(a, b, dark)
                    setFn(b, a, dark)
                }
            }
        }

        private fun drawFinderPattern(
            size: Int,
            modules: BooleanArray,
            isFunction: BooleanArray,
            cx: Int,
            cy: Int,
        ) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x !in 0 until size || y !in 0 until size) continue
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val dark = dist != 2 && dist != 4
                    val idx = y * size + x
                    modules[idx] = dark
                    isFunction[idx] = true
                }
            }
        }

        private fun drawAlignmentPattern(
            size: Int,
            modules: BooleanArray,
            isFunction: BooleanArray,
            cx: Int,
            cy: Int,
        ) {
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val x = cx + dx
                    val y = cy + dy
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val idx = y * size + x
                    modules[idx] = dist != 1
                    isFunction[idx] = true
                }
            }
        }

        private fun drawFormatBits(mask: Int, size: Int, modules: BooleanArray) {
            val data = (ECC_M_FORMAT_BITS shl 3) or mask
            var rem = data
            repeat(10) {
                rem = (rem shl 1) xor ((rem ushr 9) * FORMAT_GENERATOR)
            }
            val bits = ((data shl 10) or rem) xor FORMAT_MASK

            fun bit(i: Int): Boolean = ((bits ushr i) and 1) != 0

            for (i in 0..5) modules[i * size + 8] = bit(i)
            modules[7 * size + 8] = bit(6)
            modules[8 * size + 8] = bit(7)
            modules[8 * size + 7] = bit(8)
            for (i in 9..14) modules[8 * size + (14 - i)] = bit(i)

            for (i in 0..7) modules[8 * size + (size - 1 - i)] = bit(i)
            for (i in 8..14) modules[(size - 15 + i) * size + 8] = bit(i)
            modules[(size - 8) * size + 8] = true
        }

        private fun drawCodewords(
            codewords: ByteArray,
            size: Int,
            modules: BooleanArray,
            isFunction: BooleanArray,
        ) {
            var bitIndex = 0
            val totalBits = codewords.size * 8
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) {
                    for (j in 0..1) {
                        val x = right - j
                        val upward = ((right + 1) and 2) == 0
                        val y = if (upward) size - 1 - vert else vert
                        val idx = y * size + x
                        if (!isFunction[idx] && bitIndex < totalBits) {
                            modules[idx] = ((codewords[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                            bitIndex++
                        }
                    }
                }
                right -= 2
            }
        }

        private fun applyMask(mask: Int, size: Int, modules: BooleanArray, isFunction: BooleanArray) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val idx = y * size + x
                    if (isFunction[idx]) continue
                    val invert = when (mask) {
                        0 -> (y + x) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (y + x) % 3 == 0
                        4 -> ((y / 2) + (x / 3)) % 2 == 0
                        5 -> ((y * x) % 2) + ((y * x) % 3) == 0
                        6 -> (((y * x) % 2) + ((y * x) % 3)) % 2 == 0
                        7 -> (((y + x) % 2) + ((y * x) % 3)) % 2 == 0
                        else -> false
                    }
                    if (invert) modules[idx] = !modules[idx]
                }
            }
        }

        private fun computePenalty(size: Int, modules: BooleanArray): Int {
            var penalty = 0

            // Rule 1 & Rule 3 across rows.
            for (y in 0 until size) {
                var runColor = false
                var runLen = 0
                val rowOffset = y * size
                val history = IntArray(7)
                for (x in 0 until size) {
                    val dark = modules[rowOffset + x]
                    if (dark == runColor) {
                        runLen++
                        if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                    } else {
                        if (x > 0) shiftHistory(history, runLen)
                        if (!runColor) penalty += finderPenaltyCountPatterns(history) * 40
                        runColor = dark
                        runLen = 1
                    }
                }
                penalty += finderPenaltyTerminateAndCount(runColor, runLen, history, size) * 40
            }

            // Rule 1 & Rule 3 across columns.
            for (x in 0 until size) {
                var runColor = false
                var runLen = 0
                val history = IntArray(7)
                for (y in 0 until size) {
                    val dark = modules[y * size + x]
                    if (dark == runColor) {
                        runLen++
                        if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                    } else {
                        if (y > 0) shiftHistory(history, runLen)
                        if (!runColor) penalty += finderPenaltyCountPatterns(history) * 40
                        runColor = dark
                        runLen = 1
                    }
                }
                penalty += finderPenaltyTerminateAndCount(runColor, runLen, history, size) * 40
            }

            // Rule 2: 2x2 blocks of same color.
            for (y in 0 until size - 1) {
                val r0 = y * size
                val r1 = (y + 1) * size
                for (x in 0 until size - 1) {
                    val c = modules[r0 + x]
                    if (c == modules[r0 + x + 1] && c == modules[r1 + x] && c == modules[r1 + x + 1]) {
                        penalty += 3
                    }
                }
            }

            // Rule 4: balance of dark and light modules.
            var darkCount = 0
            for (m in modules) if (m) darkCount++
            val total = size * size
            val k = (kotlin.math.abs(darkCount * 20 - total * 10) + total - 1) / total - 1
            penalty += maxOf(0, k) * 10

            return penalty
        }

        private fun shiftHistory(history: IntArray, value: Int) {
            for (i in history.lastIndex downTo 1) {
                history[i] = history[i - 1]
            }
            history[0] = value
        }

        private fun finderPenaltyTerminateAndCount(
            currentRunColor: Boolean,
            currentRunLength: Int,
            history: IntArray,
            size: Int,
        ): Int {
            var runLen = currentRunLength
            if (currentRunColor) {
                shiftHistory(history, runLen)
                runLen = 0
            }
            runLen += size
            shiftHistory(history, runLen)
            return finderPenaltyCountPatterns(history)
        }

        private fun finderPenaltyCountPatterns(h: IntArray): Int {
            val n = h[1]
            if (n <= 0) return 0
            val core = h[1] == n && h[2] == n && h[3] == 3 * n && h[4] == n && h[5] == n
            if (!core) return 0
            return (if (h[0] >= n * 4 && h[6] >= n) 1 else 0) +
                (if (h[6] >= n * 4 && h[0] >= n) 1 else 0)
        }

        private class BitWriter(capacityBits: Int) {
            private val bytes = ByteArray((capacityBits + 7) / 8)
            var length: Int = 0
                private set

            fun append(value: Int, bitCount: Int) {
                for (i in bitCount - 1 downTo 0) {
                    val bit = (value ushr i) and 1
                    if (bit != 0) {
                        bytes[length ushr 3] = (bytes[length ushr 3].toInt() or (1 shl (7 - (length and 7)))).toByte()
                    }
                    length++
                }
            }

            fun toByteArray(): ByteArray = bytes
        }
    }
}
