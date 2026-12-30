package com.yawave.app.sync.relay

const val DEFAULT_SYNC_RELAY_URL: String = "https://censor.kajitsy.xyz/sync"
const val DEFAULT_SYNC_RELAY_API_KEY: String = "ywk_l0jkbKwvAO70eK9LSYyYz5ZppV8N6IVjXEOXR3MfJF4"

private const val MAX_JOIN_CODE_LENGTH: Int = 8
private val RELAY_WS_PATH_REGEX = Regex("^/v1/rooms/[A-Za-z0-9_-]{1,64}/ws$")

/**
 * Validates and normalizes a sync relay base URL while preserving any path prefix (such as `/sync`).
 *
 * - Blank input returns [DEFAULT_SYNC_RELAY_URL].
 * - Bare `host[:port][/path]` without scheme defaults to `https://`.
 * - Rejects non-http(s) schemes, empty host, whitespace/control characters, query strings, and fragments.
 */
fun normalizeRelayBaseUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return DEFAULT_SYNC_RELAY_URL

    require(trimmed.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
        "URL сервера синхронизации не должен содержать пробелы или управляющие символы"
    }
    require(!trimmed.contains('\\')) {
        "URL сервера синхронизации не должен содержать обратный слэш"
    }
    require(!trimmed.contains('?') && !trimmed.contains('#')) {
        "URL сервера синхронизации не должен содержать query-параметры или фрагмент"
    }

    val withScheme = when {
        trimmed.startsWith("https://", ignoreCase = true) ->
            "https://" + trimmed.substring("https://".length)
        trimmed.startsWith("http://", ignoreCase = true) ->
            "http://" + trimmed.substring("http://".length)
        trimmed.contains("://") ->
            throw IllegalArgumentException("Поддерживаются только схемы http:// и https://")
        else -> "https://$trimmed"
    }

    val schemeEnd = withScheme.indexOf("://")
    val scheme = withScheme.substring(0, schemeEnd)
    val rest = withScheme.substring(schemeEnd + 3)
    val slashIdx = rest.indexOf('/')
    val authority = if (slashIdx >= 0) rest.substring(0, slashIdx) else rest
    val rawPath = if (slashIdx >= 0) rest.substring(slashIdx) else ""

    require(authority.isNotBlank() && !authority.startsWith(':') && !authority.contains('@')) {
        "Некорректный хост в URL сервера синхронизации"
    }

    // Validate host[:port]
    val hostPart = if (authority.startsWith('[')) {
        val closeBracket = authority.indexOf(']')
        require(closeBracket > 1) { "Некорректный IPv6-адрес в URL сервера синхронизации" }
        val afterBracket = authority.substring(closeBracket + 1)
        if (afterBracket.isNotEmpty()) {
            require(afterBracket.startsWith(':')) { "Некорректный порт в URL сервера синхронизации" }
            val port = afterBracket.substring(1).toIntOrNull()
            require(port != null && port in 1..65535) { "Некорректный порт в URL сервера синхронизации" }
        }
        authority.substring(1, closeBracket)
    } else {
        val colonIdx = authority.lastIndexOf(':')
        if (colonIdx >= 0) {
            val port = authority.substring(colonIdx + 1).toIntOrNull()
            require(port != null && port in 1..65535) { "Некорректный порт в URL сервера синхронизации" }
            val host = authority.substring(0, colonIdx)
            require(!host.contains(':')) { "Некорректный хост в URL сервера синхронизации" }
            host
        } else {
            authority
        }
    }
    require(hostPart.isNotBlank()) { "Отсутствует хост в URL сервера синхронизации" }

    val cleanPath = rawPath.trimEnd('/')
    return "$scheme://$authority$cleanPath"
}

/**
 * Resolves the effective relay base URL from an optional DevTools override.
 * Falls back to [DEFAULT_SYNC_RELAY_URL] when blank or invalid.
 */
