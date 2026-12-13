package com.yawave.app.network

import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.hexColor
import com.yawave.app.network.JsonParsers.merged
import com.yawave.app.network.JsonParsers.parseAlbum
import com.yawave.app.network.JsonParsers.parseArtist
import com.yawave.app.network.JsonParsers.parsePlaylist
import com.yawave.app.network.JsonParsers.parseTrack
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.s
import com.yawave.app.network.JsonParsers.strOf
import com.yawave.app.network.model.Banner
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.LandingTab
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/**
 * Parsers for landing skeletons and block payloads.
 */
object LandingParser {
    private val WHITESPACE_REGEX = Regex("\\s+")

    private fun defs(v: JsonElement?): List<BlockDef> =
        v.asArr().orEmpty().mapNotNull { b ->
            val d = b.asObj()?.get("data") ?: JsonNull
            val kind = b.asObj()?.get("type").asStr() ?: return@mapNotNull null
            BlockDef(
                id = strOf(b, "id"),
                kind = kind,
                title = strOf(d, "title").trim(),
                desc = strOf(d, "description"),
                uri = d.pointer("/source/uri").asStr(),
                more = d.asObj()?.containsKey("viewAllAction") == true,
                moreTarget = (d.pointer("/viewAllAction/weblink").asStr()
                    ?: d.pointer("/viewAllAction/deeplink").asStr())
                    ?.let(::webTarget),
                text = strOf(d, "message"),
                lines = d.asObj()?.get("visibleLines").asLong()?.toInt() ?: 0,
            )
        }

    fun parseSkeleton(v: JsonElement, tabs: JsonElement? = null): Skeleton {
        val title = strOf(v, "title")
        val head = mutableListOf<BlockDef>()
        val parsedTabs = mutableListOf<LandingTab>()
        var selected = 0
        val extraTabs = tabs?.asObj()?.get("tabs").asArr().orEmpty()

        for (b in v.asObj()?.get("blocks").asArr().orEmpty()) {
            if (b.asObj()?.get("type").asStr() != "TABS") {
                head.addAll(defs(JsonArray(listOf(b))))
                continue
            }
            val d = b.asObj()?.get("data") ?: JsonNull
            selected = d.asObj()?.get("selectedTabIndex").asLong()?.toInt() ?: 0
            for (t in d.asObj()?.get("tabs").asArr().orEmpty()) {
                val id = strOf(t, "id")
                val extra = extraTabs.firstOrNull { strOf(it, "id") == id }
                parsedTabs.add(
                    LandingTab(
                        title = strOf(t, "title"),
                        subtitle = extra?.let { strOf(it, "subtitle") } ?: "",
                        covers = extra?.asObj()?.get("covers").asArr().orEmpty().mapNotNull { it.asStr() },
                        blocks = defs(t.asObj()?.get("blocks")),
                        id = id,
                    ),
                )
            }
        }
        return Skeleton(title = title, head = head, tabs = parsedTabs, selected = selected)
    }

    private fun uri(v: JsonElement?, p: String): String? =
        v.pointer(p).asStr()?.takeIf { it.isNotEmpty() }

    private fun ymd(iso: String): Triple<Int, Int, Int>? {
        if (iso.length < 10) return null
        val y = iso.substring(0, 4).toIntOrNull() ?: return null
        val m = iso.substring(5, 7).toIntOrNull() ?: return null
        val d = iso.substring(8, 10).toIntOrNull() ?: return null
        return Triple(y, m, d)
    }

    private fun weekday(y: Int, m: Int, d: Int): Int {
        val t = intArrayOf(0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4)
        val yy = if (m < 3) y - 1 else y
        val w = (yy + yy / 4 - yy / 100 + yy / 400 + t[m - 1] + d) % 7
        return (w + 6) % 7
    }

    internal fun releaseDay(iso: String): String {
        val (y, m0, d0) = ymd(iso) ?: return ""
        var m = m0
        var d = d0
        if (m !in 1..12) return ""
        val hour = if (iso.length >= 13) iso.substring(11, 13).toIntOrNull() ?: 0 else 0
        if (hour + 3 >= 24) {
            val days = Fmt.daysInMonth(y, m)
            d += 1
            if (d > days) {
                d = 1
                m = m % 12 + 1
            }
        }
        return "$d ${Fmt.MONTHS[m - 1]}"
    }

    internal fun concertDate(iso: String): Triple<String, String, String>? {
        val (y, m, d) = ymd(iso) ?: return null
        if (m !in 1..12) return null
        return Triple(Fmt.MONTHS_SHORT[m - 1], d.toString(), Fmt.WEEKDAYS[weekday(y, m, d)])
    }

