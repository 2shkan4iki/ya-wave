package com.yawave.app.network

import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.network.JsonParsers.albumCard
import com.yawave.app.network.JsonParsers.albumVolumes
import com.yawave.app.network.JsonParsers.artistCard
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.cards
import com.yawave.app.network.JsonParsers.flattenAlbumVolumes
import com.yawave.app.network.JsonParsers.isPlusLyricsStub
import com.yawave.app.network.JsonParsers.parseAlbum
import com.yawave.app.network.JsonParsers.parseArtist
import com.yawave.app.network.JsonParsers.parseCredits
import com.yawave.app.network.JsonParsers.parseLrc
import com.yawave.app.network.JsonParsers.parsePlaylist
import com.yawave.app.network.JsonParsers.parseTrack
import com.yawave.app.network.JsonParsers.plainText
import com.yawave.app.network.JsonParsers.playlistCard
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.releaseCard
import com.yawave.app.network.JsonParsers.results
import com.yawave.app.network.JsonParsers.s
import com.yawave.app.network.JsonParsers.strOf
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.ArtistDonation
import com.yawave.app.network.model.ArtistFamiliarData
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.ArtistLink
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.SearchLanding
import com.yawave.app.network.model.SearchResult
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.TrackInfo
import com.yawave.app.network.model.hasMeaningfulContent
import com.yawave.app.network.model.hasMeaningfulSyncedLyrics
import com.yawave.app.network.model.isMeaningfulLyricLine
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Catalog endpoints: albums, artists, charts, search, lyrics, track details, and podcasts.
 */

fun YaMusicApi.genreNames(ids: List<String>): String {
    val all = genresMap
    if (all.isEmpty()) return ""
    return ids.mapNotNull { all[it] }.joinToString(", ")
}

private fun collectGenres(list: JsonElement?, out: MutableMap<String, String>) {
    for (g in list.asArr().orEmpty()) {
        val title = listOf(strOf(g, "fullTitle"), strOf(g, "title")).firstOrNull { it.isNotEmpty() } ?: ""
        out[strOf(g, "id")] = title
        collectGenres(g.asObj()?.get("subGenres"), out)
    }
}

internal suspend fun collectArtistTracks(
    maxPages: Int = 20,
    fetch: suspend (Int) -> JsonElement,
): List<Track> {
    val tracks = mutableListOf<Track>()
    var received = 0
    var previous: JsonArray? = null
    var page = 0
    while (page < maxPages) {
        val data = fetch(page)
        val items = data.asObj()?.get("tracks").asArr() ?: break
        if (items.isEmpty() || previous == items) break
        received += items.size
        tracks.addAll(items.mapNotNull(::parseTrack))
        val total = data.pointer("/pager/total").asLong()
        val done = if (total != null) received.toLong() >= total else items.size < 100
        if (done) break
        previous = items
        page += 1
    }
    return tracks
}

internal fun promotionCard(kind: String, item: JsonElement, genreResolver: (List<String>) -> String = { "" }): Card? {
    val obj = item.asObj()
    return when (kind) {
        "playlists" -> parsePlaylist(obj?.get("playlist") ?: item)?.let(::playlistCard)
        "albums" -> parseAlbum(obj?.get("album") ?: item)?.let(::albumCard)
        else -> parseArtist(obj?.get("artist") ?: item)?.let { artistCard(it, genreResolver) }
    }
}

/** Trailer for an artist, album, or playlist. */
suspend fun YaMusicApi.trailer(path: String): Result<Pair<String, List<Track>>> = runCatching {
    val v = getRaw("/$path/trailer")
    val t = v.asObj()?.get("trailer") ?: v
    val title = t.asObj()?.get("title").asStr() ?: "Трейлер"
    val tracks = t.asObj()?.get("tracks").asArr()?.mapNotNull(::parseTrack)
        ?: v.asObj()?.get("track")?.let(::parseTrack)?.let { listOf(it) }
        ?: emptyList()
    if (tracks.isEmpty()) error("трейлер недоступен")
    title to tracks
}

private fun parseChartTracks(v: JsonElement): List<ChartTrack> {
    val rawList = v.pointer("/chart/tracks").asArr()
        ?: v.asObj()?.get("tracks").asArr()
        ?: emptyList()
    return rawList.mapIndexedNotNull { idx, x ->
        val track = (x.asObj()?.get("track") ?: x).let(::parseTrack) ?: return@mapIndexedNotNull null
        ChartTrack(
            track = track,
            position = x.pointer("/chart/position").asLong()?.toInt() ?: (idx + 1),
            progress = x.pointer("/chart/progress").asStr() ?: "same",
        )
    }
}

