package com.yawave.app.network

import com.yawave.app.network.JsonParsers.asObj
import io.ktor.http.Url
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Response patches for Yandex Music API endpoints:
 * - Forces `hasPlus = true` on `/account/about` and `/account/status`.
 * - Clears Plus red alerts on `/proxy/plus-red-alert/v1/alerts`.
 */
object PlusUnlocker {

    @Volatile
    var enabled: Boolean = true

    fun transformResponse(pathOrUrl: String, payload: JsonElement): JsonElement {
        if (!enabled) return payload
        val path = extractPath(pathOrUrl)
        return when {
            path.endsWith("/account/about") -> patchEnvelopeOrRoot(payload, ::forceAboutHasPlus)
            path.endsWith("/account/status") -> patchEnvelopeOrRoot(payload, ::forceStatusHasPlus)
            path.contains("/proxy/plus-red-alert/v1/alerts") -> replaceEnvelopeOrRoot(payload) {
                buildJsonObject { put("alerts", JsonArray(emptyList())) }
            }
            else -> payload
        }
    }

    private fun extractPath(pathOrUrl: String): String {
        val raw = if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            runCatching { Url(pathOrUrl).encodedPath }.getOrElse { pathOrUrl }
        } else {
            pathOrUrl
        }
        return raw.substringBefore('?').substringBefore('#')
    }

    private fun patchEnvelopeOrRoot(
        payload: JsonElement,
        transform: (JsonObject) -> JsonObject,
    ): JsonElement {
        val root = payload.asObj() ?: return payload
        val resultObj = root["result"].asObj()
        return if (resultObj != null) {
            JsonObject(root.toMutableMap().apply { put("result", transform(resultObj)) })
        } else {
            transform(root)
        }
    }

    private fun replaceEnvelopeOrRoot(
        payload: JsonElement,
        replacement: () -> JsonObject,
    ): JsonElement {
        val root = payload.asObj()
        return if (root != null && root.containsKey("result")) {
            JsonObject(root.toMutableMap().apply { put("result", replacement()) })
        } else {
            replacement()
        }
    }

    private fun forceAboutHasPlus(obj: JsonObject): JsonObject =
        JsonObject(obj.toMutableMap().apply { put("hasPlus", JsonPrimitive(true)) })

    private fun forceStatusHasPlus(obj: JsonObject): JsonObject {
        val plusObj = obj["plus"].asObj() ?: JsonObject(emptyMap())
        val updatedPlus = JsonObject(plusObj.toMutableMap().apply { put("hasPlus", JsonPrimitive(true)) })
        return JsonObject(obj.toMutableMap().apply { put("plus", updatedPlus) })
    }
}
