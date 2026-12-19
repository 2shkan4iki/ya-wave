package com.yawave.app.sync

import com.yawave.app.sync.clock.SyncClock
import com.yawave.app.sync.guest.LocalTrackFetcher
import com.yawave.app.sync.guest.SyncTempCache
import com.yawave.app.sync.guest.SyncTrackAuthException
import com.yawave.app.sync.host.LocalSyncHostServer
import com.yawave.app.sync.host.audioContentTypeForExtension
import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.TrackReadySource
import com.yawave.app.sync.transport.LocalWebSocketRoomTransport
import com.yawave.app.sync.transport.TransportConnectionState
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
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
            val hostCollector = launch {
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
            val guestCollector = launch {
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
}
