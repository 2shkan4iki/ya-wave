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
import com.yawave.app.ui.state.MediaTimelineState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.state.SystemMediaAction
import kotlin.math.roundToLong
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSLock
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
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
    timelineFlow: StateFlow<MediaTimelineState>?,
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
    DisposableEffect(stateFlow, timelineFlow, api) {
        controller.bind(stateFlow = stateFlow, timelineFlow = timelineFlow, api = api)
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
private object NowPlayingCoverDiskCache {
    private const val DIR_NAME = "ya-wave-nowplaying-covers"
    private const val MAX_BYTES = 20L * 1024L * 1024L
    private const val PRUNE_TARGET_BYTES = 16L * 1024L * 1024L
    private val lock = NSLock()

    private fun cacheDirPath(): String? {
        val caches = NSSearchPathForDirectoriesInDomains(
            NSCachesDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: return null
        return "$caches/$DIR_NAME"
    }

    private fun fileNameForUrl(url: String): String {
        var hash = 14695981039346656037uL
        val prime = 1099511628211uL
        for (byte in url.encodeToByteArray()) {
            hash = hash xor byte.toUByte().toULong()
            hash *= prime
        }
        return "cover_${hash.toString(16)}.img"
    }

    private fun ensureDir(path: String): Boolean {
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(path)) return true
        return fm.createDirectoryAtPath(
            path = path,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }

    fun load(url: String): NSData? {
        val dir = cacheDirPath() ?: return null
        val path = "$dir/${fileNameForUrl(url)}"
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        if (data.length == 0uL) return null
        runCatching {
            NSFileManager.defaultManager.setAttributes(
                attributes = mapOf<Any?, Any?>(NSFileModificationDate to NSDate()),
                ofItemAtPath = path,
                error = null,
            )
        }
        return data
    }

    fun save(url: String, data: NSData) {
        if (data.length == 0uL) return
        val dir = cacheDirPath() ?: return
        val name = fileNameForUrl(url)
        lock.lock()
        try {
            if (!ensureDir(dir)) return
            val path = "$dir/$name"
            if (data.writeToFile(path, atomically = true)) {
                pruneIfNeededLocked(dir = dir, protectedFileName = name)
            }
        } finally {
            lock.unlock()
        }
    }

    fun remove(url: String) {
        val dir = cacheDirPath() ?: return
        val path = "$dir/${fileNameForUrl(url)}"
        lock.lock()
        try {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        } finally {
            lock.unlock()
        }
    }

    fun clear(): Int {
        val dir = cacheDirPath() ?: return 0
        lock.lock()
        try {
            val fm = NSFileManager.defaultManager
            val names = fm.contentsOfDirectoryAtPath(dir, error = null)
                ?.mapNotNull { it as? String }
                .orEmpty()
            var removed = 0
            for (name in names) {
                if (fm.removeItemAtPath("$dir/$name", error = null)) {
                    removed++
                }
            }
            fm.removeItemAtPath(dir, error = null)
            return removed
        } finally {
            lock.unlock()
        }
    }

    private fun pruneIfNeededLocked(dir: String, protectedFileName: String) {
        val fm = NSFileManager.defaultManager
        val names = fm.contentsOfDirectoryAtPath(dir, error = null)
            ?.mapNotNull { it as? String }
            .orEmpty()
        if (names.isEmpty()) return

        data class Entry(val name: String, val path: String, val size: Long, val mtime: Double)

        var totalBytes = 0L
        val entries = ArrayList<Entry>(names.size)
        for (name in names) {
            val path = "$dir/$name"
            val attrs = fm.attributesOfItemAtPath(path, error = null) ?: continue
            val size = (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
            val mtime = (attrs[NSFileModificationDate] as? NSDate)?.timeIntervalSince1970 ?: 0.0
            totalBytes += size
            entries += Entry(name = name, path = path, size = size, mtime = mtime)
        }
        if (totalBytes <= MAX_BYTES) return

        entries.sortBy { it.mtime }
        for (entry in entries) {
            if (totalBytes <= PRUNE_TARGET_BYTES) break
            if (entry.name == protectedFileName) continue
            if (fm.removeItemAtPath(entry.path, error = null)) {
                totalBytes = (totalBytes - entry.size).coerceAtLeast(0L)
            }
        }
    }
}

internal fun clearNowPlayingCoverCache(): Int = NowPlayingCoverDiskCache.clear()

internal actual fun clearPlatformMediaCaches(): Int {
    val animatedRemoved = runCatching { IosAnimatedArtworkBridge.handler?.clearCache() ?: 0 }.getOrDefault(0)
    val coversRemoved = runCatching { clearNowPlayingCoverCache() }.getOrDefault(0)
    return animatedRemoved + coversRemoved
}

@OptIn(ExperimentalForeignApi::class)
private class IosNowPlayingController {
    private val syncTracker = NowPlayingSyncTracker(driftThresholdMs = 500L)
    private val clipsApi = ClipsApi()

    private var scope: CoroutineScope? = null
    private var collectJob: Job? = null
    private var coverJob: Job? = null
    private var videoJob: Job? = null

    private var boundTimelineFlow: StateFlow<MediaTimelineState>? = null
    private var latestMetadata: PlatformMediaMetadata? = null
    private var activeCoverUrl: String? = null
    private var loadedCover: Triple<String, UIImage, MPMediaItemArtwork>? = null
    private var activeVideoTrackId: String? = null
    private var resolvedVideo: Pair<String, String?>? = null

    private fun currentLiveMetadata(): PlatformMediaMetadata? {
        val base = latestMetadata ?: return null
        val timeline = boundTimelineFlow?.value ?: return base
        val posMs = timeline.positionSec.takeIf { it.isFinite() && it >= 0f }
            ?.let { (it * 1000f).roundToLong() }
            ?: base.positionMs
        val rate = timeline.playbackRate.takeIf { it.isFinite() && it > 0f } ?: base.playbackRate
        return base.copy(
            positionMs = posMs,
            playbackRate = rate,
            isBuffering = timeline.isBuffering,
            syncEpoch = timeline.syncEpoch,
        )
    }

    fun bind(
        stateFlow: StateFlow<AppUiState>?,
        timelineFlow: StateFlow<MediaTimelineState>?,
        api: YaMusicApi?,
    ) {
        unbind()
        boundTimelineFlow = timelineFlow
        val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = mediaScope

        IosAnimatedArtworkBridge.onRefreshRequested = {
            mediaScope.launch {
                publishNowPlaying(currentLiveMetadata())
            }
        }

        if (stateFlow != null) {
            val combinedFlow = if (timelineFlow != null) {
                combine(stateFlow, timelineFlow) { uiState, timeline -> uiState to timeline }
            } else {
                stateFlow.map { it to null }
            }
            collectJob = mediaScope.launch {
                combinedFlow.collect { (uiState, timeline) ->
                    val track = uiState.player.currentTrack
                    val meta = buildPlatformMediaMetadata(
                        player = uiState.player,
                        isLiked = track?.id in uiState.likedTrackIds,
                        positionSecOverride = timeline?.positionSec,
                        playbackRate = timeline?.playbackRate ?: 1f,
                        isBuffering = timeline?.isBuffering ?: false,
                        syncEpoch = timeline?.syncEpoch ?: 0L,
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
        boundTimelineFlow = null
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
                            val cachedData = NowPlayingCoverDiskCache.load(url)
                            val cachedImage = cachedData?.let { UIImage.imageWithData(it) }
                            if (cachedData != null && cachedImage == null) {
                                NowPlayingCoverDiskCache.remove(url)
                            }
                            val image = cachedImage ?: run {
                                val nsUrl = NSURL.URLWithString(url) ?: return@runCatching null
                                val data = NSData.dataWithContentsOfURL(nsUrl) ?: return@runCatching null
                                val decoded = UIImage.imageWithData(data) ?: return@runCatching null
                                NowPlayingCoverDiskCache.save(url, data)
                                decoded
                            }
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
                        publishNowPlaying(currentLiveMetadata())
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
                            publishNowPlaying(currentLiveMetadata())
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

        val effectiveRate = if (metadata.isPlaying && !metadata.isBuffering) {
            metadata.playbackRate.toDouble().takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.25, 4.0) ?: 1.0
        } else {
            0.0
        }
        val info = mutableMapOf<Any?, Any?>(
            MPMediaItemPropertyTitle to metadata.title,
            MPMediaItemPropertyArtist to metadata.artists.joinToString(", "),
            MPMediaItemPropertyAlbumTitle to metadata.album,
            MPMediaItemPropertyPlaybackDuration to (metadata.durationMs / 1000.0),
            MPNowPlayingInfoPropertyElapsedPlaybackTime to (metadata.positionMs / 1000.0),
            MPNowPlayingInfoPropertyPlaybackRate to effectiveRate,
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
