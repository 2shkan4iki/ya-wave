package com.yawave.app.network

import com.yawave.app.audio.DetectedAudioFormat
import com.yawave.app.audio.detectAudioFormatFromMagic
import com.yawave.app.audio.hasRecognizedAudioExtension
import com.yawave.app.audio.isGenericBinaryContentType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FckCensorAlbumAndAudioSniffTest {

    @AfterTest
    fun resetFckCensor() {
        FckCensorService.enabled = false
        FckCensorService.setCatalogForTest(FckCensorService.Catalog())
    }

    @Test
    fun audioExtensionAndContentTypeDetection() {
        assertTrue(hasRecognizedAudioExtension("https://cdn.example.com/tracks/101.mp3"))
        assertTrue(hasRecognizedAudioExtension("https://cdn.example.com/tracks/101.FLAC?token=abc"))
        assertTrue(hasRecognizedAudioExtension("https://cdn.example.com/tracks/101.m4a#frag"))
        assertFalse(hasRecognizedAudioExtension("https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/138629224"))
        assertFalse(hasRecognizedAudioExtension("https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/151855578?raw=1"))

        assertTrue(isGenericBinaryContentType(null))
        assertTrue(isGenericBinaryContentType(""))
        assertTrue(isGenericBinaryContentType("application/octet-stream"))
        assertTrue(isGenericBinaryContentType("text/plain; charset=utf-8"))
        assertFalse(isGenericBinaryContentType("audio/mpeg"))
        assertFalse(isGenericBinaryContentType("audio/flac; charset=binary"))
    }

    @Test
    fun audioMagicByteSniffingDetectsMp3FlacM4aWavOgg() {
        assertEquals(
            DetectedAudioFormat("audio/mpeg", "mp3"),
            detectAudioFormatFromMagic(byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00)),
        )
        assertEquals(
            DetectedAudioFormat("audio/mpeg", "mp3"),
            detectAudioFormatFromMagic(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)),
        )
        assertEquals(
            DetectedAudioFormat("audio/flac", "flac"),
            detectAudioFormatFromMagic(byteArrayOf(0x66, 0x4C, 0x61, 0x43, 0x00)),
        )
        assertEquals(
            DetectedAudioFormat("audio/mp4", "m4a"),
            detectAudioFormatFromMagic(byteArrayOf(0x00, 0x00, 0x00, 0x20, 0x66, 0x74, 0x79, 0x70)),
        )
        assertEquals(
            DetectedAudioFormat("audio/wav", "wav"),
            detectAudioFormatFromMagic(byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x24)),
        )
        assertEquals(
            DetectedAudioFormat("audio/ogg", "ogg"),
            detectAudioFormatFromMagic(byteArrayOf(0x4F, 0x67, 0x67, 0x53, 0x00)),
        )
        assertNull(detectAudioFormatFromMagic(byteArrayOf(0x01, 0x02, 0x03, 0x04)))
        assertNull(detectAudioFormatFromMagic(byteArrayOf()))
    }

    @Test
    fun parseListV2ParsesAlbumsVolumesAndTrackIdDurations() {
        val raw = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracks": {
                    "202": {
                      "title": "Restored Track",
                      "artists": [{"id": 9, "name": "Artist B"}]
                    }
                  },
                  "albums": {
                    "9001": {
                      "coverUri": "avatars.yandex.net/uncensored/%%",
                      "volumes": [[{"id": 101}, {"id": "202"}, {"id": 303}]],
                      "__fckCensor": {"replaceArtistsInAlbumVolumes": true}
                    }
                  },
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%",
                      "trackIds": [{"id": 202, "durationMs": 145000}, 303]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val cat = FckCensorService.parseListV2(raw)
        val alb = cat.albums["9001"]
        assertNotNull(alb)
        assertEquals("avatars.yandex.net/uncensored/%%", alb.cover)
        assertEquals(listOf(listOf("101", "202", "303")), alb.volumes)
        assertTrue(alb.replaceArtistsInAlbumVolumes)
        assertEquals(145000L, cat.tracks["202"]?.durationMs)
        assertEquals("Restored Track", cat.tracks["202"]?.title)
        assertEquals(
            "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/202",
            cat.remoteAudio["202"],
        )
    }

    @Test
    fun albumSupplementsMissingTracksFromFckCensorDataAndPreservesOrder() = runTest {
        val raw = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracks": {
                    "202": {
                      "title": "Deleted Virtual Track",
                      "durationMs": 180000
                    }
                  },
                  "albums": {
                    "9001": {
                      "coverUri": "avatars.yandex.net/uncensored-cover/%%",
                      "volumes": [[{"id": "101"}, {"id": "202"}, {"id": "303"}]]
                    }
                  },
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%",
                      "trackIds": [202, 303]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        FckCensorService.enabled = true
        FckCensorService.setCatalogForTest(FckCensorService.parseListV2(raw))

        val engine = MockEngine { req ->
            when {
                req.url.encodedPath.endsWith("/albums/9001/with-tracks") -> respond(
                    content = """
                        {
                          "result": {
                            "id": 9001,
                            "title": "Test Album",
                            "year": 2024,
                            "coverUri": "avatars.yandex.net/original/%%",
                            "artists": [{"id": 1, "name": "Main Artist"}],
                            "volumes": [[
                              {"id": "101", "title": "Existing Track", "available": true, "durationMs": 120000, "artists": [{"id": 1, "name": "Main Artist"}]},
                              {"id": "404", "title": "Bonus Track", "available": true, "durationMs": 90000, "artists": [{"id": 1, "name": "Main Artist"}]}
                            ]]
                          }
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                req.url.encodedPath.endsWith("/tracks") -> respond(
                    content = """
                        {
                          "result": [
                            {"id": "303", "title": "Hidden Yandex Track", "available": false, "durationMs": 210000, "artists": [{"id": 1, "name": "Main Artist"}]}
                          ]
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(HttpClientFactory.json) }
        }
        val api = YaMusicApi(
            client = client,
            initialToken = "tok",
            deviceIdProvider = { "dev" },
            isAndroid = false,
            lrclib = LrclibApi(client),
        )

        val (album, tracks) = api.album("9001").getOrThrow()
        assertEquals("avatars.yandex.net/uncensored-cover/%%", album.cover)
        assertEquals(listOf("101", "202", "303", "404"), tracks.map { it.id })
        assertEquals("Deleted Virtual Track", tracks[1].title)
        assertEquals("Main Artist", tracks[1].artists)
        assertEquals("Hidden Yandex Track", tracks[2].title)
        assertEquals("Bonus Track", tracks[3].title)
    }

    @Test
    fun virtualAlbumLoadsFromFckCensorDataWhenYandexReturns404() = runTest {
        val raw = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracks": {
                    "7001": {
                      "title": "Virtual Song 1",
                      "durationMs": 150000,
                      "coverUri": "https://cdn.example.com/7001.jpg",
                      "artists": [{"id": "55", "name": "Virtual Artist"}],
                      "__fckCensor": {"virtual": true}
                    }
                  },
                  "albums": {
                    "2056187525": {
                      "title": "Virtual Album",
                      "year": 2016,
                      "type": "album",
                      "coverUri": "https://cdn.example.com/alb.jpg",
                      "artists": [{"id": "55", "name": "Virtual Artist"}],
                      "volumes": [[{"id": "7001"}]],
                      "__fckCensor": {"virtual": true}
                    }
                  },
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%",
                      "trackIds": [7001]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        FckCensorService.enabled = true
        FckCensorService.setCatalogForTest(FckCensorService.parseListV2(raw))

        var networkRequests = 0
        val engine = MockEngine {
            networkRequests++
            respond("{}", HttpStatusCode.NotFound)
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(HttpClientFactory.json) }
        }
        val api = YaMusicApi(
            client = client,
            initialToken = "tok",
            deviceIdProvider = { "dev" },
            isAndroid = false,
            lrclib = LrclibApi(client),
        )

        val (album, tracks) = api.album("2056187525").getOrThrow()
        assertEquals(0, networkRequests)
        assertEquals("Virtual Album", album.title)
        assertEquals(2016, album.year)
        assertEquals("Virtual Artist", album.artists)
        assertEquals(1, tracks.size)
        assertEquals("7001", tracks[0].id)
        assertEquals("Virtual Song 1", tracks[0].title)
    }

    @Test
    fun fckCensorPrefersKajitsyMirrorAndRewritesAudioUrlsWithFallback() = runTest {
        assertEquals(
            "https://censor.kajitsy.xyz/tracks/3264.mp3",
            FckCensorService.rewriteToMirror(
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/3264.mp3",
            ),
        )
        assertEquals(
            "https://censor.kajitsy.xyz/tracks/999.flac",
            FckCensorService.rewriteToMirror(
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/main/tracks/999.flac",
            ),
        )
        assertEquals(
            "https://censor.kajitsy.xyz/tracks/555.mp3",
            FckCensorService.rewriteToMirror(
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/555.mp3",
            ),
        )
        assertEquals(
            "https://other.example.com/audio/1.mp3",
            FckCensorService.rewriteToMirror("https://other.example.com/audio/1.mp3"),
        )

        val catalogJson = """
            {
              "sources": [
                {
                  "supportedVersions": ">=2.0.0",
                  "tracksStorages": [
                    {
                      "urlTemplate": "raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/%%.mp3",
                      "trackIds": [3264]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        // 1. Mirror succeeds -> censor.kajitsy.xyz queried first and audio URL rewritten to mirror.
        FckCensorService.resetCacheForTest()
        FckCensorService.enabled = true
        val mirrorRequests = mutableListOf<String>()
        val mirrorClient = HttpClient(
            MockEngine { req ->
                mirrorRequests += req.url.toString()
                respond(catalogJson, HttpStatusCode.OK)
            },
        )
        FckCensorService.ensureLoaded(mirrorClient)
        assertEquals(listOf("https://censor.kajitsy.xyz/list_v2.json"), mirrorRequests)
        assertEquals("https://censor.kajitsy.xyz/tracks/3264.mp3", FckCensorService.replacementUrl("3264"))

        // 2. Mirror returns 502 -> falls back to GitHub and prefers CDN/GitHub fallback audio URLs.
        FckCensorService.resetCacheForTest()
        FckCensorService.enabled = true
        val fallbackRequests = mutableListOf<String>()
        val fallbackClient = HttpClient(
            MockEngine { req ->
                val u = req.url.toString()
                fallbackRequests += u
                if (u.startsWith("https://censor.kajitsy.xyz")) {
                    respond("bad gateway", HttpStatusCode.BadGateway)
                } else {
                    respond(catalogJson, HttpStatusCode.OK)
                }
            },
        )
        FckCensorService.ensureLoaded(fallbackClient)
        assertEquals(2, fallbackRequests.size)
        assertEquals("https://censor.kajitsy.xyz/list_v2.json", fallbackRequests[0])
        assertTrue(fallbackRequests[1].startsWith("https://raw.githubusercontent.com/"))
        assertEquals(
            "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
            FckCensorService.replacementUrl("3264"),
        )
        assertEquals(
            listOf(
                "https://cdn.jsdelivr.net/gh/Kajitsy/FckCensorData@main/tracks/3264.mp3",
                "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/3264.mp3",
                "https://censor.kajitsy.xyz/tracks/3264.mp3",
            ),
            FckCensorService.replacementUrls("3264"),
        )
    }

    @Test
    fun lrclibPrefersKajitsyMirrorAndFallsBackToDirectApiOnServerError() = runTest {
        val syncedJson = """
            {
              "trackName": "Song",
              "artistName": "Artist",
              "duration": 180.0,
              "instrumental": false,
              "syncedLyrics": "[00:01.00] Hello world"
            }
        """.trimIndent()

        // 1. Mirror returns 200 -> only censor.kajitsy.xyz/lrclib/get is called.
        val mirrorUrls = mutableListOf<String>()
        val mirrorApi = LrclibApi(
            HttpClient(
                MockEngine { req ->
                    mirrorUrls += req.url.toString()
                    respond(syncedJson, HttpStatusCode.OK)
                },
            ),
        )
        val lyr1 = mirrorApi.fetch("t1", "Song", "Artist", "", 180_000L)
        assertEquals(1, lyr1?.synced?.size)
        assertEquals(1, mirrorUrls.size)
        assertTrue(mirrorUrls[0].startsWith("https://censor.kajitsy.xyz/lrclib/get"))

        // 2. Mirror returns 502 -> falls back to https://lrclib.net/api/get.
        val fallbackUrls = mutableListOf<String>()
        val fallbackApi = LrclibApi(
            HttpClient(
                MockEngine { req ->
                    val u = req.url.toString()
                    fallbackUrls += u
                    if (u.startsWith("https://censor.kajitsy.xyz/lrclib")) {
                        respond("bad gateway", HttpStatusCode.BadGateway)
                    } else {
                        respond(syncedJson, HttpStatusCode.OK)
                    }
                },
            ),
        )
        val lyr2 = fallbackApi.fetch("t2", "Song", "Artist", "", 180_000L)
        assertEquals(1, lyr2?.synced?.size)
        assertEquals(2, fallbackUrls.size)
        assertTrue(fallbackUrls[0].startsWith("https://censor.kajitsy.xyz/lrclib/get"))
        assertTrue(fallbackUrls[1].startsWith("https://lrclib.net/api/get"))
    }

    @Test
    fun remoteReplacementUrlsIgnoreLocalOverridesAndRespectAllowWhenDisabled() {
        FckCensorService.enabled = false
        FckCensorService.setCatalogForTest(
            FckCensorService.Catalog(
                remoteAudio = mapOf(
                    "101" to "https://raw.githubusercontent.com/Kajitsy/FckCensorData/refs/heads/main/tracks/101.mp3",
                ),
                tracks = mapOf(
                    "102" to FckCensorService.TrackOverride(audioSourceId = "101"),
                ),
            ),
            useMirror = true,
        )

        assertTrue(FckCensorService.remoteReplacementUrls("101").isEmpty())
        assertFalse(FckCensorService.hasRemoteAudio("101"))

        val direct = FckCensorService.remoteReplacementUrls("101", allowWhenDisabled = true)
        assertEquals("https://censor.kajitsy.xyz/tracks/101.mp3", direct.firstOrNull())
        assertTrue(FckCensorService.hasRemoteAudio("101", allowWhenDisabled = true))

        val aliased = FckCensorService.remoteReplacementUrls("102", allowWhenDisabled = true)
        assertEquals(direct, aliased)
        assertTrue(FckCensorService.hasRemoteAudio("102", allowWhenDisabled = true))
    }
}
