package com.yawave.app.sync.discovery

import kotlin.math.abs

data class QrCodeMatrix(
    val size: Int,
    val modules: BooleanArray,
) {
    fun get(x: Int, y: Int): Boolean = modules[y * size + x]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrCodeMatrix) return false
        return size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int = 31 * size + modules.contentHashCode()
}

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Byte mode, EC Level L, Versions 1..10).
 */
object QrCodeEncoder {

    private data class VersionSpec(
        val version: Int,
        val totalCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val group1Blocks: Int,
        val group1DataCodewords: Int,
        val group2Blocks: Int = 0,
        val group2DataCodewords: Int = 0,
        val alignmentCenters: IntArray = intArrayOf(),
    ) {
        val totalDataCodewords: Int
            get() = group1Blocks * group1DataCodewords + group2Blocks * group2DataCodewords
    }

    // EC Level L specifications for Versions 1..10 (ISO/IEC 18004 Table 9)
    private val VERSION_SPECS = arrayOf(
        VersionSpec(1, 26, 7, 1, 19, alignmentCenters = intArrayOf()),
        VersionSpec(2, 44, 10, 1, 34, alignmentCenters = intArrayOf(6, 18)),
        VersionSpec(3, 70, 15, 1, 55, alignmentCenters = intArrayOf(6, 22)),
        VersionSpec(4, 100, 20, 1, 80, alignmentCenters = intArrayOf(6, 26)),
        VersionSpec(5, 134, 26, 1, 108, alignmentCenters = intArrayOf(6, 30)),
        VersionSpec(6, 172, 18, 2, 68, alignmentCenters = intArrayOf(6, 34)),
        VersionSpec(7, 196, 20, 2, 78, alignmentCenters = intArrayOf(6, 22, 38)),
        VersionSpec(8, 242, 24, 2, 97, alignmentCenters = intArrayOf(6, 24, 42)),
        VersionSpec(9, 292, 30, 2, 116, alignmentCenters = intArrayOf(6, 26, 46)),
        VersionSpec(10, 346, 18, 2, 68, 2, 69, alignmentCenters = intArrayOf(6, 28, 50)),
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var value = 1
        for (i in 0 until 255) {
            GF_EXP[i] = value
            GF_EXP[i + 255] = value
            GF_LOG[value] = i
            value = value shl 1
            if (value >= 256) {
                value = value xor 0x11D
            }
        }
    }

    fun encode(text: String): QrCodeMatrix {
        val payload = text.encodeToByteArray()
        val spec = selectVersion(payload.size)
        val size = spec.version * 4 + 17

        val dataCodewords = encodeDataCodewords(payload, spec)
        val allCodewords = addErrorCorrectionAndInterleave(dataCodewords, spec)

        val baseModules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)
        drawFunctionPatterns(spec, size, baseModules, isFunction)
        drawCodewords(size, baseModules, isFunction, allCodewords)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = BooleanArray(0)

        for (mask in 0 until 8) {
            val candidate = baseModules.copyOf()
            applyMask(size, candidate, isFunction, mask)
            drawFormatBits(size, candidate, mask)
            val penalty = computePenaltyScore(size, candidate)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }

