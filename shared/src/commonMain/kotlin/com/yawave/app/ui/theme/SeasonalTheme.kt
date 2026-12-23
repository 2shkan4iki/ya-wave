package com.yawave.app.ui.theme

import com.yawave.app.ui.state.AppIconVariant

/**
 * Returns the current local calendar `(month, day)` where `month` is 1..12 and `day` is 1..31.
 */
expect fun currentLocalMonthDay(): Pair<Int, Int>

/**
 * Seasonal New Year / Winter window (temporarily starts Dec 23 for testing;
 * production window is Dec 25..31 and Jan 1..15, inclusive).
 */
fun isNewYearSeason(month: Int, day: Int): Boolean =
    (month == 12 && day in 23..31) || (month == 1 && day in 1..15)

fun isNewYearSeasonNow(): Boolean {
    val (month, day) = currentLocalMonthDay()
    return isNewYearSeason(month, day)
}

/**
 * Resolves the active app icon without overriding explicit user choices.
 */
fun resolveEffectiveAppIcon(
    appIcon: AppIconVariant,
    appIconUserSelected: Boolean,
    isNewYearThemeActive: Boolean,
): AppIconVariant = when {
    isNewYearThemeActive && !appIconUserSelected && appIcon == AppIconVariant.Default -> AppIconVariant.Winter
    !isNewYearThemeActive && appIcon == AppIconVariant.Winter -> AppIconVariant.Default
    else -> appIcon
}
