package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant
import java.awt.GraphicsEnvironment
import java.awt.Taskbar
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    @Volatile
    private var appliedVariant: AppIconVariant? = null
    private val _current = MutableStateFlow(AppIconVariant.Default)
    val current: StateFlow<AppIconVariant> = _current.asStateFlow()
    private val imageCache = ConcurrentHashMap<AppIconVariant, BufferedImage>()

    fun loadBufferedImage(variant: AppIconVariant): BufferedImage? {
        imageCache[variant]?.let { return it }
        val loaded = runCatching {
            val stream = PlatformAppIcon::class.java.getResourceAsStream("/icons/yawave-icon-${variant.id}.png")
                ?: PlatformAppIcon::class.java.getResourceAsStream("/yawave-icon.png")
            stream?.use(ImageIO::read)
        }.getOrNull() ?: return null
        return imageCache.putIfAbsent(variant, loaded) ?: loaded
    }

    actual fun apply(variant: AppIconVariant) {
        if (appliedVariant == variant) return
        _current.value = variant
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
        appliedVariant = variant
    }
}
