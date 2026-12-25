package com.yawave.app

import android.content.ComponentName
import android.content.pm.PackageManager
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.state.AppIconVariant

actual object PlatformAppIcon {
    actual val isSupported: Boolean = true

    @Volatile
    private var pendingVariant: AppIconVariant? = null

    actual fun apply(variant: AppIconVariant) {
        runCatching {
            val ctx = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return
            if (isAlreadyActive(ctx, variant)) {
                pendingVariant = null
                return
            }
            // Disabling the active launcher <activity-alias> while the Activity is in the
            // foreground causes Android 10-16+ to force-close/kill the process even with
            // DONT_KILL_APP. Defer the alias switch until MainActivity.onStop().
            pendingVariant = variant
        }
    }

    fun flushPendingApply() {
        val variant = pendingVariant ?: return
        pendingVariant = null
        applyImmediately(variant)
    }

    private fun isAlreadyActive(ctx: android.content.Context, variant: AppIconVariant): Boolean {
        val pm = ctx.packageManager
        val pkg = ctx.packageName
        return AppIconVariant.entries.all { entry ->
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, entry.androidAliasName))
            val enabled = when (state) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> entry == AppIconVariant.Default
                else -> false
            }
            if (entry == variant) enabled else !enabled
        }
    }

    private fun applyImmediately(variant: AppIconVariant) {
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
