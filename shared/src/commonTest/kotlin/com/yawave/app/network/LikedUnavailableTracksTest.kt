package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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
}
