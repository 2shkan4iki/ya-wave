package com.yawave.app.ui.components

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.player.CoverAuraColors
import com.yawave.app.ui.player.extractCoverAuraColors
import com.yawave.app.ui.player.intArrayToImageBitmap
import com.yawave.app.ui.player.rgbToHsl
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BeatAuraCanvasTest {
    @Test
    fun winterThemeDoesNotOverrideAuraColors() {
        val redCover = CoverAuraColors(
            primary = Color(0xFFD92632),
            secondary = Color(0xFFE63E2E),
            tertiary = Color(0xFF9E1828),
        )
        val normalCoverPalette = resolveWaveAuraPalette(
            baseColor = RgbColor(220, 30, 40),
            fallbackColor = Color(0xFF881122),
            isWinter = false,
            coverColors = redCover,
        )
        val winterCoverPalette = resolveWaveAuraPalette(
            baseColor = RgbColor(220, 30, 40),
            fallbackColor = Color(0xFF881122),
            isWinter = true,
            coverColors = redCover,
        )
        assertEquals(normalCoverPalette, winterCoverPalette)
        assertTrue(winterCoverPalette.top.red > winterCoverPalette.top.blue * 2f)

        val normalBasePalette = resolveWaveAuraPalette(
            baseColor = RgbColor(220, 30, 40),
            fallbackColor = null,
            isWinter = false,
        )
        val winterBasePalette = resolveWaveAuraPalette(
            baseColor = RgbColor(220, 30, 40),
            fallbackColor = null,
            isWinter = true,
        )
        assertEquals(normalBasePalette, winterBasePalette)
        assertTrue(winterBasePalette.top.red > winterBasePalette.top.blue * 2f)

        val normalDefault = resolveWaveAuraPalette(
            baseColor = null,
            fallbackColor = null,
            isWinter = false,
        )
        val winterDefault = resolveWaveAuraPalette(
            baseColor = null,
            fallbackColor = null,
            isWinter = true,
        )
        assertEquals(normalDefault, winterDefault)
        assertTrue(
            winterDefault.top.red > winterDefault.top.blue,
            "Default fallback aura must stay warm-neutral rather than icy winter blue: $winterDefault",
        )
    }

    @Test
    fun palettePrefersCoverColorsThenBaseColorThenFallbackColor() {
        val cover = CoverAuraColors(
            primary = Color(0xFFEB6B1E),
            secondary = Color(0xFF2FA4E7),
            tertiary = Color(0xFF9C3D10),
        )
        val base = RgbColor(230, 50, 90)
        val fallback = Color(red = 0.1f, green = 0.8f, blue = 0.2f, alpha = 1f)

        val fromCover = resolveWaveAuraPalette(
            baseColor = base,
            fallbackColor = fallback,
            coverColors = cover,
        )
        assertEquals(cover.primary, fromCover.top)
        assertEquals(cover.secondary, fromCover.middle)
        assertEquals(cover.tertiary, fromCover.bottom)

        val fromBase = resolveWaveAuraPalette(
            baseColor = base,
            fallbackColor = fallback,
            coverColors = null,
        )
        assertTrue(fromBase.top.red > fromBase.top.green * 1.8f, "Expected red baseColor hue, got $fromBase")
        assertNotEquals(fromCover, fromBase)

        val fromFallback = resolveWaveAuraPalette(
            baseColor = null,
            fallbackColor = fallback,
            coverColors = null,
        )
        assertTrue(fromFallback.top.green > fromFallback.top.red * 1.5f, "Expected green fallbackColor hue, got $fromFallback")
    }

    @Test
    fun extractCoverAuraColorsCapturesRedMultiColorAndMonochromeCovers() {
        val w = 48
        val h = 48

        // 1. Monochromatic red cover with dark borders stays rich red
        val redPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x < 6 || x >= w - 6 || y < 6 || y >= h - 6) {
                0xFF0A0A0A.toInt()
            } else {
                0xFFD41E28.toInt()
            }
        }
        val redAura = extractCoverAuraColors(intArrayToImageBitmap(redPixels, w, h))
        assertNotNull(redAura)
        assertTrue(redAura.primary.red > redAura.primary.blue * 2f, "Expected red primary, got ${redAura.primary}")
        assertTrue(redAura.secondary.red > redAura.secondary.blue * 2f, "Expected red secondary, got ${redAura.secondary}")
        assertTrue(redAura.tertiary.red > redAura.tertiary.blue * 2f, "Expected red tertiary, got ${redAura.tertiary}")

        // 2. Multi-color collage (orange + sky blue) captures BOTH hues
        val collagePixels = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < (w * 3) / 5) 0xFFF27D16.toInt() else 0xFF2DA8E8.toInt()
        }
        val collageAura = extractCoverAuraColors(intArrayToImageBitmap(collagePixels, w, h))
        assertNotNull(collageAura)
        assertTrue(
            collageAura.primary.red > collageAura.primary.blue * 1.5f,
            "Expected orange primary, got ${collageAura.primary}",
        )
        assertTrue(
            collageAura.secondary.blue > collageAura.secondary.red * 1.5f,
            "Expected sky-blue secondary, got ${collageAura.secondary}",
        )

        // 3. B&W achromatic cover returns neutral silver/slate aura
        val bwPixels = IntArray(w * h) { idx ->
            if ((idx / w) < h / 2) 0xFF202020.toInt() else 0xFFDCDCDC.toInt()
        }
        val bwAura = extractCoverAuraColors(intArrayToImageBitmap(bwPixels, w, h))
        assertNotNull(bwAura)
        val bwHsl = rgbToHsl(bwAura.primary.red, bwAura.primary.green, bwAura.primary.blue)
        assertTrue(bwHsl[1] <= 0.10f, "Expected low-saturation neutral aura for B&W cover, got sat=${bwHsl[1]}")
    }

    @Test
    fun auraSideExpandsWithBeatAndClampsOutOfRangeValues() {
        val quietLandscape = computeAuraSide(width = 1280f, height = 800f, beat = 0f)
        val punchLandscape = computeAuraSide(width = 1280f, height = 800f, beat = 1f)
        assertTrue(abs(punchLandscape - quietLandscape * 1.22f) < 1e-3f)

        val quietPortrait = computeAuraSide(width = 390f, height = 844f, beat = 0f)
        val punchPortrait = computeAuraSide(width = 390f, height = 844f, beat = 1f)
        assertTrue(punchPortrait > quietPortrait * 1.20f)

        assertEquals(quietLandscape, computeAuraSide(1280f, 800f, beat = -0.5f))
        assertEquals(punchLandscape, computeAuraSide(1280f, 800f, beat = 2.0f))
    }

    @Test
    fun auraPhaseAccumulatorFreezesWhenPausedAndAcceleratesOnBeat() {
        val quietAcc = AuraPhaseAccumulator()
        val beatAcc = AuraPhaseAccumulator()

        assertEquals(1.0f, quietAcc.advance(timeSec = 1.0f, beat = 0f))
        assertEquals(1.0f, beatAcc.advance(timeSec = 1.0f, beat = 0f))

        // Frozen timeSec (paused): zero phase drift
        assertEquals(1.0f, quietAcc.advance(timeSec = 1.0f, beat = 0.9f))

        // Advancing timeSec: strong beat accelerates plasma phase by 1.95x
        val pQuiet = quietAcc.advance(timeSec = 1.1f, beat = 0f)
        val pBeat = beatAcc.advance(timeSec = 1.1f, beat = 1f)
        assertTrue(abs((pQuiet - 1.0f) - 0.1f) < 1e-4f, "Expected 1.0x advance, got ${pQuiet - 1.0f}")
        assertTrue(abs((pBeat - 1.0f) - 0.195f) < 1e-4f, "Expected 1.95x advance, got ${pBeat - 1.0f}")
        assertTrue(pBeat > pQuiet)
    }
}
