package com.yawave.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.model.RgbColor
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.isSuccess
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Computes and caches an average RGB color from cover artwork when API metadata
 * omits `derivedColors/average` (for example, FckCensorData catalog overrides).
 */
object CoverColorSampler {
    private const val MAX_CACHE_ENTRIES = 200
    private val cacheLock = SyncReLock()
    private val cache = LinkedHashMap<String, RgbColor?>()

    fun clearCache() = cacheLock.withLock {
        cache.clear()
    }

    @OptIn(ExperimentalResourceApi::class)
    suspend fun sample(client: HttpClient, coverUrl: String): RgbColor? {
        if (coverUrl.isBlank()) return null
        if (!coverUrl.startsWith("http://", ignoreCase = true) &&
            !coverUrl.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        cacheLock.withLock {
            if (cache.containsKey(coverUrl)) {
                return cache[coverUrl]
            }
        }

        if (HttpClientFactory.offlineMode) return null

        val sampled = withContext(Dispatchers.Default) {
            runCatching {
                val response = client.get(coverUrl)
                if (!response.status.isSuccess()) return@runCatching null
                val bytes = response.readRawBytes()
                if (bytes.isEmpty()) return@runCatching null
                val bitmap = bytes.decodeToImageBitmap()
                val pixelMap = bitmap.toPixelMap()
                averageRgb(pixelMap.width, pixelMap.height) { x, y -> pixelMap[x, y] }
            }.getOrNull()
        }

        cacheLock.withLock {
            if (!cache.containsKey(coverUrl)) {
                if (cache.size >= MAX_CACHE_ENTRIES) {
                    val oldestKey = cache.keys.firstOrNull()
                    if (oldestKey != null) cache.remove(oldestKey)
                }
                cache[coverUrl] = sampled
            }
        }
        return sampled
    }

    internal fun averageRgb(
        width: Int,
        height: Int,
        pixelAt: (x: Int, y: Int) -> Color,
    ): RgbColor? {
        if (width <= 0 || height <= 0) return null
        val stepX = (width / 32).coerceAtLeast(1)
        val stepY = (height / 32).coerceAtLeast(1)
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var count = 0
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val c = pixelAt(x, y)
                if (c.alpha >= 0.5f) {
                    sumR += c.red * 255.0
                    sumG += c.green * 255.0
                    sumB += c.blue * 255.0
                    count++
                }
                x += stepX
            }
            y += stepY
        }
        if (count == 0) return null
        return RgbColor(
            r = (sumR / count).roundToInt().coerceIn(0, 255),
            g = (sumG / count).roundToInt().coerceIn(0, 255),
            b = (sumB / count).roundToInt().coerceIn(0, 255),
        )
    }
}
