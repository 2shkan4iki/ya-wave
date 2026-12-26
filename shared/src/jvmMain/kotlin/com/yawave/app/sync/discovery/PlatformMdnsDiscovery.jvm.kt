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

    private data class RegisteredEntry(
        val jmdns: JmDNS,
        val info: ServiceInfo,
    )

    private val registrationMutex = Mutex()
    private val closingServiceTokens = ConcurrentHashMap<String, Any>()
    private var registeredEntries: List<RegisteredEntry> = emptyList()

    private fun launchCleanup(block: suspend () -> Unit) {
        val job = SupervisorJob()
        CoroutineScope(job + Dispatchers.IO).launch {
            try {
                block()
            } finally {
                job.cancel()
            }
        }
    }

    actual suspend fun registerService(
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    ) {
        registrationMutex.withLock {
            withContext(Dispatchers.IO) {
                unregisterLocked()
                closingServiceTokens.remove(serviceName)
                val lanAddresses = selectActiveLanInterfaces().map { it.second }
                if (lanAddresses.isEmpty()) {
                    throw IllegalStateException("Не найден активный сетевой интерфейс Wi-Fi/LAN")
                }

                val created = ArrayList<RegisteredEntry>(lanAddresses.size)
                var firstError: Throwable? = null
                for (lan in lanAddresses) {
                    val jmdns = runCatching { JmDNS.create(lan, lan.hostAddress) }.getOrElse { err ->
                        if (firstError == null) firstError = err
                        continue
                    }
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
                        created += RegisteredEntry(jmdns = jmdns, info = info)
                    } catch (t: Throwable) {
                        if (firstError == null) firstError = t
                        runCatching { jmdns.close() }
                    }
                }

                if (created.isEmpty()) {
                    throw IllegalStateException(
                        "Не удалось опубликовать комнату в локальной сети",
                        firstError,
                    )
                }
                registeredEntries = created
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
        val entries = registeredEntries
        registeredEntries = emptyList()
        if (entries.isEmpty()) return

        val tokens = entries.mapNotNull { entry ->
            entry.info.name?.let { name ->
                val token = Any()
                closingServiceTokens[name] = token
                name to token
            }
        }
        launchCleanup {
            try {
                for (entry in entries) {
                    runCatching { entry.jmdns.unregisterService(entry.info) }
                    runCatching { entry.jmdns.close() }
                }
            } finally {
                for ((name, token) in tokens) {
                    closingServiceTokens.remove(name, token)
                }
            }
        }
    }

    actual fun discoverServices(): Flow<List<MdnsServiceInfo>> = callbackFlow {
        val lanAddresses = selectActiveLanInterfaces().map { it.second }
        if (lanAddresses.isEmpty()) {
            close(IllegalStateException("Не найден активный сетевой интерфейс Wi-Fi/LAN"))
            return@callbackFlow
        }

        val instances = ArrayList<JmDNS>(lanAddresses.size)
        var firstError: Throwable? = null
        for (lan in lanAddresses) {
            val jmdns = runCatching { JmDNS.create(lan, lan.hostAddress) }.getOrElse { err ->
                if (firstError == null) firstError = err
                null
            } ?: continue
            instances += jmdns
        }
        if (instances.isEmpty()) {
            close(IllegalStateException("Не удалось запустить поиск в локальной сети", firstError))
            return@callbackFlow
        }

        val lock = Any()
        val servicesByNameAndIface = LinkedHashMap<String, LinkedHashMap<Int, MdnsServiceInfo>>()
        val listeners = ArrayList<Pair<JmDNS, ServiceListener>>(instances.size)

        fun buildSnapshotLocked(): List<MdnsServiceInfo> =
            servicesByNameAndIface.values.mapNotNull { perIface -> perIface.values.firstOrNull() }

        instances.forEachIndexed { ifaceIndex, jmdns ->
            val listener = object : ServiceListener {
                override fun serviceAdded(event: ServiceEvent) {
                    if (closingServiceTokens.containsKey(event.name)) return
                    jmdns.requestServiceInfo(event.type, event.name, true)
                }

                override fun serviceRemoved(event: ServiceEvent) {
                    val key = event.name
                    val snapshot = synchronized(lock) {
                        val perIface = servicesByNameAndIface[key] ?: return@synchronized null
                        if (perIface.remove(ifaceIndex) != null) {
                            if (perIface.isEmpty()) {
                                servicesByNameAndIface.remove(key)
                            }
                            buildSnapshotLocked()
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
                    if (closingServiceTokens.containsKey(info.name)) return
                    if (info.port !in 1..65535) return
                    val host = extractIpv4Host(info) ?: return
                    val parsed = MdnsServiceInfo(
                        serviceName = info.name,
                        host = host,
                        port = info.port,
                        txtRecords = extractTxtRecords(info),
                    )
                    // JmDNS can emit an initial serviceResolved before TXT records arrive.
                    if (parsed.txtValue("roomId").isNullOrBlank()) return
                    val snapshot = synchronized(lock) {
                        if (closingServiceTokens.containsKey(info.name)) {
                            val removed = servicesByNameAndIface.remove(info.name) != null
                            if (removed) buildSnapshotLocked() else null
                        } else {
                            val perIface = servicesByNameAndIface.getOrPut(info.name) { LinkedHashMap() }
                            perIface[ifaceIndex] = parsed
                            buildSnapshotLocked()
                        }
                    }
                    if (snapshot != null) {
                        trySend(snapshot)
                    }
                }
            }
            jmdns.addServiceListener(SERVICE_TYPE, listener)
            listeners += jmdns to listener
        }
        trySend(emptyList())

        awaitClose {
            for ((jmdns, listener) in listeners) {
                runCatching { jmdns.removeServiceListener(SERVICE_TYPE, listener) }
            }
            launchCleanup {
                for (jmdns in instances) {
                    runCatching { jmdns.close() }
                }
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
            val key = names.nextElement() ?: continue
            val value = info.getPropertyString(key) ?: continue
            result[key] = value
        }
        return result
    }

    private companion object {
        const val SERVICE_TYPE = "_yawave._tcp.local."
    }
}
