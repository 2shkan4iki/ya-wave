package com.yawave.app.ui.shell

import com.yawave.app.ui.state.RepeatMode
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class MprisCallbacks(
    val onPlay: () -> Unit,
    val onPause: () -> Unit,
    val onPlayPause: () -> Unit,
    val onStop: () -> Unit,
    val onNext: () -> Unit,
    val onPrevious: () -> Unit,
    val onSeekToSec: (Float) -> Unit = {},
    val onSetShuffle: (Boolean) -> Unit = {},
    val onSetRepeatMode: (RepeatMode) -> Unit = {},
    val onSetVolume: ((Float) -> Unit)? = null,
    val onRaise: (() -> Unit)? = null,
    val onQuit: (() -> Unit)? = null,
)

internal fun sanitizeMprisTrackPath(trackId: String?): String {
    if (trackId.isNullOrBlank()) return "/org/mpris/MediaPlayer2/TrackList/NoTrack"
    val clean = buildString(trackId.length) {
        for (ch in trackId) {
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_') {
                append(ch)
            } else {
                append('_')
            }
        }
    }.ifEmpty { "current" }
    return "/com/yawave/track/$clean"
}

/**
 * Pure-Kotlin MPRIS2 controller for Linux D-Bus.
 * Exposes playback controls to system media keys, playerctl, and desktop environments.
 */
