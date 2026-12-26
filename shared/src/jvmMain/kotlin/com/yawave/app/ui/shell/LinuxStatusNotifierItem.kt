package com.yawave.app.ui.shell

import java.awt.Image
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.nio.ByteBuffer

internal const val ITEM_PATH = "/StatusNotifierItem"
internal const val ITEM_IFACE = "org.kde.StatusNotifierItem"
internal const val MENU_PATH = "/Menu"
internal const val MENU_IFACE = "com.canonical.dbusmenu"
internal const val PROPERTIES_IFACE = "org.freedesktop.DBus.Properties"

/** StatusNotifierItem and its exported menu share the same unique bus connection. */
internal class LinuxStatusNotifierItem(
    image: Image,
    private val activate: (TrayAction) -> Unit,
    private val onScroll: (Int, String) -> Unit = { _, _ -> },
) {
    @Volatile
    private var pixmap = iconPixmap(image, ICON_SIZE)

    fun updateIcon(image: Image) {
        pixmap = iconPixmap(image, ICON_SIZE)
    }

    fun handle(
        call: DbusMessage,
        state: DesktopTrayState,
        revision: Int,
        needUpdate: Boolean = false,
    ): DbusReply? {
        val menu = when (call.path) {
            ITEM_PATH -> false
            MENU_PATH -> true
            else -> return null
        }
        val iface = if (menu) MENU_IFACE else ITEM_IFACE
        val properties = if (menu) menuProperties else itemProperties
        return when (call.iface) {
            "org.freedesktop.DBus.Peer" -> if (call.member == "Ping") DbusReply() else null
            "org.freedesktop.DBus.Introspectable" -> if (call.member == "Introspect") {
                val xml = if (menu) LinuxTrayMenu.XML else itemXml
                reply("s") { writeString("<node>$commonXml$xml</node>") }
            } else null
            PROPERTIES_IFACE -> {
                val input = DbusReader(call.body, call.littleEndian)
                val target = input.readString()
                require(target.isEmpty() || target == iface)
                when (call.member) {
                    "GetAll" -> reply("a{sv}") {
                        writeArray(8) {
                            properties.forEach { (key, type) ->
                                writeDictEntry {
                                    writeString(key)
                                    writeVariant(type) { writeProperty(key, state, menu) }
                                }
                            }
                        }
                    }
                    "Get" -> {
                        val key = input.readString()
                        val type = properties[key] ?: return null
                        reply("v") { writeVariant(type) { writeProperty(key, state, menu) } }
                    }
                    else -> null
                }
            }
            iface -> if (menu) LinuxTrayMenu.handle(call, state, revision, activate, needUpdate) else when (call.member) {
                "Activate", "SecondaryActivate", "ContextMenu" -> {
                    require(call.signature == "ii" && call.body.size == 8)
                    activate(TrayAction.Show)
                    DbusReply()
                }
                "Scroll" -> {
                    require(call.signature == "is")
                    val input = DbusReader(call.body, call.littleEndian)
                    val delta = input.readUint32()
                    val orientation = input.readString()
                    require(input.pos == call.body.size)
                    onScroll(delta, orientation)
                    DbusReply()
                }
                else -> null
            }
            else -> null
        }
    }

    private fun DbusWriter.writeProperty(key: String, state: DesktopTrayState, menu: Boolean) {
        if (menu) {
            when (key) {
                "Version" -> writeUint32(3)
                "TextDirection" -> writeString("ltr")
                "IconThemePath" -> writeArray(4) {}
                "Status" -> writeString("normal")
            }
            return
        }
        when (key) {
            "Category" -> writeString("ApplicationStatus")
            "Id" -> writeString("yawave")
            "Title" -> writeString("YaWave")
            "Status" -> writeString("Active")
            "WindowId" -> writeUint32(0)
            "ItemIsMenu" -> writeBoolean(false)
            "Menu" -> writeObjectPath(MENU_PATH)
            "IconName", "AttentionIconName", "OverlayIconName", "AttentionMovieName", "IconThemePath" -> writeString("")
            "IconPixmap" -> writeArray(8) {
                writeStruct {
                    writeUint32(ICON_SIZE)
                    writeUint32(ICON_SIZE)
                    writeArray(1) { writeRaw(pixmap) }
                }
            }
            "OverlayIconPixmap", "AttentionIconPixmap" -> writeArray(8) {}
            "ToolTip" -> writeStruct {
                writeString("")
                writeArray(8) {}
                writeString("YaWave")
                writeString(state.tooltip.removePrefix("YaWave").removePrefix(" · ").replace("\u0000", ""))
            }
        }
    }

    private fun reply(signature: String, content: DbusWriter.() -> Unit) =
        DbusReply(signature, DbusWriter().apply(content).toByteArray())

    private companion object {
        const val ICON_SIZE = 64
        val itemProperties = mapOf(
            "Category" to "s", "Id" to "s", "Title" to "s", "Status" to "s", "WindowId" to "i",
            "IconName" to "s", "IconPixmap" to "a(iiay)", "IconThemePath" to "s",
            "OverlayIconName" to "s", "OverlayIconPixmap" to "a(iiay)", "AttentionIconName" to "s",
            "AttentionIconPixmap" to "a(iiay)", "AttentionMovieName" to "s", "ToolTip" to "(sa(iiay)ss)",
            "ItemIsMenu" to "b", "Menu" to "o",
        )
        val menuProperties = mapOf("Version" to "u", "TextDirection" to "s", "Status" to "s", "IconThemePath" to "as")
        const val commonXml = """
            <interface name="org.freedesktop.DBus.Introspectable">
              <method name="Introspect"><arg type="s" direction="out"/></method>
            </interface>
            <interface name="org.freedesktop.DBus.Peer"><method name="Ping"/></interface>
            <interface name="org.freedesktop.DBus.Properties">
              <method name="Get"><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="out"/></method>
              <method name="GetAll"><arg type="s" direction="in"/><arg type="a{sv}" direction="out"/></method>
            </interface>"""
        val itemXml = buildString {
            append("""<interface name="$ITEM_IFACE">""")
            for ((key, type) in itemProperties) append("""<property name="$key" type="$type" access="read"/>""")
            for (method in listOf("Activate", "SecondaryActivate", "ContextMenu")) {
                append("""<method name="$method"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>""")
            }
            append("""<method name="Scroll"><arg name="delta" type="i" direction="in"/><arg name="orientation" type="s" direction="in"/></method>""")
            append("""<signal name="NewToolTip"/><signal name="NewIcon"/></interface>""")
        }

        // D-Bus specifies network byte order ARGB, even on a little-endian session bus.
        fun iconPixmap(image: Image, size: Int): ByteArray {
            val bitmap = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val graphics = bitmap.createGraphics()
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                graphics.drawImage(image, 0, 0, size, size, null)
            } finally {
                graphics.dispose()
            }
            val buffer = ByteBuffer.allocate(size * size * 4)
            buffer.asIntBuffer().put(bitmap.getRGB(0, 0, size, size, null, 0, size))
            return buffer.array()
        }
    }
}
