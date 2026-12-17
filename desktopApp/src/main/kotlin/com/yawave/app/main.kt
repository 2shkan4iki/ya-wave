package com.yawave.app

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yawave.app.ui.shell.DesktopWindowController
import com.yawave.app.ui.shell.WindowsTitleBar
import com.yawave.app.ui.shell.initLinuxAwtNonReparentingWorkaround
import com.yawave.app.ui.shell.initWindowsAppUserModelId
import com.yawave.app.ui.shell.tryForwardToExistingLinuxInstance
import com.yawave.app.ui.shell.tryForwardToExistingWindowsInstance
import com.yawave.app.ui.shell.usesIntegratedTitleBar
import com.yawave.app.ui.state.DeepLinkBus
import com.yawave.app.ui.state.OnboardingLaunchConfig
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import com.yawave.app.update.AppUpdateManager
import java.awt.Color as AwtColor
import java.awt.Desktop
import java.awt.Dimension
import kotlin.system.exitProcess

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    initWindowsAppUserModelId()
    initLinuxAwtNonReparentingWorkaround()
    if (tryForwardToExistingWindowsInstance(args) || tryForwardToExistingLinuxInstance(args)) {
        exitProcess(0)
    }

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
        val settings = remember { createAppSettingsStorage().load() }
        val initialWindowBg = when (settings.parsedThemeMode()) {
            ThemeMode.Light -> AwtColor.WHITE
            ThemeMode.Dark, ThemeMode.System -> AwtColor.BLACK
        }
        val initialIconVariant = remember { settings.parsedAppIcon().also(PlatformAppIcon::apply) }
        val activeIconVariant by PlatformAppIcon.current.collectAsState(initialIconVariant)
        val iconImage = remember(activeIconVariant) { PlatformAppIcon.loadBufferedImage(activeIconVariant) }
        val windowIcon = remember(iconImage) { iconImage?.toComposeImageBitmap()?.let(::BitmapPainter) }
        val windowState = rememberWindowState(
            width = 1200.dp,
            height = 800.dp,
            position = WindowPosition.Aligned(Alignment.Center),
        )
        val controller = remember {
            DesktopWindowController(windowState, settings.runInBackground, settings.lang, ::exitApplication).apply {
                if (args.isNotEmpty()) handleLaunchArgs(args)
            }
        }
        DisposableEffect(controller) {
            iconImage?.let(controller.tray::install)
            controller.startLinuxSingleInstance()
            onDispose { controller.dispose() }
        }
        LaunchedEffect(iconImage) {
            iconImage?.let(controller.tray::updateIcon)
        }
        val integrated = remember { usesIntegratedTitleBar() }
        var nativeChromeActive by remember { mutableStateOf(false) }
        val requestClose = { controller.requestClose() }
        Window(
            onCloseRequest = requestClose,
            decoration = if (integrated) {
                WindowDecoration.Undecorated(
                    resizerThickness = if (nativeChromeActive || windowState.placement == WindowPlacement.Maximized) 0.dp else 5.dp,
                )
            } else WindowDecoration.SystemDefault,
            visible = controller.visible,
            state = windowState,
            title = "YaWave",
            icon = windowIcon,
        ) {
            DisposableEffect(window) {
                window.background = initialWindowBg
                window.contentPane.background = initialWindowBg
                if (integrated) window.minimumSize = Dimension(360, 420)
                nativeChromeActive = controller.attachWindow(window, installNativeChrome = integrated)
                onDispose {
                    nativeChromeActive = false
                    controller.detachWindow()
                }
            }
            App(
                onStoreChanged = controller::bind,
                windowControls = if (integrated) {
                    { hasSidebar, darkBackground ->
                        WindowsTitleBar(
                            state = windowState,
                            hasSidebar = hasSidebar,
                            darkBackground = darkBackground,
                            onClose = requestClose,
                            nativeChrome = controller.nativeChrome,
                        )
                    }
                } else null,
            )
        }
    }
}
