package com.yawave.app.sync.discovery

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.yawave.app.ui.assets.PlatformAssetStorage
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object AndroidSyncPermissions {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestMutex = Mutex()
    private val pendingWaiters = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val pendingMultiPermissionWaiters = CopyOnWriteArrayList<(Map<String, Boolean>) -> Unit>()

    @Volatile
    private var localNetworkRequester: (() -> Unit)? = null

    @Volatile
    private var permissionsRequester: ((Array<String>) -> Unit)? = null

    @Volatile
    private var permissionsRationaleChecker: ((String) -> Boolean)? = null

    fun hasLocalNetworkPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun registerLocalNetworkRequester(handler: (() -> Unit)?) {
        localNetworkRequester = handler
    }

    fun unregisterLocalNetworkRequester(handler: () -> Unit, cancelPending: Boolean = true) {
        if (localNetworkRequester === handler) {
            localNetworkRequester = null
            if (cancelPending) {
                dispatchLocalNetworkResult(false)
            }
        }
    }

    fun dispatchLocalNetworkResult(granted: Boolean) {
        if (pendingWaiters.isEmpty()) return
        val snapshot = ArrayList(pendingWaiters)
        pendingWaiters.clear()
        snapshot.forEach { it(granted) }
    }

    fun registerPermissionsRequester(
        requester: (Array<String>) -> Unit,
        rationaleChecker: (String) -> Boolean,
    ) {
        permissionsRequester = requester
        permissionsRationaleChecker = rationaleChecker
    }

    fun unregisterPermissionsRequester(
        requester: (Array<String>) -> Unit,
        cancelPending: Boolean = true,
    ) {
        if (permissionsRequester === requester) {
            permissionsRequester = null
            permissionsRationaleChecker = null
            if (cancelPending) {
                dispatchPermissionsResult(emptyMap())
            }
        }
    }

    fun dispatchPermissionsResult(results: Map<String, Boolean>) {
        if (pendingMultiPermissionWaiters.isEmpty()) return
        val snapshot = ArrayList(pendingMultiPermissionWaiters)
        pendingMultiPermissionWaiters.clear()
        snapshot.forEach { it(results) }
    }

    suspend fun ensurePermissions(context: Context, permissions: Array<String>): SyncPermissionStatus {
        if (permissions.isEmpty()) return SyncPermissionStatus.Granted
        val initialMissing = permissions.filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (initialMissing.isEmpty()) return SyncPermissionStatus.Granted

        return requestMutex.withLock {
            val missing = permissions.filter {
                context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) return@withLock SyncPermissionStatus.Granted

            val requester = permissionsRequester ?: return@withLock SyncPermissionStatus.Denied

            val results = suspendCancellableCoroutine<Map<String, Boolean>> { cont ->
                val waiter: (Map<String, Boolean>) -> Unit = { permResults ->
                    if (cont.isActive) {
                        cont.resume(permResults)
                    }
                }
                pendingMultiPermissionWaiters.add(waiter)
                cont.invokeOnCancellation {
                    pendingMultiPermissionWaiters.remove(waiter)
                }
                mainHandler.post {
                    if (!cont.isActive || permissionsRequester !== requester) {
                        pendingMultiPermissionWaiters.remove(waiter)
                        if (cont.isActive) {
                            cont.resume(emptyMap())
                        }
                        return@post
                    }
                    try {
                        requester.invoke(missing.toTypedArray())
                    } catch (_: Throwable) {
                        pendingMultiPermissionWaiters.remove(waiter)
                        if (cont.isActive) {
                            cont.resume(emptyMap())
                        }
                    }
                }
            }

            val stillMissing = permissions.filter {
                context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }
            if (stillMissing.isEmpty()) {
                SyncPermissionStatus.Granted
            } else if (results.isEmpty()) {
                SyncPermissionStatus.Denied
            } else {
                val liveChecker = permissionsRationaleChecker ?: return@withLock SyncPermissionStatus.Denied
                if (stillMissing.any { perm -> runCatching { liveChecker(perm) }.getOrDefault(true) }) {
                    SyncPermissionStatus.Denied
                } else {
                    SyncPermissionStatus.PermanentlyDenied
                }
            }
        }
    }

    suspend fun ensureLocalNetworkPermission(context: Context): Boolean {
        if (hasLocalNetworkPermission(context)) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return true
        return requestMutex.withLock {
            if (hasLocalNetworkPermission(context)) return@withLock true
            val requester = localNetworkRequester ?: return@withLock false
            suspendCancellableCoroutine { cont ->
                val waiter: (Boolean) -> Unit = { granted ->
                    if (cont.isActive) {
                        cont.resume(granted || hasLocalNetworkPermission(context))
                    }
                }
                pendingWaiters.add(waiter)
                cont.invokeOnCancellation {
                    pendingWaiters.remove(waiter)
                }
                mainHandler.post {
                    if (!cont.isActive || localNetworkRequester !== requester) {
                        pendingWaiters.remove(waiter)
                        if (cont.isActive) {
                            cont.resume(hasLocalNetworkPermission(context))
                        }
                        return@post
                    }
                    try {
                        requester.invoke()
                    } catch (_: Throwable) {
                        pendingWaiters.remove(waiter)
                        if (cont.isActive) {
                            cont.resume(hasLocalNetworkPermission(context))
                        }
                    }
                }
            }
        }
    }
}

actual suspend fun ensureLocalNetworkPermission(): Boolean {
    val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return true
    return AndroidSyncPermissions.ensureLocalNetworkPermission(context)
}

actual suspend fun ensureBlePermissions(forHost: Boolean): SyncPermissionStatus {
    val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return SyncPermissionStatus.Granted
    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
        )
    } else if (forHost) {
        return SyncPermissionStatus.Granted
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    return AndroidSyncPermissions.ensurePermissions(context, permissions)
}

actual fun isBlePermissionGranted(): Boolean {
    val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

actual suspend fun ensureHotspotPermissions(): SyncPermissionStatus {
    val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return SyncPermissionStatus.Granted
    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    return AndroidSyncPermissions.ensurePermissions(context, permissions)
}

actual fun openAppSystemSettings(): Boolean {
    val context = PlatformAssetStorage.contextOrNull()?.applicationContext ?: return false
    return runCatching {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
