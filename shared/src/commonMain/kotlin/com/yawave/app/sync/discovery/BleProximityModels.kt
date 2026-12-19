package com.yawave.app.sync.discovery

import com.yawave.app.sync.protocol.OfflineRoomCapabilities
import com.yawave.app.sync.protocol.OfflineRoomNegotiator
import com.yawave.app.sync.protocol.OfflineRoomVersion
import com.yawave.app.sync.protocol.RoomNegotiatedCompatibility
import kotlinx.serialization.Serializable

const val SYNC_BLE_ROOM_INFO_CHAR_UUID: String = "7a9b4c10-6d2e-4f8a-9c31-5e8b2a1d4f04"
const val SYNC_BLE_MANUFACTURER_ID: Int = 0x7957

object BleBeaconFlags {
    const val HOST_ANDROID: Int = 0x01
    const val HOST_IOS: Int = 0x02
    const val NEEDS_WIFI: Int = 0x04
    const val IS_PLAYING: Int = 0x08
}

data class BleProximityBeacon(
    val protocolVersion: Int = 1,
    val roomCode: String,
    val flags: Int,
    val txPowerLevel: Int = -59,
) {
    fun encodeToBytes(): ByteArray {
        val out = ByteArray(BEACON_BYTE_LENGTH)
        out[0] = (protocolVersion and 0xFF).toByte()
        val padded = roomCode.take(ROOM_CODE_LEN).trim().padEnd(ROOM_CODE_LEN, ' ')
        for (i in 0 until ROOM_CODE_LEN) {
            val code = padded[i].code
            out[1 + i] = if (code in 0x20..0x7E) code.toByte() else '?'.code.toByte()
        }
        out[7] = (flags and 0xFF).toByte()
        out[8] = txPowerLevel.coerceIn(-128, 127).toByte()
        out[9] = MAGIC_Y
        out[10] = MAGIC_W
        var xor = 0
        for (i in 0 until 11) {
            xor = xor xor (out[i].toInt() and 0xFF)
        }
        out[11] = (xor and 0xFF).toByte()
        return out
    }

    fun encodeCompactLocalName(): String =
        "$LOCAL_NAME_PREFIX:${roomCode.take(ROOM_CODE_LEN).trim()}:${(flags and 0xFF).toString(16)}"

    companion object {
        private const val BEACON_BYTE_LENGTH = 12
        private const val ROOM_CODE_LEN = 6
        private const val MAGIC_Y: Byte = 'Y'.code.toByte()
        private const val MAGIC_W: Byte = 'W'.code.toByte()
        private const val LOCAL_NAME_PREFIX = "YW1"

        fun decodeFromBytes(bytes: ByteArray): BleProximityBeacon? {
            if (bytes.size != BEACON_BYTE_LENGTH) return null
            if (bytes[9] != MAGIC_Y || bytes[10] != MAGIC_W) return null
            var xor = 0
            for (i in 0 until 11) {
                xor = xor xor (bytes[i].toInt() and 0xFF)
            }
            if ((xor and 0xFF) != (bytes[11].toInt() and 0xFF)) return null
            val version = bytes[0].toInt() and 0xFF
            if (version <= 0) return null
            val code = bytes.copyOfRange(1, 1 + ROOM_CODE_LEN).decodeToString().trim()
            val flags = bytes[7].toInt() and 0xFF
            val txPower = bytes[8].toInt()
            return BleProximityBeacon(
                protocolVersion = version,
                roomCode = code,
                flags = flags,
                txPowerLevel = txPower,
            )
        }

        fun decodeCompactLocalName(name: String?): BleProximityBeacon? {
            if (name.isNullOrBlank()) return null
            val parts = name.trim().split(':')
            if (parts.size != 3 || parts[0] != LOCAL_NAME_PREFIX) return null
            val code = parts[1].trim().take(ROOM_CODE_LEN)
            if (code.isEmpty()) return null
            val flags = parts[2].trim().toIntOrNull(16) ?: return null
            return BleProximityBeacon(
                protocolVersion = 1,
                roomCode = code,
                flags = flags,
            )
        }

        fun extractRoomCode(roomId: String): String {
            val trimmed = roomId.trim()
            val stripped = trimmed.removePrefix("room-").trim()
            return (stripped.ifEmpty { trimmed }).take(ROOM_CODE_LEN)
        }
    }
}

@Serializable
data class BleRoomPreviewInfo(
    val roomCode: String,
    val hostName: String,
    val currentTrackTitle: String? = null,
    val currentTrackArtist: String? = null,
    val inviteUri: String? = null,
    val needsWifi: Boolean = true,
    val roomVersion: Int = OfflineRoomVersion.LEGACY_V1_VERSION,
    val minCompatibleVersion: Int = OfflineRoomVersion.LEGACY_V1_VERSION,
    val compatibilityTag: String? = null,
)

data class BleProximityConfig(
    val rssiTriggerThresholdDbm: Int = -58,
    val rssiResetThresholdDbm: Int = -85,
    val emaAlpha: Float = 0.35f,
    val holdDurationMs: Long = 500L,
    val dismissCooldownMs: Long = 180_000L,
    val minSamples: Int = 3,
)

data class ProximityRoomCandidate(
    val peerId: String,
    val roomCode: String,
    val hostName: String,
    val currentTrackTitle: String?,
    val currentTrackArtist: String?,
    val rssiDbm: Int,
    val needsWifi: Boolean,
    val inviteUri: String?,
    val roomVersion: Int = OfflineRoomVersion.LEGACY_V1_VERSION,
    val minCompatibleVersion: Int = OfflineRoomVersion.LEGACY_V1_VERSION,
    val compatibilityTag: String = OfflineRoomVersion.formatCompatibilityTag(roomVersion, minCompatibleVersion),
) {
    fun hostCapabilities(): OfflineRoomCapabilities =
        OfflineRoomVersion.resolvePeerCapabilities(
            roomVersion = roomVersion,
            minCompatibleVersion = minCompatibleVersion,
            compatibilityTag = compatibilityTag,
        )

    fun evaluateCompatibility(
        local: OfflineRoomCapabilities = OfflineRoomVersion.LOCAL_CAPABILITIES,
    ): RoomNegotiatedCompatibility =
        OfflineRoomNegotiator.evaluatePair(local, hostCapabilities())
}
