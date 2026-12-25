package com.yawave.app

import java.nio.file.Path
import java.nio.file.Paths

internal fun desktopConfigDir(): Path {
    val home = System.getProperty("user.home") ?: "."
    val configBase = System.getenv("XDG_CONFIG_HOME")
        ?.takeIf { it.isNotBlank() }
        ?: Paths.get(home, ".config").toString()
    return Paths.get(configBase, "yawave")
}
