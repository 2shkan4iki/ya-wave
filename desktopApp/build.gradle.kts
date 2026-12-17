import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

// Keep the Windows decoder out of the JVM classpath and other platforms' distributions.
val windowsFfmpeg = configurations.create("windowsFfmpeg") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    implementation(project(":shared"))
    windowsFfmpeg(libs.jave.nativebin.win64)

    implementation(libs.compose.ui)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
}

val prepareWindowsFfmpeg = tasks.register<Sync>("prepareWindowsFfmpeg") {
    into(layout.buildDirectory.dir("generated/windowsAppResources"))
    from(zipTree(windowsFfmpeg.elements.map { it.single().asFile })) {
        include("ws/schild/jave/nativebin/ffmpeg-amd64.exe")
        includeEmptyDirs = false
        eachFile { path = "windows/ffmpeg/ffmpeg.exe" }
    }
    from(rootProject.layout.projectDirectory.dir("packaging/windows/ffmpeg")) {
        into("windows/ffmpeg")
    }
    doLast {
        val executable = (this as Sync).destinationDir.resolve("windows/ffmpeg/ffmpeg.exe")
        val digest = MessageDigest.getInstance("SHA-256")
        executable.forEachBlock { bytes, size -> digest.update(bytes, 0, size) }
        check(HexFormat.of().formatHex(digest.digest()) == "72a489eccd008c2ec2c0a5856c5c75bc3d8bbfa90166c4566865c246445e6aa3") {
            "Unexpected SHA-256 for the Windows FFmpeg executable"
        }
    }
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
        jvmArgs += listOf(
            "-Xms24m",
            "-Xmx192m",
            "-XX:+UseG1GC",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=25",
            "-XX:G1PeriodicGCInterval=30000",
            "-XX:SoftRefLRUPolicyMSPerMB=0",
            "-XX:+UseStringDeduplication",
        )
        buildTypes.release.proguard {
            // The optimizer emits unverifiable Okio bytecode; retain shrinking only.
            optimize.set(false)
            // Keep launcher arguments short even when the app is installed in a long path.
            joinOutputJars.set(true)
            configurationFiles.from(project.file("proguard-rules.pro"))
        }

        nativeDistributions {
            if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                appResourcesRootDir.set(layout.dir(prepareWindowsFfmpeg.map { it.destinationDir }))
            }
            targetFormats(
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
            macOS {
                iconFile.set(project.file("src/main/resources/yawave.icns"))
            }
        }
    }
}

tasks.withType<AbstractJPackageTask>().configureEach {
    // Compose marks appResourcesDir as internal. Refresh the image when the decoder or notices change.
    if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true) &&
        targetFormat == TargetFormat.AppImage
    ) {
        inputs.dir(appResourcesDir).withPropertyName("windowsAppResources").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    // Installers consume this app image, so remove unused ELF symbols once before packaging.
    if (System.getProperty("os.name").startsWith("Linux", ignoreCase = true) &&
        targetFormat == TargetFormat.AppImage
    ) {
        doLast {
            val strip = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
                .map { File(it, "strip") }
                .firstOrNull { it.isFile && it.canExecute() }
            if (strip == null) {
                logger.lifecycle("Skipping Linux native symbol stripping: install binutils to provide strip.")
                return@doLast
            }
            val image = (this as AbstractJPackageTask).destinationDir.get().asFile
            val nativeFiles = Files.walk(image.toPath()).use { paths ->
                paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                    .map { it.toFile() }
                    .filter { file ->
                        file.inputStream().use { input ->
                            input.read() == 0x7f && input.read() == 0x45 &&
                                input.read() == 0x4c && input.read() == 0x46
                        }
                    }.toList()
            }
            if (nativeFiles.isNotEmpty()) {
                val process = ProcessBuilder(
                    listOf(strip.absolutePath, "--strip-unneeded") + nativeFiles.map { it.absolutePath }
                ).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                check(process.waitFor() == 0) { "Linux native symbol stripping failed: $output" }
                logger.lifecycle("Stripped unused symbols from ${nativeFiles.size} Linux native files.")
            }
        }
    }
}

