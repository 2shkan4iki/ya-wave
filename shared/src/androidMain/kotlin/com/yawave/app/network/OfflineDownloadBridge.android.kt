package com.yawave.app.network

data class OfflineDownloadSnapshot(
    val activeCount: Int,
    val completedCount: Int,
    val totalCount: Int,
    val overallProgress: Float,
    val currentTrackTitle: String,
    val currentTrackArtist: String,
    val isActive: Boolean,
)

actual object OfflineDownloadBridge {
    @Volatile
    var latestSnapshot: OfflineDownloadSnapshot? = null
        private set

    @Volatile
    var cancelHandler: (() -> Unit)? = null
        private set

    @Volatile
    private var serviceUpdateListener: ((OfflineDownloadSnapshot?) -> Unit)? = null

    @Volatile
    private var serviceStopListener: (() -> Unit)? = null

    fun registerServiceHooks(
        onUpdate: (OfflineDownloadSnapshot?) -> Unit,
        onStop: () -> Unit,
    ) {
        serviceUpdateListener = onUpdate
        serviceStopListener = onStop
        latestSnapshot?.takeIf { it.isActive }?.let { onUpdate(it) }
    }

    actual fun bindCancelHandler(handler: (() -> Unit)?) {
        cancelHandler = handler
    }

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
        val snapshot = OfflineDownloadSnapshot(
            activeCount = activeCount,
            completedCount = completedCount,
            totalCount = totalCount,
            overallProgress = overallProgress.coerceIn(0f, 1f),
            currentTrackTitle = currentTrackTitle,
            currentTrackArtist = currentTrackArtist,
            isActive = isActive,
        )
        if (!isActive) {
            latestSnapshot = null
            serviceUpdateListener?.invoke(snapshot)
            return
        }
        latestSnapshot = snapshot
        serviceUpdateListener?.invoke(snapshot)
    }
}
