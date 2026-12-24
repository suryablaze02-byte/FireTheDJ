import java.security.MessageDigest
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.20"
    kotlin("plugin.compose") version "2.0.20"
    id("org.jetbrains.compose") version "1.7.3"
}

val app = rootDir.resolve("../app")
val appVersion = Regex("versionName = \"([^\"]+)\"").find(app.resolve("build.gradle.kts").readText())!!.groupValues[1]

/** Android-only files, and the ones src/main/kotlin has a Windows version of. */
val notShared = listOf(
    "AppLaunch.kt", "cast/**", "ui/MainActivity.kt", "ui/DjScreen.kt",
    "dj/Deck.kt", "dj/EnginePlayer.kt", "dj/MixFocus.kt", "dj/MixService.kt", 
    "analysis/AnalysisService.kt", "analysis/FolderScanner.kt", "analysis/PcmDecoder.kt",
    "update/UpdateInstallReceiver.kt", "update/Updates.kt",
)

/**
 * The phone app's own sources, copied with the few edits Windows needs. Everything else they use from
 * Android is stood in for by the small classes in src/main/kotlin/android and androidx. An edit whose
 * text is no longer there stops the build, so a change on the phone side can't silently drop it.
 */
val edits = mapOf(
    // The full model: 7.8 s chunks, the length Demucs was trained on.
    "dj/stems/DemucsDsp.kt" to listOf("const val CHUNK = 171990" to "const val CHUNK = 343980"),
    "dj/stems/StemModel.kt" to listOf(
        "htdemucs-short-v1.onnx" to "htdemucs-full-v1.onnx",
        "download/stems-v1/" to "download/stems-full-v1/",
        "171_416_005L" to "185_292_370L",
        "151345d2459470b41f0b252b59cd06e6a355b7eb14b038ad4dec1fdc95de064e" to "098cd05f99427a72d7833ef8a387151108a08f62363b8cf62d2a46fe7500f465",
    ),
    // On the graphics card it takes about a third of the time the music does.
    "dj/stems/StemJobs.kt" to listOf("WORK_PER_SEC = 2.0" to "WORK_PER_SEC = 0.6",
        "if (queue.isEmpty()) unload()" to "if (queue.isEmpty() && com.autodj.desktop.Prefs.closeStemsWhenIdle) unload()"),
    // Off, analysis waits while a set plays: a program has no other background to be in.
    "analysis/AnalysisJobs.kt" to listOf("minOf(PLAYING, idle) else idle" to "(if (_settings.value.background) minOf(PLAYING, idle) else 0) else idle"),
    // The rail: the picked tab lit solid, a little bigger for a mouse and a far screen.
    "ui/LiquidTabs.kt" to listOf("private fun LiquidTabs(" to "internal fun LiquidTabs(", "lerpColor(Glass.FillStrong, Glass.FillSelected, lift)" to "Glass.FillSelected", ".border(1.dp, Glass.Edge, lensShape)" to "",
        "if (on) Glass.Ember else Glass.Muted" to "if (on) Glass.EmberText else Glass.Muted", "Box(Modifier.size(24.dp)" to "Box(Modifier.size(26.dp)",
        "fontSize = 12.sp, lineHeight = 14.sp" to "fontSize = 13.sp, lineHeight = 15.sp", "Modifier.padding(top = 2.dp)" to "Modifier.padding(top = 6.dp)"),
    "dj/stems/Stems.kt" to listOf("return mem.totalMem >= MIN_RAM_BYTES" to "return mem.totalMem >= MIN_RAM_BYTES && com.autodj.stems.Gpu.fits"),
    // The Android canvas calls go to the stand-in Canvas, not straight to Skia's.
    "ui/vis/AcidScene.kt" to listOf("import androidx.compose.ui.graphics.nativeCanvas" to "import android.graphics.nativeCanvas"),
    "ui/vis/ClubScene.kt" to listOf("import androidx.compose.ui.graphics.nativeCanvas" to "import android.graphics.nativeCanvas"),
    "ui/vis/DriveScene.kt" to listOf("import androidx.compose.ui.graphics.nativeCanvas" to "import android.graphics.nativeCanvas"),
    "ui/vis/LyricLooks.kt" to listOf("import androidx.compose.ui.graphics.nativeCanvas" to "import android.graphics.nativeCanvas"),
    // Skia takes a shader's uniforms when it is made, so it is made for each frame.
    "ui/vis/TripShaders.kt" to listOf("private val brush = ShaderBrush(shader)" to "", "drawRect(brush)" to "drawRect(ShaderBrush(shader))"),
    // Parts the Windows screens also use.
    "ui/LibraryScreen.kt" to listOf("private class SetNumbers" to "internal class SetNumbers"),
    "ui/StatsScreen.kt" to listOf("on this phone" to "on this PC"),
    "ui/SettingsScreen.kt" to listOf("YourTaste", "UpdateCard", "AutoCheckRow", "WhatsNew", "AboutRow").map { "private fun $it(" to "internal fun $it(" },
)