suspend fun YaMusicApi.chartTracks(): Result<List<ChartTrack>> = runCatching {
    val fromLanding3 = runCatching { get("/landing3/chart") }.getOrNull()?.let(::parseChartTracks).orEmpty()
    if (fromLanding3.size > 15) return@runCatching fromLanding3
    val fromLandingBlock = runCatching { getRaw("/landing/block/chart") }.getOrNull()?.let(::parseChartTracks).orEmpty()
    listOf(fromLanding3, fromLandingBlock)
        .maxByOrNull { it.size }
        ?.takeIf { it.isNotEmpty() }
        ?: error("Не удалось загрузить чарт")
}

/** User search history returning tracks and entity cards. */
suspend fun YaMusicApi.searchHistory(uid: String): Result<Pair<List<Track>, List<Card>>> = runCatching {
    val v = get(
        "/users/$uid/search-history",
        listOf("supportedTypes" to "artist,album,track,playlist,wave,podcast,podcast_episode"),
    )
    val items = v.asArr() ?: v.asObj()?.get("items").asArr().orEmpty()
    val tracks = mutableListOf<Track>()
    val cards = mutableListOf<Card>()
    for (item in items) {
        val obj = item.asObj() ?: continue
        val type = obj["type"].asStr()?.lowercase() ?: continue
        when (type) {
            "track", "ugc_track", "podcast_episode" -> {
                val t = (obj["track"] ?: obj["data"] ?: item).let(::parseTrack) ?: continue
                tracks.add(t)
            }
            "artist" -> {
                val a = (obj["artist"] ?: obj["data"] ?: item).let(::parseArtist) ?: continue
                cards.add(artistCard(a, ::genreNames))
            }
            "album" -> {
                val a = (obj["album"] ?: obj["data"] ?: item).let(::parseAlbum) ?: continue
                cards.add(albumCard(a))
            }
            "podcast" -> {
                val a = (obj["podcast"] ?: obj["album"] ?: obj["data"] ?: item).let(::parseAlbum) ?: continue
                cards.add(albumCard(a))
            }
            "playlist" -> {
                val p = (obj["playlist"] ?: obj["data"] ?: item).let(::parsePlaylist) ?: continue
                cards.add(playlistCard(p))
            }
            "wave" -> {
                val w = obj["wave"] ?: obj["data"] ?: item
                val seeds = w.asObj()?.get("seeds").asArr().orEmpty().mapNotNull { it.asStr() }
                if (seeds.isNotEmpty()) {
                    cards.add(
                        Card(
                            title = strOf(w, "name").ifEmpty { strOf(w, "title") },
                            subtitle = strOf(w, "header"),
                            covers = listOfNotNull(
                                w.pointer("/agent/cover/uri").asStr()
                                    ?: w.asObj()?.get("coverUri").asStr(),
                            ),
                            round = true,
                            target = "wave:${seeds.joinToString(",")}",
                        ),
                    )
                }
            }
        }
    }
    tracks to cards
}

suspend fun YaMusicApi.searchLanding(): Result<SearchLanding> = runCatching {
    val sug = runCatching { getRaw("/search/suggestions/q2v") }.getOrDefault(JsonNull)
    val chart = runCatching { getRaw("/landing/block/chart") }.getOrDefault(JsonNull)
    val mixes = cards(runCatching { getRaw("/landing/block/mixes/mixes_music") }.getOrDefault(JsonNull))
    val missed = cards(runCatching { getRaw("/landing/block/editorial/compilation/foreign") }.getOrDefault(JsonNull))
    val newPlaylists = cards(runCatching { getRaw("/landing-blocks/new-playlists") }.getOrDefault(JsonNull))
    val history = cards(runCatching { getRaw("/landing-blocks/history") }.getOrDefault(JsonNull))
    SearchLanding(
        suggestions = sug.asObj()?.get("items").asArr().orEmpty().mapNotNull { it.asObj()?.get("query").asStr() },
        mixes = mixes,
        missed = missed,
        newPlaylists = newPlaylists,
        chart = parseChartTracks(chart),
        history = history,
    )
}

