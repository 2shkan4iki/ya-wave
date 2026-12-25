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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class OfflineRecommenderApiTest {
    private val json = HttpClientFactory.json

    @Test
    fun sourcePostsCachedTrackIdsWithDesktopAuthentication() = runTest {
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/rotor/get-offline-recommender", request.url.encodedPath)
            assertEquals(YaMusicApi.DESKTOP_CLIENT, request.headers["X-Yandex-Music-Client"])
            assertEquals("OAuth test-token", request.headers[HttpHeaders.Authorization])
            val body = request.body as TextContent
            assertEquals(ContentType.Application.Json, body.contentType.withoutParameters())
            assertEquals(
                json.parseToJsonElement("""{"autoCachedLikedTracks":["10","20"],"autoCachedRecommenderTracks":["30"],"userCachedTracks":[]}"""),
                json.parseToJsonElement(body.text),
            )
            respondJson("""{"result":{"offlineRecommenderSource":[-2147483648,-1,0,2147483647]}}""")
        })
        val api = YaMusicApi(client, initialToken = "test-token", isAndroid = true)
        api.setHasPlus(true)
        try {
            assertEquals(
                listOf(Int.MIN_VALUE, -1, 0, Int.MAX_VALUE),
                api.offlineRecommenderSource(listOf("10", "20"), listOf("30"), emptyList()).getOrThrow(),
            )
            assertEquals(1, requests)
        } finally {
            api.close()
        }
    }

    @Test
    fun sourceRejectsMissingEmptyMalformedOrOversizedPrograms() = runTest {
        val invalidSources = listOf(
            null,
            "{}",
            "null",
            "[]",
            "[1,2147483648]",
            "[-2147483649]",
            "[1.5]",
            "[1e2]",
            "[\"1\"]",
            "[true]",
            "[null]",
            "[{}]",
            "[${"0,".repeat(1_048_576)}0]",
        )
        for (source in invalidSources) {
            val client = HttpClient(MockEngine {
                respondJson(
                    if (source == null) """{"result":{}}"""
                    else """{"result":{"offlineRecommenderSource":$source}}""",
                )
            })
            val api = YaMusicApi(client)
            api.setHasPlus(true)
            try {
                assertTrue(
                    api.offlineRecommenderSource(emptyList(), emptyList(), emptyList()).isFailure,
                    "Invalid program was accepted: ${source?.take(50)}",
                )
            } finally {
                api.close()
            }
        }
    }

    @Test
    fun sourceHonorsOfflinePolicyBeforeSendingRequest() = runTest {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respondJson("""{"result":{"offlineRecommenderSource":[1]}}""")
        })
        val api = YaMusicApi(client)
        api.setHasPlus(true)
        api.offlineMode = true
        try {
            assertTrue(api.offlineRecommenderSource(emptyList(), emptyList(), emptyList()).isFailure)
            assertEquals(0, requests)
        } finally {
            api.offlineMode = false
            api.close()
        }
    }

    @Test
    fun sourceAllowsFreeAccountAndMaps403SubscriptionToSubscriptionRequired() = runTest {
        var successRequests = 0
        val okClient = HttpClient(MockEngine {
            successRequests++
            respondJson("""{"result":{"offlineRecommenderSource":[1,2,3]}}""")
        })
        val okApi = YaMusicApi(okClient)
        okApi.setSubscriptionTier(SubscriptionTier.Free)
        try {
            assertEquals(
                listOf(1, 2, 3),
                okApi.offlineRecommenderSource(listOf("1"), emptyList(), emptyList()).getOrThrow(),
            )
            assertEquals(1, successRequests)
        } finally {
            okApi.close()
        }

        var forbiddenRequests = 0
        val forbiddenClient = HttpClient(MockEngine {
            forbiddenRequests++
            respond(
                """{"error":{"name":"subscription-required","message":"no-plus"}}""",
                HttpStatusCode.Forbidden,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        })
        val forbiddenApi = YaMusicApi(forbiddenClient)
        forbiddenApi.setSubscriptionTier(SubscriptionTier.Free)
        try {
            val res = forbiddenApi.offlineRecommenderSource(listOf("1"), emptyList(), emptyList())
            assertTrue(res.exceptionOrNull() is ApiProtectionException.SubscriptionRequired)
            assertEquals(1, forbiddenRequests)
        } finally {
            forbiddenApi.close()
        }
    }

    @Test
    fun batchParsesDirectOptionalInt32Array() {
        assertEquals(
            listOf(Int.MIN_VALUE, -1, 0, Int.MAX_VALUE),
            batch(json.parseToJsonElement("[-2147483648,-1,0,2147483647]")).offlineRecommenderData,
        )
        assertEquals(emptyList(), batch(JsonArray(emptyList())).offlineRecommenderData)
    }

    @Test
    fun malformedOptionalProgramDoesNotDiscardBatchTracks() {
        val invalid = listOf(
            null, JsonNull,
            json.parseToJsonElement("""{"offlineRecommenderSource":[1]}"""),
            json.parseToJsonElement("[1,2147483648]"),
            json.parseToJsonElement("[-2147483649]"),
            json.parseToJsonElement("[1.5]"),
            json.parseToJsonElement("[1e2]"),
            json.parseToJsonElement("[\"1\"]"),
            json.parseToJsonElement("[true]"),
            json.parseToJsonElement("[null]"),
            JsonArray(List(1_048_577) { JsonPrimitive(0) }),
        )
        for (source in invalid) {
            val parsed = batch(source)
            assertNull(parsed.offlineRecommenderData)
            assertEquals("10", parsed.tracks.single().id)
            assertEquals("batch-1", parsed.batchId)
        }
    }

    private fun batch(source: JsonElement?) = JsonParsers.parseBatch(
        JsonObject(
            buildMap {
                put("batchId", JsonPrimitive("batch-1"))
                put("sequence", json.parseToJsonElement("""[{"track":{"id":"10","title":"Song"}}]"""))
                if (source != null) put("offlineRecommenderData", source)
            },
        ),
        "session-1",
    )

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(body: String) = respond(
        body,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
    )
}
