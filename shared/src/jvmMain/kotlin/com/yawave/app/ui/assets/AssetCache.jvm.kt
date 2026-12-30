package com.yawave.app.ui.assets

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import coil3.ComponentRegistry
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

actual fun ComponentRegistry.Builder.addPlatformImageDecoders() {
    add(HighQualitySkiaDecoder.Factory())
}
