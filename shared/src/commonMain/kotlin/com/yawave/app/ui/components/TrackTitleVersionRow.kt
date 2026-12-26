package com.yawave.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class TitleVersionAllocation(
    val titleMaxWidth: Int,
    val versionMaxWidth: Int,
    val showVersion: Boolean,
)

/**
 * Computes width budgets so the track title keeps priority over the gray version suffix:
 * the title gets all width remaining after trailing badges/controls, and the version suffix
 * receives only what is left after the title (or hides cleanly below [minVersionWidthPx]).
 */
internal fun computeTitleVersionWidths(
    availableWidth: Int,
    trailingWidth: Int,
    hasTrailing: Boolean,
    titleIntrinsicOrMeasuredWidth: Int,
    hasVersion: Boolean,
    spacingPx: Int,
    minVersionWidthPx: Int,
): TitleVersionAllocation {
    val safeSpacing = spacingPx.coerceAtLeast(0)
    val safeMinVersion = minVersionWidthPx.coerceAtLeast(0)

    if (availableWidth == Constraints.Infinity) {
        return TitleVersionAllocation(
            titleMaxWidth = Constraints.Infinity,
            versionMaxWidth = if (hasVersion) Constraints.Infinity else 0,
            showVersion = hasVersion,
        )
    }

    val safeAvailable = availableWidth.coerceAtLeast(0)
    val trailingReservation = if (hasTrailing) trailingWidth.coerceAtLeast(0) + safeSpacing else 0
    val remainingAfterTrailing = (safeAvailable - trailingReservation).coerceAtLeast(0)
    val usedTitleWidth = titleIntrinsicOrMeasuredWidth.coerceIn(0, remainingAfterTrailing)
    val remainingForVersion = (remainingAfterTrailing - usedTitleWidth - safeSpacing).coerceAtLeast(0)
    val showVersion = hasVersion && remainingForVersion > 0 && remainingForVersion >= safeMinVersion

    return TitleVersionAllocation(
        titleMaxWidth = remainingAfterTrailing,
        versionMaxWidth = if (showVersion) remainingForVersion else 0,
        showVersion = showVersion,
    )
}

/**
 * Single-line row for a track title, optional gray version suffix, and optional trailing
 * badges/controls (e.g. explicit mark, AI badge, overflow menu).
 *
 * Unlike `Row` with `Modifier.weight(1f, fill = false)` on the title, this layout reserves
 * space for [trailing], then lets [title] measure against all remaining width before giving
 * leftover room to [version]. As width shrinks, [version] compacts and eventually hides
 * before [title] begins to ellipsize.
 */
@Composable
internal fun TrackTitleVersionRow(
    modifier: Modifier = Modifier,
    spacing: Dp = 6.dp,
    minVersionWidth: Dp = 18.dp,
    title: @Composable () -> Unit,
    version: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Layout(
        contents = listOf(title, version ?: {}, trailing ?: {}),
        modifier = modifier,
    ) { (titleMeasurables, versionMeasurables, trailingMeasurables), constraints ->
        val spacingPx = spacing.roundToPx().coerceAtLeast(0)
        val minVersionWidthPx = minVersionWidth.roundToPx().coerceAtLeast(0)
        val hasBoundedWidth = constraints.hasBoundedWidth

        val trailingPlaceables = mutableListOf<Placeable>()
        var trailingTotalWidth = 0
        for (measurable in trailingMeasurables) {
            val gapBefore = if (trailingPlaceables.isNotEmpty()) spacingPx else 0
            val maxW = if (hasBoundedWidth) {
                (constraints.maxWidth - trailingTotalWidth - gapBefore).coerceAtLeast(0)
            } else {
                Constraints.Infinity
            }
            val placeable = measurable.measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = maxW,
                    minHeight = 0,
                    maxHeight = constraints.maxHeight,
                ),
            )
            if (placeable.width > 0 || placeable.height > 0) {
                trailingTotalWidth += gapBefore + placeable.width
                trailingPlaceables += placeable
            }
        }
        val hasTrailing = trailingPlaceables.isNotEmpty()

        val initialAllocation = computeTitleVersionWidths(
            availableWidth = if (hasBoundedWidth) constraints.maxWidth else Constraints.Infinity,
            trailingWidth = trailingTotalWidth,
            hasTrailing = hasTrailing,
            titleIntrinsicOrMeasuredWidth = 0,
            hasVersion = versionMeasurables.isNotEmpty(),
            spacingPx = spacingPx,
            minVersionWidthPx = minVersionWidthPx,
        )

        val titlePlaceables = mutableListOf<Placeable>()
        var titleTotalWidth = 0
        for (measurable in titleMeasurables) {
            val gapBefore = if (titlePlaceables.isNotEmpty()) spacingPx else 0
            val maxW = if (hasBoundedWidth) {
                (initialAllocation.titleMaxWidth - titleTotalWidth - gapBefore).coerceAtLeast(0)
            } else {
                Constraints.Infinity
            }
            val placeable = measurable.measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = maxW,
                    minHeight = 0,
                    maxHeight = constraints.maxHeight,
                ),
            )
            if (placeable.width > 0 || placeable.height > 0) {
                titleTotalWidth += gapBefore + placeable.width
                titlePlaceables += placeable
            }
        }

        val versionAllocation = computeTitleVersionWidths(
            availableWidth = if (hasBoundedWidth) constraints.maxWidth else Constraints.Infinity,
            trailingWidth = trailingTotalWidth,
            hasTrailing = hasTrailing,
            titleIntrinsicOrMeasuredWidth = titleTotalWidth,
            hasVersion = versionMeasurables.isNotEmpty(),
            spacingPx = spacingPx,
            minVersionWidthPx = minVersionWidthPx,
        )

        val versionPlaceables = mutableListOf<Placeable>()
        if (versionAllocation.showVersion) {
            var versionTotalWidth = 0
            for (measurable in versionMeasurables) {
                val gapBefore = if (versionPlaceables.isNotEmpty()) spacingPx else 0
                val maxW = if (hasBoundedWidth) {
                    (versionAllocation.versionMaxWidth - versionTotalWidth - gapBefore).coerceAtLeast(0)
                } else {
                    Constraints.Infinity
                }
                val placeable = measurable.measure(
                    Constraints(
                        minWidth = 0,
                        maxWidth = maxW,
                        minHeight = 0,
                        maxHeight = constraints.maxHeight,
                    ),
                )
                if (placeable.width > 0 || placeable.height > 0) {
                    versionTotalWidth += gapBefore + placeable.width
                    versionPlaceables += placeable
                }
            }
        }

        val allPlaceables = ArrayList<Placeable>(
            titlePlaceables.size + versionPlaceables.size + trailingPlaceables.size,
        ).apply {
            addAll(titlePlaceables)
            addAll(versionPlaceables)
            addAll(trailingPlaceables)
        }
        val contentWidth = allPlaceables.sumOf { it.width } +
            (allPlaceables.size - 1).coerceAtLeast(0) * spacingPx
        val contentHeight = allPlaceables.maxOfOrNull { it.height } ?: 0

        val layoutWidth = if (hasBoundedWidth) {
            contentWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        } else {
            contentWidth.coerceAtLeast(constraints.minWidth)
        }
        val layoutHeight = contentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(layoutWidth, layoutHeight) {
            var x = 0
            allPlaceables.forEachIndexed { index, placeable ->
                if (index > 0) x += spacingPx
                placeable.placeRelative(
                    x = x,
                    y = (layoutHeight - placeable.height) / 2,
                )
                x += placeable.width
            }
        }
    }
}