    private fun albumLcard(v: JsonElement): LCard? {
        val a = parseAlbum(v) ?: return null
        val explicit = v.asObj()?.get("contentWarning").asStr() == "explicit"
        return LCard(
            title = a.title,
            subtitle = a.artists,
            sub2 = if (a.kind == "single") "Сингл" else "",
            covers = listOfNotNull(a.cover),
            explicit = explicit,
            target = ApiTarget.album(a.id),
            kind = a.kind,
        )
    }

    private fun normalizeConcertImage(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val withPlaceholder = trimmed.replace("{size}", "%%")
        if (withPlaceholder.contains("get-afisha")) {
            val clean = withPlaceholder
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("//")
            return "https://${clean.replace("%%", "960x690_noncrop")}"
        }
        return if (withPlaceholder.startsWith("//")) "https:$withPlaceholder" else withPlaceholder
    }

    private fun concertCard(c: JsonElement): LCard {
        val inner = c.asObj()?.get("concert") ?: c
        val rating = strOf(inner, "contentRating")
        val p = c.asObj()?.get("minPrice") ?: inner.asObj()?.get("minPrice")
        val extra = if (p != null) {
            val v = p.asObj()?.get("value").asLong() ?: 0L
            if (v > 0L) "от ${Fmt.groupDigits(v)} ${strOf(p, "currencySymbol")}".trim() else ""
        } else {
            ""
        }
        val concertCover = listOfNotNull(
            uri(inner, "/cover/uri"),
            uri(c, "/cover/uri"),
            strOf(inner, "coverUri").takeIf { it.isNotEmpty() },
            uri(c, "/coverUri"),
            uri(inner, "/image/uri"),
            strOf(inner, "image").takeIf { it.isNotEmpty() },
            strOf(inner, "imageUrl").takeIf { it.isNotEmpty() },
            uri(inner, "/images/0/uri"),
            inner.pointer("/images/0").asStr(),
            uri(c, "/images/0/uri"),
            c.pointer("/images/0").asStr(),
        ).firstNotNullOfOrNull(::normalizeConcertImage)
        val artistAvatar = listOfNotNull(
            uri(inner, "/artist/cover/uri"),
            uri(c, "/artist/cover/uri"),
            inner.pointer("/artists/0/cover/uri").asStr(),
            c.pointer("/artists/0/cover/uri").asStr(),
            uri(inner, "/artist/ogImage"),
            uri(c, "/artist/ogImage"),
            inner.pointer("/artists/0/ogImage").asStr(),
            c.pointer("/artists/0/ogImage").asStr(),
        ).firstNotNullOfOrNull(::normalizeConcertImage)
        val covers = listOfNotNull(concertCover, artistAvatar).distinct()
        return LCard(
            title = strOf(inner, "concertTitle").ifEmpty { strOf(inner, "title") },
            subtitle = listOf("Концерт", rating).filter { it.isNotEmpty() }.joinToString(" • "),
            sub2 = strOf(inner, "city"),
            covers = covers,
            date = concertDate(strOf(inner, "datetime")),
            target = "concert:${strOf(inner, "id")}",
            extra = extra,
        )
    }

    private fun itemCard(it: JsonElement): LCard? {
        val d = it.asObj()?.get("data") ?: it
        return when (it.asObj()?.get("type").asStr() ?: "") {
            "album_item" -> merged(d, "album")?.let(::albumLcard)
            "non_music_album_item" -> merged(d, "album")?.let(::albumLcard)?.copy(
                likes = d.asObj()?.get("likesCount").asLong(),
                sub2 = "",
            )
            "liked_playlist_item", "playlist_item", "personal_playlist_item" -> {
                val p = merged(d, "playlist")?.let(::parsePlaylist) ?: return null
                LCard(
                    title = p.title,
                    subtitle = strOf(d, "description"),
                    likes = d.asObj()?.get("likesCount").asLong(),
                    covers = p.covers,
                    target = ApiTarget.playlist(p.uid, p.kind),
                )
            }
            "artist_item" -> {
                val a = d.asObj()?.get("artist")?.let(::parseArtist) ?: return null
                LCard(
                    title = a.name,
                    covers = listOfNotNull(a.cover),
                    round = true,
                    target = ApiTarget.artist(a.id),
                )
            }
            "mix_card_item", "mixes_grid_item", "mix_item" -> LCard(
                title = strOf(d, "title"),
                covers = d.asObj()?.get("covers").asArr().orEmpty().mapNotNull { c -> c.asObj()?.get("uri").asStr() },
                bg = hexColor(d.pointer("/covers/1/color")) ?: hexColor(d.pointer("/covers/0/color")),
                target = d.pointer("/action/weblink").asStr()?.let(::webTarget) ?: "",
            )
            "menu_item" -> {
                val link = d.pointer("/viewAllAction/weblink").asStr()
                    ?: d.pointer("/viewAllAction/deeplink").asStr()
                    ?: d.pointer("/action/weblink").asStr()
                    ?: d.pointer("/action/deeplink").asStr()
                    ?: return null
                LCard(title = strOf(d, "title"), target = webTarget(link))
            }
            "concert_item", "concert" -> {
                if (d.asObj()?.get("concert") == null && d.asObj()?.get("concertTitle") == null) return null
                concertCard(d)
            }
            "track_item" -> {
                val t = d.asObj()?.get("track")?.let(::parseTrack) ?: return null
                LCard(
                    title = t.title,
                    subtitle = t.artists,
                    covers = listOfNotNull(t.cover),
                    explicit = t.explicit,
                    target = t.albumId?.let(ApiTarget::album) ?: "",
                )
            }
            else -> if (d.asObj()?.get("concert") != null) concertCard(d) else customItemCard(d)
        }
    }

