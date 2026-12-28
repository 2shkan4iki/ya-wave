package com.yawave.app.ui.assets

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.Uri
import coil3.fetch.Fetcher
import coil3.memory.MemoryCache
import coil3.network.ConnectivityChecker
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.Options
import coil3.svg.SvgDecoder
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.sync.transport.createLocalLanHttpClient
import com.yawave.app.sync.transport.isLocalLanCoverUrl
import com.yawave.app.sync.util.SyncReLock
import com.yawave.app.sync.util.withLock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private val WHITESPACE_REGEX = Regex("\\s+")

/**
 * Platform access to the local asset cache and local `app.asar` (Desktop).
 */
expect object PlatformAssetStorage {
    fun readFromLocalBundle(relativePath: String): ByteArray?
    fun readCached(name: String): ByteArray?
    fun writeCached(name: String, bytes: ByteArray)
}

/**
 * Registry of all interface icons (corresponds to `Icons` in `yamusic-rs/ui/widgets.slint`).
 */
enum class YaIconId(val symbolId: String) {
    Logo("musicLogoLeftRu"),
    LogoMark("musicLogo"),
    NavSearch("navigationSearch_xs"),
    NavWave("navigationMyVibe_xs"),
    NavTrends("navigationForYouAndTrends_xs"),
    NavTrendsSelected("navigationForYouAndTrends_selected_xs"),
    NavConcerts("navigationConcerts_xs"),
    NavConcertsSelected("navigationConcerts_selected_xs"),
    NavNonMusic("navigationNonMusic_xs"),
    NavNonMusicSelected("navigationNonMusic_selected_xs"),
    NavCollection("navigationCollection_xs"),
    NavCollectionSelected("navigationCollection_selected_xs"),
    Play("play_xs"),
    Pause("pause_xs"),
    PlayFilled("play_filled_l"),
    PauseFilled("pause_filled_l"),
    PlaySmall("play_xxs"),
    PauseSmall("pause_xxs"),
    PlayFilledXs("play_filled_xs"),
    PauseFilledXs("pause_filled_xs"),
    PlayFilledM("play_filled_m"),
    PlayBig("play"),
    PauseBig("pause"),
    Next("next_xs"),
    Prev("previous_xs"),
    NextSmall("next_xxs"),
    PrevSmall("previous_xxs"),
    Like("like_xs"),
    Liked("liked_xs"),
    LikeSmall("like_xxs"),
    LikedSmall("liked_xxs"),
    Dislike("dislike_xs"),
    Disliked("disliked_xs"),
    Shuffle("shuffle_xs"),
    ShuffleSmall("shuffle_xxs"),
    Repeat("repeat_xs"),
    RepeatOne("repeat_one_xs"),
    RepeatSmall("repeat_xxs"),
    RepeatOneSmall("repeat_one_xxs"),
    Lyrics("syncLyrics_xs"),
    Queue("playQueue_xs"),
    Settings("settings_xs"),
    Volume("volume_xs"),
    VolumeOff("volumeOff_xs"),
    More("more_xs"),
    MoreSmall("more_xxs"),
    Search("search_xs"),
    ArrowLeft("arrowLeft_xs"),
    ArrowRight("arrowRight_xs"),
    ArrowLeftSmall("arrowLeft_xxs"),
    ArrowRightSmall("arrowRight_xxs"),
    ArrowDown("arrowDown_xs"),
    Pin("pin_xs"),
    PinSmall("pin_xxs"),
    PinFilledSmall("pin_filled_xxs"),
    UnpinSmall("unpin_xxs"),
    Trailer("trailer_xs"),
    TrailerSmall("trailer_xxs"),
    Explicit("explicit_xs"),
    PlusBadge("plus"),
    Add("add_xxs"),
    AddLarge("add_l"),
    Note("note_xs"),
    Best("lightning_xxs"),
    Exclamation("exclamation_xxxs"),
    CloseSmall("close_xxs"),
    BucketSmall("bucket_xxs"),
    Crown("crown_xxs"),
    ChartUp("chartUp_xxs"),
    ChartDown("chartDown_xxs"),
    ChartNew("chartNew_xxs"),
    ChartSame("chartSame_xxs"),
    Pencil("pencil_xxs"),
    DownloadSmall("download_xxs"),
    Fullscreen("fullscreen_xs"),
    Users("users_xxxs"),
    Share("share_xxs"),
    Vibe("vibe_xxs"),
    PlayNext("playNext_xxs"),
    PlayLast("playLast_xxs"),
    AddToPlaylist("addToPlaylist_xxs"),
    Album("album_xxs"),
    Artist("artist_xxs"),
    Info("info_xxs"),
    History("history_m"),
    Check("check_xxs"),
    Link("link_rounded_xxs"),
    LinkArrow("link_xxs"),
    Code("code_xxs"),
    Upload("upload_xxs"),
}

