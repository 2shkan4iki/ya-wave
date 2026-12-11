package com.yawave.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberPlatformShare(): (url: String, title: String?) -> Boolean = remember {
    { url, _ ->
        runCatching {
            val presenter = findTopViewController() ?: return@runCatching false
            val activityController = UIActivityViewController(
                activityItems = listOf(url),
                applicationActivities = null,
            )
            activityController.popoverPresentationController?.let { popover ->
                popover.sourceView = presenter.view
                popover.sourceRect = presenter.view.bounds.useContents {
                    CGRectMake(size.width / 2.0, size.height / 2.0, 1.0, 1.0)
                }
                popover.permittedArrowDirections = 0uL
            }
            presenter.presentViewController(activityController, animated = true, completion = null)
            true
        }.getOrDefault(false)
    }
}

private fun findTopViewController(): UIViewController? {
    val scenes = UIApplication.sharedApplication.connectedScenes
    val windowScene = scenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
    val windows = windowScene?.windows ?: emptyList<Any?>()
    val keyWindow = windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
        ?: windows.firstOrNull { it is UIWindow } as? UIWindow
    var top = keyWindow?.rootViewController ?: return null
    while (true) {
        val next = top.presentedViewController ?: break
        top = next
    }
    return top
}
