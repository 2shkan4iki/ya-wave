package com.yawave.app.sync.transport

import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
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

class LocalWebSocketRoomTransport(
    private val hostIp: String,
    private val port: Int,
    private val sessionToken: String,
    private val wsPath: String = "/sync/ws",
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val httpClient: HttpClient? = null,
    private val maxReconnectAttempts: Int = DEFAULT_MAX_RECONNECT_ATTEMPTS,
    private val initialBackoffMs: Long = DEFAULT_INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : RoomTransport {
    override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET

    private val transportScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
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
            check(transportScope.isActive) { "LocalWebSocketRoomTransport cannot be restarted after stop()" }
            if (connectionJob?.isActive == true) {
                if (_connectionState.value is TransportConnectionState.Connected) {
                    return
                }
                return@withLock initialReadyDeferred ?: CompletableDeferred<Unit>().also { it.complete(Unit) }
            }
            stopping = false
            permanentlyClosed = false
            _connectionState.value = TransportConnectionState.Connecting
            val client = httpClient ?: ownedClient ?: createTransportHttpClient().also { ownedClient = it }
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
            val client = httpClient ?: ownedClient ?: createTransportHttpClient().also { ownedClient = it }
            _connectionState.value = TransportConnectionState.Connecting
            val nextReady = CompletableDeferred<Unit>()
            initialReadyDeferred = nextReady
            connectionJob = transportScope.launch {
                runConnectionLoop(client, nextReady)
            }
            nextReady
        }
        if (ready != null) {
            withTimeoutOrNull(INITIAL_CONNECT_TIMEOUT_MS + 2_000L) {
                runCatching { ready.await() }
            }
        }
    }

    override suspend fun send(message: SyncMessage, targetPeerId: String?) {
        val payload = SyncProtocolCodec.encode(message)
        sendMutex.withLock {
            val session = activeSession
                ?: throw IllegalStateException("LocalWebSocketRoomTransport is not connected")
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
        jobToCancel?.cancel()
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
        val wsUrl = buildWsUrl()
        var attempt = 0
        var backoffMs = initialBackoffMs.coerceAtLeast(50L)

        while (transportScope.isActive && !stopping) {
            var rejectedByPolicy = false
            var closedByHost = false
            var dropReason = "Connection closed"
            try {
                client.webSocket(
                    urlString = wsUrl,
                    request = {
                        if (sessionToken.isNotBlank()) {
                            header("X-Sync-Token", sessionToken)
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
                    if (reason?.code == CloseReason.Codes.VIOLATED_POLICY.code) {
                        rejectedByPolicy = true
                        dropReason = reason.message.ifBlank { "Rejected by host policy" }
                    } else if (reason?.code == CloseReason.Codes.GOING_AWAY.code) {
                        closedByHost = true
                        dropReason = "Хост закрыл комнату"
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
                dropReason = extractFailureReason(err)
            }

            if (stopping) break

            if (rejectedByPolicy) {
                permanentlyClosed = true
                val failure = IllegalStateException("WebSocket rejected by host: $dropReason")
                _connectionState.value = TransportConnectionState.Failed(
                    message = dropReason,
                    recoverable = false,
                )
                if (!initialReady.isCompleted) {
                    initialReady.completeExceptionally(failure)
                }
                break
            }

            if (closedByHost) {
                permanentlyClosed = true
                val failure = IllegalStateException(dropReason)
                _connectionState.value = TransportConnectionState.Failed(
                    message = dropReason,
                    recoverable = false,
                    hostClosedRoom = true,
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
                    "Соединение потеряно после $allowedAttempts попыток: $dropReason"
                } else {
                    formatInitialConnectFailure(hostIp, port, dropReason)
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
    }

    private fun createTransportHttpClient(): HttpClient = createLocalLanHttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = INITIAL_CONNECT_TIMEOUT_MS
            socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        }
        install(WebSockets)
    }

    private fun buildWsUrl(): String {
        val normalizedPath = if (wsPath.startsWith('/')) wsPath else "/$wsPath"
        val formattedHost = if (hostIp.contains(':') && !hostIp.startsWith('[')) "[$hostIp]" else hostIp
        return "ws://$formattedHost:$port$normalizedPath"
    }

    companion object {
        const val HOST_PEER_ID: String = "host"
        const val INITIAL_CONNECT_TIMEOUT_MS: Long = 5_000L
        const val DEFAULT_MAX_INITIAL_CONNECT_ATTEMPTS: Int = 1
        const val DEFAULT_MAX_RECONNECT_ATTEMPTS: Int = 5
        const val DEFAULT_INITIAL_BACKOFF_MS: Long = 500L
        const val DEFAULT_MAX_BACKOFF_MS: Long = 4_000L
    }
}

internal fun extractFailureReason(err: Throwable): String {
    val parts = mutableListOf<String>()
    var current: Throwable? = err
    var depth = 0
    while (current != null && depth < 4) {
        val msg = current.message?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            val redundant = parts.any { it.contains(msg, ignoreCase = true) }
            if (!redundant) {
                parts.removeAll { msg.contains(it, ignoreCase = true) }
                parts += msg
            }
        }
        val next = current.cause
        if (next === current) break
        current = next
        depth++
    }
    return if (parts.isNotEmpty()) {
        parts.joinToString(": ")
    } else {
        err::class.simpleName ?: "WebSocket error"
    }
}

internal fun formatInitialConnectFailure(
    hostIp: String,
    port: Int,
    dropReason: String,
): String {
    val lower = dropReason.lowercase()
    val endpoint = "$hostIp:$port"
    return when {
        lower.contains("refused") || lower.contains("econnrefused") ->
            "Хост $endpoint отклонил подключение ($dropReason). Убедитесь, что комната открыта на хосте и порт $port доступен."
        lower.contains("enetunreach") ||
            lower.contains("ehostunreach") ||
            lower.contains("no route to host") ||
            lower.contains("network is unreachable") ->
            "Нет маршрута к хосту $endpoint ($dropReason). Убедитесь, что оба устройства подключены к одной Wi-Fi сети или точке доступа."
        lower.contains("timed out") || lower.contains("timeout") || lower.contains("failed to connect") ->
            "Нет ответа от хоста $endpoint ($dropReason). Убедитесь, что устройства в одной Wi-Fi сети, комната открыта на хосте (на ПК разрешите YaWave или входящий TCP-порт $port в фаерволе), а на роутере отключена изоляция клиентов (AP Isolation)."
        else ->
            "Не удалось подключиться к $endpoint: $dropReason"
    }
}
