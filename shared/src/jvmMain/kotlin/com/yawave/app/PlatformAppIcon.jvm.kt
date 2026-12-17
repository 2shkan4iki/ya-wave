package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant
import java.awt.GraphicsEnvironment
import java.awt.Taskbar
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    private val _current = MutableStateFlow(AppIconVariant.Default)
    val current: StateFlow<AppIconVariant> = _current.asStateFlow()

    fun loadBufferedImage(variant: AppIconVariant): BufferedImage? = runCatching {
        val stream = PlatformAppIcon::class.java.getResourceAsStream("/icons/yawave-icon-${variant.id}.png")
            ?: PlatformAppIcon::class.java.getResourceAsStream("/yawave-icon.png")
        stream?.use(ImageIO::read)
    }.getOrNull()

    actual fun apply(variant: AppIconVariant) {
        _current.value = variant
        if (GraphicsEnvironment.isHeadless()) return
        runCatching {
            if (Taskbar.isTaskbarSupported()) {
                val taskbar = Taskbar.getTaskbar()
                if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                    loadBufferedImage(variant)?.let { taskbar.iconImage = it }
                }
            }
        }
    }
}