suspend fun YaMusicApi.artistFull(id: String): Result<ArtistFull> = runCatching {
    val info = getRaw("/artists/$id/info")
    val a = info.asObj()?.get("artist")?.let(::parseArtist) ?: error("нет данных об исполнителе")
    val tracks = runCatching { getRaw("/artists/$id/tracks") }.getOrDefault(JsonNull)
    val fam = runCatching {
        getRaw("/artists/$id/familiar-you/info?withWaveInfo=true&withCollectionInfo=true")
    }.getOrDefault(JsonNull)

    suspend fun block(b: String): List<Card> =
        cards(runCatching { getRaw("/artists/$id/blocks/$b") }.getOrDefault(JsonNull))

    fun byYear(list: List<Card>): List<Card> =
        list.sortedByDescending { c -> c.year.take(4).toIntOrNull() ?: 0 }

    val description = listOfNotNull(
        info.pointer("/artist/description/text").asStr(),
        info.pointer("/description/text").asStr(),
        info.pointer("/artist/description").asStr(),
        info.asObj()?.get("description").asStr(),
    ).firstOrNull { it.isNotEmpty() }?.let(::plainText).orEmpty()

    val links = (info.pointer("/artist/links").asArr() ?: info.asObj()?.get("links").asArr())
        .orEmpty()
        .map {
            ArtistLink(
                title = strOf(it, "title"),
                href = strOf(it, "href"),
                type = strOf(it, "type"),
                socialNetwork = strOf(it, "socialNetwork"),
            )
        }
        .filter { it.href.isNotBlank() }

    val rawDonations = (info.asObj()?.get("donations").asArr() ?: info.pointer("/artist/donations").asArr())
        .orEmpty()
        .ifEmpty {
            val fallback = runCatching { getRaw("/artists/$id/blocks/donations") }.getOrNull()
            (fallback?.asObj()?.get("donations").asArr() ?: fallback?.asObj()?.get("items").asArr()).orEmpty()
        }
    val donations = rawDonations.map { el ->
        val d = el.asObj()?.get("data") ?: el
        ArtistDonation(
            goal = d.pointer("/goal/title").asStr() ?: strOf(d, "goal").ifEmpty { strOf(d, "title") },
            tipUrl = strOf(d, "tipUrl").ifEmpty { strOf(d, "url").ifEmpty { strOf(d, "href") } },
        )
    }.filter { it.tipUrl.isNotBlank() }

    val bannerCovers = buildList {
        info.pointer("/artist/backgroundImageUrl").asStr()?.let(::add)
        info.asObj()?.get("backgroundImageUrl").asStr()?.let(::add)
        addAll(info.pointer("/artist/covers").asArr().orEmpty().mapNotNull { it.asObj()?.get("uri").asStr() ?: it.asStr() })
        addAll(info.asObj()?.get("covers").asArr().orEmpty().mapNotNull { it.asObj()?.get("uri").asStr() ?: it.asStr() })
    }.filter { it.isNotBlank() }.distinct()

    ArtistFull(
        id = a.id,
        name = a.name,
        cover = a.cover,
        color = a.color,
        listeners = info.pointer("/stats/lastMonthListeners").asLong(),
        popular = tracks.asObj()?.get("tracks").asArr().orEmpty().mapNotNull(::parseTrack).take(12),
        familiarTracks = (fam.pointer("/collection/trackCount").asLong() ?: 0L) +
            (fam.pointer("/wave/trackCount").asLong() ?: 0L),
        familiarAlbums = fam.pointer("/collection/albumCount").asLong() ?: 0L,
        studio = byYear(block("artist-studio-albums")),
        albums = byYear(block("artist-albums")),
        playlists = block("artist-playlists"),
        compilations = block("artist-compilations"),
        similar = block("similar-artists"),
        release = runCatching { getRaw("/artists/$id/blocks/artist-release") }.getOrNull()?.let(::releaseCard),
        description = description,
        links = links,
        donations = donations,
        bannerCovers = bannerCovers,
    )
}

/** Full landing block content, first page of 100 cards. */
suspend fun YaMusicApi.blockEntities(id: String): Result<List<Card>> = runCatching {
    cards(getRaw("/landing/block/$id/entities?page=0&pageSize=100"))
}

/** New album releases hydrated into catalog cards. */
suspend fun YaMusicApi.newReleases(): Result<List<Card>> = runCatching {
    val landing3Res = runCatching { get("/landing3/new-releases") }
    val landing3Json = landing3Res.getOrNull()
    val rawList = landing3Json?.asObj()?.get("newReleases").asArr()
        ?: landing3Json?.pointer("/result/newReleases").asArr()
        ?: emptyList()
    val ids = rawList.mapNotNull { el ->
        s(el) ?: s(el.asObj()?.get("id")) ?: s(el.pointer("/album/id"))
    }
    if (ids.isNotEmpty()) {
        val chunks = ids.chunked(100)
        val resultCards = if (chunks.size == 1) {
            val batch = get("/albums", listOf("album-ids" to chunks[0].joinToString(",")))
            batch.asArr().orEmpty().mapNotNull(::parseAlbum).map(::albumCard)
        } else {
            coroutineScope {
                val sem = Semaphore(requestConcurrencyLimit())
                chunks.map { chunk ->
                    async {
                        sem.withPermit {
                            if (protectionGuard.isBlocked(RequestClass.Catalog)) return@withPermit emptyList()
                            val batch = get("/albums", listOf("album-ids" to chunk.joinToString(",")))
                            batch.asArr().orEmpty().mapNotNull(::parseAlbum).map(::albumCard)
                        }
                    }
                }.awaitAll().flatten()
            }
        }
        if (resultCards.isNotEmpty()) return@runCatching resultCards
    }

    val fallbackRes = runCatching { getRaw("/landing/block/new-releases") }
    val fallbackJson = fallbackRes.getOrNull()
    if (fallbackJson != null) {
        val fromBlock = LandingParser.parseBlock("NEW_RELEASES", fallbackJson).cards.map { c ->
            Card(
                title = c.title,
                subtitle = c.subtitle,
                year = c.sub2,
                covers = c.covers.filter { it.isNotBlank() },
                round = c.round,
                explicit = c.explicit,
                target = c.target,
                kind = c.kind,
            )
        }
        if (fromBlock.isNotEmpty()) return@runCatching fromBlock
    }

    landing3Res.exceptionOrNull()?.let { if (fallbackRes.isFailure) throw it }
    fallbackRes.exceptionOrNull()?.let { throw it }
    emptyList()
}

