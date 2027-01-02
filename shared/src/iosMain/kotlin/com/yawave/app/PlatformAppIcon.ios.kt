package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    private val retryDelaysMs = longArrayOf(500L, 1500L, 3000L)

    private var lastRequestedVariant: AppIconVariant? = null
    private var pendingVariant: AppIconVariant? = null
    private var requestToken: Long = 0L
    private var didBecomeActiveObserver: Any? = null
    private var willEnterForegroundObserver: Any? = null

    actual fun apply(variant: AppIconVariant) {
        dispatch_async(dispatch_get_main_queue()) {
            val app = UIApplication.sharedApplication
            if (!app.supportsAlternateIcons) {
                lastRequestedVariant = null
                pendingVariant = null
                return@dispatch_async
            }
            ensureObserversRegistered()
            lastRequestedVariant = variant
            pendingVariant = variant
            requestToken += 1L
            val token = requestToken
            applyIfActive(app, variant, token, retryAttempt = 0)
        }
    }

    private fun ensureObserversRegistered() {
        val center = NSNotificationCenter.defaultCenter
        if (didBecomeActiveObserver == null) {
            didBecomeActiveObserver = center.addObserverForName(
                name = UIApplicationDidBecomeActiveNotification,
                `object` = null,
                queue = NSOperationQueue.mainQueue,
            ) {
                reconcileOnForegroundOrActive()
            }
        }
        if (willEnterForegroundObserver == null) {
            willEnterForegroundObserver = center.addObserverForName(
                name = UIApplicationWillEnterForegroundNotification,
                `object` = null,
                queue = NSOperationQueue.mainQueue,
            ) {
                reconcileOnForegroundOrActive()
            }
        }
    }

    private fun reconcileOnForegroundOrActive() {
        val target = pendingVariant ?: lastRequestedVariant ?: return
        val app = UIApplication.sharedApplication
        if (!app.supportsAlternateIcons) {
            lastRequestedVariant = null
            pendingVariant = null
            return
        }
        if (app.alternateIconName == target.iosIconName) {
            if (pendingVariant == target) {
                pendingVariant = null
            }
            return
        }
        pendingVariant = target
        requestToken += 1L
        val token = requestToken
        applyIfActive(app, target, token, retryAttempt = 0)
    }

    private fun applyIfActive(
        app: UIApplication,
        variant: AppIconVariant,
        token: Long,
        retryAttempt: Int,
    ) {
        if (token != requestToken || pendingVariant != variant) {
            return
        }
        if (app.alternateIconName == variant.iosIconName) {
            pendingVariant = null
            return
        }
        if (app.applicationState != UIApplicationState.UIApplicationStateActive) {
            return
        }
        app.setAlternateIconName(variant.iosIconName) { error ->
            dispatch_async(dispatch_get_main_queue()) {
                if (token != requestToken || pendingVariant != variant) {
                    return@dispatch_async
                }
                if (error == null) {
                    pendingVariant = null
                } else if (retryAttempt < retryDelaysMs.size) {
                    val delayMs = retryDelaysMs[retryAttempt]
                    val whenTime = dispatch_time(DISPATCH_TIME_NOW, delayMs * 1_000_000L)
                    dispatch_after(whenTime, dispatch_get_main_queue()) {
                        val currentApp = UIApplication.sharedApplication
                        if (token == requestToken &&
                            pendingVariant == variant &&
                            currentApp.applicationState == UIApplicationState.UIApplicationStateActive
                        ) {
                            applyIfActive(currentApp, variant, token, retryAttempt + 1)
                        }
                    }
                }
            }
        }
    }
}
