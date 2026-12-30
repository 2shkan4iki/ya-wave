package com.yawave.app.network

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.JsonParsers.albumCard
import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asBool
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.parseAlbum
import com.yawave.app.network.JsonParsers.parseArtist
import com.yawave.app.network.JsonParsers.parsePin
import com.yawave.app.network.JsonParsers.parsePlaylist
import com.yawave.app.network.JsonParsers.parseTopArtist
import com.yawave.app.network.JsonParsers.parseTrack
import com.yawave.app.network.JsonParsers.parseVibeRoom
import com.yawave.app.network.JsonParsers.playlistCard
import com.yawave.app.network.JsonParsers.playlistEntryTrack
import com.yawave.app.network.JsonParsers.playlistRemoveIndex
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.s
import com.yawave.app.network.JsonParsers.tabs
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.UploadResult
import com.yawave.app.network.model.UserCollection
import com.yawave.app.network.model.VibeRoom
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * User collection endpoints: likes, dislikes, playlists, rooms, and pins.
 */

internal fun extractLikesCover(playlistJson: JsonElement?): String? =
    playlistJson?.pointer("/cover/uri").asStr()?.takeIf { it.isNotBlank() }
        ?: playlistJson?.pointer("/playlist/cover/uri").asStr()?.takeIf { it.isNotBlank() }
        ?: playlistJson?.pointer("/summary/cover/uri").asStr()?.takeIf { it.isNotBlank() }
        ?: playlistJson?.asObj()?.get("ogImage").asStr()?.takeIf { it.isNotBlank() }

/** Cover image for the Liked playlist. */
suspend fun YaMusicApi.likesCover(uid: String): String? =
    runSuspendCatching { getRaw("/users/$uid/playlists/3?rich-tracks=false") }.getOrNull()?.let(::extractLikesCover)
        ?: runSuspendCatching { get("/users/$uid/playlists/3", listOf("rich-tracks" to "false")) }.getOrNull()?.let(::extractLikesCover)
        ?: runSuspendCatching { get("/users/$uid/playlists/3") }.getOrNull()?.let(::extractLikesCover)

suspend fun YaMusicApi.collectionLikes(limit: Int = 8): Result<Pair<Long, List<Track>>> = runSuspendCatching {
    val likes = getRaw("/landing-blocks/collection/playlist-with-likes?count=16")
    val count = likes.pointer("/summary/count").asLong() ?: 0L
    val tracks = likes.asObj()?.get("tracks").asArr().orEmpty().mapNotNull(::parseTrack).take(limit)
    count to tracks
}

/** Collection page sections with `count` items per tab. */
suspend fun YaMusicApi.collection(uid: String, count: Int = 8): Result<UserCollection> = runSuspendCatching {
    coroutineScope {
        val likesDef = async { collectionLikes(limit = 12) }
        val topDef = async { runSuspendCatching { getRaw("/personal/top/artists/month?count=5") }.getOrDefault(JsonNull) }
        val plsDef = async {
            runSuspendCatching {
                getRaw("/landing-blocks/collection/playlists-liked-and-playlists-created?count=$count")
            }.getOrDefault(JsonNull)
        }
        val albumsDef = async {
            runSuspendCatching {
                getRaw("/landing-blocks/collection/albums-liked-and-albums-presaved?count=$count")
            }.getOrDefault(JsonNull)
        }
        val likesCoverDef = async { likesCover(uid) }
        val stashDef = async {
            runSuspendCatching { getRaw("/landing/block/STASH/smart-open-playlist/MISSED_LIKES") }
                .getOrNull()
                ?.let { LandingParser.parseBlock("SMART_OPEN_PLAYLIST", it) }
                ?.takeIf { it.tracks.isNotEmpty() }
        }
        val roomsDef = async { vibeRooms().getOrDefault(emptyList()) }

        val (likesCount, likesPreview) = likesDef.await().getOrThrow()
        val top = topDef.await()
        val pls = plsDef.await()
        val albums = albumsDef.await()
        val likesCover = likesCoverDef.await()
        val stash = stashDef.await()

        UserCollection(
            likesCount = likesCount,
            likesCover = likesCover,
            likesPreview = likesPreview,
            topArtists = top.asObj()?.get("artists").asArr().orEmpty().mapNotNull(::parseTopArtist),
            playlistTabs = enrichPlaylistOwners(tabs(pls, "playlist", ::parsePlaylist)),
            albumTabs = tabs(albums, "album", ::parseAlbum),
            stash = stash,
            vibeRooms = roomsDef.await(),
        )
    }
}

