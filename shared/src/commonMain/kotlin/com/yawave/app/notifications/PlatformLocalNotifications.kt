package com.yawave.app.notifications

import com.yawave.app.ui.state.PersistedSettings

expect object PlatformLocalNotifications {
    suspend fun permissionState(): NotificationPermissionState
    suspend fun requestPermission(): NotificationPermissionState
    fun openSystemSettings(): Boolean
    fun show(payload: LocalNotificationPayload): Boolean
    fun refreshBackgroundSchedule(settings: PersistedSettings)
    fun cancelBackgroundSchedule()
}
