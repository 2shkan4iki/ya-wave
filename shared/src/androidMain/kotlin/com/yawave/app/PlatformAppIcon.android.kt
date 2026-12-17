package com.yawave.app

import android.content.ComponentName
import android.content.pm.PackageManager
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.state.AppIconVariant

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    actual fun apply(variant: AppIconVariant) {
        runCatching {
            val ctx = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return
            val pm = ctx.packageManager
            val pkg = ctx.packageName
            val states = AppIconVariant.entries.associateWith { entry ->
                val component = ComponentName(pkg, entry.androidAliasName)
                component to pm.getComponentEnabledSetting(component)
            }
            val alreadyMatches = states.all { (entry, pair) ->
                val enabled = when (pair.second) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> entry == AppIconVariant.Default
                    else -> false
                }
                if (entry == variant) enabled else !enabled
            }
            if (alreadyMatches) return

            // Enable the target alias before disabling others so the launcher always retains an active entry.
            val targetPair = states.getValue(variant)
            if (targetPair.second != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    targetPair.first,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            for ((entry, pair) in states) {
                if (entry == variant) continue
                if (pair.second != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        pair.first,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }
}
