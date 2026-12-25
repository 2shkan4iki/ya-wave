package com.yawave.app.sync.discovery

import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.host.HostServerEndpoint
import com.yawave.app.sync.host.LocalSyncHostServer
import com.yawave.app.sync.host.PinAuthRequest
import com.yawave.app.sync.host.PinAuthResponse
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.SyncInvitePayload
import com.yawave.app.sync.transport.BleRole
import com.yawave.app.sync.transport.BleRoomTransport
import com.yawave.app.sync.transport.LocalWebSocketRoomTransport
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.createLocalLanHttpClient
import com.yawave.app.sync.transport.extractFailureReason
import com.yawave.app.sync.transport.formatInitialConnectFailure
import com.yawave.app.sync.transport.isLocalLanHost
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class HostSessionInfo(
    val invite: SyncInvitePayload,
    val inviteUri: String,
    val wifiQrPayload: String?,
    val endpoint: HostServerEndpoint?,
    val hotspotInfo: LocalHotspotInfo?,
    val usedFallbackToLan: Boolean,
    val mdnsRegistered: Boolean = false,
    val mdnsError: String? = null,
)

sealed interface GuestJoinOutcome {
    data class Connected(
        val transport: RoomTransport,
        val endpoint: HostServerEndpoint?,
    ) : GuestJoinOutcome

    data class NeedsManualWifi(
        val wifiQrPayload: String,
        val ssid: String?,
        val passphrase: String?,
        val invite: SyncInvitePayload,
        val reason: HotspotFallbackReason,
    ) : GuestJoinOutcome

    data class Failed(
        val message: String,
        val requiresSettings: Boolean = false,
    ) : GuestJoinOutcome
}

sealed interface PinExchangeResult {
    data class Success(val sessionToken: String) : PinExchangeResult
    data class Failed(
        val message: String,
        val requiresSettings: Boolean = false,
    ) : PinExchangeResult
}

/**
 * Coordinates Scenario A (`BLE_ONLY`) and Scenario B (`LOCAL_HOTSPOT` / `LAN_BONJOUR` + QR fallback)
 * host advertising, mDNS service registration/discovery, and guest transport construction.
 */
