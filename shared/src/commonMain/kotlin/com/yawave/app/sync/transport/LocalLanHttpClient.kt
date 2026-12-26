package com.yawave.app.sync.transport

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

internal expect fun createLocalLanHttpClient(
    configure: HttpClientConfig<*>.() -> Unit = {},
): HttpClient

internal fun parseIpv4Octets(host: String): IntArray? {
    val trimmed = host.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split('.')
    if (parts.size != 4) return null
    val octets = IntArray(4)
    for (i in 0 until 4) {
        val part = parts[i]
        if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
        val value = part.toIntOrNull() ?: return null
        if (value !in 0..255) return null
        octets[i] = value
    }
    return octets
}

internal fun isPrivateOrLinkLocalIpv4(host: String): Boolean {
    val octets = parseIpv4Octets(host) ?: return false
    val a = octets[0]
    val b = octets[1]
    return a == 10 ||
        (a == 172 && b in 16..31) ||
        (a == 192 && b == 168) ||
        (a == 169 && b == 254)
}

internal fun isLoopbackHost(host: String): Boolean {
    val normalized = host.trim().lowercase()
    if (normalized == "localhost" || normalized == "::1" || normalized == "[::1]") {
        return true
    }
    val octets = parseIpv4Octets(normalized) ?: return false
    return octets[0] == 127
}

internal fun isLocalLanHost(host: String): Boolean {
    val trimmed = host.trim()
    if (trimmed.isEmpty()) return false
    if (isPrivateOrLinkLocalIpv4(trimmed) || isLoopbackHost(trimmed)) return true

    val unbracketed = if (trimmed.startsWith('[') && trimmed.endsWith(']') && trimmed.length > 2) {
        trimmed.substring(1, trimmed.length - 1)
    } else {
        trimmed
    }
    val normalized = unbracketed.substringBefore('%').lowercase()
    if (normalized.isEmpty()) return false

    if (normalized.endsWith(".local") && normalized.length > ".local".length) {
        return true
    }

    if (normalized.contains(':')) {
        val firstHextet = normalized.substringBefore(':')
        val isHexHextet = firstHextet.length == 4 && firstHextet.all { it in '0'..'9' || it in 'a'..'f' }
        if (isHexHextet) {
            val isLinkLocal = firstHextet.startsWith("fe") && firstHextet[2] in charArrayOf('8', '9', 'a', 'b')
            val isUla = firstHextet.startsWith("fc") || firstHextet.startsWith("fd")
            if (isLinkLocal || isUla) return true
        }
    }

    return false
}

internal fun isLocalLanCoverUrl(url: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true)) return false
    val afterScheme = url.substring("http://".length)
    val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let { idx ->
        if (idx < 0) afterScheme.length else idx
    }
    val authority = afterScheme.substring(0, authorityEnd)
    if (authority.isEmpty()) return false

    val hostPort = authority.substringAfterLast('@')
    val host = if (hostPort.startsWith('[')) {
        val closeBracket = hostPort.indexOf(']')
        if (closeBracket <= 1) return false
        hostPort.substring(0, closeBracket + 1)
    } else {
        hostPort.substringBefore(':')
    }
    if (!isLocalLanHost(host)) return false

    val rest = afterScheme.substring(authorityEnd)
    val path = rest.substringBefore('?').substringBefore('#')
    return path.startsWith("/covers/")
}
