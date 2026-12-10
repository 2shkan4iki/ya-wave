package com.yawave.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import java.awt.Color as AwtColor

fun main() = application {
    val initialSettings = createAppSettingsStorage().load()
    val initialWindowBg = when (initialSettings.parsedThemeMode()) {
        ThemeMode.Light -> AwtColor.WHITE
        ThemeMode.Dark, ThemeMode.System -> AwtColor.BLACK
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
    ) {
        LaunchedEffect(window) {
            window.background = initialWindowBg
            window.contentPane.background = initialWindowBg
        }
        App()
    }
}
