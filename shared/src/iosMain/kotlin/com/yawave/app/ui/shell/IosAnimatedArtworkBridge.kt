package com.yawave.app.ui.shell

import platform.UIKit.UIImage

/**
 * Bridge implemented by the iOS app target (Swift/Objective-C) to attach iOS 26+
 * MPMediaItemAnimatedArtwork to MPNowPlayingInfoCenter dictionaries without
 * requiring Xcode 26 SDK symbols at compile time.
 */
interface IosAnimatedArtworkHandler {
    fun applyAnimatedArtwork(
        nowPlayingInfo: Map<Any?, *>,
        trackId: String,
        videoUrl: String?,
        videoResolved: Boolean,
        staticCoverImage: UIImage?,
    ): Map<Any?, *>

    fun clearState()

    fun clearCache(): Int = 0
}

object IosAnimatedArtworkBridge {
    internal var handler: IosAnimatedArtworkHandler? = null
    internal var onRefreshRequested: (() -> Unit)? = null

    fun register(handler: IosAnimatedArtworkHandler) {
        this.handler = handler
    }

    fun requestRefresh() {
        onRefreshRequested?.invoke()
    }
}
