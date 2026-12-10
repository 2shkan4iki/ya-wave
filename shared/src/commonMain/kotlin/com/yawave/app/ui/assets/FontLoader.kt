package com.yawave.app.ui.assets

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

@Immutable
data class YaWaveFonts(
    val body: FontFamily = FontFamily.Default,
    val headline: FontFamily = FontFamily.Default,
)

class FontVariantBytes(
    val id: String,
    val sfntBytes: ByteArray,
    val weight: FontWeight,
    val style: FontStyle = FontStyle.Normal,
)

expect fun inflateZlib(compressed: ByteArray, expectedSize: Int): ByteArray?

expect fun createFontFamilyFromSfnt(
    familyName: String,
    variants: List<FontVariantBytes>,
): FontFamily?

/**
 * WOFF1 -> SFNT (TTF/OTF) converter with pass-through for already unpacked SFNT fonts.
 */
object WoffDecoder {
    private const val WOFF_SIGNATURE = 0x774F4646 // "wOFF"
    private const val SFNT_TRUETYPE = 0x00010000
    private const val SFNT_OTTO = 0x4F54544F // "OTTO"
    private const val SFNT_TRUE = 0x74727565 // "true"
    private const val SFNT_TYP1 = 0x74797031 // "typ1"
    private const val WOFF_HEADER_SIZE = 44
    private const val WOFF_ENTRY_SIZE = 20
    private const val MAX_SFNT_SIZE = 32 * 1024 * 1024L

    fun isSfnt(data: ByteArray): Boolean {
        if (data.size < 12) return false
        val sig = readIntBE(data, 0)
        return sig == SFNT_TRUETYPE || sig == SFNT_OTTO || sig == SFNT_TRUE || sig == SFNT_TYP1
    }

    fun woffToSfnt(data: ByteArray): ByteArray? {
        if (data.size < 12) return null
        if (isSfnt(data)) return data
        if (data.size < WOFF_HEADER_SIZE) return null
        if (readIntBE(data, 0) != WOFF_SIGNATURE) return null

        val flavor = readIntBE(data, 4)
        val numTables = readUShortBE(data, 12)
        if (numTables <= 0) return null

        val dirEnd = WOFF_HEADER_SIZE + numTables * WOFF_ENTRY_SIZE
        if (dirEnd > data.size) return null

        val tags = IntArray(numTables)
        val offsets = IntArray(numTables)
        val compLengths = IntArray(numTables)
        val origLengths = IntArray(numTables)
        val checksums = IntArray(numTables)

        var totalSize = 12L + numTables.toLong() * 16L
        for (i in 0 until numTables) {
            val base = WOFF_HEADER_SIZE + i * WOFF_ENTRY_SIZE
            val tag = readIntBE(data, base)
            val offset = readIntBE(data, base + 4)
            val compLen = readIntBE(data, base + 8)
            val origLen = readIntBE(data, base + 12)
            val checksum = readIntBE(data, base + 16)

            if (offset < 0 || compLen < 0 || origLen < 0 || compLen > origLen) return null
            if (offset.toLong() + compLen.toLong() > data.size.toLong()) return null

            tags[i] = tag
            offsets[i] = offset
            compLengths[i] = compLen
            origLengths[i] = origLen
            checksums[i] = checksum

            val padded = (origLen.toLong() + 3L) and 3L.inv()
            totalSize += padded

            if (totalSize !in 1..MAX_SFNT_SIZE) return null
        }

        val out = ByteArray(totalSize.toInt())
        var maxPow2 = 1
        var entrySelector = 0
        while (maxPow2 * 2 <= numTables) {
            maxPow2 *= 2
            entrySelector++
        }

        val searchRange = maxPow2 * 16
        val rangeShift = numTables * 16 - searchRange

        writeIntBE(out, 0, flavor)
        writeUShortBE(out, 4, numTables)
        writeUShortBE(out, 6, searchRange)
        writeUShortBE(out, 8, entrySelector)
        writeUShortBE(out, 10, rangeShift)

        var writeOffset = 12 + numTables * 16
        for (i in 0 until numTables) {
            val recBase = 12 + i * 16
            writeIntBE(out, recBase, tags[i])
            writeIntBE(out, recBase + 4, checksums[i])
            writeIntBE(out, recBase + 8, writeOffset)
            writeIntBE(out, recBase + 12, origLengths[i])

            val srcOffset = offsets[i]
            val compLen = compLengths[i]
            val origLen = origLengths[i]
            if (compLen < origLen) {
                val slice = data.copyOfRange(srcOffset, srcOffset + compLen)
                val inflated = inflateZlib(slice, origLen) ?: return null
                if (inflated.size != origLen) return null
                inflated.copyInto(out, writeOffset)
            } else {
                data.copyInto(out, writeOffset, srcOffset, srcOffset + origLen)
            }

            writeOffset += (origLen + 3) and 3.inv()
        }

        return out
    }

    private fun readIntBE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 24) or
            ((b[offset + 1].toInt() and 0xFF) shl 16) or
            ((b[offset + 2].toInt() and 0xFF) shl 8) or
            (b[offset + 3].toInt() and 0xFF)

    private fun readUShortBE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 8) or (b[offset + 1].toInt() and 0xFF)

    private fun writeIntBE(b: ByteArray, offset: Int, v: Int) {
        b[offset] = (v ushr 24).toByte()
        b[offset + 1] = (v ushr 16).toByte()
        b[offset + 2] = (v ushr 8).toByte()
        b[offset + 3] = v.toByte()
    }

    private fun writeUShortBE(b: ByteArray, offset: Int, v: Int) {
        b[offset] = (v ushr 8).toByte()
        b[offset + 1] = v.toByte()
    }
}
