package com.yawave.app.audio

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopMediaToolsTest {
    @Test
    fun windowsPrefersBundledDecoderEvenWithAnEmptyOrConflictingPath() = withTestDir { root ->
        val resources = root.resolve("Моя музыка/YaWave/app/resources")
        val bundled = executable(resources, "ffmpeg/ffmpeg.exe")
        val external = executable(root, "external/ffmpeg.exe")
        for (path in listOf("", external.parent)) {
            val tools = DesktopMediaTools(windows = true, resources = resources.path, path = path)
            assertEquals(bundled.absolutePath, tools.ffmpeg())
        }
    }

    @Test
    fun windowsFindsResourcesBesideLauncherWhenJvmOptionLostUnicode() = withTestDir { root ->
        val launcher = executable(root, "Моя музыка/YaWave/YaWave.exe")
        val bundled = executable(launcher.parentFile, "app/resources/ffmpeg/ffmpeg.exe")
        val external = executable(root, "external/ffmpeg.exe")
        val tools = DesktopMediaTools(
            windows = true,
            resources = root.resolve("??? ??????/YaWave/app/resources").path,
            path = external.parent,
            launcher = launcher,
        )
        assertEquals(bundled.absolutePath, tools.ffmpeg())
    }

    @Test
    fun windowsSupportsQuotedPathEntriesAndSkipsMissingOrIncompatibleTools() = withTestDir { root ->
        val external = executable(root, "Program Files/ffmpeg/bin/ffmpeg.exe")
        executable(root, "mpv.exe")
        executable(root, "ffmpeg")
        val path = """;$root;  "${external.parent}" ;"""
        val tools = DesktopMediaTools(windows = true, resources = null, path = path)
        assertEquals(external.absolutePath, tools.ffmpeg())
        assertNull(DesktopMediaTools(windows = true, resources = null, path = root.path).ffmpeg())
    }

    private fun executable(root: File, path: String) = root.resolve(path).apply {
        parentFile.mkdirs()
        createNewFile()
        setExecutable(true)
    }

    private fun withTestDir(test: (File) -> Unit) {
        val root = Files.createTempDirectory("yawave-tools-").toFile()
        try {
            test(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
