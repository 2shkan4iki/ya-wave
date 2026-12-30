import java.io.File
import java.util.Properties

plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
}

val skipAndroidNativeBuild: Boolean = providers.gradleProperty("skipAndroidNativeBuild")
    .map { it.equals("true", ignoreCase = true) }
    .getOrElse(false)

val resolvedAndroidSdkDir: File? = run {
    val envHome = providers.environmentVariable("ANDROID_HOME").orNull?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("ANDROID_SDK_ROOT").orNull?.takeIf { it.isNotBlank() }
    val sdkPath = envHome ?: rootProject.file("local.properties")
        .takeIf { it.isFile }
        ?.let { propsFile ->
            Properties().apply {
                propsFile.inputStream().use(::load)
            }.getProperty("sdk.dir")?.trim()?.takeIf { it.isNotBlank() }
        }
    sdkPath?.let(::File)
}

fun isValidAndroidNdkDir(dir: File): Boolean =
    dir.isDirectory &&
        File(dir, "source.properties").isFile &&
        File(dir, "toolchains/llvm/prebuilt").isDirectory

fun androidNdkMajorVersion(name: String): Int =
    name.substringBefore('.').toIntOrNull() ?: 0

fun parseAndroidNdkVersionSegments(name: String): List<Int> =
    name.split('.').map { segment ->
        segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }

val resolvedAndroidNdkVersion: String? = if (skipAndroidNativeBuild || resolvedAndroidSdkDir == null) {
    null
} else {
    run {
        val explicitVersion = providers.gradleProperty("androidNdkVersion")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        if (explicitVersion != null) return@run explicitVersion

        val ndkRoot = File(resolvedAndroidSdkDir, "ndk")
        if (isValidAndroidNdkDir(File(ndkRoot, "28.2.13676358"))) {
            return@run null
        }

        val ndkRootPath = runCatching { ndkRoot.canonicalFile }.getOrElse { ndkRoot.absoluteFile }
        val envNdkVars = listOf("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT", "ANDROID_NDK_LATEST_HOME")
        for (envVar in envNdkVars) {
            val rawPath = providers.environmentVariable(envVar).orNull?.trim()?.takeIf { it.isNotBlank() }
                ?: continue
            val dir = File(rawPath)
            val parentPath = dir.parentFile?.let { parent ->
                runCatching { parent.canonicalFile }.getOrElse { parent.absoluteFile }
            }
            if (parentPath == ndkRootPath && isValidAndroidNdkDir(dir) && androidNdkMajorVersion(dir.name) >= 27) {
                return@run dir.name
            }
        }

        val candidates = ndkRoot.listFiles()
            ?.filter { isValidAndroidNdkDir(it) && androidNdkMajorVersion(it.name) >= 27 }
            .orEmpty()
        val preferred = candidates.filter { androidNdkMajorVersion(it.name) in 27..29 }
            .ifEmpty { candidates }

        preferred.sortedWith { a, b ->
            val segA = parseAndroidNdkVersionSegments(a.name)
            val segB = parseAndroidNdkVersionSegments(b.name)
            val maxLen = maxOf(segA.size, segB.size)
            for (i in 0 until maxLen) {
                val diff = segB.getOrElse(i) { 0 }.compareTo(segA.getOrElse(i) { 0 })
                if (diff != 0) return@sortedWith diff
            }
            b.name.compareTo(a.name)
        }.firstOrNull()?.name
    }
}

extra["skipAndroidNativeBuild"] = skipAndroidNativeBuild
extra["resolvedAndroidSdkDir"] = resolvedAndroidSdkDir
extra["resolvedAndroidNdkVersion"] = resolvedAndroidNdkVersion