        // Keep bestMask used cleanly (it already produced bestModules)
        if (bestMask < 0) error("Unreachable")
        return QrCodeMatrix(size = size, modules = bestModules)
    }

    private fun selectVersion(byteLength: Int): VersionSpec {
        for (spec in VERSION_SPECS) {
            val countBits = if (spec.version <= 9) 8 else 16
            val requiredBits = 4 + countBits + byteLength * 8
            if (requiredBits <= spec.totalDataCodewords * 8) {
                return spec
            }
        }
        throw IllegalArgumentException(
            "Payload too large for QR Versions 1..10 (EC Level L): $byteLength bytes (max 271 bytes)"
        )
    }

    private fun encodeDataCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val totalDataBits = spec.totalDataCodewords * 8
        val bits = BitBuffer(totalDataBits)

        // Byte mode indicator (0100)
        bits.append(0b0100, 4)
        val countBits = if (spec.version <= 9) 8 else 16
        bits.append(payload.size, countBits)
        for (b in payload) {
            bits.append(b.toInt() and 0xFF, 8)
        }

        // Terminator (up to 4 zero bits)
        val remaining = totalDataBits - bits.length
        bits.append(0, minOf(4, remaining))

        // Pad to byte boundary
        val alignBits = (8 - (bits.length and 7)) and 7
        bits.append(0, alignBits)

        // Alternating pad codewords 0xEC, 0x11
        var padByte = 0xEC
        while (bits.length < totalDataBits) {
            bits.append(padByte, 8)
            padByte = if (padByte == 0xEC) 0x11 else 0xEC
        }

        return bits.toByteArray()
    }

    private fun addErrorCorrectionAndInterleave(data: ByteArray, spec: VersionSpec): ByteArray {
        val ecLen = spec.ecCodewordsPerBlock
        val gen = rsGeneratorPolynomial(ecLen)

        val totalBlocks = spec.group1Blocks + spec.group2Blocks
        val dataBlocks = ArrayList<ByteArray>(totalBlocks)
        val ecBlocks = ArrayList<ByteArray>(totalBlocks)

        var offset = 0
        repeat(spec.group1Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group1DataCodewords)
            offset += spec.group1DataCodewords
            dataBlocks.add(block)
            ecBlocks.add(rsComputeRemainder(block, gen))
        }
        repeat(spec.group2Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group2DataCodewords)
            offset += spec.group2DataCodewords
            dataBlocks.add(block)
            ecBlocks.add(rsComputeRemainder(block, gen))
        }

        val out = ByteArray(spec.totalCodewords)
        var outIdx = 0
        val maxDataBlockLen = maxOf(spec.group1DataCodewords, spec.group2DataCodewords)
        for (col in 0 until maxDataBlockLen) {
            for (block in dataBlocks) {
                if (col < block.size) {
                    out[outIdx++] = block[col]
                }
            }
        }
        for (col in 0 until ecLen) {
            for (ec in ecBlocks) {
                out[outIdx++] = ec[col]
            }
        }
        return out
    }

    private fun rsGeneratorPolynomial(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val factor = intArrayOf(1, GF_EXP[i])
            val next = IntArray(poly.size + 1)
            for (a in poly.indices) {
                for (b in factor.indices) {
                    next[a + b] = next[a + b] xor gfMul(poly[a], factor[b])
                }
            }
            poly = next
        }
        return poly
    }

    private fun rsComputeRemainder(data: ByteArray, gen: IntArray): ByteArray {
        val ecLen = gen.size - 1
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            for (i in 0 until ecLen - 1) {
                rem[i] = rem[i + 1]
            }
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecLen) {
                    rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
                }
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun drawFunctionPatterns(
        spec: VersionSpec,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
    ) {
        // Timing patterns
        for (i in 0 until size) {
            val dark = (i and 1) == 0
            setFunctionModule(size, modules, isFunction, 6, i, dark)
            setFunctionModule(size, modules, isFunction, i, 6, dark)
        }

        // Finder patterns + 1-module separators
        drawFinderPattern(size, modules, isFunction, 3, 3)
        drawFinderPattern(size, modules, isFunction, size - 4, 3)
        drawFinderPattern(size, modules, isFunction, 3, size - 4)

        // Alignment patterns
        val centers = spec.alignmentCenters
        for (cx in centers) {
            for (cy in centers) {
                val overlapsFinder =
                    (cx <= 8 && cy <= 8) ||
                        (cx >= size - 9 && cy <= 8) ||
                        (cx <= 8 && cy >= size - 9)
                if (!overlapsFinder) {
                    drawAlignmentPattern(size, modules, isFunction, cx, cy)
                }
            }
        }

        // Dark module
        setFunctionModule(size, modules, isFunction, 8, size - 8, true)

        // Reserve format information areas (actual bits written after masking)
        for (i in 0..8) {
            if (i != 6) {
                setFunctionModule(size, modules, isFunction, 8, i, false)
                setFunctionModule(size, modules, isFunction, i, 8, false)
            }
        }
        for (i in 0 until 8) {
            setFunctionModule(size, modules, isFunction, size - 1 - i, 8, false)
        }
        for (i in 1..7) {
            setFunctionModule(size, modules, isFunction, 8, size - i, false)
        }

        // Version information (Versions 7+)
        if (spec.version >= 7) {
            drawVersionBits(spec.version, size, modules, isFunction)
        }
    }

    private fun drawFinderPattern(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        centerX: Int,
        centerY: Int,
    ) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = centerX + dx
                val y = centerY + dy
                if (x in 0 until size && y in 0 until size) {
                    val dist = maxOf(abs(dx), abs(dy))
                    val dark = dist != 2 && dist != 4
                    setFunctionModule(size, modules, isFunction, x, y, dark)
                }
            }
        }
    }

    private fun drawAlignmentPattern(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        centerX: Int,
        centerY: Int,
    ) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val dist = maxOf(abs(dx), abs(dy))
                setFunctionModule(size, modules, isFunction, centerX + dx, centerY + dy, dist != 1)
            }
        }
    }

    private fun drawVersionBits(
        version: Int,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
    ) {
        var rem = version
        repeat(12) {
            rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val bit = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            setFunctionModule(size, modules, isFunction, a, b, bit)
            setFunctionModule(size, modules, isFunction, b, a, bit)
        }
    }

    private fun drawFormatBits(size: Int, modules: BooleanArray, mask: Int) {
        // EC Level L = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        // First copy (top-left)
        for (i in 0..5) {
            modules[i * size + 8] = ((bits ushr i) and 1) != 0
        }
        modules[7 * size + 8] = ((bits ushr 6) and 1) != 0
        modules[8 * size + 8] = ((bits ushr 7) and 1) != 0
        modules[8 * size + 7] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) {
            modules[8 * size + (14 - i)] = ((bits ushr i) and 1) != 0
        }

        // Second copy (top-right and bottom-left)
        for (i in 0..7) {
            modules[8 * size + (size - 1 - i)] = ((bits ushr i) and 1) != 0
        }
        for (i in 8..14) {
            modules[(size - 15 + i) * size + 8] = ((bits ushr i) and 1) != 0
        }
        // Dark module
        modules[(size - 8) * size + 8] = true
    }

    private fun drawCodewords(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        codewords: ByteArray,
    ) {
        var bitIndex = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) {
                right--
            }
            for (vert in 0 until size) {
                val upward = ((right + 1) and 2) == 0
                val y = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val x = right - j
                    val idx = y * size + x
                    if (!isFunction[idx]) {
                        val bit = if (bitIndex < totalBits) {
                            ((codewords[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[idx] = bit
                        bitIndex++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        mask: Int,
    ) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunction[idx]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((y / 2) + (x / 3)) % 2 == 0
                    5 -> ((x * y) % 2) + ((x * y) % 3) == 0
                    6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
                    7 -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
                    else -> false
                }
                if (invert) {
                    modules[idx] = !modules[idx]
                }
            }
        }
    }

    private fun computePenaltyScore(size: Int, modules: BooleanArray): Int {
        var penalty = 0

        // N1: 5+ consecutive modules of same color in rows and columns
        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val color = modules[y * size + x]
                if (color == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = color
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val color = modules[y * size + x]
                if (color == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = color
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // N2: 2x2 blocks of same color
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (
                    c == modules[y * size + (x + 1)] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + (x + 1)]
                ) {
                    penalty += 3
                }
            }
        }

        // N3: finder-like 1:1:3:1:1 patterns preceded or followed by 4 light modules
        for (y in 0 until size) {
            penalty += countFinderPatternInLine(size) { i -> modules[y * size + i] }
        }
        for (x in 0 until size) {
            penalty += countFinderPatternInLine(size) { i -> modules[i * size + x] }
        }

        // N4: dark module percentage deviation from 50%
        var darkCount = 0
        for (m in modules) {
            if (m) darkCount++
        }
        val total = size * size
        val k = abs(darkCount * 20 - total * 10) / total
        penalty += k * 10

        return penalty
    }

    private inline fun countFinderPatternInLine(size: Int, get: (Int) -> Boolean): Int {
        var count = 0
        var history = 0
        for (i in 0 until size) {
            history = ((history shl 1) and 0x7FF) or (if (get(i)) 1 else 0)
            if (i >= 10) {
                // 0b00001011101 = 0x05D (4 light + 1:1:3:1:1)
                // 0b10111010000 = 0x5D0 (1:1:3:1:1 + 4 light)
                if (history == 0x05D || history == 0x5D0) {
                    count += 40
                }
            }
        }
        return count
    }

    private fun setFunctionModule(
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray,
        x: Int,
        y: Int,
        dark: Boolean,
    ) {
        val idx = y * size + x
        modules[idx] = dark
        isFunction[idx] = true
    }

    private class BitBuffer(capacityBits: Int) {
        private val bytes = ByteArray((capacityBits + 7) ushr 3)
        var length: Int = 0
            private set

        fun append(value: Int, bitCount: Int) {
            for (shift in bitCount - 1 downTo 0) {
                if (((value ushr shift) and 1) != 0) {
                    val byteIdx = length ushr 3
                    val bitIdx = 7 - (length and 7)
                    bytes[byteIdx] = (bytes[byteIdx].toInt() or (1 shl bitIdx)).toByte()
                }
                length++
            }
        }

        fun toByteArray(): ByteArray = bytes
    }
}
