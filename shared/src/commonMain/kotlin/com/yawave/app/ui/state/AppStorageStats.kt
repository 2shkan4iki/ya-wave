package com.yawave.app.ui.state

import androidx.compose.runtime.Immutable

enum class AppStorageCategory {
    Audio,
    Photos,
    Text,
    Other,
}

@Immutable
data class AppStorageBreakdown(
    val audioBytes: Long = 0L,
    val audioFileCount: Int = 0,
    val photoBytes: Long = 0L,
    val photoFileCount: Int = 0,
    val textBytes: Long = 0L,
    val textFileCount: Int = 0,
    val otherBytes: Long = 0L,
    val otherFileCount: Int = 0,
    val scanned: Boolean = false,
    val loading: Boolean = false,
) {
    val totalBytes: Long
        get() = (audioBytes.coerceAtLeast(0L) +
            photoBytes.coerceAtLeast(0L) +
            textBytes.coerceAtLeast(0L) +
            otherBytes.coerceAtLeast(0L))

    fun bytesFor(category: AppStorageCategory): Long = when (category) {
        AppStorageCategory.Audio -> audioBytes.coerceAtLeast(0L)
        AppStorageCategory.Photos -> photoBytes.coerceAtLeast(0L)
        AppStorageCategory.Text -> textBytes.coerceAtLeast(0L)
        AppStorageCategory.Other -> otherBytes.coerceAtLeast(0L)
    }

    fun countFor(category: AppStorageCategory): Int = when (category) {
        AppStorageCategory.Audio -> audioFileCount.coerceAtLeast(0)
        AppStorageCategory.Photos -> photoFileCount.coerceAtLeast(0)
        AppStorageCategory.Text -> textFileCount.coerceAtLeast(0)
        AppStorageCategory.Other -> otherFileCount.coerceAtLeast(0)
    }
}

@Immutable
data class StorageBarSegment(
    val category: AppStorageCategory,
    val bytes: Long,
    val fraction: Float,
)

/**
 * Computes normalized horizontal bar segments for all non-empty storage categories.
 * Applies a small minimum visible sliver ([minVisibleFraction]) so small non-zero categories
 * (such as text/metadata next to large offline audio libraries) remain clearly visible while
 * keeping all segment fractions summing to 1.0.
 */
internal fun computeStorageBarSegments(
    breakdown: AppStorageBreakdown,
    minVisibleFraction: Float = 0.03f,
): List<StorageBarSegment> {
    val nonZero = AppStorageCategory.entries
        .map { cat -> cat to breakdown.bytesFor(cat) }
        .filter { (_, bytes) -> bytes > 0L }
    if (nonZero.isEmpty()) return emptyList()

    val total = nonZero.sumOf { it.second }.toDouble()
    if (total <= 0.0) return emptyList()

    val rawFractions = nonZero.map { (_, bytes) -> (bytes.toDouble() / total).toFloat() }
    val clampedMin = minVisibleFraction.coerceIn(0f, 1f / nonZero.size.toFloat())
    val boosted = rawFractions.map { maxOf(it, clampedMin) }
    val boostedSum = boosted.sum().coerceAtLeast(1e-6f)

    return nonZero.mapIndexed { idx, (cat, bytes) ->
        StorageBarSegment(
            category = cat,
            bytes = bytes,
            fraction = (boosted[idx] / boostedSum).coerceIn(0f, 1f),
        )
    }
}

expect suspend fun scanAppStorageBreakdown(accountUid: String): AppStorageBreakdown

expect suspend fun clearPlatformAudioTempCaches(): Long

expect suspend fun clearPlatformPhotoCaches(): Long

expect suspend fun clearPlatformTextAndLogCaches(): Long

expect suspend fun clearPlatformOtherCaches(): Long
