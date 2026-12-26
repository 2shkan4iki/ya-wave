import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

val hasAndroidSdk: Boolean = run {
    val envHome = providers.environmentVariable("ANDROID_HOME").orNull?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("ANDROID_SDK_ROOT").orNull?.takeIf { it.isNotBlank() }
    if (envHome != null) {
        true
    } else {
        val localProps = rootProject.file("local.properties")
        localProps.isFile && localProps.readLines().any { line ->
            val trimmed = line.trim()
            trimmed.startsWith("sdk.dir=") && trimmed.substringAfter("sdk.dir=").isNotBlank()
        }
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

    if (hasAndroidSdk) {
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
