package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json

object HttpClientFactory {
    @Volatile
    var offlineMode: Boolean = false

    private val OfflineRequestGuard = createClientPlugin("OfflineRequestGuard") {
        on(SendingRequest) { _, _ ->
            check(!offlineMode) { "Офлайн режим" }
        }
    }

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun create(): HttpClient = createPlatformHttpClient { configureBase() }

    fun create(configure: HttpClientConfig<*>.() -> Unit): HttpClient = createPlatformHttpClient {
        configureBase()
        configure()
    }

    fun create(engine: io.ktor.client.engine.HttpClientEngine): HttpClient = HttpClient(engine) { configureBase() }

    fun createWebSocketClient(pingIntervalMs: Long = 20_000L): HttpClient = createPlatformHttpClient {
        install(OfflineRequestGuard)
        install(ContentNegotiation) {
            json(json)
        }
        install(WebSockets) {
            // Leave maxFrameSize at Ktor's default (Long.MAX_VALUE): OkHttp rejects custom maxFrameSize
            // with "Max frame size switch is not supported in OkHttp engine."
            if (pingIntervalMs > 0L) {
                pingIntervalMillis = pingIntervalMs
            }
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        }
    }

    private fun io.ktor.client.HttpClientConfig<*>.configureBase() {
        install(OfflineRequestGuard)
        install(ContentNegotiation) {
            json(json)
        }
        install(WebSockets)
        install(HttpTimeout) {
            requestTimeoutMillis = 120_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 30_000
        }
    }
}

internal expect fun createPlatformHttpClient(
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient
