package com.yawave.app.ui.theme

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSDate

actual fun currentLocalMonthDay(): Pair<Int, Int> {
    val components = NSCalendar.currentCalendar.components(
        unitFlags = NSCalendarUnitMonth or NSCalendarUnitDay,
        fromDate = NSDate(),
    )
    return components.month.toInt() to components.day.toInt()
}
