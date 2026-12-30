package com.yawave.app.sync.relay

import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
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

class RelayGuestRoomTransport(
    private val baseUrl: String,
    private val wsPath: String,
    private val guestToken: String,
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val httpClient: HttpClient? = null,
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
            check(transportScope.isActive) { "RelayGuestRoomTransport cannot be restarted after stop()" }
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
        val payload = SyncProtocolCodec.encode(message)
        sendMutex.withLock {
            val session = activeSession
                ?: throw IllegalStateException("RelayGuestRoomTransport is not connected")
            session.send(Frame.Text(payload))
        }
    }

    override suspend fun stop() {
        val jobToCancel: Job?
        val readyToCancel: CompletableDeferred<Unit>?
        val sessionToClose: DefaultClientWebSocketSession?
        val clientToClose: HttpClient?
        lifecycleMutex.withLock {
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
            withTimeoutOrNull(250L) {
                runCatching {
                    sessionToClose.close(CloseReason(CloseReason.Codes.NORMAL, "Client stopped"))
                }
            }
        }
        withTimeoutOrNull(500L) {
            jobToCancel?.cancelAndJoin()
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
                var permanentFailure: TransportConnectionState.Failed? = null
                var dropReason = "Соединение с сервером закрыто"
                try {
                    client.webSocket(
                        urlString = wsUrl,
                        request = {
                            if (guestToken.isNotBlank()) {
                                header("X-Sync-Token", guestToken)
                            }
                        },
                    ) {
                        activeSession = this
                        attempt = 0
                        backoffMs = initialBackoffMs.coerceAtLeast(50L)
                        _connectionState.value = TransportConnectionState.Connected(
                            peerCount = 1,
                            transportKind = kind,
                        )
                        if (!initialReady.isCompleted) {
                            initialReady.complete(Unit)
                        }

                        try {
                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    val decoded = runCatching { SyncProtocolCodec.decode(frame.readText()) }.getOrNull()
                                        ?: continue
                                    _incoming.emit(
                                        IncomingSyncEnvelope(
                                            senderPeerId = HOST_PEER_ID,
                                            receivedLocalMonoMs = clock.nowMs(),
                                            message = decoded,
                                        ),
                                    )
                                }
                            }
                        } finally {
                            if (activeSession === this) {
                                activeSession = null
                            }
                        }

                        val reason = runCatching { closeReason.await() }.getOrNull()
                        val classified = classifyGuestRelayCloseReason(reason)
                        if (classified != null) {
                            permanentFailure = classified
                        } else if (reason != null && reason.message.isNotBlank()) {
                            dropReason = reason.message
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
                    val permanentMsg = classifyPermanentRelayHandshakeError(rawReason)
                    if (permanentMsg != null) {
                        permanentFailure = TransportConnectionState.Failed(
                            message = permanentMsg,
                            recoverable = false,
                        )
                    } else {
                        dropReason = rawReason
                    }
                }

                if (stopping) break

                if (permanentFailure != null) {
                    permanentlyClosed = true
                    _connectionState.value = permanentFailure
                    if (!initialReady.isCompleted) {
                        initialReady.completeExceptionally(IllegalStateException(permanentFailure.message))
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
                        "Соединение потеряно после $allowedAttempts попыток: $dropReason"
                    } else {
                        "Не удалось подключиться к удалённой комнате: $dropReason"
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
        const val HOST_PEER_ID: String = "host"
        const val DEFAULT_PING_INTERVAL_MS: Long = 20_000L
        const val DEFAULT_MAX_INITIAL_CONNECT_ATTEMPTS: Int = 2
        const val DEFAULT_MAX_RECONNECT_ATTEMPTS: Int = 5
        const val DEFAULT_INITIAL_BACKOFF_MS: Long = 500L
        const val DEFAULT_MAX_BACKOFF_MS: Long = 6_000L
    }
}

internal fun classifyGuestRelayCloseReason(reason: CloseReason?): TransportConnectionState.Failed? {
    if (reason == null) return null
    val msg = reason.message.trim()
    return when (reason.code) {
        CloseReason.Codes.GOING_AWAY.code -> when {
            msg.equals("Ping timeout", ignoreCase = true) -> null
            msg.equals("Server shutting down", ignoreCase = true) -> TransportConnectionState.Failed(
                message = "Сервер синхронизации перезапускается",
                recoverable = false,
                hostClosedRoom = false,
            )
            else -> TransportConnectionState.Failed(
                message = "Хост закрыл комнату",
                recoverable = false,
                hostClosedRoom = true,
            )
        }
        CloseReason.Codes.VIOLATED_POLICY.code -> TransportConnectionState.Failed(
            message = msg.ifBlank { "Отключено хостом" },
            recoverable = false,
        )
        CloseReason.Codes.TRY_AGAIN_LATER.code -> TransportConnectionState.Failed(
            message = "Комната заполнена",
            recoverable = false,
        )
        else -> null
    }
}
