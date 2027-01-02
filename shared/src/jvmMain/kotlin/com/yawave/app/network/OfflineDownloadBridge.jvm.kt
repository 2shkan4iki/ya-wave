package com.yawave.app.network

internal data class OfflineDownloadBridgeUpdate(
    val activeCount: Int,
    val completedCount: Int,
    val totalCount: Int,
    val overallProgress: Float,
    val currentTrackTitle: String,
    val currentTrackArtist: String,
    val isActive: Boolean,
)

actual object OfflineDownloadBridge {
    internal var testObserver: ((OfflineDownloadBridgeUpdate) -> Unit)? = null

    actual fun bindCancelHandler(handler: (() -> Unit)?) = Unit

    actual fun bindResumeHandler(handler: (() -> Unit)?) = Unit

    actual fun updateProgress(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Float,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Boolean,
    ) {
        testObserver?.invoke(
            OfflineDownloadBridgeUpdate(
                activeCount = activeCount,
                completedCount = completedCount,
                totalCount = totalCount,
                overallProgress = overallProgress,
                currentTrackTitle = currentTrackTitle,
                currentTrackArtist = currentTrackArtist,
                isActive = isActive,
            ),
        )
    }
}