/** Podcast subcategory title and albums. */
suspend fun YaMusicApi.nonmusicCategory(id: String): Result<Pair<String, List<Card>>> = runCatching {
    val v = getRaw("/non-music/category/$id/albums")
    val ids = v.asObj()?.get("albums").asArr().orEmpty().mapNotNull(::s)
    val chunks = ids.chunked(100)
    val resultCards = if (chunks.size <= 1) {
        chunks.flatMap { chunk ->
            val batch = get("/albums", listOf("album-ids" to chunk.joinToString(",")))
            batch.asArr().orEmpty().mapNotNull(::parseAlbum).map(::albumCard)
        }
    } else {
        coroutineScope {
            val sem = Semaphore(requestConcurrencyLimit())
            chunks.map { chunk ->
                async {
                    sem.withPermit {
                        if (protectionGuard.isBlocked(RequestClass.Catalog)) return@withPermit emptyList()
                        val batch = get("/albums", listOf("album-ids" to chunk.joinToString(",")))
                        batch.asArr().orEmpty().mapNotNull(::parseAlbum).map(::albumCard)
                    }
                }
            }.awaitAll().flatten()
        }
    }
    strOf(v, "title") to resultCards
}

/** User bookshelf with recently played and saved items. */
suspend fun YaMusicApi.bookshelf(): Result<List<Pair<String, List<Card>>>> = runCatching {
    coroutineScope {
        listOf("recently-played", "liked").map { part ->
            async {
                val v = getRaw("/non-music/bookshelf/$part")
                val list = v.asObj()?.get("entities").asArr().orEmpty()
                    .mapNotNull { e -> e.asObj()?.get("album")?.let(::parseAlbum) }
                    .map(::albumCard)
                strOf(v, "title") to list
            }
        }.awaitAll()
    }
}

/** New podcast episodes from the bookshelf. */
suspend fun YaMusicApi.newEpisodes(): Result<Pair<String, List<Track>>> = runCatching {
    val v = getRaw("/non-music/new-episodes")
    val tracks = v.asObj()?.get("blocks").asArr().orEmpty()
        .flatMap { b -> b.asObj()?.get("entities").asArr().orEmpty() }
        .mapNotNull { e -> e.asObj()?.get("track")?.let(::parseTrack) }
    strOf(v, "title") to tracks
}

/** Tag collection title and playlists. */
suspend fun YaMusicApi.tagPlaylists(id: String): Result<Pair<String, List<Card>>> = runCatching {
    val v = getRaw("/tags/$id/playlist-ids")
    val title = v.pointer("/tag/name").asStr() ?: ""
    val ids = v.asObj()?.get("ids").asArr().orEmpty().mapNotNull { x ->
        val uid = s(x.asObj()?.get("uid")) ?: return@mapNotNull null
        val kind = s(x.asObj()?.get("kind")) ?: return@mapNotNull null
        "$uid:$kind"
    }
    if (ids.isEmpty()) return@runCatching title to emptyList()
    val plResp = getRaw("/playlists?resumeStream=false&playlistIds=${ids.joinToString(",")}")
    val list = plResp.asObj()?.get("playlists").asArr().orEmpty().mapNotNull { x ->
        val p = parsePlaylist(x) ?: return@mapNotNull null
        playlistCard(p).copy(likes = x.asObj()?.get("likesCount").asLong())
    }
    title to list
}

