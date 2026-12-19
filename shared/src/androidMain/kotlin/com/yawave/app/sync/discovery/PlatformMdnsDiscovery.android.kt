package com.yawave.app.sync.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

actual class PlatformMdnsDiscovery actual constructor() {
    actual val isSupported: Boolean = true

    private val registrationMutex = Mutex()
    private var activeRegistrationListener: NsdManager.RegistrationListener? = null

    actual suspend fun registerService(
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    ) {
        registrationMutex.withLock {
            val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return@withLock
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@withLock

            withContext(Dispatchers.IO) {
                unregisterLocked(nsdManager)
            }

            val serviceInfo = NsdServiceInfo().apply {
                this.serviceName = serviceName
                this.serviceType = SERVICE_TYPE
                this.port = port
                txtRecords.forEach { (key, value) ->
                    runCatching { setAttribute(key, value) }
                }
            }

            suspendCancellableCoroutine { cont ->
                val finished = AtomicBoolean(false)
                val listener = object : NsdManager.RegistrationListener {
                    override fun onServiceRegistered(registeredInfo: NsdServiceInfo) {
                        if (finished.compareAndSet(false, true)) {
                            cont.resume(Unit)
                        }
                    }

                    override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        if (activeRegistrationListener === this) {
                            activeRegistrationListener = null
                        }
                        if (finished.compareAndSet(false, true)) {
                            cont.resume(Unit)
                        }
                    }

                    override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                        if (activeRegistrationListener === this) {
                            activeRegistrationListener = null
                        }
                    }

                    override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        if (activeRegistrationListener === this) {
                            activeRegistrationListener = null
                        }
                    }
                }
                activeRegistrationListener = listener
                cont.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) {
                        runCatching { nsdManager.unregisterService(listener) }
                        if (activeRegistrationListener === listener) {
                            activeRegistrationListener = null
                        }
                    }
                }
                try {
                    nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
                } catch (_: SecurityException) {
                    activeRegistrationListener = null
                    if (finished.compareAndSet(false, true)) cont.resume(Unit)
                } catch (_: Throwable) {
                    activeRegistrationListener = null
                    if (finished.compareAndSet(false, true)) cont.resume(Unit)
                }
            }
        }
    }

    actual suspend fun unregisterService() {
        registrationMutex.withLock {
            val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return@withLock
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@withLock
            withContext(Dispatchers.IO) {
                unregisterLocked(nsdManager)
            }
        }
    }

    private fun unregisterLocked(nsdManager: NsdManager) {
        val listener = activeRegistrationListener
        activeRegistrationListener = null
        if (listener != null) {
            runCatching { nsdManager.unregisterService(listener) }
        }
    }

    actual fun discoverServices(): Flow<List<MdnsServiceInfo>> = callbackFlow {
        val context = PlatformAssetStorage.contextOrNull()?.applicationContext
        val nsdManager = context?.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (context == null || nsdManager == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wifiManager?.createMulticastLock("YaWaveMdnsLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val servicesLock = Any()
        val servicesByName = LinkedHashMap<String, MdnsServiceInfo>()
        val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        // Serialize resolveService calls because NsdManager rejects concurrent resolutions on older APIs.
        val resolverJob = launch(Dispatchers.IO) {
            for (candidate in resolveQueue) {
                val resolved = resolveSingleService(nsdManager, candidate) ?: continue
                val snapshot = synchronized(servicesLock) {
                    servicesByName[resolved.serviceName] = resolved
                    servicesByName.values.toList()
                }
                trySend(snapshot)
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains("_yawave._tcp")) {
                    resolveQueue.trySend(serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val snapshot = synchronized(servicesLock) {
                    if (servicesByName.remove(serviceInfo.serviceName) != null) {
                        servicesByName.values.toList()
                    } else {
                        null
                    }
                }
                if (snapshot != null) {
                    trySend(snapshot)
                }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { nsdManager.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (_: SecurityException) {
            trySend(emptyList())
        } catch (_: Throwable) {
            trySend(emptyList())
        }

        trySend(emptyList())

        awaitClose {
            resolveQueue.close()
            resolverJob.cancel()
            runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun resolveSingleService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): MdnsServiceInfo? = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                if (finished.compareAndSet(false, true)) {
                    cont.resume(null)
                }
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                val host = extractHostAddress(resolved)
                val info = if (host != null && resolved.port > 0) {
                    val txt = LinkedHashMap<String, String>()
                    resolved.attributes.forEach { (k, v) ->
                        if (k != null && v != null) {
                            txt[k] = v.decodeToString()
                        }
                    }
                    MdnsServiceInfo(
                        serviceName = resolved.serviceName,
                        host = host,
                        port = resolved.port,
                        txtRecords = txt,
                    )
                } else {
                    null
                }
                if (finished.compareAndSet(false, true)) {
                    cont.resume(info)
                }
            }
        }

        try {
            @Suppress("DEPRECATION")
            nsdManager.resolveService(serviceInfo, listener)
        } catch (_: SecurityException) {
            if (finished.compareAndSet(false, true)) cont.resume(null)
        } catch (_: Throwable) {
            if (finished.compareAndSet(false, true)) cont.resume(null)
        }
    }

    private fun extractHostAddress(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val addrs = info.hostAddresses
            val ipv4 = addrs.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
            if (!ipv4.isNullOrBlank()) return ipv4
            val anyAddr = addrs.firstOrNull { !it.isLoopbackAddress }?.hostAddress
            if (!anyAddr.isNullOrBlank()) return anyAddr
        }
        @Suppress("DEPRECATION")
        return info.host?.takeIf { !it.isLoopbackAddress }?.hostAddress
    }

    private companion object {
        const val SERVICE_TYPE = "_yawave._tcp."
    }
}
