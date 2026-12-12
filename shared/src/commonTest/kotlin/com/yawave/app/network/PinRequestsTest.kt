package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PinRequestsTest {
    @Test
    fun pinAndUnpinSendJsonForEachEntityType() = runTest {
        val targets = listOf(
            Triple("album:50", "/pin/album", """{"id":50}"""),
            Triple("artist:20", "/pin/artist", """{"id":20}"""),
            Triple("playlist:10:3", "/pin/playlist", """{"uid":10,"kind":3}"""),
            Triple("playlist:ya:7", "/pin/playlist", """{"uid":"ya","kind":7}"""),
            Triple("station:genre:rock", "/pin/wave", """{"seeds":"genre:rock"}"""),
        )
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            val (_, path, body) = targets[requests / 2]
            assertEquals(if (requests % 2 == 0) HttpMethod.Put else HttpMethod.Delete, request.method)
            assertEquals(path, request.url.encodedPath)
            assertTrue(request.url.parameters.isEmpty())
            assertEquals(ContentType.Application.Json, request.body.contentType)
            assertEquals(body, (request.body as TextContent).text)
            requests++
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = YaMusicApi(client = client, isAndroid = false)
            for ((target) in targets) {
                api.pin(target, pin = true).getOrThrow()
                api.pin(target, pin = false).getOrThrow()
            }
            assertEquals(10, requests)
        } finally {
            client.close()
        }
    }
}
