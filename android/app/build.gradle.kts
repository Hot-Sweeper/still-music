import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.ConfigurableFileCollection

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "app.still.music"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.still.music"
        // Android 12: the stretch overscroll, haptic primitives and the Still kit (still-kit, app.still.kit.Tactile) needs it.
        minSdk = 31
        targetSdk = 37
        versionCode = 45
        versionName = "0.9.28"
        // The home this build belongs to, tried when the app has never connected (-PstillMusicHome; public builds have none).
        buildConfigField("String", "HOME", "\"${(project.findProperty("stillMusicHome") as String?).orEmpty()}\"")
        // Where updates come from without a paired home: a manifest any phone on the tailnet can read, no pairing,
        // no token (Updater.kt). -PstillMusicRelease sets it; otherwise the baked home's /app/still-music.json.
        val release = (project.findProperty("stillMusicRelease") as String?)?.trim()?.takeIf { it.isNotEmpty() }
            ?: (project.findProperty("stillMusicHome") as String?)?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { "$it/app/still-music.json" }
            ?: ""
        buildConfigField("String", "RELEASE_URL", "\"$release\"")
        // The phone is arm64; ONNX Runtime's other native builds would only make the app bigger.
        ndk { abiFilters += "arm64-v8a" }
    }

    // ONNX Runtime's library is 33 MB stored as is; compressed the APK stays small to fetch
    // from home (Android unpacks it once at install).
    packaging { jniLibs { useLegacyPackaging = true } }

    buildFeatures {
        buildConfig = true
        compose = true
        // Plugins on the phone talk to the app over a small AIDL contract (src/main/aidl/app/still/plugin).
        aidl = true
    }

    // One release key, kept outside the repository: -PstillMusicKeystore and -PstillMusicKeystorePassword.
    // Without them a release build is signed with the debug key.
    signingConfigs {
        create("still") {
            val file = project.findProperty("stillMusicKeystore") as String?
            if (file != null) {
                storeFile = file(file)
                storePassword = project.findProperty("stillMusicKeystorePassword") as String?
                keyAlias = "still-music"
                keyPassword = project.findProperty("stillMusicKeystorePassword") as String?
            }
        }
    }

    buildTypes {
        // Test builds sit beside the real app (own id) and may talk plain http to a test home on the computer.
        debug {
            // -PstillMusicDebugSuffix=.other lets a second test build sit beside the first on one emulator.
            applicationIdSuffix = (project.findProperty("stillMusicDebugSuffix") as String?) ?: ".test"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (project.findProperty("stillMusicKeystore") != null) signingConfigs.getByName("still") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // Screens are tested on the computer (Robolectric draws them, Roborazzi keeps the pictures): no phone, no emulator.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Robolectric downloads Android itself into ~/.m2; that belongs in RAM with the build, not on the system disk.
                System.getenv("STILL_MUSIC_TEST_HOME")?.let {
                    test.systemProperty("user.home", it)
                    test.systemProperty("java.io.tmpdir", "$it/tmp")
                    file("$it/tmp").mkdirs()
                }
                // The loud test pack is the desktop's own folder (desktop/test/fixtures/carnival): one pack for both.
                rootProject.file("../desktop/test/fixtures/carnival").let { test.inputs.dir(it); test.systemProperty("still.loud", it.absolutePath) }
                // Where the screenshot tests leave their pictures.
                test.systemProperty("still.shots", System.getenv("STILL_MUSIC_SHOTS") ?: layout.buildDirectory.dir("shots").get().asFile.path)
                // Still Connect against a throwaway home (tools/connect-check.sh): a new home is a new run.
                System.getenv("STILL_CONNECT_HOME")?.let { test.inputs.property("connectHome", it) }
                // The listening parity check against a fresh reference (tools/listen-parity.sh): a new reference is a new run.
                System.getenv("STILL_LISTEN_REF")?.let { test.inputs.property("listenRef", it) }
                test.maxHeapSize = "2g"
                test.maxParallelForks = 1
            }
        }
    }
}

