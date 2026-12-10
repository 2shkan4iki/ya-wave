package com.yawave.app.network

/**
 * Shared formatters for pluralization, numbers, durations, and dates.
 */
object Fmt {
    val MONTHS = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )

    val MONTHS_SHORT = listOf(
        "янв", "фев", "мар", "апр", "май", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек",
    )

    val WEEKDAYS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

    fun pluralWord(n: Long, one: String, few: String, many: String): String {
        val m10 = n % 10L
        val m100 = n % 100L
        return when {
            m10 == 1L && m100 != 11L -> one
            m10 in 2L..4L && m100 !in 12L..14L -> few
            else -> many
        }
    }

    fun plural(n: Long, one: String, few: String, many: String): String =
        "${groupDigits(n)} ${pluralWord(n, one, few, many)}"

    /** Group digits using U+2008 punctuation spaces. */
    fun groupDigits(n: Long): String {
        val d = n.toString()
        val sb = StringBuilder(d.length + d.length / 3)
        for (i in d.indices) {
            if (i > 0 && (d.length - i) % 3 == 0) {
                sb.append('\u2008')
            }
            sb.append(d[i])
        }
        return sb.toString()
    }

    fun tracksWord(n: Long): String = plural(n, "трек", "трека", "треков")

    fun albumsWord(n: Long): String = plural(n, "альбом", "альбома", "альбомов")

    fun listenersWord(n: Long): String = "${plural(n, "слушатель", "слушателя", "слушателей")} в месяц"

    fun mmss(secs: Float): String {
        val s = secs.coerceAtLeast(0f).toLong()
        return "${(s / 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
    }

    fun mmSs(ms: Long): String {
        val s = (ms + 500L) / 1_000L
        return "${(s / 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** Format release date in Moscow time. */
    fun releaseDate(iso: String): String {
        if (iso.length < 10) return ""
        var y = iso.substring(0, 4).toIntOrNull() ?: return ""
        var m = iso.substring(5, 7).toIntOrNull() ?: return ""
        var d = iso.substring(8, 10).toIntOrNull() ?: return ""
        if (m !in 1..12) return ""
        val hour = if (iso.length >= 13) iso.substring(11, 13).toIntOrNull() ?: 0 else 0
        if (hour + 3 >= 24) {
            val days = daysInMonth(y, m)
            d += 1
            if (d > days) {
                d = 1
                m += 1
                if (m > 12) {
                    m = 1
                    y += 1
                }
            }
        }
        return "$d ${MONTHS[m - 1]} $y г."
    }

    /** Format last modified timestamp for a playlist. */
    fun playlistModifiedLabel(iso: String): String {
        val trimmed = iso.trim()
        if (trimmed.length < 10) return ""
        var y = trimmed.substring(0, 4).toIntOrNull() ?: return ""
        var m = trimmed.substring(5, 7).toIntOrNull() ?: return ""
        var d = trimmed.substring(8, 10).toIntOrNull() ?: return ""
        if (m !in 1..12 || d !in 1..31) return ""
        val hasTime = trimmed.length >= 16 && (trimmed[10] == 'T' || trimmed[10] == ' ')
        if (!hasTime) {
            return "Обновлён $d ${MONTHS[m - 1]} $y"
        }
        var hour = trimmed.substring(11, 13).toIntOrNull() ?: return "Обновлён $d ${MONTHS[m - 1]} $y"
        val minute = trimmed.substring(14, 16).toIntOrNull() ?: return "Обновлён $d ${MONTHS[m - 1]} $y"
        if (hour !in 0..23 || minute !in 0..59) return "Обновлён $d ${MONTHS[m - 1]} $y"
        val isUtc = trimmed.endsWith("Z", ignoreCase = true) || trimmed.endsWith("+00:00") || trimmed.endsWith("-00:00")
        if (isUtc) {
            hour += 3
            if (hour >= 24) {
                hour -= 24
                d += 1
                val days = daysInMonth(y, m)
                if (d > days) {
                    d = 1
                    m += 1
                    if (m > 12) {
                        m = 1
                        y += 1
                    }
                }
            }
        }
        val hh = hour.toString().padStart(2, '0')
        val mm = minute.toString().padStart(2, '0')
        return "Обновлён $d ${MONTHS[m - 1]} $y, $hh:$mm"
    }

    fun hoursMinutes(sec: Long): String {
        val h = sec / 3600L
        val m = (sec / 60L) % 60L
        val parts = mutableListOf<String>()
        if (h > 0L) parts.add("$h ${pluralWord(h, "час", "часа", "часов")}")
        if (m > 0L) parts.add("$m ${pluralWord(m, "минута", "минуты", "минут")}")
        return parts.joinToString(" ")
    }

    fun listenTime(secs: Long): String {
        if (secs < 3600L) {
            val m = (secs + 30L) / 60L
            return "$m ${pluralWord(m, "минута", "минуты", "минут")}"
        }
        val halves = (secs + 900L) / 1800L
        val h = halves / 2L
        val half = halves % 2L == 1L
        return if (half) "$h,5 часа" else "$h ${pluralWord(h, "час", "часа", "часов")}"
    }

    internal fun daysInMonth(y: Int, m: Int): Int = when (m) {
        2 -> if (y % 4 == 0 && (y % 100 != 0 || y % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
}
