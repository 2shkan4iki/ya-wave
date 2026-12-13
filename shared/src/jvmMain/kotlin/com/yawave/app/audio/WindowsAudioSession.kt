package com.yawave.app.audio

import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Java Sound uses DirectSound's default process session. Label it after opening each output line. */
internal fun labelWindowsAudioSession() {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return
    // An unavailable native library or disconnected endpoint must never interrupt playback.
    runCatching {
        val ole = Native.load("ole32", AudioSessionOle32::class.java)
        val launcher = System.getProperty("jpackage.app-path")?.takeIf { it.endsWith(".exe", ignoreCase = true) }
        setMixerIdentity(ole, launcher) { receiver, slot, args ->
            val address = receiver.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE)
            Function.getFunction(address, Function.ALT_CONVENTION).invokeInt(arrayOf(receiver, *args))
        }
    }
}

internal interface AudioSessionOle32 : StdCallLibrary {
    fun CoInitializeEx(reserved: Pointer?, mode: Int): Int
    fun CoUninitialize()
    fun CoCreateInstance(
        clsid: ByteArray, outer: Pointer?, context: Int, iid: ByteArray, result: PointerByReference,
    ): Int
}

private const val CLSCTX_INPROC_SERVER = 1
private const val COINIT_MULTITHREADED = 0
private const val E_RENDER = 0
private const val E_MULTIMEDIA = 1

// Slots include IUnknown's three methods. See the Windows SDK's mmdeviceapi.h and audiopolicy.h.
private const val RELEASE = 2
private const val GET_DEFAULT_AUDIO_ENDPOINT = 4
private const val ACTIVATE = 3
private const val GET_AUDIO_SESSION_CONTROL = 3
private const val SET_DISPLAY_NAME = 5
private const val SET_ICON_PATH = 7

private val deviceEnumeratorClass = guid("BCDE0395-E52F-467C-8E3D-C4579291692E")
private val deviceEnumeratorInterface = guid("A95664D2-9614-4F35-A746-DE8DB63617E6")
private val audioSessionManagerInterface = guid("BFA971F1-4D5E-40BB-935E-967039BFBEE4")

// A Windows GUID stores only its first three fields in little-endian order.
private fun guid(value: String): ByteArray {
    val id = UUID.fromString(value)
    val high = id.mostSignificantBits
    return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        .putInt((high ushr 32).toInt()).putShort((high ushr 16).toShort()).putShort(high.toShort())
        .order(ByteOrder.BIG_ENDIAN).putLong(id.leastSignificantBits).array()
}

internal fun setMixerIdentity(
    ole: AudioSessionOle32,
    launcher: String?,
    call: (Pointer, Int, Array<out Any?>) -> Int,
) {
    if (ole.CoInitializeEx(null, COINIT_MULTITHREADED) < 0) return
    val acquired = mutableListOf<Pointer>()
    fun acquire(create: (PointerByReference) -> Int): Pointer? {
        val result = PointerByReference()
        if (create(result) < 0) return null
        return result.value?.also(acquired::add)
    }
    try {
        val devices = acquire {
            ole.CoCreateInstance(deviceEnumeratorClass, null, CLSCTX_INPROC_SERVER, deviceEnumeratorInterface, it)
        } ?: return
        val endpoint = acquire {
            call(devices, GET_DEFAULT_AUDIO_ENDPOINT, arrayOf(E_RENDER, E_MULTIMEDIA, it))
        } ?: return
        val manager = acquire {
            call(endpoint, ACTIVATE, arrayOf(audioSessionManagerInterface, CLSCTX_INPROC_SERVER, null, it))
        } ?: return
        val session = acquire {
            call(manager, GET_AUDIO_SESSION_CONTROL, arrayOf(null, 0, it))
        } ?: return
        call(session, SET_DISPLAY_NAME, arrayOf(WString("YaWave"), null))
        if (launcher != null) call(session, SET_ICON_PATH, arrayOf(WString(launcher), null))
    } finally {
        for (pointer in acquired.asReversed()) {
            runCatching { call(pointer, RELEASE, emptyArray()) }
        }
        ole.CoUninitialize()
    }
}
