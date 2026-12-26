package com.yawave.app.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import com.yawave.app.ui.assets.PlatformAssetStorage
import kotlin.math.roundToInt

actual object PlatformDeviceVolume {
    actual val controlsSystemVolume: Boolean = true

    private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
    private const val SELF_ECHO_SUPPRESS_MS = 400L

    private val lock = Any()
    private var lastProgrammaticIndex: Int = -1
    private var lastProgrammaticTimeMs: Long = 0L
    private var volumeListener: ((Float) -> Unit)? = null
    private var registeredContext: Context? = null
    private var volumeReceiver: BroadcastReceiver? = null

    private fun audioManager(): AudioManager? =
        PlatformAssetStorage.contextOrNull()?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    actual fun getVolume(): Float? {
        val am = audioManager() ?: return null
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
    }

    actual fun setVolume(fraction: Float) {
        val am = audioManager() ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * maxVol).roundToInt().coerceIn(0, maxVol)
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (target == current) return
        synchronized(lock) {
            lastProgrammaticIndex = target
            lastProgrammaticTimeMs = SystemClock.elapsedRealtime()
        }
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    actual fun startObserving(onVolumeChanged: (Float) -> Unit) {
        val appContext = PlatformAssetStorage.contextOrNull()?.applicationContext
        synchronized(lock) {
            volumeListener = onVolumeChanged
            if (volumeReceiver != null || appContext == null) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action != ACTION_VOLUME_CHANGED) return
                    val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                    if (streamType != AudioManager.STREAM_MUSIC) return
                    val am = audioManager() ?: return
                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val index = intent.getIntExtra(
                        EXTRA_VOLUME_STREAM_VALUE,
                        am.getStreamVolume(AudioManager.STREAM_MUSIC),
                    )
                    val nowMs = SystemClock.elapsedRealtime()
                    val callback = synchronized(lock) {
                        val isSelfEcho = index == lastProgrammaticIndex &&
                            (nowMs - lastProgrammaticTimeMs) <= SELF_ECHO_SUPPRESS_MS
                        if (isSelfEcho) return
                        volumeListener ?: return
                    }
                    callback((index.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f))
                }
            }
            val filter = IntentFilter(ACTION_VOLUME_CHANGED)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appContext.registerReceiver(receiver, filter)
                }
                registeredContext = appContext
                volumeReceiver = receiver
            }
        }
    }

    actual fun stopObserving() {
        val (ctx, receiver) = synchronized(lock) {
            volumeListener = null
            val c = registeredContext
            val r = volumeReceiver
            registeredContext = null
            volumeReceiver = null
            c to r
        }
        if (ctx != null && receiver != null) {
            runCatching { ctx.unregisterReceiver(receiver) }
        }
    }
}
