package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant
import platform.UIKit.UIApplication
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    actual fun apply(variant: AppIconVariant) {
        dispatch_async(dispatch_get_main_queue()) {
            val app = UIApplication.sharedApplication
            if (!app.supportsAlternateIcons) return@dispatch_async
            if (app.alternateIconName == variant.iosIconName) return@dispatch_async
            app.setAlternateIconName(variant.iosIconName) { _ -> }
        }
    }
}