/** Promotion post with title, description, and linked cards. */
suspend fun YaMusicApi.promotion(id: String): Result<Triple<String, String, List<Card>>> = runCatching {
    val v = getRaw("/feed/promotions/$id")
    val kind = strOf(v, "promotionType")
    val items = v.asObj()?.get(kind).asArr().orEmpty()
    val list = items.mapNotNull { item -> promotionCard(kind, item, ::genreNames) }
    Triple(strOf(v, "title"), strOf(v, "description"), list)
}

/** Artist albums by section: `discography-albums`, `direct-albums`, or `also-albums`. */
suspend fun YaMusicApi.artistAlbums(id: String, path: String): Result<List<Card>> = runCatching {
    val v = getRaw("/artists/$id/$path?page=0&page-size=200&sort-by=year")
    v.asObj()?.get("albums").asArr().orEmpty().mapNotNull(::parseAlbum).map(::albumCard)
}

suspend fun YaMusicApi.labelAlbums(id: String, limit: Int, byPopularity: Boolean): Result<List<Card>> = runCatching {
    val sort = if (byPopularity) "rating" else "year"
    val v = get(
        "/labels/$id/albums",
        listOf("page" to "0", "pageSize" to limit.toString(), "sortBy" to sort, "sortOrder" to "desc"),
    )
    v.asObj()?.get("albums").asArr().orEmpty().mapNotNull(::parseAlbum).map(::albumCard)
}

suspend fun YaMusicApi.labelArtists(id: String, limit: Int): Result<List<Card>> = runCatching {
    val v = get("/labels/$id/artists", listOf("page" to "0", "pageSize" to limit.toString()))
    v.asObj()?.get("artists").asArr().orEmpty().mapNotNull(::parseArtist).map { artistCard(it, ::genreNames) }
}

suspend fun YaMusicApi.similarArtists(id: String): Result<List<Card>> = runCatching {
    val v = getRaw("/artists/$id/similar")
    v.asObj()?.get("similarArtists").asArr().orEmpty().mapNotNull(::parseArtist).map { artistCard(it, ::genreNames) }
}

/** Similar tracks for a given track ID. */
suspend fun YaMusicApi.similarTracks(trackId: String): Result<List<Track>> = runCatching {
    val v = get("/tracks/$trackId/similar")
    v.asObj()?.get("similarTracks").asArr().orEmpty().mapNotNull(::parseTrack)
}

/** Artist brief info and monthly listener count. */
suspend fun YaMusicApi.artistBrief(
    id: String,
    requestClass: RequestClass = RequestClass.Catalog,
): Result<Pair<Artist, Long?>> = runCatching {
    val info = getRaw("/artists/$id/brief-info", requestClass = requestClass)
    val a = info.asObj()?.get("artist")?.let(::parseArtist) ?: error("нет данных об исполнителе")
    a to info.pointer("/stats/lastMonthListeners").asLong()
}.onFailure { err ->
    if (err is CancellationException) throw err
}

suspend fun YaMusicApi.tracks(
    ids: List<String>,
    includeUnavailable: Boolean = false,
): Result<List<Track>> = runCatching {
    if (FckCensorService.enabled) {
        runCatching { FckCensorService.ensureLoaded(client) }
    }
    val remoteIds = ids.filterNot { FckCensorService.isVirtualTrack(it) }
    val chunks = remoteIds.chunked(250)
    val out = if (chunks.size <= 1) {
        val list = mutableListOf<Track>()
        for (chunk in chunks) {
            val v = send(HttpMethod.Post, "/tracks", form = listOf("track-ids" to chunk.joinToString(",")))
            list.addAll(v.asArr().orEmpty().mapNotNull { parseTrack(it, includeUnavailable) })
        }
        list
    } else {
        coroutineScope {
            val sem = Semaphore(requestConcurrencyLimit())
            chunks.map { chunk ->
                async {
                    sem.withPermit {
                        if (protectionGuard.isBlocked(RequestClass.Catalog)) return@withPermit emptyList()
                        val v = send(HttpMethod.Post, "/tracks", form = listOf("track-ids" to chunk.joinToString(",")))
                        v.asArr().orEmpty().mapNotNull { parseTrack(it, includeUnavailable) }
                    }
                }
            }.awaitAll().flatten().toMutableList()
        }
    }
    val returnedIds = out.mapTo(HashSet()) { it.id }
    for (id in ids) {
        if (id !in returnedIds && returnedIds.add(id)) {
            FckCensorService.syntheticTrack(id)?.let { out.add(it) }
        }
    }
    out
}

suspend fun YaMusicApi.search(text: String, kind: String = "all"): Result<SearchResult> = runCatching {
    val v = get("/search", listOf("text" to text, "type" to kind, "page" to "0", "nocorrect" to "false"))
    SearchResult(
        tracks = results(v, "tracks", ::parseTrack),
        artists = results(v, "artists", ::parseArtist),
        albums = results(v, "albums", ::parseAlbum),
        playlists = results(v, "playlists", ::parsePlaylist),
        searchRequestId = strOf(v, "searchRequestId"),
    )
}

