package com.yawave.app.network

expect object OfflineDownloadBridge {
    fun bindCancelHandler(handler: (() -> Unit)?)

    fun bindResumeHandler(handler: (() -> Unit)?)

    fun updateProgress(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Float,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Boolean,
    )
}
