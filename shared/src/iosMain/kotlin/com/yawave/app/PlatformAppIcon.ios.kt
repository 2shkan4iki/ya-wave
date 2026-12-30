package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    private var pendingVariant: AppIconVariant? = null
    private var didBecomeActiveObserver: Any? = null

    actual fun apply(variant: AppIconVariant) {
        dispatch_async(dispatch_get_main_queue()) {
            val app = UIApplication.sharedApplication
            if (!app.supportsAlternateIcons) {
                pendingVariant = null
                return@dispatch_async
            }
            ensureObserverRegistered()
            pendingVariant = variant
            applyIfActive(app, variant)
        }
    }

    private fun ensureObserverRegistered() {
        if (didBecomeActiveObserver != null) return
        didBecomeActiveObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = UIApplicationDidBecomeActiveNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) {
            val pending = pendingVariant ?: return@addObserverForName
            val app = UIApplication.sharedApplication
            if (!app.supportsAlternateIcons) {
                pendingVariant = null
                return@addObserverForName
            }
            applyIfActive(app, pending)
        }
    }

    private fun applyIfActive(app: UIApplication, variant: AppIconVariant) {
        if (app.alternateIconName == variant.iosIconName) {
            if (pendingVariant == variant) {
                pendingVariant = null
            }
            return
        }
        if (app.applicationState != UIApplicationState.UIApplicationStateActive) {
            return
        }
        app.setAlternateIconName(variant.iosIconName) { error ->
            if (error == null) {
                dispatch_async(dispatch_get_main_queue()) {
                    if (pendingVariant == variant) {
                        pendingVariant = null
                    }
                }
            }
        }
    }
}
