package com.yawave.app.ui.theme

import java.time.LocalDate

actual fun currentLocalMonthDay(): Pair<Int, Int> {
    val today = LocalDate.now()
    return today.monthValue to today.dayOfMonth
}
