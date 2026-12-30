package com.yawave.app.ui.components

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YaPopupPositionProviderTest {

    @Test
    fun placesBelowAnchorWithoutOverlapWhenSpaceAvailable() {
        val provider = YaAnchorPopupPositionProvider(
            preferAbove = false,
            horizontalAlignment = Alignment.End,
            gapPx = 12,
            edgeMarginPx = 16,
        )
        val anchor = IntRect(left = 500, top = 200, right = 540, bottom = 240)
        val popupSize = IntSize(260, 220)
        val windowSize = IntSize(1280, 800)

        val pos = provider.calculatePosition(anchor, windowSize, LayoutDirection.Ltr, popupSize)
        assertEquals(IntOffset(x = 540 - 260, y = 240 + 12), pos)
        assertTrue(pos.y >= anchor.bottom, "Popup must not overlap anchor")
    }

    @Test
    fun flipsAboveWhenInsufficientSpaceBelow() {
        val provider = YaAnchorPopupPositionProvider(
            preferAbove = false,
            horizontalAlignment = Alignment.End,
            gapPx = 8,
            edgeMarginPx = 10,
        )
        val anchor = IntRect(left = 800, top = 720, right = 840, bottom = 760)
        val popupSize = IntSize(250, 220)
        val windowSize = IntSize(1280, 800)

        val pos = provider.calculatePosition(anchor, windowSize, LayoutDirection.Ltr, popupSize)
        assertEquals(IntOffset(x = 840 - 250, y = 720 - 220 - 8), pos)
        assertTrue(pos.y + popupSize.height <= anchor.top, "Flipped popup must sit cleanly above anchor")
    }

    @Test
    fun placesAboveAnchorAndClampsHorizontallyAtEdges() {
        val provider = YaAnchorPopupPositionProvider(
            preferAbove = true,
            horizontalAlignment = Alignment.CenterHorizontally,
            gapPx = 16,
            edgeMarginPx = 16,
        )
        // Anchor near left edge
        val anchor = IntRect(left = 10, top = 600, right = 50, bottom = 640)
        val popupSize = IntSize(300, 180)
        val windowSize = IntSize(1280, 800)

        val pos = provider.calculatePosition(anchor, windowSize, LayoutDirection.Ltr, popupSize)
        assertEquals(16, pos.x, "Should clamp to left edgeMarginPx")
        assertEquals(600 - 180 - 16, pos.y)

        // Anchor near right edge
        val rightAnchor = IntRect(left = 1230, top = 600, right = 1270, bottom = 640)
        val rightPos = provider.calculatePosition(rightAnchor, windowSize, LayoutDirection.Ltr, popupSize)
        assertEquals(1280 - 300 - 16, rightPos.x, "Should clamp to right edgeMarginPx")
    }

    @Test
    fun flipsBelowWhenPreferAboveDoesNotFitAtTop() {
        val provider = YaAnchorPopupPositionProvider(
            preferAbove = true,
            horizontalAlignment = Alignment.Start,
            gapPx = 8,
            edgeMarginPx = 12,
        )
        val anchor = IntRect(left = 40, top = 30, right = 100, bottom = 70)
        val popupSize = IntSize(240, 200)
        val windowSize = IntSize(1280, 800)

        val pos = provider.calculatePosition(anchor, windowSize, LayoutDirection.Ltr, popupSize)
        assertEquals(IntOffset(x = 40, y = 70 + 8), pos)
    }

    @Test
    fun submenuOpensToRightOfTriggerAndFlipsLeftNearRightEdge() {
        val provider = YaSubmenuPopupPositionProvider(
            gapPx = 12,
            verticalOffsetPx = -8,
            edgeMarginPx = 8,
        )
        val windowSize = IntSize(1280, 800)
        val submenuSize = IntSize(240, 160)

        // Plenty of room on the right -> opens to the right of trigger
        val midAnchor = IntRect(left = 300, top = 260, right = 560, bottom = 296)
        val rightPos = provider.calculatePosition(midAnchor, windowSize, LayoutDirection.Ltr, submenuSize)
        assertEquals(IntOffset(x = 560 + 12, y = 260 - 8), rightPos)
        assertFalse(provider.placedLeft)

        // Near right edge -> flips to the left of trigger
        val edgeAnchor = IntRect(left = 980, top = 260, right = 1240, bottom = 296)
        val leftPos = provider.calculatePosition(edgeAnchor, windowSize, LayoutDirection.Ltr, submenuSize)
        assertEquals(IntOffset(x = 980 - 240 - 12, y = 260 - 8), leftPos)
        assertTrue(provider.placedLeft)
    }

    @Test
    fun sideAnchorOpensToRightOfButtonBottomAlignedAndClampsToWindow() {
        val provider = YaSideAnchorPopupPositionProvider(
            gapPx = 12,
            edgeMarginPx = 8,
        )
        val windowSize = IntSize(1920, 1080)
        val popupSize = IntSize(410, 480)

        // Centered tune button in right stage: plenty of room to the right
        val anchor = IntRect(left = 1280, top = 820, right = 1400, bottom = 858)
        val pos = provider.calculatePosition(anchor, windowSize, LayoutDirection.Ltr, popupSize)
        assertEquals(IntOffset(x = 1400 + 12, y = 858 - 480), pos)
        assertTrue(pos.x >= anchor.right, "Wave tune popup must open to the right of the button")

        // Narrower window where right side is tight -> clamps cleanly inside right edge
        val tightWindow = IntSize(1280, 720)
        val tightAnchor = IntRect(left = 860, top = 640, right = 980, bottom = 678)
        val clamped = provider.calculatePosition(tightAnchor, tightWindow, LayoutDirection.Ltr, popupSize)
        assertEquals(1280 - 410 - 8, clamped.x)
        assertEquals(678 - 480, clamped.y)
    }
}
