import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

val skipAndroidNativeBuild: Boolean = rootProject.extra["skipAndroidNativeBuild"] as Boolean
val androidSdkDir: File? = rootProject.extra["resolvedAndroidSdkDir"] as File?
val resolvedNdkVersion: String? = rootProject.extra["resolvedAndroidNdkVersion"] as String?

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
