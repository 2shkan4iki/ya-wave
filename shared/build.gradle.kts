import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

abstract class GenerateAppBuildInfoTask : DefaultTask() {
    @get:Input
    abstract val versionName: Property<String>

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val githubRepo: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val packageDir = outputDir.get().asFile.resolve("com/yawave/app")
        packageDir.mkdirs()
        packageDir.resolve("AppBuildInfo.kt").writeText(
            """
            package com.yawave.app

            object AppBuildInfo {
                const val VERSION_NAME: String = "${versionName.get()}"
                const val VERSION_CODE: Int = ${versionCode.get()}
                const val GITHUB_REPO: String = "${githubRepo.get()}"
            }
            """.trimIndent() + "\n"
        )
    }
}

val resolvedAppVersion: String =
    providers.gradleProperty("appVersion").orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("app.version").get()
val resolvedAppVersionCode: Int =
    (providers.gradleProperty("appVersionCode").orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("app.versionCode").get()).toInt()
val resolvedGithubRepo: String =
    providers.gradleProperty("app.githubRepo").get()

val generateAppBuildInfo = tasks.register<GenerateAppBuildInfoTask>("generateAppBuildInfo") {
    versionName.set(resolvedAppVersion)
    versionCode.set(resolvedAppVersionCode)
    githubRepo.set(resolvedGithubRepo)
    outputDir.set(layout.buildDirectory.dir("generated/source/appBuildInfo/commonMain/kotlin"))
}

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    applyDefaultHierarchyTemplate()
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
            binaryOption("bundleId", "com.yawave.app.shared")
        }
    }
    jvm()
    android {
        namespace = "com.yawave.app.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        androidResources {
            enable = true
        }
        withHostTest {
            isIncludeAndroidResources = true
        }
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }
    sourceSets {
        val skikoMain = create("skikoMain") {
            dependsOn(commonMain.get())
        }
        val jvmAndAndroidMain = create("jvmAndAndroidMain") {
            dependsOn(commonMain.get())
            dependencies {
                compileOnly(libs.onnxruntime.jvm)
            }
        }
        androidMain {
            dependsOn(jvmAndAndroidMain)
            dependencies {
                implementation(project(":native-audio"))
                implementation(libs.onnxruntime.android)
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.appcompat)
                implementation(libs.androidx.work.runtime)
                implementation(libs.compose.uiToolingPreview)
                implementation(libs.ktor.client.okhttp)
            }
        }
        commonMain {
            kotlin.srcDir(generateAppBuildInfo.map { it.outputDir })
        }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.kotlinx.coroutinesCore)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.websockets)
            implementation(libs.ktor.server.partial.content)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            implementation(libs.coil.svg)
        }
        jvmMain {
            dependsOn(skikoMain)
            dependsOn(jvmAndAndroidMain)
            dependencies {
                implementation(libs.ktor.client.okhttp)
                implementation(libs.jna)
                implementation(libs.jmdns)
                implementation(libs.onnxruntime.jvm)
            }
        }
        iosMain {
            dependsOn(skikoMain)
            dependencies {
                implementation(libs.ktor.client.darwin)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutinesTest)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.androidx.testRunner)
        }
    }
}

compose {
    dependencyCompatibility {
        exclude("io.coil-kt.coil3")
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("liveTest", System.getProperty("liveTest") ?: "false")
    if (System.getProperty("liveTest") == "true") {
        testLogging {
            showStandardStreams = true
        }
    }
}
