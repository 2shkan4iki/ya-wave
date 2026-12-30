package com.yawave.app.network

import com.yawave.app.network.model.Album
import com.yawave.app.network.model.AlbumAbout
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.Batch
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Mood
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.PlaylistSlot
import com.yawave.app.network.model.RadioStation
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.TopArtist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.VibeRoom
import com.yawave.app.network.model.WAVE_SHADOWBAN_ERR
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * JSON parsers for Yandex Music API responses.
 */
object JsonParsers {

    // ---------- JSON helpers ----------

    fun JsonElement?.asObj(): JsonObject? = this as? JsonObject

    fun JsonElement?.asArr(): JsonArray? = this as? JsonArray

    fun JsonElement?.asPrim(): JsonPrimitive? = this as? JsonPrimitive

    fun JsonElement?.asStr(): String? {
        val p = this as? JsonPrimitive ?: return null
        return if (p.isString) p.content else null
    }

    /** Read a JSON primitive as a string. */
    fun s(v: JsonElement?): String? {
        val p = v as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return p.content
        if (p.booleanOrNull != null) return null
        return p.contentOrNull
    }

    fun strOf(v: JsonElement?, key: String): String = s(v.asObj()?.get(key)) ?: ""

    fun JsonElement?.asLong(): Long? = (this as? JsonPrimitive)?.longOrNull

    fun JsonElement?.asDouble(): Double? = (this as? JsonPrimitive)?.doubleOrNull

    fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

    /** Traverse a JSON element using a JSON Pointer path. */
    fun JsonElement?.pointer(path: String): JsonElement? {
        if (this == null || path.isEmpty()) return this
        val parts = path.removePrefix("/").split('/')
        var cur: JsonElement = this
        for (raw in parts) {
            val token = raw.replace("~1", "/").replace("~0", "~")
            cur = when (cur) {
                is JsonObject -> cur[token] ?: return null
                is JsonArray -> {
                    val idx = token.toIntOrNull() ?: return null
                    cur.getOrNull(idx) ?: return null
                }
                else -> return null
            }
        }
        return cur
    }

    fun hexColor(v: JsonElement?): RgbColor? {
        val h = v.asStr()?.removePrefix("#") ?: return null
        if (h.length != 6) return null
        val n = h.toIntOrNull(16) ?: return null
        return RgbColor((n ushr 16) and 0xff, (n ushr 8) and 0xff, n and 0xff)
    }

    // ---------- Text & LRC ----------

    fun parseCredits(v: JsonElement): List<Pair<String, String>> =
        v.asObj()?.get("credits").asArr().orEmpty().mapNotNull { c ->
            val title = c.asObj()?.get("title").asStr()?.trim() ?: return@mapNotNull null
            val value = c.asObj()?.get("value").asStr()?.trim() ?: return@mapNotNull null
            if (title.isNotEmpty() && value.isNotEmpty()) title to value else null
        }

    private val BLOCK_TAGS = setOf("br", "p", "div", "li")

