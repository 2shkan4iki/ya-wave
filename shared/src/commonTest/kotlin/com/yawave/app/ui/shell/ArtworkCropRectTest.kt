package com.yawave.app.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArtworkCropRectTest {
    @Test
    fun aspectFillCentersTheImageAndCoversRequestedBounds() {
        val rect = calculateArtworkAspectFillRect(1600.0, 900.0, 300.0, 300.0)

        assertNotNull(rect)
        assertEquals(300.0, rect.height, 0.001)
        assertEquals(1600.0 / 3.0, rect.width, 0.001)
        assertTrue(rect.left < 0.0)
        assertEquals(rect.right - 300.0, -rect.left, 0.001)
        assertEquals(0.0, rect.top, 0.001)
    }

    @Test
    fun invalidDimensionsDoNotProduceAnArtworkRect() {
        assertNull(calculateArtworkAspectFillRect(0.0, 900.0, 300.0, 300.0))
        assertNull(calculateArtworkAspectFillRect(1600.0, 900.0, Double.NaN, 300.0))
    }
}
