package com.yawave.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.util.LruCache
import com.yawave.app.audio.MediaPlaybackSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal data class WidgetPlaybackState(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val coverUrl: String? = null,
    val isPlaying: Boolean = false,
    val isLiked: Boolean = false,
)

/**
 * Persists widget playback snapshot and quick-launch items in SharedPreferences,
 * and caches rounded square cover bitmaps on disk and in memory.
 */
internal object WidgetStateStore {
    private const val PREFS_NAME = "yawave_widget_state"
    private const val KEY_TRACK_ID = "track_id"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_COVER_URL = "cover_url"
    private const val KEY_IS_PLAYING = "is_playing"
    private const val KEY_IS_LIKED = "is_liked"
    private const val KEY_QUICK_ITEMS = "quick_items"

    private const val CACHE_DIR_NAME = "widget_cache"
    private const val MAX_DISK_CACHE_FILES = 20
    private const val MAX_COVER_BYTES = 8 * 1024 * 1024
    private const val MAX_COVER_DIM_PX = 512

    const val COVER_SIZE_PX = 168
    const val TILE_SIZE_PX = 144

    private val memoryCache = LruCache<String, Bitmap>(16)

    @Volatile
    private var cachedWaveTile: Bitmap? = null

    @Volatile
    private var cachedLikesTile: Bitmap? = null

    @Volatile
    private var cachedFallbackTile: Bitmap? = null

    fun savePlayback(context: Context, snapshot: MediaPlaybackSnapshot?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (snapshot == null) {
            prefs.edit()
                .remove(KEY_TRACK_ID)
                .remove(KEY_TITLE)
                .remove(KEY_ARTIST)
                .remove(KEY_COVER_URL)
                .putBoolean(KEY_IS_PLAYING, false)
                .putBoolean(KEY_IS_LIKED, false)
                .apply()
            return
        }
        prefs.edit()
            .putString(KEY_TRACK_ID, snapshot.trackId)
            .putString(KEY_TITLE, snapshot.title)
            .putString(KEY_ARTIST, snapshot.artist)
            .putString(KEY_COVER_URL, snapshot.coverUrl)
            .putBoolean(KEY_IS_PLAYING, snapshot.isPlaying)
            .putBoolean(KEY_IS_LIKED, snapshot.isLiked)
            .apply()
    }

