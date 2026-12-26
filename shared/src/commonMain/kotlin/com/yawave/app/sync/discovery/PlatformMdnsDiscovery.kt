package com.yawave.app.sync.discovery

import kotlinx.coroutines.flow.Flow

expect class PlatformMdnsDiscovery() {
    val isSupported: Boolean
    suspend fun registerService(serviceName: String, port: Int, txtRecords: Map<String, String>)
    suspend fun unregisterService()
    fun discoverServices(): Flow<List<MdnsServiceInfo>>
}
