package com.yawave.app.ui.assets

import coil3.PlatformContext
import coil3.memory.MemoryCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ImageMemoryBudgetTest {
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    @Test
    fun imageCacheKeepsAtMostEightPercentOfHeapAndTwentyFourMiB() {
        val context = PlatformContext.INSTANCE
        val proportionalBudget = MemoryCache.Builder().maxSizePercent(context, 0.08).build().maxSize
        val client = HttpClient(MockEngine { respond("") })
        val loader = createYaWaveImageLoader(context, client)
        try {
            val cache = assertNotNull(loader.memoryCache)
            val limit = minOf(proportionalBudget, 24L * 1024 * 1024)
            val previousBudget = MemoryCache.Builder().maxSizePercent(context, 0.25).build().maxSize
            println("Image cache budget: previous=$previousBudget bytes, current=${cache.maxSize} bytes")
            assertTrue(cache.maxSize > 0L)
            assertTrue(cache.maxSize <= limit, "Image cache reserves ${cache.maxSize} bytes; budget is $limit")
            assertEquals(cache.maxSize, cache.initialMaxSize, "Memory trim restoration must keep the bounded budget")
        } finally {
            loader.shutdown()
            client.close()
        }
    }
}
