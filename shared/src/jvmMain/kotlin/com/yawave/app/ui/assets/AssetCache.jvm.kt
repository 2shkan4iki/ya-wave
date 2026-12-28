package com.yawave.app.ui.assets

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Precision
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.Inflater
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.impl.use

actual object PlatformAssetStorage {
    private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L
    private const val MAX_CACHE_FILES = 256
    private val cachePruneLock = Any()

    private val cacheDir: File by lazy {
        val home = System.getProperty("user.home").orEmpty()
        File(home, ".cache/ya-wave/assets").apply { mkdirs() }
    }

    private fun findAsarFile(): File? {
        val candidates = listOf(
            File("app.asar"),
            File("../app.asar"),
            File(System.getProperty("user.dir").orEmpty(), "app.asar"),
        )
        return candidates.firstOrNull { it.isFile && it.canRead() }
    }

    actual fun readFromLocalBundle(relativePath: String): ByteArray? {
        val asar = findAsarFile() ?: return null
        return runCatching { readFromAsar(asar, relativePath) }.getOrNull()
    }

    private fun readFromAsar(asar: File, relativePath: String): ByteArray? {
        RandomAccessFile(asar, "r").use { raf ->
            val headerPrefix = ByteArray(16)
            raf.readFully(headerPrefix)
            val bb = ByteBuffer.wrap(headerPrefix).order(ByteOrder.LITTLE_ENDIAN)
            bb.int // header_pickle_size
            val headerSize = bb.int
            bb.int // payload_size
            val jsonLen = bb.int
            val jsonBytes = ByteArray(jsonLen)
            raf.readFully(jsonBytes)
            val dataOffset = 8L + headerSize.toLong()
            val root = Json.parseToJsonElement(jsonBytes.decodeToString()).jsonObject

            var current: JsonObject = root
            val parts = relativePath.split('/').filter { it.isNotEmpty() }
            for (part in parts) {
                val files = current["files"]?.jsonObject ?: return null
                current = files[part]?.jsonObject ?: return null
            }
            val offset = current["offset"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
            val size = current["size"]?.jsonPrimitive?.content?.toIntOrNull() ?: return null
            val out = ByteArray(size)
            raf.seek(dataOffset + offset)
            raf.readFully(out)
            return out
        }
    }

    actual fun readCached(name: String): ByteArray? {
        val file = File(cacheDir, name)
        return if (file.isFile && file.canRead()) runCatching { file.readBytes() }.getOrNull() else null
    }

    actual fun writeCached(name: String, bytes: ByteArray) {
        runCatching {
            val dst = File(cacheDir, name)
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, "${dst.name}.part")
            try {
                tmp.writeBytes(bytes)
                Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            pruneCacheIfNeeded(cacheDir, dst)
        }
    }

    private fun pruneCacheIfNeeded(root: File, keepFile: File) = synchronized(cachePruneLock) {
        val keepPath = runCatching { keepFile.canonicalPath }.getOrNull()
        val files = root.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".part") }
            .toMutableList()
        var totalBytes = files.sumOf { it.length() }
        if (files.size <= MAX_CACHE_FILES && totalBytes <= MAX_CACHE_BYTES) return@synchronized
        files.sortBy { it.lastModified() }
        var remainingFiles = files.size
        for (file in files) {
            if (remainingFiles <= MAX_CACHE_FILES && totalBytes <= MAX_CACHE_BYTES) break
            if (keepPath != null && runCatching { file.canonicalPath }.getOrNull() == keepPath) continue
            val len = file.length()
            if (file.delete()) {
                remainingFiles -= 1
                totalBytes -= len
            }
        }
    }
}

actual fun inflateZlib(compressed: ByteArray, expectedSize: Int): ByteArray? = runCatching {
    val inflater = Inflater()
    try {
        inflater.setInput(compressed)
        val out = ByteArray(expectedSize)
        var total = 0
        while (total < expectedSize && !inflater.finished()) {
            val read = inflater.inflate(out, total, expectedSize - total)
            if (read == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            } else {
                total += read
            }
        }
        if (total == expectedSize) out else null
    } finally {
        inflater.end()
    }
}.getOrNull()

actual fun createFontFamilyFromSfnt(
    familyName: String,
    variants: List<FontVariantBytes>,
): FontFamily? = runCatching {
    if (variants.isEmpty()) return null
    FontFamily(
        variants.map { variant ->
            Font(
                identity = "$familyName-${variant.id}",
                data = variant.sfntBytes,
                weight = variant.weight,
                style = variant.style,
            )
        },
    )
}.getOrNull()

/**
 * High-quality Skia image decoder using bicubic/mipmapped downscaling for crisp covers on Desktop.
 */
private class HighQualitySkiaDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    override suspend fun decode(): DecodeResult {
        val bytes = source.source().use { it.readByteArray() }
        val skiaImage = SkiaImage.makeFromEncoded(bytes)
        val bitmap: Bitmap
        val isSampled: Boolean
        try {
            val srcW = skiaImage.width
            val srcH = skiaImage.height
            val dst = DecodeUtils.computeDstSize(
                srcWidth = srcW,
                srcHeight = srcH,
                targetSize = options.size,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
            var multiplier = DecodeUtils.computeSizeMultiplier(
                srcWidth = srcW,
                srcHeight = srcH,
                dstWidth = dst.first,
                dstHeight = dst.second,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
            if (options.precision == Precision.INEXACT) {
                multiplier = multiplier.coerceAtMost(1.0)
            }
            val outW = (multiplier * srcW).toInt().coerceAtLeast(1)
            val outH = (multiplier * srcH).toInt().coerceAtLeast(1)
            bitmap = Bitmap()
            bitmap.allocN32Pixels(outW, outH)
            Canvas(bitmap).use { canvas ->
                canvas.drawImageRect(
                    image = skiaImage,
                    src = Rect.makeWH(srcW.toFloat(), srcH.toFloat()),
                    dst = Rect.makeWH(outW.toFloat(), outH.toFloat()),
                    samplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                    paint = null,
                    strict = true,
                )
            }
            bitmap.setImmutable()
            isSampled = bitmap.width < srcW || bitmap.height < srcH
        } finally {
            skiaImage.close()
        }
        return DecodeResult(
            image = bitmap.asImage(),
            isSampled = isSampled,
        )
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            if (result.mimeType?.equals("image/svg+xml", ignoreCase = true) == true) {
                return null
            }
            return HighQualitySkiaDecoder(result.source, options)
        }
    }
}

actual fun ComponentRegistry.Builder.addPlatformImageDecoders() {
    add(HighQualitySkiaDecoder.Factory())
}
