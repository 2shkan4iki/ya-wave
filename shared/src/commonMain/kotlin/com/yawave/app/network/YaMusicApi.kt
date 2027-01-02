package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.getPlatform
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.s
import com.yawave.app.network.JsonParsers.strOf
import com.yawave.app.network.model.Account
import com.yawave.app.network.model.AccountStatusResponse
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.network.model.OAuthTokenResponse
import com.yawave.app.network.model.StreamAgain
import com.yawave.app.network.model.StreamUrl
import com.yawave.app.sync.host.SessionTokenValidator
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.coroutines.ContinuationInterceptor
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

internal suspend inline fun <T> onParseDispatcher(crossinline block: suspend () -> T): T {
    val interceptor = currentCoroutineContext()[ContinuationInterceptor]
    val desc = interceptor?.toString().orEmpty()
    val clsName = interceptor?.let { it::class.simpleName }.orEmpty()
    val isMainDispatcher = interceptor != null &&
        (clsName.contains("Main", ignoreCase = true) ||
            clsName.contains("Handler", ignoreCase = true) ||
            clsName.contains("Swing", ignoreCase = true) ||
            clsName.contains("Awt", ignoreCase = true) ||
            clsName.contains("Darwin", ignoreCase = true) ||
            desc.contains("Dispatchers.Main", ignoreCase = true))
    return if (isMainDispatcher) withContext(Dispatchers.Default) { block() } else block()
}

data class OAuthConfig(
    val clientId: String = DEFAULT_CLIENT_ID,
    val clientSecret: String = DEFAULT_CLIENT_SECRET,
    val scope: String = DEFAULT_SCOPE,
) {
    companion object {
        const val DEFAULT_CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
        const val DEFAULT_CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300"
        const val DEFAULT_SCOPE = "music:content music:read music:write"
    }
}

data class TokenPair(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long?,
)

sealed interface DevicePollResult {
    data class Authorized(val tokens: TokenPair) : DevicePollResult
    data object Pending : DevicePollResult
    data object SlowDown : DevicePollResult
    data class Failed(val message: String) : DevicePollResult
}

/**
 * HTTP client for the Yandex Music API.
 * Catalog, collection, wave, landing, and history methods are implemented as extensions on `YaMusicApi`.
 */
