package com.yawave.app.network.ynison

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.ErrorLogStorage
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.RequestClass
import com.yawave.app.network.YnisonApi
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readReason
import io.ktor.websocket.readText
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

interface YnisonSocketConnection {
    val events: ReceiveChannel<YnisonV2Event>
    suspend fun send(request: YnisonV2Request)
    suspend fun close(reason: String = "normal")
}

data class ConnectedYnisonSocket(
    val connection: YnisonSocketConnection,
    val redirect: YnisonRedirectResponse,
    val keepAliveParams: YnisonKeepAliveParams = redirect.keepAliveParams,
)

interface YnisonSocketConnector {
    suspend fun connect(token: String, profile: YnisonDeviceProfile): ConnectedYnisonSocket
}

class KtorYnisonV2Connector internal constructor(
    private val clientFactory: (pingIntervalMs: Long) -> HttpClient = { HttpClientFactory.createWebSocketClient(it) },
    private val protectionGuard: ApiProtectionGuard? = null,
    private val clock: () -> Long = ::currentEpochMillis,
    private val connectTimeoutMs: Long = YnisonApi.TIMEOUT_MS,
    private val redirectFetcher: (suspend (cleanToken: String, profile: YnisonDeviceProfile) -> YnisonRedirectResponse)? = null,
) : YnisonSocketConnector {

    constructor(
        clientFactory: (pingIntervalMs: Long) -> HttpClient = { HttpClientFactory.createWebSocketClient(it) },
        protectionGuard: ApiProtectionGuard? = null,
        clock: () -> Long = ::currentEpochMillis,
        connectTimeoutMs: Long = YnisonApi.TIMEOUT_MS,
    ) : this(
        clientFactory = clientFactory,
        protectionGuard = protectionGuard,
        clock = clock,
        connectTimeoutMs = connectTimeoutMs,
        redirectFetcher = null,
    )

    override suspend fun connect(token: String, profile: YnisonDeviceProfile): ConnectedYnisonSocket {
        if (protectionGuard?.isBlocked(RequestClass.Catalog) == true) {
            throw IllegalStateException("ynison: blocked by ApiProtectionGuard")
        }
        val cleanToken = token.trim().removePrefix("OAuth ").trim()
        require(cleanToken.isNotEmpty()) { "ynison: empty auth token" }

        val redirect = redirectFetcher?.invoke(cleanToken, profile) ?: fetchRedirect(cleanToken, profile)
        require(YnisonApi.isValidYnisonHost(redirect.host)) { "ynison: invalid redirect host" }

        val pingIntervalMs = redirect.keepAliveParams.keepAliveTimeSeconds.coerceAtLeast(1) * 1_000L
        val stateClient = clientFactory(pingIntervalMs)
        val stateUrl = "wss://${redirect.host}/ynison_state.v2.YnisonStateService/PutYnisonState"
        val protocolHeader = YnisonV2Codec.encodeHandshakeProtocol(profile, redirect = redirect)
        val session = try {
            withTimeout(connectTimeoutMs) {
                stateClient.webSocketSession(stateUrl) {
                    header(HttpHeaders.SecWebSocketProtocol, protocolHeader)
                    header(HttpHeaders.Origin, YNISON_ORIGIN)
                    header(HttpHeaders.Authorization, "OAuth $cleanToken")
                }
            }
        } catch (t: Throwable) {
            runCatching { stateClient.close() }
            throw t
        }

        val connection = KtorYnisonSocketConnection(
            client = stateClient,
            session = session,
        )
        return ConnectedYnisonSocket(
            connection = connection,
            redirect = redirect,
            keepAliveParams = redirect.keepAliveParams,
        )
    }

    private suspend fun fetchRedirect(
        cleanToken: String,
        profile: YnisonDeviceProfile,
    ): YnisonRedirectResponse {
        val redirectClient = clientFactory(0L)
        try {
            val protocolHeader = YnisonV2Codec.encodeHandshakeProtocol(profile, redirect = null)
            val ws = withTimeout(connectTimeoutMs) {
                redirectClient.webSocketSession(YnisonApi.REDIRECT_URL) {
                    header(HttpHeaders.SecWebSocketProtocol, protocolHeader)
                    header(HttpHeaders.Origin, YNISON_ORIGIN)
                    header(HttpHeaders.Authorization, "OAuth $cleanToken")
                }
            }
            val payload = try {
                withTimeout(connectTimeoutMs) {
                    var text: String? = null
                    for (frame in ws.incoming) {
                        when (frame) {
                            is Frame.Text -> {
                                text = frame.readText()
                                break
                            }
                            is Frame.Close -> error("ynison redirector closed connection")
                            else -> Unit
                        }
                    }
                    text ?: error("ynison redirector closed without payload")
                }
            } finally {
                runCatching { ws.close() }
            }
            return YnisonV2Codec.decodeRedirect(payload)
        } finally {
            runCatching { redirectClient.close() }
        }
    }

    companion object {
        const val YNISON_ORIGIN = "https://music.yandex.ru"
    }
}

