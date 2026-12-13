package com.yawave.app.audio

import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class WindowsAudioSessionTest {
    @Test
    fun labelsOnlyTheDefaultProcessSessionAndReleasesAllInterfaces() {
        val ole = FakeOle32()
        val launcher = """C:\Музыка и звук\YaWave.exe"""
        val labels = mutableMapOf<Int, String>()
        val releases = mutableListOf<Long>()
        setMixerIdentity(ole, launcher) { receiver, slot, args ->
            val id = Pointer.nativeValue(receiver)
            when {
                slot == 2 -> releases.add(id)
                id == 4L -> {
                    labels[slot] = assertIs<WString>(args[0]).toString()
                    assertNull(args[1])
                }
                else -> {
                    assertEquals(if (id == 1L) 4 else 3, slot)
                    if (id == 1L) assertEquals(listOf(0, 1), args.take(2))
                    if (id == 3L) assertEquals(listOf(null, 0), args.take(2))
                    (args.last() as PointerByReference).value = Pointer(id + 1)
                }
            }
            0
        }
        assertEquals(mapOf(5 to "YaWave", 7 to launcher), labels)
        assertEquals(listOf(4L, 3L, 2L, 1L), releases)
        assertEquals(1, ole.uninitializations)
    }

    @Test
    fun missingEndpointReleasesEnumeratorAndBalancesAlreadyInitializedCom() {
        val ole = FakeOle32(initResult = 1)
        val calls = mutableListOf<Int>()
        setMixerIdentity(ole, null) { _, slot, _ ->
            calls.add(slot)
            -1
        }
        assertEquals(listOf(4, 2), calls)
        assertEquals(1, ole.uninitializations)
    }

    @Test
    fun failedComInitializationDoesNotChangeThreadState() {
        val ole = FakeOle32(initResult = -1)
        setMixerIdentity(ole, null) { _, _, _ -> error("No COM call expected") }
        assertEquals(0, ole.uninitializations)
    }

    private class FakeOle32(private val initResult: Int = 0) : AudioSessionOle32 {
        var uninitializations = 0
        override fun CoInitializeEx(reserved: Pointer?, mode: Int) = initResult
        override fun CoUninitialize() { uninitializations++ }
        override fun CoCreateInstance(
            clsid: ByteArray, outer: Pointer?, context: Int, iid: ByteArray, result: PointerByReference,
        ): Int {
            result.value = Pointer(1)
            return 0
        }
    }
}