private suspend fun YaMusicApi.enrichPlaylistOwners(
    tabList: List<Pair<String, List<Playlist>>>,
): List<Pair<String, List<Playlist>>> {
    val missingIds = tabList.asSequence()
        .flatMap { it.second.asSequence() }
        .filter { it.owner.isBlank() && it.uid.isNotBlank() && it.kind.isNotBlank() }
        .map { "${it.uid}:${it.kind}" }
        .distinct()
        .toList()
    if (missingIds.isEmpty()) return tabList

    val chunks = missingIds.chunked(50)
    val chunkResponses = if (chunks.size == 1) {
        listOf(
            try {
                if (protectionGuard.isBlocked(RequestClass.Catalog)) null
                else getRaw("/playlists?resumeStream=false&playlistIds=${chunks[0].joinToString(",")}")
            } catch (err: Throwable) {
                if (err is CancellationException || err is ApiProtectionException) throw err
                null
            },
        )
    } else {
        coroutineScope {
            val sem = Semaphore(requestConcurrencyLimit())
            chunks.map { chunk ->
                async {
                    sem.withPermit {
                        try {
                            if (protectionGuard.isBlocked(RequestClass.Catalog)) null
                            else getRaw("/playlists?resumeStream=false&playlistIds=${chunk.joinToString(",")}")
                        } catch (err: Throwable) {
                            if (err is CancellationException || err is ApiProtectionException) throw err
                            null
                        }
                    }
                }
            }.awaitAll()
        }
    }
    val ownersByKey = mutableMapOf<String, Pair<String, String>>()
    for (resp in chunkResponses) {
        if (resp == null) continue
        val list = resp.asObj()?.get("playlists").asArr()
            ?: resp.asArr()
            ?: emptyList()
        for (el in list) {
            val parsed = parsePlaylist(el) ?: continue
            if (parsed.owner.isNotBlank()) {
                ownersByKey["${parsed.uid}:${parsed.kind}"] = parsed.owner to parsed.login
            }
        }
    }
    if (ownersByKey.isEmpty()) return tabList

    return tabList.map { (tabTitle, pls) ->
        tabTitle to pls.map { pl ->
            if (pl.owner.isNotBlank()) {
                pl
            } else {
                val resolved = ownersByKey["${pl.uid}:${pl.kind}"]
                if (resolved != null) {
                    pl.copy(owner = resolved.first, login = pl.login.ifBlank { resolved.second })
                } else {
                    pl
                }
            }
        }
    }
}

/** Active My Vibe for Two rooms. */
suspend fun YaMusicApi.vibeRooms(): Result<List<VibeRoom>> = runSuspendCatching {
    val v = getRaw("/wave/rooms")
    v.asArr().orEmpty().mapNotNull(::parseVibeRoom)
}

/** Create a My Vibe for Two room and return its ID. */
suspend fun YaMusicApi.createVibeRoom(): Result<String> = runSuspendCatching {
    val v = sendRaw(HttpMethod.Post, "/wave/rooms", desktop = true)
    s(v.asObj()?.get("id")) ?: error("сервер не вернул комнату")
}

/** Leave a My Vibe for Two room. */
suspend fun YaMusicApi.exitVibeRoom(id: String): Result<Unit> = runSuspendCatching {
    val (status, text) = executeText(HttpMethod.Put, "/wave/rooms/$id/exit", desktop = true)
    if (!status.isSuccess()) error("HTTP ${status.value}: ${YaMusicApi.shortText(text)}")
}

