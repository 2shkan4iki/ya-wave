package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class LikedUnavailableTracksTest {
    @Test
    fun likedTracksRetainUnavailableMetadataInLibraryOrder() = runTest {
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/users/7/likes/tracks" ->
                    """{"result":{"library":{"tracks":[{"id":"902"},{"id":"901"}]}}}"""
                "/tracks" ->
                    """{"result":[{"id":"901","title":"Available"},{"id":"902","title":"Removed","available":false,"artists":[{"id":"1","name":"Artist"}],"albums":[{"id":"20"}]}]}"""
                else -> error("Unexpected request: ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        try {
            val api = YaMusicApi(client = client, initialToken = "test")
            val liked = api.likedTracks("7").getOrThrow()
            assertEquals(listOf("902", "901"), liked.map { it.id })
            assertEquals("Removed", liked.first().title)
            assertEquals("Artist", liked.first().artists)
            assertEquals("902:20", liked.first().fullId())
            assertEquals(listOf("901"), api.tracks(listOf("901", "902")).getOrThrow().map { it.id })
        } finally {
            client.close()
        }
    }

    @Test
    fun tracksAndPlaylistRetainUnavailableAndSynthesizeVirtualFckCensorTracks() = runTest {
        val prevEnabled = FckCensorService.enabled
        try {
            FckCensorService.enabled = true
            FckCensorService.setCatalogForTest(
                FckCensorService.Catalog(
                    remoteAudio = mapOf("70001" to "https://example.com/70001.mp3"),
                    tracks = mapOf(
                        "70001" to FckCensorService.TrackOverride(
                            title = "Virtual Bonus",
                            durationMs = 123_000L,
                            virtual = true,
                        ),
                    ),
                ),
            )
            val requestedTrackIds = mutableListOf<String>()
            val client = HttpClient(MockEngine { request ->
                val body = when (request.url.encodedPath) {
                    "/users/7/playlists/100" ->
                        """{"result":{"uid":"7","kind":"100","title":"My Mix","revision":3,"tracks":[""" +
                            """{"id":"902","track":{"id":"902","title":"Removed Track","available":false}},""" +
                            """{"id":"70001"}""" +
                            """]}}"""
                    "/tracks" -> {
                        requestedTrackIds += (request.body as? FormDataContent)?.formData?.get("track-ids").orEmpty()
                        """{"result":[{"id":"901","title":"Available"}]}"""
                    }
                    else -> error("Unexpected request: ${request.url}")
                }
                respond(body, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
            })
            try {
                val api = YaMusicApi(client = client, initialToken = "test")
                val fetched = api.tracks(listOf("901", "70001")).getOrThrow()
                assertEquals(listOf("901", "70001"), fetched.map { it.id })
                assertEquals("Virtual Bonus", fetched[1].title)
                assertEquals(listOf("901"), requestedTrackIds)

                val (_, playlistTracks) = api.playlist("7", "100").getOrThrow()
                assertEquals(listOf("902", "70001"), playlistTracks.map { it.id })
                assertEquals("Removed Track", playlistTracks[0].title)
                assertEquals("Virtual Bonus", playlistTracks[1].title)
            } finally {
                client.close()
            }
        } finally {
            FckCensorService.enabled = prevEnabled
            FckCensorService.resetCacheForTest()
        }
    }
}