/** Send search click or playback feedback so the item is recorded in search history. */
suspend fun YaMusicApi.sendSearchFeedback(
    blockType: String,
    entityId: String,
    query: String,
    searchRequestId: String = "",
    clickType: String = "navigate",
    blockPosition: Int = 0,
    position: Int = 0,
    page: Int = 0,
): Result<Unit> = runCatching {
    val nowIso = ApiCrypto.isoNow()
    val body = buildJsonObject {
        put("blockType", blockType)
        put("entityId", entityId)
        put("timestamp", nowIso)
        put("blockPosition", blockPosition)
        put("position", position)
        if (searchRequestId.isNotBlank()) put("searchRequestId", searchRequestId)
        put("query", query)
        put("page", page)
        put("clickType", clickType)
        put("clientNow", nowIso)
        put("searchType", "all")
    }
    send(HttpMethod.Post, "/search/feedback", jsonBody = body).let {}
}

/** Search suggestions with best match and query completions. */
suspend fun YaMusicApi.searchSuggest(part: String): Result<Pair<Card?, List<String>>> = runCatching {
    val v = get("/search/suggest", listOf("part" to part))
    val best = v.asObj()?.get("best")?.asObj()?.let { b ->
        val item = b["result"] ?: return@let null
        when (b["type"].asStr()) {
            "artist" -> parseArtist(item)?.let { artistCard(it, ::genreNames).copy(subtitle = "исполнитель") }
            "album", "podcast" -> parseAlbum(item)?.let { albumCard(it).copy(subtitle = "альбом") }
            "playlist" -> parsePlaylist(item)?.let { playlistCard(it).copy(subtitle = "плейлист") }
            "track" -> parseTrack(item)?.let { t ->
                val aid = t.albumId ?: return@let null
                Card(
                    title = t.title,
                    subtitle = "трек",
                    covers = listOfNotNull(t.cover),
                    target = ApiTarget.album(aid),
                )
            }
            else -> null
        }
    }
    val texts = v.asObj()?.get("suggestions").asArr().orEmpty().mapNotNull { it.asStr() }
    best to texts
}

/** Genre display names, loaded once per session. */
suspend fun YaMusicApi.loadGenres(): Result<Unit> = runCatching {
    if (genresMap.isEmpty()) {
        val out = mutableMapOf<String, String>()
        collectGenres(get("/genres"), out)
        genresMap = out
    }
}

/** Familiar tracks for an artist: collection tracks followed by My Vibe history. */
suspend fun YaMusicApi.artistFamiliar(id: String): Result<List<Track>> = runCatching {
    val v = getRaw("/artists/$id/familiar-you?waveTracksLimit=100&collectionTracksLimit=100&collectionAlbumsLimit=20")
    val seen = mutableSetOf<String>()
    val out = mutableListOf<Track>()
    for (p in listOf("/collection/tracks", "/wave/tracks")) {
        for (x in v.pointer(p).asArr().orEmpty()) {
            val t = parseTrack(x.asObj()?.get("track") ?: x) ?: continue
            if (seen.add(t.id)) out.add(t)
        }
    }
    out
}

/** Detailed familiar-you data for an artist: collection tracks, collection albums, and My Vibe tracks. */
suspend fun YaMusicApi.artistFamiliarDetailed(id: String): Result<ArtistFamiliarData> = runCatching {
    val v = getRaw("/artists/$id/familiar-you?waveTracksLimit=100&collectionTracksLimit=100&collectionAlbumsLimit=20")
    val collectionTracks = v.pointer("/collection/tracks").asArr().orEmpty()
        .mapNotNull { x -> parseTrack(x.asObj()?.get("track") ?: x) }
        .distinctBy { it.id }
    val collectionAlbums = v.pointer("/collection/albums").asArr().orEmpty()
        .mapNotNull { x -> parseAlbum(x.asObj()?.get("album") ?: x) }
        .distinctBy { it.id }
    val waveTracks = v.pointer("/wave/tracks").asArr().orEmpty()
        .mapNotNull { x -> parseTrack(x.asObj()?.get("track") ?: x) }
        .distinctBy { it.id }
    ArtistFamiliarData(
        collectionTracks = collectionTracks,
        collectionAlbums = collectionAlbums,
        waveTracks = waveTracks,
    )
}

suspend fun YaMusicApi.artistTracks(id: String): Result<List<Track>> = runCatching {
    collectArtistTracks { page -> getRaw("/artists/$id/tracks?page=$page&page-size=100") }
}