/** Collection full-section tabs for playlists or albums. */
suspend fun YaMusicApi.collectionTabs(block: String): Result<List<Pair<String, List<Card>>>> = runSuspendCatching {
    val v = getRaw("/landing-blocks/collection/$block?count=500")
    if (block.startsWith("albums")) {
        tabs(v, "album", ::parseAlbum).map { (t, a) -> t to a.map(::albumCard) }
    } else {
        enrichPlaylistOwners(tabs(v, "playlist", ::parsePlaylist)).map { (t, p) -> t to p.map(::playlistCard) }
    }
}

/** User playlist tabs as playlist objects. */
suspend fun YaMusicApi.collectionPlaylists(): Result<List<Pair<String, List<Playlist>>>> = runSuspendCatching {
    val v = getRaw("/landing-blocks/collection/playlists-liked-and-playlists-created?count=500")
    enrichPlaylistOwners(tabs(v, "playlist", ::parsePlaylist))
}

/** Pin or unpin an item by target key. */
suspend fun YaMusicApi.pin(target: String, pin: Boolean): Result<Unit> = runSuspendCatching {
    val method = if (pin) HttpMethod.Put else HttpMethod.Delete
    val path: String
    val body: JsonObject
    fun id(value: String): JsonPrimitive = value.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)

    if (target.startsWith("station:")) {
        val st = target.removePrefix("station:")
        path = "/pin/wave"
        body = buildJsonObject { put("seeds", st) }
    } else {
        val parts = target.split(':')
        when {
            parts.size == 2 && parts[0] == "album" -> {
                path = "/pin/album"
                body = buildJsonObject { put("id", id(parts[1])) }
            }
            parts.size == 2 && parts[0] == "artist" -> {
                path = "/pin/artist"
                body = buildJsonObject { put("id", id(parts[1])) }
            }
            parts.size == 3 && parts[0] == "playlist" -> {
                path = "/pin/playlist"
                body = buildJsonObject {
                    put("uid", id(parts[1]))
                    put("kind", id(parts[2]))
                }
            }
            else -> error("нельзя закрепить $target")
        }
    }

    val (status, text) = executeText(method, path, desktop = true) {
        contentType(ContentType.Application.Json)
        setBody(HttpClientFactory.json.encodeToString(JsonElement.serializer(), body))
    }
    if (!status.isSuccess()) error("HTTP ${status.value}: ${YaMusicApi.shortText(text)}")
}

suspend fun YaMusicApi.pins(): Result<List<Pin>> = runSuspendCatching {
    val v = get("/pins")
    v.asObj()?.get("pins").asArr().orEmpty().mapNotNull(::parsePin)
}

/** Like or unlike an album, playlist, or artist. */
suspend fun YaMusicApi.likeEntity(uid: String, kind: String, id: String, remove: Boolean): Result<Unit> = runSuspendCatching {
    val action = if (remove) "remove" else "add-multiple"

    val field = when (kind) {
        "albums" -> "album-ids"
        "playlists" -> "playlist-ids"
        else -> "artist-ids"
    }
    send(HttpMethod.Post, "/users/$uid/likes/$kind/$action", form = listOf(field to id)).let {}
}

/** Liked artists page. */
suspend fun YaMusicApi.likedArtists(uid: String): Result<List<Artist>> = runSuspendCatching {
    val out = mutableListOf<Artist>()
    for (page in 0 until 10) {
        val v = getRaw("/users/$uid/likes/artists/page?page=$page&pageSize=100")
        val batch = v.asObj()?.get("artists").asArr().orEmpty().mapNotNull(::parseArtist)
        out.addAll(batch)
        if (batch.size < 100) break
    }
    out
}

/** Saved podcasts and audiobooks. */
suspend fun YaMusicApi.likedNonMusic(uid: String): Result<List<Card>> = runSuspendCatching {
    val out = mutableListOf<Card>()
    for (page in 0 until 10) {
        val v = getRaw("/users/$uid/likes/albums/page?rich=true&page=$page&pageSize=100&metaType=podcast")
        val batch = v.asObj()?.get("albums").asArr().orEmpty()
            .mapNotNull { x -> x.asObj()?.get("album")?.let(::parseAlbum) }
            .map(::albumCard)
        out.addAll(batch)
        if (batch.size < 100) break
    }
    out
}

