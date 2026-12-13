package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ResumableDownloadTest {
    @AfterTest
    fun tearDown() {
        FckCensorService.enabled = false
        FckCensorService.resetCacheForTest()
    }

    @Test
    fun replacementUrlsFlipOrderAfterReportMirrorFailure() {
        FckCensorService.enabled = true
        FckCensorService.setCatalogForTest(
            FckCensorService.Catalog(
                remoteAudio = mapOf(
                    "3264" to "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/3264.mp3",
                    "9001" to "https://external.example.com/audio/9001.mp3",
                ),
            ),
            useMirror = true,
        )

        assertTrue(FckCensorService.isMirrorPreferred())
        assertEquals(
            listOf(
                "https://censor.kajitsy.xyz/tracks/3264.mp3",
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/3264.mp3",
            ),
            FckCensorService.replacementUrls("3264"),
        )
        assertEquals(
            "https://censor.kajitsy.xyz/tracks/3264.mp3",
            FckCensorService.replacementUrl("3264"),
        )
        assertEquals(
            listOf("https://external.example.com/audio/9001.mp3"),
            FckCensorService.replacementUrls("9001"),
        )

        FckCensorService.reportMirrorFailure()
        assertFalse(FckCensorService.isMirrorPreferred())
        assertEquals(
            listOf(
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/3264.mp3",
                "https://censor.kajitsy.xyz/tracks/3264.mp3",
            ),
            FckCensorService.replacementUrls("3264"),
        )
        assertEquals(
            "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
            FckCensorService.replacementUrl("3264"),
        )
    }

    @Test
    fun fetchBytesStreamingResumesTruncatedStreamWithRangeHeader() = runTest {
        val payload = ByteArray(100_000) { (it % 251).toByte() }
        val split1 = 35_000
        val split2 = 75_000
        val seenRanges = mutableListOf<String?>()

        val client = HttpClient(
            MockEngine { request ->
                assertEquals("identity", request.headers[HttpHeaders.AcceptEncoding])
                val range = request.headers[HttpHeaders.Range]
                seenRanges += range
                when (range) {
                    null -> respond(
                        content = payload.copyOfRange(0, split1),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()),
                    )
                    "bytes=$split1-" -> respond(
                        content = payload.copyOfRange(split1, split2),
                        status = HttpStatusCode.PartialContent,
                        headers = headersOf(
                            HttpHeaders.ContentLength to listOf((split2 - split1).toString()),
                            HttpHeaders.ContentRange to listOf("bytes $split1-${payload.size - 1}/${payload.size}"),
                        ),
                    )
                    "bytes=$split2-" -> respond(
                        content = payload.copyOfRange(split2, payload.size),
                        status = HttpStatusCode.PartialContent,
                        headers = headersOf(
                            HttpHeaders.ContentLength to listOf((payload.size - split2).toString()),
                            HttpHeaders.ContentRange to listOf("bytes $split2-${payload.size - 1}/${payload.size}"),
                        ),
                    )
                    else -> error("Unexpected Range header: $range")
                }
            },
        )
        val api = YaMusicApi(client = client)
        try {
            val result = api.fetchBytesStreaming("https://cdn.example.com/track.mp3").getOrThrow()
            assertContentEquals(payload, result)
            assertEquals(listOf(null, "bytes=$split1-", "bytes=$split2-"), seenRanges)
        } finally {
            api.close()
        }
    }

    @Test
    fun fetchBytesStreamingWithFallbackFailsOverAndReportsMirrorFailure() = runTest {
        FckCensorService.resetCacheForTest()
        assertTrue(FckCensorService.isMirrorPreferred())

        val payload = ByteArray(60_000) { (it % 199).toByte() }
        val requestedUrls = mutableListOf<String>()

        val client = HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                requestedUrls += url
                if (url.startsWith(FckCensorService.KAJITSY_MIRROR_ORIGIN)) {
                    respond("bad gateway", HttpStatusCode.BadGateway)
                } else {
                    respond(
                        content = payload,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()),
                    )
                }
            },
        )
        val api = YaMusicApi(client = client)
        try {
            val urls = listOf(
                "https://censor.kajitsy.xyz/tracks/3264.mp3",
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/3264.mp3",
            )
            val result = api.fetchBytesStreamingWithFallback(urls).getOrThrow()
            assertContentEquals(payload, result)
            assertEquals(
                listOf(
                    "https://censor.kajitsy.xyz/tracks/3264.mp3",
                    "https://censor.kajitsy.xyz/tracks/3264.mp3",
                    "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
                ),
                requestedUrls,
            )
            assertFalse(FckCensorService.isMirrorPreferred())
        } finally {
            api.close()
        }
    }

    @Test
    fun fetchBytesStreamingWithFallbackResumesPartialDownloadOnFallbackMirror() = runTest {
        FckCensorService.resetCacheForTest()
        val payload = ByteArray(70_000) { (it % 173).toByte() }
        val split = 25_000
        val calls = mutableListOf<Pair<String, String?>>()

        val client = HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                val range = request.headers[HttpHeaders.Range]
                calls += url to range
                if (url.startsWith(FckCensorService.KAJITSY_MIRROR_ORIGIN)) {
                    if (range == null) {
                        respond(
                            content = payload.copyOfRange(0, split),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()),
                        )
                    } else {
                        respond("stream canceled", HttpStatusCode.BadGateway)
                    }
                } else {
                    assertEquals("bytes=$split-", range)
                    respond(
                        content = payload.copyOfRange(split, payload.size),
                        status = HttpStatusCode.PartialContent,
                        headers = headersOf(
                            HttpHeaders.ContentLength to listOf((payload.size - split).toString()),
                            HttpHeaders.ContentRange to listOf("bytes $split-${payload.size - 1}/${payload.size}"),
                        ),
                    )
                }
            },
        )
        val api = YaMusicApi(client = client)
        try {
            val urls = listOf(
                "https://censor.kajitsy.xyz/tracks/3264.mp3",
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
            )
            val result = api.fetchBytesStreamingWithFallback(urls).getOrThrow()
            assertContentEquals(payload, result)
            assertEquals(
                listOf(
                    "https://censor.kajitsy.xyz/tracks/3264.mp3" to null,
                    "https://censor.kajitsy.xyz/tracks/3264.mp3" to "bytes=$split-",
                    "https://censor.kajitsy.xyz/tracks/3264.mp3" to "bytes=$split-",
                    "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3" to "bytes=$split-",
                ),
                calls,
            )
            assertFalse(FckCensorService.isMirrorPreferred())
        } finally {
            api.close()
        }
    }
}
