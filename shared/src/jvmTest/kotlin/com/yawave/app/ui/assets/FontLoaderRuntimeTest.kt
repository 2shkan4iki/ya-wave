package com.yawave.app.ui.assets

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.yawave.app.network.HttpClientFactory
import java.awt.Font as AwtFont
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FontLoaderRuntimeTest {

    @Test
    fun loadsAndDecodesYsTextAndHeadlineFontsFromRealAsar() = runTest {
        val fontFiles = listOf(
            "YSText-Regular.woff" to FontWeight.Normal,
            "YSText-Medium.woff" to FontWeight.Medium,
            "YSText-Bold.woff" to FontWeight.Bold,
            "YSMusic-HeadlineBold.woff" to FontWeight.Bold,
        )

        for ((fileName, _) in fontFiles) {
            val raw = PlatformAssetStorage.readFromLocalBundle("app/fonts/$fileName")
            assertNotNull(raw, "Expected app/fonts/$fileName to be readable from local app.asar")
            assertFalse(WoffDecoder.isSfnt(raw), "$fileName should be WOFF1 before decoding")

            val sfnt = WoffDecoder.woffToSfnt(raw)
            assertNotNull(sfnt, "Failed to decode WOFF1 -> SFNT for $fileName")
            assertTrue(WoffDecoder.isSfnt(sfnt), "Decoded $fileName must have valid SFNT header")
            assertTrue(sfnt.size > raw.size, "Decoded SFNT for $fileName should be larger than compressed WOFF")

            // Verify real JVM font parser accepts the reconstructed TrueType binary
            val awtFont = AwtFont.createFont(AwtFont.TRUETYPE_FONT, ByteArrayInputStream(sfnt))
            assertTrue(awtFont.family.isNotBlank(), "Parsed AWT font family should not be blank for $fileName")
            assertTrue(awtFont.numGlyphs > 100, "Parsed AWT font should have glyphs for $fileName (got ${awtFont.numGlyphs})")
        }

        // Verify AssetStore.loadFonts() wires both body and headline FontFamily instances
        val client = HttpClientFactory.create()
        try {
            val store = AssetStore(client)
            assertEquals(FontFamily.Default, store.fonts.value.body)
            assertEquals(FontFamily.Default, store.fonts.value.headline)

            store.loadFonts()
            assertNotEquals(FontFamily.Default, store.fonts.value.body, "Expected YS Text body FontFamily to load")
            assertNotEquals(FontFamily.Default, store.fonts.value.headline, "Expected YSMusic-HeadlineBold FontFamily to load")
        } finally {
            client.close()
        }
    }

    @Test
    fun woffDecoderHandlesEdgeCasesAndSfntPassThrough() {
        // Empty and too-short inputs
        assertNull(WoffDecoder.woffToSfnt(ByteArray(0)))
        assertNull(WoffDecoder.woffToSfnt(ByteArray(11)))
        assertNull(WoffDecoder.woffToSfnt("not a font file at all".encodeToByteArray()))

        // Valid WOFF signature but truncated header
        val truncatedWoff = byteArrayOf(0x77, 0x4F, 0x46, 0x46, 0, 1, 0, 0, 0, 0, 0, 44, 0, 1)
        assertNull(WoffDecoder.woffToSfnt(truncatedWoff))

        // Valid SFNT signature passes through unchanged
        val fakeSfnt = ByteArray(16)
        fakeSfnt[0] = 0x00
        fakeSfnt[1] = 0x01
        fakeSfnt[2] = 0x00
        fakeSfnt[3] = 0x00
        assertTrue(WoffDecoder.isSfnt(fakeSfnt))
        assertContentEquals(fakeSfnt, WoffDecoder.woffToSfnt(fakeSfnt))

        // Empty variants list returns null (caller falls back to FontFamily.Default)
        assertNull(createFontFamilyFromSfnt("Empty", emptyList()))

        // Crafted WOFF1 with origLen near Int.MAX_VALUE must not overflow or OOM
        val overflowWoff = ByteArray(44 + 20)
        // signature "wOFF"
        overflowWoff[0] = 0x77; overflowWoff[1] = 0x4F; overflowWoff[2] = 0x46; overflowWoff[3] = 0x46
        // flavor 0x00010000
        overflowWoff[4] = 0x00; overflowWoff[5] = 0x01; overflowWoff[6] = 0x00; overflowWoff[7] = 0x00
        // numTables = 1
        overflowWoff[12] = 0x00; overflowWoff[13] = 0x01
        // table entry: offset=64, compLen=0, origLen=0x7FFFFFFE
        overflowWoff[44 + 7] = 64
        overflowWoff[44 + 12] = 0x7F; overflowWoff[44 + 13] = 0xFF.toByte()
        overflowWoff[44 + 14] = 0xFF.toByte(); overflowWoff[44 + 15] = 0xFE.toByte()
        assertNull(WoffDecoder.woffToSfnt(overflowWoff))

        // inflateZlib edge cases
        assertNull(inflateZlib(ByteArray(0), 10))
        assertNull(inflateZlib(byteArrayOf(1, 2, 3), -1))
    }

    @Test
    fun platformAssetStorageSupportsNestedCachePaths() {
        val key = "test-nested/sub/sample.bin"
        val payload = "ya-wave-font-cache-check".encodeToByteArray()
        val cacheRoot = File(System.getProperty("user.home").orEmpty(), ".cache/ya-wave/assets")
        val testDir = File(cacheRoot, "test-nested")
        try {
            PlatformAssetStorage.writeCached(key, payload)
            val readBack = PlatformAssetStorage.readCached(key)
            assertNotNull(readBack)
            assertContentEquals(payload, readBack)

            // Overwrite existing nested cache entry
            val updated = "ya-wave-font-cache-updated".encodeToByteArray()
            PlatformAssetStorage.writeCached(key, updated)
            val readUpdated = PlatformAssetStorage.readCached(key)
            assertNotNull(readUpdated)
            assertContentEquals(updated, readUpdated)
        } finally {
            testDir.deleteRecursively()
        }
    }
}
