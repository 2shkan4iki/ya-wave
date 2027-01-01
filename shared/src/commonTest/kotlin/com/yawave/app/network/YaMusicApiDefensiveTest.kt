package com.yawave.app.network

import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WAVE_SHADOWBAN_ERR
import com.yawave.app.network.model.WaveSession
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class YaMusicApiDefensiveTest {

    private fun testGuard(initialMs: Long = 1_000_000L): ApiProtectionGuard {
        var now = initialMs
        return ApiProtectionGuard(
            nowMs = { now },
            sleepMs = { now += it },
            jitterMs = { 0L },
        )
    }

    private fun mockApi(
        guard: ApiProtectionGuard = testGuard(),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): YaMusicApi {
        val client = HttpClient(MockEngine(handler))
        return YaMusicApi(
            client = client,
            initialToken = "test_token",
            deviceIdProvider = { "0123456789abcdef0123456789abcdef" },
            lrclib = LrclibApi(client),
            protectionGuard = guard,
        )
    }

    private fun MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        extraHeaders: List<Pair<String, String>> = emptyList(),
    ): HttpResponseData {
        val hdrs = headersOf(
            *buildList {
                add(HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()))
                extraHeaders.forEach { (k, v) -> add(k to listOf(v)) }
            }.toTypedArray(),
        )
        return respond(content = body, status = status, headers = hdrs)
    }

    @Test
    fun fileInfoMakesSingleCallAndThrowsAdSubstituted() = runTest {
        var calls = 0
        val api = mockApi { req ->
            calls++
            assertEquals("/get-file-info", req.url.encodedPath)
            respondJson(
                """{"result":{"downloadInfo":{"trackId":"ad-999","codec":"mp3","url":"https://cdn.yandex.net/ad.mp3"}}}""",
            )
        }
        val err = runCatching { api.fileInfo("track-1", "nq", "mp3") }.exceptionOrNull()
        assertIs<ApiProtectionException.AdSubstituted>(err)
        assertEquals("track-1", err.requestedTrackId)
        assertEquals("ad-999", err.returnedTrackId)
        assertEquals(1, calls)

        // Composite trackId:albumId returned by /get-file-info must match bare requested trackId
        val compositeApi = mockApi { _ ->
            respondJson(
                """{"result":{"downloadInfo":{"trackId":"12345:67890","codec":"mp3","url":"https://cdn.yandex.net/ok.mp3"}}}""",
            )
        }
        val (codec, url) = compositeApi.fileInfo("12345", "nq", "mp3")
        assertEquals("mp3", codec)
        assertEquals("https://cdn.yandex.net/ok.mp3", url)
    }

    @Test
    fun mp3UrlDoesNotCascadeOnProtectionErrors() = runTest {
        data class Case(
            val name: String,
            val status: HttpStatusCode,
            val body: String,
            val contentType: String = ContentType.Application.Json.toString(),
            val expectedType: (Throwable?) -> Boolean,
        )
        val cases = listOf(
            Case("429", HttpStatusCode.TooManyRequests, "{}") { it is ApiProtectionException.RateLimited },
            Case(
                "403 captcha",
                HttpStatusCode.Forbidden,
                """{"error":{"name":"captcha"},"captcha":{"url":"https://yandex.ru/showcaptcha"}}""",
            ) { it is ApiProtectionException.CaptchaRequired },
            Case(
                "403 restricted",
                HttpStatusCode.Forbidden,
                """{"error":{"name":"access-denied","message":"API access restricted"}}""",
            ) { it is ApiProtectionException.AccessRestricted },
        )
        for (case in cases) {
            val paths = mutableListOf<String>()
            val api = mockApi { req ->
                paths.add(req.url.encodedPath)
                respond(
                    content = case.body,
                    status = case.status,
                    headers = headersOf(HttpHeaders.ContentType, case.contentType),
                )
            }
            val err = api.mp3Url("123", quality = 1).exceptionOrNull()
            assertTrue(case.expectedType(err), "Unexpected error for ${case.name}: $err")
            assertEquals(listOf("/get-file-info"), paths, "Cascaded on ${case.name}: $paths")
        }
    }

    @Test
    fun mp3UrlCallsGetFileInfoFirstAndPropagatesAdSubstitutedWithoutLegacyFallback() = runTest {
        val paths = mutableListOf<String>()
        val api = mockApi { req ->
            paths.add(req.url.encodedPath)
            when (req.url.encodedPath) {
                "/get-file-info" -> respondJson(
                    """{"result":{"downloadInfo":{"trackId":"ad-999","codec":"mp3","url":"https://cdn.yandex.net/ad.mp3"}}}""",
                )
                else -> error("must not fall back to ${req.url}")
            }
        }
        val err = api.mp3Url("12345", quality = 0).exceptionOrNull()
        assertIs<ApiProtectionException.AdSubstituted>(err)
        assertEquals("12345", err.requestedTrackId)
        assertEquals("ad-999", err.returnedTrackId)
        assertEquals(listOf("/get-file-info"), paths)

        // Also reject preview=true from /get-file-info without falling back to legacy download-info.
        val previewPaths = mutableListOf<String>()
        val previewApi = mockApi { req ->
            previewPaths.add(req.url.encodedPath)
            respondJson(
                """{"result":{"downloadInfo":{"trackId":"12345","codec":"mp3","preview":true,"url":"https://cdn.yandex.net/preview.mp3"}}}""",
            )
        }
        val previewErr = previewApi.mp3Url("12345", quality = 0).exceptionOrNull()
        assertIs<ApiProtectionException.AdSubstituted>(previewErr)
        assertEquals(listOf("/get-file-info"), previewPaths)
    }

    @Test
    fun streamUrlLegacyThrowsAdSubstitutedOnDownloadInfoUrlTrackIdMismatch() = runTest {
        val paths = mutableListOf<String>()
        val api = mockApi { req ->
            paths.add(req.url.encodedPath)
            when (req.url.encodedPath) {
                "/get-file-info" -> respondJson("{}", HttpStatusCode.NotFound)
                "/tracks/12345/download-info" -> respondJson(
                    """{"result":[{"codec":"mp3","bitrateInKbps":320,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/99999/2?s=abc"}]}""",
                )
                else -> error("must not fetch mismatched storage url: ${req.url}")
            }
        }
        val err = api.mp3Url("12345", quality = 0).exceptionOrNull()
        assertIs<ApiProtectionException.AdSubstituted>(err)
        assertEquals("12345", err.requestedTrackId)
        assertEquals("99999", err.returnedTrackId)
        assertTrue(paths.none { it.startsWith("/download-info/") })

        // Composite trackId:albumId must match the trackId segment before ':' and reject mismatches.
        val compositeApi = mockApi { req ->
            when {
                req.url.encodedPath == "/get-file-info" -> respondJson("{}", HttpStatusCode.NotFound)
                req.url.encodedPath == "/tracks/12345:67890/download-info" -> respondJson(
                    """{"result":[{"codec":"mp3","bitrateInKbps":192,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/12345/2?s=ok"}]}""",
                )
                req.url.toString() == "https://storage.mds.yandex.net/download-info/12345/2?s=ok" -> respond(
                    "<download-info><host>s1.yandex.net</host><path>/a/12345.mp3</path><ts>1</ts><s>sig</s></download-info>",
                    HttpStatusCode.OK,
                )
                else -> error("unexpected request: ${req.url}")
            }
        }
        val ok = compositeApi.mp3Url("12345:67890", quality = 1).getOrThrow()
        assertTrue(ok.url.endsWith("/1/a/12345.mp3"))

        // Composite /download-info/<trackId>:<albumId>/... must also reject mismatched trackId.
        val compositeUrlMismatchApi = mockApi { req ->
            when (req.url.encodedPath) {
                "/get-file-info" -> respondJson("{}", HttpStatusCode.NotFound)
                "/tracks/12345/download-info" -> respondJson(
                    """{"result":[{"codec":"mp3","bitrateInKbps":192,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/99999:67890/2?s=bad"}]}""",
                )
                else -> error("must not fetch mismatched composite storage url: ${req.url}")
            }
        }
        val compositeErr = compositeUrlMismatchApi.mp3Url("12345", quality = 1).exceptionOrNull()
        assertIs<ApiProtectionException.AdSubstituted>(compositeErr)
        assertEquals("12345", compositeErr.requestedTrackId)
        assertEquals("99999", compositeErr.returnedTrackId)
    }

    @Test
    fun pickVariantRejectsPreviewVariants() {
        val api = mockApi { respondJson("{}") }
        val onlyPreview = Json.parseToJsonElement(
            """[
                {"codec":"mp3","bitrateInKbps":320,"preview":true,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/1/1"},
                {"codec":"aac","bitrateInKbps":192,"preview":true,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/1/2"}
            ]""",
        ).jsonArray
        for (q in 0..2) {
            assertNull(api.pickVariant(onlyPreview, q), "Must reject preview-only variants for quality=$q")
        }

        val mixed = Json.parseToJsonElement(
            """[
                {"codec":"mp3","bitrateInKbps":320,"preview":true,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/1/1"},
                {"codec":"mp3","bitrateInKbps":128,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/download-info/1/2"}
            ]""",
        ).jsonArray
        for (q in 0..2) {
            val picked = api.pickVariant(mixed, q)
            assertNotNull(picked)
            assertEquals("128", picked.jsonObject["bitrateInKbps"]?.jsonPrimitive?.content)
            assertFalse(picked.jsonObject["preview"]?.jsonPrimitive?.content == "true")
        }
    }

    @Test
    fun streamUrlDoesNotProbeLosslessOnUnknownOrFree() = runTest {
        for (tier in listOf(SubscriptionTier.Unknown, SubscriptionTier.Free)) {
            val requestedQualities = mutableListOf<String?>()
            val requestedCodecs = mutableListOf<String?>()
            val api = mockApi { req ->
                when {
                    req.url.encodedPath == "/get-file-info" -> {
                        requestedQualities.add(req.url.parameters["quality"])
                        requestedCodecs.add(req.url.parameters["codecs"])
                        respondJson("{}", HttpStatusCode.NotFound)
                    }
                    req.url.encodedPath == "/tracks/100/download-info" -> respondJson(
                        """{"result":[{"codec":"mp3","bitrateInKbps":192,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/info/100"}]}""",
                    )
                    req.url.toString() == "https://storage.mds.yandex.net/info/100" -> respond(
                        "<download-info><host>s1.yandex.net</host><path>/a/100.mp3</path><ts>1</ts><s>sig</s></download-info>",
                        HttpStatusCode.OK,
                    )
                    else -> error("unexpected request: ${req.url}")
                }
            }
            api.setSubscriptionTier(tier)
            assertTrue(api.streamUrl("100", quality = 0).isSuccess)
            assertTrue(requestedQualities.none { it == "lossless" }, "Probed lossless for $tier: $requestedQualities")
            assertTrue(requestedCodecs.none { it?.contains("flac") == true }, "Probed flac for $tier: $requestedCodecs")
            assertTrue(api.flacUrl("100").getOrNull() == null)
        }
    }

    @Test
    fun waveSessionNextAndCloneDoNotFallbackOnProtectionOrShadowban() = runTest {
        val sessions = listOf(WaveSession.Next("s1"), WaveSession.Clone("s1"))
        val scenarios = listOf(
            "429" to Triple(HttpStatusCode.TooManyRequests, "{}", ApiProtectionException.RateLimited::class),
            "403 captcha" to Triple(
                HttpStatusCode.Forbidden,
                """{"captcha":{"url":"https://yandex.ru/showcaptcha"}}""",
                ApiProtectionException.CaptchaRequired::class,
            ),
            "403 restricted" to Triple(
                HttpStatusCode.Forbidden,
                """{"error":{"message":"API access restricted"}}""",
                ApiProtectionException.AccessRestricted::class,
            ),
            "shadowban" to Triple(
                HttpStatusCode.OK,
                """{"result":{"radioSessionId":"s1","batchId":"b1","sequence":[{"track":{"id":"1","title":"Промокод Upgrade"}}]}}""",
                ApiProtectionException.WaveShadowbanned::class,
            ),
        )
        for (session in sessions) {
            for ((label, spec) in scenarios) {
                val (status, body, expectedClass) = spec
                val paths = mutableListOf<String>()
                val api = mockApi { req ->
                    paths.add(req.url.encodedPath)
                    respondJson(body, status)
                }
                val err = api.waveSession(WAVE, session).exceptionOrNull()
                assertTrue(
                    expectedClass.isInstance(err),
                    "$session / $label: expected $expectedClass, got $err",
                )
                assertEquals(1, paths.size, "$session / $label fell through: $paths")
                assertTrue(paths.none { it == "/rotor/session/new" }, "$session / $label called /rotor/session/new")
                if (label == "shadowban") {
                    assertEquals(WAVE_SHADOWBAN_ERR, err?.message)
                    assertTrue(api.protectionGuard.isBlocked(RequestClass.Wave))
                }
            }
        }
    }

    @Test
    fun collectArtistTracksCapsPaginationAtMaxPages() = runTest {
        var calls = 0
        val tracks = collectArtistTracks(maxPages = 3) { page ->
            calls++
            buildJsonObject {
                put(
                    "tracks",
                    JsonArray(
                        List(100) { i ->
                            buildJsonObject {
                                put("id", "${page * 100 + i}")
                                put("title", "Track $page-$i")
                            }
                        },
                    ),
                )
                put("pager", buildJsonObject { put("total", 10_000) })
            }
        }
        assertEquals(3, calls)
        assertEquals(300, tracks.size)
    }

    @Test
    fun fetchStreamToSinkWithFallbackAbortsImmediatelyOn429And403() = runTest {
        for (status in listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.Forbidden)) {
            val urls = mutableListOf<String>()
            val api = mockApi { req ->
                urls.add(req.url.toString())
                respondJson("""{"error":{"message":"blocked"}}""", status)
            }
            val res = api.fetchStreamToSinkWithFallback(
                urls = listOf("https://cdn1.yandex.net/1.mp3", "https://cdn2.yandex.net/2.mp3"),
                onReset = {},
                onWrite = { _, _ -> },
            )
            assertTrue(res.exceptionOrNull() is ApiProtectionException, "Expected protection error for $status")
            assertEquals(listOf("https://cdn1.yandex.net/1.mp3"), urls)
            assertTrue(api.protectionGuard.isBlocked(RequestClass.ManualDownload))
        }
    }

    @Test
    fun lyricsForSkipsYandexOnUnknownAndFree() = runTest {
        for (tier in listOf(SubscriptionTier.Unknown, SubscriptionTier.Free)) {
            val paths = mutableListOf<String>()
            val api = mockApi { req ->
                paths.add(req.url.toString())
                if (req.url.host == "lrclib.net") {
                    respondJson(
                        """{"trackName":"Test","artistName":"Artist","duration":180.0,"syncedLyrics":"[00:01.00] Line"}""",
                    )
                } else {
                    error("unexpected Yandex request: ${req.url}")
                }
            }
            api.setSubscriptionTier(tier)
            val lyrics = api.lyricsFor(
                Track(id = "77", title = "Test", artists = "Artist", durationMs = 180_000L),
            ).getOrThrow()
            assertEquals("LRCLIB", lyrics.source)
            assertTrue(paths.none { it.contains("/tracks/77/lyrics") })
        }
    }

    @Test
    fun html200SmartCaptchaThrowsCaptchaRequiredAndTripsGuard() = runTest {
        var calls = 0
        val api = mockApi { _ ->
            calls++
            respond(
                content = """<html><body><form action="/checkcaptcha">SmartCaptcha</form></body></html>""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
            )
        }
        val err = api.account().exceptionOrNull()
        assertIs<ApiProtectionException.CaptchaRequired>(err)
        assertEquals(1, calls)
        assertTrue(api.protectionGuard.isBlocked(RequestClass.Catalog))
    }

    @Test
    fun executeTextAndPlaysClassifyProtectionStatuses() = runTest {
        val cases = listOf(
            HttpStatusCode.TooManyRequests to ApiProtectionException.RateLimited::class,
            HttpStatusCode.Forbidden to ApiProtectionException.AccessRestricted::class,
        )
        for ((status, expectedClass) in cases) {
            val api = mockApi { _ ->
                respondJson("""{"error":{"message":"blocked"}}""", status)
            }
            val res = api.plays("1", buildJsonObject { put("track-id", "10") })
            val err = res.exceptionOrNull()
            assertTrue(
                expectedClass.isInstance(err),
                "plays() for $status: expected $expectedClass, got $err",
            )
            assertTrue(api.protectionGuard.isBlocked(RequestClass.Wave))
        }
    }

    @Test
    fun fetchStreamToSinkWithFallbackClassifies403SmartCaptchaBodyAsCaptchaRequired() = runTest {
        val api = mockApi { _ ->
            respond(
                content = """<html><body><form action="/checkcaptcha">SmartCaptcha</form></body></html>""",
                status = HttpStatusCode.Forbidden,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
            )
        }
        val res = api.fetchStreamToSinkWithFallback(
            urls = listOf("https://cdn1.yandex.net/1.mp3"),
            onReset = {},
            onWrite = { _, _ -> },
        )
        assertIs<ApiProtectionException.CaptchaRequired>(res.exceptionOrNull())
        assertEquals(ProtectionEventKind.CaptchaRequired, api.protectionGuard.state.value.activeEvent)
        assertTrue(api.protectionGuard.isBlocked(RequestClass.ManualDownload))
    }
}
