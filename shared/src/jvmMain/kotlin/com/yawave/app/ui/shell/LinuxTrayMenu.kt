package com.yawave.app.ui.shell

import java.io.IOException

/** Flat com.canonical.dbusmenu model. The root is 0 and each menu slot has a stable one-based ID. */
internal object LinuxTrayMenu {
    const val XML = """<interface name="com.canonical.dbusmenu">
        <property name="Version" type="u" access="read"/>
        <property name="TextDirection" type="s" access="read"/>
        <property name="Status" type="s" access="read"/>
        <property name="IconThemePath" type="as" access="read"/>
        <method name="GetLayout">
            <arg type="i" direction="in"/><arg type="i" direction="in"/><arg type="as" direction="in"/>
            <arg type="u" direction="out"/><arg type="(ia{sv}av)" direction="out"/>
        </method>
        <method name="GetGroupProperties">
            <arg type="ai" direction="in"/><arg type="as" direction="in"/><arg type="a(ia{sv})" direction="out"/>
        </method>
        <method name="GetProperty">
            <arg type="i" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="out"/>
        </method>
        <method name="Event">
            <arg type="i" direction="in"/><arg type="s" direction="in"/>
            <arg type="v" direction="in"/><arg type="u" direction="in"/>
        </method>
        <method name="EventGroup"><arg type="a(isvu)" direction="in"/><arg type="ai" direction="out"/></method>
        <method name="AboutToShow"><arg type="i" direction="in"/><arg type="b" direction="out"/></method>
        <method name="AboutToShowGroup">
            <arg type="ai" direction="in"/><arg type="ai" direction="out"/><arg type="ai" direction="out"/>
        </method>
        <signal name="LayoutUpdated"><arg type="u"/><arg type="i"/></signal>
        <signal name="ItemsPropertiesUpdated"><arg type="a(ia{sv})"/><arg type="a(ias)"/></signal>
        <signal name="ItemActivationRequested"><arg type="i"/><arg type="u"/></signal>
    </interface>"""

