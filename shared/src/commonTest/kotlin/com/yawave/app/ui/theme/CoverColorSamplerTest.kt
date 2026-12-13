package com.yawave.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.model.RgbColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CoverColorSamplerTest {
    @Test
    fun averageRgbIgnoresTransparentPixelsAndAveragesOpaqueOnes() {
        val pixels = arrayOf(
            Color(1f, 0f, 0f, 1f),
            Color(0f, 0f, 1f, 1f),
            Color(0f, 1f, 0f, 0.2f),
            Color(0f, 0f, 0f, 0f),
        )
        val rgb = CoverColorSampler.averageRgb(width = 2, height = 2) { x, y ->
            pixels[y * 2 + x]
        }
        assertEquals(RgbColor(128, 0, 128), rgb)
    }

    @Test
    fun averageRgbReturnsNullWhenEmptyOrAllTransparent() {
        assertNull(CoverColorSampler.averageRgb(width = 0, height = 0) { _, _ -> Color.White })
        assertNull(CoverColorSampler.averageRgb(width = 2, height = 2) { _, _ -> Color(1f, 1f, 1f, 0.1f) })
    }
}
