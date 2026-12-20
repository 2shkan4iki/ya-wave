@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.yawave.app.sync.transport

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

internal actual fun createLocalLanHttpClient(
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient = HttpClient(Darwin) {
    engine {
        configureSession {
            connectionProxyDictionary = emptyMap<Any?, Any?>()
        }
    }
    configure()
}