    fun handle(
        call: DbusMessage,
        state: DesktopTrayState,
        revision: Int,
        activate: (TrayAction) -> Unit,
        needUpdate: Boolean = false,
    ): DbusReply? {
        val expected = when (call.member) {
            "GetLayout" -> "iias"
            "GetGroupProperties" -> "aias"
            "GetProperty" -> "is"
            "Event" -> "isvu"
            "EventGroup" -> "a(isvu)"
            "AboutToShow" -> "i"
            "AboutToShowGroup" -> "ai"
            else -> return null
        }
        require(call.signature == expected)
        val entries = state.menuEntries()
        val ids = 0..entries.size
        val input = DbusReader(call.body, call.littleEndian)
        val output = DbusWriter()
        val clicks = mutableListOf<TrayAction>()
        fun readEvent(): Int {
            val id = input.readUint32()
            val event = input.readString()
            input.skipValue(input.readSignature()) // Event data is unused for plain menu commands.
            input.readUint32() // timestamp
            val entry = entries.getOrNull(id - 1)
            if (event == "clicked" && entry?.enabled == true) entry.action?.let(clicks::add)
            return id
        }
        fun properties(id: Int): Map<String, Any> {
            require(id in ids)
            if (id == 0) return mapOf("children-display" to "submenu")
            val entry = entries[id - 1]
            if (entry.action == null) return mapOf("type" to "separator")
            return mapOf("type" to "standard", "label" to entry.label, "enabled" to entry.enabled, "visible" to true)
        }
        fun writeItem(id: Int, names: List<String>) = with(output) {
            writeUint32(id)
            writeArray(8) {
                for ((key, value) in properties(id)) {
                    if (names.isEmpty() || key in names) writeDictEntry {
                        writeString(key)
                        writeProperty(value)
                    }
                }
            }
        }
        val signature = try {
            with(input) {
                when (call.member) {
                    "GetLayout" -> {
                        val parent = readUint32()
                        val depth = readUint32()
                        require(depth >= -1)
                        val names = readArray(4, call.body.size) { readString() }
                        output.writeUint32(revision)
                        output.writeStruct {
                            writeItem(parent, names)
                            writeArray(1) {
                                if (parent == 0 && depth != 0) for (id in 1..entries.size) {
                                    writeVariant("(ia{sv}av)") {
                                        writeStruct {
                                            writeItem(id, names)
                                            writeArray(1) {} // leaves
                                        }
                                    }
                                }
                            }
                        }
                        "u(ia{sv}av)"
                    }
                    "GetGroupProperties" -> {
                        val selected = readArray(4, call.body.size) { readUint32() }.distinct().ifEmpty { ids.toList() }
                        val names = readArray(4, call.body.size) { readString() }
                        output.writeArray(8) {
                            for (id in selected) if (id in ids) writeStruct { writeItem(id, names) }
                        }
                        "a(ia{sv})"
                    }
                    "GetProperty" -> {
                        output.writeProperty(requireNotNull(properties(readUint32())[readString()]))
                        "v"
                    }
                    "Event" -> {
                        require(readEvent() in ids)
                        ""
                    }
                    "EventGroup" -> {
                        val events = readArray(8, call.body.size) { readEvent() }
                        output.writeArray(4) { for (id in events) if (id !in ids) writeUint32(id) }
                        "ai"
                    }
                    "AboutToShow" -> {
                        val id = readUint32()
                        require(id in ids)
                        output.writeBoolean(id == 0 && needUpdate)
                        "b"
                    }
                    else -> { // AboutToShowGroup
                        val selected = readArray(4, call.body.size) { readUint32() }
                        output.writeArray(4) {
                            for (id in selected) if (id == 0 && needUpdate) writeUint32(id)
                        }
                        output.writeArray(4) { for (id in selected) if (id !in ids) writeUint32(id) }
                        "aiai"
                    }
                }
            }
        } catch (error: IOException) {
            throw IllegalArgumentException("Invalid D-Bus menu request", error)
        }
        require(input.pos == call.body.size)
        clicks.forEach(activate)
        return DbusReply(signature, output.toByteArray())
    }

    fun writePropertiesUpdated(output: DbusWriter, previous: DesktopTrayState, current: DesktopTrayState): Boolean {
        val prevEntries = previous.menuEntries()
        val currEntries = current.menuEntries()
        val updates = buildList {
            currEntries.forEachIndexed { index, curr ->
                if (curr.action == null) return@forEachIndexed
                val prev = prevEntries.getOrNull(index)
                val props = buildMap<String, Any> {
                    if (prev == null || prev.action == null || prev.label != curr.label) put("label", curr.label)
                    if (prev == null || prev.action == null || prev.enabled != curr.enabled) put("enabled", curr.enabled)
                }
                if (props.isNotEmpty()) add((index + 1) to props)
            }
        }
        if (updates.isEmpty()) return false
        with(output) {
            writeArray(8) {
                for ((id, props) in updates) {
                    writeStruct {
                        writeUint32(id)
                        writeArray(8) {
                            for ((key, value) in props) {
                                writeDictEntry {
                                    writeString(key)
                                    writeProperty(value)
                                }
                            }
                        }
                    }
                }
            }
            writeArray(8) {}
        }
        return true
    }

    private fun DbusWriter.writeProperty(value: Any) {
        when (value) {
            is Boolean -> writeVariant("b") { writeBoolean(value) }
            is String -> writeVariant("s") { writeString(value) }
            else -> error("Unexpected D-Bus menu property type")
        }
    }

    private inline fun <T> DbusReader.readArray(alignment: Int, size: Int, read: () -> T): List<T> {
        val length = readUint32()
        align(alignment)
        require(length in 0..(size - pos))
        val end = pos + length
        return buildList {
            while (pos < end) {
                align(alignment)
                add(read())
            }
            require(pos == end)
        }
    }
}