class YaMusicApi(
    internal val client: HttpClient = HttpClientFactory.create(),
    val oauthConfig: OAuthConfig = OAuthConfig(),
    apiProxyUrl: String? = null,
    initialToken: String = "",
    private val deviceIdProvider: () -> String = randomDeviceIdProvider(),
    private val isAndroid: Boolean = runCatching { getPlatform().isAndroid }.getOrDefault(false),
    val lrclib: LrclibApi = LrclibApi(client),
    val protectionGuard: ApiProtectionGuard = ApiProtectionGuard(),
) {
    companion object {
        const val API_BASE = "https://api.music.yandex.net"
        const val BYPASS_451_PROXY_URL = "https://censor.kajitsy.xyz/ym-api"
        const val OAUTH_BASE = "https://oauth.yandex.ru"
        const val DESKTOP_VERSION = "5.128.0"
        val CLIENTS: List<String> = listOf(
            "YandexMusicDesktopAppWindows/$DESKTOP_VERSION",
            "YandexMusicAndroid/24026572",
            "YandexMusicAndroid/24026631",
        )
        const val CLIENT = "YandexMusicDesktopAppWindows/$DESKTOP_VERSION"

        fun pickRandomClient(random: Random = Random.Default): String =
            CLIENTS[random.nextInt(CLIENTS.size)]
        const val UPLOAD_LIMIT: Long = 400L shl 20
        const val STREAM_TIMEOUT_MS: Long = 30_000L
        internal const val DOWNLOAD_CONNECT_TIMEOUT_MS: Long = 10_000L
        internal const val DOWNLOAD_SOCKET_TIMEOUT_MS: Long = 20_000L
        internal const val DOWNLOAD_MAX_RETRIES_PER_URL: Int = 3
        private const val DOWNLOAD_READ_CHUNK_SIZE: Int = 32 * 1024
        private const val MAX_PREALLOCATED_DOWNLOAD_BYTES: Long = 64L * 1024L * 1024L
        private const val MAX_INLINE_503_RETRY_AFTER_MS: Long = 10_000L
        private val PROTECTION_HTTP_STATUSES = setOf(401, 403, 429, 451)
        private val DOWNLOAD_INFO_TRACK_ID_REGEX = Regex("""/download-info/(\d+)(?::\d+)?(?:/|\?|$)""")

        internal fun generateDeviceId(): String = SessionTokenValidator.generateToken(16)

        private fun randomDeviceIdProvider(): () -> String {
            val id = lazy { generateDeviceId() }
            return { id.value }
        }

        internal data class ExecuteTextResult(
            val status: HttpStatusCode,
            val text: String,
            val headers: Headers,
            val contentType: String?,
        )

        internal data class ContentRange(
            val start: Long,
            val end: Long,
            val total: Long,
        )

        internal fun parseContentRange(header: String?): ContentRange? {
            val trimmed = header?.trim() ?: return null
            if (!trimmed.startsWith("bytes ", ignoreCase = true)) return null
            val spec = trimmed.substring(6).trim()
            val slashIdx = spec.indexOf('/')
            if (slashIdx <= 0) return null
            val rangePart = spec.substring(0, slashIdx).trim()
            val totalPart = spec.substring(slashIdx + 1).trim()
            val dashIdx = rangePart.indexOf('-')
            if (dashIdx <= 0) return null
            val start = rangePart.substring(0, dashIdx).trim().toLongOrNull() ?: return null
            val end = rangePart.substring(dashIdx + 1).trim().toLongOrNull() ?: return null
            val total = if (totalPart == "*") -1L else totalPart.toLongOrNull() ?: return null
            if (start < 0L || end < start || (total != -1L && total <= end)) return null
            return ContentRange(start = start, end = end, total = total)
        }

        internal fun isLoopbackHost(host: String): Boolean {
            val h = host.lowercase()
            return h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "[::1]"
        }

        /** Normalize a REST API proxy URL. */
        fun normalizeApiProxy(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val parsed = runCatching { Url(trimmed) }.getOrNull() ?: return null
            if (parsed.host.isEmpty() || parsed.user != null || parsed.password != null) return null
            val protocolAllowed = parsed.protocol == URLProtocol.HTTPS ||
                (parsed.protocol == URLProtocol.HTTP && isLoopbackHost(parsed.host))
            if (!protocolAllowed) return null
            return trimmed
        }

        internal fun isTransientGatewayStatus(code: Int): Boolean =
            code == 502 || code == 503 || code == 504 || code in 520..524

        private val HTML_COMMENT_REGEX = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val WHITESPACE_REGEX = Regex("\\s+")

        internal fun shortText(s: String): String {
            val trimmed = s.trim()
            if (trimmed.startsWith("<", ignoreCase = true) &&
                (trimmed.contains("<html", ignoreCase = true) || trimmed.contains("<!doctype", ignoreCase = true))
            ) {
                val titleStart = trimmed.indexOf("<title>", ignoreCase = true)
                val titleEnd = if (titleStart >= 0) trimmed.indexOf("</title>", startIndex = titleStart + 7, ignoreCase = true) else -1
                if (titleStart >= 0 && titleEnd > titleStart + 7) {
                    val title = trimmed.substring(titleStart + 7, titleEnd).trim()
                    if (title.isNotEmpty()) return title.take(200)
                }
                val plain = trimmed
                    .replace(HTML_COMMENT_REGEX, " ")
                    .replace(HTML_TAG_REGEX, " ")
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
                if (plain.isNotEmpty()) return plain.take(200)
            }
            return trimmed.take(200)
        }
    }

    @Volatile
    private var _token: String = initialToken.trim().removePrefix("OAuth ").trim()

    @Volatile
    private var _apiProxy: String? = apiProxyUrl?.let(::normalizeApiProxy)

    @Volatile
    private var _lang: String = "ru"

    @Volatile
    private var _clientHeader: String = CLIENT

    var offlineMode: Boolean
        get() = HttpClientFactory.offlineMode
        set(value) {
            HttpClientFactory.offlineMode = value
            lrclib.enabled = !value
        }

    private fun ensureNetworkAllowed() {
        check(!offlineMode) { "Офлайн режим" }
    }

    /** Audio quality: 0 = superb, 1 = optimal, 2 = data saver. */
    @Volatile
    var quality: Int = 1

    /** Append newly added tracks to the end of playlists. */
    @Volatile
    var addToEnd: Boolean = false

    /** Send `X-Yandex-Music-AI-Content-Rate: reduced` on rotor requests. */
    @Volatile
    var lessAi: Boolean = false

    /** Allow explicit tracks in new wave sessions. */
    @Volatile
    var allowExplicit: Boolean = true

    /** Callback invoked when HTTP 451 bypass is enabled automatically. */
    @Volatile
    var onAutoBypass451: (() -> Unit)? = null

    /** Callback invoked when HTTP 451 is detected and UI handling is attached. */
    @Volatile
    var onError451Detected: (() -> Unit)? = null

    /** Cached genre titles keyed by genre ID. */
    @Volatile
    internal var genresMap: Map<String, String> = emptyMap()

    val token: String get() = _token

    fun setToken(newToken: String) {
        _token = newToken.trim().removePrefix("OAuth ").trim()
    }

    fun clearToken() {
        _token = ""
        _clientHeader = CLIENT
        protectionGuard.resetForAccountChange()
    }

    val clientHeader: String get() = _clientHeader

    fun setClientHeader(value: String?) {
        _clientHeader = value?.trim()?.takeIf { it.isNotEmpty() } ?: CLIENT
    }

    fun setApiProxy(raw: String?) {
        _apiProxy = raw?.let(::normalizeApiProxy)
    }

    fun setBypass451(on: Boolean) {
        _apiProxy = if (on) BYPASS_451_PROXY_URL else null
    }

    val bypass451: Boolean get() = _apiProxy != null

    val effectiveApiBase: String get() = _apiProxy ?: API_BASE

    fun setLang(l: String) {
        _lang = l.trim().ifEmpty { "ru" }
    }

    val lang: String get() = _lang.ifEmpty { "ru" }

    val subscriptionTier: SubscriptionTier get() = protectionGuard.state.value.tier

    val isConfirmedPlus: Boolean get() = subscriptionTier == SubscriptionTier.Plus

    val hasPlusKnownFalse: Boolean get() = subscriptionTier == SubscriptionTier.Free

    fun setSubscriptionTier(tier: SubscriptionTier) {
        protectionGuard.setSubscriptionTier(tier)
    }

    fun setHasPlus(hasPlus: Boolean) {
        setSubscriptionTier(if (hasPlus) SubscriptionTier.Plus else SubscriptionTier.Free)
    }

    fun requestConcurrencyLimit(): Int = protectionGuard.maxConcurrentRequests()

    fun userAgent(): String =
        if (isAndroid) {
            "okhttp/4.12.0"
        } else {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) YandexMusic/$DESKTOP_VERSION Chrome/130.0.0.0 Electron/33.2.0 Safari/537.36"
        }

    internal fun deviceId(): String = deviceIdProvider()

    fun deviceHeader(): String {
        val raw = deviceIdProvider().filter { it.isLetterOrDigit() }.padEnd(32, '0').take(32)
        val uuid = "${raw.substring(0, 8)}-${raw.substring(8, 12)}-${raw.substring(12, 16)}-${raw.substring(16, 20)}-${raw.substring(20, 32)}"
        val deviceHash = ApiCrypto.sha256Hex(raw)
        return "manufacturer=; model=; uuid=$uuid; os=win32; os_version=10.0.19045; device_id=$deviceHash; clid=0"
    }

    fun mobileDeviceHeader(): String =
        deviceHeader().replace("os=win32; os_version=10.0.19045", "os=Android; os_version=15")

    /**
     * Sends the auth token only over HTTPS to Yandex hosts or an explicit REST API proxy.
     */
    fun tokenAllowed(rawUrl: String): Boolean {
        val url = runCatching { Url(rawUrl) }.getOrNull() ?: return false
        val proxyRaw = _apiProxy
        if (proxyRaw != null) {
            val p = runCatching { Url(proxyRaw) }.getOrNull()
            if (p != null &&
                url.protocol == p.protocol &&
                (url.protocol == URLProtocol.HTTPS || isLoopbackHost(url.host)) &&
                url.host.equals(p.host, ignoreCase = true) &&
                url.port == p.port
            ) {
                val prefix = p.encodedPath.trimEnd('/')
                val urlPath = url.encodedPath
                if (prefix.isEmpty() || urlPath == prefix || urlPath.startsWith("$prefix/")) {
                    return true
                }
            }
        }
        if (url.protocol != URLProtocol.HTTPS) return false
        val host = url.host.lowercase()
        return host == "yandex.net" || host.endsWith(".yandex.net") ||
            host == "yandex.ru" || host.endsWith(".yandex.ru")
    }

    internal fun resolveUrl(pathOrUrl: String): String {
        val base = effectiveApiBase
        return if (pathOrUrl.startsWith("https://") || pathOrUrl.startsWith("http://")) {
            val rest = when {
                pathOrUrl.startsWith("https://api.music.yandex.net") -> pathOrUrl.removePrefix("https://api.music.yandex.net")
                pathOrUrl.startsWith("https://api.music.yandex.ru") -> pathOrUrl.removePrefix("https://api.music.yandex.ru")
                else -> null
            }
            if (rest != null && base != API_BASE) "$base$rest" else pathOrUrl
        } else {
            "$base$pathOrUrl"
        }
    }

    private fun triggerAutoBypass451(): Boolean {
        if (bypass451) return false
        setBypass451(true)
        onAutoBypass451?.invoke()
        return true
    }

    private fun isBuiltInProxyUrl(rawUrl: String): Boolean {
        val url = runCatching { Url(rawUrl) }.getOrNull() ?: return false
        val p = runCatching { Url(BYPASS_451_PROXY_URL) }.getOrNull() ?: return false
        if (url.protocol != URLProtocol.HTTPS ||
            !url.host.equals(p.host, ignoreCase = true) ||
            url.port != p.port
        ) {
            return false
        }
        val prefix = p.encodedPath.trimEnd('/')
        val urlPath = url.encodedPath
        return prefix.isEmpty() || urlPath == prefix || urlPath.startsWith("$prefix/")
    }

    private fun HttpRequestBuilder.applyBaseHeaders(
        targetUrl: String,
        clientHeader: String,
        tokenOverride: String? = null,
        allowBuiltInProxyToken: Boolean = false,
    ) {
        header(HttpHeaders.UserAgent, userAgent())
        header("X-Yandex-Music-Client", clientHeader)
        header(HttpHeaders.AcceptLanguage, lang)
        val effectiveToken = (tokenOverride ?: _token).trim().removePrefix("OAuth ").trim()
        val allowed = tokenAllowed(targetUrl) || (allowBuiltInProxyToken && isBuiltInProxyUrl(targetUrl))
        if (effectiveToken.isNotEmpty() && allowed) {
            header(HttpHeaders.Authorization, "OAuth $effectiveToken")
        }
    }

    internal fun HttpRequestBuilder.applyDesktopHeaders(
        targetUrl: String,
        tokenOverride: String? = null,
        allowBuiltInProxyToken: Boolean = false,
    ) {
        applyBaseHeaders(targetUrl, _clientHeader, tokenOverride, allowBuiltInProxyToken)
        header("X-Yandex-Music-Without-Invocation-Info", "1")
        header("X-Yandex-Music-Device", deviceHeader())
    }

    /**
     * Execute a request and return full response metadata with explicit HTTP 451 proxy fallback.
     */
    internal suspend fun executeResponse(
        httpMethod: HttpMethod,
        pathOrUrl: String,
        clientHeader: String = _clientHeader,
        desktop: Boolean = false,
        androidRaw: Boolean = false,
        tokenOverride: String? = null,
        requestClass: RequestClass = RequestClass.Catalog,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): ExecuteTextResult {
        suspend fun sendOnce(url: String, allowBuiltInProxyToken: Boolean = false): ExecuteTextResult {
            ensureNetworkAllowed()
            val resp = client.request(url) {
                method = httpMethod
                when {
                    desktop -> applyDesktopHeaders(url, tokenOverride, allowBuiltInProxyToken)
                    androidRaw -> {
                        applyBaseHeaders(url, _clientHeader, tokenOverride, allowBuiltInProxyToken)
                        header("X-Yandex-Music-Device", mobileDeviceHeader())
                    }
                    else -> applyBaseHeaders(url, clientHeader, tokenOverride, allowBuiltInProxyToken)
                }
                configure()
            }
            val body = onParseDispatcher { resp.bodyAsText() }
            return ExecuteTextResult(
                status = resp.status,
                text = body,
                headers = resp.headers,
                contentType = resp.contentType()?.toString(),
            )
        }

        val targetUrl = resolveUrl(pathOrUrl)
        val parsed = runCatching { Url(targetUrl) }.getOrNull()
        val host = parsed?.host?.lowercase() ?: ""
        val isYandexApi = host == "api.music.yandex.net" || host == "api.music.yandex.ru"
        val activeProxy = _apiProxy
        val isProxiedRequest = activeProxy != null && targetUrl.startsWith(activeProxy)
        val proxiedRest: String? = if (isProxiedRequest) {
            targetUrl.removePrefix(activeProxy).takeIf { it.startsWith("/") }
        } else {
            null
        }
        val shouldGuard = isYandexApi || isProxiedRequest
        if (shouldGuard) {
            protectionGuard.acquire(requestClass)
        }

        fun yandexApiRest(url: String): String? = when {
            url.startsWith("https://api.music.yandex.net") -> url.removePrefix("https://api.music.yandex.net")
            url.startsWith("https://api.music.yandex.ru") -> url.removePrefix("https://api.music.yandex.ru")
            else -> null
        }

        fun transientRetryDelayMs(res: ExecuteTextResult, defaultDelayMs: Long): Long? {
            if (res.status.value == 503) {
                val retryAfterMs = protectionGuard.parseRetryAfterMs(res.headers["Retry-After"], currentEpochMillis())
                if (retryAfterMs != null) {
                    return if (retryAfterMs <= MAX_INLINE_503_RETRY_AFTER_MS) retryAfterMs else null
                }
            }
            return defaultDelayMs
        }

        suspend fun sendWithRetry(
            url: String,
            allowRetry: Boolean,
            allowBuiltInProxyToken: Boolean = false,
        ): ExecuteTextResult {
            val retryDelaysMs = if (allowRetry && httpMethod == HttpMethod.Get) {
                if (isConfirmedPlus) longArrayOf(250L, 600L) else longArrayOf(250L)
            } else {
                longArrayOf()
            }
            var lastError: Throwable? = null
            var lastResponse: ExecuteTextResult? = null
            for (attempt in 0..retryDelaysMs.size) {
                try {
                    val res = sendOnce(url, allowBuiltInProxyToken = allowBuiltInProxyToken)
                    if (protectionGuard.isCaptchaResponse(res.status.value, res.headers, res.text, res.contentType)) {
                        throw protectionGuard.classifyAndRecordHttpFailure(
                            res.status.value,
                            res.headers,
                            res.text,
                            res.contentType,
                        )
                    }
                    lastResponse = res
                    if (res.status.value in PROTECTION_HTTP_STATUSES) {
                        return res
                    }
                    if (!isTransientGatewayStatus(res.status.value) ||
                        httpMethod != HttpMethod.Get ||
                        attempt == retryDelaysMs.size
                    ) {
                        return res
                    }
                    val waitMs = transientRetryDelayMs(res, retryDelaysMs[attempt]) ?: return res
                    delay(waitMs)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is ApiProtectionException) throw err
                    lastError = err
                    val canRetryException = allowRetry && httpMethod == HttpMethod.Get && attempt < retryDelaysMs.size
                    if (!canRetryException) throw err
                    delay(retryDelaysMs[attempt])
                }
            }
            if (lastResponse != null) return lastResponse
            throw lastError ?: error("Request failed")
        }

        val res = try {
            sendWithRetry(targetUrl, allowRetry = httpMethod == HttpMethod.Get)
        } catch (err: Throwable) {
            if (err is CancellationException || err is ApiProtectionException) throw err
            // If an active proxy failed with a network error, try a direct fallback once
            if (proxiedRest != null) {
                val direct = runSuspendCatching { sendOnce("$API_BASE$proxiedRest") }.getOrElse { dErr ->
                    if (dErr is CancellationException || dErr is ApiProtectionException) throw dErr
                    null
                }
                if (direct != null) {
                    if (protectionGuard.isCaptchaResponse(direct.status.value, direct.headers, direct.text, direct.contentType)) {
                        throw protectionGuard.classifyAndRecordHttpFailure(
                            direct.status.value,
                            direct.headers,
                            direct.text,
                            direct.contentType,
                        )
                    }
                    if (direct.status.isSuccess() || direct.status.value in PROTECTION_HTTP_STATUSES) {
                        if (direct.status.isSuccess() && shouldGuard) protectionGuard.recordSuccess()
                        return direct
                    }
                }
            }
            throw err
        }

        // If proxy still returned a transient gateway status after retries, try direct Yandex API once
        if (isTransientGatewayStatus(res.status.value) && proxiedRest != null) {
            val direct = runSuspendCatching { sendOnce("$API_BASE$proxiedRest") }.getOrElse { dErr ->
                if (dErr is CancellationException || dErr is ApiProtectionException) throw dErr
                null
            }
            if (direct != null) {
                if (protectionGuard.isCaptchaResponse(direct.status.value, direct.headers, direct.text, direct.contentType)) {
                    throw protectionGuard.classifyAndRecordHttpFailure(
                        direct.status.value,
                        direct.headers,
                        direct.text,
                        direct.contentType,
                    )
                }
                if (direct.status.isSuccess() || direct.status.value in PROTECTION_HTTP_STATUSES) {
                    if (direct.status.isSuccess() && shouldGuard) protectionGuard.recordSuccess()
                    return direct
                }
            }
        }

        if (res.status.value == 451 && isYandexApi) {
            val error451Handler = onError451Detected
            if (error451Handler != null) {
                if (!bypass451) {
                    error451Handler.invoke()
                }
                return res
            }
            triggerAutoBypass451()

            val rest = yandexApiRest(targetUrl)
            if (rest != null) {
                val proxiedRes = sendWithRetry("$BYPASS_451_PROXY_URL$rest", allowRetry = true, allowBuiltInProxyToken = true)
                if (proxiedRes.status.isSuccess() && shouldGuard) {
                    protectionGuard.recordSuccess()
                }
                return proxiedRes
            }
        }

        if (res.status.isSuccess() && shouldGuard) {
            protectionGuard.recordSuccess()
        }
        return res
    }

    /**
     * Execute a request and return `(status, text)` with explicit HTTP 451 proxy fallback.
     */
    internal suspend fun executeText(
        httpMethod: HttpMethod,
        pathOrUrl: String,
        clientHeader: String = _clientHeader,
        desktop: Boolean = false,
        androidRaw: Boolean = false,
        tokenOverride: String? = null,
        requestClass: RequestClass = RequestClass.Catalog,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): Pair<HttpStatusCode, String> {
        val res = executeResponse(
            httpMethod = httpMethod,
            pathOrUrl = pathOrUrl,
            clientHeader = clientHeader,
            desktop = desktop,
            androidRaw = androidRaw,
            tokenOverride = tokenOverride,
            requestClass = requestClass,
            configure = configure,
        )
        if (!res.status.isSuccess() && res.status.value in PROTECTION_HTTP_STATUSES) {
            throw protectionGuard.classifyAndRecordHttpFailure(
                res.status.value,
                res.headers,
                res.text,
                res.contentType,
            )
        }
        return res.status to res.text
    }

    /** Execute an API request and return the `result` JSON field. */
    internal suspend fun send(
        method: HttpMethod,
        pathOrUrl: String,
        query: List<Pair<String, String>> = emptyList(),
        form: List<Pair<String, String>>? = null,
        jsonBody: JsonElement? = null,
        extraHeaders: List<Pair<String, String>> = emptyList(),
        clientHeader: String = _clientHeader,
        requestClass: RequestClass = RequestClass.Catalog,
    ): JsonElement {
        val res = executeResponse(method, pathOrUrl, clientHeader = clientHeader, requestClass = requestClass) {
            for ((k, v) in query) parameter(k, v)
            for ((k, v) in extraHeaders) header(k, v)
            if (form != null) {
                setBody(FormDataContent(Parameters.build { form.forEach { (k, v) -> append(k, v) } }))
            } else if (jsonBody != null) {
                contentType(ContentType.Application.Json)
                setBody(HttpClientFactory.json.encodeToString(JsonElement.serializer(), jsonBody))
            }
        }
        val status = res.status
        val text = res.text
        if (!status.isSuccess() && status.value in PROTECTION_HTTP_STATUSES) {
            throw protectionGuard.classifyAndRecordHttpFailure(status.value, res.headers, text, res.contentType)
        }
        return onParseDispatcher {
            val parsed = runSuspendCatching { HttpClientFactory.json.parseToJsonElement(text) }
                .getOrElse { error("HTTP ${status.value}: ${shortText(text)}") }
            if (!status.isSuccess()) {
                val msg = parsed.pointer("/error/message").asStr()
                    ?: parsed.pointer("/error/name").asStr()
                    ?: ""
                error("HTTP ${status.value}: $msg")
            }
            parsed.asObj()?.get("result") ?: JsonNull
        }
    }

    internal suspend fun get(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        clientHeader: String = _clientHeader,
        requestClass: RequestClass = RequestClass.Catalog,
    ): JsonElement = send(HttpMethod.Get, path, query = query, clientHeader = clientHeader, requestClass = requestClass)

    /** Fetch landing blocks using platform-appropriate client headers. */
    suspend fun getRaw(path: String, requestClass: RequestClass = RequestClass.Catalog): JsonElement =
        sendRaw(HttpMethod.Get, path, desktop = !isAndroid, androidRaw = isAndroid, requestClass = requestClass)

    suspend fun postRaw(
        path: String,
        body: JsonElement,
        requestClass: RequestClass = RequestClass.Catalog,
    ): JsonElement = sendRaw(HttpMethod.Post, path, desktop = true, jsonBody = body, requestClass = requestClass)

    internal suspend fun sendRaw(
        method: HttpMethod,
        pathOrUrl: String,
        desktop: Boolean = true,
        androidRaw: Boolean = false,
        query: List<Pair<String, String>> = emptyList(),
        jsonBody: JsonElement? = null,
        extraHeaders: List<Pair<String, String>> = emptyList(),
        requestClass: RequestClass = RequestClass.Catalog,
    ): JsonElement {
        val res = executeResponse(
            method,
            pathOrUrl,
            desktop = desktop,
            androidRaw = androidRaw,
            requestClass = requestClass,
        ) {
            for ((k, v) in query) parameter(k, v)
            for ((k, v) in extraHeaders) header(k, v)
            if (jsonBody != null) {
                contentType(ContentType.Application.Json)
                setBody(HttpClientFactory.json.encodeToString(JsonElement.serializer(), jsonBody))
            }
        }
        val status = res.status
        val text = res.text
        if (!status.isSuccess()) {
            if (status.value in PROTECTION_HTTP_STATUSES) {
                throw protectionGuard.classifyAndRecordHttpFailure(status.value, res.headers, text, res.contentType)
            }
            error("HTTP ${status.value}: ${shortText(text)}")
        }
        return onParseDispatcher {
            val parsed = HttpClientFactory.json.parseToJsonElement(text)
            parsed.asObj()?.get("result") ?: parsed
        }
    }

    // ---------- Account & OAuth ----------

    suspend fun getAccountStatus(token: String): Result<AccountStatusResult> = runSuspendCatching {
        val cleanToken = token.trim().removePrefix("OAuth ").trim()
        require(cleanToken.isNotEmpty()) { "Токен не может быть пустым" }

        val targetUrl = resolveUrl("/account/status")
        require(tokenAllowed(targetUrl)) {
            "Отправка OAuth-токена на недоверенный URL заблокирована: $targetUrl"
        }

        val res = executeResponse(
            httpMethod = HttpMethod.Get,
            pathOrUrl = "/account/status",
            tokenOverride = cleanToken,
            requestClass = RequestClass.Interactive,
        )
        val status = res.status
        val text = res.text
        if (!status.isSuccess()) {
            if (status.value in PROTECTION_HTTP_STATUSES) {
                throw protectionGuard.classifyAndRecordHttpFailure(status.value, res.headers, text, res.contentType)
            }
            error("Ошибка API (${status.value}): сервер временно недоступен")
        }

        val parsed = onParseDispatcher {
            val rawJson = HttpClientFactory.json.parseToJsonElement(text)
            HttpClientFactory.json.decodeFromJsonElement(AccountStatusResponse.serializer(), rawJson)
        }
        val result = parsed.result ?: error("Пустой ответ от /account/status")
        if (result.account?.uid == null) {
            throw ApiProtectionException.Unauthorized("Токен недействителен или аккаунт не авторизован")
        }
        setToken(cleanToken)
        setSubscriptionTier(if (result.plus?.hasPlus == true) SubscriptionTier.Plus else SubscriptionTier.Free)
        result
    }

    suspend fun account(): Result<Account> = runSuspendCatching {
        val v = get("/account/status", requestClass = RequestClass.Interactive)
        val acc = v.asObj()?.get("account") ?: error("в ответе нет account")
        val uid = s(acc.asObj()?.get("uid")) ?: error("Яндекс не узнал токен — нужно войти заново")
        val hasPlus = v.pointer("/plus/hasPlus").asBool() ?: false
        setSubscriptionTier(if (hasPlus) SubscriptionTier.Plus else SubscriptionTier.Free)
        Account(
            uid = uid,
            login = strOf(acc, "login"),
            hasPlus = hasPlus,
        )
    }

    /** Display name and avatar URL from `/account/about`. */
    suspend fun about(): Result<Pair<String, String?>> = runSuspendCatching {
        val v = get("/account/about", requestClass = RequestClass.Interactive)
        v.asObj()?.get("hasPlus").asBool()?.let { setHasPlus(it) }
        val name = s(v.asObj()?.get("publicName"))?.takeIf { it.isNotEmpty() } ?: strOf(v, "login")
        val avatar = s(v.asObj()?.get("avatarId"))?.let { id ->
            "https://avatars.yandex.net/get-yapic/$id/islands-retina-50"
        }
        name to avatar
    }

    /** Account settings including `aiContentReductionEnabled`. */
    suspend fun accountSettings(): Result<JsonElement> = runSuspendCatching {
        get("/account/settings")
    }

    suspend fun setAccountSetting(key: String, value: String): Result<Unit> = runSuspendCatching {
        send(HttpMethod.Post, "/account/settings", form = listOf(key to value)).let {}
    }

    /** Enabled server-side feature flags. */
    suspend fun experimentsOn(): Result<Set<String>> = runSuspendCatching {
        val v = getRaw("/account/experiments/details")
        JsonParsers.experimentsOn(v)
    }

    /**
     * OAuth requests to oauth.yandex.ru always go directly, bypassing `apiProxyUrl`.
     */
    suspend fun requestDeviceCode(
        deviceId: String,
        deviceName: String = "YaWave",
    ): Result<DeviceCodeResponse> = runSuspendCatching {
        ensureNetworkAllowed()
        val response = client.submitForm(
            url = "$OAUTH_BASE/device/code",
            formParameters = parameters {
                append("client_id", oauthConfig.clientId)
                append("device_id", deviceId)
                append("device_name", deviceName)
                append("scope", oauthConfig.scope)
            },
        )
        if (!response.status.isSuccess()) {
            error("Не удалось запросить код устройства (HTTP ${response.status.value})")
        }
        response.body<DeviceCodeResponse>()
    }

    suspend fun pollDeviceToken(deviceCode: String): DevicePollResult {
        return try {
            ensureNetworkAllowed()
            val response = client.submitForm(
                url = "$OAUTH_BASE/token",
                formParameters = parameters {
                    append("grant_type", "device_code")
                    append("code", deviceCode)
                    append("client_id", oauthConfig.clientId)
                    append("client_secret", oauthConfig.clientSecret)
                },
            )
            val body = response.body<OAuthTokenResponse>()
            when {
                !body.accessToken.isNullOrBlank() -> DevicePollResult.Authorized(
                    TokenPair(
                        accessToken = body.accessToken,
                        refreshToken = body.refreshToken,
                        expiresIn = body.expiresIn,
                    ),
                )
                body.error == "authorization_pending" -> DevicePollResult.Pending
                body.error == "slow_down" -> DevicePollResult.SlowDown
                else -> DevicePollResult.Failed(
                    body.errorDescription ?: body.error ?: "Неизвестная ошибка OAuth",
                )
            }
        } catch (e: Exception) {
            DevicePollResult.Failed(e.message ?: "Сетевая ошибка при проверке авторизации")
        }
    }

    suspend fun refreshToken(refreshToken: String): Result<TokenPair> = runSuspendCatching {
        ensureNetworkAllowed()
        val response = client.submitForm(
            url = "$OAUTH_BASE/token",
            formParameters = parameters {
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
                append("client_id", oauthConfig.clientId)
                append("client_secret", oauthConfig.clientSecret)
            },
        )
        val body = response.body<OAuthTokenResponse>()
        val accessToken = body.accessToken?.takeIf { it.isNotBlank() }
            ?: error(body.errorDescription ?: body.error ?: "Не удалось обновить токен")
        TokenPair(
            accessToken = accessToken,
            refreshToken = body.refreshToken ?: refreshToken,
            expiresIn = body.expiresIn,
        )
    }

    suspend fun revokeToken(accessToken: String): Result<Unit> = runSuspendCatching {
        ensureNetworkAllowed()
        client.submitForm(
            url = "$OAUTH_BASE/revoke_token",
            formParameters = parameters {
                append("access_token", accessToken)
                append("client_id", oauthConfig.clientId)
                append("client_secret", oauthConfig.clientSecret)
            },
        ).let {}
    }

    // ---------- Audio Streams ----------

    /** Resolve stream URL and format label. Uses lossless when `quality == 0` and Plus is confirmed. */
    suspend fun streamUrl(trackId: String, quality: Int = this.quality): Result<StreamUrl> = runSuspendCatching {
        if (quality == 0 && isConfirmedPlus) {
            val flac = runSuspendCatching { fileInfo(trackId, "lossless", "flac-mp4,flac") }
                .onFailure {
                    if (it is CancellationException || it is ApiProtectionException) throw it
                }
                .getOrNull()
            if (flac != null && flac.first.startsWith("flac")) {
                return@runSuspendCatching StreamUrl(
                    url = flac.second,
                    format = "FLAC",
                    again = StreamAgain.File(quality = "lossless", codec = flac.first),
                )
            }
        }
        mp3Url(trackId, quality).getOrThrow()
    }

    /** Resolve direct MP3/AAC URL and format label via get-file-info first, falling back to download-info. */
    suspend fun mp3Url(trackId: String, quality: Int = this.quality): Result<StreamUrl> = runSuspendCatching {
        val preferredQuality = when (quality) {
            0 -> "hq"
            1 -> "nq"
            else -> "lq"
        }
        val preferredCodecs = if (quality == 2) "mp3,aac,he-aac" else "mp3,aac-mp4,aac"
        val fileInfoResult = runSuspendCatching {
            val primary = runSuspendCatching { fileInfo(trackId, preferredQuality, preferredCodecs) }
            val (usedQuality, pair) = primary.map { preferredQuality to it }.getOrElse { ePrimary ->
                if (ePrimary is CancellationException || ePrimary is ApiProtectionException) throw ePrimary
                val fallback = runSuspendCatching { fileInfo(trackId, "nq", "mp3,aac-mp4,aac,he-aac") }
                "nq" to fallback.getOrElse { e2 ->
                    if (e2 is CancellationException || e2 is ApiProtectionException) throw e2
                    throw e2
                }
            }
            val (codec, url) = pair
            val baseFormat = codec
                .removeSuffix("-mp4")
                .replace("he-", "HE-")
                .uppercase()
            val format = if (usedQuality == "hq" && !baseFormat.contains(" ")) "$baseFormat HQ" else baseFormat
            StreamUrl(
                url = url,
                format = format,
                again = StreamAgain.File(quality = usedQuality, codec = codec),
            )
        }
        fileInfoResult.getOrElse { eFileInfo ->
            if (eFileInfo is CancellationException || eFileInfo is ApiProtectionException) throw eFileInfo
            val legacy = runSuspendCatching { streamUrlLegacy(trackId, quality) }
            legacy.getOrElse { eLegacy ->
                if (eLegacy is CancellationException || eLegacy is ApiProtectionException) throw eLegacy
                error("get-file-info: ${eFileInfo.message}; download-info: ${eLegacy.message}")
            }
        }
    }

    /** Refresh signature for an existing stream link. */
    suspend fun streamAgain(trackId: String, link: StreamUrl): Result<String> = runSuspendCatching {
        when (val again = link.again) {
            is StreamAgain.Variant -> {
                val v = get("/tracks/$trackId/download-info")
                val arr = v.asArr() ?: error("пустой download-info")
                val pick = arr.firstOrNull { variantKey(it) == again }
                    ?: error("вариант файла больше не отдаётся")
                val infoUrl = pick.asObj()?.get("downloadInfoUrl").asStr() ?: error("нет downloadInfoUrl")
                verifyDownloadInfoTrackId(trackId, infoUrl)
                mp3FromInfo(infoUrl)
            }
            is StreamAgain.File -> {
                val codecs = again.codec.ifEmpty { "mp3,aac,he-aac" }
                val (got, url) = fileInfo(trackId, again.quality, codecs)
                if (again.codec.isNotEmpty() && !got.equals(again.codec, ignoreCase = true)) {
                    error("докачка получила кодек $got")
                }
                url
            }
            is StreamAgain.Direct -> again.url
        }
    }

    /** Resolve unencrypted FLAC-in-MP4 stream URL, or null if unavailable. */
    suspend fun flacUrl(trackId: String): Result<String?> = runSuspendCatching {
        if (!isConfirmedPlus) return@runSuspendCatching null
        val (codec, url) = fileInfo(trackId, "lossless", "flac-mp4,flac")
        if (codec.startsWith("flac")) url else null
    }

    private fun variantKey(x: JsonElement): StreamAgain.Variant = StreamAgain.Variant(
        codec = x.asObj()?.get("codec").asStr() ?: "mp3",
        bitrate = x.asObj()?.get("bitrateInKbps").asLong() ?: 0L,
        preview = x.asObj()?.get("preview").asBool() ?: false,
    )

    internal fun pickVariant(arr: List<JsonElement>, quality: Int): JsonElement? {
        fun isFull(x: JsonElement): Boolean = !(x.asObj()?.get("preview").asBool() ?: false)
        fun bitrate(x: JsonElement): Long = x.asObj()?.get("bitrateInKbps").asLong() ?: 0L
        fun isMp3(x: JsonElement): Boolean = x.asObj()?.get("codec").asStr() == "mp3"

        val fullVariants = arr.filter(::isFull)
        if (fullVariants.isEmpty()) return null
        val mp3List = fullVariants.filter(::isMp3)

        val picked = when (quality) {
            2 -> mp3List.minByOrNull(::bitrate)
            1 -> mp3List.filter { bitrate(it) <= 192L }.maxByOrNull(::bitrate)
            else -> null
        }
        return picked
            ?: mp3List.maxByOrNull(::bitrate)
            ?: fullVariants.maxByOrNull(::bitrate)
    }

    private fun verifyDownloadInfoTrackId(trackId: String, downloadInfoUrl: String) {
        val match = DOWNLOAD_INFO_TRACK_ID_REGEX.find(downloadInfoUrl) ?: return
        val gotId = match.groupValues[1]
        val expectedId = trackId.substringBefore(':')
        if (gotId.isNotEmpty() && gotId != expectedId) {
            throw ApiProtectionException.AdSubstituted(trackId, gotId)
        }
    }

    private suspend fun streamUrlLegacy(trackId: String, quality: Int): StreamUrl {
        val v = get("/tracks/$trackId/download-info", requestClass = RequestClass.StreamResolve)
        val arr = v.asArr() ?: error("пустой download-info")
        val pick = pickVariant(arr, quality) ?: error("нет вариантов загрузки")
        val key = variantKey(pick)
        val codec = key.codec.uppercase()
        val format = if (key.bitrate == 0L) codec else "$codec ${key.bitrate}"
        val infoUrl = pick.asObj()?.get("downloadInfoUrl").asStr() ?: error("нет downloadInfoUrl")
        verifyDownloadInfoTrackId(trackId, infoUrl)
        return StreamUrl(url = mp3FromInfo(infoUrl), format = format, again = key)
    }

    private suspend fun mp3FromInfo(infoUrl: String): String {
        if (!tokenAllowed(infoUrl)) {
            error("download-info: адрес не на сервере Яндекса")
        }
        val res = executeResponse(HttpMethod.Get, infoUrl, requestClass = RequestClass.StreamResolve)
        if (!res.status.isSuccess()) {
            if (res.status.value in PROTECTION_HTTP_STATUSES) {
                throw protectionGuard.classifyAndRecordHttpFailure(
                    res.status.value,
                    res.headers,
                    res.text,
                    res.contentType,
                )
            }
            error("download-info HTTP ${res.status.value}")
        }
        return ApiCrypto.directMp3(res.text)
    }

    /** Resolve codec and URL from `/get-file-info` without retrying ad substitutions. */
    internal suspend fun fileInfo(trackId: String, quality: String, codecs: String): Pair<String, String> {
        val effectiveClient = clientHeader
        val transports = "raw"
        val ts = currentEpochSeconds().toString()
        val payload = "$ts$trackId$quality$codecs$transports".replace(",", "")
        val fullSign = ApiCrypto.signForClient(payload, effectiveClient)
        val sg = if (fullSign.isNotEmpty()) fullSign.dropLast(1) else fullSign
        val v = get(
            "/get-file-info",
            listOf(
                "ts" to ts,
                "trackId" to trackId,
                "quality" to quality,
                "codecs" to codecs,
                "transports" to transports,
                "sign" to sg,
            ),
            clientHeader = effectiveClient,
            requestClass = RequestClass.StreamResolve,
        )
        val di = v.asObj()?.get("downloadInfo") ?: error("нет downloadInfo")
        val gotId = s(di.asObj()?.get("trackId"))
        if (!gotId.isNullOrEmpty() && gotId.substringBefore(':') != trackId.substringBefore(':')) {
            throw ApiProtectionException.AdSubstituted(trackId, gotId)
        }
        if (di.asObj()?.get("preview").asBool() == true) {
            throw ApiProtectionException.AdSubstituted(trackId, gotId.orEmpty().ifEmpty { "preview" })
        }
        val url = di.asObj()?.get("url").asStr()
            ?: di.pointer("/urls/0").asStr()
            ?: error("нет url в downloadInfo")
        return strOf(di, "codec") to url
    }

    /** Open an audio stream starting at byte offset `from`. */
    suspend fun openFrom(url: String, from: Long = 0L): Result<HttpResponse> = runSuspendCatching {
        ensureNetworkAllowed()
        val resp = client.get(url) {
            header(HttpHeaders.UserAgent, userAgent())
            header(HttpHeaders.AcceptEncoding, "identity")
            if (from > 0L) {
                header(HttpHeaders.Range, "bytes=$from-")
            }
            timeout {
                requestTimeoutMillis = STREAM_TIMEOUT_MS
                socketTimeoutMillis = STREAM_TIMEOUT_MS
            }
        }
        if (!resp.status.isSuccess()) {
            error("HTTP ${resp.status.value}")
        }
        if (from > 0L && resp.status != HttpStatusCode.PartialContent) {
            error("сервер не отдаёт файл с середины")
        }
        resp
    }

    suspend fun fetchBytes(url: String): Result<ByteArray> = runSuspendCatching {
        ensureNetworkAllowed()
        val resp = client.get(url) {
            header(HttpHeaders.UserAgent, userAgent())
        }
        if (!resp.status.isSuccess()) {
            error("HTTP ${resp.status.value}")
        }
        resp.bodyAsBytes()
    }

    suspend fun fetchBytesStreaming(
        url: String,
        onChunkRead: suspend (chunkBytes: Int, totalRead: Long, contentLength: Long) -> Unit = { _, _, _ -> },
    ): Result<ByteArray> = fetchBytesStreamingWithFallback(listOf(url), onChunkRead)

    private class NonRetryableDownloadUrlException(message: String) : IllegalStateException(message)

    private fun isYandexApiUrl(url: String): Boolean {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
        return host == "api.music.yandex.net" || host == "api.music.yandex.ru"
    }

    /**
     * Streams audio bytes directly into a caller-provided sink with `Range` resume on mid-stream
     * drops and automatic failover across [urls], without buffering the full payload in heap.
     */
    suspend fun fetchStreamToSinkWithFallback(
        urls: List<String>,
        onReset: suspend () -> Unit,
        onWrite: suspend (bytes: ByteArray, length: Int) -> Unit,
        onChunkRead: suspend (chunkBytes: Int, totalRead: Long, contentLength: Long) -> Unit = { _, _, _ -> },
        onExpectedLength: (Long) -> Unit = {},
        requestClass: RequestClass = RequestClass.ManualDownload,
    ): Result<Long> = runSuspendCatching {
        ensureNetworkAllowed()
        require(urls.isNotEmpty()) { "No download URLs provided" }
        // Audio bytes are served from CDN/storage mirrors, not Yandex API endpoints,
        // so only acquire API rate-limit tokens when hitting an actual Yandex API host.
        if (urls.any(::isYandexApiUrl)) {
            protectionGuard.acquire(requestClass)
        }

        var expectedTotalLength = -1L
        var totalRead = 0L
        var lastError: Throwable? = null
        val readBuf = ByteArray(DOWNLOAD_READ_CHUNK_SIZE)

        for (currentUrl in urls) {
            var urlAttempt = 0
            var consecutiveZeroProgress = 0
            var nonRetryableForUrl = false

            while (urlAttempt <= DOWNLOAD_MAX_RETRIES_PER_URL) {
                currentCoroutineContext().ensureActive()
                ensureNetworkAllowed()
                if (urlAttempt > 0) {
                    delay(if (urlAttempt == 1) 300L else 700L)
                }
                urlAttempt++
                var bytesReadThisAttempt = 0L

                try {
                    var completedBy416 = false
                    client.prepareGet(currentUrl) {
                        header(HttpHeaders.UserAgent, userAgent())
                        header(HttpHeaders.AcceptEncoding, "identity")
                        if (totalRead > 0L) {
                            header(HttpHeaders.Range, "bytes=$totalRead-")
                        }
                        timeout {
                            connectTimeoutMillis = DOWNLOAD_CONNECT_TIMEOUT_MS
                            socketTimeoutMillis = DOWNLOAD_SOCKET_TIMEOUT_MS
                            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                        }
                    }.execute { resp ->
                        if (resp.status == HttpStatusCode.RequestedRangeNotSatisfiable) {
                            if (totalRead > 0L && expectedTotalLength > 0L && totalRead >= expectedTotalLength) {
                                completedBy416 = true
                                return@execute
                            }
                            if (totalRead > 0L) {
                                totalRead = 0L
                                expectedTotalLength = -1L
                                onReset()
                                throw IllegalStateException("HTTP 416 Range Not Satisfiable")
                            }
                        }

                        if (!resp.status.isSuccess()) {
                            val code = resp.status.value
                            if (code == 429 || code == 403 || code == 401) {
                                val errBody = runSuspendCatching { resp.bodyAsText().take(2048) }.getOrDefault("")
                                throw protectionGuard.classifyAndRecordHttpFailure(
                                    code,
                                    resp.headers,
                                    errBody,
                                    resp.contentType()?.toString(),
                                )
                            }
                            if (code in 400..499 && code != 408) {
                                throw NonRetryableDownloadUrlException("HTTP $code")
                            }
                            throw IllegalStateException("HTTP $code")
                        }

                        if (totalRead > 0L) {
                            if (resp.status == HttpStatusCode.PartialContent) {
                                val range = parseContentRange(resp.headers[HttpHeaders.ContentRange])
                                if (range != null) {
                                    if (range.total > 0L && expectedTotalLength > 0L && range.total != expectedTotalLength) {
                                        totalRead = 0L
                                        expectedTotalLength = -1L
                                        onReset()
                                        throw IllegalStateException("Content-Range total mismatch: ${range.total} != $expectedTotalLength")
                                    }
                                    if (range.start != totalRead) {
                                        throw IllegalStateException("Unexpected Content-Range start ${range.start} != $totalRead")
                                    }
                                    if (expectedTotalLength <= 0L && range.total > 0L) {
                                        expectedTotalLength = range.total
                                    }
                                } else if (expectedTotalLength <= 0L) {
                                    resp.contentLength()?.takeIf { it > 0L }?.let { rem ->
                                        expectedTotalLength = totalRead + rem
                                    }
                                }
                            } else {
                                // Server ignored Range (e.g. returned 200 OK): restart cleanly from byte 0.
                                totalRead = 0L
                                expectedTotalLength = resp.contentLength() ?: -1L
                                onReset()
                                onExpectedLength(expectedTotalLength)
                            }
                        } else {
                            expectedTotalLength = resp.contentLength() ?: -1L
                            onExpectedLength(expectedTotalLength)
                        }

                        val channel = resp.bodyAsChannel()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = channel.readAvailable(readBuf, 0, readBuf.size)
                            if (n < 0) break
                            if (n == 0) {
                                if (channel.isClosedForRead) break
                                continue
                            }
                            onWrite(readBuf, n)
                            totalRead += n
                            bytesReadThisAttempt += n
                            onChunkRead(n, totalRead, expectedTotalLength)
                        }
                    }

                    if (!completedBy416 && expectedTotalLength > 0L && totalRead < expectedTotalLength) {
                        throw IllegalStateException("Incomplete stream: $totalRead/$expectedTotalLength")
                    }

                    return@runSuspendCatching totalRead
                } catch (err: Throwable) {
                    if (err is CancellationException || err is ApiProtectionException) throw err
                    if (offlineMode) throw err
                    lastError = err
                    if (err is NonRetryableDownloadUrlException) {
                        nonRetryableForUrl = true
                        break
                    }
                    if (bytesReadThisAttempt > 0L) {
                        consecutiveZeroProgress = 0
                    } else {
                        consecutiveZeroProgress++
                    }
                    if (consecutiveZeroProgress >= 2) {
                        break
                    }
                }
            }

            if (currentUrl.startsWith(FckCensorService.KAJITSY_MIRROR_ORIGIN, ignoreCase = true) && !nonRetryableForUrl) {
                FckCensorService.reportMirrorFailure()
            }
        }

        throw lastError ?: IllegalStateException("Download failed")
    }.onFailure {
        if (it is CancellationException) throw it
    }

    /**
     * Streams audio bytes with `Range` resume on mid-stream drops and automatic failover across [urls].
     */
    suspend fun fetchBytesStreamingWithFallback(
        urls: List<String>,
        onChunkRead: suspend (chunkBytes: Int, totalRead: Long, contentLength: Long) -> Unit = { _, _, _ -> },
    ): Result<ByteArray> {
        var preallocatedBuffer: ByteArray? = null
        val overflowChunks = mutableListOf<ByteArray>()
        var totalWritten = 0L
        return fetchStreamToSinkWithFallback(
            urls = urls,
            onReset = {
                preallocatedBuffer = null
                overflowChunks.clear()
                totalWritten = 0L
            },
            onExpectedLength = { expectedLen ->
                if (totalWritten == 0L && preallocatedBuffer == null && expectedLen in 1L..MAX_PREALLOCATED_DOWNLOAD_BYTES) {
                    preallocatedBuffer = ByteArray(expectedLen.toInt())
                }
            },
            onWrite = { bytes, length ->
                check(totalWritten + length <= Int.MAX_VALUE) { "Audio download is too large" }
                val expectedBuf = preallocatedBuffer
                if (expectedBuf != null && totalWritten < expectedBuf.size) {
                    val dstOffset = totalWritten.toInt()
                    val directCopy = minOf(length, expectedBuf.size - dstOffset)
                    bytes.copyInto(expectedBuf, destinationOffset = dstOffset, startIndex = 0, endIndex = directCopy)
                    if (directCopy < length) {
                        overflowChunks.add(bytes.copyOfRange(directCopy, length))
                    }
                } else {
                    overflowChunks.add(bytes.copyOf(length))
                }
                totalWritten += length
            },
            onChunkRead = onChunkRead,
        ).map { total ->
            check(total <= Int.MAX_VALUE) { "Audio download is too large" }
            assembleDownloadedBytes(preallocatedBuffer, overflowChunks, total.toInt())
        }
    }

    private fun assembleDownloadedBytes(
        expected: ByteArray?,
        chunks: List<ByteArray>,
        totalRead: Int,
    ): ByteArray {
        if (expected != null && chunks.isEmpty()) {
            return if (totalRead == expected.size) expected else expected.copyOf(totalRead)
        }
        val out = ByteArray(totalRead)
        var offset = 0
        if (expected != null) {
            val fromExpected = minOf(expected.size, totalRead)
            expected.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = fromExpected)
            offset = fromExpected
        }
        for (c in chunks) {
            val toCopy = minOf(c.size, totalRead - offset)
            if (toCopy <= 0) break
            c.copyInto(out, destinationOffset = offset, startIndex = 0, endIndex = toCopy)
            offset += toCopy
        }
        return out
    }

    fun close() {
        client.close()
    }
}
