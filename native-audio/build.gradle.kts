import java.io.File
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

val skipAndroidNativeBuild: Boolean = providers.gradleProperty("skipAndroidNativeBuild")
    .map { it.equals("true", ignoreCase = true) }
    .getOrElse(false)

val androidSdkDir: File? = run {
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

fun isValidNdkDir(dir: File): Boolean =
    dir.isDirectory &&
        File(dir, "source.properties").isFile &&
        File(dir, "toolchains/llvm/prebuilt").isDirectory

fun ndkMajorVersion(name: String): Int =
    name.substringBefore('.').toIntOrNull() ?: 0

fun parseNdkVersionSegments(name: String): List<Int> =
    name.split('.').map { segment ->
        segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }

val resolvedNdkVersion: String? = if (skipAndroidNativeBuild || androidSdkDir == null) {
    null
} else {
    run {
        val explicitVersion = providers.gradleProperty("androidNdkVersion")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        if (explicitVersion != null) return@run explicitVersion

        val ndkRoot = File(androidSdkDir, "ndk")
        if (isValidNdkDir(File(ndkRoot, "28.2.13676358"))) {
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
            if (parentPath == ndkRootPath && isValidNdkDir(dir) && ndkMajorVersion(dir.name) >= 27) {
                return@run dir.name
            }
        }

        val candidates = ndkRoot.listFiles()
            ?.filter { isValidNdkDir(it) && ndkMajorVersion(it.name) >= 27 }
            .orEmpty()
        val preferred = candidates.filter { ndkMajorVersion(it.name) in 27..29 }
            .ifEmpty { candidates }

        preferred.sortedWith { a, b ->
            val segA = parseNdkVersionSegments(a.name)
            val segB = parseNdkVersionSegments(b.name)
            val maxLen = maxOf(segA.size, segB.size)
            for (i in 0 until maxLen) {
                val diff = segB.getOrElse(i) { 0 }.compareTo(segA.getOrElse(i) { 0 })
                if (diff != 0) return@sortedWith diff
            }
            b.name.compareTo(a.name)
        }.firstOrNull()?.name
    }
}

android {
    namespace = "com.yawave.audio.nativeengine"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DYAWAVE_FFMPEG_ANDROID_DIR=${rootProject.file("third_party/ffmpeg/android").absolutePath}",
                )
                cppFlags += listOf("-std=c++20")
            }
        }
    }

    buildFeatures {
        prefab = true
    }

    if (resolvedNdkVersion != null) {
        ndkVersion = resolvedNdkVersion
    }

    if (!skipAndroidNativeBuild && androidSdkDir != null) {
        externalNativeBuild {
            cmake {
                path = file("CMakeLists.txt")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.oboe)
    implementation(libs.okhttp)
}