suspend fun YaMusicApi.album(id: String): Result<Pair<Album, List<Track>>> = runCatching {
    if (FckCensorService.enabled) {
        runCatching { FckCensorService.ensureLoaded(client) }
    }
    val albumOv = FckCensorService.albumOverride(id)
    val remoteRes = if (albumOv?.virtual == true) {
        Result.failure(IllegalStateException("virtual album"))
    } else {
        runCatching { get("/albums/$id/with-tracks") }
    }
    val remoteJson = remoteRes.getOrNull()

    val baseAlbum = remoteJson?.let(::parseAlbum)
    val album = when {
        baseAlbum != null -> {
            val mergedArtists = baseAlbum.artistList.ifEmpty { albumOv?.artists.orEmpty() }
            baseAlbum.copy(
                title = albumOv?.title ?: baseAlbum.title,
                cover = albumOv?.cover ?: baseAlbum.cover,
                year = baseAlbum.year ?: albumOv?.year,
                kind = baseAlbum.kind.ifEmpty { albumOv?.kind ?: "" },
                artistList = mergedArtists,
                artists = baseAlbum.artists.ifEmpty { mergedArtists.joinToString(", ") { it.name } },
                artistCover = baseAlbum.artistCover ?: mergedArtists.firstOrNull()?.cover,
            )
        }
        albumOv != null && !albumOv.title.isNullOrBlank() -> Album(
            id = id,
            title = albumOv.title,
            artists = albumOv.artists.joinToString(", ") { it.name },
            year = albumOv.year,
            kind = albumOv.kind ?: "album",
            cover = albumOv.cover,
            artistCover = albumOv.artists.firstOrNull()?.cover,
            artistList = albumOv.artists,
        )
        else -> {
            remoteRes.exceptionOrNull()?.let { throw it }
            error("нет данных об альбоме")
        }
    }

    val baseVols = remoteJson?.let(::albumVolumes).orEmpty()
    if (albumOv == null || albumOv.volumes.isEmpty()) {
        return@runCatching album to flattenAlbumVolumes(baseVols)
    }

    val existingById = baseVols.flatMap { it.second }.associateBy { it.id }
    val overrideIds = albumOv.volumes.flatten().distinct()
    val missingIds = overrideIds.filter { tid ->
        tid !in existingById && FckCensorService.trackOverride(tid)?.virtual != true
    }
    val fetchedById = if (missingIds.isNotEmpty()) {
        runCatching { tracks(missingIds).getOrDefault(emptyList()) }
            .getOrDefault(emptyList())
            .associateBy { it.id }
    } else {
        emptyMap()
    }

    fun resolveTrack(tid: String, positionIndex: Int): Track? {
        val base = existingById[tid] ?: fetchedById[tid]
        val ov = FckCensorService.trackOverride(tid)
        if (base != null) {
            val artists = when {
                albumOv.replaceArtistsInAlbumVolumes && album.artistList.isNotEmpty() -> album.artistList
                base.artistList.isNotEmpty() -> base.artistList
                ov != null && ov.artists.isNotEmpty() -> ov.artists
                else -> album.artistList
            }
            return base.copy(
                albumId = base.albumId ?: album.id,
                albumTitle = base.albumTitle.ifEmpty { album.title },
                cover = base.cover ?: ov?.cover ?: album.cover,
                artistList = artists,
                artists = artists.joinToString(", ") { it.name }.ifEmpty { base.artists.ifEmpty { album.artists } },
                year = base.year ?: album.year,
                position = base.position ?: (positionIndex + 1),
            )
        }
        if (ov == null || (ov.title.isNullOrBlank() && !ov.hasAudio)) return null
        val artists = when {
            albumOv.replaceArtistsInAlbumVolumes && album.artistList.isNotEmpty() -> album.artistList
            ov.artists.isNotEmpty() -> ov.artists
            else -> album.artistList
        }
        return Track(
            id = tid,
            albumId = album.id,
            title = ov.title ?: tid,
            artists = artists.joinToString(", ") { it.name }.ifEmpty { album.artists },
            artistList = artists,
            durationMs = ov.durationMs ?: 0L,
            cover = ov.cover ?: album.cover,
            albumTitle = album.title,
            year = album.year,
            position = positionIndex + 1,
        )
    }

    val includedIds = HashSet<String>()
    val mergedVols = albumOv.volumes.mapIndexedNotNull { volIdx, volIds ->
        val resolved = volIds.mapIndexedNotNull { idx, tid ->
            resolveTrack(tid, idx)?.also { includedIds.add(it.id) }
        }
        if (resolved.isEmpty()) null else (volIdx + 1) to resolved
    }.toMutableList()

    // Preserve any extra tracks returned by Yandex that were not listed in the override volumes.
    val extras = baseVols.flatMap { it.second }.filter { it.id !in includedIds }
    if (extras.isNotEmpty()) {
        if (mergedVols.isEmpty()) {
            mergedVols.add(1 to extras)
        } else {
            val lastIdx = mergedVols.lastIndex
            val (diskNum, lastTracks) = mergedVols[lastIdx]
            mergedVols[lastIdx] = diskNum to (lastTracks + extras)
        }
    }

    album to flattenAlbumVolumes(mergedVols)
}

