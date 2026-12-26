package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Cryptography and request signing helpers for the Yandex Music API.
 * Pure Kotlin implementation shared across all KMP targets.
 */
object ApiCrypto {
    /** Salt used for signing MP3 download-info URLs. */
    const val MP3_SALT = "XGRlBW9FXlekgbPrRHuSiA"

    /** Android signing key for get-file-info and lyrics requests. */
    const val SIGN_KEY = "p93jhgh689SBReK6ghtw62"

    /** Desktop signing keys paired with `X-Yandex-Music-Client` headers. */
    const val DESKTOP_WINDOWS_SIGN_KEY = "kzqU4XhfCaY6B6JTHODeq5"
    const val DESKTOP_LINUX_SIGN_KEY = "uVNvVMAvdrvjtwN0VlhEt2"
    const val DESKTOP_DARWIN_SIGN_KEY = "uz0zSpaYCLmgk6C7YLdo5F"

    /** Resolve the HMAC signing key matching the outgoing `X-Yandex-Music-Client` header. */
    fun signKeyForClient(clientHeader: String): String = when {
        clientHeader.startsWith("YandexMusicDesktopAppWindows/", ignoreCase = true) -> DESKTOP_WINDOWS_SIGN_KEY
        clientHeader.startsWith("YandexMusicDesktopAppLinux/", ignoreCase = true) -> DESKTOP_LINUX_SIGN_KEY
        clientHeader.startsWith("YandexMusicDesktopAppDarwin/", ignoreCase = true) -> DESKTOP_DARWIN_SIGN_KEY
        else -> SIGN_KEY
    }

    /** Standard Base64-encoded HMAC-SHA256 signature. */
    @OptIn(ExperimentalEncodingApi::class)
    fun sign(message: String, key: String = SIGN_KEY): String {
        val mac = hmacSha256(key.encodeToByteArray(), message.encodeToByteArray())
        return Base64.encode(mac)
    }

    /** Sign a request payload with the HMAC key matching `clientHeader`. */
    fun signForClient(message: String, clientHeader: String): String =
        sign(message, signKeyForClient(clientHeader))

    /** Build a direct `get-mp3` URL from download-info XML. */
    fun directMp3(xml: String): String {
        val host = xmlTag(xml, "host")
        val path = xmlTag(xml, "path")
        val ts = xmlTag(xml, "ts")
        val s = xmlTag(xml, "s")
        val trimmedPath = if (path.length > 1) path.substring(1) else ""
        val hash = md5Hex("$MP3_SALT$trimmedPath$s")
        return "https://$host/get-mp3/$hash/$ts$path"
    }

    private fun xmlTag(xml: String, name: String): String {
        val open = "<$name>"
        val close = "</$name>"
        val startIdx = xml.indexOf(open)
        if (startIdx < 0) error("нет <$name> в download-info")
        val contentStart = startIdx + open.length
        val endIdx = xml.indexOf(close, contentStart)
        if (endIdx < 0) error("нет </$name>")
        return xml.substring(contentStart, endIdx)
    }

    /** Current UTC timestamp formatted as ISO 8601 for session feedback. */
    fun isoNow(epochMillis: Long = currentEpochMillis()): String {
        val secs = epochMillis.floorDiv(1_000L)
        val millis = epochMillis.mod(1_000L).toInt()
        val days = secs.floorDiv(86_400L)
        val rem = secs.mod(86_400L).toInt()

        // Civil date from Unix epoch days.
        val z = days + 719_468L
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val day = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val month = (if (mp < 10L) mp + 3L else mp - 9L).toInt()
        val year = (yoe + era * 400L + if (month <= 2) 1L else 0L).toInt()

        val hour = rem / 3600
        val minute = (rem % 3600) / 60
        val second = rem % 60
        return "${pad(year, 4)}-${pad(month, 2)}-${pad(day, 2)}T${pad(hour, 2)}:${pad(minute, 2)}:${pad(second, 2)}.${pad(millis, 3)}Z"
    }

