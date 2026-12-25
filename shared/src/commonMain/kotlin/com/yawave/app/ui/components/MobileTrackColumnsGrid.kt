package com.yawave.app.ui.components

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Track

internal fun <T> chunkIntoMobileColumns(
    items: List<T>,
    rowsPerColumn: Int = 4,
    maxColumns: Int = 3,
): List<List<T>> {
    if (items.isEmpty() || rowsPerColumn <= 0 || maxColumns <= 0) return emptyList()
    return items.take(rowsPerColumn * maxColumns).chunked(rowsPerColumn)
}

@Composable
fun <T> MobileItemColumnsGrid(
    items: List<T>,
    rowsPerColumn: Int = 4,
    maxColumns: Int = 3,
    modifier: Modifier = Modifier,
    itemContent: @Composable (index: Int, item: T) -> Unit,
) {
    val columns = chunkIntoMobileColumns(items, rowsPerColumn = rowsPerColumn, maxColumns = maxColumns)
    if (columns.isEmpty()) return

    val listState = rememberLazyListState()
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columnWidth = if (columns.size > 1) {
            (maxWidth - 48.dp).coerceIn(240.dp, 360.dp)
        } else {
            (maxWidth - 32.dp).coerceAtLeast(200.dp)
        }

        LazyRow(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(
                items = columns,
                key = { colIdx, colItems ->
                    colItems.firstOrNull()?.let { first ->
                        if (first is com.yawave.app.network.model.Track) "${first.id}_$colIdx" else colIdx
                    } ?: colIdx
                },
                contentType = { _, _ -> "track_column" },
            ) { colIdx, colItems ->
                Column(
                    modifier = Modifier.width(columnWidth),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    colItems.forEachIndexed { rowIdx, item ->
                        itemContent(colIdx * rowsPerColumn + rowIdx, item)
                    }
                }
            }
        }
    }
}

@Composable
fun MobileTrackColumnsGrid(
    tracks: List<Track>,
    rowsPerColumn: Int = 4,
    maxColumns: Int = 3,
    modifier: Modifier = Modifier,
    itemContent: @Composable (index: Int, track: Track) -> Unit,
) {
    MobileItemColumnsGrid(
        items = tracks,
        rowsPerColumn = rowsPerColumn,
        maxColumns = maxColumns,
        modifier = modifier,
        itemContent = itemContent,
    )
}
