package com.yawave.app.network

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.ExecutorService
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/**
 * Ktor's OkHttpEngine shuts down `client.dispatcher.executorService` when an `HttpClient` closes.
 * Wrapping the shared pool prevents closing one short-lived Ktor client from poisoning all others.
 */
private class NonShuttingDownExecutorService(
    private val delegate: ExecutorService,
) : AbstractExecutorService() {
    override fun execute(command: Runnable) = delegate.execute(command)
    override fun shutdown() = Unit
    override fun shutdownNow(): MutableList<Runnable> = mutableListOf()
    override fun isShutdown(): Boolean = false
    override fun isTerminated(): Boolean = false
    override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = false
}

private val sharedOkHttpExecutor: ExecutorService by lazy {
    ThreadPoolExecutor(
        0,
        Int.MAX_VALUE,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
    ) { runnable ->
        Thread(runnable, "yawave-okhttp").apply { isDaemon = true }
    }
}

internal val sharedBaseOkHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .dispatcher(Dispatcher(NonShuttingDownExecutorService(sharedOkHttpExecutor)))
        .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
        .build()
}

internal actual fun createPlatformHttpClient(
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient = HttpClient(OkHttp) {
    engine {
        preconfigured = sharedBaseOkHttpClient
    }
    configure()
}
