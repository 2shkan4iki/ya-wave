package com.yawave.app.sync.discovery

import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

actual class PlatformMdnsDiscovery actual constructor() {
    actual val isSupported: Boolean = true

    private val registrationMutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closingServiceNames = ConcurrentHashMap.newKeySet<String>()
    private var registeredJmdns: JmDNS? = null
    private var registeredInfo: ServiceInfo? = null

    actual suspend fun registerService(
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    ) {
        registrationMutex.withLock {
            withContext(Dispatchers.IO) {
                unregisterLocked()
                val lan = selectActiveLanInterface()?.second ?: return@withContext
                val jmdns = JmDNS.create(lan, lan.hostAddress)
                val info = ServiceInfo.create(
                    SERVICE_TYPE,
                    serviceName,
                    port,
                    0,
                    0,
                    txtRecords,
                )
                try {
                    jmdns.registerService(info)
                } catch (t: Throwable) {
                    runCatching { jmdns.close() }
                    throw t
                }
                registeredJmdns = jmdns
                registeredInfo = info
            }
        }
    }

    actual suspend fun unregisterService() {
        registrationMutex.withLock {
            withContext(Dispatchers.IO) {
                unregisterLocked()
            }
        }
    }

    private fun unregisterLocked() {
        val info = registeredInfo
        val jmdns = registeredJmdns
        registeredInfo = null
        registeredJmdns = null
        if (jmdns != null) {
            val serviceName = info?.name
            if (serviceName != null) {
                closingServiceNames.add(serviceName)
            }
            cleanupScope.launch {
                try {
                    if (info != null) {
                        runCatching { jmdns.unregisterService(info) }
                    }
                    runCatching { jmdns.close() }
                } finally {
                    if (serviceName != null) {
                        closingServiceNames.remove(serviceName)
                    }
                }
            }
        }
    }

    actual fun discoverServices(): Flow<List<MdnsServiceInfo>> = callbackFlow {
        val lan = selectActiveLanInterface()?.second
        if (lan == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val jmdns = runCatching { JmDNS.create(lan, lan.hostAddress) }.getOrNull()
        if (jmdns == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val lock = Any()
        val servicesByKey = LinkedHashMap<String, MdnsServiceInfo>()

        val listener = object : ServiceListener {
            override fun serviceAdded(event: ServiceEvent) {
                if (closingServiceNames.contains(event.name)) return
                jmdns.requestServiceInfo(event.type, event.name, true)
            }

            override fun serviceRemoved(event: ServiceEvent) {
                val key = event.name
                val snapshot = synchronized(lock) {
                    if (servicesByKey.remove(key) != null) {
                        servicesByKey.values.toList()
                    } else {
                        null
                    }
                }
                if (snapshot != null) {
                    trySend(snapshot)
                }
            }

            override fun serviceResolved(event: ServiceEvent) {
                val info = event.info ?: return
                if (closingServiceNames.contains(info.name)) return
                val host = extractIpv4Host(info) ?: return
                val parsed = MdnsServiceInfo(
                    serviceName = info.name,
                    host = host,
                    port = info.port,
                    txtRecords = extractTxtRecords(info),
                )
                val snapshot = synchronized(lock) {
                    if (closingServiceNames.contains(info.name)) {
                        if (servicesByKey.remove(info.name) != null) {
                            servicesByKey.values.toList()
                        } else {
                            null
                        }
                    } else {
                        servicesByKey[info.name] = parsed
                        servicesByKey.values.toList()
                    }
                }
                if (snapshot != null) {
                    trySend(snapshot)
                }
            }
        }

        jmdns.addServiceListener(SERVICE_TYPE, listener)
        trySend(emptyList())

        awaitClose {
            runCatching { jmdns.removeServiceListener(SERVICE_TYPE, listener) }
            cleanupScope.launch {
                runCatching { jmdns.close() }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun extractIpv4Host(info: ServiceInfo): String? {
        val inet4 = info.inet4Addresses
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
        if (!inet4.isNullOrBlank()) return inet4

        val hostAddr = info.hostAddresses
            .firstOrNull { it.isNotBlank() && !it.startsWith("127.") && !it.contains(':') }
        if (!hostAddr.isNullOrBlank()) return hostAddr

        return info.server?.trimEnd('.')?.takeIf { it.isNotBlank() }
    }

    private fun extractTxtRecords(info: ServiceInfo): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val names = info.propertyNames
        while (names.hasMoreElements()) {
            val key = names.nextElement()?.toString() ?: continue
            val value = info.getPropertyString(key) ?: continue
            result[key] = value
        }
        return result
    }

    private companion object {
        const val SERVICE_TYPE = "_yawave._tcp.local."
    }
}