val sharedSources by tasks.registering(Sync::class) {
    from(app.resolve("src/main/java")) { exclude(notShared.map { "com/autodj/$it" }) }
    from(app.resolve("src/foss/java"))
    into(layout.buildDirectory.dir("shared/src"))
    inputs.property("edits", edits.toString())
    doLast {
        val root = destinationDir.resolve("com/autodj")
        for ((name, changes) in edits) {
            val f = root.resolve(name)
            var text = f.readText()
            for ((old, new) in changes) {
                check(old in text) { "$name no longer has \"$old\": update desktop/build.gradle.kts" }
                text = text.replace(old, new)
            }
            f.writeText(text)
        }
        // Only the half of this file that reads YouTube audio; the rest feeds ExoPlayer.
        val yt = root.resolve("remote/YouTubeMedia.kt")
        val text = yt.readText().replace("\r\n", "\n")
        val reader = text.indexOf("/**\n * A YouTube track for [android.media.MediaExtractor]")
        check(reader > 0) { "YouTubeMedia.kt changed: update desktop/build.gradle.kts" }
        yt.writeText(
            "package com.autodj.remote\n\nimport android.media.MediaDataSource\nimport android.util.Log\nimport java.io.IOException\n" +
                "import java.net.HttpURLConnection\nimport java.net.URL\nimport kotlin.math.min\n\n" +
                "private const val RANGE_BYTES = 1024L * 1024\nprivate val REFUSED = setOf(403, 404, 410)\n\n" + text.substring(reader),
        )
        root.resolve("BuildConfig.kt").writeText(
            """
            package com.autodj

            object BuildConfig {
                const val VERSION_NAME = "$appVersion"
                const val FLAVOR_device = "phone"
                const val JAMENDO_CLIENT_ID = ""
                const val DEBUG = false
                const val CASTING = false
                const val SELF_UPDATE = true
            }
            """.trimIndent(),
        )
    }
}

val sharedTests by tasks.registering(Sync::class) {
    from(app.resolve("src/test/java")) {
        // These check the Android decoder and the APK updater.
        exclude("**/PcmDecoderTest.kt", "**/update/**")
    }
    into(layout.buildDirectory.dir("shared/test"))
}

val onnxruntime: Configuration by configurations.creating { isTransitive = false }

kotlin {
    jvmToolchain(21)
    sourceSets {
        main { kotlin.srcDir(sharedSources) }
        test { kotlin.srcDir(sharedTests) }
    }
}

sourceSets {
    main { resources.srcDir(tasks.register<Sync>("sharedResources") {
        from(app.resolve("src/main/res/raw")) { into("raw") }
        into(layout.buildDirectory.dir("shared/res"))
    }) }
    test { resources.srcDir(app.resolve("src/test/resources")) }
    create("listen") {
        compileClasspath += main.get().output + main.get().compileClasspath
        runtimeClasspath += main.get().output + main.get().runtimeClasspath
    }
}
kotlin.target.compilations.run { getByName("listen").associateWith(getByName("main")) }

