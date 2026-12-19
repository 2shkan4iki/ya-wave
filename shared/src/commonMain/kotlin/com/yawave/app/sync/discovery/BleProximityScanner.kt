package com.yawave.app.sync.discovery

import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.SyncInvitePayload
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class BleProximityScanner(
    private val bleLink: BleLinkAdapter,
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val config: BleProximityConfig = BleProximityConfig(),
) {
    private data class PeerRssiState(
        val emaRssi: Float,
        val sampleCount: Int,
        val aboveThresholdSinceMs: Long?,
        val lastSeenMs: Long,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _candidate = MutableStateFlow<ProximityRoomCandidate?>(null)
    val candidate: StateFlow<ProximityRoomCandidate?> = _candidate.asStateFlow()

    private val peerStates = HashMap<String, PeerRssiState>()
    private val dismissedRoomsCache = HashMap<String, Long>()
    private val resolvedRoomCodesByPeer = HashMap<String, String>()
    private val inFlightEnrichPeers = HashSet<String>()

    private var scanJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (scanJob?.isActive == true) return
        if (!bleLink.isSupported) return

        scanJob = scope.launch {
            bleLink.scanPeers(SYNC_BLE_SERVICE_UUID)
                .catch { /* BLE scan errors are non-fatal for proximity popups */ }
                .collect { peer ->
                    handleDiscoveredPeer(scope = this, peer = peer)
                }
        }
    }

    fun stop() {
        scanJob?.cancel()
        scanJob = null
        peerStates.clear()
        resolvedRoomCodesByPeer.clear()
        inFlightEnrichPeers.clear()
        _candidate.value = null
    }

    fun dismissCurrent() {
        val current = _candidate.value ?: return
        dismissedRoomsCache[current.roomCode] = clock.nowMs()
        peerStates.remove(current.peerId)
        _candidate.value = null
    }

    private fun handleDiscoveredPeer(scope: CoroutineScope, peer: BleDiscoveredPeer) {
        val rssi = peer.rssiDbm ?: return
        if (rssi >= 0) return

        val beacon = peer.serviceData?.let(BleProximityBeacon::decodeFromBytes)
            ?: BleProximityBeacon.decodeCompactLocalName(peer.name)
        val roomCode = beacon?.roomCode?.takeIf { it.isNotBlank() }
            ?: resolvedRoomCodesByPeer[peer.peerId]
            ?: peer.peerId.take(6)
        val needsWifi = beacon?.let { (it.flags and BleBeaconFlags.NEEDS_WIFI) != 0 } ?: true
        val nowMs = clock.nowMs()

        val dismissedAtMs = dismissedRoomsCache[roomCode]
        if (dismissedAtMs != null) {
            val resetByDistance = rssi <= config.rssiResetThresholdDbm
            val expiredByTime = (nowMs - dismissedAtMs) >= config.dismissCooldownMs
            if (resetByDistance || expiredByTime) {
                dismissedRoomsCache.remove(roomCode)
                peerStates.remove(peer.peerId)
            } else {
                return
            }
        }

        val prev = peerStates[peer.peerId]
        val newEma = if (prev == null) {
            rssi.toFloat()
        } else {
            config.emaAlpha * rssi + (1f - config.emaAlpha) * prev.emaRssi
        }
        val newCount = (prev?.sampleCount ?: 0) + 1
        val aboveSince = if (newEma >= config.rssiTriggerThresholdDbm.toFloat()) {
            prev?.aboveThresholdSinceMs ?: nowMs
        } else {
            null
        }
        peerStates[peer.peerId] = PeerRssiState(
            emaRssi = newEma,
            sampleCount = newCount,
            aboveThresholdSinceMs = aboveSince,
            lastSeenMs = nowMs,
        )

        val currentCandidate = _candidate.value
        if (currentCandidate != null) {
            if (currentCandidate.peerId == peer.peerId) {
                _candidate.value = currentCandidate.copy(rssiDbm = newEma.roundToInt())
            }
            return
        }

        if (newCount < config.minSamples) return
        if (aboveSince == null || (nowMs - aboveSince) < config.holdDurationMs) return
        if (!inFlightEnrichPeers.add(peer.peerId)) return

        val rssiSnapshot = newEma.roundToInt()
        scope.launch {
            try {
                val previewBytes = try {
                    bleLink.readRoomPreviewInfo(peerId = peer.peerId, serviceUuid = SYNC_BLE_SERVICE_UUID)
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Throwable) {
                    null
                }
                if (scanJob?.isActive != true) return@launch

                val previewInfo = previewBytes?.let { bytes ->
                    runCatching {
                        json.decodeFromString(BleRoomPreviewInfo.serializer(), bytes.decodeToString())
                    }.getOrNull()
                }

                val effectiveRoomCode = previewInfo?.roomCode?.takeIf { it.isNotBlank() } ?: roomCode
                resolvedRoomCodesByPeer[peer.peerId] = effectiveRoomCode

                if (isSuppressed(effectiveRoomCode, clock.nowMs())) return@launch
                if (_candidate.value != null) return@launch

                val hostName = previewInfo?.hostName?.takeIf { it.isNotBlank() }
                    ?: beacon?.let { "Комната ${it.roomCode}" }
                    ?: peer.name?.takeIf { it.isNotBlank() }
                    ?: "Комната YaWave"

                val inviteUri = previewInfo?.inviteUri?.takeIf { it.isNotBlank() }
                val resolvedCaps = when {
                    previewInfo != null && (
                        previewInfo.compatibilityTag != null ||
                            previewInfo.roomVersion > OfflineRoomVersion.LEGACY_V1_VERSION ||
                            previewInfo.minCompatibleVersion > OfflineRoomVersion.LEGACY_V1_VERSION
                        ) -> {
                        OfflineRoomVersion.resolvePeerCapabilities(
                            roomVersion = previewInfo.roomVersion,
                            minCompatibleVersion = previewInfo.minCompatibleVersion,
                            compatibilityTag = previewInfo.compatibilityTag,
                        )
                    }
                    inviteUri != null -> {
                        runCatching { SyncInvitePayload.fromUri(inviteUri).toHostCapabilities() }.getOrNull()
                            ?: OfflineRoomVersion.legacyCapabilities(
                                beacon?.protocolVersion ?: OfflineRoomVersion.LEGACY_V1_VERSION,
                            )
                    }
                    else -> {
                        OfflineRoomVersion.legacyCapabilities(
                            beacon?.protocolVersion ?: OfflineRoomVersion.LEGACY_V1_VERSION,
                        )
                    }
                }

                _candidate.value = ProximityRoomCandidate(
                    peerId = peer.peerId,
                    roomCode = effectiveRoomCode,
                    hostName = hostName,
                    currentTrackTitle = previewInfo?.currentTrackTitle?.takeIf { it.isNotBlank() },
                    currentTrackArtist = previewInfo?.currentTrackArtist?.takeIf { it.isNotBlank() },
                    rssiDbm = rssiSnapshot,
                    needsWifi = previewInfo?.needsWifi ?: needsWifi,
                    inviteUri = inviteUri,
                    roomVersion = resolvedCaps.roomVersion,
                    minCompatibleVersion = resolvedCaps.minCompatibleVersion,
                    compatibilityTag = resolvedCaps.compatibilityTag,
                )
            } finally {
                inFlightEnrichPeers.remove(peer.peerId)
            }
        }
    }

    private fun isSuppressed(roomCode: String, nowMs: Long): Boolean {
        val dismissedAtMs = dismissedRoomsCache[roomCode] ?: return false
        if ((nowMs - dismissedAtMs) >= config.dismissCooldownMs) {
            dismissedRoomsCache.remove(roomCode)
            return false
        }
        return true
    }
}
