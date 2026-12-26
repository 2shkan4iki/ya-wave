package com.yawave.app.ui.state

enum class AppIconVariant(
    val id: String,
    val iosIconName: String?,
    val androidAliasName: String,
    val bgCenterHex: Long,
    val bgEdgeHex: Long,
    val waveTopHex: Long,
    val waveMidHex: Long,
    val waveBottomHex: Long,
) {
    Default("default", null, "com.yawave.app.MainActivityDefault", 0xFF1A1526, 0xFF0B0B0F, 0xFFD4B5FF, 0xFFA875FF, 0xFF7C4DFF),
    Yellow("yellow", "AppIconYellow", "com.yawave.app.MainActivityYellow", 0xFF262012, 0xFF0F0D09, 0xFFFFF0A6, 0xFFFFDB4D, 0xFFF5A623),
    Blue("blue", "AppIconBlue", "com.yawave.app.MainActivityBlue", 0xFF111D2B, 0xFF090C12, 0xFF99D0FF, 0xFF3BA0FF, 0xFF146CE0),
    Pink("pink", "AppIconPink", "com.yawave.app.MainActivityPink", 0xFF26121A, 0xFF0F090C, 0xFFFF9BB5, 0xFFF74776, 0xFFD4194D),
    Teal("teal", "AppIconTeal", "com.yawave.app.MainActivityTeal", 0xFF102423, 0xFF090F0F, 0xFF8CF5EB, 0xFF1DD9C7, 0xFF0A9E90),
    Green("green", "AppIconGreen", "com.yawave.app.MainActivityGreen", 0xFF122417, 0xFF090F0B, 0xFF9BF2AE, 0xFF3ED464, 0xFF1F9D40),
    Red("red", "AppIconRed", "com.yawave.app.MainActivityRed", 0xFF261412, 0xFF0F0A09, 0xFFFFA199, 0xFFF75245, 0xFFCF2419),
    Orange("orange", "AppIconOrange", "com.yawave.app.MainActivityOrange", 0xFF261A10, 0xFF0F0C09, 0xFFFFC285, 0xFFFF881A, 0xFFD95C00),
    Winter("winter", "AppIconWinter", "com.yawave.app.MainActivityWinter", 0xFF0E2238, 0xFF050B14, 0xFFF0FAFF, 0xFF8CD8FF, 0xFF2E86DE),
    ;

    companion object {
        fun fromId(raw: String?): AppIconVariant =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: Default
    }
}
