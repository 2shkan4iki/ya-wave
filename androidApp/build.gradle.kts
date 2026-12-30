import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

val resolvedAppVersion: String =
    providers.gradleProperty("appVersion").orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("app.version").get()
val resolvedAppVersionCode: Int =
    (providers.gradleProperty("appVersionCode").orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("app.versionCode").get()).toInt()

val resolvedNdkVersion: String? = rootProject.extra["resolvedAndroidNdkVersion"] as String?

android {
    namespace = "com.yawave.app"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }
    if (resolvedNdkVersion != null) {
        ndkVersion = resolvedNdkVersion
    }

    defaultConfig {
        applicationId = "com.yawave.app"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = resolvedAppVersionCode
        versionName = resolvedAppVersion
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }
    signingConfigs {
        val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val releaseSigning = signingConfigs.findByName("release")
            val isCi = System.getenv("CI") == "true"
            val allowDebugReleaseSigning = System.getenv("ALLOW_DEBUG_RELEASE_SIGNING") == "true"
            signingConfig = when {
                releaseSigning != null -> releaseSigning
                isCi && !allowDebugReleaseSigning -> null
                else -> signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

if (
    System.getenv("CI") == "true" &&
    System.getenv("ANDROID_KEYSTORE_PATH").isNullOrBlank() &&
    System.getenv("ALLOW_DEBUG_RELEASE_SIGNING") != "true"
) {
    tasks.matching {
        it.name == "assembleRelease" || it.name == "bundleRelease" || it.name == "packageRelease"
    }.configureEach {
        doFirst {
            throw GradleException(
                "Release signing keystore (ANDROID_KEYSTORE_PATH) is required in CI. " +
                    "Set ALLOW_DEBUG_RELEASE_SIGNING=true to opt into debug signing for non-release builds."
            )
        }
    }
}
