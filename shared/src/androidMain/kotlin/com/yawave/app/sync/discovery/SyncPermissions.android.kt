package com.yawave.app.sync.discovery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Build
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

    @Volatile
    private var localNetworkRequester: (() -> Unit)? = null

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

    fun unregisterLocalNetworkRequester(handler: () -> Unit) {
        if (localNetworkRequester === handler) {
            localNetworkRequester = null
            dispatchLocalNetworkResult(false)
        }
    }

    fun dispatchLocalNetworkResult(granted: Boolean) {
        if (pendingWaiters.isEmpty()) return
        val snapshot = ArrayList(pendingWaiters)
        pendingWaiters.clear()
        snapshot.forEach { it(granted) }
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
