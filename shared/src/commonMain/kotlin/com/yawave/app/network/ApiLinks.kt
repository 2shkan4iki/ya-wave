package com.yawave.app.network

import com.yawave.app.network.model.Track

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
}
