package com.yawave.app.sync.discovery

expect class PlatformHotspotController() {
    val canStartProgrammaticHotspot: Boolean
    val canJoinHotspotProgrammatically: Boolean

    suspend fun startLocalOnlyHotspot(): Result<LocalHotspotInfo>
    suspend fun stopLocalOnlyHotspot()
    suspend fun joinHotspot(ssid: String, passphrase: String): HotspotJoinResult
    suspend fun leaveHotspot(ssid: String)
}
