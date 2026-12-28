@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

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
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.impl.use
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSLock
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy
import platform.zlib.Z_OK
import platform.zlib.uLongfVar
import platform.zlib.uncompress

actual object PlatformAssetStorage {
    private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L
    private const val MAX_CACHE_FILES = 256

    private val memFallbackLock = NSLock()
    private val cachePruneLock = NSLock()
    private val memFallback = mutableMapOf<String, ByteArray>()
    private var memFallbackBytes: Long = 0L

    private val cacheRoot: String? by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(
            NSCachesDirectory,
            NSUserDomainMask,
            true,
        ).firstOrNull() as? String ?: return@lazy null
        val dir = "$caches/ya-wave-assets"
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        dir
    }

    actual fun readFromLocalBundle(relativePath: String): ByteArray? = null

    actual fun readCached(name: String): ByteArray? {
        val root = cacheRoot ?: run {
            memFallbackLock.lock()
            return try {
                memFallback[name]
            } finally {
                memFallbackLock.unlock()
            }
        }
        val path = "$root/$name"
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val length = data.length.toInt()
        if (length <= 0) return null
        val out = ByteArray(length)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), data.bytes, data.length)
        }
        return out
    }

    actual fun writeCached(name: String, bytes: ByteArray) {
        val root = cacheRoot
        if (root == null) {
            memFallbackLock.lock()
            try {
                memFallback.remove(name)?.let { memFallbackBytes -= it.size.toLong() }
                memFallback[name] = bytes
                memFallbackBytes += bytes.size.toLong()
                val it = memFallback.entries.iterator()
                while ((memFallback.size > MAX_CACHE_FILES || memFallbackBytes > MAX_CACHE_BYTES) && it.hasNext()) {
                    val evicted = it.next()
                    if (evicted.key == name) continue
                    memFallbackBytes -= evicted.value.size.toLong()
                    it.remove()
                }
            } finally {
                memFallbackLock.unlock()
            }
            return
        }
        val path = "$root/$name"
        val parent = path.substringBeforeLast('/', missingDelimiterValue = "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(
                path = parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        val nsData = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        nsData.writeToFile(path, atomically = true)
        pruneCacheIfNeeded(root, path)
    }

    private data class CachedFileEntry(val path: String, val size: Long, val mtime: Double)

    private fun pruneCacheIfNeeded(root: String, keepPath: String) {
        cachePruneLock.lock()
        try {
            val fm = NSFileManager.defaultManager
            val enumerator = fm.enumeratorAtPath(root) ?: return
            val entries = mutableListOf<CachedFileEntry>()
            var totalBytes = 0L
            while (true) {
                val rel = enumerator.nextObject() as? String ?: break
                val fullPath = "$root/$rel"
                val attrs = fm.attributesOfItemAtPath(fullPath, error = null) ?: continue
                if (attrs[NSFileType] as? String != NSFileTypeRegular) continue
                val size = (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
                val mtime = (attrs[NSFileModificationDate] as? NSDate)?.timeIntervalSince1970 ?: 0.0
                entries.add(CachedFileEntry(fullPath, size, mtime))
                totalBytes += size
            }
            if (entries.size <= MAX_CACHE_FILES && totalBytes <= MAX_CACHE_BYTES) return
            entries.sortBy { it.mtime }
            var remainingFiles = entries.size
            for (entry in entries) {
                if (remainingFiles <= MAX_CACHE_FILES && totalBytes <= MAX_CACHE_BYTES) break
                if (entry.path == keepPath) continue
                if (fm.removeItemAtPath(entry.path, error = null)) {
                    remainingFiles -= 1
                    totalBytes -= entry.size
                }
            }
        } finally {
            cachePruneLock.unlock()
        }
    }
}

actual fun inflateZlib(compressed: ByteArray, expectedSize: Int): ByteArray? {
    if (expectedSize < 0) return null
    if (expectedSize == 0) return ByteArray(0)
    if (compressed.isEmpty()) return null
    val out = ByteArray(expectedSize)
    val ok = memScoped {
        val destLen = alloc<uLongfVar>()
        destLen.value = expectedSize.toULong()
        compressed.usePinned { srcPin ->
            out.usePinned { dstPin ->
                val res = uncompress(
                    dstPin.addressOf(0).reinterpret(),
                    destLen.ptr,
                    srcPin.addressOf(0).reinterpret(),
                    compressed.size.toULong(),
                )
                res == Z_OK && destLen.value.toInt() == expectedSize
            }
        }
    }
    return if (ok) out else null
}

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

private class HighQualitySkiaDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    override suspend fun decode(): DecodeResult {
        val buffered = source.source()
        val bytes = try {
            buffered.readByteArray()
        } finally {
            buffered.close()
        }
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
