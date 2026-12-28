package com.yawave.app.ui.assets

import android.content.Context
import android.graphics.Typeface as AndroidTypeface
import android.os.Build
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface as ComposeTypeface
import coil3.ComponentRegistry
import java.io.File
import java.util.zip.Inflater
import java.util.zip.ZipFile

actual object PlatformAssetStorage {
    private const val YANDEX_MUSIC_PACKAGE = "ru.yandex.music"
    private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L
    private const val MAX_CACHE_FILES = 256
    private val cachePruneLock = Any()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal fun contextOrNull(): Context? = appContext

    internal fun resolveCacheDir(): File {
        val base = appContext?.cacheDir
            ?: File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        return File(base, "ya-wave-assets").apply { mkdirs() }
    }

    internal fun resolveConfigDir(): File {
        val base = appContext?.filesDir
            ?: appContext?.cacheDir
            ?: File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        return File(base, "ya-wave").apply { mkdirs() }
    }

    actual fun readFromLocalBundle(relativePath: String): ByteArray? {
        val ctx = appContext ?: return null
        val appInfo = runCatching {
            ctx.packageManager.getApplicationInfo(YANDEX_MUSIC_PACKAGE, 0)
        }.getOrNull() ?: return null

        val apkPaths = buildList {
            appInfo.sourceDir?.let(::add)
            appInfo.splitSourceDirs?.forEach(::add)
        }
        val stripped = relativePath.removePrefix("app/")
        val fileName = relativePath.substringAfterLast('/')
        val exactCandidates = listOf(
            "assets/$relativePath",
            "assets/$stripped",
            relativePath,
            stripped,
        )

        for (apkPath in apkPaths) {
            val bytes = runCatching {
                ZipFile(apkPath).use { zip ->
                    for (candidate in exactCandidates) {
                        val entry = zip.getEntry(candidate)
                        if (entry != null) {
                            return@use zip.getInputStream(entry).use { it.readBytes() }
                        }
                    }
                    // Fallback: match by filename under assets/ or res/font/
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory &&
                            (entry.name.startsWith("assets/") || entry.name.startsWith("res/font/")) &&
                            entry.name.substringAfterLast('/').equals(fileName, ignoreCase = true)
                        ) {
                            return@use zip.getInputStream(entry).use { it.readBytes() }
                        }
                    }
                    null
                }
            }.getOrNull()
            if (bytes != null) return bytes
        }
        return null
    }

    actual fun readCached(name: String): ByteArray? {
        val file = File(resolveCacheDir(), name)
        return if (file.isFile && file.canRead()) runCatching { file.readBytes() }.getOrNull() else null
    }

    actual fun writeCached(name: String, bytes: ByteArray) {
        runCatching {
            val root = resolveCacheDir()
            val dst = File(root, name)
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, "${dst.name}.part")
            tmp.writeBytes(bytes)
            tmp.renameTo(dst)
            pruneCacheIfNeeded(root, dst)
        }
    }

    private fun pruneCacheIfNeeded(root: File, keepFile: File) = synchronized(cachePruneLock) {
        val sfntDir = File(root, "sfnt").canonicalPath
        val keepPath = runCatching { keepFile.canonicalPath }.getOrNull()
        val files = root.walkTopDown()
            .onEnter { dir -> dir.canonicalPath != sfntDir }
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
    val fontsDir = File(PlatformAssetStorage.resolveCacheDir(), "sfnt").apply { mkdirs() }
    val files = variants.map { variant ->
        val file = File(fontsDir, "${variant.id}.ttf")
        if (!file.isFile || file.length() != variant.sfntBytes.size.toLong()) {
            val tmp = File(fontsDir, "${variant.id}.ttf.part")
            tmp.writeBytes(variant.sfntBytes)
            tmp.renameTo(file)
        }
        file to variant
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        FontFamily(
            files.map { (file, variant) ->
                Font(file = file, weight = variant.weight, style = variant.style)
            },
        )
    } else {
        val primary = files.first().first
        FontFamily(ComposeTypeface(AndroidTypeface.createFromFile(primary)))
    }
}.getOrNull()

actual fun ComponentRegistry.Builder.addPlatformImageDecoders() = Unit

fun trimAndroidMemoryCaches(context: Context) {
    runCatching { coil3.SingletonImageLoader.get(context).memoryCache?.clear() }
    com.yawave.app.trimAndroidRuntimeMemoryCaches()
}
