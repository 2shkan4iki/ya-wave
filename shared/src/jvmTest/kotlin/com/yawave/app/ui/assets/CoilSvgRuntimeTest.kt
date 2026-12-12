package com.yawave.app.ui.assets

import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.yawave.app.network.HttpClientFactory
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CoilSvgRuntimeTest {

    @Test
    fun allYaIconIdsExtractFromRealAsarAndDecodeWithCoilSvgDecoder() = runTest {
        val raw = PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
        assertNotNull(raw, "Expected app/icons/sprite.svg to be readable from local app.asar")
        val sheet = SpriteSheet(raw.decodeToString())

        val missing = mutableListOf<String>()
        for (icon in YaIconId.entries) {
            val bytes = sheet.svgBytes(icon.symbolId)
            if (bytes == null) {
                missing += "${icon.name}(${icon.symbolId})"
            }
        }
        assertTrue(missing.isEmpty(), "Missing/unparseable icons in real sprite.svg: $missing")

        // Now test actual Coil 3 + SvgDecoder + Skiko runtime decoding for ALL YaIconIds
        // and verify none of the transparent-background icons render as a solid opaque square.
        val client = HttpClientFactory.create()
        try {
            val loader = createYaWaveImageLoader(PlatformContext.INSTANCE, client)
            val solidSquareIcons = mutableListOf<String>()
            val emptyIcons = mutableListOf<String>()
            for (icon in YaIconId.entries) {
                val bytes = assertNotNull(sheet.svgBytes(icon.symbolId))
                val request = ImageRequest.Builder(PlatformContext.INSTANCE)
                    .data(bytes)
                    .size(48, 48)
                    .build()
                val result = loader.execute(request)
                assertIs<SuccessResult>(
                    result,
                    "Coil failed to decode SVG for ${icon.name} (${icon.symbolId}): $result",
                )
                assertTrue(result.image.width > 0 && result.image.height > 0)

                // Rasterize to a Skia Surface and verify pixels aren't 100% opaque (solid square bug) or 0% opaque (blank)
                val w = result.image.width
                val h = result.image.height
                val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
                result.image.draw(surface.canvas)
                val bitmap = org.jetbrains.skia.Bitmap()
                bitmap.allocN32Pixels(w, h)
                surface.readPixels(bitmap, 0, 0)
                var opaqueCount = 0
                val total = w * h
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val alpha = (bitmap.getColor(x, y) ushr 24) and 0xFF
                        if (alpha > 10) opaqueCount++
                    }
                }
                if (opaqueCount == 0) {
                    emptyIcons += "${icon.name}(${icon.symbolId})"
                } else if (opaqueCount >= (total * 0.92).toInt() && icon != YaIconId.PlusBadge) {
                    solidSquareIcons += "${icon.name}(${icon.symbolId}, $opaqueCount/$total)"
                }
            }
            assertTrue(emptyIcons.isEmpty(), "Icons rendered completely blank: $emptyIcons")
            assertTrue(solidSquareIcons.isEmpty(), "Icons rendered as solid squares: $solidSquareIcons")
        } finally {
            client.close()
        }
    }
}
