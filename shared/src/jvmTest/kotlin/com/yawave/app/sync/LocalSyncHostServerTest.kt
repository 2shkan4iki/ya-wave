package com.yawave.app.sync

import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.guest.LocalTrackFetcher
import com.yawave.app.sync.guest.SyncTempCache
import com.yawave.app.sync.guest.SyncTrackAuthException
import com.yawave.app.sync.guest.SyncTrackDownloadException
import com.yawave.app.sync.host.LocalSyncHostServer
import com.yawave.app.sync.host.SessionTokenValidator
import com.yawave.app.sync.host.audioContentTypeForExtension
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.LocalWebSocketRoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import com.yawave.app.sync.transport.extractFailureReason
import com.yawave.app.sync.transport.formatInitialConnectFailure
import com.yawave.app.sync.transport.isLocalLanCoverUrl
import com.yawave.app.sync.transport.isLocalLanHost
import com.yawave.app.sync.transport.isLoopbackHost
import com.yawave.app.sync.transport.isPrivateOrLinkLocalIpv4
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class LocalSyncHostServerTest {

    private class FixedClock(private var currentMs: Long = 1_000L) : SyncClock {
        override fun nowMs(): Long = currentMs
        override fun nowNanos(): Long = currentMs * 1_000_000L
        fun advanceBy(deltaMs: Long) {
            currentMs += deltaMs
        }
    }

    private fun deterministicBytes(size: Int): ByteArray =
        ByteArray(size) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }

    @Test
    fun healthRangeAuthFetchAndWebSocketRoundTrip() = runBlocking {
        val tempFile = Files.createTempFile("sync-host-test-", ".mp3")
        val payload = deterministicBytes(64 * 1024)
        Files.write(tempFile, payload)

        val sessionId = "test-session-${System.nanoTime()}"
        val clock = FixedClock(5_000L)
        val server = LocalSyncHostServer(clock = clock)
        val httpClient = HttpClient()
        val fetcher = LocalTrackFetcher()

        try {
            val endpoint = server.start(port = 0, hostIp = "127.0.0.1")
            assertTrue(endpoint.port > 0, "Expected dynamically assigned ephemeral port")

            val healthResp = httpClient.get("http://127.0.0.1:${endpoint.port}/sync/health")
            assertEquals(HttpStatusCode.OK, healthResp.status)
            assertEquals("ok", healthResp.bodyAsText())

            val transferPath = server.registerTrackForTransfer(
                trackId = "track-64k",
                filePath = tempFile.toAbsolutePath().toString(),
                contentType = audioContentTypeForExtension("mp3"),
            )

            // 1. Missing token and wrong token -> 401 Unauthorized
            val noTokenResp = httpClient.get("http://127.0.0.1:${endpoint.port}/sync/track/track-64k")
            assertEquals(HttpStatusCode.Unauthorized, noTokenResp.status)

            val wrongTokenResp = httpClient.get("http://127.0.0.1:${endpoint.port}/sync/track/track-64k?token=deadbeef")
            assertEquals(HttpStatusCode.Unauthorized, wrongTokenResp.status)

            // 2. Range request -> 206 Partial Content, matching slice and Content-Range header
            val rangeResp = httpClient.get("http://127.0.0.1:${endpoint.port}$transferPath") {
                header(HttpHeaders.Range, "bytes=1024-2047")
            }
            assertEquals(HttpStatusCode.PartialContent, rangeResp.status)
            val contentRange = rangeResp.headers[HttpHeaders.ContentRange]
            assertNotNull(contentRange)
            assertTrue(contentRange.startsWith("bytes 1024-2047/65536"), "Unexpected Content-Range: $contentRange")
            val rangeBytes = rangeResp.bodyAsBytes()
            assertEquals(1024, rangeBytes.size)
            assertContentEquals(payload.copyOfRange(1024, 2048), rangeBytes)

            // 3a. LocalTrackFetcher rejects 401 cleanly
            assertFailsWith<SyncTrackAuthException> {
                fetcher.fetchTrack(
                    hostIp = endpoint.hostIp,
                    port = endpoint.port,
                    transferPath = "/sync/track/track-64k?token=wrongtoken",
                    sessionId = sessionId,
                    trackId = "track-64k-bad",
                    extension = "mp3",
                )
            }

            // 3b. LocalTrackFetcher downloads the full 64 KB file into SyncTempCache
            val progressEvents = mutableListOf<Float>()
            val downloadedPath = fetcher.fetchTrack(
                hostIp = endpoint.hostIp,
                port = endpoint.port,
                transferPath = transferPath,
                sessionId = sessionId,
                trackId = "track-64k",
                extension = "mp3",
                expectedSizeBytes = payload.size.toLong(),
                onProgress = { progressEvents += it },
            )
            assertTrue(SyncTempCache.exists(downloadedPath))
            assertEquals(payload.size.toLong(), SyncTempCache.fileSize(downloadedPath))
            assertEquals(1f, progressEvents.lastOrNull())
            val downloadedBytes = Files.readAllBytes(java.nio.file.Paths.get(downloadedPath))
            assertContentEquals(payload, downloadedBytes)

            // 3c. Resume path: write partial prefix and resume remaining bytes via Range
            val resumedPath = SyncTempCache.createSessionTrackPath(sessionId, "track-resumed", "mp3")
            SyncTempCache.writeChunk(resumedPath, 0L, payload.copyOfRange(0, 4096), 4096)
            val fetchedResumedPath = fetcher.fetchTrack(
                hostIp = endpoint.hostIp,
                port = endpoint.port,
                transferPath = transferPath,
                sessionId = sessionId,
                trackId = "track-resumed",
                extension = "mp3",
                expectedSizeBytes = payload.size.toLong(),
            )
            assertEquals(resumedPath, fetchedResumedPath)
            assertContentEquals(payload, Files.readAllBytes(java.nio.file.Paths.get(fetchedResumedPath)))

            // 4. HostInProcessRoomTransport <-> LocalWebSocketRoomTransport WS exchange
            val hostTransport = server.asRoomTransport()
            val guestTransport = LocalWebSocketRoomTransport(
                hostIp = endpoint.hostIp,
                port = endpoint.port,
                sessionToken = endpoint.sessionToken,
                wsPath = endpoint.wsPath,
                clock = clock,
            )

            hostTransport.start()
            guestTransport.start()

            withTimeout(5_000L) {
                val hostConnected = hostTransport.connectionState
                    .filterIsInstance<TransportConnectionState.Connected>()
                    .first { it.peerCount == 1 }
                assertEquals(1, hostConnected.peerCount)
            }

            val hostGotPing = CompletableDeferred<Pair<String, SyncMessage.Ping>>()
            val hostGotReady = CompletableDeferred<SyncMessage.Ready>()
            val hostCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                hostTransport.incoming.collect { env ->
                    when (val msg = env.message) {
                        is SyncMessage.Ping -> hostGotPing.complete(env.senderPeerId to msg)
                        is SyncMessage.Ready -> hostGotReady.complete(msg)
                        else -> Unit
                    }
                }
            }

            val guestGotPong = CompletableDeferred<SyncMessage.Pong>()
            val guestGotLoad = CompletableDeferred<SyncMessage.LoadTrack>()
            val guestCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                guestTransport.incoming.collect { env ->
                    when (val msg = env.message) {
                        is SyncMessage.Pong -> guestGotPong.complete(msg)
                        is SyncMessage.LoadTrack -> guestGotLoad.complete(msg)
                        else -> Unit
                    }
                }
            }

            try {
                // Guest -> Host PING, Host -> Guest PONG
                guestTransport.send(SyncMessage.Ping(seq = 1L, clientSendMonoMs = 1_234L))
                val (senderPeerId, ping) = withTimeout(5_000L) { hostGotPing.await() }
                assertEquals(1L, ping.seq)
                assertEquals(1_234L, ping.clientSendMonoMs)

                clock.advanceBy(5L)
                hostTransport.send(
                    SyncMessage.Pong(
                        seq = ping.seq,
                        clientSendMonoMs = ping.clientSendMonoMs,
                        hostRecvMonoMs = 5_000L,
                        hostSendMonoMs = clock.nowMs(),
                    ),
                    targetPeerId = senderPeerId,
                )
                val pong = withTimeout(5_000L) { guestGotPong.await() }
                assertEquals(1L, pong.seq)
                assertEquals(1_234L, pong.clientSendMonoMs)
                assertEquals(5_005L, pong.hostSendMonoMs)

                // Host -> Guest LOAD_TRACK, Guest -> Host READY
                val loadTrack = SyncMessage.LoadTrack(
                    seq = 2L,
                    commandId = "cmd-load-1",
                    trackId = "track-64k",
                    title = "Test Track",
                    artists = "Test Artist",
                    durationMs = 180_000L,
                    fileSizeBytes = payload.size.toLong(),
                    audioExtension = "mp3",
                    transferPath = transferPath,
                )
                hostTransport.send(loadTrack)
                val receivedLoad = withTimeout(5_000L) { guestGotLoad.await() }
                assertEquals("cmd-load-1", receivedLoad.commandId)
                assertEquals(transferPath, receivedLoad.transferPath)

                guestTransport.send(
                    SyncMessage.Ready(
                        seq = 3L,
                        commandId = receivedLoad.commandId,
                        peerId = senderPeerId,
                        trackId = receivedLoad.trackId,
                        source = TrackReadySource.DOWNLOADED_FROM_HOST,
                        bufferedPositionMs = 0L,
                    ),
                )
                val receivedReady = withTimeout(5_000L) { hostGotReady.await() }
                assertEquals("cmd-load-1", receivedReady.commandId)
                assertEquals(TrackReadySource.DOWNLOADED_FROM_HOST, receivedReady.source)
            } finally {
                hostCollector.cancel()
                guestCollector.cancel()
                guestTransport.stop()
                hostTransport.stop()
            }
        } finally {
            fetcher.close()
            httpClient.close()
            SyncTempCache.clearSession(sessionId)
            server.stop()
            Files.deleteIfExists(tempFile)
        }
    }

    @Test
    fun coverEndpointValidatesTokenAndServesPngAndJpegWithCacheHeaders() = runBlocking {
        val pngFile = Files.createTempFile("sync-cover-png-", ".img")
        val jpgFile = Files.createTempFile("sync-cover-jpg-", ".img")
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02)
        val jpgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x11, 0x22)
        Files.write(pngFile, pngBytes)
        Files.write(jpgFile, jpgBytes)

        val resolverMap = mapOf("resolved-jpg" to jpgFile.toAbsolutePath().toString())
        val server = LocalSyncHostServer(
            clock = FixedClock(1_000L),
            coverFileResolver = { trackId -> resolverMap[trackId] },
        )
        val httpClient = HttpClient()

        try {
            val endpoint = server.start(port = 0, hostIp = "127.0.0.1")
            server.registerCoverForTransfer("registered-png", pngFile.toAbsolutePath().toString())

            // Missing or wrong token -> 401
            val missingTokenResp = httpClient.get("http://127.0.0.1:${endpoint.port}/covers/registered-png")
            assertEquals(HttpStatusCode.Unauthorized, missingTokenResp.status)

            val wrongTokenResp = httpClient.get("http://127.0.0.1:${endpoint.port}/covers/registered-png?token=wrong")
            assertEquals(HttpStatusCode.Unauthorized, wrongTokenResp.status)

            // Unknown trackId with valid token -> 404
            val notFoundResp = httpClient.get(
                "http://127.0.0.1:${endpoint.port}/covers/does-not-exist?token=${endpoint.sessionToken}",
            )
            assertEquals(HttpStatusCode.NotFound, notFoundResp.status)

            // Registered PNG via ?token=
            val pngResp = httpClient.get(
                "http://127.0.0.1:${endpoint.port}/covers/registered-png?token=${endpoint.sessionToken}",
            )
            assertEquals(HttpStatusCode.OK, pngResp.status)
            assertEquals(ContentType.Image.PNG, pngResp.contentType()?.withoutParameters())
            assertEquals("private, max-age=3600", pngResp.headers[HttpHeaders.CacheControl])
            assertContentEquals(pngBytes, pngResp.bodyAsBytes())

            // Resolver JPEG via X-Sync-Token header
            val jpgResp = httpClient.get("http://127.0.0.1:${endpoint.port}/covers/resolved-jpg") {
                header("X-Sync-Token", endpoint.sessionToken)
            }
            assertEquals(HttpStatusCode.OK, jpgResp.status)
            assertEquals(ContentType.Image.JPEG, jpgResp.contentType()?.withoutParameters())
            assertEquals("private, max-age=3600", jpgResp.headers[HttpHeaders.CacheControl])
            assertContentEquals(jpgBytes, jpgResp.bodyAsBytes())
        } finally {
            httpClient.close()
            server.stop()
            Files.deleteIfExists(pngFile)
            Files.deleteIfExists(jpgFile)
        }
    }

    @Test
    fun lanClientsBypassSystemHttpProxy() = runBlocking {
        val prevProxyHost = System.getProperty("http.proxyHost")
        val prevProxyPort = System.getProperty("http.proxyPort")
        val prevNonProxyHosts = System.getProperty("http.nonProxyHosts")

        var tempFile: java.nio.file.Path? = null
        val sessionId = "test-proxy-bypass-${System.nanoTime()}"
        val clock = FixedClock(2_000L)
        val server = LocalSyncHostServer(clock = clock)
        val fetcher = LocalTrackFetcher()
        val hostTransport = server.asRoomTransport()
        var guestTransport: LocalWebSocketRoomTransport? = null

        try {
            val closedSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val closedProxyPort = closedSocket.localPort
            closedSocket.close()

            System.setProperty("http.proxyHost", "127.0.0.1")
            System.setProperty("http.proxyPort", closedProxyPort.toString())
            System.setProperty("http.nonProxyHosts", "")

            val file = Files.createTempFile("sync-proxy-bypass-", ".mp3").also { tempFile = it }
            val payload = deterministicBytes(16 * 1024)
            Files.write(file, payload)

            val endpoint = server.start(port = 0, hostIp = "127.0.0.1")
            val transferPath = server.registerTrackForTransfer(
                trackId = "track-proxy-bypass",
                filePath = file.toAbsolutePath().toString(),
                contentType = audioContentTypeForExtension("mp3"),
            )

            hostTransport.start()
            val guest = LocalWebSocketRoomTransport(
                hostIp = endpoint.hostIp,
                port = endpoint.port,
                sessionToken = endpoint.sessionToken,
                wsPath = endpoint.wsPath,
                clock = clock,
            ).also { guestTransport = it }

            guest.start()
            assertTrue(
                guest.connectionState.value is TransportConnectionState.Connected,
                "Expected WebSocket transport to connect bypassing system proxy",
            )

            val hostGotPing = CompletableDeferred<Pair<String, SyncMessage.Ping>>()
            val guestGotPong = CompletableDeferred<SyncMessage.Pong>()
            val hostCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                hostTransport.incoming.collect { env ->
                    val ping = env.message as? SyncMessage.Ping ?: return@collect
                    hostGotPing.complete(env.senderPeerId to ping)
                }
            }
            val guestCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                guest.incoming.collect { env ->
                    val pong = env.message as? SyncMessage.Pong ?: return@collect
                    guestGotPong.complete(pong)
                }
            }
            try {
                guest.send(SyncMessage.Ping(seq = 10L, clientSendMonoMs = 999L))
                val (peerId, ping) = withTimeout(5_000L) { hostGotPing.await() }
                hostTransport.send(
                    SyncMessage.Pong(
                        seq = ping.seq,
                        clientSendMonoMs = ping.clientSendMonoMs,
                        hostRecvMonoMs = 2_000L,
                        hostSendMonoMs = 2_001L,
                    ),
                    targetPeerId = peerId,
                )
                val pong = withTimeout(5_000L) { guestGotPong.await() }
                assertEquals(10L, pong.seq)
            } finally {
                hostCollector.cancel()
                guestCollector.cancel()
            }

            val downloadedPath = fetcher.fetchTrack(
                hostIp = endpoint.hostIp,
                port = endpoint.port,
                transferPath = transferPath,
                sessionId = sessionId,
                trackId = "track-proxy-bypass",
                extension = "mp3",
                expectedSizeBytes = payload.size.toLong(),
            )
            assertContentEquals(payload, Files.readAllBytes(java.nio.file.Paths.get(downloadedPath)))
        } finally {
            guestTransport?.stop()
            hostTransport.stop()
            fetcher.close()
            SyncTempCache.clearSession(sessionId)
            server.stop()
            tempFile?.let { Files.deleteIfExists(it) }
            restoreSystemProperty("http.proxyHost", prevProxyHost)
            restoreSystemProperty("http.proxyPort", prevProxyPort)
            restoreSystemProperty("http.nonProxyHosts", prevNonProxyHosts)
        }
    }

    @Test
    fun webSocketFailureDiagnosticsClassifyRefusedUnreachableAndTimeout() {
        val cause = ConnectException("connect failed: ECONNREFUSED (Connection refused)")
        val outer = ConnectException("Failed to connect to /172.20.10.1:41731").apply {
            initCause(cause)
        }
        val reason = extractFailureReason(outer)
        assertTrue(reason.contains("Failed to connect to /172.20.10.1:41731"), reason)
        assertTrue(reason.contains("ECONNREFUSED"), reason)

        val refusedMessage = formatInitialConnectFailure("172.20.10.1", 41731, reason)
        assertTrue(refusedMessage.contains("отклонил подключение"), refusedMessage)
        assertFalse(refusedMessage.contains("фаервол"), refusedMessage)

        val timeoutMessage = formatInitialConnectFailure(
            "192.168.1.50",
            41731,
            "Failed to connect to /192.168.1.50:41731: connect timed out",
        )
        assertTrue(timeoutMessage.contains("Нет ответа от хоста 192.168.1.50:41731"), timeoutMessage)
        assertTrue(timeoutMessage.contains("комната открыта на хосте"), timeoutMessage)

        val unreachableMessage = formatInitialConnectFailure(
            "172.20.10.1",
            41731,
            "connect failed: ENETUNREACH (Network is unreachable)",
        )
        assertTrue(unreachableMessage.contains("Нет маршрута к хосту 172.20.10.1:41731"), unreachableMessage)
    }

    @Test
    fun lanHostAndCoverUrlHelpersMatchExpectedAddresses() {
        assertTrue(isPrivateOrLinkLocalIpv4("10.0.0.1"))
        assertTrue(isPrivateOrLinkLocalIpv4("172.16.0.1"))
        assertTrue(isPrivateOrLinkLocalIpv4("172.20.10.1"))
        assertTrue(isPrivateOrLinkLocalIpv4("172.31.255.254"))
        assertTrue(isPrivateOrLinkLocalIpv4("192.168.1.42"))
        assertTrue(isPrivateOrLinkLocalIpv4("169.254.12.34"))
        assertFalse(isPrivateOrLinkLocalIpv4("172.15.0.1"))
        assertFalse(isPrivateOrLinkLocalIpv4("172.32.0.1"))
        assertFalse(isPrivateOrLinkLocalIpv4("8.8.8.8"))
        assertFalse(isPrivateOrLinkLocalIpv4("127.0.0.1"))
        assertFalse(isPrivateOrLinkLocalIpv4("192.168.1.256"))
        assertFalse(isPrivateOrLinkLocalIpv4("10.0.0"))

        assertTrue(isLoopbackHost("localhost"))
        assertTrue(isLoopbackHost("127.0.0.1"))
        assertTrue(isLoopbackHost("127.1.2.3"))
        assertTrue(isLoopbackHost("::1"))
        assertTrue(isLoopbackHost("[::1]"))
        assertFalse(isLoopbackHost("127.0.0.256"))
        assertFalse(isLoopbackHost("192.168.0.1"))

        assertTrue(isLocalLanHost("172.20.10.1"))
        assertTrue(isLocalLanHost("127.0.0.1"))
        assertTrue(isLocalLanHost("my-mac.local"))
        assertTrue(isLocalLanHost("fe80::1"))
        assertTrue(isLocalLanHost("[fe80::1%en0]"))
        assertTrue(isLocalLanHost("fd12:3456:789a::1"))
        assertTrue(isLocalLanHost("[fc00::1]"))
        assertFalse(isLocalLanHost("avatars.yandex.net"))
        assertFalse(isLocalLanHost(".local"))
        assertFalse(isLocalLanHost("2001:db8::1"))

        assertTrue(isLocalLanCoverUrl("http://172.20.10.1:41731/covers/123?token=abc"))
        assertTrue(isLocalLanCoverUrl("http://[::1]:41731/covers/123"))
        assertTrue(isLocalLanCoverUrl("http://host.local:41731/covers/123"))
        assertFalse(isLocalLanCoverUrl("https://avatars.yandex.net/get-music-content/1/2/200x200"))
        assertFalse(isLocalLanCoverUrl("https://172.20.10.1:41731/covers/123"))
        assertFalse(isLocalLanCoverUrl("http://172.20.10.1:41731/sync/track/123"))
        assertFalse(isLocalLanCoverUrl("http://avatars.yandex.net/covers/123"))
    }

    @Test
    fun trackEndpointReturnsUniform401AndCoverEndpointRejectsOversizedFile() = runBlocking {
        val oversizedCover = Files.createTempFile("yawave-oversized-cover-", ".jpg")
        val largeBytes = ByteArray((LocalSyncHostServer.MAX_COVER_SIZE_BYTES + 1024L).toInt())
        Files.write(oversizedCover, largeBytes)

        val server = LocalSyncHostServer(clock = FixedClock(1_000L))
        val httpClient = HttpClient()
        try {
            val endpoint = server.start(port = 0, hostIp = "127.0.0.1")
            server.registerCoverForTransfer("big-cover", oversizedCover.toAbsolutePath().toString())

            // SEC-23: unknown track with dummy token returns 401 (no 404 existence oracle)
            val unknownTrackResp = httpClient.get("http://127.0.0.1:${endpoint.port}/sync/track/no-such-track") {
                header("X-Sync-Token", "dummy-token")
            }
            assertEquals(HttpStatusCode.Unauthorized, unknownTrackResp.status)

            // SEC-13: cover larger than 4 MB is rejected with 413 Payload Too Large
            val oversizedCoverResp = httpClient.get("http://127.0.0.1:${endpoint.port}/covers/big-cover") {
                header("X-Sync-Token", endpoint.sessionToken)
            }
            assertEquals(HttpStatusCode.PayloadTooLarge, oversizedCoverResp.status)
        } finally {
            httpClient.close()
            server.stop()
            Files.deleteIfExists(oversizedCover)
        }
    }

    @Test
    fun localTrackFetcherEnforcesLanHostTransferPathAndSizeLimit(): Unit = runBlocking {
        val tempFile = Files.createTempFile("yawave-cap-track-", ".mp3")
        val payload = ByteArray(16 * 1024) { idx -> (idx % 251).toByte() }
        Files.write(tempFile, payload)

        val server = LocalSyncHostServer(clock = FixedClock(1_000L))
        val fetcher = LocalTrackFetcher()
        val sessionId = "sec-guard-test-${System.nanoTime()}"
        try {
            val endpoint = server.start(port = 0, hostIp = "127.0.0.1")
            val transferPath = server.registerTrackForTransfer(
                trackId = "track-cap",
                filePath = tempFile.toAbsolutePath().toString(),
                contentType = "audio/mpeg",
            )

            // SEC-15: non-LAN host rejected
            assertFailsWith<SyncTrackDownloadException> {
                fetcher.fetchTrack(
                    hostIp = "8.8.8.8",
                    port = endpoint.port,
                    transferPath = transferPath,
                    sessionId = sessionId,
                    trackId = "track-cap",
                    extension = "mp3",
                )
            }

            // SEC-15: invalid transferPath patterns rejected
            val badPaths = listOf(
                "/covers/123",
                "/sync/track/../etc/passwd",
                "/sync/track/foo@evil.com",
                "/sync/track/foo\\bar",
                "/sync/track/foo bar",
            )
            for (bad in badPaths) {
                assertFailsWith<SyncTrackDownloadException>("Expected rejection for path: $bad") {
                    fetcher.fetchTrack(
                        hostIp = "127.0.0.1",
                        port = endpoint.port,
                        transferPath = bad,
                        sessionId = sessionId,
                        trackId = "track-cap",
                        extension = "mp3",
                    )
                }
            }

            // SEC-9: payload exceeding expectedSizeBytes aborts and deletes partial file
            val targetPath = SyncTempCache.createSessionTrackPath(sessionId, "track-overrun", "mp3")
            assertFailsWith<SyncTrackDownloadException> {
                fetcher.fetchTrack(
                    hostIp = "127.0.0.1",
                    port = endpoint.port,
                    transferPath = transferPath,
                    sessionId = sessionId,
                    trackId = "track-overrun",
                    extension = "mp3",
                    expectedSizeBytes = 1024L,
                )
            }
            assertFalse(SyncTempCache.exists(targetPath), "Partial file must be deleted when download exceeds size limit")

            // SEC-9: expectedSizeBytes exceeding MAX_TRACK_DOWNLOAD_BYTES rejected before download
            assertFailsWith<SyncTrackDownloadException> {
                fetcher.fetchTrack(
                    hostIp = "127.0.0.1",
                    port = endpoint.port,
                    transferPath = transferPath,
                    sessionId = sessionId,
                    trackId = "track-too-big",
                    extension = "mp3",
                    expectedSizeBytes = LocalTrackFetcher.MAX_TRACK_DOWNLOAD_BYTES + 1L,
                )
            }
            Unit
        } finally {
            fetcher.close()
            server.stop()
            SyncTempCache.clearSession(sessionId)
            Files.deleteIfExists(tempFile)
        }
    }

    @Test
    fun pinAuthEndpointValidatesPinHeadersBodySizeAndRateLimits() = runBlocking {
        // SessionTokenValidator PIN helpers
        val generatedPins = (0 until 20).map { SessionTokenValidator.generatePin() }
        for (pin in generatedPins) {
            assertEquals(SessionTokenValidator.DEFAULT_PIN_LENGTH, pin.length)
            assertTrue(pin.all { it in '0'..'9' }, "Generated PIN must contain digits only: $pin")
        }
        assertEquals("007419", SessionTokenValidator.normalizePin("007 419"))
        assertEquals("007 419", SessionTokenValidator.formatPinForDisplay("007419"))
        assertEquals("007 419", SessionTokenValidator.formatPinForDisplay("007-419"))
        assertEquals("1234", SessionTokenValidator.formatPinForDisplay("12-34"))

        val clock = FixedClock(10_000L)
        val server = LocalSyncHostServer(clock = clock)
        val httpClient = HttpClient()
        try {
            val endpoint = server.start(port = 0, hostIp = "127.0.0.1")
            assertEquals(SessionTokenValidator.DEFAULT_PIN_LENGTH, endpoint.joinPin.length)
            assertTrue(endpoint.joinPin.all { it in '0'..'9' })
            val authUrl = "http://127.0.0.1:${endpoint.port}${LocalSyncHostServer.PIN_AUTH_PATH}"

            // Valid PIN via JSON body -> 200, Cache-Control: no-store, returns sessionToken
            val jsonResp = httpClient.post(authUrl) {
                contentType(ContentType.Application.Json)
                setBody("""{"pin":"${SessionTokenValidator.formatPinForDisplay(endpoint.joinPin)}"}""")
            }
            assertEquals(HttpStatusCode.OK, jsonResp.status)
            assertEquals("no-store", jsonResp.headers[HttpHeaders.CacheControl])
            val jsonBody = jsonResp.bodyAsText()
            assertTrue(jsonBody.contains(endpoint.sessionToken), "Expected sessionToken in JSON response: $jsonBody")

            // Returned token works on authenticated endpoint (/covers returns 404 instead of 401 when token is valid)
            val coverCheck = httpClient.get("http://127.0.0.1:${endpoint.port}/covers/missing") {
                header("X-Sync-Token", endpoint.sessionToken)
            }
            assertEquals(HttpStatusCode.NotFound, coverCheck.status)

            // Valid PIN via X-Sync-Pin header -> 200 + token
            val headerResp = httpClient.post(authUrl) {
                header("X-Sync-Pin", endpoint.joinPin)
            }
            assertEquals(HttpStatusCode.OK, headerResp.status)
            assertEquals("no-store", headerResp.headers[HttpHeaders.CacheControl])
            assertTrue(headerResp.bodyAsText().contains(endpoint.sessionToken))

            // Oversized body (>256 bytes) -> 413 PayloadTooLarge
            val oversizedBody = """{"pin":"${"1".repeat(LocalSyncHostServer.MAX_PIN_REQUEST_BODY_BYTES + 16)}"}"""
            val largeResp = httpClient.post(authUrl) {
                contentType(ContentType.Application.Json)
                setBody(oversizedBody)
            }
            assertEquals(HttpStatusCode.PayloadTooLarge, largeResp.status)
            assertEquals("no-store", largeResp.headers[HttpHeaders.CacheControl])

            // Brute-force lockout: 4 wrong attempts -> 401, 5th -> 429 with Retry-After
            val wrongPin = if (endpoint.joinPin == "000000") "999999" else "000000"
            repeat(LocalSyncHostServer.MAX_PIN_FAILURES_PER_HOST - 1) { attempt ->
                val failResp = httpClient.post(authUrl) {
                    contentType(ContentType.Application.Json)
                    setBody("""{"pin":"$wrongPin"}""")
                }
                assertEquals(HttpStatusCode.Unauthorized, failResp.status, "Attempt ${attempt + 1} should return 401")
                assertEquals("no-store", failResp.headers[HttpHeaders.CacheControl])
            }
            val lockoutResp = httpClient.post(authUrl) {
                contentType(ContentType.Application.Json)
                setBody("""{"pin":"$wrongPin"}""")
            }
            assertEquals(HttpStatusCode.TooManyRequests, lockoutResp.status)
            assertEquals("no-store", lockoutResp.headers[HttpHeaders.CacheControl])
            assertTrue((lockoutResp.headers[HttpHeaders.RetryAfter]?.toIntOrNull() ?: 0) >= 1)

            // Correct PIN during lockout still returns 429
            val duringLockout = httpClient.post(authUrl) {
                contentType(ContentType.Application.Json)
                setBody("""{"pin":"${endpoint.joinPin}"}""")
            }
            assertEquals(HttpStatusCode.TooManyRequests, duringLockout.status)

            // After advancing clock by PIN_LOCKOUT_WINDOW_MS, correct PIN succeeds with 200
            clock.advanceBy(LocalSyncHostServer.PIN_LOCKOUT_WINDOW_MS)
            val afterLockout = httpClient.post(authUrl) {
                contentType(ContentType.Application.Json)
                setBody("""{"pin":"${endpoint.joinPin}"}""")
            }
            assertEquals(HttpStatusCode.OK, afterLockout.status)
            assertTrue(afterLockout.bodyAsText().contains(endpoint.sessionToken))
        } finally {
            httpClient.close()
            server.stop()
        }
    }

    @Test
    fun pinAuthHandlesNegativeAndZeroMonotonicClockAndRejectsEmptyJoinPin() = runBlocking {
        for (startMs in listOf(-10_000L, 0L)) {
            val clock = FixedClock(startMs)
            val server = LocalSyncHostServer(clock = clock)
            val httpClient = HttpClient()
            try {
                val endpoint = server.start(port = 0, hostIp = "127.0.0.1", joinPin = "123456")
                val authUrl = "http://127.0.0.1:${endpoint.port}${LocalSyncHostServer.PIN_AUTH_PATH}"

                // Initial valid request must NOT be falsely locked out when nowMs <= 0
                val okResp = httpClient.post(authUrl) {
                    contentType(ContentType.Application.Json)
                    setBody("""{"pin":"123456"}""")
                }
                assertEquals(HttpStatusCode.OK, okResp.status, "Expected 200 at clock=$startMs")

                // Trigger lockout with 5 invalid attempts
                repeat(LocalSyncHostServer.MAX_PIN_FAILURES_PER_HOST - 1) {
                    val failResp = httpClient.post(authUrl) {
                        contentType(ContentType.Application.Json)
                        setBody("""{"pin":"000000"}""")
                    }
                    assertEquals(HttpStatusCode.Unauthorized, failResp.status, "Expected 401 at clock=$startMs")
                }
                val lockoutResp = httpClient.post(authUrl) {
                    contentType(ContentType.Application.Json)
                    setBody("""{"pin":"000000"}""")
                }
                assertEquals(HttpStatusCode.TooManyRequests, lockoutResp.status, "Expected 429 at clock=$startMs")

                // Recovery after lockout window elapses
                clock.advanceBy(LocalSyncHostServer.PIN_LOCKOUT_WINDOW_MS)
                val recoveredResp = httpClient.post(authUrl) {
                    contentType(ContentType.Application.Json)
                    setBody("""{"pin":"123456"}""")
                }
                assertEquals(HttpStatusCode.OK, recoveredResp.status, "Expected recovery 200 after clock=$startMs")
            } finally {
                httpClient.close()
                server.stop()
            }
        }

        // Empty joinPin must reject empty/any PIN with 401
        val emptyPinServer = LocalSyncHostServer(clock = FixedClock(1_000L))
        val httpClient = HttpClient()
        try {
            val endpoint = emptyPinServer.start(port = 0, hostIp = "127.0.0.1", joinPin = "")
            val authUrl = "http://127.0.0.1:${endpoint.port}${LocalSyncHostServer.PIN_AUTH_PATH}"
            val resp = httpClient.post(authUrl) {
                contentType(ContentType.Application.Json)
                setBody("""{"pin":""}""")
            }
            assertEquals(HttpStatusCode.Unauthorized, resp.status)
        } finally {
            httpClient.close()
            emptyPinServer.stop()
        }
    }

    private fun restoreSystemProperty(key: String, value: String?) {
        if (value == null) {
            System.clearProperty(key)
        } else {
            System.setProperty(key, value)
        }
    }
}