    private fun customItemCard(d: JsonElement): LCard? {
        val rawLink = d.pointer("/action/weblink").asStr()
            ?: d.pointer("/viewAllAction/weblink").asStr()
            ?: d.asObj()?.get("weblink").asStr()
            ?: d.asObj()?.get("url").asStr()
            ?: return null
        if (rawLink.isBlank()) return null
        val title = strOf(d, "title").ifEmpty { strOf(d, "name") }
        val subtitle = strOf(d, "subtitle").ifEmpty { strOf(d, "description") }
        val covers = listOfNotNull(
            uri(d, "/imageUrl"),
            uri(d, "/backgroundImageUrl"),
            uri(d, "/cover/uri"),
            uri(d, "/coverUri"),
            uri(d, "/image/uri"),
        ).distinct()
        if (title.isEmpty() && covers.isEmpty()) return null
        return LCard(
            title = title,
            subtitle = subtitle,
            covers = covers,
            bg = hexColor(d.pointer("/cover/color")) ?: hexColor(d.pointer("/backgroundColor")),
            target = webTarget(rawLink),
        )
    }

    private fun releaseLcard(r: JsonElement): LCard? {
        val al = r.asObj()?.get("album") ?: return null
        val a = parseAlbum(al) ?: return null
        val names = r.asObj()?.get("artists").asArr().orEmpty().mapNotNull { x -> x.asObj()?.get("name").asStr() }
        val kind = al.asObj()?.get("albumType").asStr() ?: al.asObj()?.get("type").asStr() ?: ""
        val date = releaseDay(strOf(r, "releaseDate"))
        return LCard(
            title = a.title,
            subtitle = names.joinToString(", "),
            sub2 = listOf(JsonParsers.albumKindWord(kind).lowercase(), date).filter { it.isNotEmpty() }.joinToString(" • "),
            covers = listOfNotNull(uri(r, "/cover/uri"), a.cover),
            explicit = al.asObj()?.get("contentWarning").asStr() == "explicit",
            bg = hexColor(al.pointer("/cover/color")) ?: hexColor(r.pointer("/cover/color")),
            bg2 = hexColor(r.pointer("/cover/color")),
            target = ApiTarget.album(a.id),
        )
    }

    private fun vibeCard(it: JsonElement): LCard = LCard(
        title = strOf(it, "title"),
        extra = strOf(it, "header"),
        covers = listOfNotNull(uri(it, "/backgroundImageUrl")),
        bg = hexColor(it.pointer("/colors/average")),
        fg = hexColor(it.pointer("/colors/waveText")),
        target = "station:${strOf(it, "stationId")}",
    )

    private fun tracksOf(v: JsonElement?): List<Track> =
        v.asArr().orEmpty().mapNotNull { t -> parseTrack(t.asObj()?.get("track") ?: t) }

    fun trend(p: String): Int = when (p) {
        "up" -> 2
        "down" -> 3
        "new" -> 4
        else -> 1
    }

