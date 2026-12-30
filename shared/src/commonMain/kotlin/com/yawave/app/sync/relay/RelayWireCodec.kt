package com.yawave.app.sync.relay

import com.yawave.app.sync.protocol.SyncMessage
import com.yawave.app.sync.protocol.SyncProtocolCodec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed interface RelayHostInbound {
    data class Welcome(val roomId: String, val peers: List<String>) : RelayHostInbound
    data class PeerJoined(val peerId: String, val peers: List<String>) : RelayHostInbound
    data class PeerLeft(val peerId: String, val peers: List<String>) : RelayHostInbound
    data class Message(val from: String, val payload: SyncMessage) : RelayHostInbound
}

object RelayWireCodec {
    private val json = SyncProtocolCodec.json

    fun decodeHostInbound(raw: String): RelayHostInbound? {
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val op = (obj["op"] as? JsonPrimitive)?.contentOrNull ?: return null
        return when (op) {
            "welcome" -> {
                val roomId = (obj["room_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val peers = parsePeers(obj["peers"])
                RelayHostInbound.Welcome(roomId = roomId, peers = peers)
            }
            "peer_joined" -> {
                val peerId = (obj["peer_id"] as? JsonPrimitive)?.contentOrNull ?: return null
                val peers = parsePeers(obj["peers"])
                RelayHostInbound.PeerJoined(peerId = peerId, peers = peers)
            }
            "peer_left" -> {
                val peerId = (obj["peer_id"] as? JsonPrimitive)?.contentOrNull ?: return null
                val peers = parsePeers(obj["peers"])
                RelayHostInbound.PeerLeft(peerId = peerId, peers = peers)
            }
            "message" -> {
                val from = (obj["from"] as? JsonPrimitive)?.contentOrNull ?: return null
                val payloadElement = obj["payload"] ?: return null
                val decoded = runCatching {
                    json.decodeFromJsonElement(SyncMessage.serializer(), payloadElement)
                }.getOrNull() ?: return null
                RelayHostInbound.Message(from = from, payload = decoded)
            }
            else -> null
        }
    }

    fun encodeHostSend(targetPeerId: String?, message: SyncMessage): String {
        val payloadElement = json.encodeToJsonElement(SyncMessage.serializer(), message)
        val obj = buildJsonObject {
            put("op", "send")
            if (targetPeerId != null) {
                put("to", targetPeerId)
            } else {
                put("to", JsonNull)
            }
            put("payload", payloadElement)
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    fun encodeHostKick(peerId: String, reason: String): String {
        val obj = buildJsonObject {
            put("op", "kick")
            put("peer_id", peerId)
            put("reason", reason)
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    fun encodeHostClose(): String {
        val obj = buildJsonObject {
            put("op", "close")
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    private fun parsePeers(element: kotlinx.serialization.json.JsonElement?): List<String> {
        val arr = element as? JsonArray ?: return emptyList()
        return arr.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            .filter { it.isNotBlank() }
    }
}