/** Resolve a clip `playerId` by clip ID. */
suspend fun YaMusicApi.clipPlayerId(clipId: String): Result<String?> = runCatching {
    val v = get("/clips", listOf("clip-ids" to clipId))
    v.asArr()?.firstOrNull()?.asObj()?.get("playerId").asStr()?.takeIf { it.isNotEmpty() }
}

/** Fetch track lyrics with LRCLIB fallback. */
suspend fun YaMusicApi.lyricsFor(
    track: Track,
    requestClass: RequestClass = RequestClass.Catalog,
): Result<Lyrics> = runCatching {
    if (!isConfirmedPlus) {
        return@runCatching lrclib.fetch(track.id, track.title, track.artists, track.albumTitle, track.durationMs)
            ?: Lyrics()
    }
    if (!lrclib.enabled) {
        return@runCatching lyrics(track.id, requestClass = requestClass).getOrThrow()
    }
    val yandex = lyrics(track.id, requestClass = requestClass)
    yandex.fold(
        onSuccess = { l ->
            if (l.hasMeaningfulSyncedLyrics()) {
                l
            } else {
                lrclib.fetch(track.id, track.title, track.artists, track.albumTitle, track.durationMs)
                    ?: if (l.hasMeaningfulContent()) l else Lyrics()
            }
        },
        onFailure = { err ->
            if (err is CancellationException || err is ApiProtectionException) throw err
            lrclib.fetch(track.id, track.title, track.artists, track.albumTitle, track.durationMs)
                ?: throw err
        },
    )
}.onFailure { err ->
    if (err is CancellationException) throw err
}

suspend fun YaMusicApi.lyrics(
    trackId: String,
    requestClass: RequestClass = RequestClass.Catalog,
): Result<Lyrics> = runCatching {
    val effectiveClient = clientHeader
    val ts = currentEpochSeconds().toString()
    val sg = ApiCrypto.signForClient("$trackId$ts", effectiveClient)
    val vResult = runCatching {
        get(
            "/tracks/$trackId/lyrics",
            listOf("format" to "LRC", "timeStamp" to ts, "sign" to sg),
            clientHeader = effectiveClient,
            requestClass = requestClass,
        )
    }
    val v = vResult.getOrElse { err ->
        if (err is CancellationException) throw err
        if (err.message?.startsWith("HTTP 404") == true) return@runCatching Lyrics()
        throw err
    }
    val url = v.asObj()?.get("downloadUrl").asStr() ?: error("нет ссылки на текст")
    val resp = client.get(url)
    if (!resp.status.isSuccess()) {
        error("текст: HTTP ${resp.status.value}")
    }
    val text = resp.bodyAsText()
    if (isPlusLyricsStub(text)) {
        return@runCatching Lyrics()
    }
    val writers = v.asObj()?.get("writers").asArr().orEmpty().mapNotNull { it.asStr() }.joinToString(", ")
    val source = v.pointer("/major/prettyName").asStr() ?: ""
    val synced = parseLrc(text)
    if (!synced.any { isMeaningfulLyricLine(it.text) }) {
        Lyrics()
    } else {
        Lyrics(synced = synced, writers = writers, source = source)
    }
}.onFailure { err ->
    if (err is CancellationException) throw err
}

/** Track recording credits. */
suspend fun YaMusicApi.trackCredits(id: String): Result<List<Pair<String, String>>> = runCatching {
    parseCredits(get("/tracks/$id/credits"))
}

/** Full track info including episode or chapter description and album. */
suspend fun YaMusicApi.trackFullInfo(id: String, albumId: String? = null): Result<TrackInfo> = runCatching {
    val path = if (albumId != null) "/tracks/$id:$albumId/full-info" else "/tracks/$id/full-info"
    val v = get(path)
    val t = v.asObj()?.get("track") ?: v
    val album = t.pointer("/albums/0")
    TrackInfo(
        shortDescription = strOf(t, "shortDescription"),
        albumId = album?.let { s(it.asObj()?.get("id")) },
        albumTitle = album?.let { strOf(it, "title") } ?: "",
    )
}

/** Plain-text episode supplement description. */
suspend fun YaMusicApi.trackSupplement(id: String): Result<String> = runCatching {
    val v = get("/tracks/$id/supplement")
    plainText(strOf(v, "description"))
}
