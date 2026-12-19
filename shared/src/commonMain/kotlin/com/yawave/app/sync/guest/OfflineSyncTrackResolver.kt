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
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalAtomicApi::class)
class OfflineSyncTrackResolver(
    private val accountUid: String,
    private val sessionId: String,
    private val endpointProvider: () -> HostServerEndpoint?,
    private val trackFetcher: LocalTrackFetcher = LocalTrackFetcher(),
    private val onDownloadProgress: (trackId: String, progress: Float) -> Unit = { _, _ -> },
    private val offlineModeProvider: () -> Boolean = { true },
    private val networkAvailableProvider: () -> Boolean = { false },
    private val onlineStreamResolver: (suspend (trackId: String) -> ResolvedSyncTrack?)? = null,
    private val allowOnlineStreamProvider: () -> Boolean = { true },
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
        val baseCanStreamOnline = !offlineModeProvider() && networkAvailableProvider()
        val guestCanStreamOnline = baseCanStreamOnline && allowOnlineStreamProvider()

        acquireLocalCacheTrack(track)?.let { return it }

        when (role) {
            SyncRole.GUEST -> {
                if (guestCanStreamOnline) {
                    val onlineResolved = resolveOnlineStreamSafely(track.trackId)
                    if (onlineResolved != null) {
                        return onlineResolved
                    }
                    if (!track.transferPath.isNullOrBlank()) {
                        return downloadFromHost(track, expectFlac)
                    }
                    throw IllegalStateException("Track ${track.trackId} is unavailable online and from host")
                } else {
                    if (!track.transferPath.isNullOrBlank()) {
                        return downloadFromHost(track, expectFlac)
                    }
                    throw IllegalStateException("Track ${track.trackId} is missing locally and unavailable from host")
                }
            }
            SyncRole.HOST -> {
                if (baseCanStreamOnline) {
                    val onlineResolved = resolveOnlineStreamSafely(track.trackId)
                    if (onlineResolved != null) {
                        return onlineResolved
                    }
                }
                throw IllegalStateException("Track ${track.trackId} is missing locally for role $role")
            }
        }
    }

    private fun acquireLocalCacheTrack(
        track: SyncTrackMetadata,
    ): ResolvedSyncTrack? {
        val localPath = OfflineMusicStore.acquireTrack(track.trackId, accountUid) ?: return null
        val localExpectFlac = localPath.endsWith(".flac", ignoreCase = true) ||
            OfflineMusicStore.trackMeta(track.trackId, accountUid)?.fileName?.endsWith(".flac", ignoreCase = true) == true
        withLeaseLock {
            acquiredLeasePaths += localPath
        }
        return ResolvedSyncTrack(
            localUrlOrPath = localPath,
            source = TrackReadySource.LOCAL_CACHE,
            expectFlac = localExpectFlac,
        )
    }

    private suspend fun resolveOnlineStreamSafely(trackId: String): ResolvedSyncTrack? {
        val resolver = onlineStreamResolver ?: return null
        return try {
            resolver.invoke(trackId)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            null
        }
    }

    private suspend fun downloadFromHost(
        track: SyncTrackMetadata,
        expectFlac: Boolean,
    ): ResolvedSyncTrack {
        val transferPath = track.transferPath
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Track ${track.trackId} is missing locally and unavailable from host")
        val endpoint = endpointProvider()
            ?: throw IllegalStateException("Host server endpoint is unavailable to download track ${track.trackId}")
        val downloadedPath = trackFetcher.fetchTrack(
            hostIp = endpoint.hostIp,
            port = endpoint.port,
            transferPath = transferPath,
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
