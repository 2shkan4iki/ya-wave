package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.Headers
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class StreamingDownloadTest {
    @Test
    fun unknownAndIncorrectLengthsKeepAllBytesAndProgress() = runBlocking {
        val payload = ByteArray(40 * 1024 + 11) { (it % 251).toByte() }
        for (declaredLength in listOf(null, 1L, payload.size.toLong(), 0L)) {
            val client = HttpClient(MockEngine {
                respond(payload, headers = declaredLength?.let {
                    headersOf(HttpHeaders.ContentLength, it.toString())
                } ?: Headers.Empty)
            })
            val api = YaMusicApi(client = client)
            try {
                var reportedTotal = 0L
                val result = api.fetchBytesStreaming("https://cdn.example.com/track.mp3") { count, total, _ ->
                    assertTrue(count > 0)
                    assertEquals(reportedTotal + count, total)
                    reportedTotal = total
                }.getOrThrow()
                assertTrue(payload.contentEquals(result), "Wrong result with Content-Length=$declaredLength")
                assertEquals(payload.size.toLong(), reportedTotal)
            } finally {
                api.close()
            }
        }
    }

    @Test
    fun truncatedOrOversizedDeclaredLengthFailsWithoutOom() = runBlocking {
        val payload = ByteArray(40 * 1024 + 11) { (it % 251).toByte() }
        for (declaredLength in listOf(payload.size + 1024L, Long.MAX_VALUE)) {
            val client = HttpClient(MockEngine {
                respond(payload, headers = headersOf(HttpHeaders.ContentLength, declaredLength.toString()))
            })
            val api = YaMusicApi(client = client)
            try {
                val res = api.fetchBytesStreaming("https://cdn.example.com/track.mp3")
                assertTrue(res.isFailure, "Expected failure for truncated stream with Content-Length=$declaredLength")
                assertTrue(res.exceptionOrNull() is IllegalStateException)
            } finally {
                api.close()
            }
        }
    }

    @Test
    fun cancellationFromProgressIsPropagated() = runBlocking {
        val payload = ByteArray(40 * 1024)
        val api = YaMusicApi(client = HttpClient(MockEngine {
            respond(payload, headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()))
        }))
        try {
            assertFailsWith<CancellationException> {
                api.fetchBytesStreaming("https://cdn.example.com/track.mp3") { _, _, _ ->
                    throw CancellationException("Download cancelled")
                }
            }
            Unit
        } finally {
            api.close()
        }
    }
}