    fun parseBlock(kind: String, v: JsonElement): LBlock {
        fun items(key: String): List<JsonElement> = v.asObj()?.get(key).asArr().orEmpty()
        val cards = mutableListOf<LCard>()
        val tabs = mutableListOf<Triple<String, String?, List<LCard>>>()
        val tracks = mutableListOf<Track>()
        val chart = mutableListOf<Pair<Int, Int>>()
        var playlist: com.yawave.app.network.model.Playlist? = null
        var cover: String? = null
        var target: String? = null
        var banner: Banner? = null

        when (kind) {
            "LIKES_AND_HISTORY" -> {
                v.asObj()?.get("favorites")?.let { f ->
                    val count = f.asObj()?.get("count").asLong() ?: 0L
                    val covers = listOfNotNull(uri(f, "/cover/uri")?.takeIf { it.isNotBlank() })
                    cards.add(
                        LCard(
                            title = strOf(f, "title"),
                            subtitle = Fmt.tracksWord(count),
                            covers = covers,
                            target = "likes",
                        ),
                    )
                }
                v.asObj()?.get("history")?.let { h ->
                    val sub = h.asObj()?.get("subtitleElements").asArr().orEmpty().mapNotNull { it.asStr() }
                    val covers = mutableListOf("")
                    h.asObj()?.get("trackCovers").asArr().orEmpty().mapNotNull { uri(it, "/uri") }.let(covers::addAll)
                    cards.add(
                        LCard(
                            title = strOf(h, "title"),
                            subtitle = sub.joinToString(", "),
                            covers = covers,
                            target = "history",
                        ),
                    )
                }
            }
            "ALBUM_PROMO", "SIMPLE_ALBUM_PROMO" -> {
                for (it in items("albumBanners")) {
                    val rawAlbum = it.asObj()?.get("album")?.let { a -> merged(it, "album") ?: a } ?: continue
                    val base = albumLcard(rawAlbum) ?: continue
                    cards.add(
                        base.copy(
                            covers = listOf(
                                uri(it, "/album/cover/uri") ?: uri(it, "/album/coverUri") ?: "",
                                uri(it, "/cover/uri") ?: "",
                            ),
                            bg = hexColor(it.pointer("/album/cover/color")) ?: hexColor(it.pointer("/cover/color")),
                        ),
                    )
                }
            }
            "SPECIAL" -> {
                val theme = v.asObj()?.get("lightTheme") ?: v.asObj()?.get("darkTheme") ?: v
                val rawWeblink = v.pointer("/action/weblink").asStr()
                val mappedTarget = rawWeblink?.let(::webTarget)?.takeIf { !it.startsWith("url:") }
                if (mappedTarget != null) {
                    target = mappedTarget
                }
                banner = Banner(
                    title = strOf(v, "title"),
                    subtitle = strOf(v, "subtitle"),
                    button = strOf(v, "buttonTitle"),
                    image = uri(theme, "/imageUrl") ?: uri(v, "/imageUrl") ?: uri(v, "/backgroundImageUrl"),
                    buttonBg = hexColor(theme.asObj()?.get("buttonColor")),
                    buttonFg = hexColor(theme.asObj()?.get("buttonTextColor")),
                    text = hexColor(theme.asObj()?.get("textColor")),
                    url = rawWeblink?.let(::webviewUrl) ?: "",
                    ad = v.asObj()?.get("advDisclaimer").asStr()?.isNotEmpty() == true,
                )
            }
            "SETS_BY_WAVES", "WAVES" -> {
                for (t in items("waves")) {
                    val tCards = t.asObj()?.get("items").asArr().orEmpty().map(::vibeCard)
                    tabs.add(Triple(strOf(t, "title"), null, tCards))
                }
            }
            "EDITORIAL_WAVES", "META_TAG_WAVE" -> {
                cards.addAll(items("items").map(::vibeCard))
            }
            "NEW_RELEASES", "EDITORIAL_NEW_RELEASES" -> {
                cards.addAll(items("newReleases").mapNotNull(::releaseLcard))
            }
            "IN_STYLE" -> {
                for (t in items("inStyleTabs")) {
                    val tCards = t.asObj()?.get("items").asArr().orEmpty()
                        .mapNotNull { it -> merged(it, "album")?.let(::albumLcard) }
                    tabs.add(Triple(strOf(t, "title"), uri(t, "/cover/uri"), tCards))
                }
            }
            "CONCERTS_PERSONAL", "CONCERTS_TOP", "VIEWED_CONCERTS", "CONCERTS_BIG", "CONCERTS_GRID" -> {
                cards.addAll(items("concerts").map(::concertCard))
                if (cards.isEmpty()) {
                    cards.addAll(items("items").mapNotNull(::itemCard))
                }
            }
            "SMART_OPEN_PLAYLIST", "OPEN_PLAYLIST", "NON_MUSIC_OPEN_PLAYLIST" -> {
                tracks.addAll(tracksOf(v.asObj()?.get("tracks")))
                cover = uri(v, "/cover/uri") ?: uri(v, "/playlist/cover/uri")
                v.asObj()?.get("playlist")?.let(::parsePlaylist)?.let { p ->
                    target = ApiTarget.playlist(p.uid, p.kind)
                }
            }
            "CHART_TRACKS" -> {
                playlist = v.asObj()?.get("chart")?.let(::parsePlaylist)
                for (t in v.pointer("/chart/tracks").asArr().orEmpty()) {
                    val tr = parseTrack(t.asObj()?.get("track") ?: t) ?: continue
                    val pos = t.pointer("/chart/position").asLong()?.toInt() ?: 0
                    val progress = t.pointer("/chart/progress").asStr() ?: "same"
                    tracks.add(tr)
                    chart.add(pos to trend(progress))
                }
                target = "chart"
            }
            "DONATIONS" -> {
                for (it in items("donations")) {
                    val d = it.asObj()?.get("data") ?: it
                    val a = d.asObj()?.get("artist")?.let(::parseArtist) ?: continue
                    cards.add(
                        LCard(
                            title = a.name,
                            subtitle = d.pointer("/goal/title").asStr() ?: "",
                            covers = listOfNotNull(a.cover),
                            round = true,
                            target = "url:${strOf(d, "tipUrl")}",
                        ),
                    )
                }
            }
            "NEUROMUSIC" -> {
                for (it in items("items")) {
                    cards.add(
                        LCard(
                            title = strOf(it, "title"),
                            bg = hexColor(it.pointer("/style/backgroundColor")),
                            fg = hexColor(it.pointer("/style/titleColor")),
                            target = "station:${strOf(it, "stationId")}",
                        ),
                    )
                }
            }
            "CHART_ALBUMS", "PODCASTS_CHART_ALBUMS" -> {
                for (it in items("items") + items("chartPositions")) {
                    val d = it.asObj()?.get("data") ?: it
                    val al = merged(d, "album") ?: continue
                    val base = albumLcard(al) ?: continue
                    val ch = d.asObj()?.get("chart") ?: d.asObj()?.get("chartPosition")
                    cards.add(
                        base.copy(
                            pos = ch?.asObj()?.get("position").asLong()?.toInt() ?: 0,
                            trend = trend(ch?.asObj()?.get("progress").asStr() ?: "same"),
                            likes = d.asObj()?.get("likesCount").asLong() ?: al.asObj()?.get("likesCount").asLong(),
                            sub2 = "",
                        ),
                    )
                }
            }
            "EDITORIAL_PROMOTIONS" -> {
                for (d in items("promotions")) {
                    cards.add(
                        LCard(
                            title = strOf(d, "title"),
                            subtitle = strOf(d, "subtitle"),
                            covers = listOfNotNull(uri(d, "/imageUrl")),
                            target = d.pointer("/action/weblink").asStr()?.let(::webTarget) ?: "",
                        ),
                    )
                }
            }
            "CONTINUE_LISTEN" -> {
                v.pointer("/lastPlayed/data")?.let { lp ->
                    val al = lp.asObj()?.get("album")
                    val t = lp.asObj()?.get("track")?.let(::parseTrack)
                    val left = lp.asObj()?.get("durationLeft").asLong() ?: 0L
                    val mins = (left + 59L) / 60L
                    cards.add(
                        LCard(
                            title = t?.title ?: "",
                            subtitle = "$mins минут",
                            covers = listOfNotNull(uri(al, "/cover/uri")),
                            bg = hexColor(al.pointer("/cover/derivedColors/average")),
                            target = al?.asObj()?.get("id")?.let(::s)?.let(ApiTarget::album) ?: "",
                            extra = "last",
                        ),
                    )
                }
                for ((key, bg) in listOf(
                    "bookshelf" to RgbColor(0x60, 0x35, 0x7e),
                    "newEpisodes" to RgbColor(0x91, 0x20, 0x61),
                )) {
                    val x = v.asObj()?.get(key) ?: continue
                    cards.add(
                        LCard(
                            title = strOf(x, "title").split(WHITESPACE_REGEX).filter { it.isNotEmpty() }.joinToString(" "),
                            covers = x.asObj()?.get("covers").asArr().orEmpty().mapNotNull { uri(it, "/uri") },
                            bg = bg,
                            target = x.pointer("/action/weblink").asStr()?.let(::webTarget) ?: "",
                        ),
                    )
                }
            }
            "NON_MUSIC_CATEGORY" -> {
                cards.addAll(items("items").take(100).mapNotNull(::itemCard))
            }
            else -> {
                cards.addAll(items("items").mapNotNull(::itemCard))
                if (cards.isEmpty()) {
                    for (key in listOf("promotions", "banners", "cards", "stories")) {
                        val arr = items(key)
                        if (arr.isNotEmpty()) {
                            cards.addAll(arr.mapNotNull { el -> itemCard(el) ?: customItemCard(el.asObj()?.get("data") ?: el) })
                            if (cards.isNotEmpty()) break
                        }
                    }
                }
                if (cards.isEmpty() && tracks.isEmpty()) {
                    val rawWeblink = v.pointer("/action/weblink").asStr()
                        ?: v.pointer("/viewAllAction/weblink").asStr()
                        ?: v.asObj()?.get("weblink").asStr()
                        ?: v.asObj()?.get("url").asStr()
                    val titleText = strOf(v, "title")
                    val subtitleText = strOf(v, "subtitle").ifEmpty { strOf(v, "description") }
                    val buttonText = strOf(v, "buttonTitle")
                    val theme = v.asObj()?.get("lightTheme") ?: v.asObj()?.get("darkTheme") ?: v
                    val img = uri(theme, "/imageUrl") ?: uri(v, "/imageUrl") ?: uri(v, "/backgroundImageUrl") ?: uri(v, "/cover/uri")
                    if (!rawWeblink.isNullOrBlank() && (titleText.isNotEmpty() || img != null || buttonText.isNotEmpty())) {
                        val mapped = webTarget(rawWeblink)
                        if (!mapped.startsWith("url:")) {
                            target = mapped
                        }
                        banner = Banner(
                            title = titleText,
                            subtitle = subtitleText,
                            button = buttonText,
                            image = img,
                            buttonBg = hexColor(theme.asObj()?.get("buttonColor")),
                            buttonFg = hexColor(theme.asObj()?.get("buttonTextColor")),
                            text = hexColor(theme.asObj()?.get("textColor")),
                            url = webviewUrl(rawWeblink),
                            ad = v.asObj()?.get("advDisclaimer").asStr()?.isNotEmpty() == true,
                        )
                    }
                }
            }
        }

        return LBlock(
            cards = cards,
            tabs = tabs,
            tracks = tracks,
            chart = chart,
            playlist = playlist,
            cover = cover,
            target = target,
            banner = banner,
        )
    }

