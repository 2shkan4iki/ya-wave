package com.yawave.app.network

import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.UploadResult
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WAVE_SHADOWBAN_ERR
import com.yawave.app.network.model.WaveSession
import com.yawave.app.network.model.hasMeaningfulContent
import com.yawave.app.network.model.pic
import com.yawave.app.network.model.picWide
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class YaMusicApiTest {

    private val json = HttpClientFactory.json

    private fun mockApi(
        token: String = "test_oauth_token",
        isAndroid: Boolean = false,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): YaMusicApi {
        val engine = MockEngine(handler)
        val client = HttpClient(engine) {
            install(ContentNegotiation) {
                json(json)
            }
        }
        return YaMusicApi(
            client = client,
            initialToken = token,
            deviceIdProvider = { "0123456789abcdef0123456789abcdef" },
            isAndroid = isAndroid,
            lrclib = LrclibApi(client),
        )
    }

    private fun MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): HttpResponseData = respond(
        content = body,
        status = status,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
    )

    // ---------- Crypto & Signing ----------

    @Test
    fun md5AndSha256MatchRfcVectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", ApiCrypto.md5Hex(""))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", ApiCrypto.md5Hex("abc"))
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ApiCrypto.sha256Hex(""),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ApiCrypto.sha256Hex("abc"),
        )
    }

    @Test
    fun directMp3BuildsExpectedGetMp3Url() {
        val xml = "<download-info><host>s1.storage.yandex.net</host><path>/get-mp3/file.mp3</path><ts>123456</ts><s>secret</s></download-info>"
        val expectedHash = ApiCrypto.md5Hex("${ApiCrypto.MP3_SALT}get-mp3/file.mp3secret")
        assertEquals(
            "https://s1.storage.yandex.net/get-mp3/$expectedHash/123456/get-mp3/file.mp3",
            ApiCrypto.directMp3(xml),
        )
    }

    @Test
    fun isoNowFormatsUtcCorrectly() {
        assertEquals("1970-01-01T00:00:00.000Z", ApiCrypto.isoNow(0L))
        assertEquals("2026-10-29T21:00:00.123Z", ApiCrypto.isoNow(1793307600123L))
    }

    @Test
    fun browserUrlAndTokenAllowedValidation() {
        assertEquals("https://music.yandex.ru/promo", ApiCrypto.browserUrl("https://music.yandex.ru/promo"))
        assertNull(ApiCrypto.browserUrl("http://music.yandex.ru/"))
        assertNull(ApiCrypto.browserUrl("javascript:alert(1)"))
        assertNull(ApiCrypto.browserUrl("https://music.yandex.ru@evil.com/"))
        assertNull(ApiCrypto.browserUrl(""))

        val api = mockApi { respondJson("{}") }
        assertTrue(api.tokenAllowed("https://api.music.yandex.net/account/status"))
        assertTrue(api.tokenAllowed("https://storage.mds.yandex.net/download-info/1"))
        assertFalse(api.tokenAllowed("http://api.music.yandex.net/"))
        assertFalse(api.tokenAllowed("https://evil.com/yandex.net"))
        assertFalse(api.tokenAllowed("https://yandex.net.evil.com/"))
        assertFalse(api.tokenAllowed("https://notyandex.ru/"))

        assertNull(YaMusicApi.normalizeApiProxy("http://evil.example/api"))
        assertNull(YaMusicApi.normalizeApiProxy("http://evil.example:8080/api"))
        assertEquals("https://proxy.example/api", YaMusicApi.normalizeApiProxy("https://proxy.example/api/"))
        assertEquals("http://127.0.0.1:8080/api", YaMusicApi.normalizeApiProxy("http://127.0.0.1:8080/api/"))
        assertEquals("http://localhost:8080/api", YaMusicApi.normalizeApiProxy("http://localhost:8080/api"))
        assertEquals("http://[::1]:8080/api", YaMusicApi.normalizeApiProxy("http://[::1]:8080/api"))

        api.setApiProxy("http://evil.example/api")
        assertFalse(api.bypass451)
        assertFalse(api.tokenAllowed("http://evil.example/api/account/status"))

        api.setApiProxy("https://proxy.example/api")
        assertTrue(api.tokenAllowed("https://proxy.example/api/account/status"))
        assertFalse(api.tokenAllowed("http://proxy.example/api/account/status"))

        api.setApiProxy("http://127.0.0.1:8080/api")
        assertTrue(api.tokenAllowed("http://127.0.0.1:8080/api/account/status"))
        assertFalse(api.tokenAllowed("http://127.0.0.1:9090/api/account/status"))
    }

    @Test
    fun ynisonHostValidationAllowsOnlyYandexHosts() {
        assertTrue(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru"))
        assertTrue(YnisonApi.isValidYnisonHost("YNISON.MUSIC.YANDEX.RU"))
        assertTrue(YnisonApi.isValidYnisonHost("yandex.ru"))
        assertTrue(YnisonApi.isValidYnisonHost("yandex.net"))
        assertTrue(YnisonApi.isValidYnisonHost("s1.music.yandex.net:443"))
        assertTrue(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru:8443"))
        assertTrue(YnisonApi.isValidYnisonHost(" ynison.music.yandex.ru "))

        assertFalse(YnisonApi.isValidYnisonHost(""))
        assertFalse(YnisonApi.isValidYnisonHost("   "))
        assertFalse(YnisonApi.isValidYnisonHost("evil.com"))
        assertFalse(YnisonApi.isValidYnisonHost("yandex.ru.evil.com"))
        assertFalse(YnisonApi.isValidYnisonHost("notyandex.ru"))
        assertFalse(YnisonApi.isValidYnisonHost("yandex.ru@evil.com"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru/path"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru?q=1"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru#frag"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru\\evil"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru:0"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru:65536"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru:abc"))
        assertFalse(YnisonApi.isValidYnisonHost(".yandex.ru"))
        assertFalse(YnisonApi.isValidYnisonHost("a..yandex.ru"))
        assertFalse(YnisonApi.isValidYnisonHost("ynison.music.yandex.ru evil"))
    }

    // ---------- Formatting, Links, Targets, Parsers ----------

    @Test
    fun fmtAndTargetsAndLinksMatchRust() {
        assertEquals("album:5", ApiTarget.album(5))
        assertEquals("artist:7", ApiTarget.artist("7"))
        assertEquals("playlist:10:3", ApiTarget.playlist("10", 3))

        assertEquals("1 трек", Fmt.tracksWord(1))
        assertEquals("3 трека", Fmt.tracksWord(3))
        assertEquals("11 треков", Fmt.tracksWord(11))
        assertEquals("1\u2008964\u2008082 слушателя в месяц", Fmt.listenersWord(1964082))
        assertEquals("45 минут", Fmt.listenTime(2700))
        assertEquals("4 часа", Fmt.listenTime(4 * 3600))
        assertEquals("4,5 часа", Fmt.listenTime(4 * 3600 + 1800))
        assertEquals("2 часа 5 минут", Fmt.hoursMinutes(2 * 3600 + 5 * 60 + 59))
        assertEquals("01:05", Fmt.mmSs(65_400))
    }

    @Test
    fun picAndLrcAndHtmlAndWebTargetMatchRust() {
        assertEquals("https://avatars.yandex.net/a/200x200", pic("avatars.yandex.net/a/%%", 200))
        val promo = "avatars.yandex.net/get-music-feed-promotion/1/a-landing.image/%%"
        assertEquals("https://avatars.yandex.net/get-music-feed-promotion/1/a-landing.image/400x400", pic(promo, 356))
        assertEquals("https://avatars.yandex.net/get-music-feed-promotion/1/a-landing.image/800x800", pic(promo, 445))
        assertEquals("https://avatars.yandex.net/get-music-feed-promotion/1/a-landing.image/m1000x1000", picWide(promo))
        assertEquals("file:///data/user/0/com.yawave.app/files/offline/artwork/a.img", pic("file:///data/user/0/com.yawave.app/files/offline/artwork/a.img", 200))
        assertEquals("file:///data/user/0/com.yawave.app/files/offline/artwork/a.img", pic("file:/data/user/0/com.yawave.app/files/offline/artwork/a.img", 200))

        val lrc = JsonParsers.parseLrc("[00:04.64] Uh, check\n[00:05.99] \n[01:15.26] Are you listening?\n[01:20.00]")
        assertEquals(3, lrc.size)
        assertEquals(5.99f, lrc[0].to)
        assertEquals("", lrc[1].text)
        assertEquals(80.0f, lrc[2].to)

        assertEquals(
            "Гость «А»\nВедущие: Б & В\nСлушайте",
            JsonParsers.plainText("<p>Гость &laquo;А&raquo;</p><p>Ведущие: <b>Б</b> &amp; В<br/>Слушайте</p>"),
        )

        assertEquals("album:5", LandingParser.webTarget("/album?albumId=5&utm=1"))
        assertEquals("playlist:music-blog:2121", LandingParser.webTarget("https://music.yandex.ru/users/music-blog/playlists/2121"))
        assertEquals("shelf", LandingParser.webTarget("/non-music/bookshelf"))
        assertEquals("nm-category:comedy_funny_talks", LandingParser.webTarget("/non-music/category/comedy_funny_talks/albums"))
        assertEquals("tag:autumn", LandingParser.webTarget("/tag/autumn"))
        assertEquals("landing:music_genres", LandingParser.webTarget("/landing/music_genres"))
        assertEquals("Ж", LandingParser.webviewUrl("/webview?url=%D0%96"))
        assertEquals("30 октября", LandingParser.releaseDay("2026-10-29T21:00:00+00:00"))
        assertEquals(Triple("ноя", "13", "пт"), LandingParser.concertDate("2026-11-13T20:00:00+10:00"))
    }

    @Test
    fun ynisonAndSloplessAndClipsAndLrclibHelpers() {
        val state = json.parseToJsonElement(
            """{"player_state":{"status":{"progress_ms":"42000"},"player_queue":{"entity_type":"RADIO","entity_id":"user:onyourwave","current_playable_index":2,"playable_list":[
                {"playable_type":"OTHER","playable_id":"x"},
                {"playable_type":"TRACK","playable_id":"a"},
                {"playable_type":"TRACK","playable_id":"b"}
            ]}}}""",
        )
        val playing = YnisonApi.parseState(state)
        assertNotNull(playing)
        assertEquals("b", playing.trackId())
        assertEquals(1, playing.index)
        assertEquals(42_000L, playing.progressMs)

        val vh = json.parseToJsonElement(
            """{"content":{"streams":[
                {"stream_type":"hls","url":"https://example.com/a.m3u8"},
                {"stream_type":"mp4","height":360,"url":"https://example.com/low.mp4"},
                {"stream_type":"mp4","height":720,"url":"https://example.com/video.mp4"}
            ]}}""",
        )
        assertEquals("https://example.com/video.mp4", ClipsApi.extractMp4FromVh(vh))

        // 1920x1080 landscape MP4 must beat 1280x720 and 1024x576 (short-side scoring)
        val vh1080 = json.parseToJsonElement(
            """{"content":{"streams":[
                {"stream_type":"mp4","width":1024,"height":576,"url":"https://example.com/576p.mp4"},
                {"stream_type":"mp4","width":1280,"height":720,"url":"https://example.com/720p.mp4"},
                {"stream_type":"mp4","width":1920,"height":1080,"url":"https://example.com/1080p.mp4"}
            ]}}""",
        )
        assertEquals("https://example.com/1080p.mp4", ClipsApi.extractMp4FromVh(vh1080))

        // Prefer adaptive HLS over low-res (<720p) MP4
        val vhLowMp4WithHls = json.parseToJsonElement(
            """{"content":{"streams":[
                {"stream_type":"mp4","width":640,"height":360,"url":"https://example.com/360p.mp4"},
                {"stream_type":"hls","url":"https://example.com/master.m3u8"}
            ]}}""",
        )
        assertEquals("https://example.com/master.m3u8", ClipsApi.extractMp4FromVh(vhLowMp4WithHls))

        assertTrue(WaveHelpers.stationLikable("genre:rock"))
        assertTrue(WaveHelpers.stationSharable("genre:rock"))
        assertFalse(WaveHelpers.stationLikable(WAVE))
        assertTrue(WaveHelpers.stationLikable("multivibe:abc") && !WaveHelpers.stationSharable("multivibe:abc"))
    }

    // ---------- HTTP Request Verification via MockEngine ----------

    @Test
    fun autoBypass451RetriesThroughProxy() = runTest {
        val urls = mutableListOf<String>()
        var bypassCallbackCalled = false
        val api = mockApi { req ->
            val u = req.url.toString()
            urls.add(u)
            if (u.startsWith(YaMusicApi.API_BASE)) {
                respondJson("""{"error":{"name":"unavailable"}}""", HttpStatusCode(451, "Unavailable For Legal Reasons"))
            } else {
                assertEquals("OAuth test_oauth_token", req.headers[HttpHeaders.Authorization])
                respondJson("""{"result":{"account":{"uid":42,"login":"user42"},"plus":{"hasPlus":true}}}""")
            }
        }
        api.onAutoBypass451 = { bypassCallbackCalled = true }

        val acc = api.account().getOrThrow()
        assertEquals("42", acc.uid)
        assertEquals("user42", acc.login)
        assertTrue(acc.hasPlus)
        assertTrue(api.bypass451)
        assertTrue(bypassCallbackCalled)
        assertEquals(2, urls.size)
        assertEquals("${YaMusicApi.API_BASE}/account/status", urls[0])
        assertEquals("${YaMusicApi.BYPASS_451_PROXY_URL}/account/status", urls[1])
    }

    @Test
    fun onError451DetectedNotifiesWithoutAutoEnablingBypass() = runTest {
        val urls = mutableListOf<String>()
        var detectedCount = 0
        var autoBypassCalled = false
        val api = mockApi { req ->
            urls.add(req.url.toString())
            respondJson("""{"error":{"name":"unavailable"}}""", HttpStatusCode(451, "Unavailable For Legal Reasons"))
        }
        api.onError451Detected = { detectedCount++ }
        api.onAutoBypass451 = { autoBypassCalled = true }

        val res = api.account()
        assertTrue(res.isFailure)
        assertFalse(api.bypass451)
        assertFalse(autoBypassCalled)
        assertEquals(1, detectedCount)
        assertEquals(listOf("${YaMusicApi.API_BASE}/account/status"), urls)
    }

    @Test
    fun networkErrorDoesNotSilentlyFallbackToSharedProxy() = runTest {
        val urls = mutableListOf<String>()
        var bypassCallbackCalled = false
        val api = mockApi { req ->
            urls.add(req.url.toString())
            throw RuntimeException("connection reset")
        }
        api.onAutoBypass451 = { bypassCallbackCalled = true }

        assertTrue(api.account().isFailure)
        assertFalse(api.bypass451)
        assertFalse(bypassCallbackCalled)
        assertTrue(urls.isNotEmpty())
        assertTrue(urls.all { it.startsWith(YaMusicApi.API_BASE) })
        assertTrue(urls.none { it.startsWith(YaMusicApi.BYPASS_451_PROXY_URL) })
    }

    @Test
    fun deviceHeaderSentForBothPlusAndFree() = runTest {
        val desktopHeaders = mutableListOf<String?>()
        val androidHeaders = mutableListOf<String?>()
        val desktopApi = mockApi(isAndroid = false) { req ->
            desktopHeaders.add(req.headers["X-Yandex-Music-Device"])
            respondJson("""{"result":{}}""")
        }
        desktopApi.setHasPlus(true)
        desktopApi.getRaw("/landing/skeleton/main")
        desktopApi.setHasPlus(false)
        desktopApi.getRaw("/landing/skeleton/main")
        assertEquals(2, desktopHeaders.size)
        assertTrue(desktopHeaders.all { !it.isNullOrBlank() })

        val androidApi = mockApi(isAndroid = true) { req ->
            androidHeaders.add(req.headers["X-Yandex-Music-Device"])
            respondJson("""{"result":{}}""")
        }
        androidApi.setHasPlus(true)
        androidApi.getRaw("/landing/skeleton/main")
        androidApi.setHasPlus(false)
        androidApi.getRaw("/landing/skeleton/main")
        assertEquals(2, androidHeaders.size)
        assertTrue(androidHeaders.all { !it.isNullOrBlank() && it.contains("os=Android") })
    }

    @Test
    fun streamUrlLosslessAndFallbackToDownloadInfo() = runTest {
        val api = mockApi { req ->
            when (req.url.encodedPath) {
                "/get-file-info" -> {
                    assertEquals("raw", req.url.parameters["transports"])
                    assertNotNull(req.url.parameters["sign"])
                    assertFalse(req.url.parameters["sign"]!!.endsWith("="))
                    respondJson(
                        """{"result":{"downloadInfo":{"trackId":"100","codec":"flac-mp4","url":"https://cdn.yandex.net/track.flac"}}}""",
                    )
                }
                else -> respondJson("{}", HttpStatusCode.NotFound)
            }
        }
        api.setHasPlus(true)
        val flac = api.streamUrl("100", quality = 0).getOrThrow()
        assertEquals("FLAC", flac.format)
        assertEquals("https://cdn.yandex.net/track.flac", flac.url)
        assertTrue(flac.expectsFlac())

        // Without Plus (and on Unknown): skips lossless get-file-info, calls non-lossless get-file-info first,
        // and falls back to download-info -> XML -> get-mp3 when get-file-info fails with a non-protection error.
        for (tier in listOf(SubscriptionTier.Unknown, SubscriptionTier.Free)) {
            val fileInfoQualities = mutableListOf<String?>()
            val apiNoPlus = mockApi { req ->
                when {
                    req.url.encodedPath == "/get-file-info" -> {
                        fileInfoQualities.add(req.url.parameters["quality"])
                        assertFalse(req.url.parameters["codecs"].orEmpty().contains("flac"))
                        respondJson("{}", HttpStatusCode.NotFound)
                    }
                    req.url.encodedPath == "/tracks/200/download-info" -> respondJson(
                        """{"result":[{"codec":"mp3","bitrateInKbps":320,"preview":false,"downloadInfoUrl":"https://storage.mds.yandex.net/info/200"}]}""",
                    )
                    req.url.toString() == "https://storage.mds.yandex.net/info/200" -> respond(
                        "<download-info><host>s1.yandex.net</host><path>/a/200.mp3</path><ts>999</ts><s>sig</s></download-info>",
                        HttpStatusCode.OK,
                    )
                    else -> error("unexpected request: ${req.url}")
                }
            }
            apiNoPlus.setSubscriptionTier(tier)
            val mp3 = apiNoPlus.streamUrl("200", quality = 0).getOrThrow()
            assertEquals("MP3 320", mp3.format)
            assertTrue(mp3.url.startsWith("https://s1.yandex.net/get-mp3/"))
            assertTrue(mp3.url.endsWith("/999/a/200.mp3"))
            assertFalse(mp3.expectsFlac())
            assertTrue(fileInfoQualities.isNotEmpty())
            assertTrue(fileInfoQualities.none { it == "lossless" })
        }
    }

    @Test
    fun waveSessionSendsDesktopHeadersAndHandlesShadowban() = runTest {
        var sawLessAiHeader = false
        var sawBody = ""
        val api = mockApi { req ->
            when (req.url.encodedPath) {
                "/rotor/wave/last" -> respondJson("""{"result":{"seeds":["user:onyourwave","settingMoodEnergy:fun"]}}""")
                "/rotor/session/new" -> {
                    assertEquals(HttpMethod.Post, req.method)
                    assertEquals(YaMusicApi.CLIENT, req.headers["X-Yandex-Music-Client"])
                    assertEquals("1", req.headers["X-Yandex-Music-Without-Invocation-Info"])
                    assertNotNull(req.headers["X-Yandex-Music-Device"])
                    sawLessAiHeader = req.headers["X-Yandex-Music-AI-Content-Rate"] == "reduced"
                    sawBody = (req.body as TextContent).text
                    respondJson(
                        """{"result":{"radioSessionId":"sess-1","batchId":"b-1","sequence":[
                            {"liked":true,"track":{"id":"10","title":"Song 1","artists":[{"id":1,"name":"Artist 1"}]}}
                        ]}}""",
                    )
                }
                else -> error("unexpected: ${req.url}")
            }
        }
        api.lessAi = true
        api.allowExplicit = false

        val batch = api.waveSession(WAVE, WaveSession.New).getOrThrow()
        assertTrue(sawLessAiHeader)
        assertTrue(sawBody.contains("settingMoodEnergy:fun"))
        assertTrue(sawBody.contains("\"allowExplicit\":false"))
        assertEquals("sess-1", batch.session)
        assertEquals("b-1", batch.batchId)
        assertEquals(listOf("10"), batch.liked)
        assertEquals("Song 1", batch.tracks.single().title)

        // Shadowban test
        val bannedApi = mockApi { req ->
            when (req.url.encodedPath) {
                "/rotor/wave/last" -> respondJson("""{"result":{}}""")
                "/rotor/session/new" -> respondJson(
                    """{"result":{"radioSessionId":"s2","batchId":"b2","sequence":[{"track":{"id":"1","title":"Промокод Upgrade"}}]}}""",
                )
                else -> respondJson("{}")
            }
        }
        val err = bannedApi.waveSession(WAVE, WaveSession.New).exceptionOrNull()
        assertEquals(WAVE_SHADOWBAN_ERR, err?.message)
    }

    @Test
    fun catalogCollectionHistoryAndLandingRequestsWorkEndToEnd() = runTest {
        val api = mockApi { req ->
            when (req.url.encodedPath) {
                "/search" -> {
                    assertEquals("kino", req.url.parameters["text"])
                    respondJson("""{"result":{"tracks":{"results":[{"id":1,"title":"Группа крови","artists":[{"id":2,"name":"Кино"}]}]}}}""")
                }
                "/albums/50/with-tracks" -> respondJson(
                    """{"result":{"id":50,"title":"Звезда по имени Солнце","year":1989,"volumes":[[{"id":1,"title":"Песня без слов"}]]}}""",
                )
                "/pins" -> respondJson(
                    """{"result":{"pins":[{"type":"album_item","data":{"id":50,"title":"Звезда","albumType":"album"}}]}}""",
                )
                "/pin/album" -> {
                    assertEquals(HttpMethod.Put, req.method)
                    assertEquals("""{"id":50}""", (req.body as TextContent).text)
                    respondJson("{}")
                }
                "/music-history" -> respondJson(
                    """{"historyTabs":[{"date":"2026-12-09","items":[{"context":{"type":"wave","data":{"itemId":{"seeds":["user:onyourwave"]},"fullModel":{"wave":{"title":"Моя волна","header":"Поток"}}}},"tracks":[{"type":"track","data":{"itemId":{"trackId":"7"}}}]}]}]}""",
                )
                "/music-history/items" -> respondJson(
                    """{"items":[{"type":"track","data":{"itemId":{"trackId":"7"},"fullModel":{"id":"7","title":"History Track"}}}]}""",
                )
                "/loader/upload-url" -> respondJson("""{"result":"TOO_MANY_FILES"}""")
                "/landing/skeleton/main" -> respondJson(
                    """{"title":"Главная","blocks":[{"id":"b1","type":"CHART_TRACKS","data":{"title":"Чарт","source":{"uri":"/landing/block/chart"}}}]}""",
                )
                else -> error("unexpected request: ${req.method} ${req.url}")
            }
        }

        val search = api.search("kino").getOrThrow()
        assertEquals("Группа крови", search.tracks.single().title)

        val (album, albumTracks) = api.album("50").getOrThrow()
        assertEquals(1989, album.year)
        assertEquals("Песня без слов", albumTracks.single().title)

        val pins = api.pins().getOrThrow()
        assertEquals("album:50", pins.single().target)
        assertTrue(api.pin("album:50", pin = true).isSuccess)

        val days = api.history().getOrThrow()
        assertEquals("2026-12-09", days.single().date)
        assertEquals("History Track", days.single().groups.single().tracks.single().title)

        val upload = api.uploadTrack("1", "1000", "test.mp3", byteArrayOf(1, 2, 3)).getOrThrow()
        assertEquals(UploadResult.TooManyFiles, upload)

        val sk = api.landingSkeleton("main").getOrThrow()
        assertEquals("Главная", sk.title)
        assertEquals("/landing/block/chart", sk.head.single().uri)
    }

    @Test
    fun lyricsFallsBackToLrclibWhenPlusStubReturned() = runTest {
        val api = mockApi { req ->
            when {
                req.url.encodedPath == "/tracks/77/lyrics" -> respondJson(
                    """{"result":{"downloadUrl":"https://storage.yandex.net/lyrics/77.lrc","major":{"prettyName":"Yandex"}}}""",
                )
                req.url.toString() == "https://storage.yandex.net/lyrics/77.lrc" -> respond(
                    "[00:00.00] Подключите подписку на Плюс, чтобы видеть тексты песен",
                    HttpStatusCode.OK,
                )
                req.url.toString().startsWith("https://lrclib.net/api/get") -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    respondJson(
                        """{"trackName":"Test","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":"[00:01.00] Hello world"}""",
                    )
                }
                else -> error("unexpected: ${req.url}")
            }
        }

        api.setHasPlus(true)
        val lyrics = api.lyricsFor(Track(id = "77", title = "Test", artists = "Artist", durationMs = 180_000L)).getOrThrow()
        assertEquals("LRCLIB", lyrics.source)
        assertEquals("Hello world", lyrics.synced.single().text)
    }

    @Test
    fun lyricsFallsBackToLrclibWhenYandexReturnsPlaceholderAndRejectsPlaceholderFromBoth() = runTest {
        val api = mockApi { req ->
            when {
                req.url.encodedPath == "/tracks/78/lyrics" -> respondJson(
                    """{"result":{"downloadUrl":"https://storage.yandex.net/lyrics/78.lrc","major":{"prettyName":"Yandex"}}}""",
                )
                req.url.toString() == "https://storage.yandex.net/lyrics/78.lrc" -> respond(
                    "[00:00.00] ...",
                    HttpStatusCode.OK,
                )
                req.url.encodedPath == "/tracks/79/lyrics" -> respondJson(
                    """{"result":{"downloadUrl":"https://storage.yandex.net/lyrics/79.lrc","major":{"prettyName":"Yandex"}}}""",
                )
                req.url.toString() == "https://storage.yandex.net/lyrics/79.lrc" -> respond(
                    "[00:00.00] …",
                    HttpStatusCode.OK,
                )
                req.url.encodedPath.endsWith("/get") -> {
                    when (req.url.parameters["track_name"]) {
                        "FallbackTrack" -> respondJson(
                            """{"trackName":"FallbackTrack","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":"[00:01.00] Real LRCLIB line"}""",
                        )
                        "EmptyBothTrack" -> respondJson(
                            """{"trackName":"EmptyBothTrack","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":"[00:00.00] ...","plainLyrics":"..."}""",
                        )
                        else -> respondJson("{}", HttpStatusCode.NotFound)
                    }
                }
                req.url.encodedPath.endsWith("/search") -> respondJson(
                    """[{"trackName":"EmptyBothTrack","artistName":"Artist","duration":180.0,"instrumental":false,"syncedLyrics":"[00:00.00] …","plainLyrics":"---"}]""",
                )
                else -> error("unexpected: ${req.url}")
            }
        }

        api.setHasPlus(true)
        val fallbackLyrics = api.lyricsFor(
            Track(id = "78", title = "FallbackTrack", artists = "Artist", durationMs = 180_000L),
        ).getOrThrow()
        assertEquals("LRCLIB", fallbackLyrics.source)
        assertEquals("Real LRCLIB line", fallbackLyrics.synced.single().text)
        assertTrue(fallbackLyrics.hasMeaningfulContent())

        val emptyLyrics = api.lyricsFor(
            Track(id = "79", title = "EmptyBothTrack", artists = "Artist", durationMs = 180_000L),
        ).getOrThrow()
        assertFalse(emptyLyrics.hasMeaningfulContent())
        assertTrue(emptyLyrics.synced.isEmpty())
        assertTrue(emptyLyrics.text.isEmpty())
    }

    @Test
    fun lrclibKeepsPlainLyricsAndPrefersSyncedSearchResults() = runTest {
        val plainJson = """{"trackName":"Plain","artistName":"Artist","duration":180.0,"plainLyrics":"First line\n\nSecond line"}"""
        val syncedJson = """{"trackName":"Synced","artistName":"Artist","duration":180.0,"syncedLyrics":"[00:01.00] Synced line"}"""
        val unrelatedSyncedJson = """{"trackName":"Other title","artistName":"Other artist","duration":220.0,"syncedLyrics":"[00:01.00] Wrong lyrics"}"""
        var requests = 0
        val api = mockApi { req ->
            requests++
            when {
                req.url.encodedPath.endsWith("/get") -> {
                    if (req.url.parameters["track_name"] == "Plain") {
                        respondJson(plainJson)
                    } else {
                        respondJson("{}", HttpStatusCode.NotFound)
                    }
                }
                req.url.encodedPath.endsWith("/search") -> {
                    when {
                        req.url.parameters["track_name"] == "Synced" -> respondJson("[$plainJson,$syncedJson]")
                        req.url.parameters["track_name"] == "Plain" ||
                            req.url.parameters["q"] == "Artist Plain" -> respondJson("[$unrelatedSyncedJson]")
                        else -> respondJson("[$plainJson]")
                    }
                }
                else -> error("unexpected: ${req.url}")
            }
        }
        api.setHasPlus(false)
        val track = Track(id = "plain", title = "Plain", artists = "Artist", durationMs = 180_000L)

        val plainLyrics = api.lyricsFor(track).getOrThrow()
        assertEquals("LRCLIB", plainLyrics.source)
        assertEquals(listOf("First line", "", "Second line"), plainLyrics.text)
        assertTrue(plainLyrics.synced.isEmpty())
        val searchLyrics = api.lyricsFor(track.copy(id = "search", title = "Search")).getOrThrow()
        assertEquals(plainLyrics, searchLyrics)
        val syncedLyrics = api.lyricsFor(track.copy(id = "synced", title = "Synced")).getOrThrow()
        assertEquals("Synced line", syncedLyrics.synced.single().text)

        val requestsBeforeDisabling = requests
        api.lrclib.enabled = false
        assertEquals(plainLyrics, api.lrclib.fetch(track.id, track.title, track.artists, "", track.durationMs))
        val uncached = track.copy(id = "uncached", title = "Uncached")
        assertNull(api.lrclib.fetch(uncached.id, uncached.title, uncached.artists, "", uncached.durationMs))
        assertTrue(api.lyricsFor(uncached).getOrThrow().text.isEmpty())
        assertEquals(requestsBeforeDisabling, requests)
    }

    @Test
    fun playsProgressSyncAndWaveActionsSendExpectedPayloads() = runTest {
        val seenPaths = mutableListOf<String>()
        val api = mockApi { req ->
            seenPaths.add("${req.method.value} ${req.url.encodedPath}")
            when (req.url.encodedPath) {
                "/plays" -> {
                    assertEquals("99", req.headers["X-Yandex-Music-Multi-Auth-User-Id"])
                    assertNotNull(req.url.parameters["clientNow"])
                    respondJson("{}")
                }
                "/streams/progress/sync" -> respondJson("{}")
                "/wave/v1/shares" -> respondJson("""{"shareId":"abc123"}""")
                "/collection/sync" -> respondJson(
                    """{"values":{"likedWaves":{"values":{"liked":[{"seeds":["mood:calm","activity:run"]}]}}}}""",
                )
                "/collection/v1/waves/like" -> respondJson("{}")
                else -> error("unexpected: ${req.url}")
            }
        }

        assertTrue(api.plays("99", buildJsonObject { put("track-id", "1") }).isSuccess)
        assertTrue(api.progressSync("1", 30, 120).isSuccess)
        assertEquals("https://music.yandex.ru/myvibe/abc123", api.shareWave(listOf("genre:rock")).getOrThrow())
        assertEquals(setOf("activity:run,mood:calm"), api.likedWaves().getOrThrow())
        assertTrue(api.likeWave(listOf("mood:calm", "activity:run"), like = true).isSuccess)
        assertEquals(
            listOf(
                "POST /plays",
                "POST /streams/progress/sync",
                "PUT /wave/v1/shares",
                "POST /collection/sync",
                "POST /collection/v1/waves/like",
            ),
            seenPaths,
        )
    }

    @Test
    fun collectionLikesReturnsEightPlayableTracksWhenSomeUnavailable() = runTest {
        val tracksJson = (1..10).joinToString(",") { i ->
            val available = i != 3
            """{"id":"$i","title":"Track $i","available":$available,"durationMs":180000,"artists":[{"id":"a1","name":"Artist"}]}"""
        }
        val api = mockApi { req ->
            assertEquals("/landing-blocks/collection/playlist-with-likes", req.url.encodedPath)
            assertEquals("16", req.url.parameters["count"])
            respondJson("""{"summary":{"count":42},"tracks":[$tracksJson]}""")
        }
        val (count, tracks) = api.collectionLikes().getOrThrow()
        assertEquals(42L, count)
        assertEquals(8, tracks.size)
        assertFalse(tracks.any { it.id == "3" })
    }

    @Test
    fun accountStatusAndAboutRespectTruthfulHasPlusFalse() = runTest {
        val api = mockApi { req ->
            when (req.url.encodedPath) {
                "/account/about" -> respondJson(
                    """{"result":{"uid":7,"login":"demo","publicName":"Demo","hasPlus":false}}""",
                )
                "/account/status" -> respondJson(
                    """{"result":{"account":{"uid":7,"login":"demo"},"plus":{"hasPlus":false}}}""",
                )
                "/proxy/plus-red-alert/v1/alerts" -> respondJson(
                    """{"alerts":[{"id":"a1","text":"Renew Plus"}]}""",
                )
                else -> error("unexpected: ${req.url}")
            }
        }

        val aboutJson = api.get("/account/about")
        assertEquals("false", aboutJson.toString().substringAfter("\"hasPlus\":").substringBefore(",").substringBefore("}"))

        val acc = api.account().getOrThrow()
        assertFalse(acc.hasPlus)
        assertEquals(SubscriptionTier.Free, api.subscriptionTier)

        val status = api.getAccountStatus("test_oauth_token").getOrThrow()
        assertFalse(status.plus?.hasPlus == true)
        assertEquals(SubscriptionTier.Free, api.subscriptionTier)
        assertTrue(api.hasPlusKnownFalse)

        // Ensure about() can also flip tier truthfully to false when server says so
        api.setHasPlus(true)
        api.about().getOrThrow()
        assertEquals(SubscriptionTier.Free, api.subscriptionTier)

        val alertsRaw = api.getRaw("/proxy/plus-red-alert/v1/alerts")
        assertTrue(alertsRaw.toString().contains("Renew Plus"))
    }

    @Test
    fun defaultDeviceIdIsRandomAndStablePerInstance() {
        val firstClient = HttpClient(MockEngine { respondJson("""{"result":{}}""") })
        val secondClient = HttpClient(MockEngine { respondJson("""{"result":{}}""") })
        val first = YaMusicApi(client = firstClient)
        val second = YaMusicApi(client = secondClient)
        try {
            val id1 = first.deviceId()
            val id1Again = first.deviceId()
            val id2 = second.deviceId()
            assertEquals(32, id1.length)
            assertTrue(id1.all { it in '0'..'9' || it in 'a'..'f' })
            assertEquals(id1, id1Again)
            assertTrue(id2.all { it in '0'..'9' || it in 'a'..'f' })
            assertTrue(id1 != id2)
            assertTrue(first.deviceHeader().contains("device_id=${ApiCrypto.sha256Hex(id1)}"))
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun allYandexRequestsUseSingleClientHeader() = runTest {
        val seenClients = mutableListOf<String?>()
        val desktopApi = mockApi(isAndroid = false) { req ->
            seenClients.add(req.headers["X-Yandex-Music-Client"])
            respondJson("""{"result":{}}""")
        }
        val androidApi = mockApi(isAndroid = true) { req ->
            seenClients.add(req.headers["X-Yandex-Music-Client"])
            respondJson("""{"result":{}}""")
        }
        try {
            desktopApi.get("/account/status")
            desktopApi.getRaw("/landing/skeleton/main")
            desktopApi.postRaw("/collection/v1/waves/like", buildJsonObject { put("ok", true) })
            androidApi.get("/account/status")
            androidApi.getRaw("/landing/skeleton/main")
            androidApi.postRaw("/collection/v1/waves/like", buildJsonObject { put("ok", true) })
            assertEquals(6, seenClients.size)
            assertTrue(seenClients.all { it == YaMusicApi.CLIENT })
        } finally {
            desktopApi.close()
            androidApi.close()
        }
    }

    @Test
    fun clientSelectionOverridesHeaderAcrossAllRequestModes() = runTest {
        assertTrue(YaMusicApi.CLIENTS.size >= 2)
        assertEquals(YaMusicApi.CLIENTS.size, YaMusicApi.CLIENTS.distinct().size)
        assertTrue(YaMusicApi.CLIENTS.all { it.isNotBlank() })
        assertTrue(YaMusicApi.CLIENT in YaMusicApi.CLIENTS)
        val picked = YaMusicApi.pickRandomClient(Random(42))
        assertTrue(picked in YaMusicApi.CLIENTS)

        val chosen = YaMusicApi.CLIENTS.last()
        val seenClients = mutableListOf<String?>()
        val desktopApi = mockApi(isAndroid = false) { req ->
            seenClients.add(req.headers["X-Yandex-Music-Client"])
            respondJson("""{"result":{}}""")
        }
        val androidApi = mockApi(isAndroid = true) { req ->
            seenClients.add(req.headers["X-Yandex-Music-Client"])
            respondJson("""{"result":{}}""")
        }
        try {
            desktopApi.setClientHeader(chosen)
            androidApi.setClientHeader(chosen)
            desktopApi.get("/account/status")
            desktopApi.getRaw("/landing/skeleton/main")
            desktopApi.postRaw("/collection/v1/waves/like", buildJsonObject { put("ok", true) })
            androidApi.get("/account/status")
            androidApi.getRaw("/landing/skeleton/main")
            androidApi.postRaw("/collection/v1/waves/like", buildJsonObject { put("ok", true) })
            assertEquals(6, seenClients.size)
            assertTrue(seenClients.all { it == chosen })

            desktopApi.clearToken()
            assertEquals(YaMusicApi.CLIENT, desktopApi.clientHeader)
        } finally {
            desktopApi.close()
            androidApi.close()
        }
    }

    @Test
    fun signedEndpointsMatchClientHeaderSigningKey() = runTest {
        assertEquals(
            ApiCrypto.DESKTOP_WINDOWS_SIGN_KEY,
            ApiCrypto.signKeyForClient("YandexMusicDesktopAppWindows/5.128.0"),
        )
        assertEquals(
            ApiCrypto.DESKTOP_LINUX_SIGN_KEY,
            ApiCrypto.signKeyForClient("YandexMusicDesktopAppLinux/5.128.0"),
        )
        assertEquals(
            ApiCrypto.DESKTOP_DARWIN_SIGN_KEY,
            ApiCrypto.signKeyForClient("YandexMusicDesktopAppDarwin/5.128.0"),
        )
        assertEquals(ApiCrypto.SIGN_KEY, ApiCrypto.signKeyForClient("YandexMusicAndroid/24026572"))
        assertEquals(ApiCrypto.SIGN_KEY, ApiCrypto.signKeyForClient("YandexMusicAndroid/24026631"))
        assertEquals(ApiCrypto.SIGN_KEY, ApiCrypto.signKeyForClient("CustomClient/1.0"))

        for (client in YaMusicApi.CLIENTS) {
            val expectedKey = ApiCrypto.signKeyForClient(client)
            val api = mockApi { req ->
                when (req.url.encodedPath) {
                    "/get-file-info" -> {
                        assertEquals(client, req.headers["X-Yandex-Music-Client"])
                        val ts = assertNotNull(req.url.parameters["ts"])
                        val trackId = assertNotNull(req.url.parameters["trackId"])
                        val quality = assertNotNull(req.url.parameters["quality"])
                        val codecs = assertNotNull(req.url.parameters["codecs"])
                        val transports = assertNotNull(req.url.parameters["transports"])
                        val expectedSign = ApiCrypto.sign("$ts$trackId$quality$codecs$transports".replace(",", ""), expectedKey).dropLast(1)
                        assertEquals(expectedSign, req.url.parameters["sign"])
                        respondJson(
                            """{"result":{"downloadInfo":{"trackId":"$trackId","codec":"flac-mp4","url":"https://cdn.yandex.net/track.flac"}}}""",
                        )
                    }
                    "/tracks/100/lyrics" -> {
                        assertEquals(client, req.headers["X-Yandex-Music-Client"])
                        val ts = assertNotNull(req.url.parameters["timeStamp"])
                        val expectedSign = ApiCrypto.sign("100$ts", expectedKey)
                        assertEquals(expectedSign, req.url.parameters["sign"])
                        respondJson("""{"result":{"downloadUrl":"https://cdn.yandex.net/lyrics.lrc"}}""")
                    }
                    else -> if (req.url.toString() == "https://cdn.yandex.net/lyrics.lrc") {
                        respond("[00:01.00]Hello", HttpStatusCode.OK)
                    } else {
                        error("Unexpected request: ${req.url}")
                    }
                }
            }
            try {
                api.setClientHeader(client)
                api.setHasPlus(true)
                assertEquals("FLAC", api.streamUrl("100", quality = 0).getOrThrow().format)
                assertEquals("Hello", api.lyrics("100").getOrThrow().synced.first().text)
            } finally {
                api.close()
            }
        }
    }
}