/**
 * Official `sprite.svg` parser: extracts `<symbol id="...">` with resolution of `defs` and `currentColor`.
 */
class SpriteSheet(private val src: String) {
    private val cache = LinkedHashMap<String, ByteArray?>()
    private val cacheLock = SyncReLock()

    private fun elementById(id: String): String? {
        if (id.isEmpty()) return null

        val needle = "id=\"$id\""
        val at = src.indexOf(needle)
        if (at < 0) return null

        val start = src.lastIndexOf('<', at)
        if (start < 0) return null

        val tagEnd = (start + 1 until src.length).firstOrNull { !src[it].isLetterOrDigit() } ?: return null
        val tag = src.substring(start + 1, tagEnd)
        val headEnd = src.indexOf('>', start)
        if (headEnd < 0) return null

        if (src[headEnd - 1] == '/') {
            return src.substring(start, headEnd + 1)
        }

        val close = "</$tag>"
        val closeStart = src.indexOf(close, headEnd)
        if (closeStart < 0) return null

        return src.substring(start, closeStart + close.length)
    }

    fun svgString(id: String, vars: Map<String, String> = emptyMap()): String? {
        val sym = elementById(id) ?: return null
        val headEnd = sym.indexOf('>')
        if (headEnd < 0) return null

        val head = sym.substring(0, headEnd)
        val viewBox = extractAttr(head, "viewBox") ?: return null
        val symbolFill = extractAttr(head, "fill")
        val closeTag = "</symbol>"
        if (!sym.endsWith(closeTag)) return null

        var body = sym.substring(headEnd + 1, sym.length - closeTag.length)

        val defs = StringBuilder()
        var pos = 0
        while (true) {
            val idx = body.indexOf("url(#", pos)
            if (idx < 0) break

            val end = body.indexOf(')', idx + 5)
            if (end < 0) break

            val rid = body.substring(idx + 5, end)
            if (rid.isNotEmpty() && !body.contains("id=\"$rid\"") && !defs.contains("id=\"$rid\"")) {
                elementById(rid)?.let { defs.append(it) }
            }

            pos = end + 1
        }

        val currentColor = vars["currentColor"] ?: "#ffffff"
        body = body.replace("currentColor", currentColor)
        for ((k, v) in vars) {
            if (k.startsWith("--")) {
                body = body.replace("var($k)", v)
                // Also handle var(--name, fallback) with balanced parentheses
                val prefix = "var($k,"
                while (true) {
                    val i = body.indexOf(prefix)
                    if (i < 0) break

                    val close = findMatchingParen(body, i + 3)
                    if (close < 0) break

                    body = body.substring(0, i) + v + body.substring(close + 1)
                }
            }
        }

        // Resolve any remaining var(--name, fallback) to their CSS fallback value for Skia SVG
        var varPos = 0
        while (true) {
            val idx = body.indexOf("var(--", varPos)
            if (idx < 0) break

            val close = findMatchingParen(body, idx + 3)
            if (close < 0) break

            val inner = body.substring(idx + 4, close)
            val comma = inner.indexOf(',')
            if (comma >= 0) {
                val fallback = inner.substring(comma + 1).trim()
                body = body.substring(0, idx) + fallback + body.substring(close + 1)
                varPos = idx
            } else {
                varPos = close + 1
            }
        }

        val fillAttr = if (symbolFill != null) """ fill="$symbolFill"""" else ""
        val defsBlock = if (defs.isNotEmpty()) "<defs>$defs</defs>" else ""
        val vbParts = viewBox.trim().split(WHITESPACE_REGEX)
        val sizeAttrs = if (vbParts.size >= 4) {
            """ width="${vbParts[2]}" height="${vbParts[3]}""""
        } else {
            ""
        }
        return """<svg xmlns="http://www.w3.org/2000/svg"$sizeAttrs viewBox="$viewBox"$fillAttr>$defsBlock$body</svg>"""
    }

