package com.yawave.app.sync.protocol

import kotlinx.serialization.Serializable

@Serializable
enum class InviteTransportMode {
    BLE_ONLY,
    LOCAL_HOTSPOT,
    LAN_BONJOUR,
    REMOTE_RELAY,
}

@Serializable
data class SyncInvitePayload(
    val protocolVersion: Int = SyncMessage.CURRENT_PROTOCOL_VERSION,
    val roomId: String,
    val hostPlatform: String,
    val transportMode: InviteTransportMode,
    val wifiSsid: String? = null,
    val wifiPassphrase: String? = null,
    val hostIp: String? = null,
    val port: Int? = null,
    val sessionToken: String,
    val bleServiceUuid: String? = null,
    val relayUrl: String? = null,
    val joinCode: String? = null,
    val wsPath: String? = null,
    val minCompatibleVersion: Int = OfflineRoomVersion.MIN_COMPATIBLE_VERSION,
    val compatibilityTag: String = OfflineRoomVersion.formatCompatibilityTag(protocolVersion, minCompatibleVersion),
) {
    fun toHostCapabilities(): OfflineRoomCapabilities =
        OfflineRoomVersion.resolvePeerCapabilities(
            roomVersion = protocolVersion,
            minCompatibleVersion = minCompatibleVersion,
            compatibilityTag = compatibilityTag,
        )

    /**
     * Encodes this invite into a compact `yawave-sync://v1?...` URI.
     */
    fun toUri(): String {
        val params = buildList {
            add("v" to protocolVersion.toString())
            add("minv" to minCompatibleVersion.toString())
            add("compat" to compatibilityTag)
            add("room" to roomId)
            add("platform" to hostPlatform)
            add("mode" to transportMode.name)
            wifiSsid?.let { add("ssid" to it) }
            wifiPassphrase?.let { add("pass" to it) }
            hostIp?.let { add("ip" to it) }
            port?.let { add("port" to it.toString()) }
            add("token" to sessionToken)
            bleServiceUuid?.let { add("ble" to it) }
            relayUrl?.takeIf { it.isNotBlank() }?.let { add("relay" to it) }
            joinCode?.takeIf { it.isNotBlank() }?.let { add("code" to it) }
            wsPath?.takeIf { it.isNotBlank() }?.let { add("wsPath" to it) }
        }
        val query = params.joinToString(separator = "&") { (k, v) ->
            "${percentEncode(k)}=${percentEncode(v)}"
        }
        return "$URI_PREFIX$query"
    }

    /**
     * Builds a standard Wi-Fi QR code string (`WIFI:T:WPA;S:<escapedSsid>;P:<escapedPass>;;`)
     * when [wifiSsid] is present, or `null` otherwise.
     */
    fun toWifiQrString(): String? {
        val ssid = wifiSsid?.takeIf { it.isNotEmpty() } ?: return null
        return buildWifiQrString(ssid = ssid, passphrase = wifiPassphrase)
    }

    companion object {
        const val URI_SCHEME: String = "yawave-sync"
        const val URI_VERSION_HOST: String = "v1"
        const val URI_PREFIX: String = "$URI_SCHEME://$URI_VERSION_HOST?"

        private const val HEX_DIGITS = "0123456789ABCDEF"

        /**
         * Decodes a compact `yawave-sync://v1?...` URI into a [SyncInvitePayload].
         */
        fun fromUri(uri: String): SyncInvitePayload {
            val trimmed = uri.trim()
            val expectedSchemePrefix = "$URI_SCHEME://"
            require(trimmed.startsWith(expectedSchemePrefix, ignoreCase = true)) {
                "Unsupported sync invite URI scheme: $uri"
            }
            val afterScheme = trimmed.substring(expectedSchemePrefix.length)
            val questionIdx = afterScheme.indexOf('?')
            require(questionIdx >= 0) { "Sync invite URI missing query parameters: $uri" }

            val authorityAndPath = afterScheme.substring(0, questionIdx).trimEnd('/')
            require(authorityAndPath.equals(URI_VERSION_HOST, ignoreCase = true)) {
                "Unsupported sync invite URI version: $authorityAndPath"
            }

            val query = afterScheme.substring(questionIdx + 1)
            val params = LinkedHashMap<String, String>()
            if (query.isNotEmpty()) {
                for (pair in query.split('&')) {
                    if (pair.isEmpty()) continue
                    val eqIdx = pair.indexOf('=')
                    val rawKey = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
                    val rawVal = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
                    params[percentDecode(rawKey)] = percentDecode(rawVal)
                }
            }

            val parsedV = params["v"]?.toIntOrNull()
            val parsedMinV = params["minv"]?.toIntOrNull()
            val parsedCompat = params["compat"]?.takeIf { it.isNotBlank() }
            val resolvedCaps = if (parsedV == null && parsedCompat == null) {
                OfflineRoomVersion.legacyCapabilities(OfflineRoomVersion.LEGACY_V1_VERSION)
            } else {
                OfflineRoomVersion.resolvePeerCapabilities(
                    roomVersion = parsedV,
                    minCompatibleVersion = parsedMinV,
                    compatibilityTag = parsedCompat,
                )
            }
            val roomId = params["room"]?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Sync invite URI missing 'room'")
            val hostPlatform = params["platform"]?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Sync invite URI missing 'platform'")
            val modeRaw = params["mode"]?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Sync invite URI missing 'mode'")
            val transportMode = InviteTransportMode.entries.firstOrNull { it.name == modeRaw }
                ?: throw IllegalArgumentException("Unknown invite transport mode: $modeRaw")
            val sessionToken = params["token"]?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Sync invite URI missing 'token'")

            val port = params["port"]?.let { rawPort ->
                val parsed = rawPort.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid port in sync invite URI: $rawPort")
                require(parsed in 1..65535) { "Port out of range in sync invite URI: $parsed" }
                parsed
            }

            return SyncInvitePayload(
                protocolVersion = resolvedCaps.roomVersion,
                roomId = roomId,
                hostPlatform = hostPlatform,
                transportMode = transportMode,
                wifiSsid = params["ssid"],
                wifiPassphrase = params["pass"],
                hostIp = params["ip"],
                port = port,
                sessionToken = sessionToken,
                bleServiceUuid = params["ble"],
                relayUrl = params["relay"]?.takeIf { it.isNotBlank() },
                joinCode = params["code"]?.takeIf { it.isNotBlank() },
                wsPath = params["wsPath"]?.takeIf { it.isNotBlank() },
                minCompatibleVersion = resolvedCaps.minCompatibleVersion,
                compatibilityTag = resolvedCaps.compatibilityTag,
            )
        }

        /**
         * Builds a standard Wi-Fi QR string (`WIFI:T:WPA;S:<escapedSsid>;P:<escapedPass>;;`
         * or `WIFI:T:nopass;S:<escapedSsid>;;` if [passphrase] is null).
         */
        fun buildWifiQrString(ssid: String, passphrase: String? = null): String {
            val escapedSsid = escapeWifiQrValue(ssid)
            return if (passphrase != null) {
                "WIFI:T:WPA;S:$escapedSsid;P:${escapeWifiQrValue(passphrase)};;"
            } else {
                "WIFI:T:nopass;S:$escapedSsid;;"
            }
        }

        /**
         * Escapes `\`, `;`, `,`, `:`, and `"` according to the ZXing Wi-Fi QR specification.
         */
        fun escapeWifiQrValue(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '\\', ';', ',', ':', '"' -> {
                        append('\\')
                        append(ch)
                    }
                    else -> append(ch)
                }
            }
        }

        private fun percentEncode(value: String): String {
            val bytes = value.encodeToByteArray()
            return buildString(bytes.size) {
                for (b in bytes) {
                    val code = b.toInt() and 0xFF
                    if (isUnreserved(code)) {
                        append(code.toChar())
                    } else {
                        append('%')
                        append(HEX_DIGITS[code ushr 4])
                        append(HEX_DIGITS[code and 0x0F])
                    }
                }
            }
        }

        private fun percentDecode(value: String): String {
            val out = ArrayList<Byte>(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                when {
                    ch == '+' -> {
                        out.add(' '.code.toByte())
                        i++
                    }
                    ch == '%' -> {
                        require(i + 2 < value.length) { "Incomplete percent-encoding in URI: $value" }
                        val hi = hexValue(value[i + 1])
                        val lo = hexValue(value[i + 2])
                        require(hi >= 0 && lo >= 0) {
                            "Invalid percent-encoding in URI: ${value.substring(i, i + 3)}"
                        }
                        out.add(((hi shl 4) or lo).toByte())
                        i += 3
                    }
                    ch.code < 0x80 -> {
                        out.add(ch.code.toByte())
                        i++
                    }
                    else -> {
                        for (b in ch.toString().encodeToByteArray()) {
                            out.add(b)
                        }
                        i++
                    }
                }
            }
            return out.toByteArray().decodeToString()
        }

        private fun isUnreserved(code: Int): Boolean =
            code in 'A'.code..'Z'.code ||
                code in 'a'.code..'z'.code ||
                code in '0'.code..'9'.code ||
                code == '-'.code ||
                code == '_'.code ||
                code == '.'.code ||
                code == '~'.code

        private fun hexValue(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'A'..'F' -> ch - 'A' + 10
            in 'a'..'f' -> ch - 'a' + 10
            else -> -1
        }
    }
}