internal class MprisMediaController(
    private val callbacks: MprisCallbacks,
    private val busNamePrefix: String = "org.mpris.MediaPlayer2.yawave",
    private val socketPath: Path? = parseDbusSessionUnixPath(),
    private val dispatch: (() -> Unit) -> Unit = { it() },
    private val desktopEntry: String = resolveLinuxDesktopEntry(),
    private val volumeProvider: () -> Float = { 1f },
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val metadataRef = AtomicReference<PlatformMediaMetadata?>(null)
    private val artUrlOverrideRef = AtomicReference<Pair<String?, String>?>(null)

    @Volatile
    private var channel: DbusConnection? = null

    @Volatile
    private var readerThread: Thread? = null

    @Volatile
    var ownedBusName: String? = null
        private set

    private data class SignificantSnapshot(
        val trackId: String?,
        val title: String?,
        val artists: List<String>,
        val album: String?,
        val coverUrl: String?,
        val artUrlOverride: String?,
        val durationMs: Long,
        val isPlaying: Boolean,
        val canGoNext: Boolean,
        val canGoPrevious: Boolean,
        val isShuffled: Boolean,
        val repeatMode: RepeatMode,
        val rateHundredths: Int,
    )

    private val snapshotLock = Any()
    private var lastSnapshot: SignificantSnapshot? = null

    fun start(): Boolean {
        val path = socketPath ?: return false
        if (!Files.exists(path)) return false
        return runCatching {
            val ch = DbusConnection()
            channel = ch
            ch.connect(path)

            // Request primary or instance-unique MPRIS bus name
            val acquired = requestBusName(ch, busNamePrefix)
                ?: requestBusName(ch, "$busNamePrefix.instance${ProcessHandle.current().pid()}")
            if (acquired == null) {
                ch.close()
                channel = null
                return false
            }
            ownedBusName = acquired

            val t = Thread({ readLoop(ch) }, "yawave-mpris-dbus").apply {
                isDaemon = true
                start()
            }
            readerThread = t
            true
        }.getOrElse {
            close()
            false
        }
    }

    fun updatePositionSnapshot(metadata: PlatformMediaMetadata?) {
        metadataRef.set(metadata)
    }

    fun updateMetadata(metadata: PlatformMediaMetadata?, artUrlOverride: String? = null) {
        val normalizedOverride = artUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
        artUrlOverrideRef.set(normalizedOverride?.let { metadata?.coverUrl to it })
        metadataRef.set(metadata)
        val ch = channel ?: return
        if (closed.get()) return
        val snap = SignificantSnapshot(
            trackId = metadata?.trackId,
            title = metadata?.title,
            artists = metadata?.artists.orEmpty(),
            album = metadata?.album,
            coverUrl = metadata?.coverUrl,
            artUrlOverride = normalizedOverride,
            durationMs = metadata?.durationMs ?: 0L,
            isPlaying = metadata?.isPlaying ?: false,
            canGoNext = metadata?.canGoNext ?: false,
            canGoPrevious = metadata?.canGoPrevious ?: false,
            isShuffled = metadata?.isShuffled ?: false,
            repeatMode = metadata?.repeatMode ?: RepeatMode.Off,
            rateHundredths = (effectiveRateDouble(metadata) * 100.0).toInt(),
        )
        synchronized(snapshotLock) {
            if (snap == lastSnapshot) return
            try {
                emitPropertiesChanged(ch, metadata, normalizedOverride)
                lastSnapshot = snap
            } catch (_: Throwable) {
            }
        }
    }

    fun emitSeeked(positionMs: Long) {
        val ch = channel ?: return
        if (closed.get()) return
        runCatching {
            emitSeekedUs(ch, positionMs.coerceAtLeast(0L) * 1000L)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            channel?.close()
        } catch (_: Throwable) {
        }
        channel = null
        readerThread?.interrupt()
        readerThread = null
    }

    private fun requestBusName(ch: DbusConnection, name: String): String? {
        val serial = ch.call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName", "su") {
            writeString(name)
            writeUint32(0) // flags
        }
        val reply = ch.awaitReply(serial) { handleMethodCall(ch, it) } ?: return null
        if (reply.type != DbusMessage.TYPE_METHOD_RETURN || reply.body.size < 4) return null
        val code = DbusReader(reply.body, reply.littleEndian).readUint32()
        // 1 = PRIMARY_OWNER, 4 = ALREADY_OWNER
        return if (code == 1 || code == 4) name else null
    }

    private fun readLoop(ch: DbusConnection) {
        while (!closed.get()) {
            val msg = try {
                ch.readMessage()
            } catch (_: Exception) {
                break
            } ?: break
            if (msg.type == DbusMessage.TYPE_METHOD_CALL) {
                try {
                    handleMethodCall(ch, msg)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun handleMethodCall(ch: DbusConnection, msg: DbusMessage) {
        val expectsReply = (msg.flags and DbusMessage.FLAG_NO_REPLY_EXPECTED) == 0
        val member = msg.member.orEmpty()
        val iface = msg.iface.orEmpty()

        when {
            iface == "org.freedesktop.DBus.Peer" && member == "Ping" -> {
                if (expectsReply) ch.sendReturn(msg)
            }
            iface == "org.freedesktop.DBus.Introspectable" && member == "Introspect" -> {
                val body = DbusWriter().apply { writeString(MPRIS_INTROSPECTION_XML) }.toByteArray()
                if (expectsReply) ch.sendReturn(msg, signature = "s", body = body)
            }
            iface == "org.freedesktop.DBus.Properties" && member == "GetAll" -> {
                val targetIface = runCatching {
                    DbusReader(msg.body, msg.littleEndian).readString()
                }.getOrDefault("")
                val body = encodePropertiesDict(targetIface, metadataRef.get())
                if (expectsReply) ch.sendReturn(msg, signature = "a{sv}", body = body)
            }
            iface == "org.freedesktop.DBus.Properties" && member == "Get" -> {
                val reader = DbusReader(msg.body, msg.littleEndian)
                val targetIface = runCatching { reader.readString() }.getOrDefault("")
                val propName = runCatching { reader.readString() }.getOrDefault("")
                val encoded = encodeSinglePropertyVariant(targetIface, propName, metadataRef.get())
                if (expectsReply) {
                    if (encoded != null) {
                        ch.sendReturn(msg, signature = "v", body = encoded)
                    } else {
                        ch.sendError(msg, "org.freedesktop.DBus.Error.UnknownProperty", "Unknown property $targetIface.$propName")
                    }
                }
            }
            iface == "org.freedesktop.DBus.Properties" && member == "Set" -> {
                handlePropertySet(ch, msg, expectsReply)
            }
            iface == "org.mpris.MediaPlayer2" && member == "Raise" -> {
                callbacks.onRaise?.let(dispatch)
                if (expectsReply) ch.sendReturn(msg)
            }
            iface == "org.mpris.MediaPlayer2" && member == "Quit" -> {
                callbacks.onQuit?.let(dispatch)
                if (expectsReply) ch.sendReturn(msg)
            }
            iface == "org.mpris.MediaPlayer2.Player" -> {
                when (member) {
                    "Play" -> {
                        dispatch(callbacks.onPlay)
                        if (expectsReply) ch.sendReturn(msg)
                    }
                    "Pause" -> {
                        dispatch(callbacks.onPause)
                        if (expectsReply) ch.sendReturn(msg)
                    }
                    "PlayPause" -> {
                        dispatch(callbacks.onPlayPause)
                        if (expectsReply) ch.sendReturn(msg)
                    }
                    "Stop" -> {
                        dispatch(callbacks.onStop)
                        if (expectsReply) ch.sendReturn(msg)
                    }
                    "Next" -> {
                        dispatch(callbacks.onNext)
                        if (expectsReply) ch.sendReturn(msg)
                    }
                    "Previous" -> {
                        dispatch(callbacks.onPrevious)
                        if (expectsReply) ch.sendReturn(msg)
                    }
                    "Seek" -> handleSeek(ch, msg, expectsReply)
                    "SetPosition" -> handleSetPosition(ch, msg, expectsReply)
                    else -> {
                        if (expectsReply) {
                            ch.sendError(msg, "org.freedesktop.DBus.Error.UnknownMethod", "Unknown method $iface.$member")
                        }
                    }
                }
            }
            else -> {
                if (expectsReply) {
                    ch.sendError(msg, "org.freedesktop.DBus.Error.UnknownMethod", "Unknown method $iface.$member")
                }
            }
        }
    }

    private fun handlePropertySet(ch: DbusConnection, msg: DbusMessage, expectsReply: Boolean) {
        val parsed = runCatching {
            val reader = DbusReader(msg.body, msg.littleEndian)
            val targetIface = reader.readString()
            val propName = reader.readString()
            val sig = reader.readSignature()
            Triple(targetIface, propName, sig to reader)
        }.getOrNull()

        if (parsed == null) {
            if (expectsReply) ch.sendError(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Malformed Properties.Set arguments")
            return
        }

        val (targetIface, propName, sigAndReader) = parsed
        val (sig, reader) = sigAndReader
        if (targetIface != "org.mpris.MediaPlayer2.Player") {
            if (expectsReply) ch.sendError(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Property $targetIface.$propName is not writable")
            return
        }

        val valid = when (propName) {
            "Shuffle" -> if (sig == "b") {
                runCatching { reader.readBoolean() }.getOrNull()?.let { enabled ->
                    dispatch { callbacks.onSetShuffle(enabled) }
                    true
                } ?: false
            } else {
                false
            }
            "LoopStatus" -> if (sig == "s") {
                runCatching { reader.readString() }.getOrNull()?.let { status ->
                    val mode = when (status) {
                        "None" -> RepeatMode.Off
                        "Track" -> RepeatMode.One
                        "Playlist" -> RepeatMode.All
                        else -> null
                    }
                    if (mode != null) {
                        dispatch { callbacks.onSetRepeatMode(mode) }
                        true
                    } else {
                        false
                    }
                } ?: false
            } else {
                false
            }
            "Volume" -> if (sig == "d") {
                runCatching { reader.readDouble() }.getOrNull()?.let { vol ->
                    if (vol.isNaN()) {
                        false
                    } else {
                        val clamped = vol.toFloat().coerceIn(0f, 1f)
                        callbacks.onSetVolume?.let { cb -> dispatch { cb(clamped) } }
                        true
                    }
                } ?: false
            } else {
                false
            }
            else -> false
        }

        if (expectsReply) {
            if (valid) {
                ch.sendReturn(msg)
            } else {
                ch.sendError(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Invalid or read-only property $targetIface.$propName")
            }
        }
    }

    private fun handleSeek(ch: DbusConnection, msg: DbusMessage, expectsReply: Boolean) {
        val offsetUs = runCatching {
            DbusReader(msg.body, msg.littleEndian).readInt64()
        }.getOrNull()
        if (offsetUs == null) {
            if (expectsReply) ch.sendError(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Invalid Seek offset")
            return
        }

        val meta = metadataRef.get()
        var seekedUs: Long? = null
        if (meta != null) {
            val currentPosMs = meta.positionMs.coerceAtLeast(0L)
            val deltaMs = offsetUs / 1000L
            val rawTargetMs = when {
                deltaMs > 0L && currentPosMs > Long.MAX_VALUE - deltaMs -> Long.MAX_VALUE
                deltaMs < 0L && currentPosMs < Long.MIN_VALUE - deltaMs -> Long.MIN_VALUE
                else -> currentPosMs + deltaMs
            }
            val targetMs = if (meta.durationMs > 0L) {
                rawTargetMs.coerceIn(0L, meta.durationMs)
            } else {
                rawTargetMs.coerceAtLeast(0L)
            }
            metadataRef.compareAndSet(meta, meta.copy(positionMs = targetMs))
            dispatch { callbacks.onSeekToSec(targetMs / 1000f) }
            seekedUs = if (targetMs > Long.MAX_VALUE / 1000L) Long.MAX_VALUE else targetMs * 1000L
        }

        if (expectsReply) ch.sendReturn(msg)
        if (seekedUs != null) {
            runCatching { emitSeekedUs(ch, seekedUs) }
        }
    }

    private fun handleSetPosition(ch: DbusConnection, msg: DbusMessage, expectsReply: Boolean) {
        val parsed = runCatching {
            val reader = DbusReader(msg.body, msg.littleEndian)
            reader.readString() to reader.readInt64()
        }.getOrNull()
        if (parsed == null) {
            if (expectsReply) ch.sendError(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Invalid SetPosition arguments")
            return
        }

        val (trackId, positionUs) = parsed
        val meta = metadataRef.get()
        var seekedUs: Long? = null
        if (meta != null && trackId == sanitizeMprisTrackPath(meta.trackId)) {
            val maxUs = if (meta.durationMs > 0L) {
                if (meta.durationMs > Long.MAX_VALUE / 1000L) Long.MAX_VALUE else meta.durationMs * 1000L
            } else {
                Long.MAX_VALUE
            }
            val clampedUs = positionUs.coerceIn(0L, maxUs)
            val targetMs = clampedUs / 1000L
            metadataRef.compareAndSet(meta, meta.copy(positionMs = targetMs))
            dispatch { callbacks.onSeekToSec(targetMs / 1000f) }
            seekedUs = clampedUs
        }

        if (expectsReply) ch.sendReturn(msg)
        if (seekedUs != null) {
            runCatching { emitSeekedUs(ch, seekedUs) }
        }
    }

    private fun emitSeekedUs(ch: DbusConnection, positionUs: Long) {
        ch.signal(
            path = MPRIS_OBJECT_PATH,
            iface = "org.mpris.MediaPlayer2.Player",
            member = "Seeked",
            signature = "x",
        ) {
            writeInt64(positionUs.coerceAtLeast(0L))
        }
    }

    private fun emitPropertiesChanged(
        ch: DbusConnection,
        meta: PlatformMediaMetadata?,
        artUrlOverride: String? = resolveArtUrlOverride(meta),
    ) {
        ch.signal(MPRIS_OBJECT_PATH, "org.freedesktop.DBus.Properties", "PropertiesChanged", "sa{sv}as") {
            writeString("org.mpris.MediaPlayer2.Player")
            writePlayerPropertiesArray(meta, artUrlOverride)
            writeArray(elementAlign = 4) {} // invalidated properties
        }
    }

    private fun resolveArtUrlOverride(meta: PlatformMediaMetadata?): String? {
        if (meta == null) return null
        return artUrlOverrideRef.get()?.takeIf { it.first == meta.coverUrl }?.second
    }

    private fun encodePropertiesDict(iface: String, meta: PlatformMediaMetadata?): ByteArray {
        val artOverride = resolveArtUrlOverride(meta)
        val w = DbusWriter()
        when (iface) {
            "org.mpris.MediaPlayer2" -> w.writeRootPropertiesArray()
            "org.mpris.MediaPlayer2.Player" -> w.writePlayerPropertiesArray(meta, artOverride)
            "" -> w.writeArray(elementAlign = 8) {
                writeRootPropertyEntries()
                writePlayerPropertyEntries(meta, artOverride)
            }
            else -> w.writeArray(elementAlign = 8) {}
        }
        return w.toByteArray()
    }

    private fun encodeSinglePropertyVariant(
        iface: String,
        prop: String,
        meta: PlatformMediaMetadata?,
    ): ByteArray? {
        val artOverride = resolveArtUrlOverride(meta)
        val w = DbusWriter()
        when (iface) {
            "org.mpris.MediaPlayer2" -> when (prop) {
                "CanQuit" -> w.writeVariant("b") { writeBoolean(callbacks.onQuit != null) }
                "CanRaise" -> w.writeVariant("b") { writeBoolean(callbacks.onRaise != null) }
                "HasTrackList" -> w.writeVariant("b") { writeBoolean(false) }
                "Identity" -> w.writeVariant("s") { writeString("YaWave") }
                "DesktopEntry" -> w.writeVariant("s") { writeString(desktopEntry) }
                "SupportedUriSchemes", "SupportedMimeTypes" -> w.writeVariant("as") {
                    writeArray(elementAlign = 4) {}
                }
                else -> return null
            }
            "org.mpris.MediaPlayer2.Player" -> when (prop) {
                "PlaybackStatus" -> w.writeVariant("s") { writeString(playbackStatusString(meta)) }
                "LoopStatus" -> w.writeVariant("s") { writeString(loopStatusString(meta)) }
                "Rate" -> w.writeVariant("d") { writeDouble(effectiveRateDouble(meta)) }
                "Shuffle" -> w.writeVariant("b") { writeBoolean(meta?.isShuffled ?: false) }
                "Metadata" -> w.writeVariant("a{sv}") { writeTrackMetadataArray(meta, artOverride) }
                "Volume" -> w.writeVariant("d") { writeDouble(currentVolumeDouble()) }
                "Position" -> w.writeVariant("x") { writeInt64((meta?.positionMs ?: 0L) * 1000L) }
                "MinimumRate" -> w.writeVariant("d") { writeDouble(0.5) }
                "MaximumRate" -> w.writeVariant("d") { writeDouble(2.0) }
                "CanGoNext" -> w.writeVariant("b") { writeBoolean(meta?.canGoNext ?: false) }
                "CanGoPrevious" -> w.writeVariant("b") { writeBoolean(meta?.canGoPrevious ?: false) }
                "CanPlay" -> w.writeVariant("b") { writeBoolean(true) }
                "CanPause" -> w.writeVariant("b") { writeBoolean(true) }
                "CanSeek" -> w.writeVariant("b") { writeBoolean(meta != null) }
                "CanControl" -> w.writeVariant("b") { writeBoolean(true) }
                else -> return null
            }
            else -> return null
        }
        return w.toByteArray()
    }

    private fun playbackStatusString(meta: PlatformMediaMetadata?): String = when {
        meta == null -> "Stopped"
        meta.isPlaying -> "Playing"
        else -> "Paused"
    }

    private fun effectiveRateDouble(meta: PlatformMediaMetadata?): Double = when {
        meta == null || !meta.isPlaying || meta.isBuffering -> 0.0
        else -> meta.playbackRate.toDouble()
            .takeIf { it.isFinite() && it > 0.0 }
            ?.coerceIn(0.5, 2.0)
            ?: 1.0
    }

    private fun loopStatusString(meta: PlatformMediaMetadata?): String = when (meta?.repeatMode ?: RepeatMode.Off) {
        RepeatMode.Off -> "None"
        RepeatMode.One -> "Track"
        RepeatMode.All -> "Playlist"
    }

    private fun currentVolumeDouble(): Double {
        val raw = runCatching { volumeProvider().toDouble() }.getOrDefault(1.0)
        return if (raw.isNaN()) 1.0 else raw.coerceIn(0.0, 1.0)
    }

    private fun DbusWriter.writeRootPropertiesArray() {
        writeArray(elementAlign = 8) {
            writeRootPropertyEntries()
        }
    }

    private fun DbusWriter.writeRootPropertyEntries() {
        writeDictEntry { writeString("CanQuit"); writeVariant("b") { writeBoolean(callbacks.onQuit != null) } }
        writeDictEntry { writeString("CanRaise"); writeVariant("b") { writeBoolean(callbacks.onRaise != null) } }
        writeDictEntry { writeString("HasTrackList"); writeVariant("b") { writeBoolean(false) } }
        writeDictEntry { writeString("Identity"); writeVariant("s") { writeString("YaWave") } }
        writeDictEntry { writeString("DesktopEntry"); writeVariant("s") { writeString(desktopEntry) } }
        writeDictEntry { writeString("SupportedUriSchemes"); writeVariant("as") { writeArray(4) {} } }
        writeDictEntry { writeString("SupportedMimeTypes"); writeVariant("as") { writeArray(4) {} } }
    }

    private fun DbusWriter.writePlayerPropertiesArray(
        meta: PlatformMediaMetadata?,
        artUrlOverride: String? = null,
    ) {
        writeArray(elementAlign = 8) {
            writePlayerPropertyEntries(meta, artUrlOverride)
        }
    }

    private fun DbusWriter.writePlayerPropertyEntries(
        meta: PlatformMediaMetadata?,
        artUrlOverride: String? = null,
    ) {
        writeDictEntry { writeString("PlaybackStatus"); writeVariant("s") { writeString(playbackStatusString(meta)) } }
        writeDictEntry { writeString("LoopStatus"); writeVariant("s") { writeString(loopStatusString(meta)) } }
        writeDictEntry { writeString("Rate"); writeVariant("d") { writeDouble(effectiveRateDouble(meta)) } }
        writeDictEntry { writeString("Shuffle"); writeVariant("b") { writeBoolean(meta?.isShuffled ?: false) } }
        writeDictEntry { writeString("Metadata"); writeVariant("a{sv}") { writeTrackMetadataArray(meta, artUrlOverride) } }
        writeDictEntry { writeString("Volume"); writeVariant("d") { writeDouble(currentVolumeDouble()) } }
        writeDictEntry { writeString("Position"); writeVariant("x") { writeInt64((meta?.positionMs ?: 0L) * 1000L) } }
        writeDictEntry { writeString("MinimumRate"); writeVariant("d") { writeDouble(0.5) } }
        writeDictEntry { writeString("MaximumRate"); writeVariant("d") { writeDouble(2.0) } }
        writeDictEntry { writeString("CanGoNext"); writeVariant("b") { writeBoolean(meta?.canGoNext ?: false) } }
        writeDictEntry { writeString("CanGoPrevious"); writeVariant("b") { writeBoolean(meta?.canGoPrevious ?: false) } }
        writeDictEntry { writeString("CanPlay"); writeVariant("b") { writeBoolean(true) } }
        writeDictEntry { writeString("CanPause"); writeVariant("b") { writeBoolean(true) } }
        writeDictEntry { writeString("CanSeek"); writeVariant("b") { writeBoolean(meta != null) } }
        writeDictEntry { writeString("CanControl"); writeVariant("b") { writeBoolean(true) } }
    }

    private fun DbusWriter.writeTrackMetadataArray(
        meta: PlatformMediaMetadata?,
        artUrlOverride: String? = null,
    ) {
        writeArray(elementAlign = 8) {
            if (meta == null) return@writeArray
            writeDictEntry {
                writeString("mpris:trackid")
                writeVariant("o") { writeObjectPath(sanitizeMprisTrackPath(meta.trackId)) }
            }
            if (meta.durationMs > 0L) {
                writeDictEntry {
                    writeString("mpris:length")
                    writeVariant("x") { writeInt64(meta.durationMs * 1000L) }
                }
            }
            writeDictEntry {
                writeString("xesam:title")
                writeVariant("s") { writeString(meta.title) }
            }
            if (meta.artists.isNotEmpty()) {
                writeDictEntry {
                    writeString("xesam:artist")
                    writeVariant("as") {
                        writeArray(elementAlign = 4) {
                            meta.artists.forEach { writeString(it) }
                        }
                    }
                }
            }
            if (meta.album.isNotBlank()) {
                writeDictEntry {
                    writeString("xesam:album")
                    writeVariant("s") { writeString(meta.album) }
                }
            }
            val effectiveArtUrl = artUrlOverride?.takeIf { it.isNotBlank() }
                ?: meta.coverUrl?.takeIf { it.isNotBlank() }
            if (effectiveArtUrl != null) {
                writeDictEntry {
                    writeString("mpris:artUrl")
                    writeVariant("s") { writeString(effectiveArtUrl) }
                }
            }
        }
    }

    companion object {
        private const val MPRIS_OBJECT_PATH = "/org/mpris/MediaPlayer2"

        private val MPRIS_INTROSPECTION_XML = """
            <!DOCTYPE node PUBLIC "-//freedesktop//DTD D-BUS Object Introspection 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/introspect.dtd">
            <node name="/org/mpris/MediaPlayer2">
              <interface name="org.freedesktop.DBus.Introspectable">
                <method name="Introspect">
                  <arg name="xml_data" type="s" direction="out"/>
                </method>
              </interface>
              <interface name="org.freedesktop.DBus.Peer">
                <method name="Ping"/>
              </interface>
              <interface name="org.freedesktop.DBus.Properties">
                <method name="Get">
                  <arg name="interface_name" type="s" direction="in"/>
                  <arg name="property_name" type="s" direction="in"/>
                  <arg name="value" type="v" direction="out"/>
                </method>
                <method name="GetAll">
                  <arg name="interface_name" type="s" direction="in"/>
                  <arg name="properties" type="a{sv}" direction="out"/>
                </method>
                <method name="Set">
                  <arg name="interface_name" type="s" direction="in"/>
                  <arg name="property_name" type="s" direction="in"/>
                  <arg name="value" type="v" direction="in"/>
                </method>
                <signal name="PropertiesChanged">
                  <arg name="interface_name" type="s"/>
                  <arg name="changed_properties" type="a{sv}"/>
                  <arg name="invalidated_properties" type="as"/>
                </signal>
              </interface>
              <interface name="org.mpris.MediaPlayer2">
                <method name="Raise"/>
                <method name="Quit"/>
                <property name="CanQuit" type="b" access="read"/>
                <property name="CanRaise" type="b" access="read"/>
                <property name="HasTrackList" type="b" access="read"/>
                <property name="Identity" type="s" access="read"/>
                <property name="DesktopEntry" type="s" access="read"/>
                <property name="SupportedUriSchemes" type="as" access="read"/>
                <property name="SupportedMimeTypes" type="as" access="read"/>
              </interface>
              <interface name="org.mpris.MediaPlayer2.Player">
                <method name="Next"/>
                <method name="Previous"/>
                <method name="Pause"/>
                <method name="PlayPause"/>
                <method name="Stop"/>
                <method name="Play"/>
                <method name="Seek">
                  <arg name="Offset" type="x" direction="in"/>
                </method>
                <method name="SetPosition">
                  <arg name="TrackId" type="o" direction="in"/>
                  <arg name="Position" type="x" direction="in"/>
                </method>
                <signal name="Seeked">
                  <arg name="Position" type="x"/>
                </signal>
                <property name="PlaybackStatus" type="s" access="read"/>
                <property name="LoopStatus" type="s" access="readwrite"/>
                <property name="Rate" type="d" access="read"/>
                <property name="Shuffle" type="b" access="readwrite"/>
                <property name="Metadata" type="a{sv}" access="read"/>
                <property name="Volume" type="d" access="readwrite"/>
                <property name="Position" type="x" access="read"/>
                <property name="MinimumRate" type="d" access="read"/>
                <property name="MaximumRate" type="d" access="read"/>
                <property name="CanGoNext" type="b" access="read"/>
                <property name="CanGoPrevious" type="b" access="read"/>
                <property name="CanPlay" type="b" access="read"/>
                <property name="CanPause" type="b" access="read"/>
                <property name="CanSeek" type="b" access="read"/>
                <property name="CanControl" type="b" access="read"/>
              </interface>
            </node>
        """.trimIndent()
    }
}
