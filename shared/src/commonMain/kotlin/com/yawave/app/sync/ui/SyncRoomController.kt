package com.yawave.app.sync.ui

import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.getPlatform
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.localTrackCoverPath
import com.yawave.app.network.localTrackCoverUri
import com.yawave.app.network.model.Track
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.discovery.BleLinkAdapter
import com.yawave.app.sync.discovery.BleProximityScanner
import com.yawave.app.sync.discovery.GuestJoinOutcome
import com.yawave.app.sync.discovery.MdnsServiceInfo
import com.yawave.app.sync.discovery.PinExchangeResult
import com.yawave.app.sync.discovery.PlatformBleLink
import com.yawave.app.sync.discovery.PlatformHotspotController
import com.yawave.app.sync.discovery.PlatformMdnsDiscovery
import com.yawave.app.sync.discovery.ProximityRoomCandidate
import com.yawave.app.sync.discovery.SYNC_BLE_SERVICE_UUID
import com.yawave.app.sync.discovery.SyncDiscoveryCoordinator
import com.yawave.app.sync.discovery.SyncPermissionRequiredException
import com.yawave.app.sync.discovery.SyncPermissionStatus
import com.yawave.app.sync.discovery.ensureBlePermissions
import com.yawave.app.sync.discovery.ensureLocalNetworkPermission
import com.yawave.app.sync.discovery.hostCapabilities
import com.yawave.app.sync.discovery.txtValue
import com.yawave.app.sync.engine.IncomingGuestActionRequest
import com.yawave.app.sync.engine.ResolvedSyncTrack
import com.yawave.app.sync.engine.RoomQueueState
import com.yawave.app.sync.engine.RoomSyncEngine
import com.yawave.app.sync.engine.RoomSyncState
import com.yawave.app.sync.engine.SyncRole
import com.yawave.app.sync.engine.SyncSessionPhase
import com.yawave.app.sync.engine.SyncTrackMetadata
import com.yawave.app.sync.engine.SyncTrackResolver
import com.yawave.app.sync.engine.SyncTransitionMode
import com.yawave.app.sync.guest.LocalTrackFetcher
import com.yawave.app.sync.guest.OfflineSyncTrackResolver
import com.yawave.app.sync.guest.SyncTempCache
import com.yawave.app.sync.host.HostServerEndpoint
import com.yawave.app.sync.host.LocalSyncHostServer
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.sync.host.audioContentTypeForExtension
import com.yawave.app.sync.host.openLocalAudioFileSource
import com.yawave.app.sync.lifecycle.PlatformSyncSessionKeeper
import com.yawave.app.sync.lifecycle.SyncLifecycleEvent
import com.yawave.app.sync.protocol.GuestActionDecision
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestPermissionMode
import com.yawave.app.sync.protocol.GuestPlaybackPermissions
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomFeature
import com.yawave.app.sync.protocol.OfflineRoomNegotiator
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomCompatibilityStatus
import com.yawave.app.sync.relay.DEFAULT_SYNC_RELAY_URL
import com.yawave.app.sync.relay.KtorSyncRelayClient
import com.yawave.app.sync.relay.RelayGuestRoomTransport
import com.yawave.app.sync.relay.RelayHostRoomTransport
import com.yawave.app.sync.relay.SyncRelayClient
import com.yawave.app.sync.relay.extractRelayHostLabel
import com.yawave.app.sync.relay.formatJoinCode
import com.yawave.app.sync.relay.normalizeJoinCode
import com.yawave.app.sync.relay.normalizeRelayBaseUrl
import com.yawave.app.sync.relay.resolveEffectiveRelayBaseUrl
import com.yawave.app.sync.relay.validateRelayWsPath
import com.yawave.app.sync.protocol.RoomIncompatibilityReason
import com.yawave.app.sync.protocol.RoomNegotiatedCompatibility
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.protocol.SyncRoomDjSettings
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.BleRole
import com.yawave.app.sync.transport.BleRoomTransport
import com.yawave.app.sync.transport.LocalWebSocketRoomTransport
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import com.yawave.app.sync.transport.isLocalLanHost
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.encodeURLPathPart
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class GuestRequestSubmitResult {
    SENT_FOR_APPROVAL,
    SENT_ALLOWED,
    BLOCKED_BY_POLICY,
    UNSUPPORTED_BY_ROOM_VERSION,
    THROTTLED,
    NOT_GUEST,
}

fun currentSyncPlatformName(): String = with(getPlatform()) {
    when {
        isAndroid -> "android"
        isIos -> "ios"
        else -> "desktop"
    }
}

