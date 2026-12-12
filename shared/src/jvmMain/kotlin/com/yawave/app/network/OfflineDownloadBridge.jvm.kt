package com.yawave.app.network

actual object OfflineDownloadBridge {
    actual fun bindCancelHandler(handler: (() -> Unit)?) = Unit

    actual fun updateProgress(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Float,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Boolean,
    ) = Unit
}