class SyncDiscoveryCoordinator(
    private val bleLink: BleLinkAdapter = PlatformBleLink(),
    private val hotspotController: PlatformHotspotController = PlatformHotspotController(),
    private val mdnsDiscovery: PlatformMdnsDiscovery = PlatformMdnsDiscovery(),
    private val lanIpProvider: () -> String? = ::resolveActiveLanIpAddress,
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val blePermissionsRequester: suspend (forHost: Boolean) -> SyncPermissionStatus = ::ensureBlePermissions,
    private val blePermissionGrantedChecker: () -> Boolean = ::isBlePermissionGranted,
    private val pinHttpClient: HttpClient? = null,
) {
    private val stateMutex = Mutex()
    private val previewJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val pinJson = Json {
        ignoreUnknownKeys = true
    }
    private var activeHostServer: LocalSyncHostServer? = null
    private var startedHotspot: Boolean = false
    private var registeredMdns: Boolean = false
    private var startedBleAdvertising: Boolean = false
    private var joinedHotspotSsid: String? = null

    suspend fun startHost(
        roomId: String,
        hostPlatform: String,
        preferBleOnly: Boolean,
        preferHotspot: Boolean,
        hostServer: LocalSyncHostServer,
        hostDisplayName: String = "Хост YaWave",
        localCapabilities: OfflineRoomCapabilities = OfflineRoomVersion.LOCAL_CAPABILITIES,
    ): Result<HostSessionInfo> = stateMutex.withLock {
        stopAllLocked()

        if (preferBleOnly && bleLink.isSupported) {
            when (blePermissionsRequester(true)) {
                SyncPermissionStatus.Granted -> Unit
                SyncPermissionStatus.Denied -> return@withLock Result.failure(
                    SyncPermissionRequiredException(
                        "Нужен доступ к Bluetooth («Устройства поблизости») для создания комнаты по Bluetooth LE.",
                        requiresSettings = false,
                    ),
                )
                SyncPermissionStatus.PermanentlyDenied -> return@withLock Result.failure(
                    SyncPermissionRequiredException(
                        "Доступ к Bluetooth («Устройства поблизости») запрещён. Откройте настройки приложения и разрешите доступ.",
                        requiresSettings = true,
                    ),
                )
            }
            val sessionToken = SessionTokenValidator.generateToken()
            val invite = SyncInvitePayload(
                protocolVersion = localCapabilities.roomVersion,
                roomId = roomId,
                hostPlatform = hostPlatform,
                transportMode = InviteTransportMode.BLE_ONLY,
                sessionToken = sessionToken,
                bleServiceUuid = SYNC_BLE_SERVICE_UUID,
                minCompatibleVersion = localCapabilities.minCompatibleVersion,
                compatibilityTag = localCapabilities.compatibilityTag,
            )
            val inviteUri = invite.toUri()
            val beacon = buildProximityBeacon(
                roomId = roomId,
                hostPlatform = hostPlatform,
                needsWifi = false,
                protocolVersion = localCapabilities.roomVersion,
            )
            val previewBytes = encodePreviewPayload(
                roomCode = roomId,
                hostName = hostDisplayName,
                currentTrackTitle = null,
                currentTrackArtist = null,
                inviteUri = inviteUri,
                needsWifi = false,
                localCapabilities = localCapabilities,
            )
            val advertiseResult = bleLink.startAdvertisingWithBeacon(
                serviceUuid = SYNC_BLE_SERVICE_UUID,
                handshakePayload = inviteUri.encodeToByteArray(),
                beacon = beacon,
                roomPreviewJson = previewBytes,
            )
            val err = advertiseResult.exceptionOrNull()
            if (err != null) {
                return@withLock Result.failure(err)
            }
            startedBleAdvertising = true
            return@withLock Result.success(
                HostSessionInfo(
                    invite = invite,
                    inviteUri = inviteUri,
                    wifiQrPayload = null,
                    endpoint = null,
                    hotspotInfo = null,
                    usedFallbackToLan = false,
                ),
            )
        }

        var hotspotInfo: LocalHotspotInfo? = null
        var hotspotError: Throwable? = null
        var usedFallbackToLan = false
        var lanIp: String? = null
        if (preferHotspot) {
            if (hotspotController.canStartProgrammaticHotspot) {
                val hotspotResult = hotspotController.startLocalOnlyHotspot()
                hotspotInfo = hotspotResult.getOrNull()
                hotspotError = hotspotResult.exceptionOrNull()
                if (hotspotInfo != null) {
                    startedHotspot = true
                } else {
                    usedFallbackToLan = true
                }
            } else {
                usedFallbackToLan = true
            }
            if (hotspotInfo == null) {
                lanIp = lanIpProvider()?.takeIf { it.isNotBlank() }
            }
        } else {
            lanIp = lanIpProvider()?.takeIf { it.isNotBlank() }
            if (lanIp == null && hotspotController.canStartProgrammaticHotspot) {
                val hotspotResult = hotspotController.startLocalOnlyHotspot()
                hotspotInfo = hotspotResult.getOrNull()
                hotspotError = hotspotResult.exceptionOrNull()
                if (hotspotInfo != null) {
                    startedHotspot = true
                }
            }
        }

        if (hotspotInfo == null && lanIp == null && hotspotError is SyncPermissionRequiredException) {
            return@withLock Result.failure(hotspotError)
        }

        val resolvedIp = hotspotInfo?.hostIp
            ?: lanIp
            ?: DEFAULT_FALLBACK_HOST_IP

        val endpoint = try {
            try {
                hostServer.start(port = DEFAULT_HOST_PORT, hostIp = resolvedIp)
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                hostServer.start(port = 0, hostIp = resolvedIp)
            }
        } catch (err: Throwable) {
            if (startedHotspot) {
                runCatching { hotspotController.stopLocalOnlyHotspot() }
                startedHotspot = false
            }
            return@withLock Result.failure(err)
        }
        activeHostServer = hostServer

        val transportMode = if (hotspotInfo != null) {
            InviteTransportMode.LOCAL_HOTSPOT
        } else {
            InviteTransportMode.LAN_BONJOUR
        }

        var mdnsRegistered = false
        var mdnsError: String? = null
        if (mdnsDiscovery.isSupported) {
            val txtRecords = mapOf(
                "roomId" to roomId,
                "platform" to hostPlatform,
                "mode" to transportMode.name,
                "ver" to localCapabilities.roomVersion.toString(),
                "minVer" to localCapabilities.minCompatibleVersion.toString(),
                "compat" to localCapabilities.compatibilityTag,
            )
            val mdnsResult = runCatching {
                mdnsDiscovery.registerService(
                    serviceName = buildMdnsServiceName(roomId),
                    port = endpoint.port,
                    txtRecords = txtRecords,
                )
            }
            if (mdnsResult.isSuccess) {
                registeredMdns = true
                mdnsRegistered = true
            } else {
                mdnsError = mdnsResult.exceptionOrNull()?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "Ошибка публикации mDNS"
            }
        }

        val invite = SyncInvitePayload(
            protocolVersion = localCapabilities.roomVersion,
            roomId = roomId,
            hostPlatform = hostPlatform,
            transportMode = transportMode,
            wifiSsid = hotspotInfo?.ssid,
            wifiPassphrase = hotspotInfo?.passphrase,
            hostIp = endpoint.hostIp,
            port = endpoint.port,
            sessionToken = endpoint.sessionToken,
            bleServiceUuid = if (bleLink.isSupported) SYNC_BLE_SERVICE_UUID else null,
            minCompatibleVersion = localCapabilities.minCompatibleVersion,
            compatibilityTag = localCapabilities.compatibilityTag,
        )
        val inviteUri = invite.toUri()

        if (bleLink.isSupported && blePermissionGrantedChecker()) {
            val beacon = buildProximityBeacon(
                roomId = roomId,
                hostPlatform = hostPlatform,
                needsWifi = true,
                protocolVersion = localCapabilities.roomVersion,
            )
            val previewBytes = encodePreviewPayload(
                roomCode = roomId,
                hostName = hostDisplayName,
                currentTrackTitle = null,
                currentTrackArtist = null,
                inviteUri = inviteUri,
                needsWifi = true,
                localCapabilities = localCapabilities,
            )
            val bleResult = bleLink.startAdvertisingWithBeacon(
                serviceUuid = SYNC_BLE_SERVICE_UUID,
                handshakePayload = inviteUri.encodeToByteArray(),
                beacon = beacon,
                roomPreviewJson = previewBytes,
            )
            if (bleResult.isSuccess) {
                startedBleAdvertising = true
            }
        }

        Result.success(
            HostSessionInfo(
                invite = invite,
                inviteUri = inviteUri,
                wifiQrPayload = invite.toWifiQrString(),
                endpoint = endpoint,
                hotspotInfo = hotspotInfo,
                usedFallbackToLan = usedFallbackToLan,
                mdnsRegistered = mdnsRegistered,
                mdnsError = mdnsError,
            ),
        )
    }

    suspend fun joinFromInvite(
        invite: SyncInvitePayload,
        clock: SyncClock = this.clock,
    ): GuestJoinOutcome = when (invite.transportMode) {
        InviteTransportMode.BLE_ONLY -> {
            if (!bleLink.isSupported) {
                GuestJoinOutcome.Failed("BLE is not supported on this device")
            } else {
                when (blePermissionsRequester(false)) {
                    SyncPermissionStatus.Granted -> {
                        val transport = BleRoomTransport(
                            role = BleRole.GUEST,
                            serviceUuid = invite.bleServiceUuid ?: SYNC_BLE_SERVICE_UUID,
                            bleLink = bleLink,
                            clock = clock,
                            parentScope = parentScope,
                            sessionToken = invite.sessionToken.takeIf { it.isNotBlank() },
                        )
                        GuestJoinOutcome.Connected(transport = transport, endpoint = null)
                    }
                    SyncPermissionStatus.Denied -> GuestJoinOutcome.Failed(
                        message = "Нужен доступ к Bluetooth для подключения к комнате по Bluetooth LE.",
                        requiresSettings = false,
                    )
                    SyncPermissionStatus.PermanentlyDenied -> GuestJoinOutcome.Failed(
                        message = "Доступ к Bluetooth запрещён. Откройте настройки приложения и разрешите доступ.",
                        requiresSettings = true,
                    )
                }
            }
        }

        InviteTransportMode.LOCAL_HOTSPOT -> {
            val ssid = invite.wifiSsid?.takeIf { it.isNotBlank() }
            val passphrase = invite.wifiPassphrase
            if (ssid != null && passphrase != null) {
                when (val joinResult = hotspotController.joinHotspot(ssid = ssid, passphrase = passphrase)) {
                    is HotspotJoinResult.Connected -> {
                        stateMutex.withLock {
                            joinedHotspotSsid = ssid
                        }
                        buildWebSocketJoinOutcome(invite = invite, clock = clock)
                    }

                    is HotspotJoinResult.FallbackRequired -> {
                        GuestJoinOutcome.NeedsManualWifi(
                            wifiQrPayload = joinResult.wifiQrPayload,
                            ssid = ssid,
                            passphrase = passphrase,
                            invite = invite,
                            reason = joinResult.reason,
                        )
                    }

                    is HotspotJoinResult.UserDenied -> {
                        GuestJoinOutcome.Failed("Wi-Fi hotspot connection was denied by user")
                    }
                }
            } else {
                buildWebSocketJoinOutcome(invite = invite, clock = clock)
            }
        }

        InviteTransportMode.LAN_BONJOUR -> {
            buildWebSocketJoinOutcome(invite = invite, clock = clock)
        }
    }

    fun observeNearbyHosts(): Flow<List<MdnsServiceInfo>> = mdnsDiscovery.discoverServices()

    suspend fun exchangePinForToken(
        hostIp: String,
        port: Int,
        pin: String,
    ): PinExchangeResult {
        if (!ensureLocalNetworkPermission()) {
            return PinExchangeResult.Failed(
                message = "Нет разрешения на доступ к локальной сети. Разрешите его в настройках приложения.",
                requiresSettings = true,
            )
        }
        val cleanIp = hostIp.trim()
        if (cleanIp.isBlank() || !isLocalLanHost(cleanIp)) {
            return PinExchangeResult.Failed("Адрес хоста должен находиться в локальной сети")
        }
        if (port !in 1..65535) {
            return PinExchangeResult.Failed("Некорректный порт хоста")
        }
        val cleanPin = SessionTokenValidator.normalizePin(pin)
        if (cleanPin.length != SessionTokenValidator.DEFAULT_PIN_LENGTH) {
            return PinExchangeResult.Failed("Введите ${SessionTokenValidator.DEFAULT_PIN_LENGTH}-значный пин-код комнаты")
        }

        val ownsClient = pinHttpClient == null
        val client = pinHttpClient ?: createLocalLanHttpClient {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000L
                socketTimeoutMillis = 8_000L
                requestTimeoutMillis = 8_000L
            }
        }
        val formattedHost = if (cleanIp.contains(':') && !cleanIp.startsWith('[')) "[$cleanIp]" else cleanIp
        val url = "http://$formattedHost:$port${LocalSyncHostServer.PIN_AUTH_PATH}"
        val requestBody = pinJson.encodeToString(PinAuthRequest.serializer(), PinAuthRequest(pin = cleanPin))

        return try {
            client.preparePost(url) {
                contentType(ContentType.Application.Json)
                setBody(requestBody)
            }.execute { response ->
                when (response.status) {
                    HttpStatusCode.OK -> {
                        val channel = response.bodyAsChannel()
                        val maxBytes = 1024
                        val buf = ByteArray(maxBytes + 1)
                        var total = 0
                        while (total <= maxBytes) {
                            val read = channel.readAvailable(buf, total, buf.size - total)
                            if (read < 0) break
                            if (read == 0) {
                                if (channel.isClosedForRead) break
                                continue
                            }
                            total += read
                        }
                        if (total > maxBytes) {
                            return@execute PinExchangeResult.Failed("Хост вернул некорректный ответ авторизации")
                        }
                        val token = runCatching {
                            pinJson.decodeFromString(PinAuthResponse.serializer(), buf.copyOf(total).decodeToString()).token
                        }.getOrNull()?.takeIf { it.isNotBlank() }
                        if (token != null) {
                            PinExchangeResult.Success(token)
                        } else {
                            PinExchangeResult.Failed("Хост вернул некорректный ответ авторизации")
                        }
                    }

                    HttpStatusCode.Unauthorized ->
                        PinExchangeResult.Failed("Неверный пин-код. Проверьте код на экране хоста")

                    HttpStatusCode.TooManyRequests -> {
                        val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toIntOrNull()
                        val msg = if (retryAfter != null && retryAfter > 0) {
                            "Слишком много неверных попыток. Повторите через $retryAfter сек."
                        } else {
                            "Слишком много неверных попыток. Подождите немного и попробуйте снова"
                        }
                        PinExchangeResult.Failed(msg)
                    }

                    HttpStatusCode.NotFound ->
                        PinExchangeResult.Failed("Хост не поддерживает вход по пин-коду. Обновите приложение на хосте или подключитесь по ссылке-приглашению")

                    else ->
                        PinExchangeResult.Failed("Не удалось проверить пин-код (HTTP ${response.status.value})")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            PinExchangeResult.Failed(formatInitialConnectFailure(cleanIp, port, extractFailureReason(err)))
        } finally {
            if (ownsClient) {
                withContext(NonCancellable) {
                    val isTestDispatcher =
                        currentCoroutineContext()[ContinuationInterceptor]?.toString()?.contains("TestDispatcher") == true
                    if (isTestDispatcher) {
                        runCatching { client.close() }
                    } else {
                        withContext(offlineIoDispatcher) {
                            runCatching { client.close() }
                        }
                    }
                }
            }
        }
    }

    fun updateHostBlePreview(
        roomCode: String,
        hostName: String,
        currentTrackTitle: String?,
        currentTrackArtist: String?,
        inviteUri: String?,
        needsWifi: Boolean,
        localCapabilities: OfflineRoomCapabilities = OfflineRoomVersion.LOCAL_CAPABILITIES,
    ) {
        if (!bleLink.isSupported) return
        val bytes = encodePreviewPayload(
            roomCode = roomCode,
            hostName = hostName,
            currentTrackTitle = currentTrackTitle,
            currentTrackArtist = currentTrackArtist,
            inviteUri = inviteUri,
            needsWifi = needsWifi,
            localCapabilities = localCapabilities,
        )
        bleLink.updateRoomPreviewPayload(bytes)
    }

    suspend fun stopAll() = stateMutex.withLock {
        stopAllLocked()
    }

    private fun buildProximityBeacon(
        roomId: String,
        hostPlatform: String,
        needsWifi: Boolean,
        protocolVersion: Int = OfflineRoomVersion.CURRENT_VERSION,
    ): BleProximityBeacon {
        var flags = when {
            hostPlatform.equals("android", ignoreCase = true) -> BleBeaconFlags.HOST_ANDROID
            hostPlatform.equals("ios", ignoreCase = true) -> BleBeaconFlags.HOST_IOS
            else -> 0
        }
        if (needsWifi) {
            flags = flags or BleBeaconFlags.NEEDS_WIFI
        }
        return BleProximityBeacon(
            protocolVersion = protocolVersion,
            roomCode = BleProximityBeacon.extractRoomCode(roomId),
            flags = flags,
        )
    }

    private fun encodePreviewPayload(
        roomCode: String,
        hostName: String,
        currentTrackTitle: String?,
        currentTrackArtist: String?,
        inviteUri: String?,
        needsWifi: Boolean,
        localCapabilities: OfflineRoomCapabilities = OfflineRoomVersion.LOCAL_CAPABILITIES,
    ): ByteArray {
        val info = BleRoomPreviewInfo(
            roomCode = BleProximityBeacon.extractRoomCode(roomCode),
            hostName = hostName.ifBlank { "Хост YaWave" },
            currentTrackTitle = currentTrackTitle?.takeIf { it.isNotBlank() },
            currentTrackArtist = currentTrackArtist?.takeIf { it.isNotBlank() },
            // Never expose inviteUri (sessionToken / wifiPassphrase) on the unauthenticated BLE preview characteristic (SEC-7).
            inviteUri = null,
            needsWifi = needsWifi,
            roomVersion = localCapabilities.roomVersion,
            minCompatibleVersion = localCapabilities.minCompatibleVersion,
            compatibilityTag = localCapabilities.compatibilityTag,
        )
        return previewJson.encodeToString(BleRoomPreviewInfo.serializer(), info).encodeToByteArray()
    }

    private suspend fun buildWebSocketJoinOutcome(
        invite: SyncInvitePayload,
        clock: SyncClock,
    ): GuestJoinOutcome {
        if (!ensureLocalNetworkPermission()) {
            return GuestJoinOutcome.Failed(
                message = "Нет разрешения на доступ к локальной сети. Разрешите его в настройках приложения.",
                requiresSettings = true,
            )
        }
        val hostIp = invite.hostIp?.takeIf { it.isNotBlank() }
            ?: return GuestJoinOutcome.Failed("Sync invite is missing host IP address")
        if (!isLocalLanHost(hostIp)) {
            return GuestJoinOutcome.Failed("Host address is not a local network address")
        }
        val port = invite.port?.takeIf { it in 1..65535 }
            ?: return GuestJoinOutcome.Failed("Sync invite is missing valid port")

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
            parentScope = parentScope,
        )
        return GuestJoinOutcome.Connected(transport = transport, endpoint = endpoint)
    }

    private suspend fun stopAllLocked() {
        startedBleAdvertising = false
        runCatching { bleLink.close() }
        if (registeredMdns) {
            runCatching { mdnsDiscovery.unregisterService() }
            registeredMdns = false
        }
        if (startedHotspot) {
            runCatching { hotspotController.stopLocalOnlyHotspot() }
            startedHotspot = false
        }
        joinedHotspotSsid?.let { ssid ->
            runCatching { hotspotController.leaveHotspot(ssid) }
            joinedHotspotSsid = null
        }
        activeHostServer?.let { server ->
            runCatching { server.stop() }
            activeHostServer = null
        }
    }

    companion object {
        const val MDNS_SERVICE_TYPE: String = "_yawave._tcp"
        const val DEFAULT_HOST_PORT: Int = 41731
        private const val DEFAULT_FALLBACK_HOST_IP: String = "127.0.0.1"
        private val MDNS_INVALID_CHARS_REGEX = Regex("[^A-Za-z0-9_-]")

        private fun buildMdnsServiceName(roomId: String): String {
            val sanitized = roomId.replace(MDNS_INVALID_CHARS_REGEX, "-").take(40).ifBlank { "room" }
            return "YaWave-$sanitized"
        }
    }
}
