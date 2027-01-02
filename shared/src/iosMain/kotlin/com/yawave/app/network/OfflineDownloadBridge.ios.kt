package com.yawave.app.network

import kotlin.concurrent.Volatile
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

interface IosDownloadLiveActivityHandler {
    fun updateProgress(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Double,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Boolean,
    )
}

object IosDownloadLiveActivityBridge {
    @Volatile
    private var handler: IosDownloadLiveActivityHandler? = null

    @Volatile
    private var resumeHandler: (() -> Unit)? = null

    fun register(handler: IosDownloadLiveActivityHandler?) {
        this.handler = handler
    }

    fun bindResumeHandler(handler: (() -> Unit)?) {
        this.resumeHandler = handler
    }

    fun requestResumeManualDownloads() {
        dispatch_async(dispatch_get_main_queue()) {
            resumeHandler?.invoke()
        }
    }

    internal fun dispatchUpdate(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Float,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Boolean,
    ) {
        val clampedProgress = overallProgress.toDouble().coerceIn(0.0, 1.0)
        dispatch_async(dispatch_get_main_queue()) {
            handler?.updateProgress(
                activeCount = activeCount,
                completedCount = completedCount,
                totalCount = totalCount,
                overallProgress = clampedProgress,
                currentTrackTitle = currentTrackTitle,
                currentTrackArtist = currentTrackArtist,
                isActive = isActive,
            )
        }
    }
}

actual object OfflineDownloadBridge {
    @Volatile
    var isDownloadActive: Boolean = false
        private set

    @Volatile
    var isMusicPlaying: Boolean = false
        internal set

    @Volatile
    var cancelHandler: (() -> Unit)? = null
        private set

    actual fun bindCancelHandler(handler: (() -> Unit)?) {
        cancelHandler = handler
    }

    actual fun bindResumeHandler(handler: (() -> Unit)?) {
        IosDownloadLiveActivityBridge.bindResumeHandler(handler)
    }

    fun invokeCancel() {
        cancelHandler?.invoke()
    }

    actual fun updateProgress(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Float,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Boolean,
    ) {
        isDownloadActive = isActive
        IosDownloadLiveActivityBridge.dispatchUpdate(
            activeCount = activeCount,
            completedCount = completedCount,
            totalCount = totalCount,
            overallProgress = overallProgress,
            currentTrackTitle = currentTrackTitle,
            currentTrackArtist = currentTrackArtist,
            isActive = isActive,
        )
    }
}