    fun loadPlayback(context: Context): WidgetPlaybackState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WidgetPlaybackState(
            trackId = prefs.getString(KEY_TRACK_ID, "").orEmpty(),
            title = prefs.getString(KEY_TITLE, "").orEmpty(),
            artist = prefs.getString(KEY_ARTIST, "").orEmpty(),
            coverUrl = prefs.getString(KEY_COVER_URL, null)?.takeIf { it.isNotBlank() },
            isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false),
            isLiked = prefs.getBoolean(KEY_IS_LIKED, false),
        )
    }

    fun saveQuickItems(context: Context, items: List<WidgetQuickItem>) {
        val arr = JSONArray()
        items.take(5).forEach { item ->
            val obj = JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("target", item.target)
                .put("coverUrl", item.coverUrl ?: JSONObject.NULL)
                .put("kind", item.kind)
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_QUICK_ITEMS, arr.toString())
            .apply()
    }

    fun loadQuickItems(context: Context): List<WidgetQuickItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_QUICK_ITEMS, null)
            ?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length().coerceAtMost(5)) {
                for (i in 0 until arr.length().coerceAtMost(5)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val target = obj.optString("target", "").trim()
                    if (target.isEmpty()) continue
                    val cover = if (obj.isNull("coverUrl")) null else obj.optString("coverUrl", "").takeIf { it.isNotBlank() }
                    add(
                        WidgetQuickItem(
                            id = obj.optString("id", target),
                            title = obj.optString("title", ""),
                            target = target,
                            coverUrl = cover,
                            kind = obj.optString("kind", ""),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun getCachedBitmap(context: Context, url: String, sizePx: Int): Bitmap? {
        val key = cacheKey(url, sizePx)
        memoryCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val file = File(cacheDir(context), "$key.png")
        if (!file.exists()) return null
        val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
        if (decoded != null) {
            file.setLastModified(System.currentTimeMillis())
            memoryCache.put(key, decoded)
        }
        return decoded
    }

    fun fetchAndCacheBitmap(
        context: Context,
        url: String,
        sizePx: Int,
        cornerRadiusRatio: Float,
    ): Bitmap? {
        getCachedBitmap(context, url, sizePx)?.let { return it }

        val rawBitmap = decodeFromUrlOrFile(url, sizePx) ?: return null
        val rounded = try {
            roundSquareBitmap(rawBitmap, sizePx, cornerRadiusRatio)
        } finally {
            if (!rawBitmap.isRecycled) rawBitmap.recycle()
        }

        val key = cacheKey(url, sizePx)
        memoryCache.put(key, rounded)

        runCatching {
            val dir = cacheDir(context)
            val file = File(dir, "$key.png")
            FileOutputStream(file).use { out ->
                rounded.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            trimDiskCache(dir)
        }
        return rounded
    }

    fun waveTileBitmap(): Bitmap {
        cachedWaveTile?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = createWaveTileBitmap(TILE_SIZE_PX)
        cachedWaveTile = bmp
        return bmp
    }

    fun likesTileBitmap(): Bitmap {
        cachedLikesTile?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = createLikesTileBitmap(TILE_SIZE_PX)
        cachedLikesTile = bmp
        return bmp
    }

    fun fallbackTileBitmap(): Bitmap {
        cachedFallbackTile?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = createFallbackTileBitmap(TILE_SIZE_PX)
        cachedFallbackTile = bmp
        return bmp
    }

    private fun decodeFromUrlOrFile(url: String, targetSizePx: Int): Bitmap? {
        if (url.startsWith("file://", ignoreCase = true)) {
            val path = Uri.parse(url).path ?: return null
            val file = File(path)
            if (!file.exists() || file.length() > MAX_COVER_BYTES) return null
            val bytes = runCatching { file.inputStream().use { readBoundedBytes(it, MAX_COVER_BYTES) } }.getOrNull() ?: return null
            return decodeDownsampled(bytes, targetSizePx)
        }
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as? HttpURLConnection) ?: return null
            conn.connectTimeout = 5000
            conn.readTimeout = 6000
            conn.instanceFollowRedirects = true
            if (conn.responseCode !in 200..299) return null
            if (conn.contentLengthLong > MAX_COVER_BYTES) return null
            val bytes = conn.inputStream.use { readBoundedBytes(it, MAX_COVER_BYTES) } ?: return null
            decodeDownsampled(bytes, targetSizePx)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun decodeDownsampled(bytes: ByteArray, targetSizePx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val effectiveTarget = targetSizePx.coerceIn(1, MAX_COVER_DIM_PX)
        var sampleSize = 1
        val minDim = minOf(bounds.outWidth, bounds.outHeight)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (minDim / (sampleSize * 2) >= effectiveTarget || maxDim / sampleSize > MAX_COVER_DIM_PX) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }

    private fun roundSquareBitmap(src: Bitmap, sizePx: Int, cornerRadiusRatio: Float): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)

        val srcW = src.width.toFloat().coerceAtLeast(1f)
        val srcH = src.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(sizePx / srcW, sizePx / srcH)
        val dx = (sizePx - srcW * scale) * 0.5f
        val dy = (sizePx - srcH * scale) * 0.5f

        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        shader.setLocalMatrix(matrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        val radius = sizePx * cornerRadiusRatio
        canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radius, radius, paint)
        return output
    }

    private fun createWaveTileBitmap(sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val fSize = sizePx.toFloat()
        val radius = fSize * 0.18f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, fSize, fSize,
                intArrayOf(0xFF1D4ED8.toInt(), 0xFF4F46E5.toInt(), 0xFF7C3AED.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(RectF(0f, 0f, fSize, fSize), radius, radius, bgPaint)

        // Subtle inner glow circle
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26FFFFFF
        }
        canvas.drawCircle(fSize * 0.78f, fSize * 0.24f, fSize * 0.32f, glowPaint)

        // Crisp centered YaWave waveform glyph
        drawWaveformBars(canvas, fSize, 0xFFFFFFFF.toInt())
        return bmp
    }

    private fun createLikesTileBitmap(sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val fSize = sizePx.toFloat()
        val radius = fSize * 0.18f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, fSize, fSize,
                intArrayOf(0xFFE11D48.toInt(), 0xFFF43F5E.toInt(), 0xFFFB7185.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(RectF(0f, 0f, fSize, fSize), radius, radius, bgPaint)

        // Centered white heart
        val cx = fSize * 0.5f
        val cy = fSize * 0.52f
        val s = fSize * 0.22f
        val heartPath = Path().apply {
            moveTo(cx, cy + s * 1.05f)
            cubicTo(cx - s * 1.55f, cy + s * 0.15f, cx - s * 1.45f, cy - s * 1.05f, cx - s * 0.55f, cy - s * 1.05f)
            cubicTo(cx - s * 0.15f, cy - s * 1.05f, cx, cy - s * 0.72f, cx, cy - s * 0.55f)
            cubicTo(cx, cy - s * 0.72f, cx + s * 0.15f, cy - s * 1.05f, cx + s * 0.55f, cy - s * 1.05f)
            cubicTo(cx + s * 1.45f, cy - s * 1.05f, cx + s * 1.55f, cy + s * 0.15f, cx, cy + s * 1.05f)
            close()
        }
        val heartPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawPath(heartPath, heartPaint)
        return bmp
    }

    private fun createFallbackTileBitmap(sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val fSize = sizePx.toFloat()
        val radius = fSize * 0.18f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF252738.toInt()
        }
        canvas.drawRoundRect(RectF(0f, 0f, fSize, fSize), radius, radius, bgPaint)
        drawWaveformBars(canvas, fSize, 0xFF8E92B2.toInt())
        return bmp
    }

    private fun drawWaveformBars(canvas: Canvas, fSize: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = fSize * 0.062f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val heights = floatArrayOf(0.18f, 0.34f, 0.50f, 0.32f, 0.20f)
        val step = fSize * 0.125f
        val startX = fSize * 0.5f - step * 2f
        val cy = fSize * 0.5f
        for (i in heights.indices) {
            val x = startX + i * step
            val halfH = fSize * heights[i] * 0.5f
            canvas.drawLine(x, cy - halfH, x, cy + halfH, paint)
        }
    }

    private fun cacheDir(context: Context): File =
        File(context.filesDir, CACHE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    private fun trimDiskCache(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_DISK_CACHE_FILES) return
        files.sortBy { it.lastModified() }
        val toDelete = files.size - MAX_DISK_CACHE_FILES
        for (i in 0 until toDelete) {
            runCatching { files[i].delete() }
        }
    }

    private fun cacheKey(url: String, sizePx: Int): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$sizePx:$url".toByteArray())
        return buildString(32) {
            for (i in 0 until 16) {
                append(String.format("%02x", digest[i]))
            }
        }
    }
}
