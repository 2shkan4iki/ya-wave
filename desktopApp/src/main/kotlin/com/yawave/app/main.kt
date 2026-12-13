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
import com.yawave.app.ui.shell.WindowsTitleBarEffect
import com.yawave.app.ui.state.DeepLinkBus
import com.yawave.app.ui.state.OnboardingLaunchConfig
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import com.yawave.app.update.AppUpdateManager
import java.awt.Color as AwtColor
import java.awt.Desktop
import javax.imageio.ImageIO

fun main(args: Array<String>) {
    val forceOnboardingEnv = System.getenv("YAWAVE_FORCE_ONBOARDING")
        ?.trim()
        ?.lowercase() in setOf("1", "true", "yes")
    val forceOnboardingProp = System.getProperty("yawave.forceOnboarding")
        ?.trim()
        ?.lowercase() in setOf("1", "true", "yes")
    val forceOnboardingArg = args.any {
        it.equals("--onboarding", ignoreCase = true) ||
            it.equals("--force-onboarding", ignoreCase = true)
    }
    if (forceOnboardingEnv || forceOnboardingProp || forceOnboardingArg) {
        OnboardingLaunchConfig.forceShowOnboarding = true
    }

    val forceUpdateEnv = System.getenv("YAWAVE_FORCE_UPDATE")?.trim().orEmpty()
    val forceUpdateProp = System.getProperty("yawave.forceUpdate")?.trim().orEmpty()
    val forceUpdateArg = args.any {
        it.equals("--force-update", ignoreCase = true) ||
            it.equals("--fake-update", ignoreCase = true) ||
            it.equals("--test-update", ignoreCase = true)
    }
    val forceUpdateFlag = forceUpdateEnv.lowercase() in setOf("1", "true", "yes") ||
        forceUpdateProp.lowercase() in setOf("1", "true", "yes") ||
        forceUpdateArg
    if (forceUpdateFlag) {
        AppUpdateManager.simulateUpdateAvailable()
    }

    args.firstOrNull { arg ->
        arg.startsWith("https://", ignoreCase = true) ||
            arg.startsWith("http://", ignoreCase = true) ||
            arg.startsWith("yandexmusic://", ignoreCase = true) ||
            arg.startsWith("music.yandex.", ignoreCase = true)
    }?.let { DeepLinkBus.emit(it) }

    runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_URI)) {
            Desktop.getDesktop().setOpenURIHandler { event ->
                event.uri?.toString()?.let { DeepLinkBus.emit(it) }
            }
        }
    }

    application {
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
        App { WindowsTitleBarEffect(window) }
    }
    }
}