abstract class PrepareProguardInputsTask : DefaultTask() {
    @get:InputFiles
    @get:Classpath
    abstract val inputFiles: ConfigurableFileCollection

    @get:InputFile
    @get:Classpath
    abstract val mainJar: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun prepare() {
        val outRoot = outputDir.get().asFile
        outRoot.deleteRecursively()
        outRoot.mkdirs()

        val mainJarFile = mainJar.get().asFile.canonicalFile
        val rawFiles = inputFiles.files.filter { it.canonicalFile != mainJarFile }
        val (jarFiles, nonJarFiles) = rawFiles.partition {
            it.isFile && it.name.endsWith(".jar", ignoreCase = true)
        }

        // Collect non-manifest entries from JARs that contain classes so we can drop empty
        // transitional org.jetbrains.androidx.* stub JARs already superseded by androidx.* JARs.
        val classJarEntries = HashSet<String>()
        val jarHasClasses = HashMap<File, Boolean>(jarFiles.size)
        for (jar in jarFiles) {
            var hasClasses = false
            ZipFile(jar).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".class") && !entry.name.startsWith("META-INF/versions/")) {
                        hasClasses = true
                        break
                    }
                }
            }
            jarHasClasses[jar] = hasClasses
            if (hasClasses) {
                ZipFile(jar).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && entry.name != "META-INF/MANIFEST.MF") {
                            classJarEntries.add(entry.name)
                        }
                    }
                }
            }
        }

        for (file in nonJarFiles) {
            val target = outRoot.resolve(file.name)
            if (file.isDirectory) {
                file.copyRecursively(target, overwrite = true)
            } else {
                file.copyTo(target, overwrite = true)
            }
        }

        jarFiles.forEachIndexed { index, jar ->
            if (jarHasClasses[jar] != true) {
                val hasUniqueNonManifestEntry = ZipFile(jar).use { zip ->
                    zip.entries().asSequence().any { entry ->
                        !entry.isDirectory &&
                            entry.name != "META-INF/MANIFEST.MF" &&
                            entry.name !in classJarEntries
                    }
                }
                if (!hasUniqueNonManifestEntry) return@forEachIndexed
            }

            // Strip dependency META-INF/MANIFEST.MF so joinOutputJars keeps only mainJar's manifest.
            val outJar = outRoot.resolve("$index-${jar.name}")
            val seenEntries = HashSet<String>()
            ZipOutputStream(outJar.outputStream().buffered()).use { zos ->
                ZipFile(jar).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.name == "META-INF/MANIFEST.MF" || !seenEntries.add(entry.name)) {
                            continue
                        }
                        val outEntry = ZipEntry(entry.name).apply { time = 0L }
                        zos.putNextEntry(outEntry)
                        if (!entry.isDirectory) {
                            zip.getInputStream(entry).use { it.copyTo(zos) }
                        }
                        zos.closeEntry()
                    }
                }
            }
        }
    }
}

val proguardOriginalInputs = objects.fileCollection()
val proguardOriginalMainJar = objects.fileProperty()

val prepareProguardReleaseJarsInputs = tasks.register<PrepareProguardInputsTask>("prepareProguardReleaseJarsInputs") {
    inputFiles.from(proguardOriginalInputs)
    mainJar.set(proguardOriginalMainJar)
    outputDir.set(layout.buildDirectory.dir("compose/tmp/proguardReleaseJarsInputs"))
}

afterEvaluate {
    tasks.withType<AbstractProguardTask>().configureEach {
        if (name == "proguardReleaseJars") {
            proguardOriginalInputs.from(inputFiles.from.toList())
            proguardOriginalMainJar.set(mainJar)
            inputFiles.setFrom(prepareProguardReleaseJarsInputs.flatMap { it.outputDir }.map { it.asFileTree })
        }
    }
}