    private fun findMatchingParen(text: String, openIndex: Int): Int {
        if (openIndex !in text.indices || text[openIndex] != '(') return -1

        var depth = 0
        for (i in openIndex until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }

        return -1
    }

    private fun extractAttr(tagHead: String, attrName: String): String? {
        val needle = """$attrName=""""
        val idx = tagHead.indexOf(needle)
        if (idx < 0) return null

        val start = idx + needle.length
        val end = tagHead.indexOf('"', start)
        if (end < 0) return null

        return tagHead.substring(start, end)
    }

    fun svgBytes(id: String, vars: Map<String, String> = emptyMap()): ByteArray? {
        val key = if (vars.isEmpty()) id else "$id|${vars.entries.sortedBy { it.key }.joinToString(",")}"
        cacheLock.withLock {
            if (cache.containsKey(key)) {
                val hit = cache.remove(key)
                cache[key] = hit
                return hit
            }
        }
        val computed = svgString(id, vars)?.encodeToByteArray()
        cacheLock.withLock {
            while (cache.size >= 128) {
                val oldest = cache.keys.firstOrNull() ?: break
                cache.remove(oldest)
            }
            cache[key] = computed
        }
        return computed
    }
}

class AssetStore(
    private val httpClient: HttpClient = HttpClientFactory.create(),
) {
    private val _sprite = MutableStateFlow<SpriteSheet?>(null)
    val sprite: StateFlow<SpriteSheet?> = _sprite.asStateFlow()

    private val _fonts = MutableStateFlow(YaWaveFonts())
    val fonts: StateFlow<YaWaveFonts> = _fonts.asStateFlow()

    private var fontsLoaded = false

    suspend fun loadSprite() {
        if (_sprite.value != null) return
        val bytes = withContext(Dispatchers.Default) {
            PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
                ?.takeIf { it.isNotEmpty() && it.decodeToString().take(512).contains("<svg") }
                ?: PlatformAssetStorage.readCached("sprite.svg")
                    ?.takeIf { it.isNotEmpty() && it.decodeToString().take(512).contains("<svg") }
                ?: downloadSprite()
        } ?: return

        val text = bytes.decodeToString()
        if (text.contains("<svg")) {
            _sprite.value = SpriteSheet(text)
        }
    }

    suspend fun loadFonts() {
        if (fontsLoaded) return
        val loaded = withContext(Dispatchers.Default) {
            val bodySpecs = listOf(
                "YSText-Regular.woff" to FontWeight.Normal,
                "YSText-Medium.woff" to FontWeight.Medium,
                "YSText-Bold.woff" to FontWeight.Bold,
            )

            val bodyVariants = bodySpecs.mapNotNull { (fileName, weight) ->
                val sfnt = loadFontSfnt(fileName) ?: return@mapNotNull null
                FontVariantBytes(
                    id = fileName.substringBeforeLast('.'),
                    sfntBytes = sfnt,
                    weight = weight,
                )
            }

            val headlineSfnt = loadFontSfnt("YSMusic-HeadlineBold.woff")

            val headlineVariants = if (headlineSfnt != null) {
                listOf(
                    FontVariantBytes(
                        id = "YSMusic-HeadlineBold",
                        sfntBytes = headlineSfnt,
                        weight = FontWeight.Bold,
                    ),
                )
            } else {
                emptyList()
            }

            val bodyFamily = if (bodyVariants.isNotEmpty()) {
                createFontFamilyFromSfnt("YS Text", bodyVariants) ?: FontFamily.Default
            } else {
                FontFamily.Default
            }

            val headlineFamily = if (headlineVariants.isNotEmpty()) {
                createFontFamilyFromSfnt("YSMusic-HeadlineBold", headlineVariants) ?: FontFamily.Default
            } else {
                FontFamily.Default
            }

            YaWaveFonts(body = bodyFamily, headline = headlineFamily)
        }

        _fonts.value = loaded
        if (loaded.body != FontFamily.Default && loaded.headline != FontFamily.Default) {
            fontsLoaded = true
        }
    }

    suspend fun loadFontSfnt(fileName: String): ByteArray? {
        val cacheKey = "fonts/$fileName"
        val localOrCached = PlatformAssetStorage.readFromLocalBundle("app/fonts/$fileName")
            ?: PlatformAssetStorage.readCached(cacheKey)

        if (localOrCached != null) {
            return WoffDecoder.woffToSfnt(localOrCached)
        }

        return downloadFontSfnt(fileName, cacheKey)
    }

    private suspend fun downloadFontSfnt(fileName: String, cacheKey: String): ByteArray? = runCatching {
        val resp = httpClient.get("https://music.yandex.ru/fonts/$fileName")
        if (!resp.status.isSuccess()) return null

        val bytes = resp.bodyAsBytes()
        val sfnt = WoffDecoder.woffToSfnt(bytes) ?: return null
        PlatformAssetStorage.writeCached(cacheKey, bytes)
        sfnt
    }.getOrNull()

    private suspend fun downloadSprite(): ByteArray? = runCatching {
        val resp = httpClient.get("https://music.yandex.ru/icons/sprite.svg")
        if (!resp.status.isSuccess()) return null

        val bytes = resp.bodyAsBytes()
        if (bytes.decodeToString().take(512).contains("<svg")) {
            PlatformAssetStorage.writeCached("sprite.svg", bytes)
            bytes
        } else {
            null
        }
    }.getOrNull()
}