/** Parse a clip JSON object into a [Card]. */
internal fun parseClipCard(el: JsonElement): Card? {
    val outer = el.asObj() ?: return null
    val inner = outer["clip"]?.asObj()
        ?: outer["data"]?.asObj()?.get("clip")?.asObj()
        ?: outer
    val clipId = s(inner["clipId"]) ?: s(inner["id"]) ?: s(outer["clipId"]) ?: s(outer["id"]) ?: return null
    val title = inner["title"].asStr()?.takeIf { it.isNotBlank() } ?: return null
    val version = inner["version"].asStr()?.takeIf { it.isNotBlank() }
    val fullTitle = if (version != null) "$title ($version)" else title
    val artistsArr = inner["artists"].asArr()
        ?: outer["artists"].asArr()
        ?: outer["data"]?.asObj()?.get("artists").asArr()
    val artists = artistsArr.orEmpty().mapNotNull { it.asObj()?.get("name").asStr() }.joinToString(", ")
    val cover = inner["thumbnail"].asStr()?.takeIf { it.isNotBlank() }
        ?: inner.pointer("/cover/uri").asStr()?.takeIf { it.isNotBlank() }
        ?: inner["coverUri"].asStr()?.takeIf { it.isNotBlank() }
        ?: outer["thumbnail"].asStr()?.takeIf { it.isNotBlank() }
    val durationSec = inner["duration"].asLong()?.let { if (it > 10_000L) it / 1000L else it } ?: 0L
    val year = if (durationSec > 0L) Fmt.mmss(durationSec.toFloat()) else ""
    val explicit = inner["contentWarning"].asStr() == "explicit" || (inner["explicit"].asBool() ?: false)
    return Card(
        title = fullTitle,
        subtitle = artists,
        year = year,
        covers = listOfNotNull(cover),
        explicit = explicit,
        target = "clip:$clipId",
        kind = "clip",
    )
}

