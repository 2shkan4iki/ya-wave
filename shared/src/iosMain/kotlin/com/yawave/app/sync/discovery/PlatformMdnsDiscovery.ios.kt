@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.sync.discovery

import kotlin.coroutines.resume
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSData
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.memcpy
import platform.posix.sockaddr
import platform.posix.sockaddr_in

actual class PlatformMdnsDiscovery actual constructor() {
    actual val isSupported: Boolean = true

    private val registrationMutex = Mutex()
    private var publishedService: NSNetService? = null
    private var publishDelegate: PublishDelegate? = null

    actual suspend fun registerService(
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    ) {
        registrationMutex.withLock {
            unregisterServiceInternal()
            val publishResult = withTimeoutOrNull(PUBLISH_TIMEOUT_MS) {
                suspendCancellableCoroutine<Result<Unit>> { cont ->
                    dispatch_async(dispatch_get_main_queue()) {
                        var resumed = false
                        fun completeOnce(result: Result<Unit>) {
                            if (!resumed && cont.isActive) {
                                resumed = true
                                cont.resume(result)
                            }
                        }

                        val service = NSNetService(
                            domain = SERVICE_DOMAIN,
                            type = SERVICE_TYPE,
                            name = serviceName,
                            port = port,
                        )
                        if (txtRecords.isNotEmpty()) {
                            val txtMap = LinkedHashMap<Any?, Any?>(txtRecords.size)
                            txtRecords.forEach { (k, v) ->
                                val bytes = v.encodeToByteArray()
                                val data = bytes.usePinned { pinned ->
                                    if (bytes.isEmpty()) {
                                        NSData()
                                    } else {
                                        NSData.create(
                                            bytes = pinned.addressOf(0),
                                            length = bytes.size.toULong(),
                                        )
                                    }
                                }
                                txtMap[k] = data
                            }
                            service.setTXTRecordData(NSNetService.dataFromTXTRecordDictionary(txtMap))
                        }

                        val delegate = PublishDelegate(
                            onPublished = { completeOnce(Result.success(Unit)) },
                            onFailed = { errorCode ->
                                if (publishedService === service) {
                                    service.stop()
                                    service.delegate = null
                                    publishedService = null
                                    publishDelegate = null
                                }
                                completeOnce(
                                    Result.failure(
                                        IllegalStateException(formatBonjourError("Не удалось опубликовать комнату в сети", errorCode)),
                                    ),
                                )
                            },
                        )
                        service.delegate = delegate
                        publishedService = service
                        publishDelegate = delegate
                        service.publish()

                        cont.invokeOnCancellation {
                            dispatch_async(dispatch_get_main_queue()) {
                                if (publishedService === service) {
                                    service.stop()
                                    service.delegate = null
                                    publishedService = null
                                    publishDelegate = null
                                }
                            }
                        }
                    }
                }
            } ?: run {
                unregisterServiceInternal()
                Result.failure(IllegalStateException("Таймаут публикации комнаты в локальной сети"))
            }
            publishResult.getOrThrow()
        }
    }

    actual suspend fun unregisterService() {
        registrationMutex.withLock {
            unregisterServiceInternal()
        }
    }

    private suspend fun unregisterServiceInternal() {
        suspendCancellableCoroutine { cont ->
            dispatch_async(dispatch_get_main_queue()) {
                val service = publishedService
                publishedService = null
                publishDelegate = null
                if (service != null) {
                    service.stop()
                    service.delegate = null
                }
                if (cont.isActive) {
                    cont.resume(Unit)
                }
            }
        }
    }

    actual fun discoverServices(): Flow<List<MdnsServiceInfo>> = callbackFlow {
        val servicesByName = LinkedHashMap<String, MdnsServiceInfo>()
        val pendingResolves = LinkedHashMap<String, Pair<NSNetService, ResolveDelegate>>()
        val resolvedHostsByName = LinkedHashMap<String, Pair<String, Int>>()
        var browser: NSNetServiceBrowser? = null
        var browserDelegate: BrowserDelegate? = null

        fun emitSnapshot() {
            trySend(servicesByName.values.toList())
        }

        fun updateFromTxt(service: NSNetService, txtRecords: Map<String, String>): Boolean {
            val hostPort = resolvedHostsByName[service.name] ?: return false
            val info = MdnsServiceInfo(
                serviceName = service.name,
                host = hostPort.first,
                port = hostPort.second,
                txtRecords = txtRecords,
            )
            if (info.txtValue("roomId").isNullOrBlank()) return false
            servicesByName[service.name] = info
            emitSnapshot()
            pendingResolves.remove(service.name)?.let { (oldService, _) ->
                oldService.stopMonitoring()
                oldService.stop()
                oldService.delegate = null
            }
            return true
        }

        dispatch_async(dispatch_get_main_queue()) {
            val activeBrowser = NSNetServiceBrowser()
            val delegate = BrowserDelegate(
                onFoundService = { netService ->
                    val key = netService.name
                    pendingResolves.remove(key)?.let { (oldService, _) ->
                        oldService.stopMonitoring()
                        oldService.stop()
                        oldService.delegate = null
                    }
                    val resolveDelegate = ResolveDelegate(
                        onResolved = { resolved ->
                            val host = extractIpv4Address(resolved)
                                ?: resolved.hostName?.trimEnd('.')?.takeIf { it.isNotEmpty() }
                            val port = resolved.port.toInt()
                            if (host != null && port in 1..65535) {
                                resolvedHostsByName[resolved.name] = host to port
                                val txt = parseTxtRecords(resolved)
                                if (!updateFromTxt(resolved, txt)) {
                                    // Keep monitoring until the TXT record carrying room metadata arrives.
                                    resolved.startMonitoring()
                                }
                            } else {
                                pendingResolves.remove(resolved.name)?.let { (oldService, _) ->
                                    oldService.stopMonitoring()
                                    oldService.stop()
                                    oldService.delegate = null
                                }
                            }
                        },
                        onTxtUpdated = { updated, txtData ->
                            val txt = parseTxtData(txtData)
                            updateFromTxt(updated, txt)
                        },
                        onFailed = { failed ->
                            pendingResolves.remove(failed.name)?.let { (oldService, _) ->
                                oldService.stopMonitoring()
                                oldService.stop()
                                oldService.delegate = null
                            }
                        },
                    )
                    netService.delegate = resolveDelegate
                    pendingResolves[key] = netService to resolveDelegate
                    netService.resolveWithTimeout(5.0)
                },
                onRemovedService = { netService ->
                    resolvedHostsByName.remove(netService.name)
                    pendingResolves.remove(netService.name)?.let { (oldService, _) ->
                        oldService.stopMonitoring()
                        oldService.stop()
                        oldService.delegate = null
                    }
                    if (servicesByName.remove(netService.name) != null) {
                        emitSnapshot()
                    }
                },
                onSearchFailed = { errorCode ->
                    close(
                        IllegalStateException(
                            formatBonjourError("Не удалось начать поиск комнат", errorCode),
                        ),
                    )
                },
            )
            activeBrowser.delegate = delegate
            browser = activeBrowser
            browserDelegate = delegate
            activeBrowser.searchForServicesOfType(SERVICE_TYPE, inDomain = SERVICE_DOMAIN)
            emitSnapshot()
        }

        awaitClose {
            dispatch_async(dispatch_get_main_queue()) {
                browser?.stop()
                browser?.delegate = null
                browser = null
                browserDelegate = null
                resolvedHostsByName.clear()
                pendingResolves.values.forEach { (service, _) ->
                    service.stopMonitoring()
                    service.stop()
                    service.delegate = null
                }
                pendingResolves.clear()
            }
        }
    }

    private fun extractIpv4Address(service: NSNetService): String? {
        val addresses = service.addresses ?: return null
        return memScoped {
            val buf = allocArray<ByteVar>(INET_ADDRSTRLEN)
            for (item in addresses) {
                val data = item as? NSData ?: continue
                val ptr = data.bytes ?: continue
                val len = data.length.toInt()
                if (len < sizeOf<sockaddr>().toInt()) continue
                val sa = ptr.reinterpret<sockaddr>()
                if (sa.pointed.sa_family.toInt() != AF_INET) continue
                if (len < sizeOf<sockaddr_in>().toInt()) continue
                val sin = ptr.reinterpret<sockaddr_in>()
                val ip = inet_ntop(
                    AF_INET,
                    sin.pointed.sin_addr.ptr,
                    buf,
                    INET_ADDRSTRLEN.toUInt(),
                )?.toKString()
                if (!ip.isNullOrBlank() && !ip.startsWith("127.") && !ip.startsWith("169.254.")) {
                    return@memScoped ip
                }
            }
            null
        }
    }

    private fun parseTxtRecords(service: NSNetService): Map<String, String> {
        val txtData = service.TXTRecordData() ?: return emptyMap()
        return parseTxtData(txtData)
    }

    private fun parseTxtData(txtData: NSData): Map<String, String> {
        val dict = NSNetService.dictionaryFromTXTRecordData(txtData)
        val result = LinkedHashMap<String, String>(dict.size)
        for ((k, v) in dict) {
            val key = k as? String ?: continue
            val valueData = v as? NSData ?: continue
            val len = valueData.length.toInt()
            if (len == 0) {
                result[key] = ""
                continue
            }
            val src = valueData.bytes ?: continue
            val bytes = ByteArray(len)
            bytes.usePinned { pinned ->
                memcpy(pinned.addressOf(0), src, len.toULong())
            }
            result[key] = bytes.decodeToString()
        }
        return result
    }

    private class PublishDelegate(
        private val onPublished: () -> Unit,
        private val onFailed: (Long?) -> Unit,
    ) : NSObject(), NSNetServiceDelegateProtocol {
        override fun netServiceDidPublish(sender: NSNetService) {
            onPublished()
        }

        override fun netService(sender: NSNetService, didNotPublish: Map<Any?, *>) {
            val errorCode = (didNotPublish[ERROR_CODE_KEY] as? NSNumber)?.longValue
            onFailed(errorCode)
        }
    }

    private class ResolveDelegate(
        private val onResolved: (NSNetService) -> Unit,
        private val onTxtUpdated: (NSNetService, NSData) -> Unit,
        private val onFailed: (NSNetService) -> Unit,
    ) : NSObject(), NSNetServiceDelegateProtocol {
        override fun netServiceDidResolveAddress(sender: NSNetService) {
            onResolved(sender)
        }

        override fun netService(sender: NSNetService, didUpdateTXTRecordData: NSData) {
            onTxtUpdated(sender, didUpdateTXTRecordData)
        }

        override fun netService(sender: NSNetService, didNotResolve: Map<Any?, *>) {
            onFailed(sender)
        }
    }

    private class BrowserDelegate(
        private val onFoundService: (NSNetService) -> Unit,
        private val onRemovedService: (NSNetService) -> Unit,
        private val onSearchFailed: (Long?) -> Unit,
    ) : NSObject(), NSNetServiceBrowserDelegateProtocol {
        @kotlinx.cinterop.ObjCSignatureOverride
        override fun netServiceBrowser(
            browser: NSNetServiceBrowser,
            didFindService: NSNetService,
            moreComing: Boolean,
        ) {
            onFoundService(didFindService)
        }

        @kotlinx.cinterop.ObjCSignatureOverride
        override fun netServiceBrowser(
            browser: NSNetServiceBrowser,
            didRemoveService: NSNetService,
            moreComing: Boolean,
        ) {
            onRemovedService(didRemoveService)
        }

        override fun netServiceBrowser(
            browser: NSNetServiceBrowser,
            didNotSearch: Map<Any?, *>,
        ) {
            val errorCode = (didNotSearch[ERROR_CODE_KEY] as? NSNumber)?.longValue
            onSearchFailed(errorCode)
        }
    }

    private fun formatBonjourError(prefix: String, errorCode: Long?): String = when (errorCode) {
        POLICY_DENIED_ERROR_CODE ->
            "Нет разрешения на доступ к локальной сети. Включите его в Настройках → Конфиденциальность → Локальная сеть."
        null -> prefix
        else -> "$prefix (код Bonjour: $errorCode)"
    }

    private companion object {
        const val SERVICE_TYPE = "_yawave._tcp."
        const val SERVICE_DOMAIN = "local."
        const val PUBLISH_TIMEOUT_MS = 5_000L
        const val ERROR_CODE_KEY = "NSNetServicesErrorCode"
        const val POLICY_DENIED_ERROR_CODE = -72008L
    }
}