val LocalSpriteSheet = compositionLocalOf<SpriteSheet?> { null }

expect fun ComponentRegistry.Builder.addPlatformImageDecoders()

private const val MAX_IMAGE_MEMORY_CACHE_BYTES = 12L * 1024 * 1024

@kotlin.concurrent.Volatile
private var activeImageLoader: ImageLoader? = null

fun clearYaWaveImageMemoryCache() {
    runCatching { activeImageLoader?.memoryCache?.clear() }
}

fun createYaWaveImageLoader(
    context: PlatformContext,
    httpClient: HttpClient,
): ImageLoader = ImageLoader.Builder(context)
    .memoryCache {
        val proportional = MemoryCache.Builder()
            .maxSizePercent(context, 0.05)
            .weakReferencesEnabled(false)
            .build()
        if (proportional.maxSize <= MAX_IMAGE_MEMORY_CACHE_BYTES) {
            proportional
        } else {
            MemoryCache.Builder()
                .maxSizeBytes(MAX_IMAGE_MEMORY_CACHE_BYTES)
                .weakReferencesEnabled(false)
                .build()
        }
    }
    .components {
        add(LocalLanCoverFetcherFactory())
        add(KtorNetworkFetcherFactory(httpClient = { httpClient }))
        add(SvgDecoder.Factory(renderToBitmap = com.yawave.app.getPlatform().isAndroid))
        addPlatformImageDecoders()
    }
    .build()
    .also { activeImageLoader = it }

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
private class LocalLanCoverFetcherFactory : Fetcher.Factory<Uri> {
    private val delegateFactory: Fetcher.Factory<Uri> by lazy {
        KtorNetworkFetcherFactory(
            httpClient = { LocalLanCoverClientHolder.client },
            connectivityChecker = { ConnectivityChecker.ONLINE },
        )
    }

    override fun create(
        data: Uri,
        options: Options,
        imageLoader: ImageLoader,
    ): Fetcher? {
        if (!isLocalLanCoverUrl(data.toString())) return null
        return delegateFactory.create(data, options, imageLoader)
    }
}

private object LocalLanCoverClientHolder {
    val client: HttpClient by lazy {
        createLocalLanHttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000L
                socketTimeoutMillis = 15_000L
                requestTimeoutMillis = 20_000L
            }
        }
    }
}