    /** Resolve a block link or external Yandex Music URL into an internal target or web URL. */
    fun webTarget(link: String): String {
        val raw = link.trim()
        if (raw.isEmpty()) return ""

        // Handle yandexmusic:// deep link scheme
        if (raw.startsWith("yandexmusic://", ignoreCase = true)) {
            val rest = raw.substring("yandexmusic://".length).trimStart('/')
            if (rest.isEmpty()) return "trends"
            return webTarget("/$rest")
        }

        val withoutScheme = when {
            raw.startsWith("https://", ignoreCase = true) -> raw.substring(8)
            raw.startsWith("http://", ignoreCase = true) -> raw.substring(7)
            raw.startsWith("music.yandex.", ignoreCase = true) ||
                raw.startsWith("www.music.yandex.", ignoreCase = true) ||
                raw.startsWith("m.music.yandex.", ignoreCase = true) -> raw
            else -> null
        }
        val site = withoutScheme
            ?.removePrefix("www.")
            ?.removePrefix("m.")
        if (site != null && site.startsWith("music.yandex.", ignoreCase = true)) {
            val afterPrefix = site.substring("music.yandex.".length)
            val slash = afterPrefix.indexOf('/')
            val zone = if (slash > 0) afterPrefix.substring(0, slash).lowercase() else afterPrefix.substringBefore('?').substringBefore('#').lowercase()
            if (zone in setOf("ru", "com", "by", "kz", "uz", "net")) {
                val path = if (slash > 0) afterPrefix.substring(slash) else "/"
                return webTarget(path)
            }
        }

        fun q(name: String): String? {
            val query = raw.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
            if (query.isEmpty()) return null
            return query.split('&').firstNotNullOfOrNull { p ->
                if (p.startsWith("$name=")) p.removePrefix("$name=").takeIf { it.isNotEmpty() } else null
            }
        }

        val cleanPath = raw.substringBefore('?').substringBefore('#').trimEnd('/')
        val lowerPath = cleanPath.lowercase()

        // /webview?url=... — if the inner URL is a Yandex Music link, resolve it in-app!
        if (lowerPath == "/webview" || lowerPath.startsWith("/webview/")) {
            val inner = webviewUrl(raw)
            val innerLower = inner.lowercase()
            if (innerLower.contains("music.yandex.") || innerLower.startsWith("yandexmusic://")) {
                val resolved = webTarget(inner)
                if (!resolved.startsWith("url:")) return resolved
            }
            return "url:$inner"
        }

        // Tracks: /track/<id> or /album/<albumId>/track/<trackId>
        if (lowerPath.startsWith("/track/")) {
            val id = cleanPath.substring("/track/".length).substringBefore('/')
            if (id.isNotEmpty()) return "track:$id"
        }
        if (lowerPath == "/track") {
            val id = q("trackId") ?: q("id")
            if (!id.isNullOrEmpty()) return "track:$id"
        }
        if (lowerPath.startsWith("/album/")) {
            val segs = cleanPath.removePrefix("/album/").split('/').filter { it.isNotEmpty() }
            if (segs.size >= 3 && segs[1].equals("track", ignoreCase = true) && segs[2].isNotEmpty()) {
                return "track:${segs[2]}"
            }
            if (segs.isNotEmpty()) return ApiTarget.album(segs[0])
        }
        if (lowerPath == "/album") {
            val trackId = q("trackId")
            if (!trackId.isNullOrEmpty()) return "track:$trackId"
            val id = q("albumId") ?: q("id")
            if (!id.isNullOrEmpty()) return ApiTarget.album(id)
        }

        // Playlists: /users/<uid>/playlists/<kind>, /playlists/<uuid>, /playlist/<uuid>, /playlist/<uid>/<kind>
        if (lowerPath.startsWith("/users/")) {
            val parts = cleanPath.substring("/users/".length).split('/').filter { it.isNotEmpty() }
            if (parts.size >= 3 && parts[1].equals("playlists", ignoreCase = true) && parts[0].isNotEmpty() && parts[2].isNotEmpty()) {
                return ApiTarget.playlist(parts[0], parts[2])
            }
            if (parts.size >= 2 && parts[1].equals("likes", ignoreCase = true)) {
                return "likes"
            }
        }
        if (lowerPath.startsWith("/playlists/") || lowerPath.startsWith("/playlist/")) {
            val rest = if (lowerPath.startsWith("/playlists/")) {
                cleanPath.substring("/playlists/".length)
            } else {
                cleanPath.substring("/playlist/".length)
            }
            val segs = rest.split('/').filter { it.isNotEmpty() }
            if (segs.size >= 2 && segs[0].isNotEmpty() && segs[1].isNotEmpty()) {
                return ApiTarget.playlist(segs[0], segs[1])
            }
            if (segs.size == 1 && segs[0].isNotEmpty()) {
                return "playlist-uuid:${segs[0]}"
            }
        }
        if (lowerPath == "/playlist" || lowerPath == "/playlists") {
            val uuid = q("playlistUuid") ?: q("uuid") ?: q("id")
            if (!uuid.isNullOrEmpty()) return "playlist-uuid:$uuid"
            val owner = q("owner") ?: q("uid")
            val kind = q("kinds") ?: q("kind")
            if (!owner.isNullOrEmpty() && !kind.isNullOrEmpty()) return ApiTarget.playlist(owner, kind)
        }

        // Artists: /artist/<id>, /artist/<id>/tracks, /artist/<id>/familiar
        if (lowerPath.startsWith("/artist/")) {
            val segs = cleanPath.substring("/artist/".length).split('/').filter { it.isNotEmpty() }
            if (segs.isNotEmpty()) {
                val id = segs[0]
                return when (segs.getOrNull(1)?.lowercase()) {
                    "tracks" -> "artist-tracks:$id"
                    "familiar" -> "artist-familiar:$id"
                    else -> ApiTarget.artist(id)
                }
            }
        }
        if (lowerPath == "/artist") {
            val id = q("artistId") ?: q("id")
            if (!id.isNullOrEmpty()) return ApiTarget.artist(id)
        }

        // Core sections & landings
        when (lowerPath) {
            "", "/", "/home", "/main", "/trends" -> return "trends"
            "/wave", "/radio", "/my-wave" -> return "wave"
            "/search", "/search/history" -> return "search"
            "/settings" -> return "settings"
            "/offline" -> return "offline"
            "/concerts" -> return "concerts"
            "/non-music", "/non_music" -> return "nonmusic"
            "/music-history", "/history" -> return "history"
            "/collection", "/mymusic" -> return "collection"
            "/mymusic/favorite_tracks", "/collection/likes", "/likes" -> return "likes"
            "/collection/dislikes", "/dislikes" -> return "dislikes"
            "/collection/artists" -> return "artists"
            "/collection/clips" -> return "liked-clips"
            "/collection/albums" -> return "collection-section:albums-liked-and-albums-presaved"
            "/collection/playlists" -> return "collection-section:playlists-liked-and-playlists-created"
            "/chart", "/chart/tracks" -> return "chart"
            "/non-music/bookshelf", "/collection/shelf" -> return "shelf"
            "/non-music/bookshelf/new-episodes" -> return "new-episodes"
            "/mixes" -> return "landing:mixes"
            "/new-releases",
            "/new_releases",
            "/editorial-new-releases",
            "/editorial_new_releases",
            "/landing/new-releases",
            "/landing/new_releases",
            "/landing/editorial-new-releases",
            "/landing/editorial_new_releases", -> return "new-releases"
            else -> {
                if (lowerPath.startsWith("/chart/")) {
                    return "chart"
                }
                if (
                    lowerPath.endsWith("/new-releases") ||
                    lowerPath.endsWith("/new_releases") ||
                    lowerPath.contains("/new-releases/") ||
                    lowerPath.contains("/new_releases/") ||
                    lowerPath.contains("editorial-new-releases") ||
                    lowerPath.contains("editorial_new_releases") ||
                    lowerPath.contains("new-releases") ||
                    lowerPath.contains("new_releases")
                ) {
                    return "new-releases"
                }
                if (cleanPath.startsWith("/non-music/category/") && cleanPath.endsWith("/albums")) {
                    val id = cleanPath.removePrefix("/non-music/category/").removeSuffix("/albums")
                    if (id.isNotEmpty() && !id.contains('/')) {
                        return "nm-category:$id"
                    }
                }
                if (lowerPath.startsWith("/non-music/category/")) {
                    val id = cleanPath.substring("/non-music/category/".length).substringBefore('/')
                    if (id.isNotEmpty()) return "nm-category:$id"
                }
                if (lowerPath.startsWith("/radio/") || lowerPath.startsWith("/station/")) {
                    val segs = cleanPath.split('/').filter { it.isNotEmpty() }.drop(1)
                    if (segs.size >= 2) return "station:${segs[0]}:${segs[1]}"
                    if (segs.size == 1) return "station:${segs[0]}"
                }
                if (lowerPath == "/entities" || lowerPath.startsWith("/block/")) {
                    val blockId = if (lowerPath.startsWith("/block/")) {
                        cleanPath.substring("/block/".length).substringBefore('/')
                    } else {
                        q("blockId") ?: q("id")
                    }
                    if (!blockId.isNullOrEmpty()) {
                        if (blockId.contains("new-release", ignoreCase = true) || blockId.contains("new_release", ignoreCase = true)) {
                            return "new-releases"
                        }
                        return "block-entities:$blockId"
                    }
                }
            }
        }

        if (lowerPath.startsWith("/post/")) {
            val id = cleanPath.substring("/post/".length).substringBefore('/')
            if (id.isNotEmpty()) return "post:$id"
        }
        for ((prefix, kind) in listOf(
            "/tag/" to "tag",
            "/metatag/" to "tag",
            "/genre/" to "tag",
            "/landing/" to "landing",
            "/mixes/" to "tag",
        )) {
            if (lowerPath.startsWith(prefix)) {
                val id = cleanPath.substring(prefix.length).substringBefore('/')
                if (id.isNotEmpty()) return "$kind:$id"
            }
        }
        if (raw.startsWith('/')) {
            return "url:https://music.yandex.ru$raw"
        }
        return "url:$raw"
    }

    /** Extract the target URL from a `/webview?url=...` path. */
    fun webviewUrl(link: String): String {
        val enc = link.split('?', '&').firstNotNullOfOrNull { p ->
            if (p.startsWith("url=")) p.removePrefix("url=") else null
        } ?: return if (link.startsWith('/')) "https://music.yandex.ru$link" else link

        val bytes = enc.encodeToByteArray()
        val out = ByteArray(bytes.size)
        var outLen = 0
        fun hex(b: Byte): Int {
            val c = b.toInt() and 0xff
            return when (c) {
                in '0'.code..'9'.code -> c - '0'.code
                in 'a'.code..'f'.code -> c - 'a'.code + 10
                in 'A'.code..'F'.code -> c - 'A'.code + 10
                else -> -1
            }
        }
        var i = 0
        while (i < bytes.size) {
            if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) {
                val hi = hex(bytes[i + 1])
                val lo = hex(bytes[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out[outLen++] = ((hi shl 4) or lo).toByte()
                    i += 3
                    continue
                }
            }
            out[outLen++] = if (bytes[i] == '+'.code.toByte()) ' '.code.toByte() else bytes[i]
            i += 1
        }
        return out.copyOf(outLen).decodeToString()
    }
}
