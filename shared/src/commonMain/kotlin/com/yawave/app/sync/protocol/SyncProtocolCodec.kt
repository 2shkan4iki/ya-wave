package com.yawave.app.sync.protocol

import kotlinx.serialization.json.Json

object SyncProtocolCodec {
    val json: Json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(message: SyncMessage): String =
        json.encodeToString(SyncMessage.serializer(), message)

    fun decode(raw: String): SyncMessage =
        json.decodeFromString(SyncMessage.serializer(), raw)
}