@OptIn(ExperimentalAtomicApi::class)
class SyncRoomController(
    private val audioPlayer: AudioPlayer?,
    parentScope: CoroutineScope,
    private val accountUidProvider: () -> String,
    private val offlineMusicStore: OfflineMusicStore = OfflineMusicStore,
    private val isPlayingProvider: () -> Boolean = { false },
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val bleLink: BleLinkAdapter = PlatformBleLink(),
    private val hotspotController: PlatformHotspotController = PlatformHotspotController(),
    private val mdnsDiscovery: PlatformMdnsDiscovery = PlatformMdnsDiscovery(),
    private val hostDisplayNameProvider: () -> String = { "Хост YaWave" },
    initialFeatureEnabled: Boolean = false,
    initialBluetoothOffsetMs: Long = 0L,
    initialGuestPermissions: GuestPlaybackPermissions = GuestPlaybackPermissions(),
    private val guestDisplayNameProvider: () -> String = { "Гость" },
    private val requestExpiryMs: Long = 30_000L,
    private val guestRequestThrottleMs: Long = 600L,
    private val offlineModeProvider: () -> Boolean = { true },
    private val networkAvailableProvider: () -> Boolean = { false },
    private val onlineStreamResolver: (suspend (trackId: String) -> ResolvedSyncTrack?)? = null,
    initialDjSettings: SyncRoomDjSettings = SyncRoomDjSettings(),
    private val transferHttpClient: HttpClient? = null,
    private val localCapabilities: OfflineRoomCapabilities = OfflineRoomVersion.LOCAL_CAPABILITIES,
    private val blePermissionsRequester: suspend (forHost: Boolean) -> SyncPermissionStatus = ::ensureBlePermissions,
    private val relayBaseUrlProvider: () -> String = { DEFAULT_SYNC_RELAY_URL },
    private val relayApiKeyProvider: () -> String = { "" },
    private val relayClient: SyncRelayClient = KtorSyncRelayClient(),
    private val relayHostTransportFactory: ((
        baseUrl: String,
        wsPath: String,
        hostToken: String,
        onExplicitClose: suspend () -> Unit,
    ) -> RoomTransport)? = null,
    private val relayGuestTransportFactory: ((
        baseUrl: String,
        wsPath: String,
        guestToken: String,
    ) -> RoomTransport)? = null,
) {
    private val controllerScope = CoroutineScope(
        parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]),
    )
    private val isTestScope: Boolean =
        parentScope.coroutineContext[ContinuationInterceptor]?.toString()?.contains("TestDispatcher") == true
    private val ioDispatcher: CoroutineDispatcher =
        if (isTestScope) (parentScope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher) else offlineIoDispatcher
    private val discoveryCoordinator = SyncDiscoveryCoordinator(
        bleLink = bleLink,
        hotspotController = hotspotController,
        mdnsDiscovery = mdnsDiscovery,
        clock = clock,
        parentScope = controllerScope,
        blePermissionsRequester = blePermissionsRequester,
    )
    private val proximityScanner = BleProximityScanner(bleLink = bleLink, clock = clock)
    private val lifecycleMutex = Mutex()

    @Volatile
    private var featureEnabled: Boolean = initialFeatureEnabled

    @Volatile
    private var hostGuestPermissions: GuestPlaybackPermissions = initialGuestPermissions

    @Volatile
    private var hostDjSettings: SyncRoomDjSettings = initialDjSettings

    private val _state = MutableStateFlow(
        SyncRoomUiState(
            bluetoothLatencyOffsetMs = initialBluetoothOffsetMs.coerceIn(-300L, 300L),
            canStartHotspot = hotspotController.canStartProgrammaticHotspot,
            canUseBle = bleLink.isSupported,
            featureEnabled = initialFeatureEnabled,
            effectiveGuestPermissions = initialGuestPermissions,
            compatibility = OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()),
        ),
    )
    val state: StateFlow<SyncRoomUiState> = _state.asStateFlow()
    val proximityCandidate: StateFlow<ProximityRoomCandidate?> = proximityScanner.candidate
    private val _queueState = MutableStateFlow(RoomQueueState())
    val queueState: StateFlow<RoomQueueState> = _queueState.asStateFlow()

    private val _pendingHostRequests = MutableStateFlow<List<PendingGuestActionRequestUi>>(emptyList())
    val pendingHostRequests: StateFlow<List<PendingGuestActionRequestUi>> = _pendingHostRequests.asStateFlow()
    private val _hostApprovedActions = MutableSharedFlow<HostApprovedGuestAction>(extraBufferCapacity = 32)
    val hostApprovedActions: SharedFlow<HostApprovedGuestAction> = _hostApprovedActions.asSharedFlow()
    private val _guestActionFeedback = MutableSharedFlow<GuestActionFeedback>(extraBufferCapacity = 32)
    val guestActionFeedback: SharedFlow<GuestActionFeedback> = _guestActionFeedback.asSharedFlow()

    var onExecuteHostGuestAction: (suspend (HostApprovedGuestAction) -> String?)? = null

    @Volatile
    private var activeEngine: RoomSyncEngine? = null
    @Volatile
    private var activeHostServer: LocalSyncHostServer? = null
    private var activeTrackResolver: OfflineSyncTrackResolver? = null
    @Volatile
    private var activeGuestEndpoint: HostServerEndpoint? = null
    private var activeRoomId: String? = null
    @Volatile
    private var activeHostLoadedTrackId: String? = null
    private val hostLocalFiles = MutableStateFlow<Map<String, String>>(emptyMap())
    private val hostLocalTrackExtensions = MutableStateFlow<Map<String, String>>(emptyMap())
    private val hostOnlineStreams = MutableStateFlow<Map<String, ResolvedSyncTrack>>(emptyMap())
    private val hostTrackDownloadMutex = Mutex()
    private val inFlightHostDownloads = HashMap<String, Deferred<Pair<String, Long>?>>()
    private val transferHttpClientLock = SyncReLock()
    @Volatile
    private var ownedTransferHttpClient: HttpClient? = null
    private val requestExpiryJobs = MutableStateFlow<Map<String, Job>>(emptyMap())
    private val pendingGuestTrackTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    private val lastGuestRequestAtByAction = MutableStateFlow<Map<GuestActionKind, Long>>(emptyMap())
    private val guestRequestSeq = AtomicLong(0L)
    private val sessionGeneration = AtomicLong(0L)
    private val pinAuthGeneration = AtomicLong(0L)
    private val remoteCodeGeneration = AtomicLong(0L)

    private data class DetachedSyncSession(
        val generation: Long,
        val engine: RoomSyncEngine?,
        val hostServer: LocalSyncHostServer?,
        val trackResolver: OfflineSyncTrackResolver?,
        val roomId: String?,
        val guestAudioAlreadyStopped: Boolean = false,
    ) {
        val hasResources: Boolean
            get() = engine != null || hostServer != null || trackResolver != null || roomId != null
    }

    private var discoveryJob: Job? = null
    private var stateCollectorJob: Job? = null
    private var queueStateCollectorJob: Job? = null
    private var audioStateCollectorJob: Job? = null
    private var incomingGuestRequestsJob: Job? = null
    private var guestPermissionsJob: Job? = null
    private var roomDjSettingsJob: Job? = null
    private var allDevicesOnlineJob: Job? = null
    private var compatibilityJob: Job? = null
    private var guestActionResponsesJob: Job? = null
    @Volatile
    private var roomActionJob: Job? = null
    @Volatile
    private var pinAuthJob: Job? = null
    @Volatile
    private var remoteCodeJob: Job? = null
    private var hostPlaybackJob: Job? = null
    private var hostQueueJob: Job? = null

    @Volatile
    private var hostTransitioning: Boolean = false

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var isAppForeground: Boolean = false

    private var lastHostBlePreviewKey: String? = null

    @Volatile
    private var lastQueueSyncTrackId: String? = null

    internal val isActiveHost: Boolean
        get() = _state.value.let {
            it.isActive && it.role == SyncRole.HOST && it.transportKind != null && activeEngine != null
        }

    internal val isActiveGuest: Boolean
        get() = _state.value.let { it.isActive && it.role == SyncRole.GUEST }

    internal val isHostTransitioning: Boolean
        get() = hostTransitioning

    internal fun hasLoadedHostTrack(trackId: String?): Boolean =
        trackId != null && activeHostLoadedTrackId == trackId

    fun setFeatureEnabled(enabled: Boolean) {
        if (released) return
        featureEnabled = enabled
        _state.update { it.copy(featureEnabled = enabled) }
        if (!enabled) {
            cancelPendingPinAuth()
            proximityScanner.stop()
            stopNearbyDiscovery()
            clearPendingHostRequests()
            if (_state.value.isActive ||
                _state.value.pendingManualWifi != null ||
                activeEngine != null ||
                roomActionJob?.isActive == true
            ) {
                leaveRoom()
            } else {
                resetUiStateToIdle(clearStatus = true)
            }
            _state.update {
                it.copy(
                    featureEnabled = false,
                    errorMessage = null,
                    errorRequiresSettings = false,
                    statusMessage = null,
                    nearbyHosts = emptyList(),
                )
            }
        } else {
            maybeStartProximityScanner()
        }
    }

    fun setAppForeground(isForeground: Boolean) {
        if (released) return
        isAppForeground = isForeground
        if (isForeground) {
            maybeStartProximityScanner()
        } else {
            proximityScanner.stop()
        }
    }

    private fun maybeStartProximityScanner() {
        if (featureEnabled && isAppForeground && !_state.value.isActive && bleLink.isSupported && !released) {
            proximityScanner.start(controllerScope)
        }
    }

    fun acceptProximityCandidate() {
        if (!featureEnabled || released) return
        val candidate = proximityScanner.candidate.value ?: return
        if (!checkPreJoinCompatibility(candidate.hostCapabilities())) return
        val uri = candidate.inviteUri?.takeIf { it.isNotBlank() }
        if (uri != null) {
            val parsedInvite = runCatching { SyncInvitePayload.fromUri(uri.trim()) }.getOrNull()
            if (parsedInvite != null && !checkPreJoinCompatibility(parsedInvite.toHostCapabilities())) return
            proximityScanner.stop()
            joinByInviteUri(uri)
        } else if (candidate.needsWifi) {
            _state.update {
                it.copy(
                    errorMessage = "Для подключения к комнате по Wi-Fi отсканируйте QR-код на экране хоста",
                    errorRequiresSettings = false,
                )
            }
        } else {
            proximityScanner.stop()
            val fallbackInvite = SyncInvitePayload(
                protocolVersion = candidate.roomVersion,
                roomId = candidate.roomCode,
                hostPlatform = "unknown",
                transportMode = InviteTransportMode.BLE_ONLY,
                sessionToken = "",
                bleServiceUuid = SYNC_BLE_SERVICE_UUID,
                minCompatibleVersion = candidate.minCompatibleVersion,
                compatibilityTag = candidate.compatibilityTag,
            )
            connectWithInvite(fallbackInvite)
        }
    }

    fun dismissProximityCandidate() {
        proximityScanner.dismissCurrent()
    }

    fun startHostRoom(
        preferBleOnly: Boolean = false,
        preferHotspot: Boolean = false,
        preferRemoteRelay: Boolean = false,
        hostPlatform: String = currentSyncPlatformName(),
    ) {
        if (!featureEnabled || released) return
        proximityScanner.stop()
        val player = audioPlayer ?: run {
            _state.update { it.copy(errorMessage = "Аудиоплеер недоступен", errorRequiresSettings = false) }
            maybeStartProximityScanner()
            return
        }
        if (preferRemoteRelay && (offlineModeProvider() || !networkAvailableProvider())) {
            _state.update {
                it.copy(
                    errorMessage = "Для удалённой комнаты нужен доступ в интернет (отключите офлайн-режим)",
                    errorRequiresSettings = false,
                )
            }
            maybeStartProximityScanner()
            return
        }

        val prior = detachActiveSessionAndResetUi(clearStatus = true)
        val myGen = prior.generation
        roomActionJob = controllerScope.launch {
            lifecycleMutex.withLock {
                var hostServer: LocalSyncHostServer? = null
                var engine: RoomSyncEngine? = null
                var resolver: OfflineSyncTrackResolver? = null
                var roomId: String? = null
                var handled = false
                try {
                    if (prior.hasResources) {
                        withContext(ioDispatcher + NonCancellable) {
                            teardownDetachedResourcesLocked(prior, stopDiscovery = true)
                        }
                    }
                    if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock

                    if (preferRemoteRelay) {
                        val baseUrl = resolveEffectiveRelayBaseUrl(relayBaseUrlProvider())
                        _state.update {
                            it.copy(
                                isActive = true,
                                role = SyncRole.HOST,
                                roomId = null,
                                phase = SyncSessionPhase.CONNECTING,
                                errorMessage = null,
                                errorRequiresSettings = false,
                                statusMessage = "Создание удалённой комнаты…",
                                pendingManualWifi = null,
                                remoteJoinCode = null,
                            )
                        }

                        val created = relayClient.createRoom(
                            baseUrl = baseUrl,
                            maxPeers = LocalSyncHostServer.MAX_PEERS,
                            apiKey = relayApiKeyProvider().takeIf { it.isNotBlank() },
                        ).getOrElse { err ->
                            if (err is CancellationException) throw err
                            handled = true
                            if (sessionGeneration.load() == myGen && !released) {
                                _state.update {
                                    it.copy(
                                        isActive = false,
                                        role = null,
                                        roomId = null,
                                        phase = SyncSessionPhase.ERROR,
                                        statusMessage = null,
                                        errorMessage = err.message ?: "Не удалось создать удалённую комнату",
                                        errorRequiresSettings = false,
                                    )
                                }
                                maybeStartProximityScanner()
                            }
                            return@withLock
                        }

                        if (sessionGeneration.load() != myGen || released || !featureEnabled) {
                            withContext(ioDispatcher + NonCancellable) {
                                runCatching {
                                    relayClient.closeRoom(baseUrl, created.roomId, created.hostToken)
                                }
                            }
                            return@withLock
                        }

                        roomId = created.roomId
                        val formattedCode = formatJoinCode(created.joinCode)
                        val invite = SyncInvitePayload(
                            protocolVersion = localCapabilities.roomVersion,
                            roomId = created.roomId,
                            hostPlatform = hostPlatform,
                            transportMode = InviteTransportMode.REMOTE_RELAY,
                            sessionToken = created.guestToken,
                            relayUrl = baseUrl,
                            joinCode = formattedCode,
                            wsPath = created.wsPath,
                            minCompatibleVersion = localCapabilities.minCompatibleVersion,
                            compatibilityTag = localCapabilities.compatibilityTag,
                        )
                        val transport = createRelayHostTransport(
                            baseUrl = baseUrl,
                            wsPath = created.wsPath,
                            hostToken = created.hostToken,
                            onExplicitClose = {
                                relayClient.closeRoom(baseUrl, created.roomId, created.hostToken)
                            },
                        )
                        val createdResolver = createResolver(created.roomId)
                        resolver = createdResolver
                        val createdEngine = RoomSyncEngine(
                            transport = transport,
                            audioPlayer = player,
                            trackResolver = createHostAwareTrackResolver(createdResolver),
                            clock = clock,
                            parentScope = controllerScope,
                            offlineModeProvider = offlineModeProvider,
                            networkAvailableProvider = networkAvailableProvider,
                            ensureHostTrackTransferPath = { trackId -> ensureHostTrackTransferPath(trackId) },
                            localCapabilities = localCapabilities,
                        )
                        engine = createdEngine
                        createdEngine.setBluetoothLatencyOffsetMs(_state.value.bluetoothLatencyOffsetMs)

                        activeRoomId = created.roomId
                        activeTrackResolver = createdResolver
                        activeEngine = createdEngine
                        activeHostServer = null
                        activeGuestEndpoint = null

                        observeEngineState(createdEngine)
                        PlatformSyncSessionKeeper.acquireHostSession(created.roomId)

                        try {
                            createdEngine.start(SyncRole.HOST)
                            if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock
                            createdEngine.hostUpdateGuestPermissions(hostGuestPermissions)
                            if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock
                            createdEngine.hostUpdateDjSettings(hostDjSettings)
                            if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock

                            _state.update {
                                it.copy(
                                    isActive = true,
                                    role = SyncRole.HOST,
                                    roomId = created.roomId,
                                    transportKind = transport.kind,
                                    inviteUri = invite.toUri(),
                                    wifiQrPayload = null,
                                    roomPin = null,
                                    isVerifyingPin = false,
                                    remoteJoinCode = formattedCode,
                                    isJoiningByCode = false,
                                    hostEndpointLabel = extractRelayHostLabel(baseUrl),
                                    statusMessage = "Удалённая комната открыта",
                                    errorMessage = null,
                                    errorRequiresSettings = false,
                                )
                            }
                            handled = true
                        } catch (err: Throwable) {
                            if (err is CancellationException || sessionGeneration.load() != myGen || released || !featureEnabled) {
                                throw err
                            }
                            handled = true
                            withContext(ioDispatcher + NonCancellable) {
                                cancelSessionJobsAndBookkeeping()
                                clearActiveSessionRefsIfMatching(createdEngine, null, createdResolver, created.roomId)
                                teardownDetachedResourcesLocked(
                                    DetachedSyncSession(
                                        generation = myGen,
                                        engine = createdEngine,
                                        hostServer = null,
                                        trackResolver = createdResolver,
                                        roomId = created.roomId,
                                    ),
                                    stopDiscovery = false,
                                )
                            }
                            resetUiStateToIdle(clearStatus = true)
                            _state.update {
                                it.copy(
                                    isActive = false,
                                    role = null,
                                    roomId = null,
                                    phase = SyncSessionPhase.ERROR,
                                    errorMessage = err.message ?: "Не удалось подключиться к серверу синхронизации",
                                    errorRequiresSettings = false,
                                )
                            }
                            maybeStartProximityScanner()
                        }
                        return@withLock
                    }

                    val createdRoomId = generateRoomId()
                    roomId = createdRoomId
                    val createdHostServer = LocalSyncHostServer(
                        clock = clock,
                        coverFileResolver = { trackId -> localCoverPath(trackId) },
                    )
                    hostServer = createdHostServer

                    _state.update {
                        it.copy(
                            isActive = true,
                            role = SyncRole.HOST,
                            roomId = createdRoomId,
                            phase = SyncSessionPhase.CONNECTING,
                            errorMessage = null,
                            errorRequiresSettings = false,
                            statusMessage = "Запуск локальной комнаты…",
                            pendingManualWifi = null,
                        )
                    }

                    val sessionResult = discoveryCoordinator.startHost(
                        roomId = createdRoomId,
                        hostPlatform = hostPlatform,
                        preferBleOnly = preferBleOnly,
                        preferHotspot = preferHotspot,
                        hostServer = createdHostServer,
                        hostDisplayName = hostDisplayNameProvider(),
                        localCapabilities = localCapabilities,
                    )
                    if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock

                    val session = sessionResult.getOrElse { err ->
                        if (err is CancellationException) throw err
                        handled = true
                        withContext(ioDispatcher + NonCancellable) {
                            runCatching { discoveryCoordinator.stopAll() }
                            runCatching { createdHostServer.stop() }
                        }
                        if (sessionGeneration.load() == myGen && !released) {
                            _state.update {
                                it.copy(
                                    isActive = false,
                                    role = null,
                                    roomId = null,
                                    phase = SyncSessionPhase.ERROR,
                                    statusMessage = null,
                                    errorMessage = err.message ?: "Не удалось создать офлайн-комнату",
                                    errorRequiresSettings = (err as? SyncPermissionRequiredException)?.requiresSettings == true,
                                )
                            }
                            maybeStartProximityScanner()
                        }
                        return@withLock
                    }

                    val transport: RoomTransport = if (session.invite.transportMode == InviteTransportMode.BLE_ONLY) {
                        withContext(ioDispatcher + NonCancellable) {
                            runCatching { createdHostServer.stop() }
                        }
                        if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock
                        BleRoomTransport(
                            role = BleRole.HOST,
                            serviceUuid = session.invite.bleServiceUuid ?: SYNC_BLE_SERVICE_UUID,
                            handshakePayload = session.inviteUri.encodeToByteArray(),
                            bleLink = bleLink,
                            clock = clock,
                            parentScope = controllerScope,
                            alreadyAdvertising = true,
                            sessionToken = session.invite.sessionToken,
                        )
                    } else {
                        activeHostServer = createdHostServer
                        createdHostServer.asRoomTransport()
                    }

                    val createdResolver = createResolver(createdRoomId)
                    resolver = createdResolver
                    val createdEngine = RoomSyncEngine(
                        transport = transport,
                        audioPlayer = player,
                        trackResolver = createHostAwareTrackResolver(createdResolver),
                        clock = clock,
                        parentScope = controllerScope,
                        offlineModeProvider = offlineModeProvider,
                        networkAvailableProvider = networkAvailableProvider,
                        ensureHostTrackTransferPath = { trackId -> ensureHostTrackTransferPath(trackId) },
                        localCapabilities = localCapabilities,
                    )
                    engine = createdEngine
                    createdEngine.setBluetoothLatencyOffsetMs(_state.value.bluetoothLatencyOffsetMs)

                    activeRoomId = createdRoomId
                    activeTrackResolver = createdResolver
                    activeEngine = createdEngine
                    activeGuestEndpoint = session.endpoint

                    observeEngineState(createdEngine)
                    PlatformSyncSessionKeeper.acquireHostSession(createdRoomId)

                    try {
                        createdEngine.start(SyncRole.HOST)
                        if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock
                        createdEngine.hostUpdateGuestPermissions(hostGuestPermissions)
                        if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock
                        createdEngine.hostUpdateDjSettings(hostDjSettings)
                        if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock

                        val endpointLabel = session.endpoint?.let { "${it.hostIp}:${it.port}" }
                        val mdnsWarning = if (
                            session.invite.transportMode == InviteTransportMode.LAN_BONJOUR &&
                            !session.mdnsRegistered &&
                            !session.mdnsError.isNullOrBlank()
                        ) {
                            " (автопоиск недоступен: ${session.mdnsError})"
                        } else {
                            ""
                        }
                        val statusMsg = when {
                            session.invite.transportMode == InviteTransportMode.BLE_ONLY ->
                                "Комната открыта по Bluetooth LE"
                            session.usedFallbackToLan ->
                                "Точка доступа недоступна, используется локальная сеть Wi-Fi$mdnsWarning"
                            session.hotspotInfo != null ->
                                "Точка доступа создана: ${session.hotspotInfo.ssid}"
                            else ->
                                "Комната открыта в локальной сети Wi-Fi$mdnsWarning"
                        }
                        _state.update {
                            it.copy(
                                isActive = true,
                                role = SyncRole.HOST,
                                roomId = createdRoomId,
                                transportKind = transport.kind,
                                inviteUri = session.inviteUri,
                                wifiQrPayload = session.wifiQrPayload,
                                roomPin = session.endpoint?.joinPin?.takeIf { it.isNotBlank() },
                                isVerifyingPin = false,
                                hostEndpointLabel = endpointLabel,
                                statusMessage = statusMsg,
                                errorMessage = null,
                                errorRequiresSettings = false,
                            )
                        }
                        syncHostBlePreviewIfNeeded(_state.value)
                        handled = true
                    } catch (err: Throwable) {
                        if (err is CancellationException || sessionGeneration.load() != myGen || released || !featureEnabled) {
                            throw err
                        }
                        handled = true
                        withContext(ioDispatcher + NonCancellable) {
                            cancelSessionJobsAndBookkeeping()
                            clearActiveSessionRefsIfMatching(createdEngine, createdHostServer, createdResolver, createdRoomId)
                            teardownDetachedResourcesLocked(
                                DetachedSyncSession(
                                    generation = myGen,
                                    engine = createdEngine,
                                    hostServer = createdHostServer,
                                    trackResolver = createdResolver,
                                    roomId = createdRoomId,
                                ),
                                stopDiscovery = true,
                            )
                        }
                        resetUiStateToIdle(clearStatus = true)
                        _state.update {
                            it.copy(
                                isActive = false,
                                role = null,
                                roomId = null,
                                phase = SyncSessionPhase.ERROR,
                                errorMessage = err.message ?: "Не удалось запустить транспорт комнаты",
                                errorRequiresSettings = (err as? SyncPermissionRequiredException)?.requiresSettings == true,
                            )
                        }
                        maybeStartProximityScanner()
                    }
                } finally {
                    if (!handled && (sessionGeneration.load() != myGen || released || !featureEnabled)) {
                        withContext(ioDispatcher + NonCancellable) {
                            if (activeEngine === engine || activeHostServer === hostServer || activeTrackResolver === resolver) {
                                cancelSessionJobsAndBookkeeping()
                                clearActiveSessionRefsIfMatching(engine, hostServer, resolver, roomId)
                            }
                            teardownDetachedResourcesLocked(
                                DetachedSyncSession(
                                    generation = myGen,
                                    engine = engine,
                                    hostServer = hostServer,
                                    trackResolver = resolver,
                                    roomId = roomId,
                                ),
                                stopDiscovery = true,
                            )
                        }
                    }
                }
            }
        }
    }

    fun startNearbyDiscovery() {
        if (!featureEnabled || released) return
        if (discoveryJob?.isActive == true) return
        if (!mdnsDiscovery.isSupported) {
            _state.update { it.copy(isDiscoveringHosts = false) }
            return
        }

        _state.update { it.copy(isDiscoveringHosts = true, errorMessage = null, errorRequiresSettings = false) }
        discoveryJob = controllerScope.launch {
            discoveryCoordinator.observeNearbyHosts()
                .catch { err ->
                    if (err is CancellationException) throw err
                    _state.update {
                        it.copy(
                            isDiscoveringHosts = false,
                            errorMessage = err.message ?: "Ошибка поиска устройств рядом",
                            errorRequiresSettings = false,
                        )
                    }
                }
                .collect { services ->
                    _state.update { it.copy(nearbyHosts = services) }
                }
        }
    }

    fun stopNearbyDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _state.update { it.copy(isDiscoveringHosts = false) }
    }

    fun joinNearbyHost(service: MdnsServiceInfo, pin: String? = null) {
        if (!featureEnabled || released) return
        val hostCaps = service.hostCapabilities()
        if (!checkPreJoinCompatibility(hostCaps)) return
        val rawPin = pin?.trim().orEmpty()
        val legacyToken = service.txtValue("token").orEmpty()

        if (rawPin.isNotEmpty()) {
            cancelPendingPinAuth()
            val normalizedPin = SessionTokenValidator.normalizePin(rawPin)
            if (normalizedPin.length != SessionTokenValidator.DEFAULT_PIN_LENGTH) {
                _state.update {
                    it.copy(
                        errorMessage = "Введите ${SessionTokenValidator.DEFAULT_PIN_LENGTH}-значный пин-код комнаты",
                        errorRequiresSettings = false,
                    )
                }
                return
            }
            if (!isLocalLanHost(service.host) || service.port !in 1..65535) {
                _state.update {
                    it.copy(
                        errorMessage = "Адрес хоста должен находиться в локальной сети",
                        errorRequiresSettings = false,
                    )
                }
                return
            }
            val myPinGen = pinAuthGeneration.incrementAndFetch()
            val startSessionGen = sessionGeneration.load()
            _state.update {
                it.copy(
                    isVerifyingPin = true,
                    errorMessage = null,
                    errorRequiresSettings = false,
                )
            }
            pinAuthJob = controllerScope.launch {
                try {
                    val result = discoveryCoordinator.exchangePinForToken(
                        hostIp = service.host,
                        port = service.port,
                        pin = normalizedPin,
                    )
                    if (released || !featureEnabled || pinAuthGeneration.load() != myPinGen || sessionGeneration.load() != startSessionGen) {
                        return@launch
                    }
                    when (result) {
                        is PinExchangeResult.Success -> {
                            _state.update { it.copy(isVerifyingPin = false) }
                            val invite = SyncInvitePayload(
                                protocolVersion = hostCaps.roomVersion,
                                roomId = service.txtValue("roomId")?.takeIf { it.isNotBlank() } ?: service.serviceName,
                                hostPlatform = service.txtValue("platform")?.takeIf { it.isNotBlank() } ?: "unknown",
                                transportMode = InviteTransportMode.LAN_BONJOUR,
                                hostIp = service.host,
                                port = service.port,
                                sessionToken = result.sessionToken,
                                minCompatibleVersion = hostCaps.minCompatibleVersion,
                                compatibilityTag = hostCaps.compatibilityTag,
                            )
                            connectWithInvite(invite)
                        }

                        is PinExchangeResult.Failed -> {
                            _state.update {
                                it.copy(
                                    isVerifyingPin = false,
                                    errorMessage = result.message,
                                    errorRequiresSettings = result.requiresSettings,
                                )
                            }
                        }
                    }
                } finally {
                    if (pinAuthGeneration.load() == myPinGen) {
                        pinAuthJob = null
                        _state.update { if (it.isVerifyingPin) it.copy(isVerifyingPin = false) else it }
                    }
                }
            }
            return
        }

        if (legacyToken.isNotBlank()) {
            cancelPendingPinAuth()
            val invite = SyncInvitePayload(
                protocolVersion = hostCaps.roomVersion,
                roomId = service.txtValue("roomId")?.takeIf { it.isNotBlank() } ?: service.serviceName,
                hostPlatform = service.txtValue("platform")?.takeIf { it.isNotBlank() } ?: "unknown",
                transportMode = InviteTransportMode.LAN_BONJOUR,
                hostIp = service.host,
                port = service.port,
                sessionToken = legacyToken,
                minCompatibleVersion = hostCaps.minCompatibleVersion,
                compatibilityTag = hostCaps.compatibilityTag,
            )
            connectWithInvite(invite)
            return
        }

        _state.update {
            it.copy(
                errorMessage = "Введите пин-код комнаты с экрана хоста",
                errorRequiresSettings = false,
            )
        }
    }

    fun joinByRemoteCode(code: String) {
        if (!featureEnabled || released) return
        cancelPendingPinAuth()
        if (offlineModeProvider() || !networkAvailableProvider()) {
            _state.update {
                it.copy(
                    errorMessage = "Для подключения по коду нужен доступ в интернет (отключите офлайн-режим)",
                    errorRequiresSettings = false,
                )
            }
            return
        }
        val normalized = normalizeJoinCode(code)
        if (normalized.length != 8) {
            _state.update {
                it.copy(
                    errorMessage = "Введите 8-символьный код комнаты (например, ABCD-EFGH)",
                    errorRequiresSettings = false,
                )
            }
            return
        }
        val myCodeGen = remoteCodeGeneration.incrementAndFetch()
        val startSessionGen = sessionGeneration.load()
        _state.update {
            it.copy(
                isJoiningByCode = true,
                errorMessage = null,
                errorRequiresSettings = false,
            )
        }
        remoteCodeJob = controllerScope.launch {
            try {
                val baseUrl = resolveEffectiveRelayBaseUrl(relayBaseUrlProvider())
                val resolved = relayClient.resolveJoinCode(baseUrl = baseUrl, code = normalized)
                if (released || !featureEnabled || remoteCodeGeneration.load() != myCodeGen || sessionGeneration.load() != startSessionGen) {
                    return@launch
                }
                resolved.fold(
                    onSuccess = { room ->
                        _state.update { it.copy(isJoiningByCode = false) }
                        val invite = SyncInvitePayload(
                            roomId = room.roomId,
                            hostPlatform = "remote",
                            transportMode = InviteTransportMode.REMOTE_RELAY,
                            sessionToken = room.guestToken,
                            relayUrl = baseUrl,
                            joinCode = formatJoinCode(normalized),
                            wsPath = room.wsPath,
                        )
                        connectWithInvite(invite, skipPreJoinCompatibilityCheck = true)
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        _state.update {
                            it.copy(
                                isJoiningByCode = false,
                                errorMessage = err.message ?: "Не удалось найти комнату по коду",
                                errorRequiresSettings = false,
                            )
                        }
                    },
                )
            } finally {
                if (remoteCodeGeneration.load() == myCodeGen) {
                    remoteCodeJob = null
                    _state.update { if (it.isJoiningByCode) it.copy(isJoiningByCode = false) else it }
                }
            }
        }
    }

    fun joinByInviteUri(uri: String) {
        if (!featureEnabled || released) return
        cancelPendingPinAuth()
        val trimmed = uri.trim()
        val invite = runCatching { SyncInvitePayload.fromUri(trimmed) }.getOrElse { err ->
            _state.update {
                it.copy(
                    errorMessage = err.message ?: "Некорректная ссылка приглашения",
                    errorRequiresSettings = false,
                )
            }
            maybeStartProximityScanner()
            return
        }
        connectWithInvite(invite)
    }

    fun joinByManualEndpoint(hostIp: String, port: Int, token: String) {
        if (!featureEnabled || released) return
        cancelPendingPinAuth()
        val cleanIp = hostIp.trim()
        val cleanToken = token.trim()
        if (cleanIp.isBlank() || port !in 1..65535 || cleanToken.isBlank()) {
            _state.update {
                it.copy(
                    errorMessage = "Укажите корректный IP, порт (1..65535) и токен",
                    errorRequiresSettings = false,
                )
            }
            return
        }
        if (!isLocalLanHost(cleanIp)) {
            _state.update {
                it.copy(
                    errorMessage = "Адрес хоста должен находиться в локальной сети",
                    errorRequiresSettings = false,
                )
            }
            return
        }
        val invite = SyncInvitePayload(
            roomId = "manual-$cleanIp",
            hostPlatform = "unknown",
            transportMode = InviteTransportMode.LAN_BONJOUR,
            hostIp = cleanIp,
            port = port,
            sessionToken = cleanToken,
        )
        connectWithInvite(invite, skipPreJoinCompatibilityCheck = true)
    }

    fun continueAfterManualWifi() {
        if (!featureEnabled || released) return
        val pending = _state.value.pendingManualWifi ?: return
        val invite = pending.invite
        if (!checkPreJoinCompatibility(invite.toHostCapabilities())) return
        val hostIp = invite.hostIp?.takeIf { it.isNotBlank() }
        val port = invite.port?.takeIf { it in 1..65535 }
        if (hostIp == null || port == null) {
            _state.update {
                it.copy(
                    errorMessage = "В приглашении отсутствуют адрес или порт хоста",
                    errorRequiresSettings = false,
                )
            }
            return
        }
        if (!isLocalLanHost(hostIp)) {
            _state.update {
                it.copy(
                    errorMessage = "Адрес хоста должен находиться в локальной сети",
                    errorRequiresSettings = false,
                )
            }
            return
        }
        val endpoint = HostServerEndpoint(
            hostIp = hostIp,
            port = port,
            sessionToken = invite.sessionToken,
        )
        val transport = LocalWebSocketRoomTransport(
            hostIp = hostIp,
            port = port,
            sessionToken = invite.sessionToken,
            wsPath = endpoint.wsPath,
            clock = clock,
            parentScope = controllerScope,
        )
        launchGuestJoin(roomIdHint = invite.roomId) {
            if (!ensureLocalNetworkPermission()) {
                GuestJoinOutcome.Failed(
                    message = "Нет разрешения на доступ к локальной сети. Разрешите его в настройках приложения.",
                    requiresSettings = true,
                )
            } else {
                GuestJoinOutcome.Connected(transport = transport, endpoint = endpoint)
            }
        }
    }

    fun leaveRoom() {
        if (released) return
        val detached = detachActiveSessionAndResetUi(clearStatus = true)
        controllerScope.launch {
            withContext(ioDispatcher + NonCancellable) {
                lifecycleMutex.withLock {
                    teardownDetachedResourcesLocked(detached, stopDiscovery = true)
                }
            }
            if (sessionGeneration.load() == detached.generation && !released && !_state.value.isActive) {
                maybeStartProximityScanner()
            }
        }
    }

    fun setBluetoothLatencyOffsetMs(offsetMs: Long) {
        val clamped = offsetMs.coerceIn(-300L, 300L)
        _state.update { it.copy(bluetoothLatencyOffsetMs = clamped) }
        activeEngine?.setBluetoothLatencyOffsetMs(clamped)
    }

    fun setHostGuestPermissions(permissions: GuestPlaybackPermissions) {
        if (released) return
        hostGuestPermissions = permissions
        _state.update { cur ->
            if (cur.role != SyncRole.GUEST) {
                cur.copy(effectiveGuestPermissions = permissions)
            } else {
                cur
            }
        }
        val engine = activeEngine
        if (isActiveHost && engine != null) {
            controllerScope.launch {
                runCatching { engine.hostUpdateGuestPermissions(permissions) }
            }
        }
        sweepPendingHostRequestsForPermissions(permissions)
    }

    fun setHostDjSettings(settings: SyncRoomDjSettings) {
        if (released) return
        hostDjSettings = settings
        val engine = activeEngine
        if (isActiveHost && engine != null) {
            controllerScope.launch {
                runCatching { engine.hostUpdateDjSettings(settings) }
            }
        }
    }

    fun notifyLocalConnectivityChanged(offlineMode: Boolean, networkAvailable: Boolean) {
        if (released) return
        val engine = activeEngine ?: return
        controllerScope.launch {
            runCatching { engine.reportLocalConnectivity(offlineMode, networkAvailable) }
        }
    }

    fun approveGuestAction(requestId: String) {
        if (released) return
        val removed = popPendingHostRequest(requestId) ?: return
        cancelAndRemoveExpiryJob(requestId)
        val engine = activeEngine ?: return
        val approved = HostApprovedGuestAction(
            requestId = removed.requestId,
            senderPeerId = removed.senderPeerId,
            requesterName = removed.requesterName,
            action = removed.action,
            targetPositionMs = removed.targetPositionMs,
            targetQueueIndex = removed.targetQueueIndex,
            targetTrack = removed.targetTrack,
        )
        controllerScope.launch {
            executeAndRespondApprovedAction(engine, approved)
        }
    }

    fun denyGuestAction(requestId: String) {
        if (released) return
        val removed = popPendingHostRequest(requestId) ?: return
        cancelAndRemoveExpiryJob(requestId)
        val engine = activeEngine ?: return
        controllerScope.launch {
            runCatching {
                engine.hostRespondToGuestAction(
                    targetPeerId = removed.senderPeerId,
                    requestId = removed.requestId,
                    action = removed.action,
                    decision = GuestActionDecision.DENIED_BY_HOST,
                )
            }
        }
    }

    fun requestGuestAction(
        action: GuestActionKind,
        targetPositionMs: Long? = null,
        targetQueueIndex: Int? = null,
        targetTrack: GuestRequestedTrack? = null,
    ): GuestRequestSubmitResult {
        if (released || !featureEnabled || !isActiveGuest) return GuestRequestSubmitResult.NOT_GUEST
        val engine = activeEngine ?: return GuestRequestSubmitResult.NOT_GUEST
        if (!engine.compatibility.value.supports(OfflineRoomFeature.GUEST_ACTIONS)) {
            return GuestRequestSubmitResult.UNSUPPORTED_BY_ROOM_VERSION
        }
        val mode = _state.value.effectiveGuestPermissions.modeFor(action)
        if (mode == GuestPermissionMode.DENY) return GuestRequestSubmitResult.BLOCKED_BY_POLICY

        val nowMs = clock.nowMs()
        var throttled = false
        lastGuestRequestAtByAction.update { current ->
            val lastAt = current[action]
            if (lastAt != null && (nowMs - lastAt) < guestRequestThrottleMs) {
                throttled = true
                current
            } else {
                throttled = false
                current + (action to nowMs)
            }
        }
        if (throttled) {
            return GuestRequestSubmitResult.THROTTLED
        }

        val requestId = "greq-${guestRequestSeq.incrementAndFetch()}-${clock.nowNanos()}"
        if (targetTrack != null) {
            pendingGuestTrackTitles.update { it + (requestId to targetTrack.title) }
        }
        val requesterName = guestDisplayNameProvider().ifBlank { "Гость" }

        controllerScope.launch {
            val sent = engine.guestRequestAction(
                requestId = requestId,
                requesterName = requesterName,
                action = action,
                targetPositionMs = targetPositionMs,
                targetQueueIndex = targetQueueIndex,
                targetTrack = targetTrack,
            )
            if (!sent) {
                val title = pendingGuestTrackTitles.getAndUpdate { it - requestId }[requestId]
                _guestActionFeedback.emit(
                    GuestActionFeedback(
                        requestId = requestId,
                        action = action,
                        decision = GuestActionDecision.FAILED,
                        reason = "Не удалось отправить запрос хосту",
                        targetTrackTitle = title,
                    ),
                )
            }
        }

        return if (mode == GuestPermissionMode.ALLOW) {
            GuestRequestSubmitResult.SENT_ALLOWED
        } else {
            GuestRequestSubmitResult.SENT_FOR_APPROVAL
        }
    }

    fun clearError() {
        _state.update { cur ->
            val nextPhase = if (!cur.isActive && cur.phase == SyncSessionPhase.ERROR) {
                SyncSessionPhase.IDLE
            } else {
                cur.phase
            }
            if (!cur.isActive && !cur.compatibility.isCompatible) {
                cur.copy(
                    errorMessage = null,
                    errorRequiresSettings = false,
                    compatibility = OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()),
                    phase = nextPhase,
                )
            } else {
                cur.copy(
                    errorMessage = null,
                    errorRequiresSettings = false,
                    phase = nextPhase,
                )
            }
        }
    }

    fun onHostTrackPrepared(
        track: Track,
        localFilePath: String?,
        extension: String,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = isPlayingProvider(),
        onHostPlayerLoaded: (() -> Unit)? = null,
        streamUrl: String? = null,
        userAgent: String = "",
        expectFlac: Boolean = false,
        alreadyLoadedInHostPlayer: Boolean = false,
        transitionDurationMs: Long = 0L,
        transitionDjMode: Boolean = false,
    ) {
        if (!isActiveHost || released) return
        val engine = activeEngine ?: return
        val resolvedPath = localFilePath?.takeIf { it.isNotBlank() }
            ?: offlineMusicStore.localFilePath(track.id, accountUidProvider())
        val cleanStreamUrl = streamUrl?.takeIf { it.isNotBlank() }
        val canUseOnlineStream = cleanStreamUrl != null && !offlineModeProvider() && networkAvailableProvider()

        if (resolvedPath == null && !canUseOnlineStream) {
            activeHostLoadedTrackId = null
            _state.update {
                it.copy(
                    statusMessage = "Трек «${track.title}» не скачан офлайн — воспроизводится локально на хосте",
                )
            }
            return
        }

        val cleanExt = extension.trim().removePrefix(".").ifBlank { if (expectFlac) "flac" else "mp3" }
        val contentType = audioContentTypeForExtension(cleanExt)

        hostPlaybackJob?.cancel()
        hostPlaybackJob = controllerScope.launch {
            hostTransitioning = true
            try {
                var fileSizeBytes = 0L
                var transferPath: String? = null
                hostLocalTrackExtensions.update { it + (track.id to cleanExt) }
                if (resolvedPath != null) {
                    hostLocalFiles.update { it + (track.id to resolvedPath) }
                    if (!(engine.allDevicesOnline.value && engine.compatibility.value.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC))) {
                        fileSizeBytes = runCatching {
                            val source = openLocalAudioFileSource(filePath = resolvedPath, contentType = contentType)
                            try {
                                source.fileSizeBytes
                            } finally {
                                source.close()
                            }
                        }.getOrDefault(0L)
                        transferPath = activeHostServer?.registerTrackForTransfer(
                            trackId = track.id,
                            filePath = resolvedPath,
                            contentType = contentType,
                        )
                    }
                }
                if (cleanStreamUrl != null) {
                    hostOnlineStreams.update {
                        it + (
                            track.id to ResolvedSyncTrack(
                                localUrlOrPath = cleanStreamUrl,
                                source = TrackReadySource.ONLINE_STREAM,
                                expectFlac = expectFlac || cleanExt.equals("flac", ignoreCase = true),
                                userAgent = userAgent,
                            )
                            )
                    }
                }

                val localCover = localCoverPath(track.id)
                if (localCover != null) {
                    activeHostServer?.registerCoverForTransfer(track.id, localCover)
                }
                val coverPath = if (localCover != null && activeHostServer != null) {
                    "/covers/${track.id.encodeURLPathPart()}"
                } else {
                    track.coverUrl(200)
                }

                val metadata = SyncTrackMetadata(
                    trackId = track.id,
                    title = track.title,
                    artists = track.artists,
                    durationMs = track.durationMs,
                    fileSizeBytes = fileSizeBytes,
                    audioExtension = cleanExt,
                    transferPath = transferPath,
                    coverUrlOrLocalPath = coverPath,
                    coverColorRgb = track.toSyncCoverColorRgb(),
                )
                val clampedStartMs = startPositionMs.coerceAtLeast(0L)
                when {
                    transitionDurationMs > 0L -> {
                        engine.hostNotifyLocalTransition(
                            track = metadata,
                            startPositionMs = clampedStartMs,
                            transitionDurationMs = transitionDurationMs,
                            djMode = transitionDjMode,
                            isPlaying = autoPlay,
                        )
                        activeHostLoadedTrackId = track.id
                        onHostPlayerLoaded?.invoke()
                    }
                    alreadyLoadedInHostPlayer -> {
                        engine.hostAttachCurrentTrack(
                            track = metadata,
                            positionMs = clampedStartMs,
                            isPlaying = autoPlay,
                        )
                        activeHostLoadedTrackId = track.id
                        onHostPlayerLoaded?.invoke()
                    }
                    else -> {
                        engine.hostLoadTrack(track = metadata, startPositionMs = clampedStartMs)
                        activeHostLoadedTrackId = track.id
                        onHostPlayerLoaded?.invoke()
                        if (autoPlay) {
                            engine.hostPlay()
                        }
                    }
                }
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                _state.update {
                    it.copy(
                        errorMessage = err.message ?: "Не удалось подготовить трек для комнаты",
                        errorRequiresSettings = false,
                    )
                }
            } finally {
                hostTransitioning = false
            }
        }
    }

    fun onHostPlay() {
        if (!isActiveHost || released) return
        val engine = activeEngine ?: return
        if (activeHostLoadedTrackId == null) return
        hostPlaybackJob?.cancel()
        hostPlaybackJob = controllerScope.launch {
            hostTransitioning = true
            try {
                engine.hostPlay()
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                _state.update {
                    it.copy(
                        errorMessage = err.message ?: "Ошибка синхронного запуска",
                        errorRequiresSettings = false,
                    )
                }
            } finally {
                hostTransitioning = false
            }
        }
    }

    fun onHostPause() {
        if (!isActiveHost || released) return
        val engine = activeEngine ?: return
        if (activeHostLoadedTrackId == null) return
        hostPlaybackJob?.cancel()
        hostPlaybackJob = controllerScope.launch {
            try {
                engine.hostPause()
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                _state.update {
                    it.copy(
                        errorMessage = err.message ?: "Ошибка синхронной паузы",
                        errorRequiresSettings = false,
                    )
                }
            }
        }
    }

    fun onHostSeek(positionMs: Long) {
        if (!isActiveHost || released) return
        val engine = activeEngine ?: return
        if (activeHostLoadedTrackId == null) return
        hostPlaybackJob?.cancel()
        hostPlaybackJob = controllerScope.launch {
            hostTransitioning = true
            try {
                engine.hostSeek(targetPositionMs = positionMs.coerceAtLeast(0L))
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                _state.update {
                    it.copy(
                        errorMessage = err.message ?: "Ошибка перемотки",
                        errorRequiresSettings = false,
                    )
                }
            } finally {
                hostTransitioning = false
            }
        }
    }

    fun onHostQueueChanged(
        currentTrack: Track?,
        upcomingTracks: List<Track>,
        transitionMode: SyncTransitionMode,
        crossfadeDurationMs: Long,
        transitionStartSec: Float? = null,
        isWaveQueue: Boolean = false,
    ) {
        if (!isActiveHost || released) return
        val engine = activeEngine ?: return
        hostQueueJob?.cancel()
        hostQueueJob = controllerScope.launch {
            val mappedCurrent = currentTrack?.let { mapHostTrackToSyncMetadata(it) }
            val mappedUpcoming = upcomingTracks.map { mapHostTrackToSyncMetadata(it) }
            val queue = RoomQueueState(
                currentTrack = mappedCurrent,
                upcomingTracks = mappedUpcoming,
                transitionMode = transitionMode,
                crossfadeDurationMs = crossfadeDurationMs.coerceAtLeast(0L),
                transitionStartSec = transitionStartSec?.takeIf { it.isFinite() && it > 0f },
                isWaveQueue = isWaveQueue,
            )
            runCatching { engine.hostUpdateQueueState(queue) }
        }
    }

    fun release() {
        if (released) return
        released = true
        cancelPendingPinAuth()
        proximityScanner.stop()
        stopNearbyDiscovery()
        val detached = detachActiveSessionAndResetUi(clearStatus = true)
        val clientToClose = transferHttpClientLock.withLock {
            ownedTransferHttpClient.also { ownedTransferHttpClient = null }
        }
        controllerScope.cancel()
        val cleanupJob = SupervisorJob()
        CoroutineScope(cleanupJob + ioDispatcher).launch {
            try {
                withContext(NonCancellable) {
                    lifecycleMutex.withLock {
                        teardownDetachedResourcesLocked(detached, stopDiscovery = true)
                    }
                    clientToClose?.let { runCatching { it.close() } }
                    runCatching { relayClient.close() }
                }
            } finally {
                cleanupJob.cancel()
            }
        }
    }

    private fun connectWithInvite(
        invite: SyncInvitePayload,
        skipPreJoinCompatibilityCheck: Boolean = false,
    ) {
        if (!skipPreJoinCompatibilityCheck && !checkPreJoinCompatibility(invite.toHostCapabilities())) {
            maybeStartProximityScanner()
            return
        }
        if (invite.transportMode == InviteTransportMode.REMOTE_RELAY) {
            if (offlineModeProvider() || !networkAvailableProvider()) {
                _state.update {
                    it.copy(
                        errorMessage = "Для подключения к удалённой комнате нужен доступ в интернет (отключите офлайн-режим)",
                        errorRequiresSettings = false,
                    )
                }
                maybeStartProximityScanner()
                return
            }
            val rawRelayUrl = invite.relayUrl?.takeIf { it.isNotBlank() } ?: relayBaseUrlProvider()
            val normalizedRelayUrl = runCatching { normalizeRelayBaseUrl(rawRelayUrl) }.getOrElse { err ->
                _state.update {
                    it.copy(
                        errorMessage = err.message ?: "Некорректный адрес сервера синхронизации",
                        errorRequiresSettings = false,
                    )
                }
                maybeStartProximityScanner()
                return
            }
            val rawWsPath = invite.wsPath?.takeIf { it.isNotBlank() } ?: "/v1/rooms/${invite.roomId}/ws"
            val wsPath = validateRelayWsPath(rawWsPath)
            if (wsPath == null) {
                _state.update {
                    it.copy(
                        errorMessage = "Некорректный путь WebSocket в приглашении",
                        errorRequiresSettings = false,
                    )
                }
                maybeStartProximityScanner()
                return
            }
            val endpointLabel = extractRelayHostLabel(normalizedRelayUrl)
            launchGuestJoin(
                roomIdHint = invite.roomId,
                endpointLabelOverride = endpointLabel,
            ) {
                val transport = createRelayGuestTransport(
                    baseUrl = normalizedRelayUrl,
                    wsPath = wsPath,
                    guestToken = invite.sessionToken,
                )
                GuestJoinOutcome.Connected(transport = transport, endpoint = null)
            }
            return
        }
        launchGuestJoin(roomIdHint = invite.roomId) {
            discoveryCoordinator.joinFromInvite(invite = invite, clock = clock)
        }
    }

    private fun createRelayHostTransport(
        baseUrl: String,
        wsPath: String,
        hostToken: String,
        onExplicitClose: suspend () -> Unit,
    ): RoomTransport = relayHostTransportFactory?.invoke(baseUrl, wsPath, hostToken, onExplicitClose)
        ?: RelayHostRoomTransport(
            baseUrl = baseUrl,
            wsPath = wsPath,
            hostToken = hostToken,
            clock = clock,
            onExplicitClose = onExplicitClose,
            parentScope = controllerScope,
        )

    private fun createRelayGuestTransport(
        baseUrl: String,
        wsPath: String,
        guestToken: String,
    ): RoomTransport = relayGuestTransportFactory?.invoke(baseUrl, wsPath, guestToken)
        ?: RelayGuestRoomTransport(
            baseUrl = baseUrl,
            wsPath = wsPath,
            guestToken = guestToken,
            clock = clock,
            parentScope = controllerScope,
        )

    private fun checkPreJoinCompatibility(remoteCaps: OfflineRoomCapabilities): Boolean {
        val preCheck = OfflineRoomNegotiator.evaluatePair(localCapabilities, remoteCaps)
        if (!preCheck.isCompatible) {
            _state.update {
                it.copy(
                    phase = SyncSessionPhase.ERROR,
                    compatibility = preCheck,
                    errorMessage = formatIncompatibilityFallbackMessage(preCheck),
                    errorRequiresSettings = false,
                    statusMessage = null,
                )
            }
            return false
        }
        return true
    }

    private fun formatIncompatibilityFallbackMessage(compat: RoomNegotiatedCompatibility): String =
        when (compat.incompatibilityReason) {
            RoomIncompatibilityReason.LOCAL_TOO_OLD ->
                "Комната создана в более новой версии приложения и несовместима с этим устройством. Обновите приложение"
            RoomIncompatibilityReason.REMOTE_TOO_OLD ->
                "Устройство хоста использует устаревшую версию приложения и несовместимо с этой комнатой"
            RoomIncompatibilityReason.MISSING_CORE_FEATURE ->
                "Устройства не поддерживают базовый протокол воспроизведения"
            null -> "Несовместимая версия комнаты"
        }

    private fun launchGuestJoin(
        roomIdHint: String? = null,
        endpointLabelOverride: String? = null,
        outcomeProvider: suspend () -> GuestJoinOutcome,
    ) {
        if (!featureEnabled || released) return
        proximityScanner.stop()
        val player = audioPlayer ?: run {
            _state.update { it.copy(errorMessage = "Аудиоплеер недоступен", errorRequiresSettings = false) }
            maybeStartProximityScanner()
            return
        }

        val prior = detachActiveSessionAndResetUi(clearStatus = true)
        val myGen = prior.generation
        roomActionJob = controllerScope.launch {
            lifecycleMutex.withLock {
                var engine: RoomSyncEngine? = null
                var resolver: OfflineSyncTrackResolver? = null
                var transportToStop: RoomTransport? = null
                var roomId: String? = null
                var handled = false
                try {
                    if (prior.hasResources) {
                        withContext(ioDispatcher + NonCancellable) {
                            teardownDetachedResourcesLocked(prior, stopDiscovery = true)
                        }
                    }
                    if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock

                    _state.update {
                        it.copy(
                            isActive = true,
                            role = SyncRole.GUEST,
                            phase = SyncSessionPhase.CONNECTING,
                            pendingManualWifi = null,
                            errorMessage = null,
                            errorRequiresSettings = false,
                            statusMessage = "Подключение к комнате…",
                        )
                    }

                    val outcome = outcomeProvider()
                    if (sessionGeneration.load() != myGen || released || !featureEnabled) {
                        if (outcome is GuestJoinOutcome.Connected) {
                            transportToStop = outcome.transport
                        }
                        return@withLock
                    }

                    when (outcome) {
                        is GuestJoinOutcome.Connected -> {
                            transportToStop = outcome.transport
                            val resolvedRoomId = roomIdHint?.takeIf { it.isNotBlank() } ?: generateRoomId()
                            roomId = resolvedRoomId
                            activeGuestEndpoint = outcome.endpoint
                            val createdResolver = createResolver(resolvedRoomId)
                            resolver = createdResolver
                            val createdEngine = RoomSyncEngine(
                                transport = outcome.transport,
                                audioPlayer = player,
                                trackResolver = createdResolver,
                                clock = clock,
                                parentScope = controllerScope,
                                offlineModeProvider = offlineModeProvider,
                                networkAvailableProvider = networkAvailableProvider,
                                localCapabilities = localCapabilities,
                            )
                            engine = createdEngine
                            createdEngine.setBluetoothLatencyOffsetMs(_state.value.bluetoothLatencyOffsetMs)

                            activeRoomId = resolvedRoomId
                            activeTrackResolver = createdResolver
                            activeEngine = createdEngine

                            player.stop()
                            observeEngineState(createdEngine)
                            PlatformSyncSessionKeeper.acquireGuestSession(resolvedRoomId)
                            PlatformSyncSessionKeeper.setLifecycleListener { event ->
                                if (event == SyncLifecycleEvent.WillEnterForeground) {
                                    controllerScope.launch {
                                        runCatching { activeEngine?.onForegroundResumed() }
                                    }
                                }
                            }

                            try {
                                createdEngine.start(SyncRole.GUEST)
                                if (sessionGeneration.load() != myGen || released || !featureEnabled) return@withLock
                                val postStartCompat = createdEngine.compatibility.value
                                if (!postStartCompat.isCompatible) {
                                    handled = true
                                    handleGuestIncompatibleSession(
                                        compat = postStartCompat,
                                        expectedEngine = createdEngine,
                                        holdsLifecycleLock = true,
                                    )
                                    return@withLock
                                }
                                _state.update {
                                    it.copy(
                                        isActive = true,
                                        role = SyncRole.GUEST,
                                        roomId = resolvedRoomId,
                                        transportKind = outcome.transport.kind,
                                        hostEndpointLabel = endpointLabelOverride ?: outcome.endpoint?.let { ep -> "${ep.hostIp}:${ep.port}" },
                                        pendingManualWifi = null,
                                        statusMessage = "Подключено к комнате",
                                        errorMessage = null,
                                        errorRequiresSettings = false,
                                    )
                                }
                                handled = true
                            } catch (err: Throwable) {
                                if (err is CancellationException || sessionGeneration.load() != myGen || released || !featureEnabled) {
                                    throw err
                                }
                                handled = true
                                createdEngine.cancelActiveOperations()
                                player.stop()
                                withContext(ioDispatcher + NonCancellable) {
                                    cancelSessionJobsAndBookkeeping()
                                    clearActiveSessionRefsIfMatching(createdEngine, null, createdResolver, resolvedRoomId)
                                    teardownDetachedResourcesLocked(
                                        DetachedSyncSession(
                                            generation = myGen,
                                            engine = createdEngine,
                                            hostServer = null,
                                            trackResolver = createdResolver,
                                            roomId = resolvedRoomId,
                                            guestAudioAlreadyStopped = true,
                                        ),
                                        stopDiscovery = true,
                                    )
                                }
                                resetUiStateToIdle(clearStatus = true)
                                _state.update {
                                    it.copy(
                                        isActive = false,
                                        role = null,
                                        roomId = null,
                                        phase = SyncSessionPhase.ERROR,
                                        errorMessage = err.message ?: "Не удалось подключиться к комнате",
                                        errorRequiresSettings = (err as? SyncPermissionRequiredException)?.requiresSettings == true,
                                    )
                                }
                                maybeStartProximityScanner()
                            }
                        }

                        is GuestJoinOutcome.NeedsManualWifi -> {
                            handled = true
                            _state.update {
                                it.copy(
                                    isActive = false,
                                    role = null,
                                    roomId = null,
                                    phase = SyncSessionPhase.IDLE,
                                    statusMessage = "Подключитесь к Wi-Fi сети хоста и нажмите «Войти в комнату»",
                                    errorMessage = null,
                                    errorRequiresSettings = false,
                                    pendingManualWifi = PendingManualWifiUi(
                                        wifiQrPayload = outcome.wifiQrPayload,
                                        ssid = outcome.ssid,
                                        passphrase = outcome.passphrase,
                                        reason = outcome.reason,
                                        invite = outcome.invite,
                                    ),
                                )
                            }
                        }

                        is GuestJoinOutcome.Failed -> {
                            handled = true
                            _state.update {
                                it.copy(
                                    isActive = false,
                                    role = null,
                                    roomId = null,
                                    phase = SyncSessionPhase.ERROR,
                                    statusMessage = null,
                                    errorMessage = outcome.message,
                                    errorRequiresSettings = outcome.requiresSettings,
                                )
                            }
                            maybeStartProximityScanner()
                        }
                    }
                } finally {
                    if (!handled && (sessionGeneration.load() != myGen || released || !featureEnabled)) {
                        withContext(ioDispatcher + NonCancellable) {
                            val wasStillActiveEngine = activeEngine === engine
                            if (wasStillActiveEngine || activeTrackResolver === resolver) {
                                cancelSessionJobsAndBookkeeping()
                                clearActiveSessionRefsIfMatching(engine, null, resolver, roomId)
                            }
                            if (engine != null) {
                                engine.cancelActiveOperations()
                                if (wasStillActiveEngine) {
                                    player.stop()
                                }
                                teardownDetachedResourcesLocked(
                                    DetachedSyncSession(
                                        generation = myGen,
                                        engine = engine,
                                        hostServer = null,
                                        trackResolver = resolver,
                                        roomId = roomId,
                                        guestAudioAlreadyStopped = true,
                                    ),
                                    stopDiscovery = true,
                                )
                            } else {
                                transportToStop?.let { runCatching { it.stop() } }
                                resolver?.let { runCatching { it.releaseAll() } }
                                roomId?.let { runCatching { SyncTempCache.clearSession(it) } }
                                runCatching { discoveryCoordinator.stopAll() }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun observeEngineState(engine: RoomSyncEngine) {
        stateCollectorJob?.cancel()
        stateCollectorJob = controllerScope.launch {
            engine.state.collect { rs ->
                applyEngineState(rs)
                val ts = rs.transportState
                if (rs.role == SyncRole.GUEST &&
                    rs.compatibility.isCompatible &&
                    ts is TransportConnectionState.Failed &&
                    ts.hostClosedRoom &&
                    activeEngine === engine
                ) {
                    controllerScope.launch {
                        handleGuestHostClosedSession(
                            message = ts.message,
                            expectedEngine = engine,
                        )
                    }
                }
            }
        }
        queueStateCollectorJob?.cancel()
        queueStateCollectorJob = controllerScope.launch {
            engine.queueState.collect { qs ->
                applyQueueState(qs)
            }
        }
        incomingGuestRequestsJob?.cancel()
        incomingGuestRequestsJob = controllerScope.launch {
            engine.incomingGuestRequests.collect { incoming ->
                if (isActiveHost) {
                    handleIncomingGuestRequest(engine, incoming)
                }
            }
        }
        guestPermissionsJob?.cancel()
        guestPermissionsJob = controllerScope.launch {
            engine.guestPermissions.collect { perms ->
                if (_state.value.role == SyncRole.GUEST) {
                    _state.update { it.copy(effectiveGuestPermissions = perms) }
                }
            }
        }
        roomDjSettingsJob?.cancel()
        roomDjSettingsJob = controllerScope.launch {
            engine.roomDjSettings.collect { djSettings ->
                _state.update { cur ->
                    if (!cur.isActive) cur else cur.copy(activeRoomDjSettings = djSettings)
                }
            }
        }
        allDevicesOnlineJob?.cancel()
        allDevicesOnlineJob = controllerScope.launch {
            engine.allDevicesOnline.collect { allOnline ->
                _state.update { cur ->
                    if (!cur.isActive) cur else cur.copy(allDevicesOnline = allOnline)
                }
            }
        }
        compatibilityJob?.cancel()
        compatibilityJob = controllerScope.launch {
            engine.compatibility.collect { compat ->
                _state.update { cur ->
                    if (!cur.isActive && compat.isCompatible) cur else cur.copy(compatibility = compat)
                }
                if (!compat.isCompatible &&
                    activeEngine === engine &&
                    (_state.value.role == SyncRole.GUEST || engine.state.value.role == SyncRole.GUEST)
                ) {
                    controllerScope.launch {
                        handleGuestIncompatibleSession(
                            compat = compat,
                            expectedEngine = engine,
                        )
                    }
                }
            }
        }
        guestActionResponsesJob?.cancel()
        guestActionResponsesJob = controllerScope.launch {
            engine.guestActionResponses.collect { resp ->
                val title = pendingGuestTrackTitles.getAndUpdate { it - resp.requestId }[resp.requestId]
                _guestActionFeedback.emit(
                    GuestActionFeedback(
                        requestId = resp.requestId,
                        action = resp.action,
                        decision = resp.decision,
                        reason = resp.reason,
                        targetTrackTitle = title,
                    ),
                )
            }
        }
        audioStateCollectorJob?.cancel()
        audioStateCollectorJob = audioPlayer?.let { player ->
            controllerScope.launch {
                player.state.collect { audio ->
                    val posMs = if (audio.positionSec.isFinite() && audio.positionSec >= 0f) {
                        (audio.positionSec * 1000f).roundToLong()
                    } else {
                        0L
                    }
                    val durMs = if (audio.durationSec.isFinite() && audio.durationSec > 0f) {
                        (audio.durationSec * 1000f).roundToLong()
                    } else {
                        0L
                    }
                    val playing = audio.status == PlaybackStatus.Playing
                    _state.update { cur ->
                        if (!cur.isActive) return@update cur
                        val effectiveDurMs = if (durMs > 0L) durMs else (cur.currentTrack?.durationMs ?: 0L)
                        if (cur.playbackPositionMs == posMs &&
                            cur.playbackDurationMs == effectiveDurMs &&
                            cur.isPlaying == playing
                        ) {
                            cur
                        } else {
                            cur.copy(
                                playbackPositionMs = posMs,
                                playbackDurationMs = effectiveDurMs,
                                isPlaying = playing,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun applyEngineState(rs: RoomSyncState) {
        if (rs.role == SyncRole.HOST &&
            !rs.isTransitionActive &&
            rs.phase == SyncSessionPhase.PLAYING &&
            rs.currentTrack != null
        ) {
            activeHostLoadedTrackId = rs.currentTrack.trackId
        }
        val peers = (rs.transportState as? TransportConnectionState.Connected)?.peerCount ?: 0
        if (rs.role == SyncRole.HOST && peers == 0 && _pendingHostRequests.value.isNotEmpty()) {
            clearPendingHostRequests()
        }
        val transportError = (rs.transportState as? TransportConnectionState.Failed)?.message
        val resolvedEngineTrack = rs.currentTrack?.let { resolveTrackCoverForUi(it, rs.role) }
        val guestIncompatible = !rs.compatibility.isCompatible && rs.role == SyncRole.GUEST
        _state.update { cur ->
            if (!cur.isActive) return@update cur
            val mergedTrack = mergeCurrentTrack(
                primary = resolvedEngineTrack,
                fallback = cur.currentTrack,
            )
            val trackChanged = mergedTrack?.trackId != cur.currentTrack?.trackId
            val trackTitle = mergedTrack?.let(::formatTrackTitle)
            val nextError = rs.errorMessage
                ?: transportError
                ?: if (guestIncompatible) {
                    cur.errorMessage ?: formatIncompatibilityFallbackMessage(rs.compatibility)
                } else if (rs.phase == SyncSessionPhase.LOADING_TRACK ||
                    rs.phase == SyncSessionPhase.READY ||
                    rs.phase == SyncSessionPhase.PLAYING
                ) {
                    null
                } else {
                    cur.errorMessage
                }
            val nextErrorRequiresSettings = if (nextError == null ||
                rs.errorMessage != null ||
                transportError != null ||
                guestIncompatible
            ) {
                false
            } else {
                cur.errorRequiresSettings
            }
            cur.copy(
                role = rs.role ?: cur.role,
                phase = rs.phase,
                transportKind = rs.transportKind ?: cur.transportKind,
                connectedPeers = peers,
                clockOffsetMs = rs.clockSync.offsetMs,
                clockJitterMs = rs.clockSync.jitterMs,
                rttMs = rs.clockSync.rttMs,
                driftMs = rs.lastDriftMs,
                playbackRate = rs.currentPlaybackRate,
                isTransitionActive = rs.isTransitionActive,
                activeTransitionEvent = rs.activeTransitionEvent,
                hostTransitionStartSec = if (trackChanged) null else cur.hostTransitionStartSec,
                hostTransitionStartAuthoritative = if (trackChanged) {
                    mergedTrack?.trackId != null && mergedTrack.trackId == lastQueueSyncTrackId
                } else {
                    cur.hostTransitionStartAuthoritative
                },
                compatibility = rs.compatibility,
                currentTrack = mergedTrack,
                currentTrackTitle = trackTitle,
                activeTrackSource = rs.activeTrackSource,
                playbackDurationMs = if (cur.playbackDurationMs > 0L) {
                    cur.playbackDurationMs
                } else {
                    mergedTrack?.durationMs ?: 0L
                },
                trackTransferProgress = if (rs.phase == SyncSessionPhase.LOADING_TRACK) {
                    cur.trackTransferProgress
                } else {
                    null
                },
                statusMessage = if (guestIncompatible) null else cur.statusMessage,
                errorMessage = nextError,
                errorRequiresSettings = nextErrorRequiresSettings,
            )
        }
        syncHostBlePreviewIfNeeded(_state.value)
    }

    private fun applyQueueState(rawQueue: RoomQueueState) {
        val role = _state.value.role
        val resolvedQueue = RoomQueueState(
            currentTrack = rawQueue.currentTrack?.let { resolveTrackCoverForUi(it, role) },
            upcomingTracks = rawQueue.upcomingTracks.map { resolveTrackCoverForUi(it, role) },
            transitionMode = rawQueue.transitionMode,
            crossfadeDurationMs = rawQueue.crossfadeDurationMs,
            transitionStartSec = rawQueue.transitionStartSec,
            isWaveQueue = rawQueue.isWaveQueue,
        )
        _queueState.value = resolvedQueue
        lastQueueSyncTrackId = resolvedQueue.currentTrack?.trackId
        _state.update { cur ->
            if (!cur.isActive) return@update cur
            val mergedTrack = mergeCurrentTrack(
                primary = resolvedQueue.currentTrack,
                fallback = cur.currentTrack,
            )
            val trackTitle = mergedTrack?.let(::formatTrackTitle) ?: cur.currentTrackTitle
            cur.copy(
                currentTrack = mergedTrack,
                currentTrackTitle = trackTitle,
                upcomingTracks = resolvedQueue.upcomingTracks,
                transitionMode = resolvedQueue.transitionMode,
                crossfadeDurationMs = resolvedQueue.crossfadeDurationMs,
                hostTransitionStartSec = resolvedQueue.transitionStartSec,
                hostTransitionStartAuthoritative = resolvedQueue.currentTrack != null,
                hostIsWaveQueue = resolvedQueue.isWaveQueue,
                playbackDurationMs = if (cur.playbackDurationMs > 0L) {
                    cur.playbackDurationMs
                } else {
                    mergedTrack?.durationMs ?: 0L
                },
            )
        }
        syncHostBlePreviewIfNeeded(_state.value)
    }

    private fun syncHostBlePreviewIfNeeded(state: SyncRoomUiState) {
        if (!state.isActive || state.role != SyncRole.HOST) {
            lastHostBlePreviewKey = null
            return
        }
        val roomId = state.roomId ?: return
        val inviteUri = state.inviteUri ?: return
        val needsWifi = state.transportKind != TransportKind.LOCAL_BLE
        val title = state.currentTrack?.title?.takeIf { it.isNotBlank() }
        val artist = state.currentTrack?.artists?.takeIf { it.isNotBlank() }
        val hostName = hostDisplayNameProvider().ifBlank { "Хост YaWave" }
        val key = "$roomId|$hostName|$title|$artist|$inviteUri|$needsWifi"
        if (key == lastHostBlePreviewKey) return
        lastHostBlePreviewKey = key
        discoveryCoordinator.updateHostBlePreview(
            roomCode = roomId,
            hostName = hostName,
            currentTrackTitle = title,
            currentTrackArtist = artist,
            inviteUri = inviteUri,
            needsWifi = needsWifi,
            localCapabilities = localCapabilities,
        )
    }

    private fun mergeCurrentTrack(
        primary: SyncTrackMetadata?,
        fallback: SyncTrackMetadata?,
    ): SyncTrackMetadata? {
        if (primary == null) return fallback
        if (fallback == null || fallback.trackId != primary.trackId) return primary
        return primary.copy(
            coverUrlOrLocalPath = primary.coverUrlOrLocalPath ?: fallback.coverUrlOrLocalPath,
            coverColorRgb = primary.coverColorRgb ?: fallback.coverColorRgb,
            transferPath = primary.transferPath ?: fallback.transferPath,
            fileSizeBytes = if (primary.fileSizeBytes > 0L) primary.fileSizeBytes else fallback.fileSizeBytes,
        )
    }

    private fun resolveTrackCoverForUi(
        track: SyncTrackMetadata,
        role: SyncRole?,
    ): SyncTrackMetadata {
        val rawCover = track.coverUrlOrLocalPath ?: return track
        if (!rawCover.startsWith("/covers/")) return track
        val resolvedCover = when (role) {
            SyncRole.GUEST -> {
                val ep = activeGuestEndpoint
                if (ep != null) {
                    val sep = if (rawCover.contains('?')) '&' else '?'
                    "http://${ep.hostIp}:${ep.port}$rawCover${sep}token=${ep.sessionToken}"
                } else {
                    offlineMusicStore.localTrackCoverUri(track.trackId)
                }
            }
            SyncRole.HOST -> {
                offlineMusicStore.localTrackCoverUri(track.trackId) ?: run {
                    val ep = activeHostServer?.endpoint
                    if (ep != null) {
                        val sep = if (rawCover.contains('?')) '&' else '?'
                        "http://127.0.0.1:${ep.port}$rawCover${sep}token=${ep.sessionToken}"
                    } else {
                        null
                    }
                }
            }
            null -> null
        }
        return track.copy(coverUrlOrLocalPath = resolvedCover)
    }

    private suspend fun mapHostTrackToSyncMetadata(track: Track): SyncTrackMetadata {
        val localCover = localCoverPath(track.id)
        if (localCover != null) {
            activeHostServer?.registerCoverForTransfer(track.id, localCover)
        }
        val cover = if (localCover != null && activeHostServer != null) {
            "/covers/${track.id.encodeURLPathPart()}"
        } else {
            track.coverUrl(200)
        }
        return SyncTrackMetadata(
            trackId = track.id,
            title = track.title,
            artists = track.artists,
            durationMs = track.durationMs,
            fileSizeBytes = 0L,
            audioExtension = "mp3",
            coverUrlOrLocalPath = cover,
            coverColorRgb = track.toSyncCoverColorRgb(),
        )
    }

    private fun Track.toSyncCoverColorRgb(): Int? =
        color?.let { ((it.r and 0xFF) shl 16) or ((it.g and 0xFF) shl 8) or (it.b and 0xFF) }

    private fun localCoverPath(trackId: String): String? =
        offlineMusicStore.localTrackCoverPath(trackId)

    private fun formatTrackTitle(track: SyncTrackMetadata): String =
        if (track.artists.isNotBlank()) "${track.artists} — ${track.title}" else track.title

    fun cancelPendingPinAuth() {
        pinAuthGeneration.incrementAndFetch()
        pinAuthJob?.cancel()
        pinAuthJob = null
        remoteCodeGeneration.incrementAndFetch()
        remoteCodeJob?.cancel()
        remoteCodeJob = null
        _state.update {
            if (it.isVerifyingPin || it.isJoiningByCode) {
                it.copy(isVerifyingPin = false, isJoiningByCode = false)
            } else {
                it
            }
        }
    }

    private fun detachActiveSessionAndResetUi(clearStatus: Boolean): DetachedSyncSession {
        val gen = sessionGeneration.incrementAndFetch()
        cancelPendingPinAuth()
        roomActionJob?.cancel()
        roomActionJob = null
        val wasGuest = _state.value.role == SyncRole.GUEST || activeEngine?.state?.value?.role == SyncRole.GUEST
        cancelSessionJobsAndBookkeeping()

        val engine = activeEngine
        activeEngine = null
        engine?.cancelActiveOperations()
        if (wasGuest) {
            audioPlayer?.stop()
        }
        val hostServer = activeHostServer
        activeHostServer = null
        val resolver = activeTrackResolver
        activeTrackResolver = null
        val roomId = activeRoomId
        activeRoomId = null
        activeGuestEndpoint = null

        resetUiStateToIdle(clearStatus = clearStatus)

        return DetachedSyncSession(
            generation = gen,
            engine = engine,
            hostServer = hostServer,
            trackResolver = resolver,
            roomId = roomId,
            guestAudioAlreadyStopped = wasGuest,
        )
    }

    private fun cancelSessionJobsAndBookkeeping() {
        hostPlaybackJob?.cancel()
        hostPlaybackJob = null
        hostQueueJob?.cancel()
        hostQueueJob = null
        hostTransitioning = false
        stateCollectorJob?.cancel()
        stateCollectorJob = null
        queueStateCollectorJob?.cancel()
        queueStateCollectorJob = null
        audioStateCollectorJob?.cancel()
        audioStateCollectorJob = null
        incomingGuestRequestsJob?.cancel()
        incomingGuestRequestsJob = null
        guestPermissionsJob?.cancel()
        guestPermissionsJob = null
        roomDjSettingsJob?.cancel()
        roomDjSettingsJob = null
        allDevicesOnlineJob?.cancel()
        allDevicesOnlineJob = null
        compatibilityJob?.cancel()
        compatibilityJob = null
        guestActionResponsesJob?.cancel()
        guestActionResponsesJob = null
        clearPendingHostRequests()
        pendingGuestTrackTitles.value = emptyMap()
        lastGuestRequestAtByAction.value = emptyMap()
        hostLocalFiles.value = emptyMap()
        hostLocalTrackExtensions.value = emptyMap()
        hostOnlineStreams.value = emptyMap()
        activeHostLoadedTrackId = null
        lastHostBlePreviewKey = null
        _queueState.value = RoomQueueState()
        PlatformSyncSessionKeeper.setLifecycleListener(null)
        PlatformSyncSessionKeeper.releaseSession()
    }

    private fun clearActiveSessionRefsIfMatching(
        engine: RoomSyncEngine?,
        hostServer: LocalSyncHostServer?,
        resolver: OfflineSyncTrackResolver?,
        roomId: String?,
    ) {
        if (engine != null && activeEngine === engine) {
            activeEngine = null
        }
        if (hostServer != null && activeHostServer === hostServer) {
            activeHostServer = null
        }
        if (resolver != null && activeTrackResolver === resolver) {
            activeTrackResolver = null
        }
        if (roomId != null && activeRoomId == roomId) {
            activeRoomId = null
            activeGuestEndpoint = null
        }
    }

    private fun resetUiStateToIdle(clearStatus: Boolean) {
        lastQueueSyncTrackId = null
        _state.update { cur ->
            cur.copy(
                isActive = false,
                role = null,
                roomId = null,
                phase = SyncSessionPhase.IDLE,
                transportKind = null,
                connectedPeers = 0,
                clockOffsetMs = 0L,
                clockJitterMs = 0L,
                rttMs = 0L,
                driftMs = 0L,
                playbackRate = 1.0f,
                trackTransferProgress = null,
                currentTrackTitle = null,
                currentTrack = null,
                activeTrackSource = null,
                upcomingTracks = emptyList(),
                transitionMode = SyncTransitionMode.NONE,
                crossfadeDurationMs = 0L,
                playbackPositionMs = 0L,
                playbackDurationMs = 0L,
                isPlaying = false,
                isTransitionActive = false,
                hostTransitionStartSec = null,
                hostTransitionStartAuthoritative = false,
                hostIsWaveQueue = false,
                activeTransitionEvent = null,
                inviteUri = null,
                wifiQrPayload = null,
                roomPin = null,
                isVerifyingPin = false,
                remoteJoinCode = null,
                isJoiningByCode = false,
                hostEndpointLabel = null,
                pendingManualWifi = null,
                effectiveGuestPermissions = hostGuestPermissions,
                activeRoomDjSettings = null,
                allDevicesOnline = false,
                compatibility = OfflineRoomNegotiator.evaluateRoom(localCapabilities, emptyList()),
                statusMessage = if (clearStatus) null else cur.statusMessage,
                errorMessage = if (clearStatus) null else cur.errorMessage,
                errorRequiresSettings = if (clearStatus) false else cur.errorRequiresSettings,
            )
        }
    }

    private suspend fun handleGuestIncompatibleSession(
        compat: RoomNegotiatedCompatibility,
        expectedEngine: RoomSyncEngine? = null,
        holdsLifecycleLock: Boolean = false,
    ) {
        if (holdsLifecycleLock) {
            handleGuestIncompatibleSessionLocked(
                compat = compat,
                expectedEngine = expectedEngine,
                cancelRoomActionJob = false,
            )
        } else {
            lifecycleMutex.withLock {
                handleGuestIncompatibleSessionLocked(
                    compat = compat,
                    expectedEngine = expectedEngine,
                    cancelRoomActionJob = true,
                )
            }
        }
    }

    private suspend fun handleGuestIncompatibleSessionLocked(
        compat: RoomNegotiatedCompatibility,
        expectedEngine: RoomSyncEngine?,
        cancelRoomActionJob: Boolean,
    ) {
        if (released) return
        val engine = activeEngine ?: return
        if (expectedEngine != null && engine !== expectedEngine) return

        val gen = sessionGeneration.incrementAndFetch()
        if (cancelRoomActionJob) {
            roomActionJob?.cancel()
        }
        roomActionJob = null
        cancelSessionJobsAndBookkeeping()

        activeEngine = null
        engine.cancelActiveOperations()
        audioPlayer?.stop()
        val hostServer = activeHostServer
        activeHostServer = null
        val resolver = activeTrackResolver
        activeTrackResolver = null
        val roomId = activeRoomId
        activeRoomId = null
        activeGuestEndpoint = null

        resetUiStateToIdle(clearStatus = true)
        _state.update {
            it.copy(
                isActive = false,
                role = null,
                roomId = null,
                phase = SyncSessionPhase.ERROR,
                compatibility = compat,
                errorMessage = formatIncompatibilityFallbackMessage(compat),
                errorRequiresSettings = false,
                statusMessage = null,
                connectedPeers = 0,
                currentTrack = null,
                upcomingTracks = emptyList(),
                activeRoomDjSettings = null,
            )
        }

        val detached = DetachedSyncSession(
            generation = gen,
            engine = engine,
            hostServer = hostServer,
            trackResolver = resolver,
            roomId = roomId,
            guestAudioAlreadyStopped = true,
        )
        withContext(ioDispatcher + NonCancellable) {
            teardownDetachedResourcesLocked(detached, stopDiscovery = true)
        }
        if (sessionGeneration.load() == gen && !released && !_state.value.isActive) {
            maybeStartProximityScanner()
        }
    }

    private suspend fun handleGuestHostClosedSession(
        message: String,
        expectedEngine: RoomSyncEngine,
    ) {
        lifecycleMutex.withLock {
            if (released) return
            val engine = activeEngine ?: return
            if (engine !== expectedEngine) return
            if (!engine.compatibility.value.isCompatible) return

            val gen = sessionGeneration.incrementAndFetch()
            roomActionJob?.cancel()
            roomActionJob = null
            cancelSessionJobsAndBookkeeping()

            activeEngine = null
            engine.cancelActiveOperations()
            audioPlayer?.stop()
            val hostServer = activeHostServer
            activeHostServer = null
            val resolver = activeTrackResolver
            activeTrackResolver = null
            val roomId = activeRoomId
            activeRoomId = null
            activeGuestEndpoint = null

            resetUiStateToIdle(clearStatus = true)
            _state.update {
                it.copy(
                    statusMessage = message.ifBlank { "Хост закрыл комнату" },
                    errorMessage = null,
                    errorRequiresSettings = false,
                )
            }

            val detached = DetachedSyncSession(
                generation = gen,
                engine = engine,
                hostServer = hostServer,
                trackResolver = resolver,
                roomId = roomId,
                guestAudioAlreadyStopped = true,
            )
            withContext(ioDispatcher + NonCancellable) {
                teardownDetachedResourcesLocked(detached, stopDiscovery = true)
            }
            if (sessionGeneration.load() == gen && !released && !_state.value.isActive) {
                maybeStartProximityScanner()
            }
        }
    }

    private suspend fun teardownDetachedResourcesLocked(
        detached: DetachedSyncSession,
        stopDiscovery: Boolean,
    ) {
        detached.engine?.let { engine ->
            runCatching { engine.stop(stopGuestAudio = !detached.guestAudioAlreadyStopped) }
            runCatching { engine.release() }
        }
        detached.trackResolver?.let { resolver ->
            runCatching { resolver.releaseAll() }
        }
        detached.roomId?.let { roomId ->
            runCatching { SyncTempCache.clearSession(roomId) }
        }
        if (stopDiscovery) {
            runCatching { discoveryCoordinator.stopAll() }
        }
        detached.hostServer?.let { server ->
            runCatching { server.stop() }
        }
    }

    private suspend fun handleIncomingGuestRequest(
        engine: RoomSyncEngine,
        incoming: IncomingGuestActionRequest,
    ) {
        val req = incoming.request
        val mode = hostGuestPermissions.modeFor(req.action)
        when (mode) {
            GuestPermissionMode.DENY -> {
                runCatching {
                    engine.hostRespondToGuestAction(
                        targetPeerId = incoming.senderPeerId,
                        requestId = req.requestId,
                        action = req.action,
                        decision = GuestActionDecision.DENIED_BY_POLICY,
                    )
                }
            }

            GuestPermissionMode.ALLOW -> {
                val approved = HostApprovedGuestAction(
                    requestId = req.requestId,
                    senderPeerId = incoming.senderPeerId,
                    requesterName = req.requesterName,
                    action = req.action,
                    targetPositionMs = req.targetPositionMs,
                    targetQueueIndex = req.targetQueueIndex,
                    targetTrack = req.targetTrack,
                )
                executeAndRespondApprovedAction(engine, approved)
            }

            GuestPermissionMode.ASK -> {
                val replaced = popPendingHostRequests {
                    it.senderPeerId == incoming.senderPeerId && it.action == req.action
                }
                for (old in replaced) {
                    cancelAndRemoveExpiryJob(old.requestId)
                    runCatching {
                        engine.hostRespondToGuestAction(
                            targetPeerId = old.senderPeerId,
                            requestId = old.requestId,
                            action = old.action,
                            decision = GuestActionDecision.EXPIRED,
                        )
                    }
                }

                if (_pendingHostRequests.value.size >= MAX_PENDING_HOST_REQUESTS) {
                    runCatching {
                        engine.hostRespondToGuestAction(
                            targetPeerId = incoming.senderPeerId,
                            requestId = req.requestId,
                            action = req.action,
                            decision = GuestActionDecision.FAILED,
                            reason = "Очередь запросов переполнена",
                        )
                    }
                    return
                }

                val uiReq = PendingGuestActionRequestUi(
                    requestId = req.requestId,
                    senderPeerId = incoming.senderPeerId,
                    requesterName = req.requesterName,
                    action = req.action,
                    targetPositionMs = req.targetPositionMs,
                    targetQueueIndex = req.targetQueueIndex,
                    targetTrack = req.targetTrack,
                    receivedAtMs = clock.nowMs(),
                )
                _pendingHostRequests.update { it + uiReq }

                val expiryJob = controllerScope.launch {
                    delay(requestExpiryMs)
                    val selfJob = coroutineContext[Job]
                    requestExpiryJobs.update { map ->
                        if (selfJob == null || map[req.requestId] === selfJob) map - req.requestId else map
                    }
                    val expired = popPendingHostRequest(req.requestId) ?: return@launch
                    runCatching {
                        engine.hostRespondToGuestAction(
                            targetPeerId = expired.senderPeerId,
                            requestId = expired.requestId,
                            action = expired.action,
                            decision = GuestActionDecision.EXPIRED,
                        )
                    }
                }
                setExpiryJob(req.requestId, expiryJob)
            }
        }
    }

    private fun sweepPendingHostRequestsForPermissions(permissions: GuestPlaybackPermissions) {
        val toApprove = mutableListOf<PendingGuestActionRequestUi>()
        val toDeny = mutableListOf<PendingGuestActionRequestUi>()
        _pendingHostRequests.update { current ->
            val remaining = mutableListOf<PendingGuestActionRequestUi>()
            for (item in current) {
                when (permissions.modeFor(item.action)) {
                    GuestPermissionMode.ALLOW -> toApprove += item
                    GuestPermissionMode.DENY -> toDeny += item
                    GuestPermissionMode.ASK -> remaining += item
                }
            }
            remaining
        }
        val engine = activeEngine
        for (item in toApprove) {
            cancelAndRemoveExpiryJob(item.requestId)
            if (engine != null) {
                val approved = HostApprovedGuestAction(
                    requestId = item.requestId,
                    senderPeerId = item.senderPeerId,
                    requesterName = item.requesterName,
                    action = item.action,
                    targetPositionMs = item.targetPositionMs,
                    targetQueueIndex = item.targetQueueIndex,
                    targetTrack = item.targetTrack,
                )
                controllerScope.launch {
                    executeAndRespondApprovedAction(engine, approved)
                }
            }
        }
        for (item in toDeny) {
            cancelAndRemoveExpiryJob(item.requestId)
            if (engine != null) {
                controllerScope.launch {
                    runCatching {
                        engine.hostRespondToGuestAction(
                            targetPeerId = item.senderPeerId,
                            requestId = item.requestId,
                            action = item.action,
                            decision = GuestActionDecision.DENIED_BY_POLICY,
                        )
                    }
                }
            }
        }
    }

    private suspend fun executeAndRespondApprovedAction(
        engine: RoomSyncEngine,
        approved: HostApprovedGuestAction,
    ) {
        _hostApprovedActions.emit(approved)
        val executor = onExecuteHostGuestAction
        if (executor == null) {
            runCatching {
                engine.hostRespondToGuestAction(
                    targetPeerId = approved.senderPeerId,
                    requestId = approved.requestId,
                    action = approved.action,
                    decision = GuestActionDecision.APPROVED,
                )
            }
        } else {
            val failureReason = runCatching { executor(approved) }
                .getOrElse { it.message ?: "Ошибка выполнения" }
            val decision = if (failureReason == null) {
                GuestActionDecision.APPROVED
            } else {
                GuestActionDecision.FAILED
            }
            runCatching {
                engine.hostRespondToGuestAction(
                    targetPeerId = approved.senderPeerId,
                    requestId = approved.requestId,
                    action = approved.action,
                    decision = decision,
                    reason = failureReason,
                )
            }
        }
    }

    private fun popPendingHostRequest(requestId: String): PendingGuestActionRequestUi? =
        popPendingHostRequests { it.requestId == requestId }.firstOrNull()

    private fun popPendingHostRequests(
        predicate: (PendingGuestActionRequestUi) -> Boolean,
    ): List<PendingGuestActionRequestUi> {
        var removed: List<PendingGuestActionRequestUi> = emptyList()
        _pendingHostRequests.update { current ->
            val matched = mutableListOf<PendingGuestActionRequestUi>()
            val remaining = mutableListOf<PendingGuestActionRequestUi>()
            for (item in current) {
                if (predicate(item)) matched += item else remaining += item
            }
            removed = matched
            remaining
        }
        return removed
    }

    private fun cancelAndRemoveExpiryJob(requestId: String) {
        val prev = requestExpiryJobs.getAndUpdate { it - requestId }
        prev[requestId]?.cancel()
    }

    private fun setExpiryJob(requestId: String, job: Job) {
        val prev = requestExpiryJobs.getAndUpdate { it + (requestId to job) }
        prev[requestId]?.let { old ->
            if (old !== job) old.cancel()
        }
    }

    private fun clearPendingHostRequests() {
        val prev = requestExpiryJobs.getAndUpdate { emptyMap() }
        for (job in prev.values) {
            job.cancel()
        }
        _pendingHostRequests.value = emptyList()
    }

    private fun createResolver(roomId: String): OfflineSyncTrackResolver =
        OfflineSyncTrackResolver(
            accountUid = accountUidProvider(),
            sessionId = roomId,
            endpointProvider = { activeGuestEndpoint },
            offlineModeProvider = offlineModeProvider,
            networkAvailableProvider = networkAvailableProvider,
            onlineStreamResolver = onlineStreamResolver,
            allowOnlineStreamProvider = {
                val compat = activeEngine?.compatibility?.value
                compat != null &&
                    compat.status != RoomCompatibilityStatus.STANDALONE &&
                    compat.supports(OfflineRoomFeature.ONLINE_STREAM_SYNC)
            },
            onDownloadProgress = { _, progress ->
                _state.update {
                    it.copy(
                        trackTransferProgress = if (progress >= 1f) null else progress.coerceIn(0f, 1f),
                    )
                }
            },
        )

    internal suspend fun ensureHostTrackTransferPath(trackId: String): Pair<String, Long>? {
        val server = activeHostServer ?: return null
        val localPath = hostLocalFiles.value[trackId]
            ?: offlineMusicStore.localFilePath(trackId, accountUidProvider())
        if (localPath != null) {
            return registerLocalFileForTransfer(server = server, trackId = trackId, localPath = localPath)
        }
        if (offlineModeProvider() || !networkAvailableProvider()) return null
        val roomId = activeRoomId ?: return null
        val expectedGen = sessionGeneration.load()

        var localAfterLock: String? = null
        val (deferred, isCreator) = hostTrackDownloadMutex.withLock {
            val rechecked = hostLocalFiles.value[trackId]
                ?: offlineMusicStore.localFilePath(trackId, accountUidProvider())
            if (rechecked != null) {
                localAfterLock = rechecked
                null to false
            } else {
                val existing = inFlightHostDownloads[trackId]
                if (existing != null && existing.isActive) {
                    existing to false
                } else {
                    val created = CompletableDeferred<Pair<String, Long>?>()
                    inFlightHostDownloads[trackId] = created
                    created to true
                }
            }
        }
        localAfterLock?.let { foundPath ->
            return registerLocalFileForTransfer(server = server, trackId = trackId, localPath = foundPath)
        }
        val activeDeferred = deferred ?: return null
        if (isCreator) {
            val completable = activeDeferred as CompletableDeferred<Pair<String, Long>?>
            controllerScope.launch(ioDispatcher) {
                var result: Pair<String, Long>? = null
                try {
                    result = downloadAndRegisterOnlineTrack(
                        server = server,
                        roomId = roomId,
                        expectedGeneration = expectedGen,
                        trackId = trackId,
                    )
                } catch (ce: CancellationException) {
                    completable.completeExceptionally(ce)
                    throw ce
                } catch (_: Throwable) {
                    result = null
                } finally {
                    withContext(NonCancellable) {
                        hostTrackDownloadMutex.withLock {
                            if (inFlightHostDownloads[trackId] === completable) {
                                inFlightHostDownloads.remove(trackId)
                            }
                        }
                        if (!completable.isCompleted) {
                            completable.complete(result)
                        }
                    }
                }
            }
        }
        return activeDeferred.await()
    }

    private suspend fun registerLocalFileForTransfer(
        server: LocalSyncHostServer,
        trackId: String,
        localPath: String,
    ): Pair<String, Long>? {
        val ext = hostLocalTrackExtensions.value[trackId]
            ?: offlineMusicStore.trackMeta(trackId, accountUidProvider())
                ?.fileName
                ?.substringAfterLast('.', "")
                ?.takeIf { it.isNotBlank() }
            ?: localPath.substringAfterLast('.', "mp3")
        val cleanExt = ext.trim().removePrefix(".").ifBlank { "mp3" }
        val contentType = audioContentTypeForExtension(cleanExt)
        val fileSizeBytes = runCatching {
            val source = openLocalAudioFileSource(filePath = localPath, contentType = contentType)
            try {
                source.fileSizeBytes
            } finally {
                source.close()
            }
        }.getOrDefault(0L)
        val transferPath = try {
            server.registerTrackForTransfer(
                trackId = trackId,
                filePath = localPath,
                contentType = contentType,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return null
        }
        return transferPath to fileSizeBytes
    }

    private suspend fun downloadAndRegisterOnlineTrack(
        server: LocalSyncHostServer,
        roomId: String,
        expectedGeneration: Long,
        trackId: String,
    ): Pair<String, Long>? {
        val onlineResolved = hostOnlineStreams.value[trackId] ?: try {
            onlineStreamResolver?.invoke(trackId)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            null
        } ?: return null

        val streamUrl = onlineResolved.localUrlOrPath.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: return null

        val cleanExt = (hostLocalTrackExtensions.value[trackId]
            ?: streamUrl.substringBefore('?')
                .substringAfterLast('.', "")
                .lowercase()
                .takeIf { it in KNOWN_AUDIO_EXTENSIONS }
            ?: if (onlineResolved.expectFlac) "flac" else "mp3")
            .trim()
            .removePrefix(".")
            .ifBlank { "mp3" }

        val targetPath = SyncTempCache.createSessionTrackPath(
            sessionId = roomId,
            trackId = trackId,
            extension = cleanExt,
        )
        val client = getOrCreateTransferHttpClient()
        var succeeded = false
        try {
            SyncTempCache.delete(targetPath)
            var writeOffset = 0L
            var totalBytes = -1L
            client.prepareGet(streamUrl) {
                header(HttpHeaders.AcceptEncoding, "identity")
                if (onlineResolved.userAgent.isNotBlank()) {
                    header(HttpHeaders.UserAgent, onlineResolved.userAgent)
                }
            }.execute { response ->
                if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.PartialContent) {
                    throw IllegalStateException("Unexpected HTTP ${response.status.value} for host track $trackId")
                }
                totalBytes = response.contentLength()?.takeIf { it > 0L } ?: -1L
                if (totalBytes > LocalTrackFetcher.MAX_TRACK_DOWNLOAD_BYTES) {
                    throw IllegalStateException(
                        "Host track $trackId exceeds max download size ($totalBytes > ${LocalTrackFetcher.MAX_TRACK_DOWNLOAD_BYTES})",
                    )
                }
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(HOST_TRANSFER_CHUNK_SIZE)
                SyncTempCache.openWriter(targetPath, 0L).use { writer ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read < 0) break
                        if (read == 0) {
                            if (channel.isClosedForRead) break
                            continue
                        }
                        val nextOffset = writeOffset + read
                        if (nextOffset > LocalTrackFetcher.MAX_TRACK_DOWNLOAD_BYTES ||
                            (totalBytes > 0L && nextOffset > totalBytes)
                        ) {
                            throw IllegalStateException(
                                "Host track $trackId download exceeded size limit ($nextOffset / $totalBytes)",
                            )
                        }
                        writer.write(buffer, read)
                        writeOffset = nextOffset
                    }
                }
                if (totalBytes > 0L && writeOffset != totalBytes) {
                    throw IllegalStateException("Incomplete host track download for $trackId: $writeOffset/$totalBytes")
                }
                if (writeOffset <= 0L) {
                    throw IllegalStateException("Downloaded host track $trackId is empty")
                }
            }
            if (sessionGeneration.load() != expectedGeneration || activeHostServer !== server || activeRoomId != roomId) {
                return null
            }
            succeeded = true
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            return null
        } finally {
            if (!succeeded) {
                SyncTempCache.delete(targetPath)
            }
        }

        hostLocalFiles.update { it + (trackId to targetPath) }
        hostLocalTrackExtensions.update { it + (trackId to cleanExt) }
        val contentType = audioContentTypeForExtension(cleanExt)
        val fileSizeBytes = runCatching {
            val source = openLocalAudioFileSource(filePath = targetPath, contentType = contentType)
            try {
                source.fileSizeBytes
            } finally {
                source.close()
            }
        }.getOrDefault(SyncTempCache.fileSize(targetPath))
        val transferPath = server.registerTrackForTransfer(
            trackId = trackId,
            filePath = targetPath,
            contentType = contentType,
        )
        return transferPath to fileSizeBytes
    }

    private suspend fun getOrCreateTransferHttpClient(): HttpClient {
        transferHttpClient?.let { return it }
        return hostTrackDownloadMutex.withLock {
            transferHttpClientLock.withLock {
                if (released) throw CancellationException("SyncRoomController is released")
                ownedTransferHttpClient ?: HttpClient {
                    install(HttpTimeout) {
                        connectTimeoutMillis = 10_000L
                        socketTimeoutMillis = 30_000L
                        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                    }
                }.also { ownedTransferHttpClient = it }
            }
        }
    }

    private fun createHostAwareTrackResolver(delegate: OfflineSyncTrackResolver): SyncTrackResolver =
        object : SyncTrackResolver {
            override suspend fun resolveTrack(track: SyncTrackMetadata, role: SyncRole): ResolvedSyncTrack {
                val delegated = try {
                    Result.success(delegate.resolveTrack(track, role))
                } catch (err: Throwable) {
                    if (err is CancellationException) throw err
                    Result.failure(err)
                }
                if (delegated.isSuccess) return delegated.getOrThrow()
                if (role == SyncRole.HOST) {
                    val overridePath = hostLocalFiles.value[track.trackId]
                    if (!overridePath.isNullOrBlank()) {
                        return ResolvedSyncTrack(
                            localUrlOrPath = overridePath,
                            source = TrackReadySource.LOCAL_CACHE,
                            expectFlac = track.audioExtension.equals("flac", ignoreCase = true),
                        )
                    }
                    val onlineStream = hostOnlineStreams.value[track.trackId]
                    if (onlineStream != null) {
                        return onlineStream
                    }
                }
                throw delegated.exceptionOrNull()!!
            }
        }

    private fun generateRoomId(): String {
        val raw = (clock.nowNanos() ushr 10).toString(36)
        return "room-${raw.takeLast(6)}"
    }

    private companion object {
        private const val MAX_PENDING_HOST_REQUESTS: Int = 10
        private const val HOST_TRANSFER_CHUNK_SIZE: Int = 32 * 1024
        private val KNOWN_AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")
    }
}
