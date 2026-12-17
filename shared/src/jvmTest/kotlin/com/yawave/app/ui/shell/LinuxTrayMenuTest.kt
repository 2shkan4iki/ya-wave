package com.yawave.app.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxTrayMenuTest {
    private val signedOut = desktopTrayState(null, "en")
    private val actions = mutableListOf<TrayAction>()

    private fun request(
        member: String,
        signature: String,
        state: DesktopTrayState = signedOut,
        needUpdate: Boolean = false,
        body: DbusWriter.() -> Unit,
    ): DbusReply? = LinuxTrayMenu.handle(
        DbusMessage(
            type = DbusMessage.TYPE_METHOD_CALL, serial = 1, flags = 0,
            iface = "com.canonical.dbusmenu", member = member, signature = signature,
            body = DbusWriter().apply(body).toByteArray(),
        ),
        state, 42, actions::add, needUpdate,
    )

    private fun DbusReader.arrayEnd(alignment: Int): Int {
        val length = readUint32()
        align(alignment)
        return pos + length
    }

    private fun DbusReader.properties(): Map<String, Any> = buildMap {
        val end = arrayEnd(8)
        while (pos < end) {
            align(8)
            val name = readString()
            val value = when (readSignature()) {
                "s" -> readString()
                "b" -> readUint32() == 1
                else -> error("Unexpected menu property type")
            }
            put(name, value)
        }
        assertEquals(end, pos)
    }

    @Test
    fun layoutHasRootAndAllActionsWithStableIdsAndDisabledPlaybackBeforeLogin() {
        val reply = assertNotNull(request("GetLayout", "iias") {
            writeUint32(0)
            writeUint32(-1)
            writeArray(4) {}
        })
        assertEquals("u(ia{sv}av)", reply.signature)
        with(DbusReader(reply.body, true)) {
            assertEquals(42, readUint32())
            align(8)
            assertEquals(0, readUint32())
            assertEquals("submenu", properties()["children-display"])
            val end = arrayEnd(1)
            val labels = mutableListOf<Any?>()
            for (id in 1..13) {
                assertEquals("(ia{sv}av)", readSignature())
                align(8)
                assertEquals(id, readUint32())
                val properties = properties()
                if (id in listOf(2, 7, 10, 12)) assertEquals("separator", properties["type"])
                else assertEquals(id == 1 || id == 13, properties["enabled"])
                labels += properties["label"]
                assertEquals(0, readUint32())
            }
            assertEquals("Show window", labels.first())
            assertEquals("Play", labels[3])
            assertEquals("Volume: 80%", labels[10])
            assertEquals("Exit", labels.last())
            assertEquals(end, pos)
            assertEquals(reply.body.size, pos)
        }
    }

    @Test
    fun propertiesRespectLanguageIdAndNameFilters() {
        val reply = assertNotNull(request("GetGroupProperties", "aias", desktopTrayState(null, "ru")) {
            writeArray(4) { writeUint32(1); writeUint32(13) }
            writeArray(4) { writeString("label") }
        })
        assertEquals("a(ia{sv})", reply.signature)
        with(DbusReader(reply.body, true)) {
            val end = arrayEnd(8)
            assertEquals(1, readUint32())
            assertEquals(mapOf<String, Any>("label" to "Показать окно"), properties())
            align(8)
            assertEquals(13, readUint32())
            assertEquals(mapOf<String, Any>("label" to "Выйти"), properties())
            assertEquals(end, pos)
        }
        val play = assertNotNull(request("GetProperty", "is") { writeUint32(4); writeString("enabled") })
        assertEquals("v", play.signature)
        with(DbusReader(play.body, true)) {
            assertEquals("b", readSignature())
            assertEquals(0, readUint32())
        }
    }

    @Test
    fun shallowAndLeafLayoutsHaveNoChildrenAndAboutToShowGroupReportsUnknownIds() {
        for ((parent, depth) in listOf(0 to 0, 1 to -1)) {
            val reply = assertNotNull(request("GetLayout", "iias") {
                writeUint32(parent)
                writeUint32(depth)
                writeArray(4) { writeString("label") }
            })
            with(DbusReader(reply.body, true)) {
                assertEquals(42, readUint32())
                align(8)
                assertEquals(parent, readUint32())
                val properties = properties()
                if (parent == 0) assertEquals(emptyMap(), properties)
                else assertEquals(mapOf<String, Any>("label" to "Show window"), properties)
                assertEquals(0, readUint32())
                assertEquals(reply.body.size, pos)
            }
        }
        val opening = assertNotNull(request("AboutToShowGroup", "ai") {
            writeArray(4) { writeUint32(0); writeUint32(222) }
        })
        assertEquals("aiai", opening.signature)
        with(DbusReader(opening.body, true)) {
            assertEquals(0, readUint32())
            assertEquals(4, readUint32())
            assertEquals(222, readUint32())
        }
    }

    private fun DbusWriter.event(id: Int, event: String = "clicked") {
        writeUint32(id)
        writeString(event)
        writeVariant("i") { writeUint32(0) }
        writeUint32(1234)
    }

    @Test
    fun onlyEnabledClicksActivateEvenInBatchedGtkEvents() {
        request("Event", "isvu") { event(1) }
        request("Event", "isvu") { event(4) }
        request("Event", "isvu") { event(13, "hovered") }
        assertEquals(listOf(TrayAction.Show), actions)
        val group = assertNotNull(request("EventGroup", "a(isvu)", signedOut.copy(canPlay = true)) {
            writeArray(8) {
                for (id in listOf(2, 4, 11, 99, 13)) writeStruct { event(id) }
            }
        })
        assertEquals(listOf(TrayAction.Show, TrayAction.PlayPause, TrayAction.ToggleMute, TrayAction.Exit), actions)
        assertEquals("ai", group.signature)
        with(DbusReader(group.body, true)) {
            assertEquals(4, readUint32())
            assertEquals(99, readUint32())
        }
    }

    @Test
    fun openingUsesCurrentLayoutAndMalformedRequestsNeverTriggerCommands() {
        val opening = assertNotNull(request("AboutToShow", "i") { writeUint32(0) })
        assertEquals("b", opening.signature)
        assertEquals(0, DbusReader(opening.body, true).readUint32())
        assertFailsWith<IllegalArgumentException> { request("Event", "isvu") { writeUint32(13); writeString("clicked") } }
        assertFailsWith<IllegalArgumentException> { request("Event", "ss") { event(13) } }
        assertFailsWith<IllegalArgumentException> { request("Event", "isvu") { event(999) } }
        assertFailsWith<IllegalArgumentException> {
            request("EventGroup", "a(isvu)") {
                writeArray(8) { writeStruct { event(13) }; writeStruct { writeUint32(1) } }
            }
        }
        assertNull(request("Unknown", "") {})
        assertEquals(emptyList(), actions)
    }

    @Test
    fun aboutToShowReportsRootUpdateWhenPendingRevisionDiffers() {
        val rootUpdate = assertNotNull(request("AboutToShow", "i", needUpdate = true) { writeUint32(0) })
        assertEquals("b", rootUpdate.signature)
        assertEquals(1, DbusReader(rootUpdate.body, true).readUint32())

        val itemUpdate = assertNotNull(request("AboutToShow", "i", needUpdate = true) { writeUint32(1) })
        assertEquals(0, DbusReader(itemUpdate.body, true).readUint32())

        val groupUpdate = assertNotNull(request("AboutToShowGroup", "ai", needUpdate = true) {
            writeArray(4) { writeUint32(0); writeUint32(1); writeUint32(222) }
        })
        assertEquals("aiai", groupUpdate.signature)
        with(DbusReader(groupUpdate.body, true)) {
            assertEquals(4, readUint32())
            assertEquals(0, readUint32())
            assertEquals(4, readUint32())
            assertEquals(222, readUint32())
            assertEquals(groupUpdate.body.size, pos)
        }
    }

    @Test
    fun writePropertiesUpdatedEmitsOnlyChangedItemsAndProperties() {
        val unchanged = DbusWriter()
        assertFalse(LinuxTrayMenu.writePropertiesUpdated(unchanged, signedOut, signedOut))
        assertEquals(0, unchanged.size)

        val tooltipOnly = DbusWriter()
        assertFalse(LinuxTrayMenu.writePropertiesUpdated(tooltipOnly, signedOut, signedOut.copy(tooltip = "YaWave · Song")))
        assertEquals(0, tooltipOnly.size)

        val volumeOutput = DbusWriter()
        val updatedVolume = signedOut.copy(volume = "Volume: 55%")
        assertTrue(LinuxTrayMenu.writePropertiesUpdated(volumeOutput, signedOut, updatedVolume))
        val volumeBytes = volumeOutput.toByteArray()
        with(DbusReader(volumeBytes, true)) {
            val updatedEnd = arrayEnd(8)
            assertEquals(11, readUint32())
            assertEquals(mapOf<String, Any>("label" to "Volume: 55%"), properties())
            assertEquals(updatedEnd, pos)
            val removedEnd = arrayEnd(8)
            assertEquals(removedEnd, pos)
            assertEquals(volumeBytes.size, pos)
        }

        val multiOutput = DbusWriter()
        val playing = signedOut.copy(canPlay = true, hasTrack = true, playPause = "Pause", volume = "Volume: muted")
        assertTrue(LinuxTrayMenu.writePropertiesUpdated(multiOutput, signedOut, playing))
        val multiBytes = multiOutput.toByteArray()
        with(DbusReader(multiBytes, true)) {
            val updatedEnd = arrayEnd(8)
            val changed = buildMap {
                while (pos < updatedEnd) {
                    align(8)
                    put(readUint32(), properties())
                }
            }
            assertEquals(updatedEnd, pos)
            assertEquals(
                mapOf(
                    3 to mapOf<String, Any>("enabled" to true),
                    4 to mapOf<String, Any>("label" to "Pause", "enabled" to true),
                    8 to mapOf<String, Any>("enabled" to true),
                    9 to mapOf<String, Any>("enabled" to true),
                    11 to mapOf<String, Any>("label" to "Volume: muted", "enabled" to true),
                ),
                changed,
            )
            assertEquals(arrayEnd(8), pos)
            assertEquals(multiBytes.size, pos)
        }
    }
}
