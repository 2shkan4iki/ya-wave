@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.yawave.app.sync.lifecycle

import kotlin.concurrent.Volatile
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification

actual object PlatformSyncSessionKeeper {
    @Volatile
    private var isSessionAcquired: Boolean = false

    @Volatile
    private var lifecycleListener: ((SyncLifecycleEvent) -> Unit)? = null

    private val observers = mutableListOf<Any>()

    actual fun acquireHostSession(roomTitle: String) {
        isSessionAcquired = true
        ensurePlaybackAudioSession()
    }

    actual fun acquireGuestSession(roomTitle: String) {
        isSessionAcquired = true
        ensurePlaybackAudioSession()
    }

    actual fun releaseSession() {
        isSessionAcquired = false
    }

    actual fun setLifecycleListener(listener: ((SyncLifecycleEvent) -> Unit)?) {
        lifecycleListener = listener
        if (listener == null) {
            unregisterObservers()
        } else {
            registerObserversIfNeeded()
        }
    }

    private fun ensurePlaybackAudioSession() {
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val errorPtr = alloc<ObjCObjectVar<NSError?>>()
            if (session.category != AVAudioSessionCategoryPlayback) {
                session.setCategory(AVAudioSessionCategoryPlayback, error = errorPtr.ptr)
                errorPtr.value = null
            }
            session.setActive(true, error = errorPtr.ptr)
        }
    }

    private fun registerObserversIfNeeded() {
        if (observers.isNotEmpty()) return
        val center = NSNotificationCenter.defaultCenter
        val queue = NSOperationQueue.mainQueue
        observers += center.addObserverForName(
            name = UIApplicationDidEnterBackgroundNotification,
            `object` = null,
            queue = queue,
        ) { _ ->
            lifecycleListener?.invoke(SyncLifecycleEvent.EnteredBackground)
        }
        observers += center.addObserverForName(
            name = UIApplicationWillEnterForegroundNotification,
            `object` = null,
            queue = queue,
        ) { _ ->
            if (isSessionAcquired) {
                ensurePlaybackAudioSession()
            }
            lifecycleListener?.invoke(SyncLifecycleEvent.WillEnterForeground)
        }
    }

    private fun unregisterObservers() {
        if (observers.isEmpty()) return
        val center = NSNotificationCenter.defaultCenter
        observers.forEach(center::removeObserver)
        observers.clear()
    }
}