/** ONNX Runtime with DirectML, which Microsoft publishes only on NuGet: kept beside Gradle's own downloads. */
val stemFiles by tasks.registering(Sync::class) {
    fun nuget(name: String, version: String, sha256: String): File {
        val f = gradle.gradleUserHomeDir.resolve("caches/firethedj/$name.$version.nupkg")
        if (!f.exists()) {
            f.parentFile.mkdirs()
            val part = File(f.path + ".part")
            uri("https://api.nuget.org/v3-flatcontainer/$name/$version/$name.$version.nupkg").toURL().openStream().use { i -> part.outputStream().use { i.copyTo(it) } }
            part.renameTo(f)
        }
        val sha = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; sha.update(b, 0, n) } }
        check(sha.digest().joinToString("") { "%02x".format(it) } == sha256) { "$f is damaged: delete it and build again" }
        return f
    }
    val onnx = onnxruntime
    from({ zipTree(nuget("microsoft.ml.onnxruntime.directml", "1.24.3", "0d42ecd9a672f8621d238c0edfc243b1087a10fa90d5071399e451311350996b")) }) { include("runtimes/win-x64/native/*.dll") }
    from({ zipTree(nuget("microsoft.ai.directml", "1.15.4", "4e7cb7ddce8cf837a7a75dc029209b520ca0101470fcdf275c1f49736a3615b9")) }) { include("bin/x64-win/DirectML.dll") }
    from({ zipTree(onnx.singleFile) }) { include("ai/onnxruntime/native/win-x64/onnxruntime4j_jni.dll") }
    eachFile { path = "windows-x64/stems/$name" }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("files"))
}

/** Its Java side, without the libraries for every other system. */
val onnxJar by tasks.registering(Jar::class) {
    val onnx = onnxruntime
    from({ zipTree(onnx.singleFile) }) { exclude("ai/onnxruntime/native/**") }
    archiveFileName = "onnxruntime-java.jar"
}

val ffmpeg = "7.1-1.5.11"
val javacpp = "1.5.11"

dependencies {
    onnxruntime("com.microsoft.onnxruntime:onnxruntime:1.24.3")
    implementation(files(onnxJar))
    implementation("org.jetbrains.compose.desktop:desktop-jvm-windows-x64:1.7.3")
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("org.json:json:20240303")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
    // Decoding every format the phone plays (LGPL build).
    implementation("org.bytedeco:ffmpeg:$ffmpeg")
    implementation("org.bytedeco:javacpp:$javacpp")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpeg:windows-x86_64")
    runtimeOnly("org.bytedeco:javacpp:$javacpp:windows-x86_64")
    // Windows calls: the folder window, and its ICU for lyrics in Telugu, Hindi… into Latin letters.
    implementation("net.java.dev.jna:jna:5.15.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    maxHeapSize = "1g"
    // Some read the app's own sounds from its folder.
    workingDir = app
}

compose.desktop {
    application {
        mainClass = "com.autodj.desktop.MainKt"
        javaHome = javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath.asFile.path
        // G1 tidies memory while the app runs. The serial one stopped everything, sound included, for up to 90 ms.
        jvmArgs += listOf("-Xmx768m", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=20", "-XX:+ExplicitGCInvokesConcurrent", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            packageName = "FireTheDJ"
            packageVersion = appVersion
            appResourcesRootDir = layout.dir(stemFiles.map { it.destinationDir })
            modules("java.management", "java.naming", "jdk.management", "jdk.unsupported", "jdk.crypto.ec", "jdk.charsets")
            targetFormats(TargetFormat.Exe)
            description = "FireTheDJ"
            vendor = "FireTheDJ"
            licenseFile = rootDir.resolve("../LICENSE")
            windows {
                iconFile = rootDir.resolve("icon.ico")
                // Installs for this user only, so it never asks for an administrator.
                perUserInstall = true
                menu = true
                shortcut = true
                // Never change this: Windows knows by it that a newer version replaces the older one.
                upgradeUuid = "ddcbe95a-70ce-4815-9233-7fb9c238a7bf"
            }
        }
    }
}

/** Both downloads, named as on the release page (the app's updater looks for the .exe): ./gradlew -p desktop release */
val portableZip by tasks.registering(Zip::class) {
    from(tasks.named("createDistributable"))
    archiveFileName = "FireTheDJ-Windows-v$appVersion-portable.zip"
    destinationDirectory = layout.buildDirectory.dir("release")
}
tasks.register<Copy>("release") {
    dependsOn(portableZip)
    from(tasks.named("packageExe")) { include("*.exe") }
    into(layout.buildDirectory.dir("release"))
    rename { "FireTheDJ-Windows-v$appVersion.exe" }
}

/** A set played for real from a folder, without a window or a sound, and recorded: ./gradlew -p desktop listen --args="<folder> <songs> <seconds> <out.wav>" */
tasks.register<JavaExec>("listen") {
    mainClass = "com.autodj.desktop.ListenKt"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    classpath = sourceSets["listen"].runtimeClasspath
    jvmArgs("-Xmx768m", "-XX:+UseSerialGC", "-Dfirethedj.silent=1", "-Dfirethedj.home=" + layout.buildDirectory.dir("listen").get().asFile)
}
