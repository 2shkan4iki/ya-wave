import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.compose.ui)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
}

val rawAppVersion: String =
    providers.gradleProperty("appVersion").orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("app.version").get()

// jpackage (MSI/EXE/DEB/RPM) requires strictly numeric MAJOR.MINOR.PATCH (no -rc.1 suffix, MAJOR >= 1).
val desktopPackageVersion: String = run {
    val core = rawAppVersion.substringBefore('-').substringBefore('+')
    val parts = core.split('.').mapNotNull { it.toIntOrNull() }
    val major = (parts.getOrElse(0) { 1 }).coerceAtLeast(1)
    val minor = parts.getOrElse(1) { 0 }
    val patch = parts.getOrElse(2) { 0 }
    "$major.$minor.$patch"
}

compose.desktop {
    application {
        mainClass = "com.yawave.app.MainKt"

        nativeDistributions {
            targetFormats(
                TargetFormat.Exe,
                TargetFormat.Msi,
                TargetFormat.Deb,
                TargetFormat.Rpm,
                TargetFormat.Dmg,
            )
            packageName = "YaWave"
            packageVersion = desktopPackageVersion
            description = "YaWave — cross-platform Yandex Music client"
            vendor = "YaWave"

            linux {
                packageName = "ya-wave"
                iconFile.set(project.file("src/main/resources/yawave-icon.png"))
                appCategory = "AudioVideo"
                menuGroup = "AudioVideo"
                rpmLicenseType = "MIT"
                shortcut = true
            }
            windows {
                iconFile.set(project.file("src/main/resources/yawave.ico"))
                // Stable UUID so MSI/EXE installers upgrade the existing installation in-place
                upgradeUuid = "9d74f2c1-6e3b-4c9a-9f8e-3b2e7a14d8c0"
                menuGroup = "YaWave"
                perUserInstall = true
                dirChooser = true
                shortcut = true
                menu = true
            }
        }
    }
}
