package com.yawave.app.ui.theme

import java.util.Calendar

actual fun currentLocalMonthDay(): Pair<Int, Int> {
    val cal = Calendar.getInstance()
    return (cal.get(Calendar.MONTH) + 1) to cal.get(Calendar.DAY_OF_MONTH)
}
