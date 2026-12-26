package com.yawave.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Header bar layout that places [center] at the exact horizontal center of the bar,
 * regardless of asymmetric [leading] and [trailing] control widths, while guaranteeing
 * that [center] never overlaps either side.
 */
@Composable
fun CenteredHeaderBar(
    leading: @Composable () -> Unit,
    center: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    centerGap: Dp = 8.dp,
) {
    Layout(
        contents = listOf(leading, center, trailing),
        modifier = modifier,
    ) { (leadingMeasurables, centerMeasurables, trailingMeasurables), constraints ->
        val gapPx = centerGap.roundToPx().coerceAtLeast(0)
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)

        val leadingPlaceables = leadingMeasurables.map { it.measure(looseConstraints) }
        val trailingPlaceables = trailingMeasurables.map { it.measure(looseConstraints) }

        val leadingWidth = leadingPlaceables.maxOfOrNull { it.width } ?: 0
        val leadingHeight = leadingPlaceables.maxOfOrNull { it.height } ?: 0
        val trailingWidth = trailingPlaceables.maxOfOrNull { it.width } ?: 0
        val trailingHeight = trailingPlaceables.maxOfOrNull { it.height } ?: 0

        val sideInset = if (leadingWidth > 0 || trailingWidth > 0) {
            maxOf(leadingWidth, trailingWidth) + gapPx
        } else {
            0
        }
        val centerMaxWidth = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - sideInset * 2).coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val centerConstraints = constraints.copy(
            minWidth = 0,
            maxWidth = centerMaxWidth,
            minHeight = 0,
        )
        val centerPlaceables = centerMeasurables.map { it.measure(centerConstraints) }
        val centerWidth = centerPlaceables.maxOfOrNull { it.width } ?: 0
        val centerHeight = centerPlaceables.maxOfOrNull { it.height } ?: 0

        val barWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            (sideInset * 2 + centerWidth).coerceAtLeast(constraints.minWidth)
        }
        val barHeight = maxOf(constraints.minHeight, leadingHeight, trailingHeight, centerHeight)
            .coerceAtMost(constraints.maxHeight)

        layout(barWidth, barHeight) {
            leadingPlaceables.forEach { placeable ->
                placeable.placeRelative(
                    x = 0,
                    y = (barHeight - placeable.height) / 2,
                )
            }
            trailingPlaceables.forEach { placeable ->
                placeable.placeRelative(
                    x = barWidth - placeable.width,
                    y = (barHeight - placeable.height) / 2,
                )
            }
            centerPlaceables.forEach { placeable ->
                placeable.placeRelative(
                    x = (barWidth - placeable.width) / 2,
                    y = (barHeight - placeable.height) / 2,
                )
            }
        }
    }
}