    fun plainText(html: String): String {
        val out = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val open = html.indexOf('<', i)
            if (open < 0) {
                out.append(html, i, html.length)
                break
            }
            out.append(html, i, open)
            val close = html.indexOf('>', open)
            if (close < 0) {
                out.append(html, open, html.length)
                break
            }
            val tag = html.substring(open + 1, close).trimStart('/').lowercase()
            val name = tag.takeWhile { !it.isWhitespace() && it != '/' }
            if (name in BLOCK_TAGS && out.isNotEmpty() && out.last() != '\n') {
                out.append('\n')
            }
            i = close + 1
        }
        val decoded = out.toString()
            .replace("&nbsp;", "\u00a0")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        return decoded.lines().joinToString("\n") { it.trimEnd() }.trim()
    }

    fun parseLrc(text: String): List<SyncLine> {
        fun parseTimestamp(inside: String): Float? {
            val colon = inside.indexOf(':')
            if (colon < 0) return null
            val mStr = inside.substring(0, colon)
            val secStr = inside.substring(colon + 1)
            val m = if (mStr.isEmpty()) 0f else mStr.toFloatOrNull() ?: return null
            val sec = if (secStr.isEmpty()) 0f else secStr.toFloatOrNull() ?: return null
            return m * 60f + sec
        }
        val tagged = mutableListOf<Pair<Float, String>>()
        for (line in text.lines()) {
            var pos = 0
            while (pos < line.length && line[pos].isWhitespace()) pos++
            val stamps = mutableListOf<Float>()
            while (pos < line.length && line[pos] == '[') {
                val end = line.indexOf(']', pos + 1)
                if (end < 0) break
                val ts = parseTimestamp(line.substring(pos + 1, end)) ?: break
                stamps.add(ts)
                pos = end + 1
            }
            if (stamps.isEmpty()) continue
            val rest = line.substring(pos)
            for (ts in stamps) {
                tagged.add(ts to rest)
            }
        }
        tagged.sortBy { it.first }
        val out = mutableListOf<SyncLine>()
        for (i in tagged.indices) {
            val (from, rest) = tagged[i]
            if (rest.isEmpty()) continue
            val to = tagged.getOrNull(i + 1)?.first
            out.add(SyncLine(from = from, to = to, text = rest.trim()))
        }
        return out
    }

    fun isPlusLyricsStub(text: String): Boolean {
        val lines = text.lines().map { line ->
            var cur = line.trim()
            while (cur.startsWith('[')) {
                val end = cur.indexOf(']')
                if (end < 0) break
                cur = cur.substring(end + 1).trim()
            }
            cur.lowercase()
        }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines.size > 3) return false
        val joined = lines.joinToString(" ")
        return (joined.contains("подписк") && joined.contains("плюс") && joined.contains("текст")) ||
            (joined.contains("подключите подписку") && joined.contains("плюс")) ||
            (joined.contains("subscribe") && joined.contains("plus") && joined.contains("lyric"))
    }

    // ---------- Core entity parsers ----------

    private fun artistsOf(v: JsonElement): List<Named> =
        v.asObj()?.get("artists").asArr().orEmpty().mapNotNull(::named)

    private fun named(x: JsonElement): Named? {
        val obj = x.asObj() ?: return null
        val name = obj["name"].asStr() ?: return null
        val decArr = obj["decomposed"].asArr()
        val decomposed = if (decArr != null && decArr.size >= 2) {
            (0 until decArr.size - 1).mapNotNull { idx ->
                if (decArr[idx].asStr() != null) named(decArr[idx + 1]) else null
            }
        } else {
            emptyList()
        }
        return Named(
            id = s(obj["id"]) ?: "",
            name = name,
            cover = obj.pointer("/cover/uri").asStr(),
            cutout = obj.pointer("/cutoutCover/uri").asStr(),
            various = obj["various"].asBool() ?: false,
            decomposed = decomposed,
        )
    }

    private fun joinNames(list: List<Named>): String = list.joinToString(", ") { it.name }

    private fun moodOf(v: JsonElement): Mood? {
        val p = v.asObj()?.get("trackParameters").asObj() ?: return null
        val hue = p["hue"].asDouble()?.toFloat() ?: return null
        val energy = p["energy"].asDouble()?.toFloat() ?: 0.5f
        return Mood(hue = hue, energy = energy)
    }

    private fun parsePubDate(iso: String): String? {
        if (iso.length < 10) return null
        val candidate = iso.substring(0, 10)
        val parts = candidate.split('-')
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (y !in 1900..2200 || m !in 1..12 || d !in 1..31) return null
        return candidate
    }

    fun parseTrack(v: JsonElement): Track? = parseTrack(v, includeUnavailable = false)

    internal fun parseTrack(v: JsonElement, includeUnavailable: Boolean): Track? {
        val obj = v.asObj() ?: return null
        val id = s(obj["id"]) ?: return null
        val censorOv = FckCensorService.trackOverride(id)
        if (!includeUnavailable && obj["available"].asBool() == false && censorOv?.hasAudio != true) return null
        val title = censorOv?.title ?: obj["title"].asStr() ?: return null
        val album = obj["albums"].asArr()?.firstOrNull()
        val albumId = album?.let { s(it.asObj()?.get("id")) }
        val artistList = artistsOf(obj).ifEmpty { censorOv?.artists.orEmpty() }
        val li = obj["lyricsInfo"].asObj()
        val hasSyncLyrics = li?.get("hasAvailableSyncLyrics").asBool() ?: false
        val best = album?.asObj()?.get("bests").asArr()?.any { s(it) == id } ?: false

        return Track(
            playlistSlot = null,
            id = id,
            albumId = albumId,
            title = title,
            version = strOf(obj, "version"),
            artists = joinNames(artistList),
            artistList = artistList,
            durationMs = censorOv?.durationMs ?: obj["durationMs"].asLong() ?: 0L,
            cover = censorOv?.cover ?: obj["coverUri"].asStr(),
            cutout = obj.pointer("/cutoutCover/uri").asStr(),
            explicit = obj["contentWarning"].asStr() == "explicit" || (obj["explicit"].asBool() ?: false),
            lyrics = hasSyncLyrics,
            best = best,
            color = hexColor(obj.pointer("/derivedColors/average")),
            albumTitle = album?.let { strOf(it, "title") } ?: "",
            year = album?.asObj()?.get("year").asLong()?.toInt(),
            position = album?.pointer("/trackPosition/index").asLong()?.toInt(),
            batchId = "",
            mood = moodOf(obj),
            kind = strOf(obj, "type"),
            disk = null,
            pubDate = obj["pubDate"].asStr()?.let(::parsePubDate),
            rememberPosition = obj["rememberPosition"].asBool() ?: false,
            streamProgress = obj.pointer("/streamProgress/endPositionSec").asDouble()?.toFloat(),
            backgroundVideoUri = obj["backgroundVideoUri"].asStr()?.takeIf { it.isNotEmpty() },
            clipIds = obj["clipIds"].asArr().orEmpty().mapNotNull(::s),
            r128I = obj.pointer("/r128/i").asDouble()?.toFloat(),
            r128Tp = obj.pointer("/r128/tp").asDouble()?.toFloat(),
            fadeInStartSec = obj.pointer("/fade/inStart").asDouble()?.toFloat(),
            fadeInStopSec = obj.pointer("/fade/inStop").asDouble()?.toFloat(),
            fadeOutStartSec = obj.pointer("/fade/outStart").asDouble()?.toFloat(),
            fadeOutStopSec = obj.pointer("/fade/outStop").asDouble()?.toFloat(),
        )
    }

    fun playlistEntryTrack(item: JsonElement, track: Track, revision: Long?, index: Int): Track =
        track.copy(
            playlistSlot = revision?.let {
                PlaylistSlot(revision = it, index = index, album = s(item.asObj()?.get("albumId")))
            },
        )

    fun playlistRemoveIndex(list: JsonElement, track: Track): Int {
        val items = list.asObj()?.get("tracks").asArr() ?: error("нет списка треков")
        val slot = track.playlistSlot
        if (slot == null) {
            val idx = items.indexOfFirst { item ->
                (s(item.asObj()?.get("id")) ?: s(item.pointer("/track/id"))) == track.id
            }
            if (idx < 0) error("трека нет в плейлисте")
            return idx
        }
        if (list.asObj()?.get("revision").asLong() != slot.revision) {
            error("Плейлист изменился. Выберите трек ещё раз после обновления")
        }
        val item = items.getOrNull(slot.index) ?: error("трек уже отсутствует в плейлисте")
        val id = s(item.asObj()?.get("id")) ?: s(item.pointer("/track/id"))
        if (id != track.id || s(item.asObj()?.get("albumId")) != slot.album) {
            error("Запись плейлиста изменилась. Обновите список")
        }
        return slot.index
    }

    fun albumVolumes(v: JsonElement): List<Pair<Int?, List<Track>>> {
        val vols = v.asObj()?.get("volumes").asArr().orEmpty().mapNotNull { it.asArr() }
        val bests = v.asObj()?.get("bests").asArr().orEmpty().mapNotNull(::s).toSet()
        return vols.mapIndexed { k, vol ->
            val number = vol.firstOrNull()
                ?.pointer("/albums/0/trackPosition/volume")
                .asLong()?.toInt()
                ?: (k + 1)
            val tracks = vol.mapNotNull(::parseTrack).map { t ->
                if (t.id in bests) t.copy(best = true) else t
            }
            number to tracks
        }
    }

    fun flattenAlbumVolumes(vols: List<Pair<Int?, List<Track>>>): List<Track> {
        val multi = vols.size > 1
        val tracks = mutableListOf<Track>()
        vols.forEachIndexed { k, (diskNum, vol) ->
            val start = tracks.size
            tracks.addAll(vol)
            if (multi && start < tracks.size) {
                tracks[start] = tracks[start].copy(disk = diskNum ?: (k + 1))
            }
        }
        return tracks
    }

    fun albumTracks(v: JsonElement): List<Track> = flattenAlbumVolumes(albumVolumes(v))

    fun parseArtist(v: JsonElement): Artist? {
        val obj = v.asObj() ?: return null
        val id = s(obj["id"]) ?: return null
        val name = obj["name"].asStr() ?: return null
        return Artist(
            id = id,
            name = name,
            cover = obj.pointer("/cover/uri").asStr() ?: obj["ogImage"].asStr(),
            color = hexColor(obj.pointer("/derivedColors/average")),
            tracks = obj.pointer("/counts/tracks").asLong() ?: 0L,
            genres = obj["genres"].asArr().orEmpty().mapNotNull { it.asStr() },
            cutout = obj.pointer("/cutoutCover/uri").asStr(),
        )
    }

    fun radioList(v: JsonElement): List<RadioStation> {
        fun idOf(el: JsonElement?): String? {
            val o = el.asObj() ?: return null
            val type = o["type"].asStr() ?: return null
            val tag = o["tag"].asStr() ?: return null
            return "$type:$tag"
        }
        return v.asArr().orEmpty().mapNotNull { it ->
            val st = it.asObj()?.get("station").asObj() ?: return@mapNotNull null
            val id = idOf(st["id"]) ?: return@mapNotNull null
            RadioStation(
                id = id,
                name = strOf(st, "name"),
                icon = st.pointer("/icon/imageUrl").asStr(),
                color = hexColor(st.pointer("/icon/backgroundColor")),
                parent = idOf(st["parentId"]),
            )
        }
    }

    private fun labelId(v: JsonElement?): Long? {
        val str = v.asStr()
        val parsed = if (str != null) str.toLongOrNull() else v.asLong()
        return parsed?.takeIf { it > 0L }
    }

    fun parseAlbum(v: JsonElement): Album? {
        val obj = v.asObj() ?: return null
        val id = s(obj["id"]) ?: return null
        val albumOv = FckCensorService.albumOverride(id)
        val title = albumOv?.title ?: obj["title"].asStr() ?: return null
        val artistList = artistsOf(obj).ifEmpty { albumOv?.artists.orEmpty() }
        val year = obj["year"].asLong()?.toInt()
            ?: obj["releaseDate"].asStr()?.take(4)?.toIntOrNull()
            ?: albumOv?.year
        val kind = s(obj["type"]) ?: s(obj["albumType"]) ?: albumOv?.kind ?: ""
        val cover = albumOv?.cover ?: obj["coverUri"].asStr() ?: obj.pointer("/cover/uri").asStr()
        val explicit = obj["contentWarning"].asStr() == "explicit" || (obj["explicit"].asBool() ?: false)
        val typeStr = strOf(obj, "type")
        val about = if (typeStr == "podcast" || typeStr == "audiobook" || typeStr == "fairy-tale") {
            val labels = obj["labels"].asArr().orEmpty().mapNotNull { l ->
                val strName = l.asStr()
                if (strName != null) {
                    null to strName
                } else {
                    val lObj = l.asObj() ?: return@mapNotNull null
                    val name = lObj["name"].asStr() ?: return@mapNotNull null
                    labelId(lObj["id"]) to name
                }
            }
            AlbumAbout(
                description = plainText(strOf(obj, "description")),
                explicit = strOf(obj, "contentWarning") == "explicit",
                durationSec = obj["durationSec"].asLong() ?: 0L,
                labels = labels,
            )
        } else {
            null
        }
        return Album(
            id = id,
            title = title,
            artists = joinNames(artistList),
            year = year,
            kind = kind,
            cover = cover,
            likes = obj["likesCount"].asLong() ?: 0L,
            label = obj.pointer("/labels/0/name").asStr() ?: "",
            labelId = labelId(obj.pointer("/labels/0/id")),
            artistCover = obj.pointer("/artists/0/cover/uri").asStr(),
            artistList = artistList,
            about = about,
            explicit = explicit,
            color = hexColor(obj.pointer("/derivedColors/average")),
        )
    }

    fun parsePlaylist(v: JsonElement): Playlist? {
        val obj = v.asObj() ?: return null
        val owner = obj["owner"].asObj()
        val uid = s(obj["uid"]) ?: s(owner?.get("uid")) ?: return null
        val kind = s(obj["kind"]) ?: return null
        val cover = obj["cover"].asObj()
        val covers = mutableListOf<String>()
        if (cover != null) {
            val uri = cover["uri"].asStr()?.takeIf { it.isNotBlank() }
            if (uri != null) {
                covers.add(uri)
            } else if (kind != "3") {
                cover["itemsUri"].asArr()?.mapNotNull { it.asStr() }?.take(4)?.let { covers.addAll(it) }
            }
        }
        if (covers.isEmpty()) {
            obj["ogImage"].asStr()?.takeIf { it.isNotBlank() }?.let { covers.add(it) }
        }
        val ownerName = owner?.let { strOf(it, "name") }?.takeIf { it.isNotEmpty() }
            ?: owner?.let { strOf(it, "displayName") }?.takeIf { it.isNotEmpty() }
            ?: owner?.let { strOf(it, "fullName") }?.takeIf { it.isNotEmpty() }
            ?: owner?.let { strOf(it, "login") }
            ?: ""
        val login = owner?.let { strOf(it, "login") } ?: ""
        val genType = obj["generatedPlaylistType"]
        val generated = (genType != null && genType !is JsonNull) || login.startsWith("yamusic-")

        return Playlist(
            uid = uid,
            kind = kind,
            title = strOf(obj, "title"),
            owner = ownerName,
            covers = covers,
            description = strOf(obj, "description"),
            modified = strOf(obj, "modified"),
            color = hexColor(obj.pointer("/derivedColors/average")),
            likes = obj["likesCount"].asLong() ?: 0L,
            login = login,
            trackCount = obj["trackCount"].asLong() ?: 0L,
            generated = generated,
        )
    }

    fun isPromoUpgradeTitle(title: String): Boolean =
        title.trim().lowercase() == "промокод upgrade"

    /** A bounded array of signed Int32 words supplied by the offline recommender. */
    internal fun parseOfflineRecommenderWords(v: JsonElement?): List<Int>? {
        val words = v as? JsonArray ?: return null
        if (words.size > 1_048_576) return null
        return buildList(words.size) {
            for (word in words) {
                val primitive = word as? JsonPrimitive ?: return null
                if (primitive.isString) return null
                add(primitive.content.toIntOrNull() ?: return null)
            }
        }
    }

    fun parseBatch(v: JsonElement, session: String): Batch {
        val batchId = strOf(v, "batchId")
        val tracks = mutableListOf<Track>()
        val liked = mutableListOf<String>()
        var totalTracks = 0
        var promoTracks = 0
        for (it in v.asObj()?.get("sequence").asArr().orEmpty()) {
            val trackEl = it.asObj()?.get("track") ?: continue
            val parsed = parseTrack(trackEl) ?: continue
            totalTracks += 1
            if (isPromoUpgradeTitle(parsed.title)) {
                promoTracks += 1
                continue
            }
            val t = parsed.copy(batchId = batchId)
            if (it.asObj()?.get("liked").asBool() == true) {
                liked.add(t.id)
            }
            tracks.add(t)
        }
        if (tracks.isEmpty()) {
            if (totalTracks > 0 && promoTracks == totalTracks) {
                error(WAVE_SHADOWBAN_ERR)
            }
            error("волна вернула пустой список")
        }
        return Batch(
            tracks = tracks,
            liked = liked,
            batchId = batchId,
            session = session,
            offlineRecommenderData = parseOfflineRecommenderWords(v.asObj()?.get("offlineRecommenderData")),
        )
    }

    fun albumKindWord(kind: String): String = when (kind) {
        "single" -> "Сингл"
        "compilation" -> "Сборник"
        "podcast" -> "Подкаст"
        "audiobook" -> "Аудиокнига"
        else -> "Альбом"
    }

    private fun trackCount(n: Long): String = if (n > 0L) Fmt.tracksWord(n) else ""

    fun albumCard(a: Album): Card {
        val yearStr = a.year?.toString() ?: ""
        val kindWord = albumKindWord(a.kind)

        val year = when {
            kindWord == "Альбом" -> yearStr
            yearStr.isEmpty() -> kindWord
            else -> "$yearStr · $kindWord"
        }
        return Card(
            title = a.title,
            subtitle = a.artists,
            year = year,
            covers = listOfNotNull(a.cover),
            target = ApiTarget.album(a.id),
            kind = a.kind,
        )
    }

    fun playlistCard(p: Playlist): Card = Card(
        title = p.title,
        subtitle = p.owner,
        covers = p.covers,
        target = ApiTarget.playlist(p.uid, p.kind),
        lines = p.description to trackCount(p.trackCount),
    )

    fun artistCard(a: Artist, genreResolver: (List<String>) -> String = { "" }): Card = Card(
        title = a.name,
        covers = listOfNotNull(a.cover),
        round = true,
        target = ApiTarget.artist(a.id),
        lines = trackCount(a.tracks) to genreResolver(a.genres),
    )

    fun releaseCard(v: JsonElement): Card? {
        val rel = v.asObj()?.get("release") ?: return null
        val al = merged(rel, "album") ?: return null
        val a = parseAlbum(al) ?: return null
        val rawDate = strOf(rel, "releaseDate").ifEmpty { strOf(al, "releaseDate") }
        val dateText = Fmt.releaseDate(rawDate).ifEmpty { a.year?.toString().orEmpty() }
        val meta = listOf(dateText, albumKindWord(a.kind)).filter { it.isNotEmpty() }
        return Card(
            title = a.title,
            subtitle = a.artists,
            year = meta.joinToString(" · "),
            covers = listOfNotNull(a.cover),
            target = ApiTarget.album(a.id),
            kind = a.kind,
        )
    }

    fun parsePin(v: JsonElement): Pin? {
        val d = v.asObj()?.get("data") ?: return null
        fun cover(p: String): String? = d.pointer(p).asStr()?.takeIf { it.isNotBlank() }
        return when (v.asObj()?.get("type").asStr()) {
            "album_item" -> Pin(
                title = strOf(d, "title"),
                subtitle = albumKindWord(strOf(d, "albumType")),
                cover = cover("/cover/uri"),
                round = false,
                target = ApiTarget.album(s(d.asObj()?.get("id")) ?: return null),
            )
            "playlist_item" -> Pin(
                title = strOf(d, "title"),
                subtitle = "Плейлист",
                cover = cover("/cover/uri"),
                round = false,
                target = ApiTarget.playlist(
                    s(d.asObj()?.get("uid")) ?: return null,
                    s(d.asObj()?.get("kind")) ?: return null,
                ),
            )
            "artist_item" -> Pin(
                title = strOf(d, "name"),
                subtitle = "Артист",
                cover = cover("/cover/uri"),
                round = true,
                target = ApiTarget.artist(s(d.asObj()?.get("id")) ?: return null),
            )
            "wave_item" -> {
                val stationId = strOf(d, "stationId")
                val title = strOf(d, "title")
                val header = strOf(d, "header")
                val isDuoWave = stationId.startsWith("multivibe:") ||
                    header.contains("на двоих", ignoreCase = true) ||
                    title.contains("на двоих", ignoreCase = true)
                Pin(
                    title = title,
                    subtitle = header,
                    cover = cover("/agent/cover/uri") ?: cover("/backgroundImageUrl"),
                    round = isDuoWave,
                    target = "station:$stationId",
                )
            }
            else -> null
        }
    }

    /** Parse landing card metadata where artists and release date sit alongside the entity. */
    fun merged(data: JsonElement, key: String): JsonElement? {
        val dataObj = data.asObj() ?: return null
        val base = dataObj[key] ?: return null
        val baseObj = base.asObj() ?: return base
        val mutable = baseObj.toMutableMap()
        for (k in listOf("artists", "releaseDate", "likesCount", "trackCount")) {
            if (!mutable.containsKey(k)) {
                dataObj[k]?.let { mutable[k] = it }
            }
        }
        return JsonObject(mutable)
    }

    fun parseCard(it: JsonElement): Card? {
        val d = it.asObj()?.get("data") ?: return null
        fun isExplicit(v: JsonElement): Boolean = v.asObj()?.get("contentWarning").asStr() == "explicit"
        return when (it.asObj()?.get("type").asStr()) {
            "album_item" -> {
                val v = merged(d, "album") ?: return null
                val a = parseAlbum(v) ?: return null
                Card(
                    title = a.title,
                    subtitle = a.artists,
                    year = a.year?.toString() ?: "",
                    covers = listOfNotNull(a.cover),
                    explicit = isExplicit(v),
                    target = ApiTarget.album(a.id),
                    kind = a.kind,
                )
            }
            "liked_playlist_item", "playlist_item" -> {
                val v = merged(d, "playlist") ?: return null
                val p = parsePlaylist(v) ?: return null
                Card(
                    title = p.title,
                    likes = d.asObj()?.get("likesCount").asLong(),
                    covers = p.covers,
                    target = ApiTarget.playlist(p.uid, p.kind),
                )
            }
            "artist_item" -> {
                val a = d.asObj()?.get("artist")?.let(::parseArtist) ?: return null
                Card(
                    title = a.name,
                    covers = listOfNotNull(a.cover),
                    round = true,
                    target = ApiTarget.artist(a.id),
                )
            }
            "track_item" -> {
                val t = d.asObj()?.get("track")?.let(::parseTrack) ?: return null
                Card(
                    title = t.title,
                    subtitle = t.artists,
                    covers = listOfNotNull(t.cover),
                    explicit = t.explicit,
                    target = if (t.albumId != null) "track:${t.id}:${t.albumId}" else "track:${t.id}",
                )
            }
            "mix_card_item" -> Card(
                title = strOf(d, "title"),
                covers = d.asObj()?.get("covers").asArr().orEmpty().mapNotNull { c -> c.asObj()?.get("uri").asStr() },
                target = d.pointer("/action/weblink").asStr()?.let(LandingParser::webTarget) ?: "",
            )
            else -> null
        }
    }

    fun cards(v: JsonElement): List<Card> =
        v.asObj()?.get("items").asArr().orEmpty().mapNotNull(::parseCard)

    fun <T> tabs(v: JsonElement, key: String, parser: (JsonElement) -> T?): List<Pair<String, List<T>>> =
        v.asObj()?.get("tabs").asArr().orEmpty().mapNotNull { t ->
            val items = t.asObj()?.get("items").asArr().orEmpty().mapNotNull { item ->
                val data = item.asObj()?.get("data") ?: return@mapNotNull null
                val m = merged(data, key) ?: return@mapNotNull null
                parser(m)
            }
            if (items.isEmpty()) null else strOf(t, "title") to items
        }

    fun parseTopArtist(v: JsonElement): TopArtist? {
        val artist = v.asObj()?.get("artist")?.let(::parseArtist) ?: return null
        return TopArtist(
            artist = artist,
            seconds = v.asObj()?.get("listenTimeSeconds").asLong() ?: 0L,
            position = v.pointer("/top/position").asLong()?.toInt() ?: 0,
            progress = v.pointer("/top/progress").asStr() ?: "same",
        )
    }

    fun parseVibeRoom(v: JsonElement): VibeRoom? {
        val seeds = v.pointer("/wave/seeds").asArr()?.mapNotNull { it.asStr() } ?: return null
        if (seeds.isEmpty()) return null
        val members = v.asObj()?.get("members").asArr().orEmpty()
        return VibeRoom(
            id = strOf(v, "id"),
            name = s(v.pointer("/wave/name")) ?: strOf(v, "name"),
            avatars = members.map { m -> s(m.pointer("/cover/uri")) },
            seeds = seeds,
        )
    }

    fun <T> results(v: JsonElement, key: String, parser: (JsonElement) -> T?): List<T> =
        v.pointer("/$key/results").asArr().orEmpty().mapNotNull(parser)

    fun experimentsOn(v: JsonElement): Set<String> =
        v.asObj()?.entries
            ?.filter { (_, e) -> e.asObj()?.get("group").asStr() == "on" }
            ?.map { it.key }
            ?.toSet()
            ?: emptySet()

    fun waveKey(seeds: List<String>): String =
        seeds.distinct().sorted().joinToString(",")

    fun parseLikedWaves(v: JsonElement): Set<String>? {
        val liked = v.pointer("/values/likedWaves/values/liked").asArr() ?: return null
        return liked.mapNotNull { w ->
            val arr = w.asObj()?.get("seeds").asArr() ?: return@mapNotNull null
            waveKey(arr.mapNotNull { it.asStr() })
        }.toSet()
    }
}
