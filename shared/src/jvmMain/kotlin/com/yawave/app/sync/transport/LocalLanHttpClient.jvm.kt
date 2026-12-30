package com.yawave.app.sync.transport

import com.yawave.app.network.sharedBaseOkHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.net.Proxy

internal actual fun createLocalLanHttpClient(
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient = HttpClient(OkHttp) {
    engine {
        preconfigured = sharedBaseOkHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .build()
    }
    configure()
}
