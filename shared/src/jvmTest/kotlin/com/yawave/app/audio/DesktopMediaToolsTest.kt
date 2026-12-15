package com.yawave.app.audio

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopMediaToolsTest {
    @Test
    fun windowsPrefersBundledDecoderEvenWithAnEmptyOrConflictingPath() = withTestDir { root ->
        val resources = root.resolve("Моя музыка/YaWave/app/resources")
        val bundled = executable(resources, "ffmpeg/ffmpeg.exe")
        val external = executable(root, "external/ffmpeg.exe")
        for (path in listOf("", external.parent)) {
            val tools = DesktopMediaTools(windows = true, resources = resources.path, path = path)
            assertEquals(bundled.absolutePath, tools.ffmpeg())
            assertNull(tools.mpv())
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
        assertNull(tools.mpv())
        assertNull(DesktopMediaTools(windows = true, resources = null, path = root.path).ffmpeg())
    }

    @Test
    fun unixKeepsMpvAndUsesTheFileItFound() = withTestDir { root ->
        val mpv = executable(root, "bin/mpv")
        val tools = DesktopMediaTools(windows = false, resources = null, path = mpv.parent)
        assertEquals(mpv.absolutePath, tools.mpv())
    }

    @Test
    fun localTracksUseBundledResamplerAndNoHttpOptions() {
        val file = "C:/Моя музыка/track.flac"
        val command = ffmpegAudioCommand("C:/Program Files/ffmpeg.exe", file, "YaWave", 3f, true, windows = true)
        assertEquals("C:/Program Files/ffmpeg.exe", command.first())
        assertEquals(file, command[command.indexOf("-i") + 1])
        assertEquals("3.0", command[command.indexOf("-ss") + 1])
        assertFalse("-user_agent" in command)
        assertTrue(command.any { it.contains("dynaudnorm=f=50:g=5:p=0.9") })
        assertFalse(command.any { it.contains("soxr") })
    }

    @Test
    fun streamKeepsHttpUserAgentWithAndWithoutNormalization() {
        for (normalize in listOf(true, false)) {
            val command = ffmpegAudioCommand("ffmpeg.exe", "https://example.org/track", "YaWave", 0f, normalize, windows = true)
            assertEquals("YaWave", command[command.indexOf("-user_agent") + 1])
            assertTrue(command.indexOf("-user_agent") < command.indexOf("-i"))
            assertEquals(normalize, command.any { it.contains("dynaudnorm") })
            assertFalse(command.any { it.contains("soxr") })
            assertEquals("pipe:1", command.last())
        }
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
