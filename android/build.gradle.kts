plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("io.github.takahirom.roborazzi") version "1.82.0" apply false
}

// Build output can go to another disk: STILL_MUSIC_BUILD_DIR.
System.getenv("STILL_MUSIC_BUILD_DIR")?.let { out ->
    allprojects { layout.buildDirectory.set(file("$out/${project.name}")) }
}
