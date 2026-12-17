package com.yawave.app

import com.yawave.app.ui.state.AppIconVariant

expect object PlatformAppIcon {
    val isSupported: Boolean
    fun apply(variant: AppIconVariant)
}
