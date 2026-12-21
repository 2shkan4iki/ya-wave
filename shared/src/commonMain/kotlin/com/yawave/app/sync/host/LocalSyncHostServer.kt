package com.yawave.app.sync.host

import com.yawave.app.network.offlineIoDispatcher
import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.clock.SystemMonotonicSyncClock
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
import com.yawave.app.sync.transport.IncomingSyncEnvelope
import com.yawave.app.sync.transport.RoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.TransportKind
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodeURLPathPart
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class HostServerEndpoint(
    val hostIp: String,
    val port: Int,
    val sessionToken: String,
    val wsPath: String = "/sync/ws",
)

@OptIn(ExperimentalAtomicApi::class)
class LocalSyncHostServer(
    private val clock: SyncClock = SystemMonotonicSyncClock,
    private val coverFileResolver: ((trackId: String) -> String?)? = null,
) {
    private data class RegisteredTrack(
        val source: LocalAudioFileSource,
        val downloadToken: String,
    )

    private class RangeAwareFileContent(
        private val fileSource: LocalAudioFileSource,
    ) : OutgoingContent.ReadChannelContent() {
        override val contentLength: Long = fileSource.fileSizeBytes
        override val contentType: ContentType = ContentType.parse(fileSource.contentType)
        override val headers: Headers = Headers.build {
            append(HttpHeaders.AcceptRanges, "bytes")
        }

        override fun readFrom(): ByteReadChannel =
            if (fileSource.fileSizeBytes <= 0L) ByteReadChannel.Empty
            else fileSource.openChannel(0L, fileSource.fileSizeBytes - 1L)

        override fun readFrom(range: LongRange): ByteReadChannel =
            if (range.isEmpty() || fileSource.fileSizeBytes <= 0L) ByteReadChannel.Empty
            else fileSource.openChannel(range.first, range.last)
    }

    private val lifecycleMutex = Mutex()
    private val tracksMutex = Mutex()
    private val coversMutex = Mutex()
    private val peersMutex = Mutex()
    private val peerIdCounter = AtomicLong(1L)

    private val registeredTracks = LinkedHashMap<String, RegisteredTrack>()
    private val registeredCovers = LinkedHashMap<String, String>()
    private val peers = LinkedHashMap<String, DefaultWebSocketServerSession>()

    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var activeEndpoint: HostServerEndpoint? = null

    private val _connectionState = MutableStateFlow<TransportConnectionState>(TransportConnectionState.Disconnected)
    val connectionState: StateFlow<TransportConnectionState> = _connectionState.asStateFlow()

    private val _incoming = MutableSharedFlow<IncomingSyncEnvelope>(extraBufferCapacity = 256)
    val incoming: Flow<IncomingSyncEnvelope> = _incoming.asSharedFlow()

    val isRunning: Boolean get() = server != null

    val endpoint: HostServerEndpoint? get() = activeEndpoint

    suspend fun start(
        port: Int = 0,
        hostIp: String = "127.0.0.1",
        sessionToken: String = SessionTokenValidator.generateToken(),
    ): HostServerEndpoint = lifecycleMutex.withLock {
        activeEndpoint?.let { return@withLock it }

        _connectionState.value = TransportConnectionState.Connecting

        val engineServer = embeddedServer(
            factory = CIO,
            configure = {
                reuseAddress = true
                connector {
                    host = "0.0.0.0"
                    this.port = port
                }
            },
        ) {
            install(WebSockets) {
                pingPeriod = 15.seconds
                timeout = 60.seconds
            }
            install(PartialContent)

            routing {
                get("/sync/health") {
                    call.respondText("ok", ContentType.Text.Plain, HttpStatusCode.OK)
                }

                get("/sync/track/{trackId}") {
                    val trackId = call.parameters["trackId"]
                    val token = call.request.queryParameters["token"]
                        ?: call.request.headers["X-Sync-Token"]
                    if (trackId.isNullOrBlank()) {
                        call.respond(HttpStatusCode.NotFound, "Missing trackId")
                        return@get
                    }
                    val registered = tracksMutex.withLock { registeredTracks[trackId] }
                    if (registered == null) {
                        if (token.isNullOrBlank()) {
                            call.respond(HttpStatusCode.Unauthorized, "Missing token")
                        } else {
                            call.respond(HttpStatusCode.NotFound, "Track not registered")
                        }
                        return@get
                    }
                    if (!SessionTokenValidator.constantTimeEquals(registered.downloadToken, token)) {
                        call.respond(HttpStatusCode.Unauthorized, "Invalid track token")
                        return@get
                    }
                    call.respond(RangeAwareFileContent(registered.source))
                }

                get("/covers/{trackId}") {
                    val token = call.request.queryParameters["token"]
                        ?: call.request.headers["X-Sync-Token"]
                    val expectedToken = activeEndpoint?.sessionToken ?: sessionToken
                    if (!SessionTokenValidator.constantTimeEquals(expectedToken, token)) {
                        call.respond(HttpStatusCode.Unauthorized, "Invalid or missing token")
                        return@get
                    }
                    val trackId = call.parameters["trackId"]
                    if (trackId.isNullOrBlank()) {
                        call.respond(HttpStatusCode.NotFound, "Missing trackId")
                        return@get
                    }
                    val filePath = coversMutex.withLock { registeredCovers[trackId] }
                        ?: coverFileResolver?.invoke(trackId)
                    if (filePath.isNullOrBlank()) {
                        call.respond(HttpStatusCode.NotFound, "Cover not found")
                        return@get
                    }
                    val source = runCatching {
                        openLocalAudioFileSource(filePath = filePath, contentType = "application/octet-stream")
                    }.getOrNull()
                    if (source == null || source.fileSizeBytes <= 0L) {
                        source?.close()
                        call.respond(HttpStatusCode.NotFound, "Cover not found")
                        return@get
                    }
                    val bytes = try {
                        readCoverBytes(source)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        call.respond(HttpStatusCode.NotFound, "Cover unreadable")
                        return@get
                    } finally {
                        runCatching { source.close() }
                    }
                    if (bytes.isEmpty()) {
                        call.respond(HttpStatusCode.NotFound, "Cover empty")
                        return@get
                    }
                    val isPng = bytes.size >= 4 &&
                        bytes[0] == 0x89.toByte() &&
                        bytes[1] == 0x50.toByte() &&
                        bytes[2] == 0x4E.toByte() &&
                        bytes[3] == 0x47.toByte()
                    val contentType = if (isPng) ContentType.Image.PNG else ContentType.Image.JPEG
                    call.response.headers.append(HttpHeaders.CacheControl, "private, max-age=3600")
                    call.respondBytes(bytes = bytes, contentType = contentType, status = HttpStatusCode.OK)
                }

                webSocket("/sync/ws") {
                    val token = call.request.queryParameters["token"]
                        ?: call.request.headers["X-Sync-Token"]
                    val expectedToken = activeEndpoint?.sessionToken ?: sessionToken
                    if (!SessionTokenValidator.constantTimeEquals(expectedToken, token)) {
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid session token"))
                        return@webSocket
                    }

                    val peerId = "peer-${peerIdCounter.fetchAndAdd(1L)}"
                    peersMutex.withLock {
                        peers[peerId] = this
                        updateConnectedStateLocked()
                    }
                    try {
                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                val decoded = runCatching { SyncProtocolCodec.decode(frame.readText()) }.getOrNull()
                                    ?: continue
                                _incoming.emit(
                                    IncomingSyncEnvelope(
                                        senderPeerId = peerId,
                                        receivedLocalMonoMs = clock.nowMs(),
                                        message = decoded,
                                    ),
                                )
                            }
                        }
                    } finally {
                        withContext(NonCancellable) {
                            peersMutex.withLock {
                                peers.remove(peerId)
                                if (server != null) {
                                    updateConnectedStateLocked()
                                }
                            }
                        }
                    }
                }
            }
        }

        try {
            engineServer.start(wait = false)
            val boundPort = engineServer.engine.resolvedConnectors().first().port
            val resolved = HostServerEndpoint(
                hostIp = hostIp,
                port = boundPort,
                sessionToken = sessionToken,
                wsPath = "/sync/ws",
            )
            server = engineServer
            activeEndpoint = resolved
            peersMutex.withLock {
                updateConnectedStateLocked()
            }
            resolved
        } catch (err: Throwable) {
            runCatching { engineServer.stop(gracePeriodMillis = 100L, timeoutMillis = 500L) }
            _connectionState.value = TransportConnectionState.Failed(
                message = err.message ?: "Failed to start local host server",
                recoverable = true,
            )
            throw err
        }
    }

    suspend fun stop() = lifecycleMutex.withLock {
        val currentServer = server
        server = null
        activeEndpoint = null

        val activePeers = peersMutex.withLock {
            peers.values.toList().also { peers.clear() }
        }
        val activeTracks = tracksMutex.withLock {
            registeredTracks.values.toList().also { registeredTracks.clear() }
        }
        coversMutex.withLock {
            registeredCovers.clear()
        }

        if (currentServer != null || activePeers.isNotEmpty() || activeTracks.isNotEmpty()) {
            val isTestDispatcher =
                currentCoroutineContext()[ContinuationInterceptor]?.toString()?.contains("TestDispatcher") == true
            val closeBlock: suspend CoroutineScope.() -> Unit = {
                if (activePeers.isNotEmpty()) {
                    withTimeoutOrNull(150L) {
                        coroutineScope {
                            for (peer in activePeers) {
                                launch {
                                    runCatching {
                                        peer.close(CloseReason(CloseReason.Codes.GOING_AWAY, "Host server stopped"))
                                    }
                                }
                            }
                        }
                    }
                }
                for (track in activeTracks) {
                    runCatching { track.source.close() }
                }
                if (currentServer != null) {
                    runCatching { currentServer.stop(gracePeriodMillis = 0L, timeoutMillis = 300L) }
                }
            }
            if (isTestDispatcher) {
                coroutineScope(closeBlock)
            } else {
                withContext(offlineIoDispatcher, closeBlock)
            }
        }
        _connectionState.value = TransportConnectionState.Disconnected
    }

    suspend fun registerTrackForTransfer(
        trackId: String,
        filePath: String,
        contentType: String,
    ): String {
        require(trackId.isNotBlank()) { "trackId must not be blank" }
        val source = openLocalAudioFileSource(filePath = filePath, contentType = contentType)
        val downloadToken = SessionTokenValidator.generateToken()
        val previous = tracksMutex.withLock {
            registeredTracks.put(trackId, RegisteredTrack(source = source, downloadToken = downloadToken))
        }
        if (previous != null) {
            runCatching { previous.source.close() }
        }
        return "/sync/track/${trackId.encodeURLPathPart()}?token=$downloadToken"
    }

    suspend fun revokeTrackTransfer(trackId: String) {
        val removed = tracksMutex.withLock { registeredTracks.remove(trackId) }
        if (removed != null) {
            runCatching { removed.source.close() }
        }
    }

    suspend fun registerCoverForTransfer(trackId: String, filePath: String) {
        if (trackId.isBlank() || filePath.isBlank()) return
        coversMutex.withLock {
            registeredCovers[trackId] = filePath
        }
    }

    private suspend fun readCoverBytes(source: LocalAudioFileSource): ByteArray {
        val size = source.fileSizeBytes
        require(size in 1L..MAX_COVER_SIZE_BYTES) { "Unsupported cover size: $size" }
        val out = ByteArray(size.toInt())
        val channel = source.openChannel(0L, size - 1L)
        var offset = 0
        while (offset < out.size) {
            val read = channel.readAvailable(out, offset, out.size - offset)
            if (read < 0) break
            if (read == 0) {
                if (channel.isClosedForRead) break
                continue
            }
            offset += read
        }
        return if (offset == out.size) out else out.copyOf(offset)
    }

    private companion object {
        private const val MAX_COVER_SIZE_BYTES = 16L * 1024L * 1024L
    }

    suspend fun sendToPeers(message: SyncMessage, targetPeerId: String? = null) {
        val payload = SyncProtocolCodec.encode(message)
        val targets = peersMutex.withLock {
            if (targetPeerId != null) {
                listOfNotNull(peers[targetPeerId])
            } else {
                peers.values.toList()
            }
        }
        for (session in targets) {
            runCatching { session.send(Frame.Text(payload)) }
        }
    }

    suspend fun disconnectPeer(peerId: String, reason: String) {
        val session = peersMutex.withLock {
            val removed = peers.remove(peerId)
            if (removed != null && server != null) {
                updateConnectedStateLocked()
            }
            removed
        }
        if (session != null) {
            runCatching {
                session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, reason.take(120)))
            }
        }
    }

    fun asRoomTransport(): RoomTransport = HostInProcessRoomTransport(this)

    private fun updateConnectedStateLocked() {
        _connectionState.value = TransportConnectionState.Connected(
            peerCount = peers.size,
            transportKind = TransportKind.LOCAL_WIFI_WEBSOCKET,
            connectedPeerIds = peers.keys.toSet(),
        )
    }
}

class HostInProcessRoomTransport(
    private val server: LocalSyncHostServer,
) : RoomTransport {
    override val kind: TransportKind = TransportKind.LOCAL_WIFI_WEBSOCKET
    override val connectionState: StateFlow<TransportConnectionState> = server.connectionState
    override val incoming: Flow<IncomingSyncEnvelope> = server.incoming

    override suspend fun start() {
        if (!server.isRunning) {
            server.start()
        }
    }

    override suspend fun send(message: SyncMessage, targetPeerId: String?) {
        server.sendToPeers(message, targetPeerId)
    }

    override suspend fun disconnectPeer(peerId: String, reason: String) {
        server.disconnectPeer(peerId, reason)
    }

    override suspend fun stop() {
        server.stop()
    }
}
