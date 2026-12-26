package com.yawave.app.ui.components

import androidx.compose.ui.unit.Constraints
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackTitleVersionRowTest {

    @Test
    fun plentyOfRoomAllowsFullTitleAndVersion() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 400,
            trailingWidth = 72,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 50,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        // 400 - (72 + 6) = 322 for title; 322 - 50 - 6 = 266 for version.
        assertEquals(322, allocation.titleMaxWidth)
        assertTrue(allocation.showVersion)
        assertEquals(266, allocation.versionMaxWidth)
    }

    @Test
    fun mediumNarrowWidthCompactsVersionAndKeepsTitleFull() {
        // Simulates "аниме" (45px) + "Prod. by @prod.johnnyfriend" (~180px) + badges (70px).
        val allocation = computeTitleVersionWidths(
            availableWidth = 200,
            trailingWidth = 70,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 45,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        // 200 - (70 + 6) = 124 for title (full 45px fits without truncation).
        // 124 - 45 - 6 = 73 left for version, so version compacts cleanly to 73px.
        assertEquals(124, allocation.titleMaxWidth)
        assertTrue(allocation.showVersion)
        assertEquals(73, allocation.versionMaxWidth)
    }

    @Test
    fun veryNarrowWidthHidesVersionBelowMinimumAndKeepsTitleFull() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 140,
            trailingWidth = 70,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 45,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        // 140 - (70 + 6) = 64 for title; 64 - 45 - 6 = 13 < 18 => hide version cleanly.
        assertEquals(64, allocation.titleMaxWidth)
        assertFalse(allocation.showVersion)
        assertEquals(0, allocation.versionMaxWidth)
    }

    @Test
    fun ultraNarrowWidthCapsTitleToRemainingAfterTrailingAndHidesVersion() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 100,
            trailingWidth = 70,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 80,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        // Trailing icons remain visible; title receives remaining 24px and version hides.
        assertEquals(24, allocation.titleMaxWidth)
        assertFalse(allocation.showVersion)
        assertEquals(0, allocation.versionMaxWidth)
    }

    @Test
    fun exactMinimumVersionWidthShowsVersion() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 145,
            trailingWidth = 70,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 45,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        // 145 - (70 + 6) = 69 for title; 69 - 45 - 6 = 18 == minVersionWidthPx => show.
        assertEquals(69, allocation.titleMaxWidth)
        assertTrue(allocation.showVersion)
        assertEquals(18, allocation.versionMaxWidth)
    }

    @Test
    fun noTrailingDoesNotReserveTrailingGap() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 200,
            trailingWidth = 40,
            hasTrailing = false,
            titleIntrinsicOrMeasuredWidth = 60,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        assertEquals(200, allocation.titleMaxWidth)
        assertTrue(allocation.showVersion)
        assertEquals(134, allocation.versionMaxWidth)
    }

    @Test
    fun noVersionNeverShowsVersionSlot() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 300,
            trailingWidth = 28,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 50,
            hasVersion = false,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        assertEquals(266, allocation.titleMaxWidth)
        assertFalse(allocation.showVersion)
        assertEquals(0, allocation.versionMaxWidth)
    }

    @Test
    fun unboundedWidthAllowsUnconstrainedTitleAndVersion() {
        val allocation = computeTitleVersionWidths(
            availableWidth = Constraints.Infinity,
            trailingWidth = 50,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 120,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        assertEquals(Constraints.Infinity, allocation.titleMaxWidth)
        assertTrue(allocation.showVersion)
        assertEquals(Constraints.Infinity, allocation.versionMaxWidth)
    }

    @Test
    fun zeroMinimumVersionWidthStillHidesWhenZeroWidthLeft() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 106,
            trailingWidth = 50,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 50,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 0,
        )

        // 106 - 56 = 50; 50 - 50 - 6 -> 0 width left, should not show empty version.
        assertEquals(50, allocation.titleMaxWidth)
        assertFalse(allocation.showVersion)
        assertEquals(0, allocation.versionMaxWidth)
    }

    @Test
    fun trailingWiderThanAvailableClampsTitleWidthToZero() {
        val allocation = computeTitleVersionWidths(
            availableWidth = 40,
            trailingWidth = 70,
            hasTrailing = true,
            titleIntrinsicOrMeasuredWidth = 50,
            hasVersion = true,
            spacingPx = 6,
            minVersionWidthPx = 18,
        )

        assertEquals(0, allocation.titleMaxWidth)
        assertFalse(allocation.showVersion)
        assertEquals(0, allocation.versionMaxWidth)
    }
}