    /** Validate that a URL is safe to open in the system browser. */
    fun browserUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val u = runCatching { Url(trimmed) }.getOrNull() ?: return null
        val ok = u.protocol == URLProtocol.HTTPS &&
            u.host.isNotEmpty() &&
            u.user == null &&
            u.password == null
        return if (ok) u.toString() else null
    }

    fun md5Hex(input: String): String = md5(input.encodeToByteArray()).toHexLower()

    fun sha256Hex(input: String): String = sha256(input.encodeToByteArray()).toHexLower()

    fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val blockSize = 64
        val k = if (key.size > blockSize) sha256(key) else key
        val oKeyPad = ByteArray(blockSize) { i -> ((if (i < k.size) k[i].toInt() else 0) xor 0x5c).toByte() }
        val iKeyPad = ByteArray(blockSize) { i -> ((if (i < k.size) k[i].toInt() else 0) xor 0x36).toByte() }
        val inner = sha256(iKeyPad + message)
        return sha256(oKeyPad + inner)
    }

    // ---------- RFC 1321 MD5 ----------

    private val md5Shift = intArrayOf(
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    )

    private val md5K = intArrayOf(
        0xd76aa478.toInt(), 0xe8c7b756.toInt(), 0x242070db, 0xc1bdceee.toInt(),
        0xf57c0faf.toInt(), 0x4787c62a, 0xa8304613.toInt(), 0xfd469501.toInt(),
        0x698098d8, 0x8b44f7af.toInt(), 0xffff5bb1.toInt(), 0x895cd7be.toInt(),
        0x6b901122, 0xfd987193.toInt(), 0xa679438e.toInt(), 0x49b40821,
        0xf61e2562.toInt(), 0xc040b340.toInt(), 0x265e5a51, 0xe9b6c7aa.toInt(),
        0xd62f105d.toInt(), 0x02441453, 0xd8a1e681.toInt(), 0xe7d3fbc8.toInt(),
        0x21e1cde6, 0xc33707d6.toInt(), 0xf4d50d87.toInt(), 0x455a14ed,
        0xa9e3e905.toInt(), 0xfcefa3f8.toInt(), 0x676f02d9, 0x8d2a4c8a.toInt(),
        0xfffa3942.toInt(), 0x8771f681.toInt(), 0x6d9d6122, 0xfde5380c.toInt(),
        0xa4beea44.toInt(), 0x4bdecfa9, 0xf6bb4b60.toInt(), 0xbebfbc70.toInt(),
        0x289b7ec6, 0xeaa127fa.toInt(), 0xd4ef3085.toInt(), 0x04881d05,
        0xd9d4d039.toInt(), 0xe6db99e5.toInt(), 0x1fa27cf8, 0xc4ac5665.toInt(),
        0xf4292244.toInt(), 0x432aff97, 0xab9423a7.toInt(), 0xfc93a039.toInt(),
        0x655b59c3, 0x8f0ccc92.toInt(), 0xffeff47d.toInt(), 0x85845dd1.toInt(),
        0x6fa87e4f, 0xfe2ce6e0.toInt(), 0xa3014314.toInt(), 0x4e0811a1,
        0xf7537e82.toInt(), 0xbd3af235.toInt(), 0x2ad7d2bb, 0xeb86d391.toInt(),
    )

    fun md5(input: ByteArray): ByteArray {
        val msgLen = input.size
        val numBlocks = ((msgLen + 8) ushr 6) + 1
        val totalLen = numBlocks shl 6
        val padded = ByteArray(totalLen)
        input.copyInto(padded)
        padded[msgLen] = 0x80.toByte()
        val bitLen = msgLen.toLong() * 8L
        for (i in 0 until 8) {
            padded[totalLen - 8 + i] = ((bitLen ushr (i * 8)) and 0xffL).toByte()
        }

        var a0 = 0x67452301
        var b0 = 0xefcdab89.toInt()
        var c0 = 0x98badcfe.toInt()
        var d0 = 0x10325476
        val m = IntArray(16)

        for (block in 0 until numBlocks) {
            val base = block shl 6
            for (j in 0 until 16) {
                val idx = base + (j shl 2)
                m[j] = (padded[idx].toInt() and 0xff) or
                    ((padded[idx + 1].toInt() and 0xff) shl 8) or
                    ((padded[idx + 2].toInt() and 0xff) shl 16) or
                    ((padded[idx + 3].toInt() and 0xff) shl 24)
            }
            var a = a0
            var b = b0
            var c = c0
            var d = d0
            for (i in 0 until 64) {
                val f: Int
                val g: Int
                when {
                    i < 16 -> {
                        f = (b and c) or (b.inv() and d)
                        g = i
                    }
                    i < 32 -> {
                        f = (d and b) or (d.inv() and c)
                        g = (5 * i + 1) and 15
                    }
                    i < 48 -> {
                        f = b xor c xor d
                        g = (3 * i + 5) and 15
                    }
                    else -> {
                        f = c xor (b or d.inv())
                        g = (7 * i) and 15
                    }
                }
                val temp = d
                d = c
                c = b
                b += (a + f + md5K[i] + m[g]).rotateLeft(md5Shift[i])
                a = temp
            }
            a0 += a
            b0 += b
            c0 += c
            d0 += d
        }

        val out = ByteArray(16)
        val state = intArrayOf(a0, b0, c0, d0)
        for (i in 0 until 4) {
            val v = state[i]
            out[i * 4] = (v and 0xff).toByte()
            out[i * 4 + 1] = ((v ushr 8) and 0xff).toByte()
            out[i * 4 + 2] = ((v ushr 16) and 0xff).toByte()
            out[i * 4 + 3] = ((v ushr 24) and 0xff).toByte()
        }
        return out
    }

    // ---------- FIPS 180-4 SHA-256 ----------

    private val sha256K = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    fun sha256(input: ByteArray): ByteArray {
        val msgLen = input.size
        val numBlocks = ((msgLen + 8) ushr 6) + 1
        val totalLen = numBlocks shl 6
        val padded = ByteArray(totalLen)
        input.copyInto(padded)
        padded[msgLen] = 0x80.toByte()
        val bitLen = msgLen.toLong() * 8L
        for (i in 0 until 8) {
            padded[totalLen - 1 - i] = ((bitLen ushr (i * 8)) and 0xffL).toByte()
        }

        var h0 = 0x6a09e667
        var h1 = 0xbb67ae85.toInt()
        var h2 = 0x3c6ef372
        var h3 = 0xa54ff53a.toInt()
        var h4 = 0x510e527f
        var h5 = 0x9b05688c.toInt()
        var h6 = 0x1f83d9ab
        var h7 = 0x5be0cd19
        val w = IntArray(64)

        for (block in 0 until numBlocks) {
            val base = block shl 6
            for (i in 0 until 16) {
                val idx = base + (i shl 2)
                w[i] = ((padded[idx].toInt() and 0xff) shl 24) or
                    ((padded[idx + 1].toInt() and 0xff) shl 16) or
                    ((padded[idx + 2].toInt() and 0xff) shl 8) or
                    (padded[idx + 3].toInt() and 0xff)
            }
            for (i in 16 until 64) {
                val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }

            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            var f = h5
            var g = h6
            var h = h7

            for (i in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + s1 + ch + sha256K[i] + w[i]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }

            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            h5 += f
            h6 += g
            h7 += h
        }

        val out = ByteArray(32)
        val state = intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7)
        for (i in 0 until 8) {
            val v = state[i]
            out[i * 4] = ((v ushr 24) and 0xff).toByte()
            out[i * 4 + 1] = ((v ushr 16) and 0xff).toByte()
            out[i * 4 + 2] = ((v ushr 8) and 0xff).toByte()
            out[i * 4 + 3] = (v and 0xff).toByte()
        }
        return out
    }

    private fun ByteArray.toHexLower(): String {
        val hex = "0123456789abcdef"
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xff
            sb.append(hex[v ushr 4])
            sb.append(hex[v and 0x0f])
        }
        return sb.toString()
    }

    private fun pad(value: Int, width: Int): String = value.toString().padStart(width, '0')
}
