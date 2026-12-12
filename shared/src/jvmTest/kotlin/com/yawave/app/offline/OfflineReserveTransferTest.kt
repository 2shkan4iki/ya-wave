package com.yawave.app.offline

import com.yawave.app.network.DownloadSpeedLimiter
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class OfflineReserveTransferTest {
    private class Staging(private val cancelWrite: Boolean = false) : OfflineReserveStagingFile {
        private val file = Files.createTempFile("reserve-test-", ".part")
        private val output = Files.newOutputStream(file)
        override val path: String = file.toString()
        var largestWrite = 0
        var deleted = false
        var closed = false
        override suspend fun append(bytes: ByteArray, length: Int) {
            if (cancelWrite) throw CancellationException("stop")
            largestWrite = maxOf(largestWrite, length)
            output.write(bytes, 0, length)
        }
        override suspend fun close() { if (!closed) { output.close(); closed = true } }
        override suspend fun delete() { Files.deleteIfExists(file); deleted = true }
    }

    private fun api(audio: ByteArray, declaredSize: Int = audio.size): YaMusicApi {
        val client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/get-file-info" -> respond(
                    """{"result":{"downloadInfo":{"trackId":"one","codec":"flac-mp4","url":"https://audio.example/one.flac"}}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "/one.flac" -> {
                    assertEquals("identity", request.headers[HttpHeaders.AcceptEncoding])
                    assertEquals(null, request.headers[HttpHeaders.Authorization])
                    respond(audio, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, declaredSize.toString()))
                }
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        })
        return YaMusicApi(client = client).apply { quality = 0; offlineMode = false }
    }

    @Test
    fun streamsBoundedChunksIntoCompleteAccountScopedStaging() = runTest {
        val audio = ByteArray(200_000) { (it % 127).toByte() }.also { "fLaC".encodeToByteArray().copyInto(it) }
        val api = api(audio)
        val staging = Staging()
        try {
            val result = downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging })
            assertContentEquals(audio, Files.readAllBytes(Path.of(result.stagedFilePath)))
            assertEquals(audio.size.toLong(), result.meta.sizeBytes)
            assertEquals("42", result.meta.accountUid)
            assertEquals(setOf(OfflineTrackOwner.AutoWave), result.meta.owners)
            assertTrue(result.meta.fileName.endsWith(".flac"))
            assertTrue(staging.largestWrite <= 32 * 1024)
            assertTrue(staging.closed)
            assertTrue(!staging.deleted, "Coordinator owns completed staging publication and disposal")
        } finally { staging.delete(); api.client.close() }
    }

    @Test
    fun rejectsIncompleteBodyAndDeletesItsStaging() = runTest {
        val api = api(ByteArray(10), declaredSize = 30)
        val staging = Staging()
        try {
            assertFailsWith<IllegalStateException> {
                downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging })
            }
            assertTrue(staging.deleted)
            assertTrue(staging.closed)
        } finally { staging.delete(); api.client.close() }
    }

    @Test
    fun cancellationDeletesPartialStaging() = runTest {
        val api = api(ByteArray(10))
        val staging = Staging(cancelWrite = true)
        try {
            assertFailsWith<CancellationException> {
                downloadOfflineReserveTrack(api, "42", Track(id = "one", title = "One"), OfflineTrackOwner.AutoWave, { 0 }, DownloadSpeedLimiter(), {}, { staging })
            }
            assertTrue(staging.deleted)
            assertTrue(staging.closed)
        } finally { staging.delete(); api.client.close() }
    }
}