/** Saved / liked music video clips. Returns an empty list gracefully when empty or 404. */
suspend fun YaMusicApi.likedClips(uid: String): Result<List<Card>> = runSuspendCatching {
    if (uid.isBlank()) return@runSuspendCatching emptyList()
    val rawItems = mutableListOf<JsonElement>()
    for (page in 0 until 10) {
        val v = runSuspendCatching {
            getRaw("/users/$uid/likes/clips?page=$page&pageSize=100")
        }.getOrElse { err ->
            val msg = err.message.orEmpty()
            if (msg.startsWith("HTTP 404") || msg.startsWith("HTTP 204")) {
                return@runSuspendCatching emptyList()
            }
            throw err
        }
        val batch = (
            v.asObj()?.get("clips").asArr()
                ?: v.pointer("/library/clips").asArr()
                ?: v.asArr()
            ).orEmpty()
        rawItems.addAll(batch)
        val total = v.pointer("/pager/total").asLong()
        if (batch.size < 100 || (total != null && rawItems.size >= total)) break
    }
    if (rawItems.isEmpty()) return@runSuspendCatching emptyList()

    fun clipIdOf(el: JsonElement): String? {
        val obj = el.asObj() ?: return s(el)
        val inner = obj["clip"]?.asObj() ?: obj["data"]?.asObj()?.get("clip")?.asObj() ?: obj
        return s(inner["clipId"]) ?: s(inner["id"]) ?: s(obj["clipId"]) ?: s(obj["id"])
    }

    val missingIds = mutableListOf<String>()
    val parsedById = LinkedHashMap<String, Card>()
    val orderedIds = mutableListOf<String>()
    for (item in rawItems) {
        val cid = clipIdOf(item)?.takeIf { it.isNotBlank() } ?: continue
        if (cid !in parsedById && cid !in orderedIds) orderedIds.add(cid)
        val card = parseClipCard(item)
        if (card != null) {
            parsedById[cid] = card
        } else {
            missingIds.add(cid)
        }
    }

    if (missingIds.isNotEmpty()) {
        val chunks = missingIds.distinct().chunked(50)
        val chunkResponses = if (chunks.size == 1) {
            listOf(
                try {
                    if (protectionGuard.isBlocked(RequestClass.Catalog)) null
                    else get("/clips", listOf("clip-ids" to chunks[0].joinToString(",")))
                } catch (err: Throwable) {
                    if (err is CancellationException || err is ApiProtectionException) throw err
                    null
                },
            )
        } else {
            coroutineScope {
                val sem = Semaphore(requestConcurrencyLimit())
                chunks.map { chunk ->
                    async {
                        sem.withPermit {
                            try {
                                if (protectionGuard.isBlocked(RequestClass.Catalog)) null
                                else get("/clips", listOf("clip-ids" to chunk.joinToString(",")))
                            } catch (err: Throwable) {
                                if (err is CancellationException || err is ApiProtectionException) throw err
                                null
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        for (resolved in chunkResponses) {
            if (resolved == null) continue
            val list = (resolved.asArr() ?: resolved.asObj()?.get("clips").asArr()).orEmpty()
            for (el in list) {
                val cid = clipIdOf(el)?.takeIf { it.isNotBlank() } ?: continue
                val card = parseClipCard(el) ?: continue
                parsedById[cid] = card
            }
        }
    }

    orderedIds.mapNotNull { parsedById[it] }
}

/** Liked playlists as target keys. */
suspend fun YaMusicApi.likedPlaylistKeys(uid: String): Result<List<String>> = runSuspendCatching {
    val v = get("/users/$uid/likes/playlists")
    v.asArr().orEmpty().mapNotNull { x ->
        val p = x.asObj()?.get("playlist") ?: return@mapNotNull null
        val ownerUid = s(p.asObj()?.get("uid")) ?: s(p.pointer("/owner/uid")) ?: return@mapNotNull null
        val kind = s(p.asObj()?.get("kind")) ?: return@mapNotNull null
        ApiTarget.playlist(ownerUid, kind)
    }
}

suspend fun YaMusicApi.likedAlbumIds(uid: String): Result<List<String>> = runSuspendCatching {
    val v = get("/users/$uid/likes/albums")
    v.asArr().orEmpty().mapNotNull { s(it.asObj()?.get("id")) }
}

suspend fun YaMusicApi.likedIds(uid: String): Result<List<String>> = runSuspendCatching {
    val v = get("/users/$uid/likes/tracks")
    v.pointer("/library/tracks").asArr().orEmpty().mapNotNull { s(it.asObj()?.get("id")) }
}

suspend fun YaMusicApi.likedTracks(uid: String): Result<List<Track>> = runSuspendCatching {
    if (FckCensorService.enabled) {
        runSuspendCatching { FckCensorService.ensureLoaded(client) }
    }
    val ids = likedIds(uid).getOrThrow()
    val list = tracks(ids, includeUnavailable = true).getOrThrow()
    val pos = ids.withIndex().associate { (i, id) -> id to i }
    list.sortedBy { pos[it.id] ?: Int.MAX_VALUE }
}

suspend fun YaMusicApi.like(uid: String, trackFullId: String, remove: Boolean): Result<Unit> = runSuspendCatching {
    val action = if (remove) "remove" else "add-multiple"
    val res = runSuspendCatching {
        send(HttpMethod.Post, "/users/$uid/likes/tracks/$action", form = listOf("track-ids" to trackFullId)).let {}
    }
    res.onFailure { err ->
        if (!remove && trackFullId.contains(":") &&
            com.yawave.app.offline.reactions.isPermanentTrackRejection(err)
        ) {
            send(
                HttpMethod.Post,
                "/users/$uid/likes/tracks/$action",
                form = listOf("track-ids" to trackFullId.substringBefore(":")),
            ).let {}
            return@runSuspendCatching
        }
        throw err
    }
}

suspend fun YaMusicApi.dislike(uid: String, trackFullId: String, remove: Boolean): Result<Unit> = runSuspendCatching {
    val action = if (remove) "remove" else "add-multiple"
    send(HttpMethod.Post, "/users/$uid/dislikes/tracks/$action", form = listOf("track-ids" to trackFullId)).let {}
}

suspend fun YaMusicApi.dislikeArtist(uid: String, id: String, remove: Boolean): Result<Unit> = runSuspendCatching {
    val action = if (remove) "remove" else "add-multiple"
    send(HttpMethod.Post, "/users/$uid/dislikes/artists/$action", form = listOf("artist-ids" to id)).let {}
}

/** Disliked artists ordered newest first. */
suspend fun YaMusicApi.dislikedArtists(uid: String): Result<List<Artist>> = runSuspendCatching {
    val v = get("/users/$uid/dislikes/artists", listOf("with-timestamps" to "false"))
    v.asArr().orEmpty().mapNotNull { x -> parseArtist(x.asObj()?.get("artist") ?: x) }
}

suspend fun YaMusicApi.dislikedIds(uid: String): Result<List<String>> = runSuspendCatching {
    val v = get("/users/$uid/dislikes/tracks")
    v.pointer("/library/tracks").asArr().orEmpty().mapNotNull { s(it.asObj()?.get("id")) }
}

private suspend fun YaMusicApi.parsePlaylistWithTracks(v: JsonElement): Pair<Playlist, List<Track>> {
    if (FckCensorService.enabled) {
        runSuspendCatching { FckCensorService.ensureLoaded(client) }
    }
    val pl = parsePlaylist(v) ?: error("нет данных о плейлисте")
    val items = v.asObj()?.get("tracks").asArr().orEmpty()
    val revision = v.asObj()?.get("revision").asLong()
    val parsedByIndex = items.map { item ->
        item.asObj()?.get("track")?.let { parseTrack(it, includeUnavailable = true) }
    }
    val missingIds = items.indices
        .filter { idx -> parsedByIndex[idx] == null }
        .mapNotNull { idx -> s(items[idx].asObj()?.get("id")) }
        .distinct()
    val fetchedById = if (missingIds.isNotEmpty()) {
        runSuspendCatching { tracks(missingIds, includeUnavailable = true).getOrDefault(emptyList()) }
            .getOrDefault(emptyList())
            .associateBy { it.id }
    } else {
        emptyMap()
    }
    val tracks = items.mapIndexedNotNull { index, item ->
        val id = s(item.asObj()?.get("id"))
        val t = parsedByIndex[index] ?: id?.let { fetchedById[it] } ?: return@mapIndexedNotNull null
        playlistEntryTrack(item, t, revision, index)
    }
    return pl to tracks
}

suspend fun YaMusicApi.playlist(uid: String, kind: String): Result<Pair<Playlist, List<Track>>> = runSuspendCatching {
    val v = get("/users/$uid/playlists/$kind")
    parsePlaylistWithTracks(v)
}

/** Load a playlist by its modern share UUID (e.g. `lk.xxxx` from `https://music.yandex.ru/playlists/<uuid>`). */
suspend fun YaMusicApi.playlistByUuid(uuid: String): Result<Pair<Playlist, List<Track>>> = runSuspendCatching {
    val cleanUuid = uuid.trim()
    val v = runSuspendCatching { get("/playlist/$cleanUuid") }.getOrElse {
        getRaw("/playlist/$cleanUuid")
    }
    parsePlaylistWithTracks(v)
}

suspend fun YaMusicApi.playlists(uid: String): Result<List<Playlist>> = runSuspendCatching {
    val v = get("/users/$uid/playlists/list")
    v.asArr().orEmpty().mapNotNull(::parsePlaylist)
}

/** Check which playlist kinds already contain the given track. */
suspend fun YaMusicApi.playlistsWithTrack(uid: String, kinds: List<String>, trackId: String): Result<List<String>> = runSuspendCatching {
    val v = get("/users/$uid/playlists", listOf("kinds" to kinds.joinToString(","), "rich-tracks" to "false"))
    v.asArr().orEmpty().mapNotNull { p ->
        val has = p.asObj()?.get("tracks").asArr()?.any { t -> s(t.asObj()?.get("id")) == trackId } == true
        if (has) s(p.asObj()?.get("kind")) else null
    }
}

suspend fun YaMusicApi.createPlaylist(uid: String, title: String): Result<Playlist> = runSuspendCatching {
    val v = send(
        HttpMethod.Post,
        "/users/$uid/playlists/create",
        form = listOf("title" to title, "visibility" to "private"),
    )
    parsePlaylist(v) ?: error("Яндекс не вернул новый плейлист")
}

/** Add tracks to the start or end of a playlist in a single request. */
suspend fun YaMusicApi.addToPlaylist(uid: String, kind: String, tracks: List<Track>): Result<Unit> = runSuspendCatching {
    val v = get("/users/$uid/playlists/$kind")
    val revision = (v.asObj()?.get("revision").asLong() ?: 1L).toString()
    val at = if (addToEnd) v.asObj()?.get("trackCount").asLong() ?: 0L else 0L

    fun buildDiff(includeAlbumId: Boolean): String {
        val items = JsonArray(
            tracks.map { t ->
                buildJsonObject {
                    put("id", t.id)
                    if (includeAlbumId) {
                        t.albumId?.takeUnless { FckCensorService.isVirtualAlbum(it) }?.let { put("albumId", it) }
                    }
                }
            },
        )
        return HttpClientFactory.json.encodeToString(
            JsonElement.serializer(),
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("op", "insert")
                        put("at", at)
                        put("tracks", items)
                    },
                )
            },
        )
    }

    val hasNonVirtualAlbumId = tracks.any { !it.albumId.isNullOrBlank() && !FckCensorService.isVirtualAlbum(it.albumId) }
    val firstAttempt = runSuspendCatching {
        send(
            HttpMethod.Post,
            "/users/$uid/playlists/$kind/change-relative",
            form = listOf("kind" to kind, "revision" to revision, "diff" to buildDiff(includeAlbumId = true)),
        ).let {}
    }
    firstAttempt.onFailure { err ->
        if (hasNonVirtualAlbumId && com.yawave.app.offline.reactions.isPermanentTrackRejection(err)) {
            send(
                HttpMethod.Post,
                "/users/$uid/playlists/$kind/change-relative",
                form = listOf("kind" to kind, "revision" to revision, "diff" to buildDiff(includeAlbumId = false)),
            ).let {}
            return@runSuspendCatching
        }
        throw err
    }
}

/** Remove a track from a playlist using its index and matching revision. */
suspend fun YaMusicApi.removeFromPlaylist(uid: String, kind: String, track: Track): Result<Unit> = runSuspendCatching {
    val v = get("/users/$uid/playlists/$kind")
    val revision = (v.asObj()?.get("revision").asLong() ?: error("нет ревизии плейлиста")).toString()
    val at = playlistRemoveIndex(v, track)
    val albumId = s(v.pointer("/tracks/$at/albumId")) ?: track.albumId
    val item = buildJsonObject {
        put("id", track.id)
        albumId?.let { put("albumId", it) }
    }
    val diff = HttpClientFactory.json.encodeToString(
        JsonElement.serializer(),
        buildJsonArray {
            add(
                buildJsonObject {
                    put("op", "delete")
                    put("from", at)
                    put("to", at + 1)
                    put("tracks", buildJsonArray { add(item) })
                },
            )
        },
    )
    send(
        HttpMethod.Post,
        "/users/$uid/playlists/$kind/change-relative",
        form = listOf("kind" to kind, "revision" to revision, "diff" to diff),
    ).let {}
}

/** Update playlist name or description. */
suspend fun YaMusicApi.setPlaylistField(uid: String, kind: String, field: String, value: String): Result<Unit> = runSuspendCatching {
    send(HttpMethod.Post, "/users/$uid/playlists/$kind/$field", form = listOf("value" to value)).let {}
}

suspend fun YaMusicApi.deletePlaylist(uid: String, kind: String): Result<Unit> = runSuspendCatching {
    send(HttpMethod.Post, "/users/$uid/playlists/$kind/delete").let {}
}

/** Upload a playlist cover image and return the new URL. */
suspend fun YaMusicApi.uploadPlaylistCover(
    uid: String,
    kind: String,
    fileName: String,
    bytes: ByteArray,
): Result<String> = runSuspendCatching {
    val boundary = "----yml${currentEpochMillis().toString(16)}"
    val mime = if (fileName.lowercase().endsWith(".png")) "image/png" else "image/jpeg"
    val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\').replace("\"", "").ifEmpty { "cover.jpg" }
    val head = "--$boundary\r\nContent-Disposition: form-data; name=\"image\"; filename=\"$cleanName\"\r\nContent-Type: $mime\r\n\r\n"
        .encodeToByteArray()
    val tail = "\r\n--$boundary--\r\n".encodeToByteArray()
    val body = head + bytes + tail

    val (status, text) = executeText(HttpMethod.Post, "/users/$uid/playlists/$kind/cover/upload") {
        setBody(ByteArrayContent(body, ContentType.parse("multipart/form-data; boundary=$boundary")))
    }
    val parsed = runSuspendCatching { HttpClientFactory.json.parseToJsonElement(text) }
        .getOrElse { error("HTTP ${status.value}: ${YaMusicApi.shortText(text)}") }
    if (!status.isSuccess()) {
        val msg = parsed.pointer("/error/message").asStr() ?: parsed.pointer("/error/name").asStr() ?: ""
        error("HTTP ${status.value}: $msg")
    }
    val res = parsed.asObj()?.get("result") ?: parsed
    res.pointer("/cover/uri").asStr() ?: ""
}

/** Upload a custom audio track to a playlist. */
suspend fun YaMusicApi.uploadTrack(
    uid: String,
    kind: String,
    fileName: String,
    bytes: ByteArray,
): Result<UploadResult> = runSuspendCatching {
    val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\').replace("\"", "").ifEmpty { "track" }
    val playlist = "$uid:$kind"
    val v = sendRaw(
        HttpMethod.Post,
        "/loader/upload-url",
        desktop = true,
        query = listOf("uid" to uid, "playlist-id" to playlist, "path" to cleanName),
    )
    if (v.asStr() == "TOO_MANY_FILES" || v.asObj()?.get("result").asStr() == "TOO_MANY_FILES") {
        return@runSuspendCatching UploadResult.TooManyFiles
    }
    val target = v.asObj()?.get("post-target").asStr()
        ?: error("нет адреса загрузки: ${YaMusicApi.shortText(v.toString())}")
    val boundary = "----yml${currentEpochMillis().toString(16)}"
    val head = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$cleanName\"\r\nContent-Type: ${audioMime(cleanName)}\r\n\r\n"
        .encodeToByteArray()
    val tail = "\r\n--$boundary--\r\n".encodeToByteArray()
    val body = head + bytes + tail

    val resp = client.post(target) {
        header(HttpHeaders.UserAgent, userAgent())
        timeout {
            requestTimeoutMillis = 3_600_000L
            socketTimeoutMillis = 3_600_000L
        }
        setBody(ByteArrayContent(body, ContentType.parse("multipart/form-data; boundary=$boundary")))
    }
    if (!resp.status.isSuccess()) {
        error("HTTP ${resp.status.value}: ${YaMusicApi.shortText(resp.bodyAsText())}")
    }
    UploadResult.Sent
}

private fun audioMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "mp3" -> "audio/mpeg"
    "flac" -> "audio/flac"
    "wav" -> "audio/wav"
    "m4a", "mp4" -> "audio/mp4"
    "aac" -> "audio/aac"
    "ogg", "opus" -> "audio/ogg"
    "wma" -> "audio/x-ms-wma"
    else -> "application/octet-stream"
}
