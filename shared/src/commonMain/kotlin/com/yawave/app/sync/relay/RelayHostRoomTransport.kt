package com.yawave.app.sync.relay

import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import com.yawave.app.sync.transport.extractFailureReason
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlin.concurrent.Volatile
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class RelayHostRoomTransport(
    private val baseUrl: String,
    private val wsPath: String,
    private val hostToken: String,
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val httpClient: HttpClient? = null,
    private val onExplicitClose: (suspend () -> Unit)? = null,
    private val maxReconnectAttempts: Int = DEFAULT_MAX_RECONNECT_ATTEMPTS,
    private val initialBackoffMs: Long = DEFAULT_INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : RoomTransport {
    override val kind: TransportKind = TransportKind.REMOTE_RELAY_WEBSOCKET

    private val transportScope = CoroutineScope(
        parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]),
    )
    private val lifecycleMutex = Mutex()
    private val sendMutex = Mutex()

    private val _connectionState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
    override val connectionState: StateFlow<TransportConnectionState> = _connectionState.asStateFlow()

    private val _incoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 256)
    override val incoming: Flow<IncomingSyncEnvelope> = _incoming.asSharedFlow()

    private var ownedClient: HttpClient? = null
    private var connectionJob: Job? = null
    private var initialReadyDeferred: CompletableDeferred<Unit>? = null
    private var activeSession: DefaultClientWebSocketSession? = null

    @Volatile
    private var stopping = false

    @Volatile
    private var permanentlyClosed = false

    override suspend fun start() {
        val ready = lifecycleMutex.withLock {
            check(transportScope.isActive) { "RelayHostRoomTransport cannot be restarted after stop()" }
            if (connectionJob?.isActive == true) {
                if (_connectionState.value is TransportConnectionState.Connected) {
                    return
                }
                return@withLock initialReadyDeferred ?: CompletableDeferred<Unit>().also { it.complete(Unit) }
            }
            stopping = false
            permanentlyClosed = false
            _connectionState.value = TransportConnectionState.Connecting
            val client = httpClient ?: ownedClient ?: HttpClientFactory.createWebSocketClient(
                pingIntervalMs = DEFAULT_PING_INTERVAL_MS,
            ).also { ownedClient = it }
            val nextReady = CompletableDeferred<Unit>()
            initialReadyDeferred = nextReady
            connectionJob = transportScope.launch {
                runConnectionLoop(client, nextReady)
            }
            nextReady
        }
        ready.await()
    }

    override suspend fun reconnectIfNeeded() {
        val ready = lifecycleMutex.withLock {
            if (stopping || permanentlyClosed || connectionJob?.isActive == true) {
                return@withLock null
            }
            val client = httpClient ?: ownedClient ?: HttpClientFactory.createWebSocketClient(
                pingIntervalMs = DEFAULT_PING_INTERVAL_MS,
            ).also { ownedClient = it }
            _connectionState.value = TransportConnectionState.Connecting
            val nextReady = CompletableDeferred<Unit>()
            initialReadyDeferred = nextReady
            connectionJob = transportScope.launch {
                runConnectionLoop(client, nextReady)
            }
            nextReady
        }
        if (ready != null) {
            withTimeoutOrNull(12_000L) {
                runCatching { ready.await() }
            }
        }
    }

    override suspend fun send(message: SyncMessage, targetPeerId: String?) {
        val frameText = RelayWireCodec.encodeHostSend(targetPeerId = targetPeerId, message = message)
        sendMutex.withLock {
            val session = activeSession
                ?: throw IllegalStateException("RelayHostRoomTransport is not connected")
            session.send(Frame.Text(frameText))
        }
    }

    override suspend fun disconnectPeer(peerId: String, reason: String) {
        val frameText = RelayWireCodec.encodeHostKick(peerId = peerId, reason = reason)
        sendMutex.withLock {
            val session = activeSession ?: return
            runCatching { session.send(Frame.Text(frameText)) }
        }
    }

    override suspend fun stop() {
        val alreadyStopping: Boolean
        val jobToCancel: Job?
        val readyToCancel: CompletableDeferred<Unit>?
        val sessionToClose: DefaultClientWebSocketSession?
        val clientToClose: HttpClient?
        lifecycleMutex.withLock {
            alreadyStopping = stopping
            stopping = true
            jobToCancel = connectionJob
            connectionJob = null
            readyToCancel = initialReadyDeferred
            initialReadyDeferred = null
            sessionToClose = activeSession
            activeSession = null
            clientToClose = ownedClient
            ownedClient = null
        }
        readyToCancel?.cancel()
        if (sessionToClose != null) {
            withTimeoutOrNull(350L) {
                runCatching {
                    sendMutex.withLock {
                        sessionToClose.send(Frame.Text(RelayWireCodec.encodeHostClose()))
                    }
                }
                runCatching {
                    sessionToClose.close(CloseReason(CloseReason.Codes.NORMAL, "Host stopped"))
                }
            }
        }
        withTimeoutOrNull(500L) {
            jobToCancel?.cancelAndJoin()
        }
        if (!alreadyStopping) {
            onExplicitClose?.let { closeCallback ->
                withTimeoutOrNull(2_000L) {
                    runCatching { closeCallback() }
                }
            }
        }
        if (clientToClose != null) {
            val isTestDispatcher =
                currentCoroutineContext()[ContinuationInterceptor]?.toString()?.contains("TestDispatcher") == true
            if (isTestDispatcher) {
                runCatching { clientToClose.close() }
            } else {
                withContext(offlineIoDispatcher) {
                    runCatching { clientToClose.close() }
                }
            }
        }
        _connectionState.value = TransportConnectionState.Disconnected
        transportScope.cancel()
    }

    private suspend fun runConnectionLoop(
        client: HttpClient,
        initialReady: CompletableDeferred<Unit>,
    ) {
        try {
            val wsUrl = buildRelayWsUrl(baseUrl, wsPath)
            var attempt = 0
            var backoffMs = initialBackoffMs.coerceAtLeast(50L)

            while (transportScope.isActive && !stopping) {
                var nonRecoverableMessage: String? = null
                var dropReason = "Соединение с сервером синхронизации закрыто"
                try {
                    client.webSocket(
                        urlString = wsUrl,
                        request = {
                            if (hostToken.isNotBlank()) {
                                header("X-Sync-Token", hostToken)
                            }
                        },
                    ) {
                        activeSession = this
                        attempt = 0
                        backoffMs = initialBackoffMs.coerceAtLeast(50L)
                        _connectionState.value = TransportConnectionState.Connected(
                            peerCount = 0,
                            transportKind = kind,
                            connectedPeerIds = emptySet(),
                        )
                        if (!initialReady.isCompleted) {
                            initialReady.complete(Unit)
                        }

                        try {
                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    val inbound = RelayWireCodec.decodeHostInbound(frame.readText()) ?: continue
                                    when (inbound) {
                                        is RelayHostInbound.Welcome -> {
                                            val peerSet = inbound.peers.toSet()
                                            _connectionState.value = TransportConnectionState.Connected(
                                                peerCount = peerSet.size,
                                                transportKind = kind,
                                                connectedPeerIds = peerSet,
                                            )
                                        }
                                        is RelayHostInbound.PeerJoined -> {
                                            val peerSet = inbound.peers.toSet()
                                            _connectionState.value = TransportConnectionState.Connected(
                                                peerCount = peerSet.size,
                                                transportKind = kind,
                                                connectedPeerIds = peerSet,
                                            )
                                        }
                                        is RelayHostInbound.PeerLeft -> {
                                            val peerSet = inbound.peers.toSet()
                                            _connectionState.value = TransportConnectionState.Connected(
                                                peerCount = peerSet.size,
                                                transportKind = kind,
                                                connectedPeerIds = peerSet,
                                            )
                                        }
                                        is RelayHostInbound.Message -> {
                                            _incoming.emit(
                                                IncomingSyncEnvelope(
                                                    senderPeerId = inbound.from,
                                                    receivedLocalMonoMs = clock.nowMs(),
                                                    message = inbound.payload,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (activeSession === this) {
                                activeSession = null
                            }
                        }

                        val reason = runCatching { closeReason.await() }.getOrNull()
                        val classified = classifyHostRelayCloseReason(reason)
                        if (classified.nonRecoverable) {
                            nonRecoverableMessage = classified.message
                        } else if (classified.message.isNotBlank()) {
                            dropReason = classified.message
                        }
                    }
                } catch (ce: CancellationException) {
                    if (!initialReady.isCompleted) {
                        initialReady.cancel(ce)
                    }
                    throw ce
                } catch (err: Throwable) {
                    activeSession = null
                    val rawReason = extractFailureReason(err)
                    val permanent = classifyPermanentRelayHandshakeError(rawReason)
                    if (permanent != null) {
                        nonRecoverableMessage = permanent
                    } else {
                        dropReason = rawReason
                    }
                }

                if (stopping) break

                if (nonRecoverableMessage != null) {
                    permanentlyClosed = true
                    val failure = IllegalStateException(nonRecoverableMessage)
                    _connectionState.value = TransportConnectionState.Failed(
                        message = nonRecoverableMessage,
                        recoverable = false,
                    )
                    if (!initialReady.isCompleted) {
                        initialReady.completeExceptionally(failure)
                    }
                    break
                }

                attempt++
                val allowedAttempts = if (initialReady.isCompleted) {
                    maxReconnectAttempts
                } else {
                    minOf(maxReconnectAttempts, DEFAULT_MAX_INITIAL_CONNECT_ATTEMPTS)
                }
                if (attempt > allowedAttempts) {
                    val message = if (initialReady.isCompleted) {
                        "Соединение с сервером потеряно после $allowedAttempts попыток: $dropReason"
                    } else {
                        "Не удалось подключиться к серверу синхронизации: $dropReason"
                    }
                    val failure = IllegalStateException(message)
                    _connectionState.value = TransportConnectionState.Failed(
                        message = message,
                        recoverable = true,
                    )
                    if (!initialReady.isCompleted) {
                        initialReady.completeExceptionally(failure)
                    }
                    break
                }

                _connectionState.value = TransportConnectionState.Reconnecting(
                    attempt = attempt,
                    reason = dropReason,
                )
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(maxBackoffMs.coerceAtLeast(backoffMs))
            }
        } finally {
            if (!initialReady.isCompleted) {
                initialReady.cancel()
            }
        }
    }

    companion object {
        const val DEFAULT_PING_INTERVAL_MS: Long = 20_000L
        const val DEFAULT_MAX_INITIAL_CONNECT_ATTEMPTS: Int = 2
        const val DEFAULT_MAX_RECONNECT_ATTEMPTS: Int = 6
        const val DEFAULT_INITIAL_BACKOFF_MS: Long = 500L
        const val DEFAULT_MAX_BACKOFF_MS: Long = 8_000L
    }
}

internal data class HostCloseClassification(
    val nonRecoverable: Boolean,
    val message: String,
)

internal fun classifyHostRelayCloseReason(reason: CloseReason?): HostCloseClassification {
    if (reason == null) return HostCloseClassification(nonRecoverable = false, message = "")
    val msg = reason.message.trim()
    return when (reason.code) {
        CloseReason.Codes.VIOLATED_POLICY.code -> HostCloseClassification(
            nonRecoverable = true,
            message = msg.ifBlank { "Соединение отклонено сервером" },
        )
        CloseReason.Codes.GOING_AWAY.code -> {
            if (msg.equals("Ping timeout", ignoreCase = true)) {
                HostCloseClassification(nonRecoverable = false, message = msg)
            } else {
                HostCloseClassification(
                    nonRecoverable = true,
                    message = msg.ifBlank { "Комната закрыта на сервере" },
                )
            }
        }
        CloseReason.Codes.NORMAL.code -> {
            if (msg.equals("Host reconnected", ignoreCase = true) ||
                msg.equals("Room closed", ignoreCase = true)
            ) {
                HostCloseClassification(nonRecoverable = true, message = msg)
            } else {
                HostCloseClassification(nonRecoverable = false, message = msg)
            }
        }
        else -> HostCloseClassification(nonRecoverable = false, message = msg)
    }
}

internal fun classifyPermanentRelayHandshakeError(reason: String): String? {
    val lower = reason.lowercase()
    return when {
        lower.contains("404") || lower.contains("not found") ->
            "Комната не найдена или закрыта"
        lower.contains("401") || lower.contains("403") || lower.contains("unauthorized") || lower.contains("forbidden") ->
            "Неверный токен комнаты"
        else -> null
    }
}
