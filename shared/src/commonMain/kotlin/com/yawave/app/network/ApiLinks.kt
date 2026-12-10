package com.yawave.app.network

import com.yawave.app.network.model.Track

/**
 * Parsed external Yandex Music link.
 */
sealed interface DeepLink {
    data class TrackLink(val id: String, val albumId: String?) : DeepLink
    data class AlbumLink(val id: String) : DeepLink
    data class ArtistLink(val id: String) : DeepLink
    data class PlaylistLink(val owner: String, val kind: String) : DeepLink
    data class PlaylistUuidLink(val uuid: String) : DeepLink
}

/**
 * Yandex Music web links and iframe embed generator.
 */
object ApiLinks {
    fun trackLink(track: Track): String =
        if (track.albumId != null) {
            "https://music.yandex.ru/album/${track.albumId}/track/${track.id}"
        } else {
            "https://music.yandex.ru/track/${track.id}"
        }

    fun albumLink(albumId: String): String =
        "https://music.yandex.ru/album/$albumId"

    fun artistLink(artistId: String): String =
        "https://music.yandex.ru/artist/$artistId"

    fun playlistLink(owner: String, kind: String): String =
        "https://music.yandex.ru/users/$owner/playlists/$kind"

    fun ownerLink(link: String, name: String, login: String): String {
        if (name.isEmpty() || login.isEmpty()) return ""
        return "$link — <a href=\"https://music.yandex.ru/users/$login\">$name</a>"
    }

    fun iframeCode(path: String, w: Int, h: Int, link: String): String =
        "<iframe frameborder=\"0\" allow=\"clipboard-write\" style=\"border:none;width:${w}px;height:${h}px;\" width=\"$w\" height=\"$h\" src=\"https://music.yandex.ru/iframe/$path\">Слушайте $link на Яндекс Музыке</iframe>"

    fun trackIframe(track: Track): String {
        val path = if (track.albumId != null) "track/${track.id}/${track.albumId}" else "track/${track.id}"
        val anchor = "<a href=\"${trackLink(track)}\">${track.title}</a>"
        return iframeCode(path, 614, 244, anchor)
    }

    fun albumIframe(albumId: String, title: String): String {
        val anchor = "<a href=\"${albumLink(albumId)}\">$title</a>"
        return iframeCode("album/$albumId", 614, 556, anchor)
    }

    fun playlistIframe(owner: String, kind: String, title: String): String {
        val anchor = "<a href=\"${playlistLink(owner, kind)}\">$title</a>"
        return iframeCode("playlist/$owner/$kind", 614, 556, anchor)
    }

    private val VALID_HOSTS = setOf(
        "music.yandex.ru",
        "music.yandex.com",
        "music.yandex.by",
        "music.yandex.kz",
        "music.yandex.uz",
        "m.music.yandex.ru",
    )

    fun parseLink(raw: String): DeepLink? {
        val trimmed = raw.trim()
        val rest = if (trimmed.startsWith("yandexmusic://")) {
            trimmed.removePrefix("yandexmusic://")
        } else {
            val withoutScheme = when {
                trimmed.startsWith("https://") -> trimmed.removePrefix("https://")
                trimmed.startsWith("http://") -> trimmed.removePrefix("http://")
                else -> return null
            }
            val slash = withoutScheme.indexOf('/')
            if (slash < 0) return null
            val hostPart = withoutScheme.substring(0, slash)
            val pathPart = withoutScheme.substring(slash + 1)
            val host = hostPart.substringBefore(':').lowercase()
            if (host !in VALID_HOSTS) return null
            pathPart
        }

        val path = rest.substringBefore('?').substringBefore('#')
        val segs = path.split('/').filter { it.isNotEmpty() }
        return when {
            segs.size >= 4 && segs[0] == "album" && segs[2] == "track" ->
                DeepLink.TrackLink(id = segs[3], albumId = segs[1])
            segs.size >= 2 && segs[0] == "track" ->
                DeepLink.TrackLink(id = segs[1], albumId = null)
            segs.size >= 2 && segs[0] == "album" ->
                DeepLink.AlbumLink(segs[1])
            segs.size >= 2 && segs[0] == "artist" ->
                DeepLink.ArtistLink(segs[1])
            segs.size >= 4 && segs[0] == "users" && segs[2] == "playlists" ->
                DeepLink.PlaylistLink(owner = segs[1], kind = segs[3])
            segs.size >= 2 && segs[0] == "playlists" ->
                DeepLink.PlaylistUuidLink(segs[1])
            else -> null
        }
    }
}
