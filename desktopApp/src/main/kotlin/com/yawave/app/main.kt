package com.yawave.app

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yawave.app.ui.assets.clearYaWaveImageMemoryCache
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
import com.yawave.app.ui.theme.isNewYearSeasonNow
import com.yawave.app.ui.theme.resolveEffectiveAppIcon
import com.yawave.app.update.AppUpdateManager
import java.awt.AWTEvent
import java.awt.Color as AwtColor
import java.awt.Component
import java.awt.Container
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.event.AWTEventListener
import java.awt.event.ContainerEvent
import java.awt.event.WindowEvent
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.RootPaneContainer
import javax.swing.UIManager
import javax.swing.plaf.ColorUIResource
import kotlin.system.exitProcess
import org.jetbrains.skia.Graphics

private const val SKIA_GPU_RESOURCE_CACHE_LIMIT_BYTES = 32L * 1024L * 1024L
private const val SKIA_CPU_RESOURCE_CACHE_LIMIT_BYTES = 16 * 1024 * 1024
private const val SKIA_FONT_CACHE_LIMIT_BYTES = 4 * 1024 * 1024

private fun applyBackgroundRecursively(component: Component, bg: AwtColor) {
    component.background = bg
    if (component is RootPaneContainer) {
        component.rootPane?.let { rootPane ->
            rootPane.background = bg
            rootPane.layeredPane?.background = bg
            rootPane.contentPane?.background = bg
        }
    }
    if (component is Container) {
        for (child in component.components) {
            applyBackgroundRecursively(child, bg)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    runCatching {
        Graphics.resourceCacheTotalLimit = SKIA_CPU_RESOURCE_CACHE_LIMIT_BYTES
        Graphics.fontCacheLimit = SKIA_FONT_CACHE_LIMIT_BYTES
    }
    initWindowsAppUserModelId()
    initLinuxAwtNonReparentingWorkaround()
    if (tryForwardToExistingWindowsInstance(args) || tryForwardToExistingLinuxInstance(args)) {
        exitProcess(0)
    }

    val initialSettings = createAppSettingsStorage().load()
    val initialWinter = isNewYearSeasonNow() && initialSettings.newYearThemeEnabled
    val initialWindowBg = when (initialSettings.parsedThemeMode()) {
        ThemeMode.Light -> if (initialWinter) AwtColor(0xEE, 0xF6, 0xFC) else AwtColor.WHITE
        ThemeMode.Dark, ThemeMode.System -> if (initialWinter) AwtColor(0x05, 0x0B, 0x14) else AwtColor.BLACK
    }

    val isMacOs = System.getProperty("os.name").orEmpty().let {
        it.contains("mac", ignoreCase = true) || it.contains("darwin", ignoreCase = true)
    }
    if (isMacOs) {
        when (initialSettings.parsedThemeMode()) {
            ThemeMode.Dark -> System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua")
            ThemeMode.Light -> System.setProperty("apple.awt.application.appearance", "NSAppearanceNameAqua")
            ThemeMode.System -> System.setProperty("apple.awt.application.appearance", "system")
        }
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
            arg.startsWith("yawave-sync://", ignoreCase = true) ||
            arg.startsWith("music.yandex.", ignoreCase = true)
    }?.let { DeepLinkBus.emit(it) }

    runCatching {
        val uiBg = ColorUIResource(initialWindowBg)
        listOf(
            "Panel.background",
            "RootPane.background",
            "Viewport.background",
            "Frame.background",
            "OptionPane.background",
            "Label.background",
            "ScrollPane.background",
            "Window.background",
            "control",
        ).forEach { key ->
            UIManager.put(key, uiBg)
        }
    }

    val startupAwtListener = AWTEventListener { event ->
        when (event) {
            is WindowEvent -> {
                if (event.id == WindowEvent.WINDOW_OPENED) {
                    (event.window ?: event.source as? AwtWindow)?.let { win ->
                        applyBackgroundRecursively(win, initialWindowBg)
                    }
                }
            }
            is ContainerEvent -> {
                if (event.id == ContainerEvent.COMPONENT_ADDED) {
                    (event.container as? AwtWindow)?.let { win ->
                        if (win.background != initialWindowBg) {
                            win.background = initialWindowBg
                        }
                    }
                    event.child?.let { applyBackgroundRecursively(it, initialWindowBg) }
                }
            }
        }
    }
    runCatching {
        Toolkit.getDefaultToolkit().addAWTEventListener(
            startupAwtListener,
            AWTEvent.WINDOW_EVENT_MASK or AWTEvent.CONTAINER_EVENT_MASK,
        )
    }
    val startupListenerRemoved = AtomicBoolean(false)
    val removeStartupAwtListener = {
        if (startupListenerRemoved.compareAndSet(false, true)) {
            runCatching { Toolkit.getDefaultToolkit().removeAWTEventListener(startupAwtListener) }
        }
    }

    runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_URI)) {
            Desktop.getDesktop().setOpenURIHandler { event ->
                event.uri?.toString()?.let { DeepLinkBus.emit(it) }
            }
        }
    }

    application {
        val initialIconVariant = remember {
            resolveEffectiveAppIcon(
                appIcon = initialSettings.parsedAppIcon(),
                appIconUserSelected = initialSettings.appIconUserSelected,
                isNewYearThemeActive = isNewYearSeasonNow() && initialSettings.newYearThemeEnabled,
            ).also(PlatformAppIcon::apply)
        }
        val activeIconVariant by PlatformAppIcon.current.collectAsState(initialIconVariant)
        val iconImage = remember(activeIconVariant) { PlatformAppIcon.loadBufferedImage(activeIconVariant) }
        val multiSizeIcons = remember(activeIconVariant) { PlatformAppIcon.loadMultiSizeImages(activeIconVariant) }
        val trayImage = remember(activeIconVariant, iconImage) {
            PlatformAppIcon.loadTrayImage(activeIconVariant) ?: iconImage
        }
        val windowIcon = remember(iconImage) { iconImage?.toComposeImageBitmap()?.let(::BitmapPainter) }
        val windowState = rememberWindowState(
            width = 1200.dp,
            height = 800.dp,
            position = WindowPosition.Aligned(Alignment.Center),
        )
        val controller = remember {
            DesktopWindowController(windowState, initialSettings.runInBackground, initialSettings.lang, ::exitApplication).apply {
                if (args.isNotEmpty()) handleLaunchArgs(args)
            }
        }
        DisposableEffect(controller) {
            trayImage?.let(controller.tray::install)
            controller.startLinuxSingleInstance()
            onDispose {
                removeStartupAwtListener()
                controller.dispose()
            }
        }
        LaunchedEffect(trayImage) {
            trayImage?.let(controller.tray::updateIcon)
        }
        val integrated = remember { usesIntegratedTitleBar() }
        var nativeChromeActive by remember { mutableStateOf(false) }
        val gpuCacheLimitApplied = remember { AtomicBoolean(false) }
        val pendingGpuPurge = remember { AtomicBoolean(false) }
        var gpuPurgeTick by remember { mutableIntStateOf(0) }
        var onBeforeHide by remember { mutableStateOf<(() -> Unit)?>(null) }
        val purgeDesktopCaches = remember {
            {
                runCatching { Graphics.purgeAllCaches() }
                clearYaWaveImageMemoryCache()
            }
        }
        LaunchedEffect(controller.visible, windowState.isMinimized) {
            if (!controller.visible || windowState.isMinimized) {
                gpuCacheLimitApplied.set(false)
                purgeDesktopCaches()
            } else {
                pendingGpuPurge.set(false)
                gpuCacheLimitApplied.set(false)
            }
        }
        val requestClose = {
            onBeforeHide?.invoke()
            controller.requestClose()
        }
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
                applyBackgroundRecursively(window, initialWindowBg)
                if (integrated) window.minimumSize = Dimension(360, 420)
                nativeChromeActive = controller.attachWindow(window, installNativeChrome = integrated)
                onBeforeHide = {
                    if (controller.visible) {
                        pendingGpuPurge.set(true)
                        gpuPurgeTick++
                        Snapshot.sendApplyNotifications()
                        runCatching { window.renderImmediately() }
                        pendingGpuPurge.set(false)
                    }
                    purgeDesktopCaches()
                }
                removeStartupAwtListener()
                onDispose {
                    onBeforeHide = null
                    nativeChromeActive = false
                    controller.detachWindow()
                }
            }
            LaunchedEffect(window, activeIconVariant, nativeChromeActive) {
                val awtIcons = multiSizeIcons.ifEmpty { listOfNotNull(iconImage) }
                if (awtIcons.isNotEmpty()) {
                    runCatching { window.iconImages = awtIcons }
                }
                if (nativeChromeActive) {
                    val small = multiSizeIcons.firstOrNull { it.width == 16 } ?: iconImage
                    val big = multiSizeIcons.firstOrNull { it.width == 48 } ?: iconImage
                    if (small != null && big != null) {
                        controller.nativeChrome.applyWindowIcons(small, big)
                    }
                }
            }
            Layout(
                content = {
                    App(
                        onStoreChanged = controller::bind,
                        isWindowVisible = controller.visible && !windowState.isMinimized,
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
                },
                modifier = Modifier.drawWithContent {
                    @Suppress("UNUSED_EXPRESSION")
                    gpuPurgeTick
                    if (gpuCacheLimitApplied.compareAndSet(false, true)) {
                        drawIntoCanvas { canvas ->
                            canvas.skiaCanvas.recordingContext?.let { ctx ->
                                runCatching { ctx.resourceCacheLimit = SKIA_GPU_RESOURCE_CACHE_LIMIT_BYTES }
                            }
                        }
                    }
                    drawContent()
                    if (pendingGpuPurge.compareAndSet(true, false)) {
                        drawIntoCanvas { canvas ->
                            canvas.skiaCanvas.recordingContext?.let { ctx ->
                                runCatching {
                                    ctx.resourceCacheLimit = 0L
                                    ctx.flush()
                                }
                            }
                        }
                        gpuCacheLimitApplied.set(false)
                    }
                },
            ) { measurables, constraints ->
                val placeables = measurables.map { it.measure(constraints) }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeables.forEach { it.place(0, 0) }
                }
            }
        }
    }
}
