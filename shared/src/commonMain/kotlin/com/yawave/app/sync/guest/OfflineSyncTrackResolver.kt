package com.yawave.app.sync.guest

import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.sync.engine.ResolvedSyncTrack
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTrackResolver
import com.yawave.app.sync.host.HostServerEndpoint
import com.yawave.app.sync.protocol.TrackReadySource
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
class OfflineSyncTrackResolver(
    private val accountUid: String,
    private val sessionId: String,
    private val endpointProvider: () -> HostServerEndpoint?,
    private val trackFetcher: LocalTrackFetcher = LocalTrackFetcher(),
    private val onDownloadProgress: (trackId: String, progress: Float) -> Unit = { _, _ -> },
) : SyncTrackResolver {
    private val leaseLock = AtomicBoolean(false)
    private val acquiredLeasePaths = mutableListOf<String>()

    private inline fun <T> withLeaseLock(block: () -> T): T {
        while (!leaseLock.compareAndSet(expectedValue = false, newValue = true)) {
            // Brief spin to synchronize short in-memory lease bookkeeping across threads.
        }
        return try {
            block()
        } finally {
            leaseLock.store(false)
        }
    }

    override suspend fun resolveTrack(
        track: SyncTrackMetadata,
        role: SyncRole,
    ): ResolvedSyncTrack {
        val expectFlac = track.audioExtension.equals("flac", ignoreCase = true)
        val localPath = OfflineMusicStore.acquireTrack(track.trackId, accountUid)
        if (localPath != null) {
            withLeaseLock {
                acquiredLeasePaths += localPath
            }
            return ResolvedSyncTrack(
                localUrlOrPath = localPath,
                source = TrackReadySource.LOCAL_CACHE,
                expectFlac = expectFlac,
            )
        }

        if (role == SyncRole.GUEST && !track.transferPath.isNullOrBlank()) {
            val endpoint = endpointProvider()
                ?: throw IllegalStateException("Host server endpoint is unavailable to download track ${track.trackId}")
            val downloadedPath = trackFetcher.fetchTrack(
                hostIp = endpoint.hostIp,
                port = endpoint.port,
                transferPath = track.transferPath,
                sessionId = sessionId,
                trackId = track.trackId,
                extension = track.audioExtension,
                expectedSizeBytes = track.fileSizeBytes,
                onProgress = { progress -> onDownloadProgress(track.trackId, progress) },
            )
            return ResolvedSyncTrack(
                localUrlOrPath = downloadedPath,
                source = TrackReadySource.DOWNLOADED_FROM_HOST,
                expectFlac = expectFlac,
            )
        }

        throw IllegalStateException("Track ${track.trackId} is missing locally for role $role")
    }

    fun releaseAll() {
        val paths = withLeaseLock {
            acquiredLeasePaths.toList().also { acquiredLeasePaths.clear() }
        }
        for (path in paths) {
            OfflineMusicStore.releaseTrack(path)
        }
        runCatching { trackFetcher.close() }
    }
}
