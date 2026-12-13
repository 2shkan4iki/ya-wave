package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.yawave.app.network.ClipsApi
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoMediaTypeAudio
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyIsLiveStream
import platform.MediaPlayer.MPNowPlayingInfoPropertyMediaType
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun PlatformMediaControlsEffect(
    metadata: PlatformMediaMetadata?,
    onAction: (SystemMediaAction, SystemMediaSource) -> Unit,
    onSeekToSec: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onSetShuffle: (Boolean) -> Unit,
    onSetRepeatMode: (RepeatMode) -> Unit,
    stateFlow: StateFlow<AppUiState>?,
    api: YaMusicApi?,
) {
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnSeekToSec by rememberUpdatedState(onSeekToSec)
    val currentOnToggleLike by rememberUpdatedState(onToggleLike)

    val controller = remember { IosNowPlayingController() }

    DisposableEffect(Unit) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.enabled = true
        center.pauseCommand.enabled = true
        center.togglePlayPauseCommand.enabled = true
        center.stopCommand.enabled = true
        center.nextTrackCommand.enabled = true
        center.previousTrackCommand.enabled = true
        center.changePlaybackPositionCommand.enabled = true
        center.likeCommand.enabled = true
        center.likeCommand.active = false
        center.likeCommand.localizedTitle = "Like"
        center.likeCommand.localizedShortTitle = "Like"

        val playTarget = center.playCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.Play, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val pauseTarget = center.pauseCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.Pause, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val toggleTarget = center.togglePlayPauseCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.PlayPause, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val stopTarget = center.stopCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.Stop, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val nextTarget = center.nextTrackCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.NextTrack, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val prevTarget = center.previousTrackCommand.addTargetWithHandler { _ ->
            currentOnAction(SystemMediaAction.PrevTrack, SystemMediaSource.OsMediaSession)
            MPRemoteCommandHandlerStatusSuccess
        }
        val seekTarget = center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            val posEvent = event as? MPChangePlaybackPositionCommandEvent
                ?: return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            val rawPos = posEvent.positionTime
            if (!rawPos.isFinite()) {
                return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            }
            val targetSec = rawPos.coerceAtLeast(0.0).toFloat()
            controller.requestSeekSync()
            currentOnSeekToSec(targetSec)
            MPRemoteCommandHandlerStatusSuccess
        }
        val likeTarget = center.likeCommand.addTargetWithHandler { _ ->
            currentOnToggleLike()
            MPRemoteCommandHandlerStatusSuccess
        }

        onDispose {
            center.playCommand.removeTarget(playTarget)
            center.pauseCommand.removeTarget(pauseTarget)
            center.togglePlayPauseCommand.removeTarget(toggleTarget)
            center.stopCommand.removeTarget(stopTarget)
            center.nextTrackCommand.removeTarget(nextTarget)
            center.previousTrackCommand.removeTarget(prevTarget)
            center.changePlaybackPositionCommand.removeTarget(seekTarget)
            center.likeCommand.removeTarget(likeTarget)
            controller.dispose()
        }
    }

    // Collect StateFlow directly on Dispatchers.Main so Now Playing updates even when
    // iOS pauses Compose recomposition (CADisplayLink) in the background.
    DisposableEffect(stateFlow, api) {
        controller.bind(stateFlow = stateFlow, api = api)
        onDispose {
            controller.unbind()
        }
    }

    // Fallback path if stateFlow is not provided.
    LaunchedEffect(metadata, stateFlow) {
        if (stateFlow == null) {
            controller.onFallbackMetadata(metadata)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosNowPlayingController {
    private val syncTracker = NowPlayingSyncTracker()
    private val clipsApi = ClipsApi()

    private var scope: CoroutineScope? = null
    private var collectJob: Job? = null
    private var coverJob: Job? = null
    private var videoJob: Job? = null

    private var latestMetadata: PlatformMediaMetadata? = null
    private var activeCoverUrl: String? = null
    private var loadedCover: Triple<String, UIImage, MPMediaItemArtwork>? = null
    private var activeVideoTrackId: String? = null
    private var resolvedVideo: Pair<String, String?>? = null

    fun bind(stateFlow: StateFlow<AppUiState>?, api: YaMusicApi?) {
        unbind()
        val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = mediaScope

        IosAnimatedArtworkBridge.onRefreshRequested = {
            mediaScope.launch {
                publishNowPlaying(latestMetadata)
            }
        }

        if (stateFlow != null) {
            collectJob = mediaScope.launch {
                stateFlow.collect { uiState ->
                    val track = uiState.player.currentTrack
                    val meta = buildPlatformMediaMetadata(
                        player = uiState.player,
                        isLiked = track?.id in uiState.likedTrackIds,
                    )
                    handleUpdate(meta = meta, track = track, api = api, mediaScope = mediaScope)
                }
            }
        }
    }

    fun onFallbackMetadata(metadata: PlatformMediaMetadata?) {
        val mediaScope = scope ?: return
        handleUpdate(meta = metadata, track = null, api = null, mediaScope = mediaScope)
    }

    fun requestSeekSync() {
        syncTracker.requestForceSync()
    }

    fun unbind() {
        IosAnimatedArtworkBridge.onRefreshRequested = null
        collectJob?.cancel()
        collectJob = null
        coverJob?.cancel()
        coverJob = null
        videoJob?.cancel()
        videoJob = null
        scope?.cancel()
        scope = null
    }

    fun dispose() {
        unbind()
        latestMetadata = null
        activeCoverUrl = null
        loadedCover = null
        activeVideoTrackId = null
        resolvedVideo = null
        IosAnimatedArtworkBridge.handler?.clearState()
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
    }

    private fun handleUpdate(
        meta: PlatformMediaMetadata?,
        track: Track?,
        api: YaMusicApi?,
        mediaScope: CoroutineScope,
    ) {
        latestMetadata = meta

        // Cover image loading (independent of Compose recomposition)
        val url = meta?.coverUrl?.takeIf { it.isNotBlank() }
        if (url != activeCoverUrl) {
            activeCoverUrl = url
            coverJob?.cancel()
            coverJob = null
            if (url == null) {
                loadedCover = null
            } else if (loadedCover?.first != url) {
                loadedCover = null
                coverJob = mediaScope.launch {
                    val fetched = withContext(Dispatchers.IO) {
                        runCatching {
                            val nsUrl = NSURL.URLWithString(url) ?: return@runCatching null
                            val data = NSData.dataWithContentsOfURL(nsUrl) ?: return@runCatching null
                            val image = UIImage.imageWithData(data) ?: return@runCatching null
                            val sourceSize = image.size.useContents {
                                width to height
                            }
                            val artworkBound = maxOf(sourceSize.first, sourceSize.second)
                            val artwork = MPMediaItemArtwork(boundsSize = CGSizeMake(artworkBound, artworkBound)) { requestedSize ->
                                val targetSize = requestedSize.useContents {
                                    width to height
                                }
                                val rect = calculateArtworkAspectFillRect(
                                    sourceWidth = sourceSize.first,
                                    sourceHeight = sourceSize.second,
                                    targetWidth = targetSize.first,
                                    targetHeight = targetSize.second,
                                ) ?: return@MPMediaItemArtwork image

                                UIGraphicsBeginImageContextWithOptions(requestedSize, false, 0.0)
                                image.drawInRect(
                                    CGRectMake(rect.left, rect.top, rect.width, rect.height),
                                )
                                val resized = UIGraphicsGetImageFromCurrentImageContext()
                                UIGraphicsEndImageContext()
                                resized ?: image
                            }
                            Triple(url, image, artwork)
                        }.getOrNull()
                    }
                    if (activeCoverUrl == url && fetched != null) {
                        loadedCover = fetched
                        publishNowPlaying(latestMetadata)
                    }
                }
            }
        }

        // Animated artwork video URL resolution
        val trackId = meta?.trackId?.takeIf { it.isNotBlank() }
        if (trackId != activeVideoTrackId) {
            activeVideoTrackId = trackId
            videoJob?.cancel()
            videoJob = null
            if (trackId == null) {
                resolvedVideo = null
            } else if (resolvedVideo?.first != trackId) {
                resolvedVideo = null
                if (track != null && api != null) {
                    videoJob = mediaScope.launch {
                        val mp4Url = withContext(Dispatchers.IO) {
                            runCatching { clipsApi.resolveVideoUrl(api, track) }.getOrNull()
                        }
                        if (activeVideoTrackId == trackId) {
                            resolvedVideo = trackId to mp4Url
                            publishNowPlaying(latestMetadata)
                        }
                    }
                } else {
                    resolvedVideo = trackId to null
                }
            }
        }

        if (syncTracker.shouldPublish(meta)) {
            publishNowPlaying(meta)
        }
    }

    private fun publishNowPlaying(metadata: PlatformMediaMetadata?) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.nextTrackCommand.enabled = metadata?.canGoNext ?: false
        center.previousTrackCommand.enabled = metadata?.canGoPrevious ?: false
        center.changePlaybackPositionCommand.enabled = (metadata?.durationMs ?: 0L) > 0L
        center.likeCommand.enabled = metadata != null
        center.likeCommand.active = metadata?.isLiked ?: false

        val infoCenter = MPNowPlayingInfoCenter.defaultCenter()
        if (metadata == null) {
            IosAnimatedArtworkBridge.handler?.clearState()
            infoCenter.nowPlayingInfo = null
            syncTracker.recordPublished(null)
            return
        }

        val info = mutableMapOf<Any?, Any?>(
            MPMediaItemPropertyTitle to metadata.title,
            MPMediaItemPropertyArtist to metadata.artists.joinToString(", "),
            MPMediaItemPropertyAlbumTitle to metadata.album,
            MPMediaItemPropertyPlaybackDuration to (metadata.durationMs / 1000.0),
            MPNowPlayingInfoPropertyElapsedPlaybackTime to (metadata.positionMs / 1000.0),
            MPNowPlayingInfoPropertyPlaybackRate to (if (metadata.isPlaying) 1.0 else 0.0),
            MPNowPlayingInfoPropertyMediaType to MPNowPlayingInfoMediaTypeAudio.toLong(),
            MPNowPlayingInfoPropertyIsLiveStream to false,
        )

        val coverTriple = loadedCover?.takeIf { it.first == metadata.coverUrl }
        if (coverTriple != null) {
            info[MPMediaItemPropertyArtwork] = coverTriple.third
        }

        val isVideoResolved = resolvedVideo?.first == metadata.trackId
        val videoUrl = if (isVideoResolved) resolvedVideo?.second else null
        val finalInfo = IosAnimatedArtworkBridge.handler?.applyAnimatedArtwork(
            nowPlayingInfo = info,
            trackId = metadata.trackId,
            videoUrl = videoUrl,
            videoResolved = isVideoResolved,
            staticCoverImage = coverTriple?.second,
        ) ?: info

        infoCenter.nowPlayingInfo = finalInfo
        syncTracker.recordPublished(metadata)
    }
}