dependencies {
    // Still's Android kit: tokens, icons, feel, controls, settings rows, the sheet, toasts, What's new, Updates, packs.
    implementation(project(":still-kit"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-ripple")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-process:2.10.0")
    implementation("androidx.core:core-ktx:1.19.1")
    // Playback: ExoPlayer in a media session service (notification, lock screen, headphones, audio focus).
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    // Listening on the phone (listen/): the desktop's ONNX models, same runtime version as its onnxruntime-node.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.30.0")

    testImplementation("junit:junit:4.13.2")
    // The same runtime for the computer, so ListenParityTest runs the models on the JVM.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.30.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.82.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Unit tests run on the computer: ONNX Runtime's JVM build there, not the Android one.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

/*
 * The desktop's drawing (app/soundart.js, soundart-near.js, soundart-basis.js and app/art), built
 * into the app as it is: the phone draws a song's cover with these very files in a hidden page
 * (SoundArtWeb.kt), so a song is one picture on every device. Assets under soundart/app/. With them
 * the desktop's kick finder (app/impacts.js, no imports), which the kick page runs (ImpactsWeb.kt),
 * so the cover bounces to the same kicks on every device.
 */
abstract class SoundArtAssets : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val base: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val root = base.get().asFile
        val out = outputDir.get().asFile.resolve("soundart/app")
        outputDir.get().asFile.deleteRecursively()
        for (f in sources.files) f.copyTo(out.resolve(f.relativeTo(root).path), overwrite = true)
    }
}
val soundArtAssets = tasks.register<SoundArtAssets>("soundArtAssets") {
    val app = rootProject.layout.projectDirectory.dir("../app")
    base.set(app)
    sources.from(app.asFileTree.matching { include("soundart.js", "soundart-near.js", "soundart-basis.js", "art/**/*.js", "impacts.js") })
    outputDir.set(layout.buildDirectory.dir("generated/soundart-assets"))
}
androidComponents {
    onVariants { v -> v.sources.assets?.addGeneratedSourceDirectory(soundArtAssets, SoundArtAssets::outputDir) }
}

/*
 * The words (strings/en.json and de.json, the one source): res/values/strings.xml and values-de/ are generated
 * from them by scripts/still/build-ui.mjs and never edited. A stale copy stops the build, with the command that
 * writes it again. The check needs node; a machine without it builds with a warning.
 */
abstract class CheckStillWords : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val words: ConfigurableFileCollection
    @get:Internal abstract val root: DirectoryProperty

    @TaskAction fun check() {
        val dir = root.get().asFile
        val home = System.getProperty("user.home")
        val node = (System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "node") } +
            listOf(File(home, ".local/bin/node"), File("/usr/local/bin/node"), File("/usr/bin/node"), File("C:/Program Files/nodejs/node.exe")))
            .firstOrNull { it.canExecute() }
        if (node == null) { logger.warn("No node here: res/values*/strings.xml were not checked against strings/*.json"); return }
        val p = ProcessBuilder(node.path, "scripts/still/build-ui.mjs", dir.path, "--check").directory(dir).redirectErrorStream(true).start()
        val said = p.inputStream.bufferedReader().readText()
        if (p.waitFor() != 0) throw GradleException(said.trim() + "\nThe words live in strings/en.json and de.json: node scripts/still/build-ui.mjs writes the generated files again.")
    }
}
val checkStillWords = tasks.register<CheckStillWords>("checkStillWords") {
    val app = rootProject.layout.projectDirectory.dir("..")
    root.set(app)
    words.from(app.file("still-app.json"), app.dir("strings").asFileTree, layout.projectDirectory.dir("src/main/res").asFileTree.matching { include("values*/strings*.xml") })
    outputs.upToDateWhen { false }
}
tasks.named("preBuild") { dependsOn(checkStillWords) }
