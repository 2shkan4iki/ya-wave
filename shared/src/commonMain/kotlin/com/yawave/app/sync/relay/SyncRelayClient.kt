package com.yawave.app.sync.relay

import com.yawave.app.network.HttpClientFactory
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RelayCreatedRoom(
    @SerialName("room_id") val roomId: String,
    @SerialName("join_code") val joinCode: String,
    @SerialName("host_token") val hostToken: String,
    @SerialName("guest_token") val guestToken: String,
    @SerialName("ws_path") val wsPath: String,
    @SerialName("expires_in_sec") val expiresInSec: Int = 120,
)

@Serializable
data class RelayResolvedRoom(
    @SerialName("room_id") val roomId: String,
    @SerialName("guest_token") val guestToken: String,
    @SerialName("ws_path") val wsPath: String,
)

@Serializable
private data class CreateRoomRequest(
    @SerialName("max_peers") val maxPeers: Int,
)

@Serializable
private data class ResolveRoomRequest(
    val code: String,
)

interface SyncRelayClient {
    suspend fun createRoom(
        baseUrl: String,
        maxPeers: Int = 16,
        apiKey: String? = null,
    ): Result<RelayCreatedRoom>

    suspend fun resolveJoinCode(
        baseUrl: String,
        code: String,
    ): Result<RelayResolvedRoom>

    suspend fun closeRoom(
        baseUrl: String,
        roomId: String,
        hostToken: String,
    ): Result<Unit>

    fun close() {}
}

class KtorSyncRelayClient(
    private val httpClient: HttpClient? = null,
) : SyncRelayClient {
    private val lazyClientDelegate = lazy { HttpClientFactory.create() }
    private val client: HttpClient get() = httpClient ?: lazyClientDelegate.value
    private val json = HttpClientFactory.json

    override fun close() {
        if (httpClient == null && lazyClientDelegate.isInitialized()) {
            runCatching { lazyClientDelegate.value.close() }
        }
    }

    override suspend fun createRoom(
        baseUrl: String,
        maxPeers: Int,
        apiKey: String?,
    ): Result<RelayCreatedRoom> = runRelayCall {
        val url = buildRelayHttpUrl(baseUrl, "/v1/rooms")
        val response = client.post(url) {
            contentType(ContentType.Application.Json)
            apiKey?.trim()?.takeIf { it.isNotEmpty() }?.let { key ->
                header("X-Relay-Api-Key", key)
            }
            setBody(CreateRoomRequest(maxPeers = maxPeers.coerceAtLeast(1)))
        }
        if (!response.status.isSuccess()) {
            throw RelayApiException(formatHttpError(response, defaultMessage = "Не удалось создать удалённую комнату"))
        }
        val body = response.bodyAsText()
        json.decodeFromString(RelayCreatedRoom.serializer(), body)
    }

    override suspend fun resolveJoinCode(
        baseUrl: String,
        code: String,
    ): Result<RelayResolvedRoom> = runRelayCall {
        val formatted = formatJoinCode(code)
        val url = buildRelayHttpUrl(baseUrl, "/v1/rooms/resolve")
        val response = client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(ResolveRoomRequest(code = formatted))
        }
        if (!response.status.isSuccess()) {
            throw RelayApiException(formatHttpError(response, defaultMessage = "Не удалось найти комнату по коду"))
        }
        val body = response.bodyAsText()
        json.decodeFromString(RelayResolvedRoom.serializer(), body)
    }

    override suspend fun closeRoom(
        baseUrl: String,
        roomId: String,
        hostToken: String,
    ): Result<Unit> = runRelayCall {
        val url = buildRelayHttpUrl(baseUrl, "/v1/rooms/$roomId")
        val response = client.delete(url) {
            header("X-Sync-Token", hostToken)
        }
        if (response.status != HttpStatusCode.NoContent &&
            response.status != HttpStatusCode.NotFound &&
            !response.status.isSuccess()
        ) {
            throw RelayApiException(formatHttpError(response, defaultMessage = "Не удалось закрыть удалённую комнату"))
        }
    }

    private suspend inline fun <T> runRelayCall(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: RelayApiException) {
        Result.failure(err)
    } catch (err: Throwable) {
        val msg = err.message?.takeIf { it.isNotBlank() } ?: "Ошибка сети при обращении к серверу синхронизации"
        Result.failure(RelayApiException(msg, err))
    }

    private fun formatHttpError(response: HttpResponse, defaultMessage: String): String {
        val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
        return when (response.status.value) {
            404 -> "Комната не найдена или уже закрыта"
            401, 403 -> "Доступ к серверу синхронизации отклонён (проверьте API-ключ или токен)"
            429 -> if (retryAfter != null && retryAfter > 0L) {
                "Слишком много запросов. Повторите через $retryAfter сек."
            } else {
                "Слишком много запросов. Попробуйте чуть позже"
            }
            503 -> "Сервер синхронизации временно перегружен. Попробуйте позже"
            else -> "$defaultMessage (HTTP ${response.status.value})"
        }
    }
}

class RelayApiException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)
