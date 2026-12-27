package com.yawave.app.ui.shell

/**
 * Visual transition style for cover switches (both automatic/button/mix-synced
 * and interactive drag/flick on Desktop).
 */
enum class CoverTransitionStyle(val storageKey: String) {
    /** Apple Music AutoMix-style volumetric depth dissolve with Gaussian lens blur and luminance light-bleed. */
    DepthDissolve("depth_dissolve"),

    /** 3D glass cube/prism: two adjacent 90° faces visible simultaneously across a lit seam. */
    Prism("prism"),

    /** Physical card stack peel: outgoing cover peels away on a 3D arc as incoming rises into focus. */
    DeckPeel("deck_peel"),

    /** Clipped cinema shutter with counter-parallax, micro-zoom, and subtle 3D frame recoil. */
    CinemaWipe("cinema_wipe"),

    /** Expanding circular liquid iris aperture with a glowing accent rim over receding artwork. */
    Aperture("aperture"),

    /** 3D vinyl crate / Cover Flow fan showing angled neighboring covers gliding into center focus. */
    CoverFlow("cover_flow"),

    /** Classic 3D coin flip (with multi-turn interactive spin support). */
    Spin("spin"),
    ;

    companion object {
        fun fromStorageKey(key: String?): CoverTransitionStyle =
            entries.firstOrNull { it.storageKey == key } ?: DepthDissolve
    }
}
