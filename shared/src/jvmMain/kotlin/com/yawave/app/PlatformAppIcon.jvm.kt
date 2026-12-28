package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.image.BufferedImage
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    private val ICON_SIZES = intArrayOf(16, 20, 24, 32, 48, 64, 128, 256)

    @Volatile
    private var appliedVariant: AppIconVariant? = null

    @Volatile
    private var latestLinuxSyncVariant: AppIconVariant? = null

    private val _current = MutableStateFlow(AppIconVariant.Default)
    val current: StateFlow<AppIconVariant> = _current.asStateFlow()
    private val imageCache = ConcurrentHashMap<AppIconVariant, BufferedImage>()
    private val multiSizeCache = ConcurrentHashMap<AppIconVariant, List<BufferedImage>>()
    private val linuxIconSyncExecutor = ThreadPoolExecutor(
        1,
        1,
        15L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
    ) { runnable ->
        Thread(runnable, "yawave-linux-icon-sync").apply { isDaemon = true }
    }.apply {
        allowCoreThreadTimeOut(true)
    }

    private fun openIconStream(variant: AppIconVariant): InputStream? =
        PlatformAppIcon::class.java.getResourceAsStream("/icons/yawave-icon-${variant.id}.png")
            ?: PlatformAppIcon::class.java.getResourceAsStream("/yawave-icon.png")

    fun loadBufferedImage(variant: AppIconVariant): BufferedImage? {
        imageCache[variant]?.let { return it }
        val loaded = runCatching {
            openIconStream(variant)?.use(ImageIO::read)
        }.getOrNull() ?: return null
        return imageCache.putIfAbsent(variant, loaded) ?: loaded
    }

    fun loadMultiSizeImages(variant: AppIconVariant): List<BufferedImage> {
        multiSizeCache[variant]?.let { return it }
        val source = loadBufferedImage(variant) ?: return emptyList()
        val images = ICON_SIZES.map { size -> downscaleProgressive(source, size) }
        return multiSizeCache.putIfAbsent(variant, images) ?: images
    }

    fun loadTrayImage(variant: AppIconVariant): BufferedImage? =
        loadMultiSizeImages(variant).firstOrNull { it.width == 64 } ?: loadBufferedImage(variant)

    private fun downscaleProgressive(source: BufferedImage, targetSize: Int): BufferedImage {
        if (source.width == targetSize && source.height == targetSize && source.type == BufferedImage.TYPE_INT_ARGB) {
            return source
        }
        var current = source
        var w = current.width
        var h = current.height
        while (w / 2 >= targetSize && h / 2 >= targetSize) {
            w = maxOf(targetSize, w / 2)
            h = maxOf(targetSize, h / 2)
            current = drawScaled(current, w, h)
        }
        return if (w == targetSize && h == targetSize && current.type == BufferedImage.TYPE_INT_ARGB) {
            current
        } else {
            drawScaled(current, targetSize, targetSize)
        }
    }

    private fun drawScaled(src: BufferedImage, width: Int, height: Int): BufferedImage {
        val dst = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = dst.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.drawImage(src, 0, 0, width, height, null)
        } finally {
            g.dispose()
        }
        return dst
    }

    private fun syncLinuxDesktopIconAsync(variant: AppIconVariant) {
        val osName = System.getProperty("os.name").orEmpty()
        if (!osName.startsWith("Linux", ignoreCase = true)) return
        if (!System.getenv("FLATPAK_ID").isNullOrBlank()) return
        val userHome = System.getProperty("user.home").orEmpty().trim()
        if (userHome.isEmpty()) return

        latestLinuxSyncVariant = variant
        runCatching {
            linuxIconSyncExecutor.execute {
                if (latestLinuxSyncVariant != variant) return@execute
                runCatching {
                    val dataHome = System.getenv("XDG_DATA_HOME")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let(Path::of)
                        ?: Path.of(userHome, ".local", "share")
                    val hicolorDir = dataHome.resolve("icons").resolve("hicolor")

                    val png512 = openIconStream(variant)?.use(InputStream::readBytes)
                    if (png512 != null && png512.isNotEmpty()) {
                        writeIconAtomically(
                            hicolorDir.resolve("512x512").resolve("apps").resolve("ya-wave.png"),
                            png512,
                        )
                        writeIconAtomically(
                            hicolorDir.resolve("512x512").resolve("apps").resolve("ya-wave-${variant.id}.png"),
                            png512,
                        )
                    }

                    val img256 = loadMultiSizeImages(variant).firstOrNull { it.width == 256 }
                    val variantIcon256 = hicolorDir.resolve("256x256").resolve("apps").resolve("ya-wave-${variant.id}.png")
                    if (img256 != null) {
                        writeBufferedImageAtomically(
                            hicolorDir.resolve("256x256").resolve("apps").resolve("ya-wave.png"),
                            img256,
                        )
                        writeBufferedImageAtomically(variantIcon256, img256)
                    }

                    val indexTheme = hicolorDir.resolve("index.theme")
                    if (!Files.exists(indexTheme)) {
                        val systemIndexTheme = Path.of("/usr/share/icons/hicolor/index.theme")
                        if (Files.exists(systemIndexTheme)) {
                            runCatching {
                                Files.createDirectories(hicolorDir)
                                Files.copy(systemIndexTheme, indexTheme, StandardCopyOption.REPLACE_EXISTING)
                            }
                        }
                    }

                    val iconPathForDesktop = when {
                        Files.exists(variantIcon256) -> variantIcon256.toString()
                        else -> hicolorDir.resolve("512x512").resolve("apps").resolve("ya-wave-${variant.id}.png").toString()
                    }
                    syncLinuxDesktopEntry(dataHome, iconPathForDesktop)

                    if (latestLinuxSyncVariant == variant) {
                        runCatching {
                            val process = ProcessBuilder(
                                "gtk-update-icon-cache",
                                "-f",
                                "-t",
                                hicolorDir.toString(),
                            )
                                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                .redirectError(ProcessBuilder.Redirect.DISCARD)
                                .start()
                            process.waitFor(5, TimeUnit.SECONDS)
                        }
                    }
                }
            }
        }
    }

    private fun syncLinuxDesktopEntry(dataHome: Path, iconPath: String) {
        val userAppsDir = dataHome.resolve("applications")
        val userDesktop = userAppsDir.resolve("ya-wave.desktop")
        val sourceDesktop = when {
            Files.exists(userDesktop) -> userDesktop
            Files.exists(Path.of("/usr/share/applications/ya-wave.desktop")) ->
                Path.of("/usr/share/applications/ya-wave.desktop")
            else -> return
        }
        runCatching {
            val lines = Files.readAllLines(sourceDesktop)
            var replaced = false
            val updated = lines.map { line ->
                if (line.startsWith("Icon=")) {
                    replaced = true
                    "Icon=$iconPath"
                } else {
                    line
                }
            }.let { if (replaced) it else it + "Icon=$iconPath" }
            writeIconAtomically(userDesktop, (updated.joinToString("\n") + "\n").toByteArray())
        }
    }

    private fun writeBufferedImageAtomically(target: Path, image: BufferedImage) {
        Files.createDirectories(target.parent)
        val tmp = Files.createTempFile(target.parent, "ya-wave-256", ".tmp")
        try {
            ImageIO.write(image, "png", tmp.toFile())
            tmp.toFile().setReadable(true, false)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    private fun writeIconAtomically(target: Path, bytes: ByteArray) {
        Files.createDirectories(target.parent)
        val tmp = Files.createTempFile(target.parent, "ya-wave-icon", ".tmp")
        try {
            Files.write(tmp, bytes)
            tmp.toFile().setReadable(true, false)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    actual fun apply(variant: AppIconVariant) {
        if (appliedVariant == variant) return
        _current.value = variant
        imageCache.keys.removeIf { it != variant }
        multiSizeCache.keys.removeIf { it != variant }
        if (!GraphicsEnvironment.isHeadless()) {
            runCatching {
                if (Taskbar.isTaskbarSupported()) {
                    val taskbar = Taskbar.getTaskbar()
                    if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                        loadBufferedImage(variant)?.let { taskbar.iconImage = it }
                    }
                }
            }
        }
        syncLinuxDesktopIconAsync(variant)
        appliedVariant = variant
    }
}
