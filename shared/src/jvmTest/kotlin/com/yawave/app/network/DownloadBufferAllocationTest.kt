package com.yawave.app.network

import com.sun.management.ThreadMXBean
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DownloadBufferAllocationTest {
    @Test
    fun knownLengthDownloadDoesNotAllocateASecondPayload() = runBlocking {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        val payload = ByteArray(8 * 1024 * 1024) { (it % 251).toByte() }
        val client = HttpClient(MockEngine {
            respond(payload, headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()))
        })
        val api = YaMusicApi(client = client)
        try {
            api.fetchBytesStreaming("https://cdn.example.com/warmup.mp3").getOrThrow()
            val threadId = bean.allThreadIds.single { bean.getThreadInfo(it)?.threadName == Thread.currentThread().name }
            val before = bean.getThreadAllocatedBytes(threadId)
            val result = api.fetchBytesStreaming("https://cdn.example.com/track.mp3").getOrThrow()
            val allocated = bean.getThreadAllocatedBytes(threadId) - before
            println("DOWNLOAD_ALLOCATION payload=${payload.size} allocated=$allocated")
            assertTrue(result.contentEquals(payload))
            assertTrue(allocated < payload.size * 3L / 2L,
                "An exact known-length download should allocate one payload buffer (allocated=$allocated)")
        } finally {
            api.close()
        }
    }
}
