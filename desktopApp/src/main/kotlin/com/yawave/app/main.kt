package com.yawave.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import java.awt.Color as AwtColor
import javax.imageio.ImageIO

fun main() = application {
    val initialSettings = createAppSettingsStorage().load()
    val initialWindowBg = when (initialSettings.parsedThemeMode()) {
        ThemeMode.Light -> AwtColor.WHITE
        ThemeMode.Dark, ThemeMode.System -> AwtColor.BLACK
    }

    val windowIcon = remember {
        runCatching {
            val stream = Thread.currentThread().contextClassLoader
                ?.getResourceAsStream("yawave-icon.png")
                ?: return@runCatching null
            stream.use { input ->
                ImageIO.read(input)?.toComposeImageBitmap()?.let(::BitmapPainter)
            }
        }.getOrNull()
    }

    val windowState = rememberWindowState(
        width = 1200.dp,
        height = 800.dp,
        position = WindowPosition.Aligned(Alignment.Center),
    )

    Window(
        onCloseRequest = ::exitApplication,
        state = windowState,
        title = "YaWave",
        icon = windowIcon,
    ) {
        LaunchedEffect(window) {
            window.background = initialWindowBg
            window.contentPane.background = initialWindowBg
        }
        App()
    }
}