fun resolveEffectiveRelayBaseUrl(devOverride: String?): String {
    val candidate = devOverride?.trim().orEmpty()
    if (candidate.isEmpty()) return DEFAULT_SYNC_RELAY_URL
    return runCatching { normalizeRelayBaseUrl(candidate) }.getOrDefault(DEFAULT_SYNC_RELAY_URL)
}

/**
 * Resolves the effective relay API key from an optional DevTools override.
 * Uses [DEFAULT_SYNC_RELAY_API_KEY] only when targeting [DEFAULT_SYNC_RELAY_URL] so the
 * built-in key is never sent to a custom third-party relay server unless explicitly configured.
 */
fun resolveEffectiveRelayApiKey(
    devApiKeyOverride: String?,
    devUrlOverride: String? = null,
): String {
    val explicit = devApiKeyOverride?.trim().orEmpty()
    if (explicit.isNotEmpty()) return explicit
    return if (resolveEffectiveRelayBaseUrl(devUrlOverride) == DEFAULT_SYNC_RELAY_URL) {
        DEFAULT_SYNC_RELAY_API_KEY
    } else {
        ""
    }
}

/**
 * Builds an HTTP(S) URL by joining [baseUrl] (preserving any path prefix like `/sync`) and [path].
 */
fun buildRelayHttpUrl(baseUrl: String, path: String): String {
    val normalizedBase = normalizeRelayBaseUrl(baseUrl)
    val cleanPath = "/" + path.trim().trimStart('/')
    return if (cleanPath == "/") normalizedBase else "$normalizedBase$cleanPath"
}

/**
 * Validates that [wsPath] matches the strict relay WebSocket path format `/v1/rooms/<id>/ws`.
 * Returns the trimmed valid path or `null` if invalid.
 */
fun validateRelayWsPath(wsPath: String): String? {
    val trimmed = wsPath.trim()
    return if (RELAY_WS_PATH_REGEX.matches(trimmed)) trimmed else null
}

/**
 * Builds a WebSocket (`ws://` or `wss://`) URL from [baseUrl] and [wsPath], preserving any base path prefix.
 */
fun buildRelayWsUrl(baseUrl: String, wsPath: String): String {
    val validWsPath = validateRelayWsPath(wsPath)
        ?: throw IllegalArgumentException("Некорректный путь WebSocket сервера синхронизации: $wsPath")
    val httpUrl = buildRelayHttpUrl(baseUrl, validWsPath)
    return when {
        httpUrl.startsWith("https://", ignoreCase = true) ->
            "wss://" + httpUrl.substring("https://".length)
        httpUrl.startsWith("http://", ignoreCase = true) ->
            "ws://" + httpUrl.substring("http://".length)
        else -> httpUrl
    }
}

/**
 * Extracts a compact display label (host or host:port) from a relay base URL.
 */
fun extractRelayHostLabel(baseUrl: String): String {
    val normalized = runCatching { normalizeRelayBaseUrl(baseUrl) }.getOrDefault(baseUrl.trim())
    val afterScheme = normalized.substringAfter("://", normalized)
    return afterScheme.substringBefore('/').ifBlank { "censor.kajitsy.xyz" }
}

/**
 * Normalizes a remote room join code: strips non-alphanumeric chars, uppercases, caps at 8 chars.
 */
fun normalizeJoinCode(raw: String): String = buildString(MAX_JOIN_CODE_LENGTH) {
    for (ch in raw) {
        if (length >= MAX_JOIN_CODE_LENGTH) break
        if (ch in '0'..'9' || ch in 'A'..'Z' || ch in 'a'..'z') {
            append(ch.uppercaseChar())
        }
    }
}

/**
 * Formats a join code for display / input as `XXXX-XXXX`.
 */
fun formatJoinCode(raw: String): String {
    val normalized = normalizeJoinCode(raw)
    return if (normalized.length > 4) {
        "${normalized.substring(0, 4)}-${normalized.substring(4)}"
    } else {
        normalized
    }
}
