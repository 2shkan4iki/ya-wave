package com.yawave.app.sync.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.net.Inet4Address
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

actual class PlatformMdnsDiscovery actual constructor() {
    actual val isSupported: Boolean = true

    private val registrationMutex = Mutex()
    private var activeRegistrationListener: NsdManager.RegistrationListener? = null
    private var pendingUnregister: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private var registerMulticastLock: WifiManager.MulticastLock? = null

    actual suspend fun registerService(
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    ) {
        registrationMutex.withLock {
            val context = PlatformAssetStorage.contextOrNull()?.applicationContext
                ?: throw IllegalStateException("Android application context is not initialized")
            if (!AndroidSyncPermissions.ensureLocalNetworkPermission(context)) {
                throw SecurityException(LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE)
            }
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
                ?: throw IllegalStateException("Служба NSD недоступна")

            withContext(Dispatchers.IO) {
                unregisterLocked(nsdManager)
            }

            val multicastLock = acquireMulticastLock(context, "YaWaveMdnsRegisterLock")
            registerMulticastLock = multicastLock

            val serviceInfo = NsdServiceInfo().apply {
                this.serviceName = serviceName
                this.serviceType = SERVICE_TYPE
                this.port = port
                txtRecords.forEach { (key, value) ->
                    runCatching { setAttribute(key, value) }
                }
            }

            val result = withTimeoutOrNull(REGISTER_TIMEOUT_MS) {
                suspendCancellableCoroutine<Result<Unit>> { cont ->
                    val finished = AtomicBoolean(false)
                    val unregisterDeferred = kotlinx.coroutines.CompletableDeferred<Unit>()
                    val listener = object : NsdManager.RegistrationListener {
                        override fun onServiceRegistered(registeredInfo: NsdServiceInfo) {
                            if (finished.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(Result.success(Unit))
                            }
                        }

                        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            Log.w(TAG, "NSD registerService failed: errorCode=$errorCode name=${serviceInfo.serviceName}")
                            if (activeRegistrationListener === this) {
                                activeRegistrationListener = null
                                pendingUnregister = null
                            }
                            unregisterDeferred.complete(Unit)
                            if (finished.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(Result.failure(IllegalStateException(formatNsdError("Не удалось опубликовать комнату в сети", errorCode))))
                            }
                        }

                        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                            if (activeRegistrationListener === this) {
                                activeRegistrationListener = null
                                pendingUnregister = null
                            }
                            unregisterDeferred.complete(Unit)
                        }

                        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            Log.w(TAG, "NSD unregisterService failed: errorCode=$errorCode")
                            if (activeRegistrationListener === this) {
                                activeRegistrationListener = null
                                pendingUnregister = null
                            }
                            unregisterDeferred.complete(Unit)
                        }
                    }
                    activeRegistrationListener = listener
                    pendingUnregister = unregisterDeferred
                    cont.invokeOnCancellation {
                        if (finished.compareAndSet(false, true)) {
                            runCatching { nsdManager.unregisterService(listener) }
                            if (activeRegistrationListener === listener) {
                                activeRegistrationListener = null
                                pendingUnregister = null
                            }
                            unregisterDeferred.complete(Unit)
                        }
                    }
                    try {
                        nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
                    } catch (se: SecurityException) {
                        Log.w(TAG, "NSD registerService SecurityException", se)
                        activeRegistrationListener = null
                        pendingUnregister = null
                        unregisterDeferred.complete(Unit)
                        if (finished.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(Result.failure(SecurityException(LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE, se)))
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "NSD registerService error", t)
                        activeRegistrationListener = null
                        pendingUnregister = null
                        unregisterDeferred.complete(Unit)
                        if (finished.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(Result.failure(t))
                        }
                    }
                }
            }

            if (result == null) {
                withContext(Dispatchers.IO) {
                    unregisterLocked(nsdManager)
                }
                throw IllegalStateException("Таймаут публикации комнаты в локальной сети")
            }
            val err = result.exceptionOrNull()
            if (err != null) {
                releaseMulticastLock(registerMulticastLock)
                registerMulticastLock = null
                throw err
            }
        }
    }

    actual suspend fun unregisterService() {
        registrationMutex.withLock {
            val context = PlatformAssetStorage.contextOrNull()?.applicationContext
            val nsdManager = context?.getSystemService(Context.NSD_SERVICE) as? NsdManager
            if (nsdManager != null) {
                withContext(Dispatchers.IO) {
                    unregisterLocked(nsdManager)
                }
            } else {
                activeRegistrationListener = null
                pendingUnregister?.complete(Unit)
                pendingUnregister = null
                releaseMulticastLock(registerMulticastLock)
                registerMulticastLock = null
            }
        }
    }

    private suspend fun unregisterLocked(nsdManager: NsdManager) {
        val listener = activeRegistrationListener
        val deferred = pendingUnregister
        activeRegistrationListener = null
        pendingUnregister = null
        if (listener != null) {
            val invoked = runCatching { nsdManager.unregisterService(listener) }.isSuccess
            if (invoked && deferred != null) {
                withTimeoutOrNull(UNREGISTER_TIMEOUT_MS) {
                    deferred.await()
                }
            }
        }
        releaseMulticastLock(registerMulticastLock)
        registerMulticastLock = null
    }

    actual fun discoverServices(): Flow<List<MdnsServiceInfo>> = callbackFlow {
        val context = PlatformAssetStorage.contextOrNull()?.applicationContext
        val nsdManager = context?.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (context == null || nsdManager == null) {
            close(IllegalStateException("Служба NSD недоступна"))
            return@callbackFlow
        }

        if (!AndroidSyncPermissions.ensureLocalNetworkPermission(context)) {
            close(SecurityException(LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE))
            return@callbackFlow
        }

        val multicastLock = acquireMulticastLock(context, "YaWaveMdnsDiscoverLock")

        val servicesLock = Any()
        val servicesByName = LinkedHashMap<String, MdnsServiceInfo>()
        val activeInfoCallbacks = LinkedHashMap<String, NsdManager.ServiceInfoCallback>()
        val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val inlineExecutor = Executor { runnable -> runnable.run() }

        fun publishSnapshot() {
            val snapshot = synchronized(servicesLock) {
                servicesByName.values.toList()
            }
            trySend(snapshot)
        }

        fun removeService(serviceName: String) {
            val callbackToUnregister: NsdManager.ServiceInfoCallback?
            val changed: Boolean
            synchronized(servicesLock) {
                callbackToUnregister = activeInfoCallbacks.remove(serviceName)
                changed = servicesByName.remove(serviceName) != null
            }
            if (callbackToUnregister != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { nsdManager.unregisterServiceInfoCallback(callbackToUnregister) }
            }
            if (changed) {
                publishSnapshot()
            }
        }

        // On API 34+, registerServiceInfoCallback replaces deprecated resolveService and delivers live TXT updates.
        // On older APIs, serialize resolveService calls because NsdManager rejects concurrent resolutions.
        val resolverJob = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launch(Dispatchers.IO) {
                for (candidate in resolveQueue) {
                    val resolved = resolveSingleServiceWithRetry(nsdManager, candidate) ?: continue
                    if (resolved.txtValue("roomId").isNullOrBlank()) continue
                    synchronized(servicesLock) {
                        servicesByName[resolved.serviceName] = resolved
                    }
                    publishSnapshot()
                }
            }
        } else {
            null
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_yawave._tcp", ignoreCase = true)) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val key = serviceInfo.serviceName ?: return
                    val alreadyRegistered = synchronized(servicesLock) {
                        activeInfoCallbacks.containsKey(key)
                    }
                    if (alreadyRegistered) return
                    val callback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            Log.w(TAG, "NSD ServiceInfoCallback failed: errorCode=$errorCode name=$key")
                            synchronized(servicesLock) {
                                if (activeInfoCallbacks[key] === this) {
                                    activeInfoCallbacks.remove(key)
                                }
                            }
                        }

                        override fun onServiceUpdated(updated: NsdServiceInfo) {
                            val parsed = buildMdnsServiceInfo(updated) ?: return
                            if (parsed.txtValue("roomId").isNullOrBlank()) return
                            synchronized(servicesLock) {
                                servicesByName[parsed.serviceName] = parsed
                            }
                            publishSnapshot()
                        }

                        override fun onServiceLost() {
                            removeService(key)
                        }

                        override fun onServiceInfoCallbackUnregistered() {
                            synchronized(servicesLock) {
                                if (activeInfoCallbacks[key] === this) {
                                    activeInfoCallbacks.remove(key)
                                }
                            }
                        }
                    }
                    synchronized(servicesLock) {
                        activeInfoCallbacks[key] = callback
                    }
                    try {
                        nsdManager.registerServiceInfoCallback(serviceInfo, inlineExecutor, callback)
                    } catch (t: Throwable) {
                        Log.w(TAG, "NSD registerServiceInfoCallback error for $key", t)
                        synchronized(servicesLock) {
                            if (activeInfoCallbacks[key] === callback) {
                                activeInfoCallbacks.remove(key)
                            }
                        }
                    }
                } else {
                    resolveQueue.trySend(serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName ?: return
                removeService(name)
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD startDiscovery failed: errorCode=$errorCode type=$serviceType")
                runCatching { nsdManager.stopServiceDiscovery(this) }
                close(IllegalStateException(formatNsdError("Не удалось начать поиск комнат", errorCode)))
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD stopDiscovery failed: errorCode=$errorCode type=$serviceType")
            }
        }

        val started = try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "NSD discoverServices SecurityException", se)
            close(SecurityException(LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE, se))
            false
        } catch (t: Throwable) {
            Log.w(TAG, "NSD discoverServices error", t)
            close(IllegalStateException("Не удалось начать поиск комнат: ${t.message ?: t::class.simpleName}", t))
            false
        }

        if (started) {
            trySend(emptyList())
        }

        awaitClose {
            resolveQueue.close()
            resolverJob?.cancel()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val callbacks = synchronized(servicesLock) {
                    activeInfoCallbacks.values.toList().also { activeInfoCallbacks.clear() }
                }
                callbacks.forEach { cb ->
                    runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                }
            }
            if (started) {
                runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
            }
            releaseMulticastLock(multicastLock)
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun resolveSingleServiceWithRetry(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): MdnsServiceInfo? {
        repeat(MAX_RESOLVE_ATTEMPTS) { attempt ->
            val outcome = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                resolveSingleService(nsdManager, serviceInfo)
            } ?: return null
            if (outcome.info != null) return outcome.info
            if (outcome.errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && attempt + 1 < MAX_RESOLVE_ATTEMPTS) {
                delay(RESOLVE_RETRY_DELAY_MS)
            } else {
                return null
            }
        }
        return null
    }

    private class ResolveAttemptResult(
        val info: MdnsServiceInfo?,
        val errorCode: Int? = null,
    )

    private suspend fun resolveSingleService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): ResolveAttemptResult = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD resolveService failed: errorCode=$errorCode name=${serviceInfo.serviceName}")
                if (finished.compareAndSet(false, true) && cont.isActive) {
                    cont.resume(ResolveAttemptResult(info = null, errorCode = errorCode))
                }
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                val info = buildMdnsServiceInfo(resolved)
                if (finished.compareAndSet(false, true) && cont.isActive) {
                    cont.resume(ResolveAttemptResult(info = info))
                }
            }
        }

        cont.invokeOnCancellation {
            finished.set(true)
        }

        try {
            @Suppress("DEPRECATION")
            nsdManager.resolveService(serviceInfo, listener)
        } catch (se: SecurityException) {
            Log.w(TAG, "NSD resolveService SecurityException", se)
            if (finished.compareAndSet(false, true) && cont.isActive) {
                cont.resumeWithException(SecurityException(LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE, se))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "NSD resolveService error", t)
            if (finished.compareAndSet(false, true) && cont.isActive) {
                cont.resume(ResolveAttemptResult(info = null))
            }
        }
    }

    private fun buildMdnsServiceInfo(resolved: NsdServiceInfo): MdnsServiceInfo? {
        val host = extractHostAddress(resolved) ?: return null
        val port = resolved.port
        if (port !in 1..65535) return null
        val serviceName = resolved.serviceName?.takeIf { it.isNotBlank() } ?: return null
        val txt = LinkedHashMap<String, String>()
        resolved.attributes.forEach { (k, v) ->
            if (k != null && v != null) {
                txt[k] = v.decodeToString()
            }
        }
        return MdnsServiceInfo(
            serviceName = serviceName,
            host = host,
            port = port,
            txtRecords = txt,
        )
    }

    private fun extractHostAddress(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val addrs = info.hostAddresses
            val preferredIpv4 = addrs
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
            if (!preferredIpv4.isNullOrBlank()) return preferredIpv4
            val preferredAny = addrs
                .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
            if (!preferredAny.isNullOrBlank()) return preferredAny
            val fallbackIpv4 = addrs
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
            if (!fallbackIpv4.isNullOrBlank()) return fallbackIpv4
            val fallbackAny = addrs
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
            if (!fallbackAny.isNullOrBlank()) return fallbackAny
        }
        @Suppress("DEPRECATION")
        return info.host?.takeIf { !it.isLoopbackAddress }?.hostAddress
    }

    private fun acquireMulticastLock(context: Context, tag: String): WifiManager.MulticastLock? {
        val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        return runCatching {
            wifiManager.createMulticastLock(tag)?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure { err ->
            Log.w(TAG, "Unable to acquire MulticastLock ($tag)", err)
        }.getOrNull()
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        runCatching {
            if (lock?.isHeld == true) {
                lock.release()
            }
        }
    }

    private fun formatNsdError(prefix: String, errorCode: Int): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            errorCode == NsdManager.FAILURE_PERMISSION_DENIED
        ) {
            LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE
        } else {
            "$prefix (код NSD: $errorCode)"
        }

    private companion object {
        const val TAG = "YaWaveMdns"
        const val SERVICE_TYPE = "_yawave._tcp."
        const val REGISTER_TIMEOUT_MS = 5_000L
        const val UNREGISTER_TIMEOUT_MS = 1_000L
        const val RESOLVE_TIMEOUT_MS = 4_000L
        const val RESOLVE_RETRY_DELAY_MS = 250L
        const val MAX_RESOLVE_ATTEMPTS = 2
        const val LOCAL_NETWORK_PERMISSION_DENIED_MESSAGE =
            "Нет разрешения на доступ к локальной сети. Разрешите его в настройках приложения."
    }
}
