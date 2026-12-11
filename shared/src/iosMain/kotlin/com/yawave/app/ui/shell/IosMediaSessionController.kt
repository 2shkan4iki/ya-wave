package com.yawave.app.ui.shell

import com.yawave.app.network.ClipsApi
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.SystemMediaAction
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import platform.UIKit.UIImage

/**
 * Pure non-Compose iOS media session controller managing [MPRemoteCommandCenter],
 * [MPNowPlayingInfoCenter], cover artwork fetching, and [IosAnimatedArtworkBridge]
 * for Lock Screen / Control Center / Dynamic Island playback.
 */
@OptIn(ExperimentalForeignApi::class)
class IosMediaSessionController(
    private val store: AppStore,
) {
    private val syncTracker = NowPlayingSyncTracker()
    private val deduplicator = SystemMediaActionDeduplicator()
    private val clipsApi = ClipsApi(store.api.client)
    private val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var collectJob: Job? = null
    private var coverJob: Job? = null
    private var videoJob: Job? = null

    private var latestMetadata: PlatformMediaMetadata? = null
    private var activeCoverUrl: String? = null
    private var loadedCover: Triple<String, UIImage, MPMediaItemArtwork>? = null
    private var activeVideoTrackId: String? = null
    private var resolvedVideo: Pair<String, String?>? = null

    private var playTarget: Any? = null
    private var pauseTarget: Any? = null
    private var toggleTarget: Any? = null
    private var stopTarget: Any? = null
    private var nextTarget: Any? = null
    private var prevTarget: Any? = null
    private var seekTarget: Any? = null
    private var likeTarget: Any? = null

    private var started = false
    private var disposed = false

    fun start() {
        if (started || disposed) return
        started = true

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

        playTarget = center.playCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch { dispatchAction(SystemMediaAction.Play) }
            MPRemoteCommandHandlerStatusSuccess
        }
        pauseTarget = center.pauseCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch { dispatchAction(SystemMediaAction.Pause) }
            MPRemoteCommandHandlerStatusSuccess
        }
        toggleTarget = center.togglePlayPauseCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch { dispatchAction(SystemMediaAction.PlayPause) }
            MPRemoteCommandHandlerStatusSuccess
        }
        stopTarget = center.stopCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch { dispatchAction(SystemMediaAction.Stop) }
            MPRemoteCommandHandlerStatusSuccess
        }
        nextTarget = center.nextTrackCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch { dispatchAction(SystemMediaAction.NextTrack) }
            MPRemoteCommandHandlerStatusSuccess
        }
        prevTarget = center.previousTrackCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch { dispatchAction(SystemMediaAction.PrevTrack) }
            MPRemoteCommandHandlerStatusSuccess
        }
        seekTarget = center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            val posEvent = event as? MPChangePlaybackPositionCommandEvent
                ?: return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            val rawPos = posEvent.positionTime
            if (!rawPos.isFinite()) {
                return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            }
            val targetSec = rawPos.coerceAtLeast(0.0).toFloat()
            mediaScope.launch {
                if (disposed) return@launch
                syncTracker.requestForceSync()
                store.seekToPosition(targetSec)
            }
            MPRemoteCommandHandlerStatusSuccess
        }
        likeTarget = center.likeCommand.addTargetWithHandler { _ ->
            if (disposed) return@addTargetWithHandler MPRemoteCommandHandlerStatusCommandFailed
            mediaScope.launch {
                if (disposed) return@launch
                store.state.value.player.currentTrack?.let(store::toggleLike)
            }
            MPRemoteCommandHandlerStatusSuccess
        }

        IosAnimatedArtworkBridge.onRefreshRequested = {
            if (!disposed) {
                mediaScope.launch {
                    publishNowPlaying(latestMetadata)
                }
            }
        }

        collectJob = mediaScope.launch {
            store.state.collect { uiState ->
                val track = uiState.player.currentTrack
                val meta = buildPlatformMediaMetadata(
                    player = uiState.player,
                    isLiked = track?.id in uiState.likedTrackIds,
                )
                handleUpdate(meta = meta, track = track, api = store.api)
            }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true

        if (started) {
            val center = MPRemoteCommandCenter.sharedCommandCenter()
            playTarget?.let { center.playCommand.removeTarget(it) }
            pauseTarget?.let { center.pauseCommand.removeTarget(it) }
            toggleTarget?.let { center.togglePlayPauseCommand.removeTarget(it) }
            stopTarget?.let { center.stopCommand.removeTarget(it) }
            nextTarget?.let { center.nextTrackCommand.removeTarget(it) }
            prevTarget?.let { center.previousTrackCommand.removeTarget(it) }
            seekTarget?.let { center.changePlaybackPositionCommand.removeTarget(it) }
            likeTarget?.let { center.likeCommand.removeTarget(it) }
        }
        playTarget = null
        pauseTarget = null
        toggleTarget = null
        stopTarget = null
        nextTarget = null
        prevTarget = null
        seekTarget = null
        likeTarget = null

        IosAnimatedArtworkBridge.onRefreshRequested = null
        collectJob?.cancel()
        collectJob = null
        coverJob?.cancel()
        coverJob = null
        videoJob?.cancel()
        videoJob = null
        mediaScope.cancel()

        latestMetadata = null
        activeCoverUrl = null
        loadedCover = null
        activeVideoTrackId = null
        resolvedVideo = null
        IosAnimatedArtworkBridge.handler?.clearState()
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
    }

    private fun dispatchAction(action: SystemMediaAction) {
        if (disposed) return
        if (!deduplicator.shouldHandle(action, SystemMediaSource.OsMediaSession)) return
        when (action) {
            SystemMediaAction.PlayPause -> store.togglePlayPause()
            SystemMediaAction.Play -> store.play()
            SystemMediaAction.Pause, SystemMediaAction.Stop -> store.pause()
            SystemMediaAction.NextTrack -> store.nextTrack()
            SystemMediaAction.PrevTrack -> store.prevTrack()
        }
    }

    private fun handleUpdate(
        meta: PlatformMediaMetadata?,
        track: Track?,
        api: YaMusicApi,
    ) {
        if (disposed) return
        latestMetadata = meta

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
                            val artwork = MPMediaItemArtwork(boundsSize = image.size) { _ -> image }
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

        val trackId = meta?.trackId?.takeIf { it.isNotBlank() }
        if (trackId != activeVideoTrackId) {
            activeVideoTrackId = trackId
            videoJob?.cancel()
            videoJob = null
            if (trackId == null) {
                resolvedVideo = null
            } else if (resolvedVideo?.first != trackId) {
                resolvedVideo = null
                if (track != null) {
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
        if (disposed) return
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