private class KtorYnisonSocketConnection(
    private val client: HttpClient,
    private val session: DefaultWebSocketSession,
) : YnisonSocketConnection {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sendMutex = Mutex()
    private val _events = Channel<YnisonV2Event>(Channel.BUFFERED)

    @Volatile
    private var closed = false

    override val events: ReceiveChannel<YnisonV2Event> = _events

    init {
        scope.launch {
            try {
                for (frame in session.incoming) {
                    when (frame) {
                        is Frame.Text -> {
                            val rawText = frame.readText()
                            val event = YnisonV2Codec.decodeEvent(rawText)
                            if (event != null) {
                                _events.send(event)
                            } else {
                                runCatching {
                                    ErrorLogStorage.appendError(
                                        YnisonV2Codec.scrubSensitiveText("ynison v2 undecodable frame: ${rawText.take(240)}"),
                                    )
                                }
                            }
                        }
                        is Frame.Close -> {
                            val closeText = runCatching {
                                val reason = frame.readReason()
                                if (reason != null) "${reason.code}:${reason.message}" else "no_reason"
                            }.getOrDefault("unknown")
                            if (!closed) {
                                runCatching {
                                    ErrorLogStorage.appendError(
                                        YnisonV2Codec.scrubSensitiveText("ynison v2 closed by server: $closeText"),
                                    )
                                }
                            }
                            break
                        }
                        else -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (!closed) {
                    runCatching {
                        ErrorLogStorage.appendError(
                            YnisonV2Codec.scrubSensitiveText("ynison v2 reader error: ${t::class.simpleName}: ${t.message}"),
                        )
                    }
                }
            } finally {
                cleanup()
            }
        }
    }

    override suspend fun send(request: YnisonV2Request) {
        check(!closed) { "ynison socket is closed" }
        val encoded = YnisonV2Codec.encodeRequest(request)
        sendMutex.withLock {
            session.send(Frame.Text(encoded))
        }
    }

    override suspend fun close(reason: String) {
        if (closed) return
        closed = true
        runCatching {
            session.close(CloseReason(CloseReason.Codes.NORMAL, reason.take(120)))
        }
        cleanup()
    }

    private fun cleanup() {
        closed = true
        _events.close()
        runCatching { client.close() }
        scope.cancel()
    }
}

// ---------- Reconnect Policy ----------

enum class YnisonStopReason {
    DEVICE_DISPLACED,
    UNAUTHORIZED,
    PROTOCOL_UNSUPPORTED,
}

sealed interface YnisonReconnectDecision {
    data class Retry(val delayMs: Long, val reason: String) : YnisonReconnectDecision
    data class Stop(val reason: YnisonStopReason) : YnisonReconnectDecision
    data class ContinueWithoutReconnect(val reason: String) : YnisonReconnectDecision
}

class YnisonReconnectPolicy(
    private val protectionGuard: ApiProtectionGuard? = null,
    private val safeModeProvider: () -> Boolean = { false },
    private val clock: () -> Long = ::currentEpochMillis,
    private val jitterProvider: () -> Long = { Random.nextLong(0L, MAX_JITTER_MS + 1L) },
) {
    private var attempt: Int = 0
    private var connectedAtMs: Long = 0L
    private var lastRebalanceAtMs: Long = 0L
    private var goAwayUntilMs: Long = 0L
    private var unauthorizedStopped: Boolean = false

    val isUnauthorizedStopped: Boolean
        get() = unauthorizedStopped

    fun onConnected(nowMs: Long = clock()) {
        connectedAtMs = nowMs
    }

    fun checkStabilityReset(nowMs: Long = clock()): Boolean {
        if (connectedAtMs > 0L && nowMs - connectedAtMs >= STABILITY_RESET_MS) {
            attempt = 0
            return true
        }
        return false
    }

    fun onTokenChanged() {
        unauthorizedStopped = false
        attempt = 0
    }

    fun reset() {
        attempt = 0
        connectedAtMs = 0L
        lastRebalanceAtMs = 0L
        goAwayUntilMs = 0L
        unauthorizedStopped = false
    }

    fun onServerError(
        error: YnisonServerError,
        nowMs: Long = clock(),
    ): YnisonReconnectDecision {
        checkStabilityReset(nowMs)

        if (error.isActiveDeviceV1FallbackRequired) {
            return YnisonReconnectDecision.ContinueWithoutReconnect("active_device_uses_v1")
        }
        if (error.isDeviceDisplaced) {
            connectedAtMs = 0L
            return YnisonReconnectDecision.Stop(YnisonStopReason.DEVICE_DISPLACED)
        }
        if (error.isUnauthorized) {
            connectedAtMs = 0L
            unauthorizedStopped = true
            return YnisonReconnectDecision.Stop(YnisonStopReason.UNAUTHORIZED)
        }
        if (error.isProtocolUnsupported) {
            connectedAtMs = 0L
            return YnisonReconnectDecision.Stop(YnisonStopReason.PROTOCOL_UNSUPPORTED)
        }

        if (error.goAwaySeconds > 0L) {
            goAwayUntilMs = maxOf(goAwayUntilMs, nowMs + error.goAwaySeconds * 1_000L)
        }

        connectedAtMs = 0L

        if (error.isRebalance) {
            val repeatedWithinWindow = lastRebalanceAtMs > 0L && (nowMs - lastRebalanceAtMs) < REBALANCE_WINDOW_MS
            lastRebalanceAtMs = nowMs
            if (!repeatedWithinWindow) {
                val enforcedDelay = enforceFloorDelays(0L, nowMs)
                return YnisonReconnectDecision.Retry(delayMs = enforcedDelay, reason = "rebalance")
            }
        }

        return nextBackoffDecision(
            serverBackoffMillis = error.backoffMillis,
            nowMs = nowMs,
            reason = if (error.isRebalance) "rebalance_repeated" else "server_error",
        )
    }

    fun onDisconnect(nowMs: Long = clock()): YnisonReconnectDecision {
        if (unauthorizedStopped) {
            return YnisonReconnectDecision.Stop(YnisonStopReason.UNAUTHORIZED)
        }
        checkStabilityReset(nowMs)
        connectedAtMs = 0L
        return nextBackoffDecision(
            serverBackoffMillis = emptyList(),
            nowMs = nowMs,
            reason = "disconnect",
        )
    }

    private fun nextBackoffDecision(
        serverBackoffMillis: List<Long>,
        nowMs: Long,
        reason: String,
    ): YnisonReconnectDecision.Retry {
        val ladder = when {
            serverBackoffMillis.isNotEmpty() -> serverBackoffMillis.map { it.coerceAtLeast(0L) }
            safeModeProvider() -> SAFE_MODE_LADDER
            else -> DEFAULT_LADDER
        }
        val idx = attempt.coerceAtMost(ladder.lastIndex)
        attempt += 1
        val base = ladder[idx]
        val jitter = if (base > 0L) jitterProvider().coerceIn(0L, MAX_JITTER_MS) else 0L
        val delayMs = enforceFloorDelays(base + jitter, nowMs)
        return YnisonReconnectDecision.Retry(delayMs = delayMs, reason = reason)
    }

    private fun enforceFloorDelays(candidateMs: Long, nowMs: Long): Long {
        var result = candidateMs.coerceAtLeast(0L)
        if (goAwayUntilMs > nowMs) {
            result = maxOf(result, goAwayUntilMs - nowMs)
        }
        if (protectionGuard?.isBlocked(RequestClass.Catalog) == true) {
            val blockedUntil = protectionGuard.state.value.blockedUntilEpochMs
            val guardRemaining = (blockedUntil - nowMs).coerceAtLeast(0L)
            result = maxOf(result, if (guardRemaining > 0L) guardRemaining else SAFE_MODE_LADDER.last())
        }
        return result
    }

    companion object {
        val DEFAULT_LADDER = listOf(0L, 1_000L, 5_000L, 30_000L)
        val SAFE_MODE_LADDER = listOf(1_000L, 5_000L, 15_000L, 60_000L)
        const val STABILITY_RESET_MS = 30_000L
        const val REBALANCE_WINDOW_MS = 60_000L
        const val MAX_JITTER_MS = 250L
    }
}
